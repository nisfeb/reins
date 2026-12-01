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

test('decodes a model request (protocol 13) for an alias, a claude-* or a gemini-* id only', () => {
  const sid = { controller: '~zod', key: '0v1' };
  for (const model of ['default', 'opus', 'sonnet', 'haiku', 'claude-opus-5-5', 'claude-sonnet-4-5[1m]', 'gemini-4-neon-high']) {
    const got = decodeMessage(shipFrame({ v: 1, id: 'm', kind: 'req', body: { action: 'model', sid, model } }));
    assert.deepEqual(got, { id: 'm', req: { action: 'model', sid, model } });
  }
  for (const model of ['gpt-5', 'Opus', 'claude-', 'claude-x y', 'gemini-', 'gemini-X', 7, undefined]) {
    const got = decodeMessage(shipFrame({ v: 1, id: 'm', kind: 'req', body: { action: 'model', sid, model } }));
    assert.ok(got && 'error' in got, String(model));
  }
});

test('a request that does not parse keeps its id and the sid it named', () => {
  const sid = { controller: '~zod', key: '0v1' };
  const bad = decodeMessage(shipFrame({ v: 1, id: 'r9', kind: 'req', body: { action: 'model', sid, model: 'gpt-5' } }));
  assert.deepEqual(bad, { error: 'bad request body', id: 'r9', sid });
  const nosid = decodeMessage(shipFrame({ v: 1, id: 'r8', kind: 'req', body: { action: 'frobnicate' } }));
  assert.deepEqual(nosid, { error: 'bad request body', id: 'r8' });
});

test('model ids follow the desk: claude- and a letter or digit, lowercase, at most 64', async () => {
  const { isModel, MODEL_MAX } = await import('../src/driver.js');
  for (const ok of ['opus', 'default', 'claude-opus-4-1', 'claude-3.5-x', 'claude-opus-4-6[1m]',
    'claude-' + 'a'.repeat(MODEL_MAX - 7)]) assert.equal(isModel(ok), true, ok);
  for (const bad of ['claude-', 'claude--x', 'claude-.x', 'claude-Opus', 'claude-a b', 'gpt-5', 'claude-x[1m]x',
    'claude-' + 'a'.repeat(MODEL_MAX - 6), 'claude-' + 'a'.repeat(MODEL_MAX - 10) + '[1m]', 5]) {
    assert.equal(isModel(bad), false, String(bad));
  }
});
