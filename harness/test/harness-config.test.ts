import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { parseConfigRequest, HARNESS_CONFIG_AGENT } from '../src/harness-config.js';
import { loadConfig, type ConfigSections } from '../src/config.js';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';
import { EchoDriver } from '../src/drivers/echo.js';
import { BackupsDriver } from '../src/backups.js';
import { ShellDriver } from '../src/drivers/shell.js';
import { CapTracker } from '../src/caps.js';

const OFF: ConfigSections = { claudeCaps: null, backups: null, shell: false, shellControllers: [], autoAllowSeconds: null };
const ON: ConfigSections = { ...OFF, shell: true, shellControllers: ['~zod'] };
const B = { sshTarget: 'neagan@foundation', sshPort: 22, glob: '~/reins-bak-*', keep: 5 };
const req = (o: unknown, cur = OFF) => parseConfigRequest(JSON.stringify(o), cur);
const err = (o: unknown, cur = OFF) => { const r = req(o, cur); return 'error' in r ? r.error : ''; };

test('get takes nothing else; set takes known sections only', () => {
  assert.deepEqual(req({ action: 'get' }), { action: 'get' });
  assert.match(err({ action: 'get', shell: true }), /unknown key "shell"/);
  assert.match(err({ action: 'drop' }), /unknown action/);
  assert.match(parseConfigRequest('nope', OFF) && (parseConfigRequest('nope', OFF) as any).error, /JSON object/);
  assert.match(err([1]), /JSON object/);
  assert.match(err({ action: 'set' }), /nothing to set/);
  assert.match(err({ action: 'set', hermes: { openrouterKey: 'x' } }), /unknown key "hermes"/);
  assert.match(err({ action: 'set', newProject: null }), /unknown key "newProject"/);
  assert.deepEqual(req({ action: 'set', claudeCaps: { perDayUsd: 5, warnPct: 70 } }),
    { action: 'set', patch: { claudeCaps: { perDayUsd: 5, warnPct: 70 } } });
  assert.deepEqual(req({ action: 'set', claudeCaps: null, backups: null }), { action: 'set', patch: { claudeCaps: null, backups: null } });
});

test('caps: known fields, sane ranges, at least one cap', () => {
  assert.match(err({ action: 'set', claudeCaps: { perDayUsd: 5, junk: 1 } }), /unknown key "claudeCaps.junk"/);
  for (const bad of [0, -1, 10000.01, '5', true]) {
    assert.match(err({ action: 'set', claudeCaps: { perDayUsd: bad } }), /claudeCaps.perDayUsd/, String(bad));
  }
  assert.match(err({ action: 'set', claudeCaps: { perSessionTokens: 1.5 } }), /claudeCaps.perSessionTokens/);
  for (const bad of [0, 100, 50.5, '80']) {
    assert.match(err({ action: 'set', claudeCaps: { perDayUsd: 1, warnPct: bad } }), /claudeCaps.warnPct/, String(bad));
  }
  assert.match(err({ action: 'set', claudeCaps: { warnPct: 80 } }), /no cap/);
  assert.match(err({ action: 'set', claudeCaps: [] }), /claudeCaps/);
});

test('backups: every field, sane values, the one glob', () => {
  assert.equal(err({ action: 'set', backups: B }), '');
  const { keep: _k, ...noKeep } = B;
  assert.match(err({ action: 'set', backups: noKeep }), /backups.keep/);
  assert.match(err({ action: 'set', backups: { ...B, extra: 1 } }), /unknown key "backups.extra"/);
  for (const t of ['nope', '-oProxyCommand=x@h', 'root@host;rm', 'root@-host', 'Root@host', 'a@', 'a b@h', 5]) {
    assert.match(err({ action: 'set', backups: { ...B, sshTarget: t } }), /backups.sshTarget/, String(t));
  }
  for (const p of [0, 65536, 22.5, '22']) assert.match(err({ action: 'set', backups: { ...B, sshPort: p } }), /backups.sshPort/);
  assert.match(err({ action: 'set', backups: { ...B, glob: '~/*' } }), /backups.glob/);
  for (const k of [0, 101, 2.5]) assert.match(err({ action: 'set', backups: { ...B, keep: k } }), /backups.keep/);
});

