// Maintains the connection to the ship's lick socket: framing, reassembly,
// reconnect with backoff. Emits: 'connect', 'disconnect', 'connect-error' (msg),
// 'request' (id, ShipRequest), 'protocol-error' (msg).
import net from 'node:net';
import { EventEmitter } from 'node:events';
import { decodeNoun, encodeEvent, type HarnessEvent, type ShipRequest } from './envelope.js';
import { deframe } from './jamcue.js';

export class LickClient extends EventEmitter {
  private sock: net.Socket | null = null;
  private isConnected = false;
  private inbuf: Uint8Array = new Uint8Array(0);
  private stopped = false;
  // monotonic per process; resets to 0 on daemon restart — ids are tracing-only, the ship treats them as opaque
  private evId = 0;
  private backoff: number;
  private reconnectTimer: NodeJS.Timeout | null = null;

  private lastError = '';

  constructor(private sockPath: string, private opts: { reconnectMs?: number } = {}) {
    super();
    this.backoff = opts.reconnectMs ?? 1000;
    // sun_path holds 108 bytes including the NUL. A longer path never
    // connects, and the failure looked like a ship that is simply down.
    if (Buffer.byteLength(sockPath) > 107)
      throw new Error(`lick socket path is ${Buffer.byteLength(sockPath)} bytes, over the unix limit of 108; `
        + `point the pier at a short symlink instead (e.g. ln -s <pier> ~/piers/<name>)`);
  }

  start(): Promise<void> { this.stopped = false; this.connect(); return Promise.resolve(); }

  private connect(): void {
    this.reconnectTimer = null;
    if (this.stopped) return;
    const sock = net.connect(this.sockPath);
    this.sock = sock;
    sock.on('connect', () => {
      this.isConnected = true;
      this.backoff = this.opts.reconnectMs ?? 1000;
      this.lastError = '';
      this.emit('connect');
    });
    sock.on('data', (chunk: Buffer) => this.onData(chunk));
    // close fires next and reconnects; report each distinct error once so a
    // down ship does not spam the log every retry
    sock.on('error', (err: NodeJS.ErrnoException) => {
      const msg = `${err.code ?? 'error'}: ${err.message}`;
      if (msg !== this.lastError) { this.lastError = msg; this.emit('connect-error', msg); }
    });
    sock.on('close', () => {
      this.isConnected = false;
      this.sock = null;
      this.inbuf = new Uint8Array(0);
      this.emit('disconnect');
      if (!this.stopped) {
        const wait = this.backoff;
        this.backoff = Math.min(this.backoff * 2, 30_000);
        // no unref: keep the event loop alive while disconnected; stop() clears it
        this.reconnectTimer = setTimeout(() => this.connect(), wait);
      }
    });
  }

  private onData(chunk: Buffer): void {
    const merged = new Uint8Array(this.inbuf.length + chunk.length);
    merged.set(this.inbuf); merged.set(chunk, this.inbuf.length);
    this.inbuf = merged;
    try {
      for (;;) {
        const f = deframe(this.inbuf);
        if (!f) break;
        this.inbuf = f.rest;
        const got = decodeNoun(f.noun);
        if (!got) continue;
        // one with an id is answered (the harness sends an error event)
        if ('error' in got) { this.emit('protocol-error', got.error, got.id, got.sid); continue; }
        if ('req' in got) this.emit('request', got.id, got.req satisfies ShipRequest);
        // kind:'event' from the ship is unexpected — ignore
      }
    } catch (err) {
      // a corrupt frame (cue throw) means the stream is desynced; drop the
      // connection and let reconnect resync from a clean buffer
      this.emit('protocol-error', String(err));
      this.sock?.destroy();
    }
  }

  sendEvent(event: HarnessEvent): void {
    if (!this.isConnected) return;   // disconnected: events are dropped; the ship resyncs via hello on reconnect
    this.sock?.write(encodeEvent(`ev-${this.evId++}`, event));
  }

  get connected(): boolean { return this.isConnected; }

  stop(): Promise<void> {
    this.stopped = true;
    if (this.reconnectTimer) { clearTimeout(this.reconnectTimer); this.reconnectTimer = null; }
    this.sock?.destroy();
    return Promise.resolve();
  }
}
