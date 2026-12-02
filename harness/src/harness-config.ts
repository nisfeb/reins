// The app's harness settings: the harness-config pseudo-agent. A session
// started with it reads or changes five sections of harness.json
// (claudeCaps, backups, shell, shellControllers, autoAllowSeconds) and
// nothing else. Only the
// machine's owner may: the desk sets "owner" on the start for its own ship
// or its only allowed ship and nacks anyone else, and a start without it
// (an older desk) is refused here. Every field is checked; an unknown key
// refuses the whole request; no other key of the file is ever read back.
import { EventEmitter } from 'node:events';
import type { DriverSession } from './driver.js';
import type { Caps } from './caps.js';
import { GLOB, type BackupsConfig } from './backups.js';
import { AUTO_ALLOW_MAX, AUTO_ALLOW_MIN, CAP_KEYS, autoAllowOk, configSections, loadConfig, writeConfigSections, type ConfigSections } from './config.js';
import { isCanonicalPatp } from './patp.js';

export const HARNESS_CONFIG_AGENT = 'harness-config';
export const HARNESS_CONFIG_DESCRIPTOR = { id: HARNESS_CONFIG_AGENT, type: HARNESS_CONFIG_AGENT, name: 'Harness settings', meta: '{}' };

export type Section = keyof ConfigSections;
export type ConfigRequest =
  | { action: 'get' }
  | { action: 'set'; patch: Partial<ConfigSections> }
  | { error: string };

const SECTIONS: Section[] = ['claudeCaps', 'backups', 'shell', 'shellControllers', 'autoAllowSeconds'];
const MAX_USD = 10_000;
const MAX_CONTROLLERS = 16;

const isObj = (x: unknown): x is Record<string, unknown> => !!x && typeof x === 'object' && !Array.isArray(x);

function unknownKey(o: Record<string, unknown>, known: readonly string[], prefix = ''): string | null {
  const k = Object.keys(o).find(k => !known.includes(k));
  return k === undefined ? null : `unknown key "${prefix}${k}"`;
}

function checkCaps(c: unknown): Caps | string {
  if (!isObj(c)) return 'claudeCaps must be an object or null';
  const bad = unknownKey(c, [...CAP_KEYS, 'warnPct'], 'claudeCaps.');
  if (bad) return bad;
  const out: Caps = {};
  for (const k of ['perSessionUsd', 'perDayUsd'] as const) {
    if (c[k] === undefined) continue;
    const v = c[k];
    if (typeof v !== 'number' || !Number.isFinite(v) || v <= 0 || v > MAX_USD) return `claudeCaps.${k} must be above 0 and at most ${MAX_USD}`;
    out[k] = v;
  }
  for (const k of ['perSessionTokens', 'perDayTokens'] as const) {
    if (c[k] === undefined) continue;
    const v = c[k];
    if (!Number.isSafeInteger(v) || (v as number) <= 0) return `claudeCaps.${k} must be a whole number above 0`;
    out[k] = v as number;
  }
  if (c.warnPct !== undefined) {
    if (!Number.isInteger(c.warnPct) || (c.warnPct as number) < 1 || (c.warnPct as number) > 99) return 'claudeCaps.warnPct must be a whole number from 1 to 99';
    out.warnPct = c.warnPct as number;
  }
  if (!CAP_KEYS.some(k => out[k] !== undefined)) return 'claudeCaps has no cap; send null to remove the caps';
  return out;
}

// stricter than loading: the host must start with a letter or digit
const TARGET = /^[a-z_][a-z0-9_-]{0,31}@[A-Za-z0-9][A-Za-z0-9.-]{0,252}$/;

function checkBackups(b: unknown): BackupsConfig | string {
  if (!isObj(b)) return 'backups must be an object or null';
  const bad = unknownKey(b, ['sshTarget', 'sshPort', 'glob', 'keep'], 'backups.');
  if (bad) return bad;
  if (typeof b.sshTarget !== 'string' || !TARGET.test(b.sshTarget)) return 'backups.sshTarget must be user@host';
  if (!Number.isInteger(b.sshPort) || (b.sshPort as number) < 1 || (b.sshPort as number) > 65535) return 'backups.sshPort must be a port from 1 to 65535';
  if (b.glob !== GLOB) return `backups.glob must be ${GLOB}`;
  if (!Number.isInteger(b.keep) || (b.keep as number) < 1 || (b.keep as number) > 100) return 'backups.keep must be a whole number from 1 to 100';
  return { sshTarget: b.sshTarget, sshPort: b.sshPort as number, glob: b.glob, keep: b.keep as number };
}

function checkControllers(x: unknown): string[] | string {
  if (!Array.isArray(x)) return 'shellControllers must be a list of ships';
  if (x.length > MAX_CONTROLLERS) return `shellControllers takes at most ${MAX_CONTROLLERS} ships`;
  const seen = new Set<string>();
  for (const s of x) {
    if (!isCanonicalPatp(s)) return `shellControllers: ${JSON.stringify(s)} is not a canonical ship name`;
    if (seen.has(s)) return `shellControllers: ${s} is listed twice`;
    seen.add(s);
  }
  return [...seen];
}

