// Harness config: ~/.config/reins/harness.json (mode 600). Missing file or
// fields fall back to defaults; env vars in index.ts still win over it.
import { readFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';

export interface Account { id: string; configDir: string }
export interface Config {
  pier?: string;
  accounts: Account[];
  projectRoots: string[];
  fleet: { bin: string; sets: Record<string, string> } | null;
  hermes: { enabled: boolean; bin: string; dailyCapUsd: number; openrouterKey: string };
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
  return {
    pier: typeof raw.pier === 'string' ? expandHome(raw.pier) : undefined,
    accounts,
    projectRoots: Array.isArray(raw.projectRoots) ? raw.projectRoots.map(expandHome) : [],
    fleet: raw.fleet && typeof raw.fleet.bin === 'string'
      ? { bin: expandHome(raw.fleet.bin), sets: raw.fleet.sets ?? {} } : null,
    hermes: {
      enabled: h.enabled === true,
      bin: typeof h.bin === 'string' ? expandHome(h.bin) : 'hermes',
      dailyCapUsd: typeof h.dailyCapUsd === 'number' ? h.dailyCapUsd : 5,
      openrouterKey: typeof h.openrouterKey === 'string' ? h.openrouterKey : '',
    },
  };
}