test('shell: on needs a confirm and a canonical controller list in the same write', () => {
  assert.match(err({ action: 'set', shell: 'yes' }), /shell must be/);
  assert.match(err({ action: 'set', shell: true, shellControllers: ['~zod'] }), /confirmShell/);
  assert.match(err({ action: 'set', shell: true, confirmShell: true }), /shellControllers/);
  assert.match(err({ action: 'set', shell: true, confirmShell: true, shellControllers: [] }), /shellControllers/);
  assert.match(err({ action: 'set', shell: true, confirmShell: true, shellControllers: ['~doznec'] }), /not a canonical ship/);
  assert.match(err({ action: 'set', shell: true, confirmShell: true, shellControllers: ['~zod', '~zod'] }), /twice/);
  const many = Array.from({ length: 17 }, () => '~zod');
  assert.match(err({ action: 'set', shellControllers: many }), /at most 16/);
  assert.match(err({ action: 'set', confirmShell: true }), /confirmShell/);
  assert.match(err({ action: 'set', shell: false, confirmShell: true }), /confirmShell/);
  assert.deepEqual(req({ action: 'set', shell: true, confirmShell: true, shellControllers: ['~zod'] }),
    { action: 'set', patch: { shell: true, shellControllers: ['~zod'] } });
  // already on: no confirm, but no empty list either
  assert.equal(err({ action: 'set', shellControllers: ['~nec'] }, ON), '');
  assert.match(err({ action: 'set', shellControllers: [] }, ON), /shellControllers/);
  assert.equal(err({ action: 'set', shell: false, shellControllers: [] }, ON), '');
  assert.equal(err({ action: 'set', shell: false }, ON), '');
});

const until = async (ok: () => boolean, ms = 5000) => {
  const end = Date.now() + ms;
  while (!ok()) { if (Date.now() > end) throw new Error('timed out'); await sleep(10); }
};

// a harness on a temp config, as the ship would drive it
async function rig(opts: { cfg?: object; drivers?: any[]; caps?: CapTracker } = {}) {
  const dir = mkdtempSync(join(tmpdir(), 'reins-hcfg-'));
  const cfgPath = join(dir, 'harness.json');
  writeFileSync(cfgPath, JSON.stringify({ hermes: { openrouterKey: 'sk-or-SECRET' }, newProject: { bin: '/x', root: '/y' }, ...opts.cfg }), { mode: 0o600 });
  const ship = new FakeShip();
  await ship.listen();
  const stateFile = join(dir, 'harness-sessions.json');
  const harness = new Harness(ship.sockPath, [new EchoDriver(), ...(opts.drivers ?? [])],
    { reconnectMs: 50, cfg: loadConfig(cfgPath, () => {}), cfgPath, stateFile, caps: opts.caps });
  await harness.start();
  const evs = () => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
  await until(() => evs().some((e: any) => e.type === 'hello'));
  let n = 0;
  const run = async (o: object, owner = true) => {
    const sid = { controller: '~zod', key: `0v${++n}` };
    ship.sendReq(`r${n}`, { action: 'start', sid, agentId: HARNESS_CONFIG_AGENT, cwd: '', opts: JSON.stringify(o), ...(owner ? { owner: true } : {}) });
    await until(() => {
      const mine = evs().filter((e: any) => e.sid?.key === sid.key);
      const st = mine.filter((e: any) => e.type === 'status').at(-1);
      if (!st || (st.status !== 'done' && st.status !== 'failed')) return false;
      if (st.status === 'failed') return true;
      return mine.filter((e: any) => e.type === 'output').some((e: any) => JSON.parse(e.content).harnessConfig);
    });
    const mine = evs().filter((e: any) => e.sid?.key === sid.key);
    const out = mine.filter((e: any) => e.type === 'output').map((e: any) => JSON.parse(e.content)).find((c: any) => c.harnessConfig);
    return { out, status: mine.filter((e: any) => e.type === 'status').at(-1) };
  };
  const file = () => JSON.parse(readFileSync(cfgPath, 'utf8'));
  const done = async () => { await harness.stop(); await ship.close(); };
  return { harness, ship, evs, run, file, done, stateFile, cfgPath };
}

test('the harness lists harness-config and refuses a start the desk did not vouch for as the owner', async () => {
  const r = await rig();
  try {
    const hello = r.evs().find((e: any) => e.type === 'hello');
    assert.ok(hello.agents.some((a: any) => a.id === HARNESS_CONFIG_AGENT));
    const before = readFileSync(r.cfgPath, 'utf8');
    const { out, status } = await r.run({ action: 'set', claudeCaps: { perDayUsd: 5 } }, false);
    assert.equal(out, undefined);
    assert.equal(status.status, 'failed');
    assert.match(status.detail, /owner/);
    assert.equal(readFileSync(r.cfgPath, 'utf8'), before);
    assert.match((await r.run({ action: 'get' }, false)).status.detail, /owner/);
  } finally { await r.done(); }
});

test('get returns only the five sections, never a secret or another key', async () => {
  const r = await rig({ cfg: { claudeCaps: { perDayUsd: 5 } } });
  try {
    const { out, status } = await r.run({ action: 'get' });
    assert.equal(status.status, 'done');
    assert.deepEqual(out, { harnessConfig: { claudeCaps: { perDayUsd: 5 }, backups: null, shell: false, shellControllers: [], autoAllowSeconds: null }, applied: [], restart: [] });
    const wire = JSON.stringify(r.ship.received);
    assert.ok(!wire.includes('sk-or-SECRET') && !wire.includes('newProject'));
  } finally { await r.done(); }
});

