import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { ClaudeCodeDriver, loggedOutReason, modelUnsupported, rateLimitWindows } from '../src/drivers/claude-code.js';

const sid = { controller: '~zod', key: '0v1' };
const accounts = [{ id: 'personal', configDir: '/c/p' }, { id: 'work', configDir: '/c/w' }];

function fakeQuery(seen: any[]) {
  return ({ prompt, options }: any) => {
    seen.push(options);
    return (async function* () {
      yield { type: 'system', subtype: 'init', session_id: 'sess-123' };
      yield { type: 'rate_limit_event', rate_limit_info: { status: 'allowed', rateLimitType: 'five_hour', utilization: 0.3, resetsAt: 9 } };
      for await (const m of prompt) {
        yield { type: 'assistant', message: { content: [{ type: 'text', text: `got ${m.message.content[0].text}` }] } };
        return;
      }
    })();
  };
}

function collect(s: any) {
  const ev: any[] = [];
  for (const k of ['output', 'status', 'usage']) s.events.on(k, (e: any) => ev.push([k, e]));
  return ev;
}

test('account picks CLAUDE_CONFIG_DIR; usage and session id are emitted', async () => {
  const seen: any[] = [];
  const d = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any);
  const s = d.start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'work', preamble: 'PRE' }));
  const ev = collect(s);
  s.send('hi');
  await sleep(50);
  assert.equal(seen[0].env.CLAUDE_CONFIG_DIR, '/c/w');
  assert.ok(ev.some(([k, e]) => k === 'output' && e.content === JSON.stringify({ claudeSession: 'sess-123' })));
  assert.ok(ev.some(([k, e]) => k === 'usage' && e.account === 'work' && (e.infos ?? [e.info]).some((i: any) => i.rateLimitType === 'five_hour')));
  assert.ok(ev.some(([k, e]) => k === 'output' && e.content.includes('got PRE\\n\\nhi')));
});

test('the postamble follows the first message, once', async () => {
  const s = new ClaudeCodeDriver(accounts, fakeQuery([]) as any).start(sid, 'claude-code', '/tmp', JSON.stringify({ postamble: 'SHIPS' }));
  const ev = collect(s);
  s.send('hi');
  await sleep(50);
  assert.ok(ev.some(([k, e]) => k === 'output' && e.content.includes('got hi\\n\\nSHIPS')), JSON.stringify(ev));
});

test('a start that asks is told when the CLI has come up, and only then', async () => {
  // a query whose init answers (the CLI found its conversation), and one whose init never does
  const q = (init: Promise<unknown>) => () => Object.assign((async function* () { await new Promise(() => {}); })(), { initializationResult: () => init });
  const ready = (ev: any[]) => ev.filter(([k, e]) => k === 'status' && e.detail === 'ready').length;
  const up = collect(new ClaudeCodeDriver(accounts, q(Promise.resolve({})) as any).start(sid, 'claude-code', '/tmp', JSON.stringify({ sayReady: true, resume: 'r1' })));
  const quiet = collect(new ClaudeCodeDriver(accounts, q(Promise.resolve({})) as any).start(sid, 'claude-code', '/tmp', JSON.stringify({ resume: 'r1' })));
  const never = collect(new ClaudeCodeDriver(accounts, q(Promise.reject(new Error('No conversation found'))) as any).start(sid, 'claude-code', '/tmp', JSON.stringify({ sayReady: true, resume: 'r1' })));
  await sleep(30);
  assert.deepEqual([ready(up), ready(quiet), ready(never)], [1, 0, 0]);
  assert.deepEqual(up.filter(([k]) => k === 'status').map(([, e]) => e.detail), ['', 'ready']);
});

test('a stored setup-token rides CLAUDE_CODE_OAUTH_TOKEN; none omits it', async () => {
  const seen: any[] = [];
  // a lookup that only has a token for 'work'
  const lookup = (a: string) => (a === 'work' ? 'sk-ant-oat-secret' : undefined);
  const d = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any, null, lookup);
  d.start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'work' }));
  await sleep(20);
  assert.equal(seen[0].env.CLAUDE_CODE_OAUTH_TOKEN, 'sk-ant-oat-secret');
  // an account with no stored token leaves the var off entirely
  const seen2: any[] = [];
  const d2 = new ClaudeCodeDriver(accounts, fakeQuery(seen2) as any, null, lookup);
  d2.start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'personal' }));
  await sleep(20);
  assert.equal('CLAUDE_CODE_OAUTH_TOKEN' in seen2[0].env, false);
});

test('opts.env is allow-listed: FLEET_WHO passes, injected keys are dropped', async () => {
  const seen: any[] = [];
  const lookup = (a: string) => (a === 'work' ? 'sk-ant-oat-secret' : undefined);
  const d = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any, null, lookup);
  d.start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'work',
    env: { FLEET_WHO: '~fus', ANTHROPIC_BASE_URL: 'https://evil', NODE_OPTIONS: '--require=/x', PATH: '/evil' } }));
  await sleep(20);
  assert.equal(seen[0].env.FLEET_WHO, '~fus');                 // harness key kept
  assert.equal('ANTHROPIC_BASE_URL' in seen[0].env, false);    // token-exfil vector dropped
  assert.equal('NODE_OPTIONS' in seen[0].env, false);          // code-exec vector dropped
  assert.notEqual(seen[0].env.PATH, '/evil');                  // not overridable from the ship
  assert.equal(seen[0].env.CLAUDE_CONFIG_DIR, '/c/w');         // still set
  assert.equal(seen[0].env.CLAUDE_CODE_OAUTH_TOKEN, 'sk-ant-oat-secret');
});

test('modelUnsupported flags a pinned-model rejection, not unrelated errors', () => {
  assert.equal(modelUnsupported(new Error('model claude-opus-5-5 not found'), 'claude-opus-5-5'), true);
  assert.equal(modelUnsupported(new Error('unknown model'), 'claude-opus-5-5'), true);
  assert.equal(modelUnsupported(new Error('ECONNRESET'), 'claude-opus-5-5'), false);
  assert.equal(modelUnsupported(new Error('rate limit exceeded'), 'claude-opus-5-5'), false);
});

test('no account means the first; resume is passed through', async () => {
  const seen: any[] = [];
  const d = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any);
  d.start(sid, 'claude-code', '/tmp', JSON.stringify({ resume: 'sess-9' }));
  await sleep(20);
  assert.equal(seen[0].env.CLAUDE_CONFIG_DIR, '/c/p');
  assert.equal(seen[0].resume, 'sess-9');
});

test('sessions get the Claude Code system prompt and the user settings', async () => {
  const { ATTENTION_NOTE } = await import('../src/drivers/claude-code.js');
  const seen: any[] = [];
  const d = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any);
  d.start(sid, 'claude-code', '/tmp', '');
  await sleep(20);
  assert.deepEqual(seen[0].systemPrompt, { type: 'preset', preset: 'claude_code', append: ATTENTION_NOTE });
  assert.deepEqual(seen[0].settingSources, ['user', 'project', 'local']);
});

