import test from 'node:test';
import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { ClaudeCodeDriver } from '../src/drivers/claude-code.js';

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
  assert.ok(ev.some(([k, e]) => k === 'usage' && e.account === 'work' && e.info.rateLimitType === 'five_hour'));
  assert.ok(ev.some(([k, e]) => k === 'output' && e.content.includes('got PRE\\n\\nhi')));
});

test('no account means the first; resume is passed through', async () => {
  const seen: any[] = [];
  const d = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any);
  d.start(sid, 'claude-code', '/tmp', JSON.stringify({ resume: 'sess-9' }));
  await sleep(20);
  assert.equal(seen[0].env.CLAUDE_CONFIG_DIR, '/c/p');
  assert.equal(seen[0].resume, 'sess-9');
});

test('unknown account fails the session', async () => {
  const d = new ClaudeCodeDriver(accounts, fakeQuery([]) as any);
  const s = d.start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'nope' }));
  const ev = collect(s);
  await sleep(20);
  assert.ok(ev.some(([k, e]) => k === 'status' && e.status === 'failed' && e.detail.includes('nope')));
});
