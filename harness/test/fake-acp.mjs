// Fake ACP agent for tests: answers initialize, session/new, resume and load, and on each
// prompt streams two chunks, asks one permission if the text says "permit",
// then ends the turn.
import { createInterface } from 'node:readline';
const out = m => process.stdout.write(JSON.stringify(m) + '\n');
let nextId = 1000;
let costTurns = 0;
const rich = process.env.FAKE_RICH === '1';
const caps = process.env.FAKE_CAPS ?? '';
// what opening a session offers: a rich agent (Antigravity's shape) has modes and a model option
const opened = () => rich ? {
  modes: { currentModeId: 'default', availableModes: [{ id: 'default', name: 'Default' }, { id: 'plan', name: 'Plan' }, { id: 'accept-edits', name: 'Accept edits' }, ...(process.env.FAKE_AUTO ? [{ id: 'auto', name: 'Auto' }] : [])] },
  configOptions: [{ id: 'model', name: 'Model', category: 'model', type: 'select', currentValue: 'gemini-4-neon-medium',
    options: [{ value: 'gemini-4-neon-medium', name: 'Neon' }, { value: 'gemini-4-neon-high', name: 'Neon high' }] }] } : {};
const calls = [];
let held = null;
// calls still running (a background command), carried into the next prompt
const open = new Set();
const waiting = new Map();
const rl = createInterface({ input: process.stdin });
rl.on('line', async line => {
  const m = JSON.parse(line);
  if (m.id !== undefined && !m.method) { waiting.get(m.id)?.(m.result); waiting.delete(m.id); return; }
  // FAKE_CAPS: 'resume' and/or 'load', the ways it can open an old conversation
  if (m.method === 'initialize') return out({ jsonrpc: '2.0', id: m.id, result: { protocolVersion: 1, agentCapabilities: {
    ...(caps.includes('load') ? { loadSession: true } : {}), ...(caps.includes('resume') ? { sessionCapabilities: { resume: {} } } : {}) } } });
  if (m.method === 'session/new') {
    if (process.env.FAKE_AUTH === '1') return out({ jsonrpc: '2.0', id: m.id, error: { code: -32000, message: 'Authentication required' } });
    return out({ jsonrpc: '2.0', id: m.id, result: { sessionId: 's1', ...opened() } });
  }
  // an old conversation, 'gone' unknown; a load replays it first
  if (m.method === 'session/resume' || m.method === 'session/load') {
    if (m.params.sessionId === 'gone') return out({ jsonrpc: '2.0', id: m.id, error: { code: -32603, message: 'session gone not found' } });
    // like Hermes 0.20: an unknown one 'resumed' as a new session, named only in its _meta
    if (m.params.sessionId === 'lost') return out({ jsonrpc: '2.0', id: m.id, result: { ...opened(), _meta: { hermes: { sessionProvenance: { acpSessionId: 's9' } } } } });
    // a load replays; so does Hermes 0.20's resume ('replay')
    if (m.method === 'session/load' || caps.includes('replay')) {
      const replay = u => out({ jsonrpc: '2.0', method: 'session/update', params: { sessionId: m.params.sessionId, update: u } });
      replay({ sessionUpdate: 'user_message_chunk', content: { type: 'text', text: 'old question' } });
      replay({ sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: 'old answer' } });
      replay({ sessionUpdate: 'tool_call', toolCallId: 'r1', title: 'Old call', kind: 'read', status: 'completed', rawInput: {} });
    }
    return out({ jsonrpc: '2.0', id: m.id, result: opened() });
  }
  if (m.method === 'session/set_mode') { calls.push(`mode ${m.params.modeId}`); return out({ jsonrpc: '2.0', id: m.id, result: {} }); }
  if (m.method === 'session/set_config_option') { calls.push(`${m.params.configId} ${m.params.value}`); return out({ jsonrpc: '2.0', id: m.id, result: {} }); }
  if (m.method === 'session/cancel') {
    if (!rich) process.exit(0);
    for (const id of open) out({ jsonrpc: '2.0', method: 'session/update', params: { sessionId: 's1', update: { sessionUpdate: 'tool_call_update', toolCallId: id, status: 'failed' } } });
    open.clear();
    if (held) { out({ jsonrpc: '2.0', id: held, result: { stopReason: 'cancelled' } }); held = null; }
    return;
  }
  if (m.method === 'session/prompt') {
    // like agy: no second prompt while one waits on a permission answer
    if (waiting.size) return out({ jsonrpc: '2.0', id: m.id, error: { code: -32603, message: 'the running prompt is waiting for a permission or question answer' } });
    // like agy: a new prompt ends the one running; its open calls go on
    if (rich && held) { out({ jsonrpc: '2.0', id: held, result: { stopReason: 'end_turn' } }); held = null; }
    const first = m.params.prompt[0];
    const text = first.type === 'text' ? first.text : `first=${first.type}`;
    const chunk = t => out({ jsonrpc: '2.0', method: 'session/update',
      params: { sessionId: 's1', update: { sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: t } } } });
    if (text.startsWith('env ')) chunk(`${text.split(/\s/)[1]}=${process.env[text.split(/\s/)[1]] ?? ''}`);
    const imgs = m.params.prompt.filter(b => b.type === 'image')
      .map(b => ` [image ${b.mimeType} ${b.data}]`).join('');
    const update = u => out({ jsonrpc: '2.0', method: 'session/update', params: { sessionId: 's1', update: u } });
    if (text === 'which') { chunk(m.params.sessionId); return out({ jsonrpc: '2.0', id: m.id, result: { stopReason: 'end_turn' } }); }
    if (rich && text === 'calls') { chunk(calls.join(', ')); return out({ jsonrpc: '2.0', id: m.id, result: { stopReason: 'end_turn' } }); }
    if (rich && text === 'hold') { held = m.id; chunk('holding'); return; }
    // like agy waiting on a background command: a timer, a word, then quiet
    if (rich && text === 'wait') {
      chunk('booting');
      update({ sessionUpdate: 'tool_call', toolCallId: 'w1', title: 'Run schedule', kind: 'other', status: 'in_progress', rawInput: { DurationSeconds: 240, Prompt: 'check' } });
      open.add('w1');
      chunk('Waiting for the '); chunk('boot.');
      held = m.id; return;
    }
    if (rich && text === 'tools') {
      update({ sessionUpdate: 'available_commands_update', availableCommands: [{ name: 'plan', description: 'make a plan' }] });
      chunk('reading');
      update({ sessionUpdate: 'tool_call', toolCallId: 'c1', title: 'Read README.md', kind: 'read', status: 'pending', rawInput: { path: 'README.md' } });
      update({ sessionUpdate: 'tool_call_update', toolCallId: 'c1', status: 'completed', content: [{ type: 'content', content: { type: 'text', text: '# reins' } }] });
      update({ sessionUpdate: 'tool_call', toolCallId: 'c2', title: 'Run make', kind: 'execute', status: 'in_progress', rawInput: { command: 'make' } });
      update({ sessionUpdate: 'tool_call_update', toolCallId: 'c2', status: 'failed', rawOutput: { exitCode: 2 } });
      update({ sessionUpdate: 'session_info_update', title: 'Reading the readme' });
      update({ sessionUpdate: 'current_mode_update', currentModeId: 'plan' });
      chunk('done');
      return out({ jsonrpc: '2.0', id: m.id, result: { stopReason: 'end_turn' } });
    }
    chunk('hel'); chunk(`lo ${text}${imgs}`);
    // a call still open keeps this prompt running too, as in agy
    if (rich && open.size) { held = m.id; return; }
    if (text.includes('showenv')) chunk(` env ${process.env.FLEET_WHO}/${process.env.REINS_EVIL}`);
    if (process.env.FAKE_EXIT === '1') process.exit(3);
    if (text.includes('permit')) {
      const id = nextId++;
      const answer = new Promise(r => waiting.set(id, r));
      out({ jsonrpc: '2.0', id, method: 'session/request_permission', params: { sessionId: 's1',
        toolCall: text.includes('mcp') ? { toolCallId: 't1', name: 'call_mcp_tool', title: 'MCP Tool memory_recall' }
          // like agy's accept-edits: a command asks, its line in CommandLine
          : text.includes('cmd:') ? { toolCallId: 't1', name: 'run_command', kind: 'execute', rawInput: { CommandLine: text.split('cmd:')[1] } }
          : { toolCallId: 't1', title: 'rm -rf /tmp/x' },
        // like agy's auto reviewer: escalated for want of a rule, or for a reason of its own
        ...(text.includes('fallback') ? { _meta: { antigravity: { autoReview: { decision: 'escalated', mode: 'auto', trigger: { type: 'default_fallback' } } } } }
          : text.includes('risky') ? { _meta: { antigravity: { autoReview: { decision: 'escalated', mode: 'auto', trigger: { type: 'irreversible' } } } } } : {}),
        options: [...(text.includes('always') ? [{ optionId: 'ever', name: 'Always', kind: 'allow_always' }] : []),
          ...(text.includes('only') ? [] : [{ optionId: 'ok', name: 'Allow', kind: 'allow_once' }]),
          { optionId: 'no', name: 'Deny', kind: 'reject_once' }] } });
      // like agy: other calls go on while the request waits
      if (text.includes('chatty')) {
        update({ sessionUpdate: 'tool_call', toolCallId: 'c9', title: 'Run ls', kind: 'execute', status: 'in_progress', rawInput: { command: 'ls' } });
        update({ sessionUpdate: 'tool_call_update', toolCallId: 'c9', status: 'completed', content: [{ type: 'content', content: { type: 'text', text: 'a b' } }] });
      }
      // like agy: the asked-about call runs anyway
      if (text.includes('moot')) {
        update({ sessionUpdate: 'tool_call', toolCallId: 't1', title: 'rm -rf /tmp/x', kind: 'execute', status: 'in_progress', rawInput: {} });
        update({ sessionUpdate: 'tool_call_update', toolCallId: 't1', status: 'completed', content: [] });
      }
      const r = await answer;
      chunk(`perm ${r.outcome.optionId ?? r.outcome.outcome}`);
    }
    if (text.includes('usage')) {
      // ACP (unstable): cumulative session cost on usage_update, tokens on the result
      costTurns++;
      out({ jsonrpc: '2.0', method: 'session/update', params: { sessionId: 's1',
        update: { sessionUpdate: 'usage_update', used: 10, size: 100, cost: { amount: 0.12 * costTurns, currency: 'USD' } } } });
      return out({ jsonrpc: '2.0', id: m.id, result: { stopReason: 'end_turn',
        usage: { totalTokens: 175, inputTokens: 100, outputTokens: 50, cachedReadTokens: 25 } } });
    }
    if (text.includes('tokens')) return out({ jsonrpc: '2.0', id: m.id, result: { stopReason: 'end_turn',
      usage: { totalTokens: 30, inputTokens: 20, outputTokens: 10 } } });
    out({ jsonrpc: '2.0', id: m.id, result: { stopReason: 'end_turn' } });
  }
});