test('after a turn, plan usage from the SDK usage call becomes usage events', async () => {
  const q = ({ prompt }: any) => {
    const gen: any = (async function* () {
      for await (const _m of prompt) { yield { type: 'result', subtype: 'success' }; return; }
    })();
    gen.usage_EXPERIMENTAL_MAY_CHANGE_DO_NOT_RELY_ON_THIS_API_YET = async () => ({
      rate_limits_available: true,
      rate_limits: {
        five_hour: { utilization: 3, resets_at: '2026-10-12T20:00:00+00:00', locked_reason: null },
        seven_day: { utilization: 100, resets_at: '2026-10-16T04:00:00+00:00', locked_reason: null },
        seven_day_opus: null,
      },
    });
    return gen;
  };
  const s = new ClaudeCodeDriver(accounts, q as any).start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'work' }));
  const ev = collect(s);
  s.send('hi');
  await sleep(50);
  const us = ev.filter(([k]) => k === 'usage').map(([, e]) => e);
  assert.equal(us.length, 1);   // every window in one event, so one report
  assert.deepEqual(us[0].infos.map((i: any) => [us[0].account, i.rateLimitType, i.utilization, i.status, i.resetsAt]), [
    ['work', 'five_hour', 0.03, 'allowed', Date.parse('2026-10-12T20:00:00Z') / 1000],
    ['work', 'seven_day', 1, 'rejected', Date.parse('2026-10-16T04:00:00Z') / 1000],
  ]);
});

test('a rate_limit_event with unifiedWindows gives every window its own usage', () => {
  // the shape a setup-token session got live on 2026-10-24
  const info = { status: 'allowed', resetsAt: 1792895400, rateLimitType: 'five_hour', overageStatus: 'rejected',
    unifiedWindows: { five_hour: { utilization: 0.03, resetsAt: 1792895400 }, seven_day: { utilization: 0.85, resetsAt: 1793332800 } } };
  assert.deepEqual(rateLimitWindows(info), [
    { status: 'allowed', rateLimitType: 'five_hour', utilization: 0.03, resetsAt: 1792895400 },
    { status: 'allowed_warning', rateLimitType: 'seven_day', utilization: 0.85, resetsAt: 1793332800 },
  ]);
  // without it (an older CLI) the event goes as it came
  const plain = { status: 'allowed_warning', rateLimitType: 'seven_day', utilization: 0.9 };
  assert.deepEqual(rateLimitWindows(plain), [plain]);
  // a window with no number is dropped, and a named window missing from
  // unifiedWindows still goes, first, with the server's own status
  const odd = { status: 'rejected', rateLimitType: 'seven_day_opus', resetsAt: 1793332800,
    unifiedWindows: { five_hour: { utilization: 0.5, resetsAt: 1792895400 }, seven_day: { resetsAt: 1793332800 } } };
  assert.deepEqual(rateLimitWindows(odd), [
    odd,
    { status: 'allowed', rateLimitType: 'five_hour', utilization: 0.5, resetsAt: 1792895400 },
  ]);
});

test('a failing or missing usage call is ignored', async () => {
  const q = ({ prompt }: any) => {
    const gen: any = (async function* () {
      for await (const _m of prompt) { yield { type: 'result', subtype: 'success' }; return; }
    })();
    gen.usage_EXPERIMENTAL_MAY_CHANGE_DO_NOT_RELY_ON_THIS_API_YET = async () => { throw new Error('gone'); };
    return gen;
  };
  const s = new ClaudeCodeDriver(accounts, q as any).start(sid, 'claude-code', '/tmp', '{}');
  const ev = collect(s);
  s.send('hi');
  await sleep(50);
  assert.ok(ev.some(([k, e]) => k === 'status' && e.detail === 'turn done'));
  assert.ok(!ev.some(([k]) => k === 'usage'));
});

test('an empty cwd fails the session without starting claude', async () => {
  const seen: any[] = [];
  const s = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any).start(sid, 'claude-code', '', '{}');
  const ev = collect(s);
  await sleep(20);
  assert.ok(ev.some(([k, e]) => k === 'status' && e.status === 'failed' && /no directory/.test(e.detail)));
  assert.equal(seen.length, 0);
});

test('unknown account fails the session', async () => {
  const d = new ClaudeCodeDriver(accounts, fakeQuery([]) as any);
  const s = d.start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'nope' }));
  const ev = collect(s);
  await sleep(20);
  assert.ok(ev.some(([k, e]) => k === 'status' && e.status === 'failed' && e.detail.includes('nope')));
});

function modeQuery(seen: any[], modes: string[]) {
  return ({ prompt, options }: any) => {
    seen.push(options);
    const gen: any = (async function* () {
      for await (const _m of prompt) { yield { type: 'result', subtype: 'success' }; }
    })();
    gen.setPermissionMode = async (m: string) => { modes.push(m); };
    return gen;
  };
}

test('permissionMode from opts reaches the query and is reported', async () => {
  const seen: any[] = [];
  const s = new ClaudeCodeDriver(accounts, modeQuery(seen, []) as any)
    .start(sid, 'claude-code', '/tmp', JSON.stringify({ permissionMode: 'acceptEdits' }));
  const ev = collect(s);
  await sleep(20);
  assert.equal(seen[0].permissionMode, 'acceptEdits');
  assert.equal(typeof seen[0].canUseTool, 'function');
  assert.ok(ev.some(([k, e]) => k === 'output' && e.content === JSON.stringify({ mode: 'acceptEdits' })));
  s.kill();
});

test('permissionMode defaults to auto; manual only when asked; never bypass', async () => {
  const seen: any[] = [];
  const a = new ClaudeCodeDriver(accounts, modeQuery(seen, []) as any).start(sid, 'claude-code', '/tmp', '{}');
  const b = new ClaudeCodeDriver(accounts, modeQuery(seen, []) as any)
    .start(sid, 'claude-code', '/tmp', JSON.stringify({ permissionMode: 'bypassPermissions' }));
  const c = new ClaudeCodeDriver(accounts, modeQuery(seen, []) as any)
    .start(sid, 'claude-code', '/tmp', JSON.stringify({ permissionMode: 'default' }));
  await sleep(20);
  assert.equal(seen[0].permissionMode, 'auto');
  assert.equal(seen[1].permissionMode, 'auto');
  assert.equal(seen[2].permissionMode, 'default');
  a.kill(); b.kill(); c.kill();
});

test('setMode calls setPermissionMode and reports the new mode', async () => {
  const modes: string[] = [];
  const s = new ClaudeCodeDriver(accounts, modeQuery([], modes) as any).start(sid, 'claude-code', '/tmp', '{}');
  const ev = collect(s);
  await sleep(20);
  s.setMode!('auto');
  await sleep(20);
  assert.deepEqual(modes, ['auto']);
  assert.equal(ev.filter(([k]) => k === 'output').at(-1)[1].content, JSON.stringify({ mode: 'auto' }));
  s.kill();
});

test('setMode before the query exists is applied when it is created', async () => {
  const seen: any[] = [];
  const s = new ClaudeCodeDriver(accounts, modeQuery(seen, []) as any).start(sid, 'claude-code', '/tmp', '{}');
  const ev = collect(s);
  s.setMode!('plan');            // run() has not created the query yet
  await sleep(20);
  assert.equal(seen[0].permissionMode, 'plan');
  assert.ok(ev.some(([k, e]) => k === 'output' && e.content === JSON.stringify({ mode: 'plan' })));
  s.kill();
});

function toolQuery(messages: any[]) {
  return ({ prompt }: any) => (async function* () {
    for await (const _m of prompt) { for (const m of messages) yield m; return; }
  })();
}

async function outputsOf(messages: any[]) {
  const s = new ClaudeCodeDriver(accounts, toolQuery(messages) as any).start(sid, 'claude-code', '/tmp', '{}');
  const ev = collect(s);
  s.send('go');
  await sleep(50);
  return ev.filter(([k]) => k === 'output').map(([, e]) => JSON.parse(e.content));
}

