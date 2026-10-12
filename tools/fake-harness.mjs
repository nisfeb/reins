// fake-harness.mjs <pier-path>
// Connects to <pier>/.urb/dev/reins/reins.sock and plays a scripted
// echo agent for end-to-end tests. Zero tokens, deterministic.
import net from 'node:net';
import { frame, deframe, stringToCord, cordToString } from './jamcue.mjs';

const pier = process.argv[2];
if (!pier) { console.error('usage: fake-harness.mjs <pier-path>'); process.exit(1); }
const sockPath = `${pier}/.urb/dev/reins/reins.sock`;

const sock = net.connect(sockPath, () => {
  console.log(`connected to ${sockPath}`);
  sendEvent({
    type: 'hello', version: 1, drivers: ['echo'],
    agents: [{ id: 'echo', type: 'echo', name: 'Echo Agent', meta: '{}' }],
    live: [],
  });
});

let inbuf = new Uint8Array(0);
let evId = 0;

function sendEvent(body) {
  const env = JSON.stringify({ v: 1, id: `ev-${evId++}`, kind: 'event', body });
  sock.write(frame([stringToCord('reins'), stringToCord(env)]));
  console.log('>>', env);
}

sock.on('data', (chunk) => {
  const merged = new Uint8Array(inbuf.length + chunk.length);
  merged.set(inbuf); merged.set(chunk, inbuf.length);
  inbuf = merged;
  for (;;) {
    const got = deframe(inbuf);
    if (!got) break;
    inbuf = got.rest;
    handle(got.noun);
  }
});

function handle(noun) {
  if (typeof noun === 'bigint') return console.log('<< unexpected atom');
  const env = JSON.parse(cordToString(noun[1]));
  console.log('<<', JSON.stringify(env));
  if (env.kind !== 'req') return;
  const b = env.body;
  switch (b.action) {
    case 'start':
      sendEvent({ type: 'status', sid: b.sid, status: 'running', detail: '' });
      {
        let mode = 'default';
        try { const o = JSON.parse(b.opts); if (typeof o.permissionMode === 'string') mode = o.permissionMode; } catch { /* echo */ }
        sendEvent({ type: 'output', sid: b.sid, content: JSON.stringify({ mode }) });
      }
      break;
    case 'send':
      if (b.text.includes('permit')) {
        sendEvent({ type: 'permission-request', sid: b.sid, reqId: 'perm-1',
                    tool: 'dangerous-tool', input: '{"arg":1}' });
      } else {
        sendEvent({ type: 'output', sid: b.sid,
                    content: JSON.stringify({ text: `echo: ${b.text}${Array.isArray(b.images) && b.images.length ? ` [images: ${b.images.length}]` : ''}` }) });
        sendEvent({ type: 'status', sid: b.sid, status: 'running', detail: 'turn done' });
      }
      break;
    case 'permission':
      sendEvent({ type: 'output', sid: b.sid,
                  content: JSON.stringify({ text: `permission ${b.verdict} received` }) });
      break;
    case 'kill':
      sendEvent({ type: 'status', sid: b.sid, status: 'killed', detail: '' });
      break;
    case 'mode':
      sendEvent({ type: 'output', sid: b.sid, content: JSON.stringify({ mode: b.mode }) });
      break;
  }
}

sock.on('error', (e) => { console.error('socket error:', e.message); process.exit(1); });
sock.on('close', () => { console.log('socket closed'); process.exit(0); });
