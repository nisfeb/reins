import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync, existsSync, rmSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { ShellDriver, stripAnsi, reapOrphans } from '../src/drivers/shell.js';
import { spawn } from 'node:child_process';
import { loadConfig } from '../src/config.js';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';

const tmp = () => mkdtempSync(join(tmpdir(), 'reins-shell-'));
const me = { controller: '~zod', key: '0v1' };
const ON = '{"shell":true}';

function collect(s: any) {
  const outs: any[] = []; const st: any[] = [];
  s.events.on('output', (e: any) => outs.push(JSON.parse(e.content)));
  s.events.on('status', (e: any) => st.push(e));
  const text = () => outs.filter(o => typeof o.shell === 'string').map(o => o.shell).join('');
  return { outs, st, text };
}

async function until(f: () => boolean, ms = 5000) {
  const end = Date.now() + ms;
  while (!f() && Date.now() < end) await sleep(25);
}

test('the shell is off unless harness.json says shell: true, and takes an allow-list', () => {
  const p = join(tmp(), 'harness.json');
  writeFileSync(p, '{}');
  assert.equal(loadConfig(p).shell, false);
  assert.deepEqual(loadConfig(p).shellControllers, []);
  writeFileSync(p, JSON.stringify({ shell: true, shellControllers: ['~zod', 'nope', 5] }));
  assert.equal(loadConfig(p).shell, true);
  assert.deepEqual(loadConfig(p).shellControllers, ['~zod']);
});

test('ANSI escapes and carriage returns go for line mode', () => {
  assert.equal(stripAnsi('\u001b[1;31mred\u001b[0m line\r\n\u001b]0;title\u0007ok'), 'red line\nok');
});

test('a controller not on the allow-list is refused with a clear message', async () => {
  const s = new ShellDriver(['~nec']).start(me, 'shell', tmp(), ON);
  const { st } = collect(s);
  await sleep(20);
  assert.equal(st.at(-1).status, 'failed');
  assert.match(st.at(-1).detail, /~zod may not open a shell here/);
  const none = new ShellDriver([]).start(me, 'shell', tmp(), ON);
  const r = collect(none); await sleep(20);
  assert.match(r.st.at(-1).detail, /shellControllers/);
});

test('each line runs in one persistent bash in the project dir, output plain', async () => {
  const cwd = tmp();
  const s = new ShellDriver(['~zod']).start(me, 'shell', cwd, ON);
  const r = collect(s);
  s.send('X=hello; printf "\\033[32m%s\\033[0m\\n" "$X"');
  s.send('pwd; echo "$X again"');
  await until(() => r.text().includes('again'));
  assert.match(r.text(), /hello\n/);
  assert.ok(r.text().includes(cwd));
  assert.ok(r.text().includes('hello again'));
  assert.ok(!/\u001b/.test(r.text()));
  assert.ok(!/__REINS_/.test(r.text()));
  assert.ok(r.st.some(x => x.detail === 'turn done'));
  s.kill();
  await until(() => r.st.some(x => x.status === 'killed'));
});

test('a slow command gets a notice, not a kill', async () => {
  const s = new ShellDriver(['~zod']).start(me, 'shell', tmp(), JSON.stringify({ shell: true, timeoutS: 1 }));
  const r = collect(s);
  s.send('sleep 2; echo finished');
  await until(() => r.text().includes('finished'), 6000);
  assert.ok(r.outs.some(o => /not finished after 1 s/.test(o.note ?? '')));
  assert.ok(r.text().includes('finished'));
  s.kill();
});

test('kill ends the whole process group', async () => {
  const s = new ShellDriver(['~zod']).start(me, 'shell', tmp(), ON);
  const r = collect(s);
  s.send('sleep 300 & echo "child $!"');
  await until(() => /child \d+/.test(r.text()));
  const child = Number(/child (\d+)/.exec(r.text())![1]);
  s.kill();
  await until(() => r.st.some(x => x.status === 'killed'));
  await sleep(300);
  assert.throws(() => process.kill(child, 0));
});