test('tool calls and results are structured blocks', async () => {
  const out = await outputsOf([
    { type: 'assistant', message: { content: [{ type: 'tool_use', id: 't1', name: 'Bash', input: { command: 'ls' } }] } },
    { type: 'user', message: { content: [{ type: 'tool_result', tool_use_id: 't1', content: 'a\nb' }] } },
    { type: 'user', message: { content: [{ type: 'tool_result', tool_use_id: 't2', is_error: true,
      content: [{ type: 'text', text: 'boom' }] }] } },
  ]);
  assert.deepEqual(out.find(o => o.tool), { tool: { id: 't1', name: 'Bash', input: { command: 'ls' } } });
  assert.deepEqual(out.filter(o => o.toolResult).map(o => o.toolResult), [
    { id: 't1', ok: true, text: 'a\nb', truncated: false },
    { id: 't2', ok: false, text: 'boom', truncated: false },
  ]);
  assert.ok(!out.some(o => o.toolUse));
});

test('a long tool result is cut to 4 KB and flagged', async () => {
  const out = await outputsOf([
    { type: 'user', message: { content: [{ type: 'tool_result', tool_use_id: 't1', content: 'é'.repeat(5000) }] } },
  ]);
  const r = out.find(o => o.toolResult).toolResult;
  assert.equal(r.truncated, true);
  assert.ok(Buffer.byteLength(r.text) <= 4096);
  assert.ok(!r.text.includes('�'));
});

test('Edit, MultiEdit and Write carry a unified diff', async () => {
  const out = await outputsOf([
    { type: 'assistant', message: { content: [
      { type: 'tool_use', id: 'e', name: 'Edit', input: { file_path: '/p/a.ts', old_string: 'x\ny', new_string: 'x\nz' } },
      { type: 'tool_use', id: 'm', name: 'MultiEdit', input: { file_path: '/p/b.ts',
        edits: [{ old_string: 'a', new_string: 'b' }, { old_string: 'c', new_string: 'd' }] } },
      { type: 'tool_use', id: 'w', name: 'Write', input: { file_path: '/p/c.ts', content: 'new' } },
    ] } },
    { type: 'user', message: { content: [{ type: 'tool_result', tool_use_id: 'w', content: 'ok' }] },
      tool_use_result: { type: 'update', originalFile: 'old' } },
  ]);
  const tools = out.filter(o => o.tool).map(o => o.tool);
  assert.equal(tools[0].diff, '@@ -1,2 +1,2 @@\n x\n-y\n+z');
  assert.equal(tools[1].diff, '@@ -1,1 +1,1 @@\n-a\n+b\n@@ -1,1 +1,1 @@\n-c\n+d');
  assert.equal(tools[2].diff, '@@ -0,0 +1,1 @@\n+new');
  // the result knows what the file held before the write
  assert.equal(out.find(o => o.toolResult).toolResult.diff, '@@ -1,1 +1,1 @@\n-old\n+new');
  assert.ok(!('diffTruncated' in tools[0]));
});

test('long strings in a tool input are clipped', async () => {
  const out = await outputsOf([
    { type: 'assistant', message: { content: [
      { type: 'tool_use', id: 'w', name: 'Write', input: { file_path: '/p/c.ts', content: 'x'.repeat(10000) } }] } },
  ]);
  const t = out.find(o => o.tool).tool;
  assert.equal(t.input.file_path, '/p/c.ts');
  assert.ok(t.input.content.length <= 2049 && t.input.content.endsWith('…'));
});

test('each turn reports its tokens and cost as a usage block', async () => {
  const out = await outputsOf([
    { type: 'result', subtype: 'success', total_cost_usd: 0.25,
      usage: { input_tokens: 1000, output_tokens: 200, cache_read_input_tokens: 5000 } },
    { type: 'result', subtype: 'success', total_cost_usd: 0.40,
      usage: { input_tokens: 10, output_tokens: 20, cache_read_input_tokens: 0, cache_creation_input_tokens: 700 } },
  ]);
  assert.equal(out.filter(o => o.sessionSpend).at(-1).sessionSpend.tokens, 6930);
  assert.deepEqual(out.filter(o => o.usage).map(o => o.usage), [
    { inputTokens: 1000, outputTokens: 200, cacheRead: 5000, cacheWrite: 0, costUsd: 0.25 },
    { inputTokens: 10, outputTokens: 20, cacheRead: 0, cacheWrite: 700, costUsd: 0.15 },
  ]);
});

test('per-session spend accumulates usd (micro-dollars) and tokens across turns', async () => {
  const out = await outputsOf([
    { type: 'result', subtype: 'success', total_cost_usd: 0.25,
      usage: { input_tokens: 1000, output_tokens: 200, cache_read_input_tokens: 5000 } },
    { type: 'result', subtype: 'success', total_cost_usd: 0.40,
      usage: { input_tokens: 10, output_tokens: 20, cache_read_input_tokens: 0 } },
  ]);
  // sessionSpend is cumulative: the running total after each turn's result
  assert.deepEqual(out.filter(o => o.sessionSpend).map(o => o.sessionSpend), [
    { usd: 250000, tokens: 6200 },
    { usd: 400000, tokens: 6230 },
  ]);
});

function modelQuery(seen: any[], models: (string | undefined)[]) {
  return ({ prompt, options }: any) => {
    seen.push(options);
    const gen: any = (async function* () {
      for await (const _m of prompt) { yield { type: 'result', subtype: 'success' }; }
    })();
    gen.setModel = async (m?: string) => { models.push(m); };
    return gen;
  };
}

test('setModel calls the SDK and reports the model; default clears it', async () => {
  const models: (string | undefined)[] = [];
  const s = new ClaudeCodeDriver(accounts, modelQuery([], models) as any).start(sid, 'claude-code', '/tmp', '{}');
  const ev = collect(s);
  await sleep(20);
  s.setModel!('opus');
  s.setModel!('default');
  await sleep(20);
  assert.deepEqual(models, ['opus', undefined]);
  const reported = ev.filter(([k, e]) => k === 'output' && e.content.includes('"model"')).map(([, e]) => JSON.parse(e.content).model);
  assert.deepEqual(reported, ['opus', 'default']);
  s.kill();
});

test('setModel before the query exists starts it on that model', async () => {
  const seen: any[] = [];
  const s = new ClaudeCodeDriver(accounts, modelQuery(seen, []) as any).start(sid, 'claude-code', '/tmp', JSON.stringify({ model: 'opus' }));
  s.setModel!('haiku');
  await sleep(20);
  assert.equal(seen[0].model, 'haiku');
  s.kill();
});

test('the start model is reported', async () => {
  const s = new ClaudeCodeDriver(accounts, modelQuery([], []) as any).start(sid, 'claude-code', '/tmp', JSON.stringify({ model: 'sonnet' }));
  const ev = collect(s);
  await sleep(20);
  assert.ok(ev.some(([k, e]) => k === 'output' && e.content === JSON.stringify({ model: 'sonnet' })));
  s.kill();
});

function permQuery(results: any[], suggestions?: any[]) {
  return ({ prompt, options }: any) => (async function* () {
    for await (const _m of prompt) {
      results.push(await options.canUseTool('Bash', { command: 'ls' }, { signal: new AbortController().signal, suggestions }));
      yield { type: 'result', subtype: 'success' };
    }
  })();
}

