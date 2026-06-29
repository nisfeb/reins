// reins harness entry point. Config via env:
//   REINS_SOCKET  full socket path (wins), or
//   REINS_PIER    pier path → <pier>/.urb/dev/reins/reins.sock
//   REINS_DRIVERS comma list (default: echo,claude-code)
import { Harness } from './harness.js';
import { EchoDriver } from './drivers/echo.js';
import type { Driver } from './driver.js';

const sockPath = process.env.REINS_SOCKET
  ?? (process.env.REINS_PIER ? `${process.env.REINS_PIER}/.urb/dev/reins/reins.sock` : null);
if (!sockPath) { console.error('set REINS_SOCKET or REINS_PIER'); process.exit(1); }

const wanted = (process.env.REINS_DRIVERS ?? 'echo,claude-code').split(',').map(s => s.trim());
const drivers: Driver[] = [];
for (const name of wanted) {
  if (name === 'echo') drivers.push(new EchoDriver());
  else if (name === 'claude-code') {
    const { ClaudeCodeDriver } = await import('./drivers/claude-code.js');
    drivers.push(new ClaudeCodeDriver());
  } else console.error(`unknown driver ${name}, skipping`);
}

const harness = new Harness(sockPath, drivers);
await harness.start();
console.log(`reins harness up: socket=${sockPath} drivers=${wanted.join(',')}`);

for (const sig of ['SIGINT', 'SIGTERM'] as const) {
  process.on(sig, () => { void harness.stop().then(() => process.exit(0)); });
}
