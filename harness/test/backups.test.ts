import test from 'node:test';
import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { parseBackups, validBackupName, pruneSelection, backupsConfig, BackupsSession, BACKUPS_AGENT, BackupsDriver } from '../src/backups.js';
import { loadConfig } from '../src/config.js';
import type { Run } from '../src/reports.js';

const cfg = { sshTarget: 'sneagan@45.33.75.69', sshPort: 4141, glob: '~/reins-bak-*', keep: 5 };

test('du output becomes backups, newest first; odd names are dropped', () => {
  const out = [
    '812\t/home/sneagan/reins-bak-20261012-0915-pre-p1',
    '799\t/home/sneagan/reins-bak-20261013-1402-pre-r2',
    '5\t/home/sneagan/reins-bak-evil; rm -rf ~',
    '7\t/home/sneagan/reins-bak-20261013-1402-../../x',
    'du: cannot access \'/home/sneagan/reins-bak-*\': No such file or directory',
  ].join('\n');
  assert.deepEqual(parseBackups(out), [
    { name: 'reins-bak-20261013-1402-pre-r2', date: '2026-10-13 14:02', sizeMb: 799 },
    { name: 'reins-bak-20261012-0915-pre-p1', date: '2026-10-12 09:15', sizeMb: 812 },
  ]);
  assert.deepEqual(parseBackups(''), []);
});

test('only well-formed backup names pass', () => {
  assert.ok(validBackupName('reins-bak-20261013-1402-pre-r2'));
  for (const bad of ['reins-bak-20261013-1402-', 'reins-bak-2026101-1402-x', '../reins-bak-20261013-1402-x',
    'reins-bak-20261013-1402-x/..', 'reins-bak-20261013-1402-a b', 'reins-bak-20261013-1402-X', 'reins-bak-*', '']) {
    assert.equal(validBackupName(bad), false, bad);
  }
});

test('prune keeps the newest and names the rest', () => {
  const bs = ['0101', '0202', '0303', '0404', '0505', '0606', '0707'].map((d, i) =>
    ({ name: `reins-bak-2026${d}-1200-t${i}`, date: '', sizeMb: 1 }));
  assert.deepEqual(pruneSelection(bs, 5), ['reins-bak-20260202-1200-t1', 'reins-bak-20260101-1200-t0']);
  assert.deepEqual(pruneSelection(bs.slice(0, 3), 5), []);
  assert.deepEqual(pruneSelection(bs, 0), [], 'keep below 1 prunes nothing');
});

test('the config is off unless whole and sane', () => {
  assert.deepEqual(backupsConfig({ backups: cfg }), cfg);
  assert.equal(backupsConfig({}), null);
  assert.equal(backupsConfig({ backups: { ...cfg, sshTarget: 'x@y; rm' } }), null);
  assert.equal(backupsConfig({ backups: { ...cfg, glob: '~/*' } }), null);
  assert.equal(backupsConfig({ backups: { ...cfg, sshPort: 'x' } }), null);
  assert.equal(BACKUPS_AGENT, 'backups');
});

function runner(du: string, calls: string[][]) {
  const run: Run = async (cmd, args) => {
    calls.push([cmd, ...args]);
    return { stdout: args.at(-1)?.startsWith('du ') ? du : '' };
  };
  return run;
}

function collect(s: BackupsSession) {
  const out: any[] = []; const status: any[] = [];
  s.events.on('output', (e: any) => out.push(JSON.parse(e.content)));
  s.events.on('status', (e: any) => status.push(e));
  return { out, status };
}

const du = Array.from({ length: 7 }, (_, i) => `10\t/h/reins-bak-2026010${i + 1}-1200-t${i}`).join('\n');

