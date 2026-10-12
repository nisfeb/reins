import test from 'node:test';
import assert from 'node:assert/strict';
import { EchoDriver } from '../src/drivers/echo.js';

const sid = { controller: '~zod', key: '0v1' };

function collect(session: { events: { on(ev: string, fn: (...a: any[]) => void): unknown } }) {
  const out: Array<{ ev: string; payload: unknown }> = [];
  for (const ev of ['output', 'permission-request', 'status']) {
    session.events.on(ev, (payload: unknown) => out.push({ ev, payload }));
  }
  return out;
}

test('discover returns the echo descriptor', async () => {
  const agents = await new EchoDriver().discover();
  assert.deepEqual(agents, [{ id: 'echo', type: 'echo', name: 'Echo Agent', meta: '{}' }]);
});

test('start → running; send → echo output + turn done', async () => {
  const s = new EchoDriver().start(sid, 'echo', '/tmp', '{}');
  const got = collect(s);
  await Promise.resolve();
  s.send('hello there');
  await Promise.resolve();
  assert.deepEqual(got, [
    { ev: 'status', payload: { status: 'running', detail: '' } },
    { ev: 'output', payload: { content: JSON.stringify({ mode: 'default' }) } },
    { ev: 'output', payload: { content: JSON.stringify({ text: 'echo: hello there' }) } },
    { ev: 'status', payload: { status: 'running', detail: 'turn done' } },
  ]);
});

test('permit text → permission-request; answer → output', async () => {
  const s = new EchoDriver().start(sid, 'echo', '/tmp', '{}');
  const got = collect(s);
  await Promise.resolve();
  s.send('please permit this');
  await Promise.resolve();
  assert.deepEqual(got.at(-1), { ev: 'permission-request',
    payload: { reqId: 'perm-1', tool: 'dangerous-tool', input: '{"arg":1}' } });
  s.answerPermission('perm-1', 'allow');
  await Promise.resolve();
  assert.deepEqual(got.at(-1), { ev: 'output',
    payload: { content: JSON.stringify({ text: 'permission allow received' }) } });
});

test('kill → status killed', async () => {
  const s = new EchoDriver().start(sid, 'echo', '/tmp', '{}');
  const got = collect(s);
  s.kill();
  await Promise.resolve();
  assert.deepEqual(got.at(-1), { ev: 'status', payload: { status: 'killed', detail: '' } });
});

test('dead after kill: double-kill and kill-then-send emit exactly one terminal, nothing after', async () => {
  const s = new EchoDriver().start(sid, 'echo', '/tmp', '{}');
  const got = collect(s);
  await Promise.resolve();                       // running status
  s.kill();
  s.kill();                                      // double kill
  await Promise.resolve();
  s.send('hello');                               // post-kill send
  s.answerPermission('perm-1', 'allow');         // post-kill answer
  await Promise.resolve();
  await Promise.resolve();
  const terminals = got.filter(g => g.ev === 'status' && (g.payload as { status: string }).status === 'killed');
  assert.equal(terminals.length, 1, 'exactly one terminal status');
  assert.deepEqual(got.at(-1), { ev: 'status', payload: { status: 'killed', detail: '' } });
});

test('REINS_ECHO_USAGE=1 emits a fixed usage event for opts.account', async () => {
  process.env.REINS_ECHO_USAGE = '1';
  try {
    const s = new EchoDriver().start({ controller: '~zod', key: '0v1' }, 'echo', '/tmp', '{"account":"work"}');
    const got: any[] = [];
    s.events.on('usage', e => got.push(e));
    await new Promise(r => setTimeout(r, 10));
    assert.equal(got[0].account, 'work');
    assert.equal(got[0].info.utilization, 0.25);
  } finally { delete process.env.REINS_ECHO_USAGE; }
});

test('echo reports its initial mode and echoes setMode', async () => {
  const s = new EchoDriver().start(sid, 'echo', '/tmp', JSON.stringify({ permissionMode: 'plan' }));
  const got = collect(s);
  await Promise.resolve();
  assert.deepEqual(got[1], { ev: 'output', payload: { content: JSON.stringify({ mode: 'plan' }) } });
  s.setMode!('auto');
  await Promise.resolve();
  assert.deepEqual(got.at(-1), { ev: 'output', payload: { content: JSON.stringify({ mode: 'auto' }) } });
  const d = new EchoDriver().start(sid, 'echo', '/tmp', '{}');
  const g2 = collect(d);
  await Promise.resolve();
  assert.deepEqual(g2[1], { ev: 'output', payload: { content: JSON.stringify({ mode: 'default' }) } });
});
