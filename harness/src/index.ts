// reins harness entry point. Config via env (harness/README.md has the
// full table):
//   REINS_SOCKET  full socket path (wins), or
//   REINS_PIER    pier path → <pier>/.urb/dev/reins/reins.sock (falls back to pier in harness.json)
//   REINS_CONFIG  config file path (default ~/.config/reins/harness.json);
//                 the files kept beside it move with it
//   REINS_DRIVERS comma list (default: echo,claude-code); hermes, the
//                 shell, new-project, backups and changes come from
//                 harness.json or are always registered
//   REINS_ECHO_USAGE=1  the echo driver emits fake usage (fleet e2e)
//   FLEET_HOME    the fleet CLI's home (default ~/fleet), read by fleet.ts
//   HTTPS_PROXY   heeded through Node's own proxy support (useEnvProxy);
//                 NODE_USE_ENV_PROXY=1 means Node already does
//   CLAUDE_AUTOCOMPACT_PCT_OVERRIDE  passed to Claude sessions, set to 80
//                 when unset (drivers/claude-code.ts)
import { homedir } from 'node:os';
import { dirname, join } from 'node:path';
import { controlPath } from './control.js';
import { Harness } from './harness.js';
import { EchoDriver } from './drivers/echo.js';
import { loadConfig, DEFAULT_PATH } from './config.js';
import type { Driver } from './driver.js';
import { useEnvProxy } from './login.js';
import { tokensBeside } from './tokens.js';

// before any request: Node's fetch heeds HTTPS_PROXY only when told to
useEnvProxy();

const cfg = loadConfig(process.env.REINS_CONFIG);
const cfgPath = process.env.REINS_CONFIG ?? DEFAULT_PATH;
const pier = process.env.REINS_PIER ?? cfg.pier;
const sockPath = process.env.REINS_SOCKET
  ?? (pier ? `${pier}/.urb/dev/reins/reins.sock` : null);
if (!sockPath) { console.error('set REINS_SOCKET or REINS_PIER'); process.exit(1); }

const wanted = (process.env.REINS_DRIVERS ?? 'echo,claude-code').split(',').map(s => s.trim());
const drivers: Driver[] = [];
let caps: import('./caps.js').CapTracker | null = null;
let claude: import('./drivers/claude-code.js').ClaudeCodeDriver | null = null;
for (const name of wanted) {
  if (name === 'echo') drivers.push(new EchoDriver());
  else if (name === 'claude-code') {
    const { ClaudeCodeDriver } = await import('./drivers/claude-code.js');
    const { CapTracker } = await import('./caps.js');
    // cost caps, with the day's spend kept beside the config; always made,
    // so caps set later from the app's harness settings apply at once
    caps = new CapTracker(cfg.claudeCaps ?? {}, join(dirname(cfgPath), 'claude-spend.json'));
    // the account tokens a login request stores beside harness.json
    // and the mail connections a connection request stores beside it
    const { connectionsPath, loadConnections } = await import('./connections.js');
    const connPath = connectionsPath(cfgPath);
    claude = new ClaudeCodeDriver(cfg.accounts, undefined, caps, tokensBeside(cfgPath), undefined, cfg.claudeModels ?? undefined, cfg.projectHosts,
      undefined, id => loadConnections(connPath)[id]);
    drivers.push(claude);
  } else console.error(`unknown driver ${name}, skipping`);
}

// running Claude sessions are kept here across a restart (or a crash)
const harness = new Harness(sockPath, drivers, { cfg, cfgPath, pier, stateFile: join(dirname(cfgPath), 'harness-sessions.json'), legacyStateFile: join(dirname(cfgPath), 'sessions.json'), caps, worktrees: {}, restarts: {}, reclaim: {}, drain: {},
  // the reins CLI's socket (control.ts)
  control: controlPath(),
  // made only while the config allows; the ones already made are still swept
  taskTrees: { file: join(dirname(cfgPath), 'task-worktrees.json'), create: cfg.taskWorktrees } });