test('list runs the fixed remote du over BatchMode ssh', async () => {
  const calls: string[][] = [];
  const s = new BackupsSession(JSON.stringify({ action: 'list' }), cfg, runner(du, calls));
  const { out, status } = collect(s);
  await sleep(20);
  assert.deepEqual(calls, [['ssh', '-o', 'BatchMode=yes', '-o', 'ConnectTimeout=10', '-p', '4141', 'sneagan@45.33.75.69',
    'du -sm ~/reins-bak-*']]);
  assert.equal(out.at(-1).backups.length, 7);
  assert.equal(status.at(-1).status, 'done');
});

test('prune removes only validated names, never a glob', async () => {
  const calls: string[][] = [];
  const s = new BackupsSession(JSON.stringify({ action: 'prune' }), cfg, runner(du, calls));
  const { out, status } = collect(s);
  await sleep(20);
  const rm = calls.find(c => c.at(-1)!.startsWith('rm '))!;
  assert.equal(rm.at(-1), 'rm -rf -- ~/reins-bak-20260102-1200-t1 ~/reins-bak-20260101-1200-t0');
  assert.ok(!rm.at(-1)!.includes('*'));
  assert.deepEqual(out.at(-1).pruned, ['reins-bak-20260102-1200-t1', 'reins-bak-20260101-1200-t0']);
  assert.equal(out.at(-1).backups.length, 5);
  assert.equal(status.at(-1).status, 'done');
});

test('nothing to prune runs no rm; disabled or unknown actions fail', async () => {
  const calls: string[][] = [];
  const few = '10\t/h/reins-bak-20260101-1200-a';
  collect(new BackupsSession(JSON.stringify({ action: 'prune' }), cfg, runner(few, calls)));
  await sleep(20);
  assert.ok(!calls.some(c => c.at(-1)!.startsWith('rm ')));
  const off = collect(new BackupsSession(JSON.stringify({ action: 'list' }), null, runner(du, calls)));
  const odd = collect(new BackupsSession(JSON.stringify({ action: 'drop-tables' }), cfg, runner(du, calls)));
  await sleep(20);
  assert.equal(off.status.at(-1).status, 'failed');
  assert.match(off.status.at(-1).detail, /not set up/);
  assert.equal(odd.status.at(-1).status, 'failed');
});

test('the backups agent is advertised only where harness.json sets it up', async () => {
  const { mkdtempSync, writeFileSync } = await import('node:fs');
  const { join } = await import('node:path');
  const { tmpdir } = await import('node:os');
  const dir = mkdtempSync(join(tmpdir(), 'reins-bak-cfg-'));
  writeFileSync(join(dir, 'on.json'), JSON.stringify({ backups: cfg }));
  writeFileSync(join(dir, 'off.json'), JSON.stringify({}));
  assert.deepEqual(loadConfig(join(dir, 'on.json')).backups, cfg);
  assert.equal(loadConfig(join(dir, 'off.json')).backups, null);
  const agents = await new BackupsDriver(cfg).discover();
  assert.deepEqual(agents.map(a => a.id), ['backups']);
});

test('a prune never acts on a listing cut short by ssh; du exit 1 still counts', async () => {
  const fail = (code: number, extra: object = {}): Run => async (_cmd, args) => {
    if (args.at(-1)?.startsWith('du ')) throw Object.assign(new Error('ssh'), { code, stdout: du, ...extra });
    calls.push(['rm', ...args]);
    return { stdout: '' };
  };
  const calls: string[][] = [];
  const dropped = collect(new BackupsSession(JSON.stringify({ action: 'prune' }), cfg, fail(255)));
  const timedOut = collect(new BackupsSession(JSON.stringify({ action: 'prune' }), cfg, fail(1, { killed: true })));
  await sleep(20);
  assert.equal(calls.length, 0);
  assert.equal(dropped.status.at(-1).status, 'failed');
  assert.equal(timedOut.status.at(-1).status, 'failed');
  collect(new BackupsSession(JSON.stringify({ action: 'prune' }), cfg, fail(1)));
  await sleep(20);
  assert.equal(calls.length, 1); // du's own exit 1 keeps what it printed
});
