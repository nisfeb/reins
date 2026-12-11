// turn images (2026-10-12 turn images spec): envelope, drivers, deferral
import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { fileURLToPath } from 'node:url';
import { decodeMessage } from '../src/envelope.js';
import { frame, stringToCord } from '../src/jamcue.js';
import { EchoDriver } from '../src/drivers/echo.js';
import { ClaudeCodeDriver } from '../src/drivers/claude-code.js';
import { HermesDriver } from '../src/drivers/hermes.js';
import { DeferredSession } from '../src/deferred.js';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';
import { waitFor } from './wait.js';

const sid = { controller: '~zod', key: '0v1' };
const png = { mime: 'image/png', data: 'iVBORw0KGgo=' };
const jpg = { mime: 'image/jpeg', data: '/9j/4AAQ' };

function req(body: object) {
  return decodeMessage(frame([stringToCord('reins'),
    stringToCord(JSON.stringify({ v: 1, id: 'r', kind: 'req', body }))]));
}

test('send parses images; missing means none; bad entries dropped', () => {
  assert.deepEqual(req({ action: 'send', sid, text: 'hi', images: [png, jpg] }),
    { id: 'r', req: { action: 'send', sid, text: 'hi', images: [png, jpg] } });
  assert.deepEqual(req({ action: 'send', sid, text: 'hi' }),
    { id: 'r', req: { action: 'send', sid, text: 'hi', images: [] } });
  assert.deepEqual(req({ action: 'send', sid, text: 'hi', images: [png, { mime: 1 }, 'x', { mime: 'image/png' }] }),
    { id: 'r', req: { action: 'send', sid, text: 'hi', images: [png] } });
  assert.deepEqual(req({ action: 'send', sid, text: 'hi', images: 'nope' }),
    { id: 'r', req: { action: 'send', sid, text: 'hi', images: [] } });
});

test('echo reports the image count', async () => {
  const s = new EchoDriver().start(sid, 'echo', '/tmp', '{}');
  const outs: string[] = [];
  s.events.on('output', (e: any) => outs.push(JSON.parse(e.content).text));
  await Promise.resolve();
  s.send('look', [png, jpg]);
  s.send('plain');
  await Promise.resolve();
  assert.deepEqual(outs.filter(Boolean), ['echo: look [images: 2]', 'echo: plain']);
});

test('claude code gets base64 image blocks after the text block', async () => {
  const msgs: any[] = [];
  const q = ({ prompt }: any) => (async function* () {
    // a result per prompt: the driver hands the SDK one prompt at a time
    for await (const m of prompt) {
      msgs.push(m); if (msgs.length === 2) return;
      yield { type: 'result', subtype: 'success', total_cost_usd: 0, usage: { input_tokens: 1, output_tokens: 1, cache_read_input_tokens: 0 } };
    }
  })();
  const s = new ClaudeCodeDriver([{ id: 'p', configDir: '/c' }], q as any)
    .start(sid, 'claude-code', '/tmp', JSON.stringify({ preamble: 'PRE' }));
  try {
    s.send('see', [png]);
    s.send('again');
    await waitFor(() => msgs.length >= 2);
    assert.deepEqual(msgs[0].message.content, [
      { type: 'text', text: 'PRE\n\nsee' },
      { type: 'image', source: { type: 'base64', media_type: 'image/png', data: png.data } },
    ]);
    assert.deepEqual(msgs[1].message.content, [{ type: 'text', text: 'again' }]);
  } finally { s.kill(); }
});

test('hermes sends ACP image blocks after the text block', async () => {
  const fake = fileURLToPath(new URL('./fake-acp.mjs', import.meta.url));
  const s = new HermesDriver(process.execPath, { check: () => null, refresh: async () => {} }, [fake])
    .start(sid, 'hermes', '/tmp', '{}');
  const outs: string[] = [];
  s.events.on('output', (e: any) => { const t = JSON.parse(e.content).text; if (t !== undefined) outs.push(t); });
  try {
    s.send('pic', [jpg, png]);
    await waitFor(() => outs.length > 0, 10_000, 'the turn');
    assert.deepEqual(outs, ['hello pic [image image/jpeg /9j/4AAQ] [image image/png iVBORw0KGgo=]']);
  } finally { s.kill(); }
});

test('DeferredSession replays send with its images', async () => {
  const calls: any[] = [];
  const real = { events: new EventEmitter(), send: (t: string, i?: any) => calls.push([t, i]),
    answerPermission() {}, kill() {} };
  let resolve!: (f: any) => void;
  const d = new DeferredSession(new Promise(r => { resolve = r; }));
  d.send('a', [png]);
  resolve(() => real);
  await new Promise(r => setImmediate(r));
  assert.deepEqual(calls, [['a', [png]]]);
});

test('harness passes images from the ship to the session', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50 });
  try {
    const evs = () => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
    await harness.start();
    await waitFor(() => evs().some((e: any) => e.type === 'hello'));
    const s9 = { controller: '~zod', key: '0v9' };
    ship.sendReq('r1', { action: 'start', sid: s9, agentId: 'echo', cwd: '/tmp', opts: '{}' });
    await waitFor(() => harness.liveSids().length === 1);
    ship.sendReq('r2', { action: 'send', sid: s9, text: 'yo', images: [png] });
    await waitFor(() => evs().some((e: any) => e.type === 'output' && e.content.includes('echo: yo [images: 1]')));
  } finally { await harness.stop(); await ship.close(); }
});

test('claude code: an images-only turn has no text block', async () => {
  const msgs: any[] = [];
  const q = ({ prompt }: any) => (async function* () {
    for await (const m of prompt) { msgs.push(m); return; }
  })();
  const s = new ClaudeCodeDriver([{ id: 'p', configDir: '/c' }], q as any).start(sid, 'claude-code', '/tmp', '{}');
  try {
    s.send('', [png]);
    await waitFor(() => msgs.length > 0);
    assert.deepEqual(msgs[0].message.content, [
      { type: 'image', source: { type: 'base64', media_type: 'image/png', data: png.data } },
    ]);
  } finally { s.kill(); }
});

test('hermes: an images-only turn has no text block', async () => {
  const fake = fileURLToPath(new URL('./fake-acp.mjs', import.meta.url));
  const s = new HermesDriver(process.execPath, { check: () => null, refresh: async () => {} }, [fake])
    .start(sid, 'hermes', '/tmp', '{}');
  const outs: string[] = [];
  s.events.on('output', (e: any) => { const t = JSON.parse(e.content).text; if (t !== undefined) outs.push(t); });
  try {
    s.send('', [png]);
    await waitFor(() => outs.length > 0, 10_000, 'the turn');
    assert.deepEqual(outs, ['hello first=image [image image/png iVBORw0KGgo=]']);
  } finally { s.kill(); }
});