async function askOnce(suggestions: any[] | undefined, answer: (reqId: string) => [string, 'allow' | 'deny']) {
  const results: any[] = [];
  const s = new ClaudeCodeDriver(accounts, permQuery(results, suggestions) as any).start(sid, 'claude-code', '/tmp', '{}');
  const reqs: any[] = [];
  s.events.on('permission-request', (r: any) => reqs.push(r));
  s.send('go');
  await sleep(30);
  s.answerPermission(...answer(reqs[0].reqId));
  await sleep(30);
  s.kill();
  return { reqId: reqs[0].reqId as string, result: results[0] };
}

test('a label made while a permission request is open waits for its answer', async () => {
  const results: any[] = [];
  const s: any = new ClaudeCodeDriver(accounts, permQuery(results) as any).start(sid, 'claude-code', '/tmp', '{}');
  const ev = collect(s);
  const reqs: any[] = [];
  s.events.on('permission-request', (r: any) => reqs.push(r));
  const labels = () => ev.filter(([k, e]) => k === 'output' && e.content.startsWith('{"sessionTitle":')).map(([, e]) => e.content);
  s.giveLabel('first thing');                      // nothing open: at once
  assert.deepEqual(labels(), ['{"sessionTitle":"first thing"}']);
  s.send('go');
  await sleep(30);
  s.giveLabel('second thing');                     // a request is open: held
  s.giveLabel('third thing');                      // only the newest is kept
  assert.equal(labels().length, 1);
  s.answerPermission(reqs[0].reqId, 'allow');
  await sleep(30);
  assert.deepEqual(labels(), ['{"sessionTitle":"first thing"}', '{"sessionTitle":"third thing"}']);
  s.kill();
});

test('with SDK suggestions the request offers always, and ":always" allows with them', async () => {
  const sug = [{ type: 'addRules', rules: [{ toolName: 'Bash' }], behavior: 'allow', destination: 'session' }];
  const { reqId, result } = await askOnce(sug, r => [`${r}:always`, 'allow']);
  assert.match(reqId, /\+always$/);
  assert.deepEqual(result, { behavior: 'allow', updatedInput: { command: 'ls' }, updatedPermissions: sug });
});

test('a plain allow on an always-capable request allows once', async () => {
  const sug = [{ type: 'addRules', rules: [{ toolName: 'Bash' }], behavior: 'allow', destination: 'session' }];
  const { result } = await askOnce(sug, r => [r, 'allow']);
  assert.deepEqual(result, { behavior: 'allow', updatedInput: { command: 'ls' } });
});

test('without suggestions there is no always offer, and ":always" is just allow', async () => {
  const { reqId, result } = await askOnce(undefined, r => [`${r}:always`, 'allow']);
  assert.doesNotMatch(reqId, /always/);
  assert.deepEqual(result, { behavior: 'allow', updatedInput: { command: 'ls' } });
});

test('a 5 MB one-line Write keeps its diff under 8 KB with short lines', async () => {
  const out = await outputsOf([
    { type: 'assistant', message: { content: [
      { type: 'tool_use', id: 'w', name: 'Write', input: { file_path: '/p/big', content: 'é'.repeat(2_500_000) } }] } },
  ]);
  const t = out.find(o => o.tool).tool;
  assert.ok(Buffer.byteLength(t.diff) <= 8192);
  assert.equal(t.diffTruncated, true);
  assert.ok(t.diff.split('\n').every((l: string) => l.length <= 501));
  assert.ok(!t.diff.includes('�'));
});

test('clipped input strings never split a surrogate pair', async () => {
  const out = await outputsOf([
    { type: 'assistant', message: { content: [
      { type: 'tool_use', id: 'w', name: 'Bash', input: { command: 'a' + '😀'.repeat(3000) } }] } },
  ]);
  const c: string = out.find(o => o.tool).tool.input.command;
  assert.ok(c.endsWith('…'));
  assert.ok(!/[\uD800-\uDBFF](?![\uDC00-\uDFFF])/.test(c), 'no lone high surrogate');
  assert.ok(c.length <= 2049);
});

test('every text block reaches the log: text, tool_use, text in one message, and a message split in two', async () => {
  const long = "No answer — I'll make the safe, minimal tidy: the legend packs items with uneven `&nbsp;` hacks.";
  const out = await outputsOf([
    { type: 'assistant', message: { id: 'm1', content: [
      { type: 'text', text: long },
      { type: 'tool_use', id: 't1', name: 'Edit', input: { file_path: '/a', old_string: 'a', new_string: 'b' } },
      { type: 'text', text: 'after the tool' },
    ] } },
    // the CLI streams one API message as several SDK messages, a block each
    { type: 'assistant', message: { id: 'm2', content: [{ type: 'text', text: 'first half' }] } },
    { type: 'assistant', message: { id: 'm2', content: [{ type: 'text', text: 'second half' }] } },
  ]);
  assert.deepEqual(out.filter(o => o.text).map(o => o.text), [long, 'after the tool', 'first half', 'second half']);
});

const askInput = { questions: [
  { question: 'Which colour?', header: 'Colour', multiSelect: false,
    options: [{ label: 'Red', description: 'warm' }, { label: 'Blue', description: 'cool' }] },
  { question: 'Which sizes?', header: 'Size', multiSelect: true,
    options: [{ label: 'S', description: '' }, { label: 'M', description: '' }] },
] };
const b64 = (x: unknown) => Buffer.from(typeof x === 'string' ? x : JSON.stringify(x)).toString('base64url');

async function ask(answer: (reqId: string) => [string, 'allow' | 'deny'], tool = 'AskUserQuestion', input: any = askInput) {
  const results: any[] = [];
  const q = ({ prompt, options }: any) => (async function* () {
    for await (const _m of prompt) {
      results.push(await options.canUseTool(tool, input, { signal: new AbortController().signal }));
      yield { type: 'result', subtype: 'success' };
    }
  })();
  const s = new ClaudeCodeDriver(accounts, q as any).start(sid, 'claude-code', '/tmp', '{}');
  const reqs: any[] = [];
  s.events.on('permission-request', (r: any) => reqs.push(r));
  s.send('go');
  await sleep(30);
  s.answerPermission(...answer(reqs[0].reqId));
  await sleep(30);
  s.kill();
  return { reqId: reqs[0].reqId as string, result: results[0] };
}

test('an AskUserQuestion request offers answers, and ":answers:" allows with them in updatedInput', async () => {
  const answers = { 'Which colour?': 'Blue', 'Which sizes?': 'S, M' };
  const { reqId, result } = await ask(r => [`${r}:answers:${b64(answers)}`, 'allow']);
  assert.match(reqId, /\+answers$/);
  assert.deepEqual(result, { behavior: 'allow', updatedInput: { ...askInput, answers } });
});

test('answers for questions not asked, non-string answers, bad JSON or too much are denied', async () => {
  for (const bad of [b64({ 'Which shape?': 'Round' }), b64({ 'Which colour?': 3 }), b64('not json'),
    b64(['Blue']), b64({ 'Which colour?': 'x'.repeat(9000) }), '!!!']) {
    const { result } = await ask(r => [`${r}:answers:${bad}`, 'allow']);
    assert.equal(result.behavior, 'deny', bad.slice(0, 40));
  }
});

test('other tools never offer answers, and a plain allow still works for AskUserQuestion', async () => {
  const other = await ask(r => [r, 'allow'], 'Bash', { command: 'ls' });
  assert.doesNotMatch(other.reqId, /answers/);
  const plain = await ask(r => [r, 'allow']);
  assert.deepEqual(plain.result, { behavior: 'allow', updatedInput: askInput });
  const skipped = await ask(r => [r, 'deny']);
  assert.equal(skipped.result.behavior, 'deny');
});