// each mail call and secret a Claude session is given, for the activity log
if (claude) claude.onAudit = (sid, e) => harness.audit(sid, e);
// the line-mode shell, only when this machine opts in
if (cfg.shell) {
  const { ShellDriver, reapOrphans } = await import('./drivers/shell.js');
  reapOrphans();   // shells a crashed harness left behind
  drivers.push(new ShellDriver(cfg.shellControllers));
}
if (cfg.newProject) {
  const np = { ...cfg.newProject, stateFile: join(dirname(cfgPath), 'new-project-failed.json'), roots: cfg.projectRoots };
  const { NewProjectDriver } = await import('./drivers/new-project.js');
  drivers.push(new NewProjectDriver(np, {
    onCreated: name => harness.registerProject(np.root, name),
    onCreatedPlain: () => harness.rescanProjects(),
  }));
}
// always registered: backups turned on from the app's harness settings
// apply without a restart (the agent is listed only while they are set up)
{
  const { BackupsDriver } = await import('./backups.js');
  drivers.push(new BackupsDriver(cfg.backups));
}
// always registered: the app's read-only Changes panel (a session's commits and diffs)
const { ChangesDriver } = await import('./changes.js');
const changes = new ChangesDriver();
drivers.push(changes);
if (cfg.hermes.enabled) {
  const { SpendTracker } = await import('./spend.js');
  const { HermesDriver } = await import('./drivers/hermes.js');
  const spend = new SpendTracker(cfg.hermes.openrouterKey, cfg.hermes.dailyCapUsd);
  const refreshSpend = async () => { await spend.refresh(); harness.reporter.setSpend(spend.body()); };
  drivers.push(new HermesDriver(cfg.hermes.bin, { check: () => spend.check(), refresh: refreshSpend }));
  await refreshSpend();
  setInterval(() => void refreshSpend(), 5 * 60_000).unref();
}
// Antigravity: listed where its CLI is installed (or configured), unless turned off
let antigravity: import('./drivers/antigravity.js').AntigravityDriver | null = null;
if (cfg.antigravity.enabled !== false) {
  const { findBin } = await import('./config.js');
  const bin = cfg.antigravity.bin || findBin('agy', [join(homedir(), '.local', 'bin', 'agy')]);
  if (bin) {
    const { AntigravityDriver } = await import('./drivers/antigravity.js');
    antigravity = new AntigravityDriver(bin);
    antigravity.onChange = () => harness.inventoryChanged();
    drivers.push(antigravity);
  } else if (cfg.antigravity.enabled === true) console.error('antigravity: agy not found; set antigravity.bin in harness.json');
}
if (caps) caps.onChange = () => harness.inventoryChanged();
changes.gitStartOf = of => harness.gitStartOf(of);
// each account's real login, for the app's Accounts panel: checked off the
// start path (the CLI takes a moment), then every 10 min and after a login
const refreshLogins = async () => {
  if (claude && await claude.refreshLogins().catch(() => false)) harness.inventoryChanged();
  // Antigravity's quota and sign-in, on the same beat (a turn also asks)
  if (antigravity && await antigravity.refreshUsage().catch(() => false)) harness.inventoryChanged();
};
harness.onLogin = () => void refreshLogins();
// each project host's mount, asked after every minute: a change shows in the app
const refreshHosts = async () => {
  if (claude && await claude.refreshHosts().catch(() => false)) harness.inventoryChanged();
};
if (cfg.projectHosts.length) setInterval(() => void refreshHosts(), 60_000).unref();
setInterval(() => void refreshLogins(), 10 * 60_000).unref();
await harness.start();
console.log(`reins harness up: socket=${sockPath} drivers=${wanted.join(',')}`);
void refreshLogins();
void refreshHosts();

for (const sig of ['SIGINT', 'SIGTERM'] as const) {
  process.on(sig, () => { void harness.stop().then(() => process.exit(0)); });
}
