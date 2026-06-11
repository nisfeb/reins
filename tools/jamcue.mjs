// Minimal jam/cue (urbit noun serialization) + lick newt framing.
// Nouns: bigint (atom) | [noun, noun] (cell).

class BitWriter {
  constructor() { this.bits = []; }
  bit(b) { this.bits.push(b ? 1 : 0); }
  num(n, len) { for (let i = 0n; i < len; i++) this.bit((n >> i) & 1n); }
  toBigInt() {
    let out = 0n;
    for (let i = this.bits.length - 1; i >= 0; i--) out = (out << 1n) | BigInt(this.bits[i]);
    return out;
  }
}
class BitReader {
  constructor(n) { this.n = n; this.pos = 0n; }
  bit() { const b = (this.n >> this.pos) & 1n; this.pos++; return b; }
  num(len) {
    let out = 0n;
    for (let i = 0n; i < len; i++) out |= this.bit() << i;
    return out;
  }
}

const bitLength = (n) => (n === 0n ? 0n : BigInt(n.toString(2).length));

function mat(w, a) {
  if (a === 0n) { w.bit(1); return; }
  const b = bitLength(a);
  const c = bitLength(b);
  for (let i = 0n; i < c; i++) w.bit(0);
  w.bit(1);
  w.num(b & ((1n << (c - 1n)) - 1n), c - 1n);
  w.num(a, b);
}
function rub(r) {
  let c = 0n;
  while (r.bit() === 0n) c++;
  if (c === 0n) return 0n;
  const lowers = r.num(c - 1n);
  const b = lowers | (1n << (c - 1n));
  return r.num(b);
}

export function jam(noun) {
  const w = new BitWriter();
  const go = (n) => {
    if (typeof n === 'bigint') { w.bit(0); mat(w, n); }
    else { w.bit(1); w.bit(0); go(n[0]); go(n[1]); }
  };
  go(noun);
  return w.toBigInt();
}

export function cue(n) {
  const r = new BitReader(n);
  const refs = new Map();
  const go = () => {
    const start = r.pos;
    if (r.bit() === 0n) {
      const a = rub(r);
      refs.set(start, a);
      return a;
    }
    if (r.bit() === 0n) {
      const head = go(); const tail = go();
      const cell = [head, tail];
      refs.set(start, cell);
      return cell;
    }
    const at = rub(r);
    if (!refs.has(at)) throw new Error(`cue: bad backref ${at}`);
    return refs.get(at);
  };
  return go();
}

export function stringToCord(s) {
  const bytes = new TextEncoder().encode(s);
  let n = 0n;
  for (let i = bytes.length - 1; i >= 0; i--) n = (n << 8n) | BigInt(bytes[i]);
  return n;
}
export function cordToString(n) {
  const bytes = [];
  while (n > 0n) { bytes.push(Number(n & 0xffn)); n >>= 8n; }
  return new TextDecoder().decode(Uint8Array.from(bytes));
}

function bigintToBytesLE(n) {
  const bytes = [];
  while (n > 0n) { bytes.push(Number(n & 0xffn)); n >>= 8n; }
  return Uint8Array.from(bytes);
}
function bytesLEToBigint(bytes) {
  let n = 0n;
  for (let i = bytes.length - 1; i >= 0; i--) n = (n << 8n) | BigInt(bytes[i]);
  return n;
}

export function frame(noun) {
  const body = bigintToBytesLE(jam(noun));
  const out = new Uint8Array(5 + body.length);
  out[0] = 0;
  new DataView(out.buffer).setUint32(1, body.length, true);
  out.set(body, 5);
  return out;
}
export function deframe(buf) {
  if (buf.length < 5) return null;
  const len = new DataView(buf.buffer, buf.byteOffset).getUint32(1, true);
  if (buf.length < 5 + len) return null;
  const noun = cue(bytesLEToBigint(buf.subarray(5, 5 + len)));
  return { noun, rest: buf.subarray(5 + len) };
}
