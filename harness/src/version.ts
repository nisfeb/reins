// Version handshake: what this harness says of itself in its hello. PROTOCOL
// must equal the desk's ++protocol (desk/lib/reins.hoon); bump both with any
// change to the ship <-> harness protocol.
import { readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { runFile, type Run } from './reports.js';
import { git } from './git.js';
import type { AgentDescriptor } from './envelope.js';

export const PROTOCOL = 19;

// harness/, whatever the working directory
export const HARNESS_DIR = resolve(dirname(fileURLToPath(import.meta.url)), '..');

export interface HarnessVersion { version: string; sha: string; protocol: number }

export function packageVersion(dir: string = HARNESS_DIR): string {
  try {
    const v = JSON.parse(readFileSync(join(dir, 'package.json'), 'utf8')).version;
    return typeof v === 'string' ? v : '';
  } catch { return ''; }
}

// The release this checkout is: client/gradle.properties' reins.versionName,
// which every release bumps (the harness ships in the same repo, and its
// package.json version is never bumped); '' when there is none.
export function releaseVersion(dir: string = HARNESS_DIR): string {
  try {
    const m = /^reins\.versionName\s*=\s*(\S+)\s*$/m.exec(readFileSync(join(dir, '..', 'client', 'gradle.properties'), 'utf8'));
    return m ? m[1] : '';
  } catch { return ''; }
}

// the checkout's HEAD now, short; '' outside a repo. Through the hardened
// runner: an update merges into this checkout, which an agent may write.
export async function checkoutSha(dir: string = HARNESS_DIR, run: Run = runFile): Promise<string> {
  try {
    return (await git(dir, ['rev-parse', '--short', 'HEAD'], { timeout: 10_000 }, run)).trim();
  } catch { return ''; }
}

// The agent whose inventory meta carries the harness's own checkout: the
// changes agent, always registered. The desk keeps a hello's harness
// object and a machine report as typed fields, dropping any other, but
// passes an agent's meta through as it is, to every client; an older
// client never reads this key.
export const CHECKOUT_CARRIER = 'changes';

// [agents] with the carrier's meta naming the commit this process runs and
// the one its checkout is at now: they differ once an update merged and the
// restart is still to come. Other meta keys are kept.
export function stampCheckout(agents: AgentDescriptor[], running: string, checkout: string): AgentDescriptor[] {
  return agents.map(a => {
    if (a.id !== CHECKOUT_CARRIER) return a;
    let meta: Record<string, unknown> = {};
    try {
      const m = JSON.parse(a.meta);
      if (m && typeof m === 'object' && !Array.isArray(m)) meta = m;
    } catch { /* not JSON: replaced */ }
    return { ...a, meta: JSON.stringify({ ...meta, harness: { running, checkout } }) };
  });
}

export async function harnessVersion(dir: string = HARNESS_DIR): Promise<HarnessVersion> {
  // read once, at start: the version of the code this process runs
  return { version: releaseVersion(dir) || packageVersion(dir), sha: await checkoutSha(dir), protocol: PROTOCOL };
}
