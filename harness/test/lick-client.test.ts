import test from 'node:test';
import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { FakeShip } from './fake-ship.js';
import { LickClient } from '../src/lick-client.js';

test('connects, sends an event, receives a req', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const client = new LickClient(ship.sockPath, { reconnectMs: 50 });
  const reqs: unknown[] = [];
  client.on('request', (id, req) => reqs.push({ id, req }));
  await client.start();
  await sleep(100);
  client.sendEvent({ type: 'inventory', agents: [] });
  ship.sendReq('r1', { action: 'kill', sid: { controller: '~zod', key: '0v1' } });
  await sleep(100);
  assert.equal(ship.received.length, 1);
  assert.ok('event' in ship.received[0]!);
  assert.equal(reqs.length, 1);
  await client.stop();
  await ship.close();
});

test('a socket path over the unix limit fails loudly at construction', () => {
  const long = `/tmp/${'x'.repeat(110)}/reins.sock`;
  assert.throws(() => new LickClient(long), /108|symlink/);
});

test('connect errors are reported once per distinct error', async () => {
  const client = new LickClient('/tmp/reins-no-such-dir/reins.sock', { reconnectMs: 10 });
  const errs: string[] = [];
  client.on('connect-error', (msg: string) => errs.push(msg));
  await client.start();
  await sleep(120);
  await client.stop();
  assert.equal(errs.length, 1);
  assert.match(errs[0]!, /ENOENT/);
});

test('reconnects with backoff after the ship drops', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const client = new LickClient(ship.sockPath, { reconnectMs: 50 });
  let connects = 0;
  client.on('connect', () => connects++);
  await client.start();
  await sleep(100);
  ship.dropConnection();
  await sleep(300);
  assert.ok(connects >= 2, `connected ${connects} times`);
  await client.stop();
  await ship.close();
});

test('corrupt frame → protocol-error, socket destroyed, reconnect resyncs', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const client = new LickClient(ship.sockPath, { reconnectMs: 50 });
  let connects = 0;
  const errors: string[] = [];
  client.on('connect', () => connects++);
  client.on('protocol-error', (msg: string) => errors.push(msg));
  await client.start();
  await sleep(100);
  const before = connects;
  // newt header declaring a 1-byte body of 0x1b: cue hits tag bits 1,1 (backref)
  // then rub yields backref 1 with no refs stored → cue throws.
  ship.writeRaw(Uint8Array.from([0x00, 0x01, 0x00, 0x00, 0x00, 0x1b]));
  await sleep(300);
  assert.ok(errors.length >= 1, 'protocol-error emitted');
  assert.ok(connects > before, `reconnected after desync (connects ${before} → ${connects})`);
  await client.stop();
  await ship.close();
});

test('zero-body frame (unterminated zero-run) → protocol-error, reconnect', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const client = new LickClient(ship.sockPath, { reconnectMs: 50 });
  let connects = 0;
  const errors: string[] = [];
  client.on('connect', () => connects++);
  client.on('protocol-error', (msg: string) => errors.push(msg));
  await client.start();
  await sleep(100);
  const before = connects;
  // header says 1-byte body; body 0x00 — rub() zero-run never terminates without fix
  ship.writeRaw(Uint8Array.from([0x00, 0x01, 0x00, 0x00, 0x00, 0x00]));
  await sleep(300);
  assert.ok(errors.length >= 1, 'protocol-error emitted');
  assert.ok(errors.some(e => e.includes('cue: ran off end')), `expected 'cue: ran off end', got: ${errors}`);
  assert.ok(connects > before, `reconnected after desync (connects ${before} → ${connects})`);
  await client.stop();
  await ship.close();
});

test('survives a frame split across writes', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const client = new LickClient(ship.sockPath, { reconnectMs: 50 });
  const reqs: unknown[] = [];
  client.on('request', (id, req) => reqs.push(req));
  await client.start();
  await sleep(100);
  // hand-split a frame: send first 3 bytes, then the rest
  const { frame, stringToCord } = await import('../src/jamcue.js');
  const env = JSON.stringify({ v: 1, id: 'r2', kind: 'req', body: { action: 'kill', sid: { controller: '~zod', key: '0v2' } } });
  const buf = frame([stringToCord('reins'), stringToCord(env)]);
  ship.writeRaw(buf.subarray(0, 3));
  await sleep(50);
  ship.writeRaw(buf.subarray(3));
  await sleep(100);
  assert.equal(reqs.length, 1);
  await client.stop();
  await ship.close();
});
