#!/usr/bin/env node
// reins: drive the reins harness on this machine from a shell, a script,
// cron, or an agent session. See src/control.ts for the socket it talks to.
//
//   reins ls                                   sessions on this machine
//   reins new [--cwd DIR] [--agent A] [--title T] [--model M] [--wait] PROMPT
//   reins send SESSION TEXT                    TEXT "-" reads stdin
//   reins wait SESSION [--until ended] [--timeout SECONDS]
//   reins capture SESSION [-n N]               its last output blocks
//   reins interrupt SESSION | reins stop SESSION
//   reins ships [--release] [SESSION]          claim this project's test ships
//   reins api                                  every op, as JSON
//
// SESSION is a session's key, a unique prefix of it, or "self" (the
// session this runs in). --json prints the answer as JSON. Exit codes:
// 0 ok, 1 refused, 2 usage, 3 no such session, 4 harness unreachable,
// 5 wait timed out.
import { createConnection } from 'node:net';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { readFileSync } from 'node:fs';

const sockPath = process.env.REINS_CTL || join(process.env.XDG_STATE_HOME || join(homedir(), '.local', 'state'), 'reins', 'ctl.sock');
const argv = process.argv.slice(2);
const flags = {};
const pos = [];
for (let i = 0; i < argv.length; i++) {
  const a = argv[i];
  if (a === '--json' || a === '--wait' || a === '--release') flags[a.slice(2)] = true;
  else if (a === '-n') flags.n = argv[++i];
  else if (a.startsWith('--') && a.includes('=')) { const [k, ...v] = a.slice(2).split('='); flags[k] = v.join('='); }
  else if (a.startsWith('--')) flags[a.slice(2)] = argv[++i];
  else pos.push(a);
}
const usage = (msg) => { if (msg) console.error(`reins: ${msg}`); console.error(readFileSync(new URL(import.meta.url), 'utf8').split('\n').slice(3, 14).map(l => l.replace(/^\/\/ ?/, '')).join('\n')); process.exit(2); };
const op = pos.shift();
if (!op || op === 'help' || flags.help) usage();
const session = (s) => {
  if (!s) usage('name a session');
  if (s === 'self') { if (!process.env.REINS_SID) { console.error('reins: "self" works only inside a reins session'); process.exit(2); } return process.env.REINS_SID; }
  return s;
};

function call(op, args) {
  return new Promise((resolve) => {
    const sock = createConnection(sockPath);
    let buf = '';
    sock.setEncoding('utf8');
    sock.on('error', (e) => { console.error(`reins: the harness is not answering at ${sockPath} (${e.code ?? e.message})`); process.exit(4); });
    sock.on('connect', () => sock.write(`${JSON.stringify({ id: 1, op, args })}\n`));
    sock.on('data', (c) => {
      buf += c;
      const nl = buf.indexOf('\n');
      if (nl < 0) return;
      sock.end();
      resolve(JSON.parse(buf.slice(0, nl)));
    });
  });
}

const args = {};
switch (op) {
  case 'api': case 'ls': break;
  case 'capture': args.session = session(pos[0]); if (flags.n) args.last = Number(flags.n); break;
  case 'wait': args.session = session(pos[0]); if (flags.until) args.until = flags.until; if (flags.timeout) args.timeout = Number(flags.timeout); break;
  case 'interrupt': case 'stop': args.session = session(pos[0]); break;
  case 'ships': args.session = session(pos[0] ?? 'self'); if (flags.release) args.release = true; break;
  case 'send': {
    args.session = session(pos.shift());
    args.text = pos.length === 1 && pos[0] === '-' ? readFileSync(0, 'utf8') : pos.join(' ');
    if (!args.text.trim()) usage('send: no text');
    break;
  }
  case 'new': {
    args.prompt = pos.length === 1 && pos[0] === '-' ? readFileSync(0, 'utf8') : pos.join(' ');
    if (!args.prompt.trim()) usage('new: no prompt');
    args.cwd = flags.cwd || process.cwd();
    for (const k of ['agent', 'title', 'model']) if (flags[k]) args[k] = flags[k];
    // inside a session, its controller gets the start (protocol 21)
    if (process.env.REINS_SID) args.parent = process.env.REINS_SID;
    break;
  }
  default: usage(`no command ${op}`);
}

let res = await call(op, args);
if (res.ok && op === 'new' && flags.wait) res = await call('wait', { session: res.result.key, timeout: flags.timeout ? Number(flags.timeout) : 3600 });
if (!res.ok) {
  console.error(`reins: ${res.error}`);
  process.exit(/^no session /.test(res.error) ? 3 : /timed out/.test(res.error) ? 5 : 1);
}
const r = res.result;
if (flags.json) { console.log(JSON.stringify(r, null, 2)); process.exit(0); }
const row = (s) => `${s.key}  ${s.state.padEnd(7)}  ${s.agent.padEnd(11)}  ${s.title ?? ''}${s.goal ? `  [goal ${s.goal.turn}/${s.goal.turns}${s.goal.paused ? ' paused' : ''}]` : ''}  ${s.cwd}`;
switch (op) {
  case 'ls': console.log(r.length ? r.map(row).join('\n') : '(no sessions)'); break;
  case 'capture': for (const b of r) console.log(b.kind === 'text' ? b.text : `[${b.kind}] ${b.text}`); break;
  case 'new': case 'wait': console.log(row(r)); break;
  case 'ships': console.log(r); break;
  case 'api': for (const [k, v] of Object.entries(r)) console.log(`${k.padEnd(10)} ${v}`); break;
  default: break;
}
