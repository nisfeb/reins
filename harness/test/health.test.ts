import test from 'node:test';
import assert from 'node:assert/strict';
import { Reporter } from '../src/reporter.js';
import { loadConfig } from '../src/config.js';
import { pierMb, cometStatus, machineReport, type Run } from '../src/reports.js';
import { loadavg } from 'node:os';

const cfg = { ...loadConfig('/nonexistent'), projectRoots: [] };

function runner(table: Record<string, { stdout?: string; code?: number; enoent?: boolean }>) {
  const calls: string[] = [];
  const run: Run = async (cmd, args) => {
    const key = `${cmd} ${args.join(' ')}`;
    calls.push(key);
    const r = table[cmd];
    if (!r || r.enoent) throw Object.assign(new Error('spawn ENOENT'), { code: 'ENOENT' });
    if (r.code) throw Object.assign(new Error('exit'), { code: r.code, stdout: r.stdout ?? '' });
    return { stdout: r.stdout ?? '' };
  };
  return { run, calls };
}

test('pierMb reads du -sm; 0 without a pier or on failure', async () => {
  const { run, calls } = runner({ du: { stdout: '1234\t/p\n' } });
  assert.equal(await pierMb('/p', run), 1234);
  assert.deepEqual(calls, ['du -sm /p']);
  assert.equal(await pierMb(undefined, run), 0);
  assert.equal(await pierMb('/p', runner({}).run), 0);
});

test('pierMb measures the pier a ~/piers symlink points at, not the link', async () => {
  const { mkdtempSync, writeFileSync, symlinkSync, rmSync } = await import('node:fs');
  const { join } = await import('node:path');
  const { tmpdir } = await import('node:os');
  const dir = mkdtempSync(join(tmpdir(), 'reins-pier-'));
  try {
    const real = join(dir, 'real-pier');
    (await import('node:fs')).mkdirSync(real);
    writeFileSync(join(real, 'loom'), Buffer.alloc(3 * 1024 * 1024, 1));
    const link = join(dir, 'piers-link');
    symlinkSync(real, link);
    // du on the link itself reports the link, about nothing
    assert.ok(await pierMb(link) >= 3, 'the size of what the link points at');
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('cometStatus is what systemctl prints, even on a non-zero exit; empty without systemctl', async () => {
  assert.equal(await cometStatus(runner({ systemctl: { stdout: 'active\n' } }).run), 'active');
  assert.equal(await cometStatus(runner({ systemctl: { stdout: 'inactive\n', code: 3 } }).run), 'inactive');
  assert.equal(await cometStatus(runner({}).run), '');
  const { run, calls } = runner({ systemctl: { stdout: 'active' } });
  await cometStatus(run);
  assert.deepEqual(calls, ['systemctl --user is-active reins-comet']);
});

test('the machine report carries pier size, harness uptime and comet status', async () => {
  const sent: Array<[string, any]> = [];
  const { run } = runner({ du: { stdout: '2048\t/pier' }, systemctl: { stdout: 'active\n' } });
  let now = 1_000_000;
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0,
    { pier: '/pier', run, now: () => now });
  now += 90_500;
  await r.refreshHealth();
  r.sendMachine();
  const m = sent.at(-1)![1];
  assert.equal(sent.at(-1)![0], 'machine');
  assert.equal(m.pierMb, 2048);
  assert.equal(m.uptimeS, 90);
  assert.equal(m.comet, 'active');
  assert.ok(Number.isInteger(m.diskFreeMb) && Number.isInteger(m.memFreeMb));
});

test('before any refresh the report still has the health fields', () => {
  const sent: Array<[string, any]> = [];
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0, { run: runner({}).run });
  r.sendMachine();
  const m = sent.at(-1)![1];
  assert.equal(m.pierMb, 0);
  assert.equal(m.comet, '');
  assert.equal(typeof m.uptimeS, 'number');
});

test('the pier is measured at most every five minutes', async () => {
  const { run, calls } = runner({ du: { stdout: '1\t/p' }, systemctl: { stdout: 'active' } });
  let now = 0;
  const r = new Reporter(() => {}, cfg, () => 0, { pier: '/p', run, now: () => now });
  await r.refreshHealth();
  now += 60_000;
  await r.refreshHealth();
  assert.equal(calls.filter(c => c.startsWith('du')).length, 1);
  now += 300_000;
  await r.refreshHealth();
  assert.equal(calls.filter(c => c.startsWith('du')).length, 2);
  assert.equal(calls.filter(c => c.startsWith('systemctl')).length, 3);
});

test('load1 is the 1-minute load x100, an integer', () => {
  const before = loadavg()[0];
  const r = machineReport([], 0, () => '');
  const after = loadavg()[0];
  assert.ok(Number.isInteger(r.load1));
  assert.ok(r.load1 >= Math.floor(Math.min(before, after) * 100) - 1 && r.load1 <= Math.ceil(Math.max(before, after) * 100) + 1);
});

test('sendWatchdog runs probe script when checks.json exists and forces host role', async () => {
  const { mkdtempSync, writeFileSync, rmSync } = await import('node:fs');
  const { join } = await import('node:path');
  const { tmpdir } = await import('node:os');
  const dir = mkdtempSync(join(tmpdir(), 'reins-wd-'));
  try {
    const cfgFile = join(dir, 'checks.json');
    const scriptFile = join(dir, 'probe.py');
    writeFileSync(cfgFile, '{}');
    writeFileSync(scriptFile, '#!/usr/bin/env python3\n');
    const sent: Array<[string, any]> = [];
    const { run, calls } = runner({
      python3: { stdout: JSON.stringify({ name: 'foundation', role: 'watcher', intervalS: 60, checks: [{ id: 'disk', name: 'Disk', severity: 'critical', status: 'ok', detail: '40% used', latencyMs: 1 }] }) },
    });
    const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0,
      { run, checksConfig: cfgFile, probeScript: scriptFile });
    await r.sendWatchdog();
    assert.equal(calls.length, 1);
    assert.ok(calls[0].includes('--once'));
    assert.equal(sent.length, 1);
    assert.equal(sent[0][0], 'watchdog');
    assert.equal(sent[0][1].role, 'host');
    assert.equal(sent[0][1].checks[0].id, 'disk');
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
