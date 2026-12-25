import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createConnection } from 'node:net';
import { execFile } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';
import { Harness } from '../src/harness.js';
import { EchoDriver } from '../src/drivers/echo.js';
import { Control } from '../src/control.js';
import { FakeShip } from './fake-ship.js';

const until = async (f: () => boolean, ms = 3000) => {
  const end = Date.now() + ms;
  while (!f()) { if (Date.now() > end) throw new Error('timed out'); await sleep(5); }
};

function call(path: string, op: string, args: unknown = {}): Promise<any> {
  return new Promise((res, rej) => {
    const s = createConnection(path);
    let buf = '';
    s.setEncoding('utf8');
    s.on('error', rej);
    s.on('connect', () => s.write(`${JSON.stringify({ id: 7, op, args })}\n`));
    s.on('data', c => { buf += c; const nl = buf.indexOf('\n'); if (nl >= 0) { s.end(); res(JSON.parse(buf.slice(0, nl))); } });
  });
}

test('the control socket answers each op, and refuses what it cannot do', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'reins-ctl-'));
  const rows = [{ key: '0v1a.bcd', sid: '~zod/0v1a.bcd', agent: 'echo', cwd: '/tmp', state: 'idle' as const },
                { key: '0v1a.bxx', sid: '~zod/0v1a.bxx', agent: 'echo', cwd: '/tmp', state: 'idle' as const }];
  const sent: string[] = [];
  const ctl = new Control({
    list: () => rows, capture: () => [{ at: 1, kind: 'text', text: 'hi' }],
    wait: async k => rows.find(r => r.key === k)!, send: async (k, t) => { sent.push(`${k}:${t}`); },
    interrupt: async () => {}, stop: async () => {}, ships: async (k: string, r: boolean) => `${k} ${r}`, start: async () => rows[0],
  }, join(dir, 'ctl.sock'));
  await ctl.listen();
  try {
    assert.equal((await call(ctl.path, 'api')).result.ls !== undefined, true);
    assert.equal((await call(ctl.path, 'ls')).result.length, 2);
    // a unique prefix names one; an ambiguous one is refused
    assert.deepEqual((await call(ctl.path, 'send', { session: '1abc', text: 'go' })).result, { sent: true });
    assert.deepEqual(sent, ['0v1a.bcd:go']);
    assert.match((await call(ctl.path, 'send', { session: '0v1a.b', text: 'go' })).error, /names 2 sessions/);
    assert.match((await call(ctl.path, 'capture', { session: 'nope' })).error, /no session nope/);
    assert.match((await call(ctl.path, 'send', { session: '0v1a.bcd', text: ' ' })).error, /no text/);
    assert.match((await call(ctl.path, 'new', { prompt: 'x' })).error, /no cwd/);
    assert.equal((await call(ctl.path, 'ships', { session: '0v1a.bcd' })).result, '0v1a.bcd false');
    assert.equal((await call(ctl.path, 'ships', { session: '0v1a.bcd', release: true })).result, '0v1a.bcd true');
    assert.match((await call(ctl.path, 'frob')).error, /no op frob/);
    const bad = await new Promise<any>(res => {
      const s = createConnection(ctl.path); let b = '';
      s.on('connect', () => s.write('{nope\n')); s.on('data', c => { b += c; if (b.includes('\n')) { s.end(); res(JSON.parse(b)); } });
    });
    assert.equal(bad.error, 'not JSON');
  } finally { await ctl.close(); }
});