test('the harness only advertises the shell when it is on', async () => {
  for (const on of [false, true]) {
    const ship = new FakeShip(); await ship.listen();
    const cfg = { ...loadConfig('/nonexistent'), shell: on, shellControllers: ['~zod'] };
    const drivers = on ? [new ShellDriver(cfg.shellControllers)] : [];
    const harness = new Harness(ship.sockPath, drivers, { reconnectMs: 50, cfg });
    await harness.start(); await sleep(120);
    const hello = ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event).find((e: any) => e.type === 'hello');
    assert.equal(hello.agents.some((a: any) => a.id === 'shell'), on);
    await harness.stop(); await ship.close();
  }
});

test('a send the shell refuses, or one with no text, leaves the session idle', async () => {
  const ship = new FakeShip(); await ship.listen();
  const harness = new Harness(ship.sockPath, [new ShellDriver(['~zod'])], { reconnectMs: 50 });
  await harness.start(); await sleep(120);
  ship.sendReq('r1', { action: 'start', sid: me, agentId: 'shell', cwd: tmp(), opts: ON, protocol: 10 });
  await sleep(100);
  ship.sendReq('r2', { action: 'send', sid: me, text: '', images: [{ mime: 'image/png', data: 'AA==' }] });
  ship.sendReq('r3', { action: 'send', sid: me, text: 'echo one\u001b[2J', images: [] });
  await sleep(100);
  assert.equal(harness.workingSessions(), 0);
  const marks = ship.received.filter((m: any) => m.event?.type === 'output' && m.event.sid.key === me.key)
    .map((m: any) => JSON.parse(m.event.content).turn).filter(Boolean);
  assert.deepEqual(marks, []);
  // a real turn still opens and closes
  ship.sendReq('r4', { action: 'send', sid: me, text: 'echo fine', images: [] });
  await until(() => harness.workingSessions() === 0
    && ship.received.some((m: any) => m.event?.content === '{"turn":"idle"}'));
  assert.equal(harness.workingSessions(), 0);
  ship.sendReq('r5', { action: 'kill', sid: me });
  await sleep(100);
  await harness.stop(); await ship.close();
});

test('a shell start needs the explicit shell flag, and a task never opens one', async () => {
  for (const opts of ['{}', JSON.stringify({ shell: true, task: '0v1' }), JSON.stringify({ shell: 'yes' })]) {
    const r = collect(new ShellDriver(['~zod']).start(me, 'shell', tmp(), opts));
    await sleep(20);
    assert.equal(r.st.at(-1).status, 'failed', opts);
    assert.match(r.st.at(-1).detail, /shell refused/);
  }
});

test('a turn with control characters or an overlong line is refused, not run', async () => {
  const s = new ShellDriver(['~zod']).start(me, 'shell', tmp(), ON);
  const r = collect(s);
  s.send('echo one\u001b[2Jtwo');
  s.send('echo ' + 'x'.repeat(4001));
  s.send('echo fine');
  await until(() => r.text().includes('fine'));
  assert.equal(r.outs.filter(o => /refused/.test(o.note ?? '')).length, 2);
  assert.ok(!r.text().includes('one'));
  assert.ok(!r.text().includes('xxxx'));
  s.kill();
});

test('a whole turn runs as one unit: heredocs, open quotes and stdin cannot swallow its end', async () => {
  const s = new ShellDriver(['~zod']).start(me, 'shell', tmp(), ON);
  const r = collect(s);
  s.send('cat <<EOF\nin heredoc\nEOF');
  s.send('echo "never closed');
  s.send('read x; echo "got[$x]"');
  s.send('echo after');
  await until(() => r.text().includes('after'));
  assert.ok(r.text().includes('in heredoc'));
  assert.ok(r.text().includes('got[]'));
  assert.equal(r.st.filter(x => x.detail === 'turn done').length, 4);
  assert.ok(!/__REINS_/.test(r.text()));
  s.kill();
});

test('the shell gets a minimal environment', async () => {
  process.env.REINS_TEST_SECRET = 'hush';
  const s = new ShellDriver(['~zod']).start(me, 'shell', tmp(), ON);
  const r = collect(s);
  s.send('env; echo END');
  await until(() => r.text().includes('END'));
  delete process.env.REINS_TEST_SECRET;
  assert.ok(!r.text().includes('hush'));
  assert.match(r.text(), /^HOME=/m);
  assert.match(r.text(), /^PATH=/m);
  s.kill();
});