/** A request's opts, checked against the sections as they stand ([current]). */
export function parseConfigRequest(opts: string, current: ConfigSections): ConfigRequest {
  let o: unknown;
  try { o = JSON.parse(opts); } catch { /* below */ }
  if (!isObj(o)) return { error: 'the request must be a JSON object' };
  if (o.action === 'get') {
    const bad = unknownKey(o, ['action']);
    return bad ? { error: bad } : { action: 'get' };
  }
  if (o.action !== 'set') return { error: `unknown action ${JSON.stringify(o.action)}` };
  const bad = unknownKey(o, ['action', 'confirmShell', ...SECTIONS]);
  if (bad) return { error: bad };
  if ('confirmShell' in o && (o.confirmShell !== true || o.shell !== true)) {
    return { error: 'confirmShell goes only with shell: true' };
  }
  if (!SECTIONS.some(k => k in o)) return { error: 'nothing to set' };
  const patch: Partial<ConfigSections> = {};
  if ('claudeCaps' in o) {
    const c = o.claudeCaps === null ? null : checkCaps(o.claudeCaps);
    if (typeof c === 'string') return { error: c };
    patch.claudeCaps = c;
  }
  if ('backups' in o) {
    const b = o.backups === null ? null : checkBackups(o.backups);
    if (typeof b === 'string') return { error: b };
    patch.backups = b;
  }
  if ('shellControllers' in o) {
    const c = checkControllers(o.shellControllers);
    if (typeof c === 'string') return { error: c };
    patch.shellControllers = c;
  }
  if ('autoAllowSeconds' in o) {
    const v = o.autoAllowSeconds;
    if (v !== null && !autoAllowOk(v)) return { error: `autoAllowSeconds must be null or a whole number from ${AUTO_ALLOW_MIN} to ${AUTO_ALLOW_MAX}` };
    patch.autoAllowSeconds = v as number | null;
  }
  if ('shell' in o) {
    if (typeof o.shell !== 'boolean') return { error: 'shell must be true or false' };
    patch.shell = o.shell;
  }
  const turningOn = patch.shell === true && !current.shell;
  if (turningOn) {
    if (o.confirmShell !== true) return { error: 'turning the shell on needs confirmShell: true' };
    if (!patch.shellControllers?.length) return { error: 'turning the shell on needs shellControllers, at least one ship, in the same request' };
  }
  const shellAfter = patch.shell ?? current.shell;
  if (shellAfter && patch.shellControllers && !patch.shellControllers.length) {
    return { error: 'shellControllers may not be empty while the shell is on; turn the shell off instead' };
  }
  return { action: 'set', patch };
}

export interface ConfigSessionDeps {
  cfgPath: string;
  /** Put the new sections in force where the running harness can: what took effect, and what waits for a restart. */
  apply: (after: ConfigSections, touched: Section[]) => { applied: Section[]; restart: Section[] };
}

// Not an agent: one get or set, then done. send/permission/kill are ignored.
export class HarnessConfigSession implements DriverSession {
  readonly events = new EventEmitter();

  constructor(opts: string, owner: boolean, private d: ConfigSessionDeps) {
    queueMicrotask(() => this.go(opts, owner));
  }

  private end(status: 'done' | 'failed', detail: string) { this.events.emit('status', { status, detail }); }

  private go(opts: string, owner: boolean) {
    if (!owner) {
      return this.end('failed', 'harness settings refused: only the machine\'s owner may (the desk here does not say so; update it)');
    }
    try {
      const current = configSections(loadConfig(this.d.cfgPath));
      const req = parseConfigRequest(opts, current);
      if ('error' in req) return this.end('failed', `harness settings refused: ${req.error}`);
      let applied: Section[] = [], restart: Section[] = [];
      let now = current;
      if (req.action === 'set') {
        const patch = req.patch;
        writeConfigSections(this.d.cfgPath, raw => {
          for (const k of SECTIONS) {
            if (!(k in patch)) continue;
            const v = patch[k];
            if (v === null) delete raw[k]; else raw[k] = v;
          }
        });
        now = configSections(loadConfig(this.d.cfgPath));
        ({ applied, restart } = this.d.apply(now, SECTIONS.filter(k => k in patch)));
      }
      this.events.emit('output', { content: JSON.stringify({ harnessConfig: now, applied, restart }) });
      this.end('done', req.action === 'get' ? 'harness settings read'
        : restart.length ? `harness settings saved; restart the harness for ${restart.join(', ')}` : 'harness settings saved');
    } catch (e: any) {
      this.end('failed', `harness settings failed: ${String(e?.message ?? e).split('\n')[0]}`);
    }
  }

  send(): void {}
  answerPermission(): void {}
  kill(): void {}
}