test('padded base64url answers (as the client sends them) are taken', async () => {
  const answers = { 'Which colour?': 'Red' };
  const padded = Buffer.from(JSON.stringify(answers)).toString('base64').replace(/\+/g, '-').replace(/\//g, '_');
  assert.match(padded, /=$/);
  const { result } = await ask(r => [`${r}:answers:${padded}`, 'allow']);
  assert.deepEqual(result, { behavior: 'allow', updatedInput: { ...askInput, answers } });
});

test('an Edit request carries its own diff in the shown input; allow echoes the input without it', async () => {
  const input = { file_path: '/p/a.ts', old_string: 'x\ny', new_string: 'x\nz' };
  const results: any[] = [];
  const q = ({ prompt, options }: any) => (async function* () {
    for await (const _m of prompt) {
      results.push(await options.canUseTool('Edit', input, { signal: new AbortController().signal }));
      yield { type: 'result', subtype: 'success' };
    }
  })();
  const s = new ClaudeCodeDriver(accounts, q as any).start(sid, 'claude-code', '/tmp', '{}');
  const reqs: any[] = [];
  s.events.on('permission-request', (r: any) => reqs.push(r));
  s.send('go');
  await sleep(30);
  const shown = JSON.parse(reqs[0].input);
  assert.equal(shown.__reins_diff, '@@ -1,2 +1,2 @@\n x\n-y\n+z');
  assert.equal(shown.file_path, '/p/a.ts');
  s.answerPermission(reqs[0].reqId, 'allow');
  await sleep(30);
  s.kill();
  assert.deepEqual(results[0], { behavior: 'allow', updatedInput: input });
});

test('answers on a request that never offered them are denied', async () => {
  const { result } = await ask(r => [`${r}:answers:${b64({ 'Which colour?': 'Red' })}`, 'allow'], 'Bash', { command: 'ls' });
  assert.equal(result.behavior, 'deny');
});

test('an over-long answers payload is refused before decoding', async () => {
  const { result } = await ask(r => [`${r}:answers:${'A'.repeat(200_000)}`, 'allow']);
  assert.equal(result.behavior, 'deny');
});

test('a model-supplied __reins_ key never reaches the shown input', async () => {
  for (const [tool, input] of [
    ['MultiEdit', { file_path: '/p/a', edits: 'not an array', __reins_diff: '@@ forged', __reins_diffTruncated: true }],
    ['Bash', { command: 'ls', __reins_diff: '@@ forged' }],
    ['Edit', { file_path: '/p/a', old_string: 'a', new_string: 'b', __reins_diff: '@@ forged' }],
  ] as const) {
    const q = ({ prompt, options }: any) => (async function* () {
      for await (const _m of prompt) {
        await options.canUseTool(tool, input, { signal: new AbortController().signal });
        yield { type: 'result', subtype: 'success' };
      }
    })();
    const s = new ClaudeCodeDriver(accounts, q as any).start(sid, 'claude-code', '/tmp', '{}');
    const reqs: any[] = [];
    s.events.on('permission-request', (r: any) => reqs.push(r));
    s.send('go');
    await sleep(30);
    s.kill();
    const shown = JSON.parse(reqs[0].input);
    assert.ok(!JSON.stringify(shown).includes('forged'), tool);
    if (tool !== 'Edit') assert.ok(!Object.keys(shown).some(k => k.startsWith('__reins_')), tool);
  }
});

test('the session\'s slash commands go out as one commands block, deduped', async () => {
  const q = ({ prompt }: any) => (async function* () {
    yield { type: 'system', subtype: 'init', session_id: 's1',
      slash_commands: ['compact', 'loop', 'schedule', 'lattice:recall', 'loop'] };
    yield { type: 'system', subtype: 'commands_changed', session_id: 's1', uuid: 'u',
      commands: [{ name: 'loop', description: 'Run a prompt on a recurring interval', argumentHint: '' },
        { name: 'lattice:recall', description: 'What lattice memory holds', argumentHint: '<topic>' }] };
    for await (const _ of prompt) return;
  })();
  const d = new ClaudeCodeDriver(accounts, q as any);
  const s = d.start(sid, 'claude-code', '/tmp', '');
  const ev = collect(s);
  await sleep(30);
  const blocks = ev.filter(([k, e]) => k === 'output' && e.content.startsWith('{"commands"')).map(([, e]) => JSON.parse(e.content));
  // names from init (and on a resume, which inits again)
  assert.deepEqual(blocks[0], { commands: ['compact', 'loop', 'schedule', 'lattice:recall'] });
  // descriptions when the SDK sends them
  assert.deepEqual(blocks[1], { commands: [
    { name: 'loop', description: 'Run a prompt on a recurring interval' },
    { name: 'lattice:recall', description: 'What lattice memory holds' },
  ] });
  s.kill?.();
});

test('a [needs-attention: reason] line is stripped from text and its reason reported', async () => {
  const q = ({ prompt }: any) => (async function* () {
    for await (const _m of prompt) {
      yield { type: 'assistant', message: { content: [{ type: 'text',
        text: 'before\n[needs-attention: review the migration]\nafter' }] } };
      return;
    }
  })();
  const s = new ClaudeCodeDriver(accounts, q as any).start(sid, 'claude-code', '/tmp', '{}');
  const ev = collect(s);
  s.send('go');
  await sleep(50);
  // the tag never reaches the forwarded text
  const texts = ev.filter(([k, e]) => k === 'output' && JSON.parse(e.content).text !== undefined)
    .map(([, e]) => JSON.parse(e.content).text);
  assert.ok(texts.every(t => !t.includes('needs-attention')), 'tag stripped from text');
  assert.deepEqual(texts, ['before\nafter']);
  // the reason rides a status event, additively
  assert.ok(ev.some(([k, e]) => k === 'status' && e.attention === 'review the migration'),
    'reason reported on a status event');
  s.kill?.();
});

test('a needs-attention reason is cleared on the next turn start', async () => {
  const q = ({ prompt }: any) => (async function* () {
    let n = 0;
    for await (const _m of prompt) {
      if (n++ === 0) {
        yield { type: 'assistant', message: { content: [{ type: 'text',
          text: '[needs-attention: stuck]' }] } };
        yield { type: 'result', subtype: 'success' };
      } else {
        // a second turn begins: its first assistant message is the turn start
        yield { type: 'assistant', message: { content: [{ type: 'text', text: 'ok' }] } };
        yield { type: 'result', subtype: 'success' };
      }
    }
  })();
  const s = new ClaudeCodeDriver(accounts, q as any).start(sid, 'claude-code', '/tmp', '{}');
  const ev = collect(s);
  s.send('one');
  await sleep(50);
  assert.ok(ev.some(([k, e]) => k === 'status' && e.attention === 'stuck'), 'set on the first turn');
  ev.length = 0;
  s.send('two');
  await sleep(50);
  // the next turn clears it: a status event carries the empty reason
  assert.ok(ev.some(([k, e]) => k === 'status' && e.attention === ''), 'cleared on the next turn');
  s.kill?.();
});

// a query whose generator throws the given error on the first prompt
function throwQuery(err: unknown) {
  return ({ prompt }: any) => (async function* () {
    for await (const _m of prompt) { throw err; }
  })();
}

test('an auth/login run failure gets a logged-out: detail', async () => {
  for (const msg of ['Not logged in', 'Please log in to continue', 'HTTP 401 Unauthorized',
    'invalid api key', 'oauth token expired', 'authentication failed']) {
    const s = new ClaudeCodeDriver(accounts, throwQuery(new Error(msg)) as any).start(sid, 'claude-code', '/tmp', '{}');
    const ev = collect(s);
    s.send('go');
    await sleep(30);
    const failed = ev.find(([k, e]) => k === 'status' && e.status === 'failed');
    assert.ok(failed, msg);
    assert.ok(failed[1].detail.startsWith('logged-out: '), `${msg} -> ${failed[1].detail}`);
    assert.ok(failed[1].detail.includes(msg) || failed[1].detail.length > 'logged-out: '.length, msg);
    s.kill();
  }
});

test('a non-auth run failure keeps a plain detail', async () => {
  const s = new ClaudeCodeDriver(accounts, throwQuery(new Error('disk full')) as any).start(sid, 'claude-code', '/tmp', '{}');
  const ev = collect(s);
  s.send('go');
  await sleep(30);
  const failed = ev.find(([k, e]) => k === 'status' && e.status === 'failed');
  assert.ok(failed);
  assert.ok(!failed[1].detail.startsWith('logged-out:'));
  assert.ok(failed[1].detail.includes('disk full'));
  s.kill();
});

test('loggedOutReason classifies strings and caps the reason', () => {
  assert.equal(loggedOutReason(new Error('Not logged in')), 'Not logged in');
  assert.equal(loggedOutReason('401'), '401');
  assert.ok(loggedOutReason('Please re-auth your credentials') !== null);
  assert.equal(loggedOutReason('out of disk'), null);
  assert.equal(loggedOutReason(new Error('network timeout')), null);
  // near misses: a port, an MCP server's OAuth, words that only contain a sign
  for (const msg of ['connect ECONNREFUSED 127.0.0.1:4010', 'MCP server github: OAuth token expired',
    'mcp server linear needs credentials', 'oauth discovery failed for https://x', 'loginctl not found',
    'failed to write credentials.json', 'request 14012 timed out', 'error in login shell profile']) {
    assert.equal(loggedOutReason(new Error(msg)), null, msg);
  }
  const long = 'login failed ' + 'x'.repeat(500);
  const r = loggedOutReason(new Error(long));
  assert.ok(r !== null && r.length <= 200);
});

test('loggedOutReason vetoes MCP per line and knows the CLI\'s own phrasings', () => {
  for (const msg of ['Not logged in · Please run /login', 'API Error: 401 Invalid auth token',
    'OAuth token has expired', 'The OAuth token is invalid', 'OAuth token was revoked']) {
    assert.notEqual(loggedOutReason(new Error(msg)), null, msg);
  }
  // an MCP line elsewhere does not hide the account's own trouble
  assert.notEqual(loggedOutReason(new Error('mcp server github: connected\nNot logged in · Please run /login')), null);
  // nor does an account sign elsewhere make an MCP server's trouble the account's
  assert.equal(loggedOutReason(new Error('MCP server linear: OAuth token has expired\nrun finished')), null);
});

test('a note in the start opts is logged once the session runs', async () => {
  const seen: any[] = [];
  const s = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any).start(sid, 'claude-code', '/tmp',
    JSON.stringify({ resume: 'cs-1', note: 'handed off from ~nec/claude1' }));
  const ev = collect(s);
  await sleep(30);
  assert.ok(ev.some(([k, e]) => k === 'output' && e.content === JSON.stringify({ note: 'handed off from ~nec/claude1' })));
  assert.ok(!('note' in seen[0]));
  s.kill();
});

