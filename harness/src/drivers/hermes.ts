// Hermes driver: runs `hermes acp`, a plain ACP session (acp.ts) with
// OpenRouter spend guarding its starts.
import { withReinsSid, type Driver, type DriverSession } from '../driver.js';
import type { AgentDescriptor, Sid } from '../envelope.js';
import { AcpSession, type Spend } from './acp.js';

export class HermesDriver implements Driver {
  readonly type = 'hermes';
  constructor(private bin: string, private spend: Spend, private args: string[] = ['acp']) {}
  discover(): Promise<AgentDescriptor[]> {
    return Promise.resolve([{ id: 'hermes', type: 'hermes', name: 'Hermes (OpenRouter)', meta: JSON.stringify({ cost: 'openrouter' }) }]);
  }
  start(sid: Sid, _agentId: string, cwd: string, opts: string): DriverSession {
    return new AcpSession({ name: 'hermes', bin: this.bin, args: this.args, spend: this.spend }, cwd, withReinsSid(opts, sid.key));
  }
}