test('the harness: ls, send, capture and wait through its controller; new mints there', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'reins-cli-'));
  const ship = new FakeShip();
  await ship.listen();
  const path = join(dir, 'ctl.sock');
  const harness = new Harness(ship.sockPath, [new EchoDriver()], {
    reconnectMs: 50, turnQuietMs: 30, stateFile: join(dir, 's.json'), control: path, cliStartMs: 1500,
  } as any);
  await harness.start();
  const dos = () => ship.received.filter((m: any) => m.event?.type === 'do').map((m: any) => m.event);
  try {
    await sleep(150);
    const sid = { controller: '~zod', key: '0v1' };
    ship.sendReq('a', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
    await until(() => harness.goals !== undefined && dos().length === 0);
    await sleep(80);
    const ls = await call(path, 'ls');
    assert.equal(ls.ok, true, ls.error);
    assert.deepEqual(ls.result.map((r: any) => [r.key, r.agent, r.state]), [['0v1', 'echo', 'idle']]);

    // a send goes to the controller; the turn it sends back runs here
    const waiting = call(path, 'wait', { session: '0v1', timeout: 5 });
    assert.deepEqual((await call(path, 'send', { session: '0v1', text: 'hello there' })).result, { sent: true });
    await until(() => dos().length === 1);
    assert.deepEqual(dos()[0], { type: 'do', op: 'send', sid, text: 'hello there' });
    ship.sendReq('b', { action: 'send', sid, text: 'hello there', images: [] });
    const w = await waiting;
    assert.equal(w.ok, true, w.error);
    assert.equal(w.result.state, 'idle');
    const cap = await call(path, 'capture', { session: '0v1', last: 5 });
    assert.equal(cap.result[0].kind, 'user');
    assert.ok(cap.result.some((b: any) => b.kind === 'text' && b.text.includes('hello there')), JSON.stringify(cap.result));

    // interrupt and stop ask the controller too
    await call(path, 'interrupt', { session: '0v1' });
    await call(path, 'stop', { session: '0v1' });
    assert.deepEqual(dos().slice(1).map((d: any) => d.op), ['interrupt', 'end']);

    // new: the controller mints the sid and starts it here; the prompt follows
    const made = call(path, 'new', { cwd: '/tmp', prompt: 'do the thing', agent: 'echo', title: 'cli job' });
    await until(() => dos().some((d: any) => d.op === 'start'));
    const st = dos().find((d: any) => d.op === 'start');
    assert.equal(st.agentId, 'echo');
    assert.equal(JSON.parse(st.opts).title, 'cli job');
    const sid2 = { controller: '~zod', key: '0v2' };
    ship.sendReq('c', { action: 'start', sid: sid2, agentId: 'echo', cwd: '/tmp', opts: st.opts });
    const r = await made;
    assert.equal(r.ok, true, r.error);
    assert.equal(r.result.key, '0v2');
    assert.equal(r.result.title, 'cli job');
    assert.deepEqual(dos().at(-1), { type: 'do', op: 'send', sid: sid2, text: 'do the thing' });

    // a start from inside a session names it as the parent (protocol 21),
    // so its controller gets the start; a parent this machine does not run
    // is no parent
    const nested = call(path, 'new', { cwd: '/tmp', prompt: 'x', agent: 'echo', parent: '0v2' });
    await until(() => dos().filter((d: any) => d.op === 'start').length === 2);
    assert.deepEqual(dos().filter((d: any) => d.op === 'start')[1].parent, sid2);
    const stray = call(path, 'new', { cwd: '/tmp', prompt: 'x', agent: 'echo', parent: '0vnope' });
    await until(() => dos().filter((d: any) => d.op === 'start').length === 3);
    assert.equal('parent' in dos().filter((d: any) => d.op === 'start')[2], false);
    assert.equal((await nested).ok, false);
    assert.equal((await stray).ok, false);

    // a start the controller never makes times out with a reason
    const lost = await call(path, 'new', { cwd: '/tmp', prompt: 'x', agent: 'echo' });
    assert.match(lost.error, /protocol 19/);
    assert.equal('parent' in dos().filter((d: any) => d.op === 'start').at(-1), false);

    // the CLI itself, as a session would run it
    const out = await new Promise<string>((res, rej) => execFile(process.execPath, ['bin/reins.mjs', 'ls', '--json'],
      { env: { ...process.env, REINS_CTL: path } }, (e, so) => (e ? rej(e) : res(so))));
    assert.ok(JSON.parse(out).some((x: any) => x.key === '0v2'));
    const gone = await new Promise<number>(res => execFile(process.execPath, ['bin/reins.mjs', 'capture', 'zzz'],
      { env: { ...process.env, REINS_CTL: path } }, e => res((e as any)?.code ?? 0)));
    assert.equal(gone, 3);
  } finally { await harness.stop(); await ship.close(); }
});

test('a Claude session knows its own key, whatever the ship said', async () => {
  const { withReinsSid } = await import('../src/driver.js');
  assert.deepEqual(JSON.parse(withReinsSid('{"model":"opus","reinsSid":"0vfake"}', '0v9')), { model: 'opus', reinsSid: '0v9' });
  assert.deepEqual(JSON.parse(withReinsSid('', '0v9')), { reinsSid: '0v9' });
  assert.equal(withReinsSid('not json', '0v9'), 'not json');
});

test('the socket is 600, a second harness does not take it, and a caller that leaves stops waiting', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'reins-ctl2-'));
  const path = join(dir, 'ctl.sock');
  let aborted = false;
  const api = {
    list: () => [{ key: '0v1', sid: '~zod/0v1', agent: 'echo', cwd: '/tmp', state: 'working' as const }],
    capture: () => [], send: async () => {}, interrupt: async () => {}, stop: async () => {}, ships: async (k: string, r: boolean) => `${k} ${r}`, start: async () => { throw new Error('x'); },
    wait: (_k: string, _u: string, _ms: number, signal?: AbortSignal) => new Promise<any>((_r, rej) =>
      signal?.addEventListener('abort', () => { aborted = true; rej(new Error('left')); })),
  };
  const a = new Control(api, path);
  await a.listen();
  try {
    const { statSync } = await import('node:fs');
    assert.equal(statSync(path).mode & 0o777, 0o600);
    await assert.rejects(new Control(api, path).listen(), /another harness serves/);
    const s = createConnection(path);
    await new Promise(r => s.on('connect', r));
    s.write(`${JSON.stringify({ id: 1, op: 'wait', args: { session: '0v1' } })}\n`);
    await sleep(30);
    s.destroy();
    await until(() => aborted);
  } finally { await a.close(); }
});
