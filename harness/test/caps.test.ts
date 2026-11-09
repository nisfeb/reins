import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, mkdtempSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { waitFor } from './wait.js';
import { CapTracker } from '../src/caps.js';
import { ClaudeCodeDriver } from '../src/drivers/claude-code.js';
import { loadConfig } from '../src/config.js';

const file = () => join(mkdtempSync(join(tmpdir(), 'reins-caps-')), 'claude-spend.json');
let clock = new Date(2026, 9, 13, 10, 0, 0);
const now = () => clock;
// the day's spend in whole cents has reached [cents]
const spent = (t: CapTracker, cents: number) => () => Math.round(t.today().usd * 100) >= cents;

test('the config takes optional Claude caps', () => {
  const p = file().replace('claude-spend.json', 'harness.json');
  writeFileSync(p, JSON.stringify({ claudeCaps: { perDayUsd: 5, perSessionTokens: 100000, junk: 'x' } }));
  assert.deepEqual(loadConfig(p).claudeCaps, { perDayUsd: 5, perSessionTokens: 100000 });
  writeFileSync(p, '{}');
  assert.equal(loadConfig(p).claudeCaps, null);
});

test('spend adds up across turns and sessions, persists privately, and resets at local midnight', () => {
  const f = file();
  clock = new Date(2026, 9, 13, 10, 0, 0);
  const t = new CapTracker({ perDayUsd: 5 }, f, now);
  t.afterTurn(t.session(), 1.25, 1000);
  t.afterTurn(t.session(), 0.5, 500);
  assert.deepEqual(t.today(), { usd: 1.75, tokens: 1500 });
  assert.equal(statSync(f).mode & 0o777, 0o600);
  // a restart reads it back
  assert.deepEqual(new CapTracker({ perDayUsd: 5 }, f, now).today(), { usd: 1.75, tokens: 1500 });
  clock = new Date(2026, 9, 14, 0, 0, 1);
  assert.deepEqual(new CapTracker({ perDayUsd: 5 }, f, now).today(), { usd: 0, tokens: 0 });
});

test('80% is noted once per cap, daily once a day, session once a session', () => {
  clock = new Date(2026, 9, 13, 10, 0, 0);
  const t = new CapTracker({ perDayUsd: 5, perSessionUsd: 2 }, file(), now);
  const s = t.session();
  assert.deepEqual(t.afterTurn(s, 1.7, 0), ['80% of the session cap ($1.70 of $2.00)']);
  assert.deepEqual(t.afterTurn(s, 0.1, 0), []);
  const s2 = t.session();
  assert.deepEqual(t.afterTurn(s2, 2.2, 0), ['80% of the daily cap ($4.00 of $5.00)', '100% of the session cap ($2.20 of $2.00)']);
  assert.deepEqual(t.afterTurn(s2, 0.01, 0), []);
  const tok = new CapTracker({ perDayTokens: 100_000 }, file(), now);
  assert.deepEqual(tok.afterTurn(tok.session(), 0, 85_000), ['80% of the daily token cap (85.0k of 100.0k)']);
});

test('over a cap new turns are refused until the session overrides it', () => {
  clock = new Date(2026, 9, 13, 10, 0, 0);
  const t = new CapTracker({ perDayUsd: 5 }, file(), now);
  const s = t.session();
  assert.equal(t.refusal(s), null);
  t.afterTurn(s, 5.12, 0);
  assert.equal(t.refusal(s), 'over the daily cap ($5.12 of $5.00); send /override-cap to go on in this session');
  assert.match(t.refusal(t.session())!, /over the daily cap/);   // every session, it is daily
  s.overridden = true;
  assert.equal(t.refusal(s), null);
  assert.equal(new CapTracker({}, file(), now).refusal(new CapTracker({}, file(), now).session()), null);
});

test('the snapshot for the machine report carries caps and spend', () => {
  clock = new Date(2026, 9, 13, 10, 0, 0);
  const t = new CapTracker({ perDayUsd: 5, perSessionUsd: 1 }, file(), now);
  t.afterTurn(t.session(), 1.234567, 4200);
  assert.deepEqual(t.snapshot(), { perDayUsd: 5, perSessionUsd: 1, todayUsd: 1.234567, todayTokens: 4200, day: '2026-10-13' });
});

