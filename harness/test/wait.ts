// Condition waits for tests: poll until [cond] holds instead of sleeping a
// fixed time, which is flaky under load and slow when idle.
import { setTimeout as sleep } from 'node:timers/promises';

export async function waitFor(cond: () => unknown, timeoutMs = 5_000, what = 'condition'): Promise<void> {
  const until = Date.now() + timeoutMs;
  for (;;) {
    if (await cond()) return;
    if (Date.now() > until) throw new Error(`timed out after ${timeoutMs} ms waiting for ${what}`);
    await sleep(10);
  }
}
