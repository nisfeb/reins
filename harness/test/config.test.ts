import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir, homedir } from 'node:os';
import { join } from 'node:path';
import { loadConfig } from '../src/config.js';

test('missing file gives defaults with one account at ~/.claude', () => {
  const cfg = loadConfig(join(tmpdir(), 'nope-reins.json'));
  assert.deepEqual(cfg.accounts, [{ id: 'default', configDir: join(homedir(), '.claude') }]);
  assert.equal(cfg.hermes.enabled, false);
  assert.equal(cfg.fleet, null);
});

test('reads accounts, roots, fleet and hermes, expanding ~', () => {
  const dir = mkdtempSync(join(tmpdir(), 'reins-cfg-'));
  const p = join(dir, 'harness.json');
  writeFileSync(p, JSON.stringify({
    accounts: [{ id: 'work', configDir: '~/.claude-work' }],
    projectRoots: ['~/software/personal'],
    fleet: { bin: '~/f/fleet', sets: { 'personal/reins': 'reins' } },
    hermes: { enabled: true, dailyCapUsd: 5, openrouterKey: '' },
  }));
  const cfg = loadConfig(p);
  assert.equal(cfg.accounts[0].configDir, join(homedir(), '.claude-work'));
  assert.equal(cfg.projectRoots[0], join(homedir(), 'software/personal'));
  assert.equal(cfg.fleet?.bin, join(homedir(), 'f/fleet'));
  assert.equal(cfg.hermes.bin, 'hermes');
  assert.equal(cfg.hermes.dailyCapUsd, 5);
});

test('an account may carry an email (for a token login); anything but a string is dropped', async () => {
  const { mkdtempSync, writeFileSync } = await import('node:fs');
  const { tmpdir } = await import('node:os');
  const { join } = await import('node:path');
  const p = join(mkdtempSync(join(tmpdir(), 'reins-cfg-')), 'harness.json');
  writeFileSync(p, JSON.stringify({ accounts: [
    { id: 'claude1', configDir: '/c/1', email: 'busy@x.io' }, { id: 'claude2', configDir: '/c/2', email: 7 },
  ] }));
  const cfg = loadConfig(p, () => {});
  assert.deepEqual(cfg.accounts, [{ id: 'claude1', configDir: '/c/1', email: 'busy@x.io' }, { id: 'claude2', configDir: '/c/2' }]);
});