// the driver: a fake query that yields a result per prompt
function turnQuery(seen: string[], cost: () => number) {
  return ({ prompt }: any) => (async function* () {
    let total = 0;
    for await (const m of prompt) {
      seen.push(m.message.content[0].text);
      total += cost();
      yield { type: 'result', subtype: 'success', total_cost_usd: total, usage: { input_tokens: 10, output_tokens: 10, cache_read_input_tokens: 0 } };
    }
  })();
}

test('the driver notes 80%, refuses a turn over the cap without killing, and goes on after /override-cap', async () => {
  clock = new Date(2026, 9, 13, 10, 0, 0);
  const t = new CapTracker({ perDayUsd: 1 }, file(), now);
  const seen: string[] = [];
  const d = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], turnQuery(seen, () => 0.45) as any, t);
  const s = d.start({ controller: '~zod', key: '0v1' }, 'claude-code', '/tmp', '{}');
  const outs: any[] = []; const st: any[] = [];
  s.events.on('output', (e: any) => outs.push(JSON.parse(e.content)));
  s.events.on('status', (e: any) => st.push(e));
  try {
    s.send('one'); await waitFor(spent(t, 45));
    s.send('two'); await waitFor(spent(t, 90));
    await waitFor(() => outs.some(o => o.note === '80% of the daily cap ($0.90 of $1.00)'));
    s.send('three'); await waitFor(spent(t, 135));        // $1.35: over, and this turn ran
    s.send('four');                                         // refused
    await waitFor(() => outs.some(o => o.action === 'override-cap'));
    assert.deepEqual(seen, ['one', 'two', 'three']);
    const refused = outs.find(o => o.action === 'override-cap');
    assert.match(refused.note, /over the daily cap \(\$1\.35 of \$1\.00\)/);
    // the refusal is a note only: the status stays as it was
    assert.ok(!st.some(x => /refused/.test(x.detail ?? '')));
    assert.ok(!st.some(x => x.status === 'killed' || x.status === 'failed'));
    s.overrideCap!();
    await waitFor(() => outs.some(o => o.note === 'cost cap overridden for this session'));
    s.send('five'); await waitFor(() => seen.length === 4);
    assert.deepEqual(seen, ['one', 'two', 'three', 'five']);
  } finally { s.kill(); }
});

test('a session started with overrideCap is not refused', async () => {
  clock = new Date(2026, 9, 13, 10, 0, 0);
  const t = new CapTracker({ perDayUsd: 0.01 }, file(), now);
  t.afterTurn(t.session(), 1, 0);
  const seen: string[] = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], turnQuery(seen, () => 0.1) as any, t)
    .start({ controller: '~zod', key: '0v1' }, 'claude-code', '/tmp', JSON.stringify({ overrideCap: true }));
  try {
    s.send('go'); await waitFor(() => seen.length > 0);
    assert.deepEqual(seen, ['go']);
  } finally { s.kill(); }
});

test('the claude-code descriptor carries the caps snapshot', async () => {
  clock = new Date(2026, 9, 13, 10, 0, 0);
  const t = new CapTracker({ perDayUsd: 5 }, file(), now);
  const [desc] = await new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], (() => {}) as any, t).discover();
  const { models: _m, features: _f, ...meta } = JSON.parse(desc.meta);
  assert.deepEqual(meta, { accounts: ['a'], caps: { perDayUsd: 5, todayUsd: 0, todayTokens: 0, day: '2026-10-13' } });
  const [plain] = await new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }]).discover();
  const { models: _p, features: _g, ...plainMeta } = JSON.parse(plain.meta);
  assert.deepEqual(plainMeta, { accounts: ['a'] });
});

test('rapid sends cannot slip past a cap: each queued turn is checked when its turn comes', async () => {
  clock = new Date(2026, 9, 13, 10, 0, 0);
  const t = new CapTracker({ perDayUsd: 1 }, file(), now);
  const seen: string[] = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], turnQuery(seen, () => 0.6) as any, t)
    .start({ controller: '~zod', key: '0v1' }, 'claude-code', '/tmp', '{}');
  const outs: any[] = [];
  s.events.on('output', (e: any) => outs.push(JSON.parse(e.content)));
  try {
    s.send('a'); s.send('b'); s.send('c'); s.send('d');
    await waitFor(() => outs.filter(o => o.action === 'override-cap').length >= 2);
    assert.deepEqual(seen, ['a', 'b']);          // b ran ($1.20 now), c and d refused
    assert.equal(outs.filter(o => o.action === 'override-cap').length, 2);
  } finally { s.kill(); }
});