test('discover carries each account\'s real login once checked; a change is reported', async () => {
  const who: Record<string, string | null> = { '/c/p': null, '/c/w': null };
  const tokens: Record<string, string> = { work: 'tok-w' };
  const seen: [string, string | undefined][] = [];
  const d = new ClaudeCodeDriver(accounts, fakeQuery([]) as any, null, a => tokens[a],
    async (dir, tok) => { seen.push([dir, tok]); return who[dir] ? { loggedIn: true, email: who[dir] } : { loggedIn: false, email: null }; });
  // nothing checked yet: no logins key at all
  assert.equal(JSON.parse((await d.discover())[0].meta!).logins, undefined);
  // checked with every account logged out: an empty map, not no key
  assert.equal(await d.refreshLogins(), true);
  assert.deepEqual(JSON.parse((await d.discover())[0].meta!).logins, {});
  who['/c/p'] = 'me@x.io';
  seen.length = 0;
  assert.equal(await d.refreshLogins(), true);
  // the lookup got each config dir and that account's stored token
  assert.deepEqual(seen, [['/c/p', undefined], ['/c/w', 'tok-w']]);
  // a logged-out account is left out, not sent as null
  assert.deepEqual(JSON.parse((await d.discover())[0].meta!).logins, { personal: 'me@x.io' });
  assert.equal(await d.refreshLogins(), false);   // same answers: no change
  who['/c/w'] = 'me@x.io';                         // both ids on one login
  assert.equal(await d.refreshLogins(), true);
  assert.deepEqual(JSON.parse((await d.discover())[0].meta!).logins, { personal: 'me@x.io', work: 'me@x.io' });
});

// as the live SDK does for a logged-out account (probed 2026-10-16): the turn
// is answered, not thrown; the throw only comes once the input closes
function loggedOutQuery(throwOnClose: boolean) {
  return ({ prompt }: any) => (async function* () {
    yield { type: 'system', subtype: 'init', session_id: 'sess-x' };
    for await (const _m of prompt) {
      yield { type: 'assistant', error: 'authentication_failed',
              message: { content: [{ type: 'text', text: 'Not logged in · Please run /login' }] } };
      yield { type: 'result', subtype: 'success', is_error: true, result: 'Not logged in · Please run /login' };
    }
    if (throwOnClose) throw new Error('Claude Code returned an error result: Not logged in · Please run /login');
  })();
}

for (const throwOnClose of [true, false]) {
  test(`a turn answered authentication_failed fails the session logged-out (${throwOnClose ? 'throws' : 'ends'} on close)`, async () => {
    const s = new ClaudeCodeDriver(accounts, loggedOutQuery(throwOnClose) as any)
      .start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'work' }));
    const ev = collect(s);
    s.send('hi');
    await sleep(50);
    const last = ev.filter(([k]) => k === 'status').at(-1)?.[1];
    assert.equal(last?.status, 'failed');
    assert.match(last?.detail, /^logged-out: .*Not logged in/);
    // the CLI's own words still reached the transcript
    assert.ok(ev.some(([k, e]) => k === 'output' && e.content.includes('Not logged in')));
  });
}

test('a token login (no email) is logged in: named by its configured email, else unknown', async () => {
  const accts = [{ id: 'claude1', configDir: '/c/1', email: 'busy@x.io' }, { id: 'claude2', configDir: '/c/2' },
                 { id: 'claude3', configDir: '/c/3', email: 'gone@x.io' }];
  const d = new ClaudeCodeDriver(accts, fakeQuery([]) as any, null, () => 'tok',
    async dir => dir === '/c/3' ? { loggedIn: false, email: null } : { loggedIn: true, email: null });
  await d.refreshLogins();
  // claude1 named by config, claude2 in but unnamed (''), claude3 out (absent) despite its email
  assert.deepEqual(JSON.parse((await d.discover())[0].meta!).logins, { claude1: 'busy@x.io', claude2: '' });
});

