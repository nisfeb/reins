// Harness config: ~/.config/reins/harness.json (mode 600). Missing file or
// fields fall back to defaults; env vars in index.ts still win over it.
import { randomBytes } from 'node:crypto';
import {
  accessSync, chmodSync, closeSync, constants as fsConstants, fsyncSync, lstatSync, mkdirSync, openSync, readFileSync, renameSync, rmSync, writeSync,
} from 'node:fs';
import { homedir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import type { Caps } from './caps.js';
import { backupsConfig, type BackupsConfig } from './backups.js';
import { modelsFrom, type ModelEntry } from './models.js';
import { hostsFrom, inside, type ProjectHost } from './hosts.js';

// email: who the account is, for a token login, which can't say (optional)
export interface Account { id: string; configDir: string; email?: string }
export interface Config {
  pier?: string;
  accounts: Account[];
  projectRoots: string[];
  fleet: { bin: string; sets: Record<string, string> } | null;
  hermes: { enabled: boolean; bin: string; dailyCapUsd: number; openrouterKey: string };
  // Google Antigravity's CLI over ACP: on when its binary is found, unless enabled is false
  antigravity: { enabled: boolean | 'auto'; bin: string };
  // hoon-development's new-project; null disables the new-project driver
  newProject: { bin: string; root: string } | null;
  // optional cost guardrails for Claude sessions; null when none are set
  claudeCaps: Caps | null;
  // the Claude models offered, in place of the built-in list; null for it
  claudeModels: ModelEntry[] | null;
  // projects that live on another machine, reached over ssh (hosts.ts)
  projectHosts: ProjectHost[];
  // the controller's desk backups over ssh (foundation only); null disables
  backups: BackupsConfig | null;
  // the line-mode shell agent: off unless true, and only for these controllers
  shell: boolean;
  shellControllers: string[];
  // a git worktree per task session (task-worktrees.ts): on unless false
  taskWorktrees: boolean;
  // a permission request no one answers is allowed after this many
  // seconds (auto-allow.ts); null leaves it waiting
  autoAllowSeconds: number | null;
  // the remote hosts a session move may push to and clone from
  // (move-work.ts); null leaves the default rule
  moveRemotes: string[] | null;
}

export const DEFAULT_PATH = join(homedir(), '.config', 'reins', 'harness.json');

export function expandHome(p: string): string {
  return p === '~' ? homedir() : p.startsWith('~/') ? join(homedir(), p.slice(2)) : p;
}

// what loadConfig drops it says here, so a typo never quietly turns a cap off
const WARN = (msg: string) => console.error(`[harness] harness.json: ${msg}`);
export const CAP_KEYS = ['perSessionUsd', 'perDayUsd', 'perSessionTokens', 'perDayTokens'] as const;

function capsFrom(cc: any, warn: (msg: string) => void): Caps | null {
  if (cc === undefined || cc === null) return null;
  if (typeof cc !== 'object' || Array.isArray(cc)) { warn('claudeCaps must be an object; no caps'); return null; }
  const caps: Caps = {};
  for (const [k, v] of Object.entries(cc)) {
    if ((CAP_KEYS as readonly string[]).includes(k)) {
      if (typeof v === 'number' && v > 0) caps[k as typeof CAP_KEYS[number]] = v;
      else warn(`claudeCaps.${k} must be a number above 0; ignored`);
    } else if (k === 'warnPct') {
      if (Number.isInteger(v) && (v as number) >= 1 && (v as number) <= 99) caps.warnPct = v as number;
      else warn('claudeCaps.warnPct must be a whole number from 1 to 99; ignored');
    } else warn(`claudeCaps.${k} is not a known cap; ignored`);
  }
  if (!CAP_KEYS.some(k => caps[k] !== undefined)) {
    if (Object.keys(cc).length) warn('claudeCaps: no cap left; caps are off');
    return null;
  }
  return caps;
}

export function loadConfig(path: string = DEFAULT_PATH, warn: (msg: string) => void = WARN): Config {
  let raw: any = {};
  let text: string | null = null;
  try { text = readFileSync(path, 'utf8'); } catch { /* no file: defaults */ }
  if (text !== null) {
    try { raw = JSON.parse(text); } catch { warn('not valid JSON; every setting is at its default'); }
    if (!raw || typeof raw !== 'object' || Array.isArray(raw)) { warn('not a JSON object; every setting is at its default'); raw = {}; }
  }
  const accounts: Account[] = Array.isArray(raw.accounts) && raw.accounts.length
    ? raw.accounts.filter((a: any) => typeof a?.id === 'string' && typeof a?.configDir === 'string')
        .map((a: any) => ({ id: a.id, configDir: expandHome(a.configDir),
                            ...(typeof a.email === 'string' && a.email ? { email: a.email } : {}) }))
    : [{ id: 'default', configDir: join(homedir(), '.claude') }];
  const h = raw.hermes ?? {};
  const ag = raw.antigravity ?? {};
  if (raw.shell !== undefined && typeof raw.shell !== 'boolean') warn('shell must be true or false; the shell is off');
  let shellControllers: string[] = [];
  if (raw.shellControllers !== undefined) {
    if (!Array.isArray(raw.shellControllers)) warn('shellControllers must be a list of ships; none allowed');
    else {
      shellControllers = raw.shellControllers.filter((x: unknown) => typeof x === 'string' && /^~[a-z-]+$/.test(x));
      const dropped = raw.shellControllers.filter((x: unknown) => !shellControllers.includes(x as string));
      if (dropped.length) warn(`shellControllers: dropped ${JSON.stringify(dropped)}, not ships`);
    }
  }
  const projectHosts = hostsFrom(raw.projectHosts, warn);
  if (raw.taskWorktrees !== undefined && typeof raw.taskWorktrees !== 'boolean') warn('taskWorktrees must be true or false; task worktrees stay on');
  let moveRemotes: string[] | null = null;
  if (raw.moveRemotes !== undefined) {
    // a list that is not one allows nothing: a typo never widens it
    moveRemotes = Array.isArray(raw.moveRemotes) ? raw.moveRemotes.filter((x: unknown) => typeof x === 'string' && /^[A-Za-z0-9][A-Za-z0-9.-]*$/.test(x)) : [];
    if (!Array.isArray(raw.moveRemotes)) warn('moveRemotes must be a list of host names; no remote host is allowed');
    else if (moveRemotes!.length !== raw.moveRemotes.length) warn('moveRemotes: dropped entries that are not host names');
  }
  return {
    pier: typeof raw.pier === 'string' ? expandHome(raw.pier) : undefined,
    accounts,
    // a root under a project host is listed by it (hosts.ts): scanned as
    // a local root, a hung mount would stall the harness
    projectRoots: (Array.isArray(raw.projectRoots) ? raw.projectRoots.map(expandHome) : []).filter((r: string) => {
      const under = projectHosts.find(h => inside(resolve(r), h.root));
      if (under) warn(`projectRoots: ${r} is under the project host root ${under.root}; left to it`);
      return !under;
    }),
    fleet: raw.fleet && typeof raw.fleet.bin === 'string'
      ? { bin: expandHome(raw.fleet.bin), sets: raw.fleet.sets ?? {} } : null,
    backups: backupsConfig(raw, warn),
    newProject: raw.newProject && typeof raw.newProject.bin === 'string' && typeof raw.newProject.root === 'string'
      ? { bin: expandHome(raw.newProject.bin), root: expandHome(raw.newProject.root) } : null,
    claudeCaps: capsFrom(raw.claudeCaps, warn),
    claudeModels: modelsFrom(raw.claudeModels, warn),
    projectHosts,
    shell: raw.shell === true,
    shellControllers,
    taskWorktrees: raw.taskWorktrees !== false,
    autoAllowSeconds: autoAllowFrom(raw.autoAllowSeconds, warn),
    moveRemotes,
    hermes: {
      enabled: h.enabled === true,
      bin: typeof h.bin === 'string' ? expandHome(h.bin) : 'hermes',
      dailyCapUsd: typeof h.dailyCapUsd === 'number' ? h.dailyCapUsd : 5,
      openrouterKey: typeof h.openrouterKey === 'string' ? h.openrouterKey : '',
    },
    antigravity: {
      enabled: typeof ag.enabled === 'boolean' ? ag.enabled : 'auto',
      bin: typeof ag.bin === 'string' ? expandHome(ag.bin) : '',
    },
  };
}

// The part of the config the app's harness settings see and edit, and
// nothing else: no account, path or key ever leaves through it.
export interface ConfigSections {
  claudeCaps: Caps | null;
  backups: BackupsConfig | null;
  shell: boolean;
  shellControllers: string[];
  autoAllowSeconds: number | null;
}
export function configSections(cfg: Config): ConfigSections {
  return { claudeCaps: cfg.claudeCaps, backups: cfg.backups, shell: cfg.shell, shellControllers: cfg.shellControllers,
           autoAllowSeconds: cfg.autoAllowSeconds };
}

// Auto-allow's wait: a whole number of seconds from AUTO_ALLOW_MIN to
// AUTO_ALLOW_MAX. The most is under the Claude driver's own ten minute
// timeout, which denies.
export const AUTO_ALLOW_MIN = 10;
export const AUTO_ALLOW_MAX = 540;
export function autoAllowOk(v: unknown): v is number {
  return Number.isInteger(v) && (v as number) >= AUTO_ALLOW_MIN && (v as number) <= AUTO_ALLOW_MAX;
}
function autoAllowFrom(v: unknown, warn: (m: string) => void): number | null {
  if (v === undefined || v === null) return null;
  if (autoAllowOk(v)) return v;
  warn(`autoAllowSeconds must be a whole number from ${AUTO_ALLOW_MIN} to ${AUTO_ALLOW_MAX}; auto-allow is off`);
  return null;
}

// Change harness.json through [mutate] on its parsed object: written to a
// fresh temp file beside it (mode 600, synced), renamed over it, and the
// directory synced, so a crash leaves the old file or the new one, never
// half of one (the directory sync is best effort, logged on failure).
// Every key mutate leaves alone is kept as it was. A missing file starts
// empty; one that is not a JSON object, or is a symlink, is
// refused and left untouched. Fully sync: two writes never interleave.
const syncDirOf = (dir: string) => {
  const dfd = openSync(dir, 'r');
  try { fsyncSync(dfd); } finally { closeSync(dfd); }
};

export function writeConfigSections(path: string, mutate: (raw: Record<string, unknown>) => void,
                                    io: { syncDir?: (dir: string) => void; log?: (msg: string) => void } = {}): void {
  const dir = dirname(path);
  let raw: Record<string, unknown> = {};
  let st: ReturnType<typeof lstatSync> | null = null;
  try { st = lstatSync(path); } catch (e: any) { if (e?.code !== 'ENOENT') throw e; }
  if (st?.isSymbolicLink()) throw new Error(`${path} is a symlink; refused`);
  if (st) {
    let parsed: unknown;
    try { parsed = JSON.parse(readFileSync(path, 'utf8')); } catch { throw new Error(`${path} is not valid JSON; refused`); }
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error(`${path} is not a JSON object; refused`);
    raw = parsed as Record<string, unknown>;
  } else mkdirSync(dir, { recursive: true, mode: 0o700 });
  mutate(raw);
  const tmp = join(dir, `.harness.json.${process.pid}.${randomBytes(6).toString('hex')}.tmp`);
  const fd = openSync(tmp, 'wx', 0o600);
  try {
    try {
      writeSync(fd, JSON.stringify(raw, null, 2) + '\n');
      fsyncSync(fd);
    } finally { closeSync(fd); }
    chmodSync(tmp, 0o600);
    renameSync(tmp, path);
  } catch (e) {
    rmSync(tmp, { force: true });
    throw e;
  }
  // the file is in place: a failed directory sync is only logged
  try { (io.syncDir ?? syncDirOf)(dir); }
  catch (e) { (io.log ?? console.error)(`[harness] syncing ${dir} after writing ${path}: ${e}`); }
}

// Map a project to its fleet set in the config file: a temp file renamed
// over it, so a crash never leaves half a config. Every other key is kept,
// and the file stays mode 600 (it can hold an OpenRouter key).
export function addFleetSet(path: string, project: string, set: string): void {
  writeConfigSections(path, raw => {
    const fleet: any = raw.fleet && typeof raw.fleet === 'object' ? raw.fleet : {};
    fleet.sets = { ...(fleet.sets ?? {}), [project]: set };
    raw.fleet = fleet;
  });
}

// An executable named [name] on PATH, else the first of [extra] that is
// one (a systemd service's PATH leaves out ~/.local/bin); '' when none.
export function findBin(name: string, extra: string[] = [], path = process.env.PATH ?? ''): string {
  const dirs = path.split(':').filter(Boolean).map(d => join(d, name));
  for (const f of [...dirs, ...extra]) {
    try { accessSync(f, fsConstants.X_OK); return f; } catch { /* not here */ }
  }
  return '';
}