test('an output block is capped at 64 KB with a note', async () => {
  const s = new ShellDriver(['~zod']).start(me, 'shell', tmp(), ON);
  const r = collect(s);
  s.send("head -c 300000 /dev/zero | tr '\\0' a; echo; echo END");
  await until(() => r.st.some(x => x.detail === 'turn done'), 8000);
  const blocks = r.outs.filter(o => typeof o.shell === 'string');
  assert.ok(blocks.every(b => Buffer.byteLength(b.shell) <= 64 * 1024));
  assert.ok(r.outs.some(o => /truncated/.test(o.note ?? '')));
  s.kill();
});

test('kill also ends a child that left the process group', async () => {
  const s = new ShellDriver(['~zod']).start(me, 'shell', tmp(), ON);
  const r = collect(s);
  s.send('setsid sleep 301 & echo "child $!"');
  await until(() => /child \d+/.test(r.text()));
  await sleep(200);
  const pids = execFileSync('pgrep', ['-f', 'sleep 301'], { encoding: 'utf8' }).trim().split('\n').map(Number);
  s.kill();
  await sleep(1600);
  for (const p of pids) assert.throws(() => process.kill(p, 0), `${p} still alive`);
});

test('shells a dead harness left behind are reaped on start, and only those', async () => {
  const dead = spawn('true'); await new Promise(res => dead.on('exit', res));
  const tagged = (shell: string, owner: string) => spawn('sleep', ['302'], { detached: true, stdio: 'ignore',
    env: { PATH: process.env.PATH, REINS_SHELL: shell, REINS_SHELL_OWNER: owner } });
  const orphan = tagged('0123456789abcdef', String(dead.pid));
  const live = tagged('0123456789abcdef', String(process.pid));
  const junkOwner = tagged('0123456789abcdef', 'nope');
  const junkId = tagged('x', String(dead.pid));
  const stale = mkdtempSync(join(tmpdir(), `reins-shell-${dead.pid}-`));
  const mine = mkdtempSync(join(tmpdir(), `reins-shell-${process.pid}-`));
  try {
    await sleep(100);
    reapOrphans();
    await sleep(200);
    assert.throws(() => process.kill(orphan.pid!, 0));
    for (const p of [live, junkOwner, junkId]) assert.doesNotThrow(() => process.kill(p.pid!, 0));
    assert.ok(!existsSync(stale));
    assert.ok(existsSync(mine));
  } finally {
    for (const p of [orphan, live, junkOwner, junkId]) p.kill('SIGKILL');
    rmSync(mine, { recursive: true, force: true }); rmSync(stale, { recursive: true, force: true });
  }
});

test('a huge timeout is clamped, not overflowed into an instant notice', async () => {
  const s = new ShellDriver(['~zod']).start(me, 'shell', tmp(), JSON.stringify({ shell: true, timeoutS: 1e12 }));
  const r = collect(s);
  s.send('sleep 0.3; echo done-here');
  await until(() => r.text().includes('done-here'));
  assert.ok(!r.outs.some(o => /not finished/.test(o.note ?? '')));
  s.kill();
});
test('the harness refuses a shell start from a desk older than protocol 10', async () => {
  for (const [protocol, ok] of [[undefined, false], [9, false], [10, true]] as const) {
    const ship = new FakeShip(); await ship.listen();
    const harness = new Harness(ship.sockPath, [new ShellDriver(['~zod'])], { reconnectMs: 50 });
    await harness.start(); await sleep(100);
    const sid = { controller: '~zod', key: '0v7' };
    ship.sendReq('r1', { action: 'start', sid, agentId: 'shell', cwd: tmp(), opts: ON, ...(protocol ? { protocol } : {}) });
    await sleep(150);
    const st = ship.received.filter((m: any) => m.event?.type === 'status').map((m: any) => m.event);
    assert.equal(st.some((e: any) => e.status === 'failed' && /protocol/.test(e.detail)), !ok, String(protocol));
    await harness.stop(); await ship.close();
  }
});