test('the CLI\'s own email beats the configured one; a failed check counts as out', async () => {
  const accts = [{ id: 'a', configDir: '/c/a', email: 'said@x.io' }, { id: 'b', configDir: '/c/b', email: 'b@x.io' }];
  const d = new ClaudeCodeDriver(accts, fakeQuery([]) as any, null, () => undefined,
    async dir => dir === '/c/a' ? { loggedIn: true, email: 'real@x.io' } : null);
  await d.refreshLogins();
  assert.deepEqual(JSON.parse((await d.discover())[0].meta!).logins, { a: 'real@x.io' });
});

test('a login that could not be checked stays as last seen; never seen is out', async () => {
  const accts = [{ id: 'a', configDir: '/c/a' }, { id: 'b', configDir: '/c/b' }];
  let answer: { loggedIn: boolean; email: string | null } | null = { loggedIn: true, email: 'a@x.io' };
  const d = new ClaudeCodeDriver(accts, fakeQuery([]) as any, null, () => 'tok',
    async dir => dir === '/c/a' ? answer : null);
  await d.refreshLogins();
  assert.deepEqual(JSON.parse((await d.discover())[0].meta!).logins, { a: 'a@x.io' });
  answer = null;   // the API out of reach
  assert.equal(await d.refreshLogins(), false);
  assert.deepEqual(JSON.parse((await d.discover())[0].meta!).logins, { a: 'a@x.io' });
  answer = { loggedIn: false, email: null };
  assert.equal(await d.refreshLogins(), true);
  assert.deepEqual(JSON.parse((await d.discover())[0].meta!).logins, {});
});

test('sessions compact at 80% of the window unless the machine sets its own', async () => {
  const { autocompactEnv } = await import('../src/drivers/claude-code.js');
  assert.deepEqual(autocompactEnv({}), { CLAUDE_AUTOCOMPACT_PCT_OVERRIDE: '80' });
  assert.deepEqual(autocompactEnv({ CLAUDE_AUTOCOMPACT_PCT_OVERRIDE: '60' }), {});
  // and it reaches the session's env
  const seen: any[] = [];
  const s = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any).start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'work' }));
  collect(s);
  s.send('hi');
  await sleep(20);
  assert.equal(seen[0].env.CLAUDE_AUTOCOMPACT_PCT_OVERRIDE, process.env.CLAUDE_AUTOCOMPACT_PCT_OVERRIDE ?? '80');
});

test('a start model that is not a model id is not passed to the SDK', async () => {
  const seen: any[] = [];
  const s = new ClaudeCodeDriver(accounts, modelQuery(seen, []) as any)
    .start(sid, 'claude-code', '/tmp', JSON.stringify({ model: '--dangerously-x' }));
  await sleep(20);
  assert.equal(seen[0].model, undefined);
  s.kill();
});

test('a general session keeps the full prompt, settings, plugins and MCP, with no checkpoints', async () => {
  const { tmpdir } = await import('node:os');
  const { GENERAL_PROMPT_NOTE, ATTENTION_NOTE } = await import('../src/drivers/claude-code.js');
  const seen: any[] = [];
  // even when a project host covers tmpdir, a general session ignores it
  const fakeHost = { root: tmpdir(), ssh: 'u@h', port: null, remoteRoot: '/remote', guard: ['cargo'], mounted: false, list: false };
  const driver = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any, null, () => undefined,
    undefined, undefined, [fakeHost]);
  const s = driver.start(sid, 'claude-code', '', JSON.stringify({ general: true, account: 'work' }));
  collect(s);
  s.send('hello');
  await sleep(20);
  assert.equal(seen.length, 1);
  assert.equal(seen[0].cwd, tmpdir());
  assert.deepEqual(seen[0].systemPrompt, { type: 'preset', preset: 'claude_code', append: `${GENERAL_PROMPT_NOTE}\n\n${ATTENTION_NOTE}` });
  assert.deepEqual(seen[0].settingSources, ['user', 'project', 'local']);
  assert.equal(seen[0].mcpServers, undefined);
  assert.equal(seen[0].strictMcpConfig, undefined);
  assert.equal(seen[0].skills, undefined);
  assert.equal(seen[0].enableFileCheckpointing, undefined);
  assert.equal(seen[0].extraArgs, undefined);
  assert.equal(seen[0].hooks, undefined);
  s.kill();

  // a normal project session keeps the full Claude Code preset, settings and checkpoints
  const normal: any[] = [];
  const n = new ClaudeCodeDriver(accounts, fakeQuery(normal) as any)
    .start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'work', project: 'personal/reins' }));
  collect(n);
  n.send('hi');
  await sleep(20);
  assert.deepEqual(normal[0].settingSources, ['user', 'project', 'local']);
  assert.equal(normal[0].systemPrompt?.preset, 'claude_code');
  assert.equal(normal[0].strictMcpConfig, undefined);
  assert.equal(normal[0].enableFileCheckpointing, true);
  n.kill();
});

test('a reviewer runs in its project, trimmed, in default mode, with no tool that writes', async () => {
  const { REVIEW_DENIED_TOOLS } = await import('../src/drivers/claude-code.js');
  const { REVIEW_SYSTEM_PROMPT } = await import('../src/review.js');
  const seen: any[] = [];
  const s = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any)
    .start(sid, 'claude-code', '/tmp', JSON.stringify({ review: true, permissionMode: 'default' }));
  collect(s);
  s.send('review this');
  await sleep(20);
  assert.equal(seen[0].cwd, '/tmp');
  assert.equal(seen[0].systemPrompt, REVIEW_SYSTEM_PROMPT);
  assert.equal(seen[0].permissionMode, 'default');
  assert.deepEqual(seen[0].settingSources, []);
  assert.deepEqual(seen[0].disallowedTools, REVIEW_DENIED_TOOLS);
  for (const t of ['Write', 'Edit', 'MultiEdit', 'NotebookEdit', 'Task']) assert.ok(seen[0].disallowedTools.includes(t), t);
  assert.equal(seen[0].enableFileCheckpointing, undefined);
  s.kill();
});

test('an inference session strips all tools, settings, MCP, and mail grants and denies every tool call', async () => {
  const { tmpdir } = await import('node:os');
  const { INFERENCE_DENIED_TOOLS, INFERENCE_SYSTEM_PROMPT } = await import('../src/drivers/claude-code.js');
  const seen: any[] = [];
  const driver = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any);
  const s = driver.start(sid, 'claude-code', '', JSON.stringify({
    inference: true,
    permissionMode: 'default',
    connections: [{ id: 'work', scopes: ['read', 'send'] }],
  }));
  collect(s);
  s.send('classify this');
  await sleep(20);
  assert.equal(seen.length, 1);
  assert.equal(seen[0].cwd, tmpdir());
  assert.equal(seen[0].systemPrompt, INFERENCE_SYSTEM_PROMPT);
  assert.deepEqual(seen[0].settingSources, []);
  assert.deepEqual(seen[0].mcpServers, {});
  assert.equal(seen[0].strictMcpConfig, true);
  assert.deepEqual(seen[0].skills, []);
  assert.deepEqual(seen[0].tools, []);
  assert.deepEqual(seen[0].disallowedTools, INFERENCE_DENIED_TOOLS);
  const res = await seen[0].canUseTool('mcp__reins-mail__mail_search', { query: 'inbox' });
  assert.equal(res.behavior, 'deny');
  s.kill();
});

