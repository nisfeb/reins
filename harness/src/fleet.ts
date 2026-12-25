// hoon-development fleet sets: claim and reset a project's set for a
// session, release it after. Never passes --force.
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { basename, dirname, join } from 'node:path';
import { createHash } from 'node:crypto';
import { homedir } from 'node:os';
import { runFile as run } from './reports.js';

export interface FleetSet { set: string; ships: Array<{ ship: string; port: number }> }

// A harness's name in claim holders: its pier's ship, a comet cut to its
// first and last words (~a-b-c-d--e-f-g-h → a-h), only [a-z0-9-]; without a
// pier, a hash of its socket path. Two harnesses on one machine get two names.
export function holderTag(pier?: string, sock?: string): string {
  const name = pier ? basename(pier.replace(/\/+$/, '')).replace(/^~/, '').toLowerCase() : '';
  const short = name.includes('--') ? `${name.split('-')[0]}-${name.split('-').at(-1)}` : name;
  const safe = short.replace(/[^a-z0-9-]/g, '').replace(/^-+|-+$/g, '');
  return safe || `h${createHash('sha256').update(sock ?? '').digest('hex').slice(0, 8)}`;
}

// a holder in the format before holder tags: reins-<key>
const OLD_HOLDER = /^reins-[0-9a-v]+$/;

export class Fleet {
  // every claim this harness makes is held as reins-<tag>-<key>
  readonly prefix: string;

  constructor(private bin: string, readonly sets: Record<string, string>,
              private home: string = process.env.FLEET_HOME ?? join(homedir(), 'fleet'),
              tag: string = holderTag()) {
    this.prefix = `reins-${tag}-`;
  }

  // the holder for a session: CLI and filesystem safe
  who(sidKey: string): string { return this.prefix + sidKey.replace(/^0v/, '').replace(/\./g, ''); }

  // A mapped set counts only if it has been built here: sets.conf is shared
  // between machines, but a set's snapshots live in this machine's
  // $FLEET_HOME/snaps/<set>. Without compiled or golden, reset would fail.
  setFor(project: string): string | null {
    const set = this.sets[project];
    if (!set) return null;
    const snaps = join(this.home, 'snaps', set);
    return ['compiled', 'golden'].some(n => existsSync(join(snaps, `${n}.tar.zst`)) || existsSync(join(snaps, n)))
      ? set : null;
  }

  describe(set: string): FleetSet {
    const conf = readFileSync(join(dirname(this.bin), 'sets.conf'), 'utf8');
    for (const line of conf.split('\n')) {
      const f = line.replace(/#.*/, '').trim().split(/\s+/);
      if (f[0] !== set) continue;
      const port = Number(f[2]);
      const ships = f.slice(3).filter(x => !x.includes('='));
      return { set, ships: ships.map((s, i) => ({ ship: `~${s}`, port: port + i })) };
    }
    return { set, ships: [] };
  }

  private fleet(args: string[]) { return run(this.bin, args, { timeout: 15 * 60_000 }); }

  async prepare(set: string, who: string): Promise<{ note: string; ok: boolean }> {
    // the real CLI claims over any holder, so the check lives here
    const holder = this.holder(set);
    if (holder && holder !== who) return { ok: false, note: `fleet set ${set} is busy: claimed by ${holder}` };
    try { await this.fleet(['--as', who, 'claim', set, who]); }
    catch (e: any) { return { ok: false, note: `fleet claim ${set} failed: ${String(e.stderr ?? e).trim()}` }; }
    try {
      try { await this.fleet(['--as', who, 'reset', set, 'compiled']); }
      catch { await this.fleet(['--as', who, 'reset', set]); }
      return { ok: true, note: this.ready(set) };
    } catch (e: any) {
      await this.release(set, who);   // the claim succeeded, so do not leak it
      return { ok: false, note: `fleet reset ${set} failed: ${String(e.stderr ?? e).trim()}` };
    }
  }

  ready(set: string): string {
    return `fleet set ${set}: ${this.describe(set).ships.map(s => `${s.ship} http://localhost:${s.port}`).join(', ')}`;
  }

  holds(set: string, who: string): boolean { return this.holder(set) === who; }

  // what a new session is told after its first message
  offer(set: string): string {
    let ships = '';
    try { ships = ` (${this.describe(set).ships.map(s => s.ship).join(', ')})`; } catch { /* the claim will say */ }
    return `[reins] This project has test ships, fleet set ${set}${ships}, not claimed for this session. `
      + 'Only if the work needs them, run `reins ships` before using them: it claims them and resets them to a clean state, '
      + 'which can take minutes, or says who has them. `reins ships --release` gives them back when you are done.';
  }

  private holder(set: string): string | null {
    try { return readFileSync(join(this.home, 'claims', set), 'utf8').trim() || null; } catch { return null; }
  }

  // only drops a claim we still hold; the CLI would delete anyone's
  async release(set: string, who: string): Promise<void> {
    if (this.holder(set) !== who) return;
    try { await this.fleet(['release', set]); } catch (e) { console.error(`[harness] fleet release ${set}: ${e}`); }
  }

  // re-take a claim for a resumed session: no reset, and only if it is
  // free or already ours; true when [who] holds it after
  async reclaim(set: string, who: string): Promise<boolean> {
    const holder = this.holder(set);
    if (holder === who) return true;
    if (holder) return false;
    try { await this.fleet(['--as', who, 'claim', set, who]); return this.holder(set) === who; }
    catch { return false; }
  }

  // [keep]: holders of sessions about to be resumed; their claims stay
  async releaseStale(keep: Set<string> = new Set()): Promise<string[]> {
    const out: string[] = [];
    let files: string[] = [];
    try { files = readdirSync(join(this.home, 'claims')); } catch { return out; }
    const ours = new Set(Object.values(this.sets));
    for (const set of files) {
      if (!ours.has(set)) continue;
      const holder = this.holder(set);
      if (holder && keep.has(holder)) continue;
      if (holder?.startsWith(this.prefix)) { await this.release(set, holder); out.push(set); }
      // a pre-tag holder may be another harness's live session: never ours to drop
      else if (holder && OLD_HOLDER.test(holder)) console.log(`[harness] fleet set ${set} held by ${holder} (old format); left alone`);
    }
    return out;
  }
}
