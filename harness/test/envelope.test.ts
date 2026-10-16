import test from 'node:test';
import assert from 'node:assert/strict';
import { decodeMessage, encodeEvent, type ShipRequest, type HarnessEvent } from '../src/envelope.js';
import { frame, stringToCord } from '../src/jamcue.js';

function shipFrame(env: object, mark = 'reins'): Uint8Array {
  return frame([stringToCord(mark), stringToCord(JSON.stringify(env))]);
}

test('decodes a start request', () => {
  const env = { v: 1, id: 'r1', kind: 'req', body: {
    action: 'start', sid: { controller: '~zod', key: '0v1' },
    agentId: 'echo', cwd: '/tmp', opts: '{}' } };
  const got = decodeMessage(shipFrame(env));
  assert.ok(got && !('error' in got));
  assert.equal((got as { req: ShipRequest }).req.action, 'start');
  const req = (got as { req: ShipRequest }).req;
  if (req.action === 'start') assert.equal(req.agentId, 'echo');
});

test('rejects wrong mark cord', () => {
  const got = decodeMessage(shipFrame({ v: 1, id: 'x', kind: 'req', body: { action: 'kill', sid: { controller: '~zod', key: '0v1' } } }, 'nope'));
  assert.deepEqual(got, { error: 'bad mark' });
});

test('rejects wrong envelope version', () => {
  const got = decodeMessage(shipFrame({ v: 2, id: 'x', kind: 'req', body: { action: 'kill', sid: { controller: '~zod', key: '0v1' } } }));
  assert.deepEqual(got, { error: 'unsupported version' });
});

test('rejects malformed bodies without throwing', () => {
  for (const body of [null, {}, { action: 'frobnicate' }, { action: 'send', sid: { controller: '~zod', key: '0v1' } }]) {
    const got = decodeMessage(shipFrame({ v: 1, id: 'x', kind: 'req', body }));
    assert.ok(got && 'error' in got, JSON.stringify(body));
  }
});

test('encodes an output event round-trippably', () => {
  const ev: HarnessEvent = { type: 'output', sid: { controller: '~zod', key: '0v1' }, content: '{"text":"hi"}' };
  const buf = encodeEvent('ev-1', ev);
  const got = decodeMessage(buf);
  // events are not reqs — decodeMessage returns {event} for kind:'event'
  assert.ok(got && 'event' in got && ((got as unknown as { event: { type: string } }).event.type === 'output'));
});

test('decodes a mode request for the four offered modes only', () => {
  const sid = { controller: '~zod', key: '0v1' };
  for (const mode of ['default', 'auto', 'acceptEdits', 'plan']) {
    const got = decodeMessage(shipFrame({ v: 1, id: 'm', kind: 'req', body: { action: 'mode', sid, mode } }));
    assert.deepEqual(got, { id: 'm', req: { action: 'mode', sid, mode } });
  }
  for (const mode of ['bypassPermissions', 'dontAsk', 'Auto', 7, undefined]) {
    const got = decodeMessage(shipFrame({ v: 1, id: 'm', kind: 'req', body: { action: 'mode', sid, mode } }));
    assert.ok(got && 'error' in got, String(mode));
  }
});

test('decodes a model request (protocol 13) for an alias or claude-* id only', () => {
  const sid = { controller: '~zod', key: '0v1' };
  for (const model of ['default', 'opus', 'sonnet', 'haiku', 'claude-opus-5-5', 'claude-sonnet-4-5[1m]']) {
    const got = decodeMessage(shipFrame({ v: 1, id: 'm', kind: 'req', body: { action: 'model', sid, model } }));
    assert.deepEqual(got, { id: 'm', req: { action: 'model', sid, model } });
  }
  for (const model of ['gpt-5', 'Opus', 'claude-', 'claude-x y', 7, undefined]) {
    const got = decodeMessage(shipFrame({ v: 1, id: 'm', kind: 'req', body: { action: 'model', sid, model } }));
    assert.ok(got && 'error' in got, String(model));
  }
});
