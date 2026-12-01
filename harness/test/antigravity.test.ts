import test from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
import { AntigravityDriver } from '../src/drivers/antigravity.js';
import { findBin } from '../src/config.js';
import { waitFor } from './wait.js';

const fake = fileURLToPath(new URL('./fake-acp.mjs', import.meta.url));
const sid = { controller: '~zod', key: '0v2' };

function start(opts: object = {}, env: Record<string, string> = { FAKE_RICH: '1' }) {
  const saved = { ...process.env };
  Object.assign(process.env, env);
  const s = new AntigravityDriver(process.execPath, [fake]).start(sid, 'antigravity', '/tmp', JSON.stringify(opts));
  const ev: any[] = [];
  for (const k of ['output', 'status', 'permission-request']) s.events.on(k, (e: any) => ev.push([k, e]));
  // the child is spawned in a microtask: the env must last until then
  queueMicrotask(() => { for (const k of Object.keys(env)) if (saved[k] === undefined) delete process.env[k]; else process.env[k] = saved[k]; });
  return { s, ev };
}
const outs = (ev: any[]) => ev.filter(([k]) => k === 'output').map(([, e]) => JSON.parse(e.content));
const turns = (ev: any[]) => ev.filter(([k, e]) => k === 'status' && /^turn /.test(e.detail)).length;

test('the start sets the mode and the model the agent offers, and says so', async () => {
  const { s, ev } = start({ permissionMode: 'acceptEdits', model: 'gemini-4-neon-high' });
  try {
    s.send('calls');
    await waitFor(() => turns(ev) >= 1, 10_000, 'turn');
    const o = outs(ev);
    assert.ok(o.some(x => x.mode === 'acceptEdits'), 'the mode, as reins names it');
    assert.ok(o.some(x => x.model === 'gemini-4-neon-high'));
    assert.ok(o.some(x => x.text === 'model gemini-4-neon-high, mode accept-edits'), JSON.stringify(o));
  } finally { s.kill(); }
});

test('tool calls show with their input and result, in order with the text', async () => {
  const { s, ev } = start();
  try {
    s.send('tools');
    await waitFor(() => turns(ev) >= 1, 10_000, 'turn');
    const o = outs(ev).filter(x => !('mode' in x && Object.keys(x).length === 1 && x.mode === 'default'));
    assert.deepEqual(o, [
      { commands: [{ name: 'plan', description: 'make a plan' }] },
      { text: 'reading' },
      { tool: { id: 'c1', name: 'Read README.md', input: { path: 'README.md' } } },
      { toolResult: { id: 'c1', ok: true, text: '# reins', truncated: false } },
      { tool: { id: 'c2', name: 'Run make', input: { command: 'make' } } },
      { toolResult: { id: 'c2', ok: false, text: '{"exitCode":2}', truncated: false } },
      { sessionTitle: 'Reading the readme' },
      { mode: 'plan' },
      { text: 'done' },
    ]);
  } finally { s.kill(); }
});

test('interrupt cancels the turn and keeps the session', async () => {
  const { s, ev } = start();
  try {
    s.send('hold');
    await waitFor(() => outs(ev).length > 0 && ev.some(([k, e]) => k === 'status' && e.status === 'running'), 10_000, 'started');
    await new Promise(r => setTimeout(r, 200));
    s.interrupt!();
    await waitFor(() => turns(ev) >= 1, 10_000, 'turn ended');
    assert.ok(outs(ev).some(x => x.note === 'stopped by you'));
    assert.ok(ev.some(([k, e]) => k === 'status' && e.detail === 'turn ended: cancelled'));
    s.send('again');
    await waitFor(() => turns(ev) >= 2, 10_000, 'second turn');
    assert.ok(outs(ev).some(x => x.text === 'hello again'));
  } finally { s.kill(); }
});

test('a mode switch maps reins modes to the agent\'s, and refuses one it lacks', async () => {
  const { s, ev } = start();
  try {
    s.setMode!('plan');
    await waitFor(() => outs(ev).some(x => x.mode === 'plan'), 10_000, 'plan');
    s.setMode!('auto');
    await waitFor(() => outs(ev).some(x => x.text === 'this agent has no auto mode'), 10_000, 'refused');
    s.setModel!('gemini-4-neon-high');
    await waitFor(() => outs(ev).some(x => x.model === 'gemini-4-neon-high'), 10_000, 'model');
  } finally { s.kill(); }
});

test('not signed in fails the start with how to sign in', async () => {
  const { s, ev } = start({}, { FAKE_RICH: '1', FAKE_AUTH: '1' });
  await waitFor(() => ev.some(([k, e]) => k === 'status' && e.status === 'failed'), 10_000, 'failed');
  assert.match(ev.find(([k, e]) => k === 'status' && e.status === 'failed')[1].detail, /agy acp --login/);
  s.kill();
});

test('the binary is found on PATH, else in the places given', () => {
  assert.equal(findBin('node', [], process.execPath.replace(/\/node$/, '')), process.execPath);
  assert.equal(findBin('no-such-bin-here', ['/nope', process.execPath], '/nowhere'), process.execPath);
  assert.equal(findBin('no-such-bin-here', [], '/nowhere'), '');
});
