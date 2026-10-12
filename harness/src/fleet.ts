// hoon-development fleet sets: claim and reset a project's set for a
// session, release it after. Never passes --force.
import { execFile } from 'node:child_process';
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { homedir } from 'node:os';
import { promisify } from 'node:util';

const run = promisify(execFile);
export interface FleetSet { set: string; ships: Array<{ ship: string; port: number }> }

export class Fleet {
  constructor(private bin: string, readonly sets: Record<string, string>,
              private home: string = process.env.FLEET_HOME ?? join(homedir(), 'fleet')) {}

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
      const d = this.describe(set);
      return { ok: true, note: `fleet set ${set}: ${d.ships.map(s => `${s.ship} http://localhost:${s.port}`).join(', ')}` };
    } catch (e: any) {
      await this.release(set, who);   // the claim succeeded, so do not leak it
      return { ok: false, note: `fleet reset ${set} failed: ${String(e.stderr ?? e).trim()}` };
    }
  }

  private holder(set: string): string | null {
    try { return readFileSync(join(this.home, 'claims', set), 'utf8').trim() || null; } catch { return null; }
  }

  // only drops a claim we still hold; the CLI would delete anyone's
  async release(set: string, who: string): Promise<void> {
    if (this.holder(set) !== who) return;
    try { await this.fleet(['release', set]); } catch (e) { console.error(`[harness] fleet release ${set}: ${e}`); }
  }

  async releaseStale(): Promise<string[]> {
    const out: string[] = [];
    let files: string[] = [];
    try { files = readdirSync(join(this.home, 'claims')); } catch { return out; }
    const ours = new Set(Object.values(this.sets));
    for (const set of files) {
      if (!ours.has(set)) continue;
      const holder = this.holder(set);
      if (holder?.startsWith('reins-')) { await this.release(set, holder); out.push(set); }
    }
    return out;
  }
}
