// Minimal jam/cue (urbit noun serialization) + lick newt framing.
// Nouns: bigint (atom) | [noun, noun] (cell).

export type Noun = bigint | [Noun, Noun];

// Byte-oriented bit accumulator: bits land LSB-first in a growing byte array,
// so toBigInt is a single LE-bytes→bigint pass (the old per-bit bigint shift
// was O(n²) and dominated large frames).
class BitWriter {
  private bytes: number[] = [];
  private cur = 0;    // partial byte under construction
  private off = 0;    // bits filled in cur (0..7)
  bit(b: boolean | 0 | 1): void {
    if (b) this.cur |= 1 << this.off;
    if (++this.off === 8) { this.bytes.push(this.cur); this.cur = 0; this.off = 0; }
  }
  num(n: bigint, len: bigint): void {
    // Convert n to bytes once, then emit bits with O(1) array reads —
    // a per-bit `n >> i` on a large bigint would be quadratic.
    const nb = bigintToBytesLE(n);
    const L = Number(len);
    for (let i = 0; i < L; i++) this.bit(((nb[i >> 3] ?? 0) >> (i & 7)) & 1 ? 1 : 0);
  }
  toBigInt(): bigint {
    const all = this.off > 0 ? [...this.bytes, this.cur] : this.bytes;
    return bytesLEToBigint(Uint8Array.from(all));
  }
}

// Byte-oriented reader: the input bigint is converted to bytes once; each
// bit() is then an O(1) array read. Bits past the end read as 0, matching
// the old bigint-shift semantics (see the truncation note above rub).
// bound is set to bytes.length * 8; rub() checks it in its zero-run loop
// to throw instead of spinning forever on a malformed bitstream.
class BitReader {
  private bytes: Uint8Array;
  private p = 0;        // bit position (number; jam streams stay < 2^53 bits)
  readonly bound: number;
  constructor(n: bigint) { this.bytes = bigintToBytesLE(n); this.bound = this.bytes.length * 8; }
  get pos(): bigint { return BigInt(this.p); }
  bit(): bigint {
    const b = ((this.bytes[this.p >> 3] ?? 0) >> (this.p & 7)) & 1;
    this.p++;
    return BigInt(b);
  }
  num(len: bigint): bigint {
    const L = Number(len);
    const out = new Uint8Array((L + 7) >> 3);
    for (let i = 0; i < L; i++) {
      if (((this.bytes[this.p >> 3] ?? 0) >> (this.p & 7)) & 1) out[i >> 3] |= 1 << (i & 7);
      this.p++;
    }
    return bytesLEToBigint(out);
  }
}

const bitLength = (n: bigint): bigint => (n === 0n ? 0n : BigInt(n.toString(2).length));

function mat(w: BitWriter, a: bigint): void {
  if (a === 0n) { w.bit(1); return; }
  const b = bitLength(a);
  const c = bitLength(b);
  for (let i = 0n; i < c; i++) w.bit(0);
  w.bit(1);
  w.num(b & ((1n << (c - 1n)) - 1n), c - 1n);
  w.num(a, b);
}

// deframe's length check guarantees the frame bytes are complete, but a
// malformed bitstream can still have an unterminated zero-run that would
// otherwise spin forever (bit() returns 0 past end-of-stream). The bound
// check below throws 'cue: ran off end' in that case; lick-client's onData
// catch handles it as a protocol-error and reconnects.
function rub(r: BitReader): bigint {
  let c = 0n;
  while (r.bit() === 0n) {
    c++;
    if (r.pos > BigInt(r.bound)) throw new Error('cue: ran off end');
  }
  if (c === 0n) return 0n;
  const lowers = r.num(c - 1n);
  const b = lowers | (1n << (c - 1n));
  return r.num(b);
}

export function jam(noun: Noun): bigint {
  const w = new BitWriter();
  const go = (n: Noun): void => {
    if (typeof n === 'bigint') { w.bit(0); mat(w, n); }
    else { w.bit(1); w.bit(0); go(n[0]); go(n[1]); }
  };
  go(noun);
  return w.toBigInt();
}

export function cue(n: bigint): Noun {
  const r = new BitReader(n);
  const refs = new Map<bigint, Noun>();
  const go = (): Noun => {
    const start = r.pos;
    if (r.bit() === 0n) {
      const a = rub(r);
      refs.set(start, a);
      return a;
    }
    if (r.bit() === 0n) {
      const head = go(); const tail = go();
      const cell: [Noun, Noun] = [head, tail];
      refs.set(start, cell);
      return cell;
    }
    const at = rub(r);
    if (!refs.has(at)) throw new Error(`cue: bad backref ${at}`);
    return refs.get(at)!;
  };
  return go();
}

export function stringToCord(s: string): bigint {
  return bytesLEToBigint(new TextEncoder().encode(s));
}

export function cordToString(n: bigint): string {
  return new TextDecoder().decode(bigintToBytesLE(n));
}

// bigint↔bytes via hex strings: V8's bigint↔string conversion is fast, while
// a per-byte `n >>= 8n` loop re-copies the bigint each step (quadratic).
function bigintToBytesLE(n: bigint): Uint8Array {
  if (n === 0n) return new Uint8Array(0);
  let hex = n.toString(16);
  if (hex.length & 1) hex = '0' + hex;
  const len = hex.length / 2;
  const out = new Uint8Array(len);
  for (let i = 0; i < len; i++) out[len - 1 - i] = parseInt(hex.slice(i * 2, i * 2 + 2), 16);
  return out;
}

function bytesLEToBigint(bytes: Uint8Array): bigint {
  if (bytes.length === 0) return 0n;
  const parts: string[] = new Array(bytes.length);
  for (let i = 0; i < bytes.length; i++) parts[bytes.length - 1 - i] = bytes[i].toString(16).padStart(2, '0');
  return BigInt('0x' + parts.join(''));
}

// Wire format: [0x00][length: uint32 LE][body: jam'd noun, LE bytes].
// The type byte is always 0 (lick newt convention); length excludes the 5-byte header.
export function frame(noun: Noun): Uint8Array {
  const body = bigintToBytesLE(jam(noun));
  const out = new Uint8Array(5 + body.length);
  out[0] = 0;
  new DataView(out.buffer, out.byteOffset, out.byteLength).setUint32(1, body.length, true);
  out.set(body, 5);
  return out;
}

// cap on a single frame body: the length prefix is a uint32 (up to ~4 GiB), so
// without a bound a header announcing a huge length lets the reassembly buffer
// grow unbounded while the body dribbles in. 256 MiB is far above any real
// reins frame (commands, acks, session-log scry) and bounds the memory. An
// over-cap length throws, which the lick client treats as a desync and resyncs.
const MAX_FRAME = 256 * 1024 * 1024;

export function deframe(buf: Uint8Array): { noun: Noun; rest: Uint8Array } | null {
  if (buf.length < 5) return null;
  const len = new DataView(buf.buffer, buf.byteOffset, buf.byteLength).getUint32(1, true);
  if (len > MAX_FRAME) throw new Error(`reins: frame length ${len} exceeds ${MAX_FRAME}`);
  if (buf.length < 5 + len) return null;
  const noun = cue(bytesLEToBigint(buf.subarray(5, 5 + len)));
  return { noun, rest: buf.subarray(5 + len) };
}
