// Antigravity driver: Google's agent harness, run unmodified as its own CLI
// in ACP mode (`agy acp`), signed in with its own cached login. Its terms
// allow exactly this ("wrapping it with a third-party UI (e.g., via agent
// client protocol)"); reins never reads or reuses its credentials. A rich
// ACP session (acp.ts): tool calls in full, modes, models, interrupt.
import type { Driver, DriverSession } from '../driver.js';
import type { AgentDescriptor, Sid } from '../envelope.js';
import { RichAcpSession } from './acp.js';

export const ANTIGRAVITY_AGENT = 'antigravity';

export class AntigravityDriver implements Driver {
  readonly type = ANTIGRAVITY_AGENT;
  constructor(private bin: string, private args: string[] = ['acp']) {}
  discover(): Promise<AgentDescriptor[]> {
    return Promise.resolve([{ id: ANTIGRAVITY_AGENT, type: ANTIGRAVITY_AGENT, name: 'Antigravity (Gemini)', meta: '{}' }]);
  }
  start(_sid: Sid, _agentId: string, cwd: string, opts: string): DriverSession {
    return new RichAcpSession({
      name: 'agy', bin: this.bin, args: this.args, rich: true,
      signIn: 'Antigravity is not signed in on this machine: run `agy acp --login` there once',
    }, cwd, opts);
  }
}
