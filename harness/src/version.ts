// Version handshake: what this harness says of itself in its hello. PROTOCOL
// must equal the desk's ++protocol (desk/lib/reins.hoon); bump both with any
// change to the ship <-> harness protocol.
import { readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { runFile, type Run } from './reports.js';

export const PROTOCOL = 14;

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

export async function checkoutSha(dir: string = HARNESS_DIR, run: Run = runFile): Promise<string> {
  try {
    const { stdout } = await run('git', ['-C', dir, 'rev-parse', '--short', 'HEAD'], { timeout: 10_000 });
    return stdout.trim();
  } catch { return ''; }
}

export async function harnessVersion(dir: string = HARNESS_DIR): Promise<HarnessVersion> {
  // read once, at start: the version of the code this process runs
  return { version: releaseVersion(dir) || packageVersion(dir), sha: await checkoutSha(dir), protocol: PROTOCOL };
}