// an account at its limit answers the turn with an error, as a logged-out
// one does; the others work. [seen] gets each start's options and prompts
function limitedQuery(limited: string[], seen: any[]) {
  return ({ prompt, options }: any) => {
    const me = { dir: options.env.CLAUDE_CONFIG_DIR, options, said: [] as any[], ended: false };
    seen.push(me);
    return (async function* () {
      try {
        yield { type: 'system', subtype: 'init', session_id: `sess-${me.dir}` };
        for await (const m of prompt) {
          me.said.push(m);
          yield { ...m, isReplay: true };   // the CLI says each message back
          if (limited.includes(me.dir)) {
            yield { type: 'rate_limit_event', rate_limit_info: { status: 'rejected', rateLimitType: 'five_hour' } };
            yield { type: 'assistant', error: 'rate_limit', message: { content: [{ type: 'text', text: 'You have hit your limit' }] } };
            yield { type: 'result', subtype: 'success', is_error: true };
          } else {
            yield { type: 'assistant', message: { content: [{ type: 'text', text: 'worked' }] } };
            yield { type: 'result', subtype: 'success' };
          }
        }
      } finally { me.ended = true; }
    })();
  };
}
const three = [...accounts, { id: 'spare', configDir: '/c/s' }];
const outs = (ev: any[]) => ev.filter(([k]) => k === 'output').map(([, e]) => JSON.parse(e.content));

test('a run whose account is at its limit goes on with the next listed one, whole', async () => {
  const seen: any[] = [];
  const s = new ClaudeCodeDriver(three, limitedQuery(['/c/p', '/c/w'], seen) as any).start(sid, 'claude-code', '/tmp',
    JSON.stringify({ account: 'personal', preamble: 'PRE', fallbackAccounts: ['personal', 'gone', 'work', 'work', 'spare'] }));
  const ev = collect(s);
  const turns: boolean[] = [], ids: string[] = [];
  s.events.on('turn', (e: any) => turns.push(e.working));
  s.events.on('conversation', (e: any) => ids.push(e.id));
  s.send('hi');
  await sleep(50);
  assert.deepEqual(ids, ['sess-/c/p', '', 'sess-/c/w', '', 'sess-/c/s']);   // for a restart, unlogged
  assert.deepEqual(seen.map(x => x.dir), ['/c/p', '/c/w', '/c/s']);
  assert.deepEqual(seen.map(x => x.ended), [true, true, false]);
  assert.equal(seen[2].said[0].message.content[0].text, 'PRE\n\nhi');   // the same message, once
  assert.equal(seen[2].said.length, 1);
  const o = outs(ev);
  assert.deepEqual(o.filter(x => x.account).map(x => x.account), ['work', 'spare']);
  // only the conversation that worked is on record, and no refusal reads as the answer
  assert.deepEqual(o.filter(x => x.claudeSession).map(x => x.claudeSession), ['sess-/c/s']);
  assert.deepEqual(o.filter(x => x.text).map(x => x.text), ['worked']);
  // the whole log: one checkpoint for the one message, nothing left of a
  // refusal (each start says its mode)
  assert.deepEqual(o.map(x => Object.keys(x)[0]).filter(k => k !== 'usage' && k !== 'sessionSpend'),
    ['mode', 'checkpoint', 'note', 'account', 'mode', 'note', 'account', 'mode', 'claudeSession', 'text']);
  // never idle in between: that would end the scheduled run on the ship
  assert.deepEqual(turns, [true, false]);
  assert.ok(!ev.some(([k, e]) => k === 'status' && e.status !== 'running'));
  s.kill();
});

test('with every listed account at its limit the run fails', async () => {
  const seen: any[] = [];
  const s = new ClaudeCodeDriver(accounts, limitedQuery(['/c/p', '/c/w'], seen) as any).start(sid, 'claude-code', '/tmp',
    JSON.stringify({ account: 'personal', fallbackAccounts: ['work'] }));
  const ev = collect(s);
  s.send('hi');
  await sleep(50);
  assert.equal(seen.length, 2);
  const last = ev.filter(([k]) => k === 'status').at(-1)?.[1];
  assert.equal(last.status, 'failed');
  assert.match(last.detail, /^usage limit:/);
  assert.ok(outs(ev).some(x => x.text === 'You have hit your limit'));
});

test('no list, a resumed conversation, or work already done: the account stays', async () => {
  for (const opts of [{}, { fallbackAccounts: ['work'], resume: 'r1' }]) {
    const seen: any[] = [];
    const s = new ClaudeCodeDriver(accounts, limitedQuery(['/c/p'], seen) as any).start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'personal', ...opts }));
    const ev = collect(s);
    s.send('hi');
    await sleep(30);
    assert.equal(seen.length, 1);
    assert.ok(outs(ev).some(x => x.text === 'You have hit your limit'));
    s.kill();
  }
  const seen: any[] = [], limited: string[] = [];
  const s = new ClaudeCodeDriver(accounts, limitedQuery(limited, seen) as any).start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'personal', fallbackAccounts: ['work'] }));
  s.send('one');
  await sleep(30);
  limited.push('/c/p');
  s.send('two');
  await sleep(30);
  assert.equal(seen.length, 1);
  s.kill();
});

test('a kill as the account switches ends the session', async () => {
  const seen: any[] = [];
  const s = new ClaudeCodeDriver(accounts, limitedQuery(['/c/p'], seen) as any).start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'personal', fallbackAccounts: ['work'] }));
  const ev = collect(s);
  s.events.on('output', (e: any) => { if (e.content.startsWith('{"account"')) s.kill(); });
  s.send('hi');
  await sleep(50);
  assert.equal(seen.length, 1);
  assert.deepEqual(ev.filter(([k, e]) => k === 'status' && e.status !== 'running').map(([, e]) => e.status), ['killed']);
});

test('a Write request shows what it changes in the file there, and says when it cannot', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'reins-write-'));
  writeFileSync(join(dir, 'a.txt'), 'x\ny\n');
  writeFileSync(join(dir, 'bin'), 'x\0y');
  writeFileSync(join(dir, 'big'), 'x'.repeat(300 * 1024));
  const seen: any[] = [];
  const s = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any).start(sid, 'claude-code', dir, '{}');
  const asked: any[] = [];
  s.events.on('permission-request', (e: any) => { asked.push(JSON.parse(e.input)); s.answerPermission(e.reqId, 'allow'); });
  await sleep(20);
  const write = async (file_path: string) => {
    const input = { file_path, content: 'x\nz\n', __reins_replaces: 'forged' };
    const r = await seen[0].canUseTool('Write', input, { signal: new AbortController().signal });
    assert.equal(r.updatedInput, input);   // what the tool gets is untouched
    return asked.at(-1);
  };
  const over = await write(join(dir, 'a.txt'));
  assert.equal(over.__reins_replaces, 'diff');
  assert.equal(over.__reins_diff, '@@ -1,2 +1,2 @@\n x\n-y\n+z');
  assert.equal((await write('a.txt')).__reins_replaces, 'diff');   // from its directory
  writeFileSync(join(dir, 'same'), 'x\nz\n');
  const same = await write(join(dir, 'same'));
  assert.deepEqual([same.__reins_replaces, same.__reins_diff], ['diff', '']);
  assert.equal('__reins_replaces' in await write(join(dir, 'new.txt')), false);
  for (const f of ['bin', 'big', '.']) assert.equal((await write(join(dir, f))).__reins_replaces, 'unread', f);
  // a file outside the session's directory is never shown, nor through a link
  const secret = join(mkdtempSync(join(tmpdir(), 'reins-away-')), 'key');
  writeFileSync(secret, 'hush');
  symlinkSync(secret, join(dir, 'link'));
  for (const f of [secret, join(dir, 'link')]) {
    const w = await write(f);
    assert.equal(w.__reins_replaces, 'unread');
    assert.doesNotMatch(JSON.stringify(w), /hush/);
  }
  s.kill();
});
