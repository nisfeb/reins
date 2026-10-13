// Harness config: ~/.config/reins/harness.json (mode 600). Missing file or
// fields fall back to defaults; env vars in index.ts still win over it.
import { chmodSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { dirname, join } from 'node:path';
import type { Caps } from './caps.js';
import { backupsConfig, type BackupsConfig } from './backups.js';

export interface Account { id: string; configDir: string }
export interface Config {
  pier?: string;
  accounts: Account[];
  projectRoots: string[];
  fleet: { bin: string; sets: Record<string, string> } | null;
  hermes: { enabled: boolean; bin: string; dailyCapUsd: number; openrouterKey: string };
  // hoon-development's new-project; null disables the new-project driver
  newProject: { bin: string; root: string } | null;
  // optional cost guardrails for Claude sessions; null when none are set
  claudeCaps: Caps | null;
  // the controller's desk backups over ssh (foundation only); null disables
  backups: BackupsConfig | null;
  // the line-mode shell agent: off unless true, and only for these controllers
  shell: boolean;
  shellControllers: string[];
}

export const DEFAULT_PATH = join(homedir(), '.config', 'reins', 'harness.json');

export function expandHome(p: string): string {
  return p === '~' ? homedir() : p.startsWith('~/') ? join(homedir(), p.slice(2)) : p;
}

export function loadConfig(path: string = DEFAULT_PATH): Config {
  let raw: any = {};
  try { raw = JSON.parse(readFileSync(path, 'utf8')); } catch { /* defaults */ }
  const accounts: Account[] = Array.isArray(raw.accounts) && raw.accounts.length
    ? raw.accounts.filter((a: any) => typeof a?.id === 'string' && typeof a?.configDir === 'string')
        .map((a: any) => ({ id: a.id, configDir: expandHome(a.configDir) }))
    : [{ id: 'default', configDir: join(homedir(), '.claude') }];
  const h = raw.hermes ?? {};
  const cc = raw.claudeCaps && typeof raw.claudeCaps === 'object' ? raw.claudeCaps : {};
  const caps: Caps = {};
  for (const k of ['perSessionUsd', 'perDayUsd', 'perSessionTokens', 'perDayTokens'] as const) {
    if (typeof cc[k] === 'number' && cc[k] > 0) caps[k] = cc[k];
  }
  return {
    pier: typeof raw.pier === 'string' ? expandHome(raw.pier) : undefined,
    accounts,
    projectRoots: Array.isArray(raw.projectRoots) ? raw.projectRoots.map(expandHome) : [],
    fleet: raw.fleet && typeof raw.fleet.bin === 'string'
      ? { bin: expandHome(raw.fleet.bin), sets: raw.fleet.sets ?? {} } : null,
    backups: backupsConfig(raw),
    newProject: raw.newProject && typeof raw.newProject.bin === 'string' && typeof raw.newProject.root === 'string'
      ? { bin: expandHome(raw.newProject.bin), root: expandHome(raw.newProject.root) } : null,
    claudeCaps: Object.keys(caps).length ? caps : null,
    shell: raw.shell === true,
    shellControllers: Array.isArray(raw.shellControllers)
      ? raw.shellControllers.filter((x: unknown) => typeof x === 'string' && /^~[a-z-]+$/.test(x)) : [],
    hermes: {
      enabled: h.enabled === true,
      bin: typeof h.bin === 'string' ? expandHome(h.bin) : 'hermes',
      dailyCapUsd: typeof h.dailyCapUsd === 'number' ? h.dailyCapUsd : 5,
      openrouterKey: typeof h.openrouterKey === 'string' ? h.openrouterKey : '',
    },
  };
}

// Map a project to its fleet set in the config file: a temp file renamed
// over it, so a crash never leaves half a config. Every other key is kept,
// and the file stays mode 600 (it can hold an OpenRouter key).
export function addFleetSet(path: string, project: string, set: string): void {
  const raw = JSON.parse(readFileSync(path, 'utf8'));
  raw.fleet = raw.fleet && typeof raw.fleet === 'object' ? raw.fleet : {};
  raw.fleet.sets = { ...(raw.fleet.sets ?? {}), [project]: set };
  const tmp = join(dirname(path), `.harness.json.${process.pid}.tmp`);
  writeFileSync(tmp, JSON.stringify(raw, null, 2) + '\n', { mode: 0o600 });
  chmodSync(tmp, 0o600);
  renameSync(tmp, path);
}
