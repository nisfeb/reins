import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { DeferredSession } from '../src/deferred.js';

function fake() {
  const calls: string[] = [];
  return { calls, s: { events: new EventEmitter(), send: (t: string) => calls.push(`send ${t}`),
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

test('a rejected start becomes a failed status', async () => {
  const d = new DeferredSession(Promise.reject(new Error('boom')));
  const st: any[] = [];
  d.events.on('status', e => st.push(e));
  await new Promise(r => setImmediate(r));
  assert.equal(st[0].status, 'failed');
  assert.match(st[0].detail, /boom/);
});

test('kill before ready kills on arrival', async () => {
  const f = fake();
  let resolve!: (s: any) => void;
  const d = new DeferredSession(new Promise(r => { resolve = r; }));
  d.kill();
  resolve(() => f.s);
  await new Promise(r => setImmediate(r));
  assert.deepEqual(f.calls, ['kill']);
});

test('a throwing factory becomes a failed status', async () => {
  const d = new DeferredSession(Promise.resolve(() => { throw new Error('nope'); }));
  const st: any[] = [];
  d.events.on('status', e => st.push(e));
  await new Promise(r => setImmediate(r));
  assert.equal(st[0].status, 'failed');
  assert.match(st[0].detail, /nope/);
});