test('set writes the file, keeps other keys, and applies caps and backups live', async () => {
  const caps = new CapTracker({});
  const backups = new BackupsDriver(null);
  const r = await rig({ caps, drivers: [backups] });
  try {
    assert.ok(!r.evs().find((e: any) => e.type === 'hello').agents.some((a: any) => a.id === 'backups'));
    const { out, status } = await r.run({ action: 'set', claudeCaps: { perDayUsd: 5, warnPct: 70 }, backups: B });
    assert.equal(status.status, 'done', status.detail);
    assert.deepEqual(out.applied.sort(), ['backups', 'claudeCaps']);
    assert.deepEqual(out.restart, []);
    assert.deepEqual(out.harnessConfig.claudeCaps, { perDayUsd: 5, warnPct: 70 });
    const f = r.file();
    assert.equal(f.hermes.openrouterKey, 'sk-or-SECRET');
    assert.deepEqual(f.backups, B);
    assert.deepEqual(caps.caps, { perDayUsd: 5, warnPct: 70 });
    await until(() => r.evs().some((e: any) => e.type === 'inventory' && e.agents.some((a: any) => a.id === 'backups')));
    const inv = r.evs().filter((e: any) => e.type === 'inventory').at(-1);
    assert.ok(inv.agents.some((a: any) => a.id === 'backups'), 'backups offered at once');
    // removing them
    const off = await r.run({ action: 'set', claudeCaps: null, backups: null });
    assert.equal(off.status.status, 'done');
    assert.equal(r.file().claudeCaps, undefined);
    assert.equal(r.file().backups, undefined);
    assert.equal(caps.enabled, false);
  } finally { await r.done(); }
});

test('caps are not reported applied where no Claude cap tracker runs', async () => {
  const r = await rig();
  try {
    const { out } = await r.run({ action: 'set', claudeCaps: { perDayUsd: 5 } });
    assert.deepEqual(out.applied, []);
    assert.deepEqual(out.restart, ['claudeCaps']);
  } finally { await r.done(); }
});

test('a refused set writes nothing', async () => {
  const r = await rig();
  try {
    const before = readFileSync(r.cfgPath, 'utf8');
    const { status } = await r.run({ action: 'set', claudeCaps: { perDayUsd: -5 } });
    assert.equal(status.status, 'failed');
    assert.match(status.detail, /claudeCaps.perDayUsd/);
    assert.equal(readFileSync(r.cfgPath, 'utf8'), before);
  } finally { await r.done(); }
});

test('shell on without a shell driver needs a restart; off applies live and refuses new shells', async () => {
  const r = await rig();
  try {
    const on = await r.run({ action: 'set', shell: true, confirmShell: true, shellControllers: ['~zod'] });
    assert.equal(on.status.status, 'done', on.status.detail);
    assert.deepEqual(on.out.restart.sort(), ['shell', 'shellControllers']);
    assert.equal(r.file().shell, true);
  } finally { await r.done(); }
  const shell = new ShellDriver(['~zod']);
  const s = await rig({ cfg: { shell: true, shellControllers: ['~zod'] }, drivers: [shell] });
  try {
    const off = await s.run({ action: 'set', shell: false });
    assert.deepEqual(off.out.applied, ['shell']);
    assert.deepEqual(off.out.restart, []);
    const sid = { controller: '~zod', key: '0v99' };
    s.ship.sendReq('rs', { action: 'start', sid, agentId: 'shell', cwd: tmpdir(), opts: '{"shell":true}', protocol: 99 });
    await until(() => s.evs().some((e: any) => e.type === 'status' && e.sid?.key === '0v99' && e.status === 'failed'));
    const st = s.evs().filter((e: any) => e.type === 'status' && e.sid.key === '0v99').at(-1);
    assert.equal(st.status, 'failed');
    assert.match(st.detail, /turned off/);
    // and back on: the driver is still registered, so no restart
    const back = await s.run({ action: 'set', shell: true, confirmShell: true, shellControllers: ['~nec'] });
    assert.deepEqual(back.out.applied.sort(), ['shell', 'shellControllers']);
    assert.deepEqual(back.out.restart, []);
  } finally { await s.done(); }
});

test('a harness-config session is never kept for a resume', async () => {
  const r = await rig();
  try {
    await r.run({ action: 'get' });
    const kept = existsSync(r.stateFile) ? readFileSync(r.stateFile, 'utf8') : '';
    assert.ok(!kept.includes(HARNESS_CONFIG_AGENT));
  } finally { await r.done(); }
});
