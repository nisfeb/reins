// The control socket: how the `reins` command (bin/reins.mjs), and agent
// sessions through it, drive this harness. A unix socket, mode 600, at
// controlPath(); one JSON request per line, one JSON answer per line:
//
//   -> {"id":1,"op":"ls"}
//   <- {"id":1,"ok":true,"result":[...]}
//
// `api` lists the ops with what they take. A session is named by its key
// (the part of its sid after the controller), any unique prefix of it, or
// "self" for the session the caller runs in (REINS_SID in its env).
import { chmodSync, existsSync, mkdirSync, statSync, unlinkSync } from 'node:fs';
import { createConnection, createServer, type Server, type Socket } from 'node:net';
import { homedir } from 'node:os';
import { dirname, join } from 'node:path';

export function controlPath(env: NodeJS.ProcessEnv = process.env): string {
  return env.REINS_CTL || join(env.XDG_STATE_HOME || join(homedir(), '.local', 'state'), 'reins', 'ctl.sock');
}

export const OPS: Record<string, string> = {
  api: 'this list',
  ls: 'the sessions this harness runs: key, agent, cwd, state (working, idle, ended), title, goal',
  capture: '{session, last?=20}: the session\'s last output blocks, text and notes',
  wait: '{session, until?="idle", timeout?=600}: wait until the session is idle (every turn over) or ended; until="ended" waits for the end',
  send: '{session, text}: a turn to the session, logged as yours',
  interrupt: '{session}: stop its current turn',
  stop: '{session}: end the session',
  ships: '{session, release?}: claim and reset the test ships of the session\'s project, or give them back',
  new: '{agent?="claude-code", cwd, prompt, title?, model?, parent?, wait?}: start a session on this machine with prompt as its first turn',
};

export interface SessionRow {
  key: string; sid: string; agent: string; cwd: string; state: 'working' | 'idle' | 'ended';
  title?: string; goal?: unknown;
}
export interface Block { at: number; kind: 'text' | 'note' | 'user' | 'status'; text: string }

export interface ControlApi {
  list(): SessionRow[];
  capture(key: string, last: number): Block[];
  /** Resolves when the session reaches [until], or rejects at the timeout. */
  wait(key: string, until: 'idle' | 'ended', timeoutMs: number, signal?: AbortSignal): Promise<SessionRow>;
  send(key: string, text: string): Promise<void>;
  interrupt(key: string): Promise<void>;
  stop(key: string): Promise<void>;
  /** Claims (or gives back) the session's test ships; what to tell it. */
  ships(key: string, release: boolean): Promise<string>;
  // parent: the session the CLI ran in (its REINS_SID), so the start goes
  // to that session's controller (protocol 21)
  start(o: { agent: string; cwd: string; prompt: string; title?: string; model?: string; parent?: string }): Promise<SessionRow>;
}

const WAIT_MAX_S = 6 * 3600;

export class Control {
  private server: Server | null = null;
  constructor(private api: ControlApi, readonly path: string = controlPath()) {}

  async listen(): Promise<void> {
    const dir = dirname(this.path);
    mkdirSync(dir, { recursive: true, mode: 0o700 });
    // whoever may connect drives every session: only the harness's user
    if (statSync(dir).mode & 0o022) throw new Error(`${dir} is writable by others; the reins CLI socket stays off`);
    if (existsSync(this.path)) {
      if (await answers(this.path)) throw new Error(`another harness serves ${this.path}`);
      try { unlinkSync(this.path); } catch { /* gone */ }
    }
    const server = createServer(sock => this.serve(sock));
    // made 600 from the start: no moment another user could connect
    const mask = process.umask(0o177);
    try {
      await new Promise<void>((res, rej) => { server.once('error', rej); server.listen(this.path, () => res()); });
    } finally { process.umask(mask); }
    chmodSync(this.path, 0o600);
    this.server = server;
  }

