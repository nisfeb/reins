// Fake ACP agent for tests: answers initialize and session/new, and on each
// prompt streams two chunks, asks one permission if the text says "permit",
// then ends the turn.
import { createInterface } from 'node:readline';
const out = m => process.stdout.write(JSON.stringify(m) + '\n');
let nextId = 1000;
let costTurns = 0;
const waiting = new Map();
const rl = createInterface({ input: process.stdin });
rl.on('line', async line => {
  const m = JSON.parse(line);
  if (m.id !== undefined && !m.method) { waiting.get(m.id)?.(m.result); return; }
  if (m.method === 'initialize') return out({ jsonrpc: '2.0', id: m.id, result: { protocolVersion: 1, agentCapabilities: {} } });
  if (m.method === 'session/new') return out({ jsonrpc: '2.0', id: m.id, result: { sessionId: 's1' } });
  if (m.method === 'session/cancel') process.exit(0);
  if (m.method === 'session/prompt') {
    const first = m.params.prompt[0];
    const text = first.type === 'text' ? first.text : `first=${first.type}`;
    const chunk = t => out({ jsonrpc: '2.0', method: 'session/update',
      params: { sessionId: 's1', update: { sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: t } } } });
    const imgs = m.params.prompt.filter(b => b.type === 'image')
      .map(b => ` [image ${b.mimeType} ${b.data}]`).join('');
    chunk('hel'); chunk(`lo ${text}${imgs}`);
    if (text.includes('showenv')) chunk(` env ${process.env.FLEET_WHO}/${process.env.REINS_EVIL}`);
    if (process.env.FAKE_EXIT === '1') process.exit(3);
    if (text.includes('permit')) {
      const id = nextId++;
      const answer = new Promise(r => waiting.set(id, r));
      out({ jsonrpc: '2.0', id, method: 'session/request_permission', params: { sessionId: 's1',
        toolCall: { toolCallId: 't1', title: 'rm -rf /tmp/x' },
        options: [...(text.includes('always') ? [{ optionId: 'ever', name: 'Always', kind: 'allow_always' }] : []),
          ...(text.includes('only') ? [] : [{ optionId: 'ok', name: 'Allow', kind: 'allow_once' }]),
          { optionId: 'no', name: 'Deny', kind: 'reject_once' }] } });
      const r = await answer;
      chunk(`perm ${r.outcome.optionId}`);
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
