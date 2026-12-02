import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readdirSync, readFileSync, statSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { configSections, loadConfig, writeConfigSections, type ConfigSections } from '../src/config.js';

const dir = () => mkdtempSync(join(tmpdir(), 'reins-cfgw-'));
const OTHERS = {
  pier: '~/gw/comet', accounts: [{ id: 'work', configDir: '~/.claude-work' }],
  newProject: { bin: '~/hd/new-project', root: '~/software/personal' },
  hermes: { enabled: true, openrouterKey: 'sk-secret' }, extra: { keep: [1, 2] },
};

test('writeConfigSections changes only what it is given, keeps every other key, mode 600, no temp left', () => {
  const d = dir(), p = join(d, 'harness.json');
  writeFileSync(p, JSON.stringify({ ...OTHERS, shell: false }), { mode: 0o644 });
  writeConfigSections(p, raw => { raw.claudeCaps = { perDayUsd: 5 }; });
  assert.deepEqual(JSON.parse(readFileSync(p, 'utf8')), { ...OTHERS, shell: false, claudeCaps: { perDayUsd: 5 } });
  assert.equal(statSync(p).mode & 0o777, 0o600);
  assert.deepEqual(readdirSync(d), ['harness.json']);
});

test('a missing harness.json is created; an unreadable one is refused and left as it was', () => {
  const d = dir(), p = join(d, 'sub', 'harness.json');
  writeConfigSections(p, raw => { raw.shell = false; });
  assert.deepEqual(JSON.parse(readFileSync(p, 'utf8')), { shell: false });
  const q = join(d, 'bad.json');
  writeFileSync(q, '{not json', { mode: 0o600 });
  assert.throws(() => writeConfigSections(q, raw => { raw.shell = false; }), /not valid JSON/);
  assert.equal(readFileSync(q, 'utf8'), '{not json');
  writeFileSync(q, '[1]', { mode: 0o600 });
  assert.throws(() => writeConfigSections(q, raw => { raw.shell = false; }), /not a JSON object/);
});

test('a harness.json that is a symlink is refused', () => {
  const d = dir(), real = join(d, 'real.json'), p = join(d, 'harness.json');
  writeFileSync(real, '{}', { mode: 0o600 });
  symlinkSync(real, p);
  assert.throws(() => writeConfigSections(p, raw => { raw.shell = false; }), /symlink/);
  assert.equal(readFileSync(real, 'utf8'), '{}');
});

test('a mutation that throws writes nothing and leaves no temp file', () => {
  const d = dir(), p = join(d, 'harness.json');
  writeFileSync(p, '{"a":1}', { mode: 0o600 });
  assert.throws(() => writeConfigSections(p, () => { throw new Error('boom'); }), /boom/);
  assert.equal(readFileSync(p, 'utf8'), '{"a":1}');
  assert.deepEqual(readdirSync(d), ['harness.json']);
});

test('configSections shows only the five editable sections, never another key', () => {
  const d = dir(), p = join(d, 'harness.json');
  writeFileSync(p, JSON.stringify({ ...OTHERS, claudeCaps: { perDayUsd: 5, warnPct: 70 }, shell: true, shellControllers: ['~zod'] }));
  assert.deepEqual(configSections(loadConfig(p, () => {})), {
    claudeCaps: { perDayUsd: 5, warnPct: 70 }, backups: null, shell: true, shellControllers: ['~zod'], autoAllowSeconds: null,
  });
});

test('every value the settings screen can write reads back through loadConfig unchanged', () => {
  const d = dir(), p = join(d, 'harness.json');
  const samples: ConfigSections[] = [
    { claudeCaps: { perSessionUsd: 2.5, perDayUsd: 10000, perSessionTokens: 1, perDayTokens: 5_000_000, warnPct: 1 },
      backups: { sshTarget: 'jo_e-1@host.example-1.com', sshPort: 1, glob: '~/reins-bak-*', keep: 100 },
      shell: true, shellControllers: ['~zod', '~mister-botter-dozzod-nisfeb'], autoAllowSeconds: 10 },
    { claudeCaps: { perDayUsd: 0.01, warnPct: 99 },
      backups: { sshTarget: 'a@b', sshPort: 65535, glob: '~/reins-bak-*', keep: 1 }, shell: false, shellControllers: [], autoAllowSeconds: 540 },
    { claudeCaps: null, backups: null, shell: false, shellControllers: ['~sampel-palnet'], autoAllowSeconds: null },
  ];
  for (const s of samples) {
    writeFileSync(p, JSON.stringify(OTHERS), { mode: 0o600 });
    writeConfigSections(p, raw => Object.assign(raw, s));
    const warned: string[] = [];
    assert.deepEqual(configSections(loadConfig(p, w => warned.push(w))), s);
    assert.deepEqual(warned, [], 'nothing dropped');
  }
});

test('loadConfig says loudly what bad input it drops', () => {
  const d = dir(), p = join(d, 'harness.json');
  writeFileSync(p, JSON.stringify({
    claudeCaps: { perDayUsd: -1, perSessionUsd: 'x', warnPct: 150, junk: 1 },
    backups: { sshTarget: 'nope', sshPort: 22, glob: '~/reins-bak-*' },
    shell: 'yes', shellControllers: ['~zod', 'nope', 5],
  }));
  const warned: string[] = [];
  const cfg = loadConfig(p, w => warned.push(w));
  assert.equal(cfg.claudeCaps, null);
  assert.equal(cfg.backups, null);
  assert.equal(cfg.shell, false);
  assert.deepEqual(cfg.shellControllers, ['~zod']);
  const all = warned.join('\n');
  for (const want of ['claudeCaps.perDayUsd', 'claudeCaps.perSessionUsd', 'claudeCaps.warnPct', 'claudeCaps.junk',
    'claudeCaps: no cap left', 'backups', 'sshTarget', 'shell', 'shellControllers']) {
    assert.ok(all.includes(want), `warns of ${want}: ${all}`);
  }
  // a missing file or absent sections warn of nothing
  const quiet: string[] = [];
  loadConfig(join(d, 'none.json'), w => quiet.push(w));
  writeFileSync(p, '{}');
  loadConfig(p, w => quiet.push(w));
  assert.deepEqual(quiet, []);
});

test('a failed directory sync after the rename is logged, never a failed write', () => {
  const d = dir(), p = join(d, 'harness.json');
  writeFileSync(p, '{}', { mode: 0o600 });
  const logged: string[] = [];
  writeConfigSections(p, raw => { raw.shell = false; }, { syncDir: () => { throw new Error('EIO'); }, log: m => logged.push(m) });
  assert.deepEqual(JSON.parse(readFileSync(p, 'utf8')), { shell: false });
  assert.match(logged.join('\n'), /EIO/);
});