test('cache writes count toward the token total', async () => {
  clock = new Date(2026, 9, 13, 10, 0, 0);
  const t = new CapTracker({ perDayTokens: 1_000_000 }, file(), now);
  const q = ({ prompt }: any) => (async function* () {
    for await (const _m of prompt) {
      yield { type: 'result', subtype: 'success', total_cost_usd: 0,
        usage: { input_tokens: 1, output_tokens: 2, cache_read_input_tokens: 3, cache_creation_input_tokens: 4 } };
    }
  })();
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], q as any, t).start({ controller: '~zod', key: '0v1' }, 'claude-code', '/tmp', '{}');
  try {
    s.send('x'); await waitFor(() => t.today().tokens > 0);
    assert.equal(t.today().tokens, 10);
  } finally { s.kill(); }
});

test('warnPct moves the early note from 80%', () => {
  clock = new Date(2026, 9, 13, 10, 0, 0);
  const t = new CapTracker({ perDayUsd: 10, warnPct: 50 }, file(), now);
  assert.deepEqual(t.afterTurn(t.session(), 5, 0), ['50% of the daily cap ($5.00 of $10.00)']);
  assert.equal(new CapTracker({ warnPct: 50 }, file(), now).enabled, false, 'warnPct alone caps nothing');
});

test('setCaps changes the caps in place and keeps the day spent so far, file and all', () => {
  clock = new Date(2026, 9, 13, 10, 0, 0);
  const f = file();
  const t = new CapTracker({ perSessionUsd: 100 }, f, now);
  t.afterTurn(t.session(), 3, 100);
  const before = readFileSync(f, 'utf8');
  t.setCaps({ perDayUsd: 2 });
  assert.equal(t.enabled, true);
  assert.deepEqual(t.today(), { usd: 3, tokens: 100 });
  assert.equal(readFileSync(f, 'utf8'), before);
  assert.match(t.refusal(t.session())!, /over the daily cap \(\$3\.00 of \$2\.00\)/);
  t.setCaps({});
  assert.equal(t.enabled, false);
  assert.equal(t.refusal(t.session()), null);
});

test('a daily cap set while a session runs applies to it at once', async () => {
  clock = new Date(2026, 9, 13, 10, 0, 0);
  const t = new CapTracker({}, file(), now);
  const seen: string[] = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], turnQuery(seen, () => 0.6) as any, t)
    .start({ controller: '~zod', key: '0v1' }, 'claude-code', '/tmp', '{}');
  const outs: any[] = [];
  s.events.on('output', (e: any) => outs.push(JSON.parse(e.content)));
  try {
    s.send('a'); await waitFor(spent(t, 60));
    t.setCaps({ perDayUsd: 0.5 });
    s.send('b');
    await waitFor(() => outs.some(o => o.action === 'override-cap'));
    assert.deepEqual(seen, ['a']);
    assert.ok(outs.some(o => o.action === 'override-cap' && /over the daily cap/.test(o.note)));
  } finally { s.kill(); }
});

test('with no cap set a turn is counted in memory only: no file write, no inventory change', () => {
  clock = new Date(2026, 9, 13, 10, 0, 0);
  const f = file();
  const t = new CapTracker({}, f, now);
  let changes = 0;
  t.onChange = () => { changes++; };
  t.afterTurn(t.session(), 3, 100);
  assert.equal(existsSync(f), false);
  assert.equal(changes, 0);
  // a cap set later still counts the day so far, and saves from then on
  t.setCaps({ perDayUsd: 2 });
  assert.deepEqual(t.today(), { usd: 3, tokens: 100 });
  t.afterTurn(t.session(), 1, 0);
  assert.equal(JSON.parse(readFileSync(f, 'utf8')).usd, 4);
  assert.equal(changes, 1);
});
