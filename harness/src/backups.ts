// Ship desk backups: the backups pseudo-agent. The controller ship's desk is
// backed up to ~/reins-bak-<yyyymmdd>-<hhmm>-<tag> on the host that runs its
// pier, which the app cannot reach. A harness configured with `backups` in
// harness.json (foundation only) reaches it over ssh and lists or prunes
// them. The remote commands are fixed or built only from validated names:
// nothing a session sends ever goes into them.
import { EventEmitter } from 'node:events';
import type { Driver, DriverSession } from './driver.js';
import type { AgentDescriptor, Sid } from './envelope.js';
import { runFile, type Run } from './reports.js';

export const BACKUPS_AGENT = 'backups';

export interface BackupsConfig { sshTarget: string; sshPort: number; glob: string; keep: number }
export interface Backup { name: string; date: string; sizeMb: number }

const NAME = /^reins-bak-([0-9]{4})([0-9]{2})([0-9]{2})-([0-9]{2})([0-9]{2})-[a-z0-9-]*[a-z0-9]$/;
export const GLOB = '~/reins-bak-*';
// The one listing command; the glob expands on the remote side.
const LIST_COMMAND = `du -sm ${GLOB}`;

// A backup's directory name, exactly as the backup script makes them.
export function validBackupName(name: string): boolean {
  return NAME.test(name);
}

// What is wrong with a harness.json backups section, or null when it is sane.
export function backupsProblem(b: any): string | null {
  if (!b || typeof b !== 'object' || Array.isArray(b)) return 'backups must be an object';
  if (typeof b.sshTarget !== 'string' || !/^[a-z_][a-z0-9_-]*@[A-Za-z0-9.-]+$/.test(b.sshTarget)) return 'backups.sshTarget must be user@host';
  if (!Number.isInteger(b.sshPort) || b.sshPort < 1 || b.sshPort > 65535) return 'backups.sshPort must be a port from 1 to 65535';
  if (b.glob !== GLOB) return `backups.glob must be ${GLOB}`;
  return null;
}

// harness.json's backups, or null (off) unless every field is there and
// sane; a section that is there but wrong is said through warn.
export function backupsConfig(raw: any, warn: (msg: string) => void = () => {}): BackupsConfig | null {
  const b = raw?.backups;
  if (b === undefined || b === null) return null;
  const bad = backupsProblem(b);
  if (bad) { warn(`${bad}; backups are off`); return null; }
  if (b.keep !== undefined && !(Number.isInteger(b.keep) && b.keep >= 1)) warn('backups.keep must be a whole number from 1; keeping 5');
  const keep = Number.isInteger(b.keep) && b.keep >= 1 ? b.keep : 5;
  return { sshTarget: b.sshTarget, sshPort: b.sshPort, glob: b.glob, keep };
}

// `du -sm` lines (size, tab, path) as backups, newest first; a line whose
// directory name is not a backup's (or a du complaint) is dropped.
export function parseBackups(stdout: string): Backup[] {
  const out: Backup[] = [];
  for (const line of stdout.split('\n')) {
    const tab = line.indexOf('\t');
    if (tab < 0) continue;
    const size = Number.parseInt(line.slice(0, tab), 10);
    const path = line.slice(tab + 1).trim();
    const name = path.slice(path.lastIndexOf('/') + 1);
    const m = NAME.exec(name);
    if (!m || !Number.isFinite(size)) continue;
    out.push({ name, date: `${m[1]}-${m[2]}-${m[3]} ${m[4]}:${m[5]}`, sizeMb: size });
  }
  return out.sort((a, b) => (a.name < b.name ? 1 : a.name > b.name ? -1 : 0));
}

// The backups a prune removes: all but the newest [keep] (none below 1).
export function pruneSelection(backups: Backup[], keep: number): string[] {
  if (keep < 1) return [];
  return [...backups].sort((a, b) => (a.name < b.name ? 1 : -1)).slice(keep)
    .map(b => b.name).filter(validBackupName);
}

function ssh(cfg: BackupsConfig, command: string): string[] {
  return ['-o', 'BatchMode=yes', '-o', 'ConnectTimeout=10', '-p', String(cfg.sshPort), cfg.sshTarget, command];
}

// Not an agent: one list or prune, then done. send/permission are ignored.
export class BackupsSession implements DriverSession {
  readonly events = new EventEmitter();

  constructor(opts: string, private cfg: BackupsConfig | null, private run: Run = runFile) {
    let action = '';
    try { action = JSON.parse(opts)?.action ?? ''; } catch { /* none */ }
    queueMicrotask(() => void this.go(action));
  }

  private out(o: unknown) { this.events.emit('output', { content: JSON.stringify(o) }); }
  private end(status: 'done' | 'failed', detail: string) { this.events.emit('status', { status, detail }); }

  // strict (for prune): a partial listing (ssh dropped, timed out) must not
  // decide what gets deleted; only du's own exit 1 (no match, one unreadable
  // entry) keeps what it printed
  private async list(cfg: BackupsConfig, strict = false): Promise<Backup[]> {
    try {
      return parseBackups((await this.run('ssh', ssh(cfg, LIST_COMMAND), { timeout: 60_000 })).stdout);
    } catch (e: any) {
      const duOnly = e?.code === 1 && !e?.killed && !e?.signal;
      if (typeof e?.stdout === 'string' && (!strict || duOnly)) return parseBackups(e.stdout);
      throw e;
    }
  }

  private async go(action: string) {
    const cfg = this.cfg;
    if (!cfg) return this.end('failed', 'backups are not set up on this machine');
    if (action !== 'list' && action !== 'prune') return this.end('failed', `unknown backups action ${JSON.stringify(action)}`);
    this.events.emit('status', { status: 'running', detail: `backups: ${action}` });
    try {
      const backups = await this.list(cfg, action === 'prune');
      if (action === 'list') {
        this.out({ backups });
        return this.end('done', `${backups.length} backups`);
      }
      const doomed = pruneSelection(backups, cfg.keep);
      if (doomed.length) {
        // explicit, validated names only: never a glob under rm
        await this.run('ssh', ssh(cfg, `rm -rf -- ${doomed.map(n => `~/${n}`).join(' ')}`), { timeout: 120_000 });
      }
      this.out({ pruned: doomed, backups: backups.filter(b => !doomed.includes(b.name)) });
      this.end('done', doomed.length ? `pruned ${doomed.length}` : 'nothing to prune');
    } catch (e: any) {
      this.end('failed', `backups ${action} failed: ${String(e?.stderr || e?.message || e).trim().split('\n')[0]}`);
    }
  }

  send(): boolean { return false; }
  answerPermission(): void {}
  kill(): void {}
}

// Always registered; listed only while harness.json sets backups up, and a
// start without them is refused.
export class BackupsDriver implements Driver {
  readonly type = 'backups';
  constructor(private cfg: BackupsConfig | null, private run: Run = runFile) {}
  /** The app's harness settings: null turns backups off, and the agent leaves the inventory. */
  setConfig(cfg: BackupsConfig | null): void { this.cfg = cfg; }
  discover(): Promise<AgentDescriptor[]> {
    if (!this.cfg) return Promise.resolve([]);
    return Promise.resolve([{ id: BACKUPS_AGENT, type: 'backups', name: 'Desk backups', meta: '{}' }]);
  }
  start(_sid: Sid, _agentId: string, _cwd: string, opts: string): DriverSession {
    return new BackupsSession(opts, this.cfg, this.run);
  }
}
