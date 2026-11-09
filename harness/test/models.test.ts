import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { CLAUDE_MODELS, modelsFrom } from '../src/models.js';
import { isModel } from '../src/driver.js';
import { loadConfig } from '../src/config.js';
import { ClaudeCodeDriver } from '../src/drivers/claude-code.js';

test('the built-in list starts with default and every id is one a session takes', () => {
  assert.equal(CLAUDE_MODELS[0].id, 'default');
  assert.ok(CLAUDE_MODELS.some(m => m.id === 'claude-fable-5-2'));
  for (const m of CLAUDE_MODELS) assert.ok(isModel(m.id), m.id);
  assert.equal(new Set(CLAUDE_MODELS.map(m => m.id)).size, CLAUDE_MODELS.length);
});

test('claudeModels replaces the list: bad entries dropped, duplicates once, default kept first', () => {
  const warns: string[] = [];
  const got = modelsFrom([
    { id: 'claude-fable-6', label: ' Fable 6 ' },
    { id: 'gpt-4', label: 'nope' },
    { id: 'claude-opus-5-5', label: '' },
    { id: 'claude-fable-6', label: 'again' },
    { id: 'default', label: 'Whatever the SDK says' },
  ], w => warns.push(w));
  assert.deepEqual(got, [{ id: 'default', label: 'Whatever the SDK says' }, { id: 'claude-fable-6', label: 'Fable 6' }]);
  assert.equal(warns.length, 2);
  // no default listed: the built-in one leads
  assert.deepEqual(modelsFrom([{ id: 'claude-x-1', label: 'X' }], () => {})?.map(m => m.id), ['default', 'claude-x-1']);
  // unset, not a list, or nothing usable: the built-in list (null)
  assert.equal(modelsFrom(undefined, () => {}), null);
  assert.equal(modelsFrom({ id: 'claude-x' }, () => {}), null);
  assert.equal(modelsFrom([{ id: 'nope', label: 'x' }], () => {}), null);
});

test('harness.json claudeModels loads into the config', () => {
  const p = join(mkdtempSync(join(tmpdir(), 'reins-models-')), 'harness.json');
  writeFileSync(p, JSON.stringify({ claudeModels: [{ id: 'claude-fable-6', label: 'Fable 6' }] }));
  assert.deepEqual(loadConfig(p).claudeModels?.map(m => m.id), ['default', 'claude-fable-6']);
  writeFileSync(p, JSON.stringify({}));
  assert.equal(loadConfig(p).claudeModels, null);
});

test('the claude-code agent advertises its models in its meta', async () => {
  const [plain] = await new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }]).discover();
  assert.deepEqual(JSON.parse(plain.meta).models, CLAUDE_MODELS);
  const mine = [{ id: 'default', label: 'Default' }, { id: 'claude-x-1', label: 'X' }];
  const [own] = await new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], undefined, null, undefined, undefined, mine).discover();
  assert.deepEqual(JSON.parse(own.meta).models, mine);
});
