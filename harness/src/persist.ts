// What it takes to bring a Claude or ACP session back after the harness
// restarts: kept in a small private file beside the config, rewritten
// whole (temp + rename) on every change, so a crash leaves it current.
import { existsSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import type { Image, Sid } from './envelope.js';
import { sidKey } from './driver.js';

export interface Kept {
  sid: Sid;
  agentId: string;
  cwd: string;
  opts: Record<string, unknown>;     // the start opts, as the client sent them
  claudeSession?: string;            // the latest SDK session id: what resume needs
  acpSession?: string;               // an ACP agent's (Antigravity, Hermes) session id
  inFlight: boolean;                 // a turn was running
  fleet?: { set: string; who: string };   // the fleet claim it holds
  attempts?: number;                 // resumes begun since it last reported in
  gitStart?: string;                 // the cwd HEAD when the session began
  worktreesAtStart?: string[];       // the cwd repo's worktrees then
  held?: { text: string; images: Image[]; inject?: boolean }[];   // turns held for a restart (harness.ts, holdTurns)
}

export class KeptSessions {
  private kept = new Map<string, Kept>();

  // legacy: an older harness kept these in sessions.json, a name the desktop
  // client also uses for its logins; read our entries from it once, never write it
  constructor(private file: string | undefined, legacy?: string) {
    if (!file) return;
    for (const f of existsSync(file) || !legacy ? [file] : [legacy]) {
      try {
        const got = JSON.parse(readFileSync(f, 'utf8'));
        for (const k of Array.isArray(got?.sessions) ? got.sessions : []) {
          if (k?.sid && typeof k.agentId === 'string') this.kept.set(sidKey(k.sid), k as Kept);
        }
      } catch { /* none yet, or unreadable: start with nothing */ }
    }
  }

  all(): Kept[] { return [...this.kept.values()]; }
  get(key: string): Kept | undefined { return this.kept.get(key); }

  put(k: Kept): void { this.kept.set(sidKey(k.sid), k); this.save(); }

  update(key: string, f: (k: Kept) => void): void {
    const k = this.kept.get(key);
    if (!k) return;
    f(k);
    this.save();
  }

  remove(key: string): void { if (this.kept.delete(key)) this.save(); }

  private save(): void {
    if (!this.file) return;
    const tmp = `${this.file}.${process.pid}.tmp`;
    try {
      writeFileSync(tmp, JSON.stringify({ sessions: this.all() }, null, 1), { mode: 0o600 });
      renameSync(tmp, this.file);
    } catch (e) { console.error(`[harness] keeping sessions in ${this.file}: ${e}`); }
  }
}
