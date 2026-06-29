// fake-ship.ts — plays the SHIP side of the lick socket for tests.
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import fs from 'node:fs';
import { EventEmitter } from 'node:events';
import { decodeMessage, type Decoded } from '../src/envelope.js';
import { frame, deframe, stringToCord } from '../src/jamcue.js';

// Deframe one message off the front of buf; decode the consumed slice.
// Returns null when buf doesn't yet hold a complete frame.
function decodeOne(buf: Uint8Array): { decoded: Decoded | null; rest: Uint8Array } | null {
  const f = deframe(buf);
  if (!f) return null;
  const consumed = buf.subarray(0, buf.length - f.rest.length);
  return { decoded: decodeMessage(consumed), rest: f.rest };
}

export class FakeShip extends EventEmitter {
  readonly sockPath: string;
  private server: net.Server;
  private conn: net.Socket | null = null;
  private inbuf: Uint8Array = new Uint8Array(0);
  readonly received: Decoded[] = [];

  constructor() {
    super();
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'reins-fake-'));
    this.sockPath = path.join(dir, 'reins.sock');
    this.server = net.createServer((sock) => {
      this.conn = sock;
      this.emit('connect');
      sock.on('data', (chunk: Buffer) => {
        const merged = new Uint8Array(this.inbuf.length + chunk.length);
        merged.set(this.inbuf); merged.set(chunk, this.inbuf.length);
        this.inbuf = merged;
        for (;;) {
          const got = decodeOne(this.inbuf);
          if (!got) break;
          this.inbuf = got.rest;
          if (got.decoded) {
            this.received.push(got.decoded);
            this.emit('message', got.decoded);
          }
        }
      });
      sock.on('close', () => { this.conn = null; this.emit('disconnect'); });
    });
  }

  listen(): Promise<void> { return new Promise(r => this.server.listen(this.sockPath, () => r())); }

  sendReq(id: string, body: object): void {
    const env = JSON.stringify({ v: 1, id, kind: 'req', body });
    this.conn!.write(frame([stringToCord('reins'), stringToCord(env)]));
  }

  // Write raw bytes on the live connection — for split-frame tests.
  writeRaw(buf: Uint8Array): void { this.conn!.write(buf); }

  dropConnection(): void { this.conn?.destroy(); }

  close(): Promise<void> { this.conn?.destroy(); return new Promise(r => this.server.close(() => r())); }
}
