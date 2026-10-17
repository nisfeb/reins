import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { DeferredSession } from '../src/deferred.js';

function fake() {
  const calls: string[] = [];
  return { calls, s: { events: new EventEmitter(), send: (t: string): boolean | void => { calls.push(`send ${t}`); },
    answerPermission: (r: string, v: string) => calls.push(`perm ${r} ${v}`), kill: () => calls.push('kill') } };
}

test('buffers calls until ready, then replays in order and forwards events', async () => {
  const f = fake();
  let resolve!: (s: any) => void;
  const d = new DeferredSession(new Promise(r => { resolve = r; }));
  const out: any[] = [];
  d.events.on('output', e => out.push(e));
  d.send('a'); d.answerPermission('p1', 'allow');
  assert.deepEqual(f.calls, []);
  resolve(() => { queueMicrotask(() => f.s.events.emit('output', { content: 'first' })); return f.s; });
  await new Promise(r => setImmediate(r));
  assert.deepEqual(f.calls, ['send a', 'perm p1 allow']);
  f.s.events.emit('output', { content: 'x' });
  assert.deepEqual(out, [{ content: 'first' }, { content: 'x' }]);
});

test('a send that opens no turn: false when ready, a no-turn event when queued', async () => {
  const f = fake();
  f.s.send = (t: string) => { f.calls.push(`send ${t}`); return false; };
  let resolve!: (s: any) => void;
  const d = new DeferredSession(new Promise(r => { resolve = r; }));
  let none = 0;
  d.events.on('no-turn', () => none++);
  assert.equal(d.send('a'), undefined);   // not known yet: counts as a turn
  resolve(() => f.s);
  await new Promise(r => setImmediate(r));
  assert.equal(none, 1);
  assert.equal(d.send('b'), false);
  assert.equal(none, 1);
});

test('a rejected start becomes a failed status', async () => {
  const d = new DeferredSession(Promise.reject(new Error('boom')));
  const st: any[] = [];
  d.events.on('status', e => st.push(e));
  await new Promise(r => setImmediate(r));
  assert.equal(st[0].status, 'failed');
  assert.match(st[0].detail, /boom/);
});

test('kill before ready never makes the session, and gives back what it held', async () => {
  const f = fake();
  let resolve!: (s: any) => void;
  const d = new DeferredSession(new Promise(r => { resolve = r; }));
  d.kill();
  let made = 0;
  resolve(Object.assign(() => { made++; return f.s; }, { abandon: () => f.calls.push('abandon') }));
  await new Promise(r => setImmediate(r));
  assert.equal(made, 0);
  assert.deepEqual(f.calls, ['abandon']);
});

test('a throwing factory becomes a failed status', async () => {
  const d = new DeferredSession(Promise.resolve(() => { throw new Error('nope'); }));
  const st: any[] = [];
  d.events.on('status', e => st.push(e));
  await new Promise(r => setImmediate(r));
  assert.equal(st[0].status, 'failed');
  assert.match(st[0].detail, /nope/);
});

test('setMode is buffered until ready, then forwarded', async () => {
  const f = fake();
  const calls = f.calls;
  (f.s as any).setMode = (m: string) => calls.push(`mode ${m}`);
  let resolve!: (s: any) => void;
  const d = new DeferredSession(new Promise(r => { resolve = r; }));
  d.send('a'); d.setMode('plan');
  assert.deepEqual(calls, []);
  resolve(() => f.s);
  await new Promise(r => setImmediate(r));
  assert.deepEqual(calls, ['send a', 'mode plan']);
  d.setMode('auto');
  assert.deepEqual(calls, ['send a', 'mode plan', 'mode auto']);
});

test('setMode on a real session without modes says so', async () => {
  const f = fake();
  const d = new DeferredSession(Promise.resolve(() => f.s));
  const out: any[] = [];
  d.events.on('output', e => out.push(e));
  await new Promise(r => setImmediate(r));
  d.setMode('auto');
  assert.deepEqual(out, [{ content: JSON.stringify({ text: 'this agent has no permission modes' }) }]);
});

test('interrupt and overrideCap are buffered until ready, then forwarded', async () => {
  const f = fake();
  const calls = f.calls;
  (f.s as any).interrupt = () => calls.push('interrupt');
  (f.s as any).overrideCap = () => calls.push('cap');
  let resolve!: (s: any) => void;
  const d = new DeferredSession(new Promise(r => { resolve = r; }));
  d.interrupt(); d.overrideCap();
  assert.deepEqual(calls, []);           // nothing until the real session arrives
  resolve(() => f.s);
  await new Promise(r => setImmediate(r));
  assert.deepEqual(calls, ['interrupt', 'cap']);
});

test('without the controls: interrupt is a no-op, overrideCap says so', async () => {
  const f = fake();                      // fake has neither interrupt nor overrideCap
  const d = new DeferredSession(Promise.resolve(() => f.s));
  const out: any[] = [];
  d.events.on('output', e => out.push(e));
  await new Promise(r => setImmediate(r));
  d.interrupt();                         // silently does nothing (no throw, no output)
  d.overrideCap();
  assert.deepEqual(out, [{ content: JSON.stringify({ text: 'this agent has no cost cap' }) }]);
});
