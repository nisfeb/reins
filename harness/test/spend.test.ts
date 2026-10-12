import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { SpendTracker } from '../src/spend.js';

async function server(usage: () => number, fail = () => false) {
  const srv = createServer((req, res) => {
    if (fail()) { res.statusCode = 500; return res.end(); }
    assert.equal(req.headers.authorization, 'Bearer k');
    res.end(JSON.stringify({ data: { usage: usage(), limit: 20, limit_remaining: 20 - usage() } }));
  });
  await new Promise<void>(r => srv.listen(0, r));
  srv.unref();
  return { srv, url: `http://127.0.0.1:${(srv.address() as any).port}` };
}

test('today is usage minus the midnight base; cap refuses', async () => {
  let u = 10;
  const { srv, url } = await server(() => u);
  const t = new SpendTracker('k', 5, { baseUrl: url, stateFile: join(mkdtempSync(join(tmpdir(), 'sp-')), 's.json') });
  await t.refresh();
  assert.deepEqual(t.body(), { todayUsd: 0, capUsd: 500, limitRemainingUsd: 1000 });
  assert.equal(t.check(), null);
  u = 15.5;
  await t.refresh();
  assert.equal(t.body()!.todayUsd, 550);
  assert.match(t.check()!, /cap/);
  srv.close();
});

test('refuses start with no key', async () => {
  const t = new SpendTracker('', 5);
  await t.refresh();
  assert.match(t.check()!, /openrouterKey/);
});

test('stale read refuses', async () => {
  let down = false;
  const { srv, url } = await server(() => 1, () => down);
  let now = new Date('2026-10-12T10:00:00');
  const t = new SpendTracker('k', 5, { baseUrl: url, maxAgeMs: 60_000, now: () => now,
    stateFile: join(mkdtempSync(join(tmpdir(), 'sp-')), 's.json') });
  await t.refresh();
  assert.equal(t.check(), null);
  down = true;
  now = new Date('2026-10-12T10:05:00');
  await t.refresh();
  assert.match(t.check()!, /stale/);
  srv.close();
});

test('a failed read refuses until a fresh read succeeds', async () => {
  let down = false;
  const { srv, url } = await server(() => 1, () => down);
  let now = new Date('2026-10-12T10:00:00');
  const t = new SpendTracker('k', 5, { baseUrl: url, now: () => now,
    stateFile: join(mkdtempSync(join(tmpdir(), 'sp-')), 's.json') });
  await t.refresh();
  assert.equal(t.check(), null);
  down = true;
  now = new Date('2026-10-12T10:01:00');
  await t.refresh();
  assert.match(t.check()!, /stale/);
  down = false;
  await t.refresh();
  assert.equal(t.check(), null);
  srv.close();
});

test('local midnight resets today against a new base', async () => {
  let u = 10;
  const { srv, url } = await server(() => u);
  let now = new Date('2026-10-12T23:59:00');
  const t = new SpendTracker('k', 5, { baseUrl: url, now: () => now,
    stateFile: join(mkdtempSync(join(tmpdir(), 'sp-')), 's.json') });
  await t.refresh();
  u = 12;
  await t.refresh();
  assert.equal(t.body()!.todayUsd, 200);
  now = new Date('2026-10-13T00:00:30');
  await t.refresh();
  assert.equal(t.body()!.todayUsd, 0);
  srv.close();
});