  async close(): Promise<void> {
    const s = this.server;
    this.server = null;
    if (s) await new Promise<void>(res => s.close(() => res()));
    try { unlinkSync(this.path); } catch { /* gone */ }
  }

  private serve(sock: Socket): void {
    let buf = '';
    const gone = new AbortController();
    sock.setEncoding('utf8');
    sock.on('error', () => {});
    sock.on('close', () => gone.abort());
    sock.on('data', chunk => {
      buf += chunk;
      if (buf.length > 1_000_000) { sock.destroy(); return; }
      let nl: number;
      while ((nl = buf.indexOf('\n')) >= 0) {
        const line = buf.slice(0, nl).trim();
        buf = buf.slice(nl + 1);
        if (line) void this.answer(line, gone.signal).then(a => { if (!sock.destroyed) sock.write(`${JSON.stringify(a)}\n`); });
      }
    });
  }

  async answer(line: string, signal?: AbortSignal): Promise<{ id: unknown; ok: boolean; result?: unknown; error?: string }> {
    let req: any;
    try { req = JSON.parse(line); } catch { return { id: null, ok: false, error: 'not JSON' }; }
    const id = req?.id ?? null;
    try {
      return { id, ok: true, result: await this.run(String(req?.op ?? ''), req?.args ?? {}, signal) };
    } catch (e: any) {
      return { id, ok: false, error: e?.message ?? String(e) };
    }
  }

  private key(a: any): string {
    const want = String(a?.session ?? '').trim();
    if (!want) throw new Error('name a session: its key, a prefix of it, or self');
    const rows = this.api.list();
    const exact = rows.find(r => r.key === want || r.sid === want);
    if (exact) return exact.key;
    const hits = rows.filter(r => r.key.startsWith(want) || r.key.replace(/^0v/, '').replace(/\./g, '').startsWith(want.replace(/^0v/, '').replace(/\./g, '')));
    if (hits.length === 1) return hits[0].key;
    throw new Error(hits.length ? `${want} names ${hits.length} sessions; give more of the key` : `no session ${want} on this machine`);
  }

  private async run(op: string, a: any, signal?: AbortSignal): Promise<unknown> {
    switch (op) {
      case 'api': return OPS;
      case 'ls': return this.api.list();
      case 'capture': {
        const n = Number(a.last ?? 20);
        return this.api.capture(this.key(a), Number.isInteger(n) && n > 0 ? Math.min(n, 500) : 20);
      }
      case 'wait': {
        const until = a.until === 'ended' ? 'ended' : 'idle';
        const t = Number(a.timeout ?? 600);
        return this.api.wait(this.key(a), until, Math.min(Number.isFinite(t) && t > 0 ? t : 600, WAIT_MAX_S) * 1000, signal);
      }
      case 'send': {
        const text = String(a.text ?? '');
        if (!text.trim()) throw new Error('send: no text');
        await this.api.send(this.key(a), text);
        return { sent: true };
      }
      case 'interrupt': await this.api.interrupt(this.key(a)); return { interrupted: true };
      case 'stop': await this.api.stop(this.key(a)); return { stopped: true };
      case 'ships': return this.api.ships(this.key(a), a.release === true);
      case 'new': {
        const prompt = String(a.prompt ?? '');
        const cwd = String(a.cwd ?? '');
        if (!prompt.trim()) throw new Error('new: no prompt');
        if (!cwd) throw new Error('new: no cwd');
        const row = await this.api.start({ agent: String(a.agent ?? 'claude-code'), cwd, prompt,
          ...(a.title ? { title: String(a.title) } : {}), ...(a.model ? { model: String(a.model) } : {}),
          ...(a.parent ? { parent: String(a.parent) } : {}) });
        return row;
      }
      default: throw new Error(`no op ${op || '(none)'}: try api`);
    }
  }
}

// does something answer on this socket path?
function answers(path: string): Promise<boolean> {
  return new Promise(res => {
    const s = createConnection(path);
    s.on('connect', () => { s.destroy(); res(true); });
    s.on('error', () => res(false));
  });
}
