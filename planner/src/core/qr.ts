// A small QR code encoder for Send to phone: byte mode (or alphanumeric mode when the text only uses the 45 characters
// 0-9 A-Z space $ % * + - . / :), error correction level M, versions 1 to 40, with the usual
// Reed–Solomon error correction, the eight masks and the standard penalty rules (ISO/IEC 18004). Pure TypeScript, no DOM.
// Written here instead of pulling in a package; test/qr.test.ts checks it against reference symbols and decodes it back.

/** Error correction codewords per block, level M, by version (index 0 unused). */
const ECC_PER_BLOCK_M = [-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28];
/** Number of error correction blocks, level M, by version (index 0 unused). */
const BLOCKS_M = [-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49];

export interface QrCode {
  version: number;
  /** Modules per side (no quiet zone). */
  size: number;
  /** The mask pattern used (0–7). */
  mask: number;
  /** modules[y][x], true = dark. */
  modules: boolean[][];
}

/** Modules left for data and error correction once the function patterns are drawn. */
function rawDataModules(ver: number): number {
  let r = (16 * ver + 128) * ver + 64;
  if (ver >= 2) {
    const n = Math.floor(ver / 7) + 2;
    r -= (25 * n - 10) * n - 55;
    if (ver >= 7) r -= 36;
  }
  return r;
}

/** Total codewords (data + error correction) of a version. */
export function totalCodewords(ver: number): number {
  return Math.floor(rawDataModules(ver) / 8);
}

/** Data codewords a version holds at level M. */
export function dataCodewordsM(ver: number): number {
  return totalCodewords(ver) - ECC_PER_BLOCK_M[ver] * BLOCKS_M[ver];
}

/** Bytes of text a version holds in byte mode at level M. */
export function byteCapacityM(ver: number): number {
  const headerBits = 4 + (ver <= 9 ? 8 : 16);
  return Math.floor((dataCodewordsM(ver) * 8 - headerBits) / 8);
}

/** The 45 characters of QR alphanumeric mode, in code order (ISO/IEC 18004 table 5). */
export const ALNUM_CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:";

/** True when a non-empty text can go in alphanumeric mode (11 bits for two characters instead of 16). */
export function isAlnum(text: string): boolean {
  return text.length > 0 && /^[0-9A-Z $%*+\-./:]+$/.test(text);
}

const alnumCountBits = (ver: number) => (ver <= 9 ? 9 : ver <= 26 ? 11 : 13);

/** Characters of alphanumeric text a version holds at level M. */
export function alnumCapacityM(ver: number): number {
  const bits = dataCodewordsM(ver) * 8 - 4 - alnumCountBits(ver);
  return Math.floor(bits / 11) * 2 + (bits % 11 >= 6 ? 1 : 0);
}

/** The smallest version (1 to 40) that holds this text at level M, in the mode encodeQr would use; 41 when none does. */
export function versionFor(text: string): number {
  const alnum = isAlnum(text);
  const len = alnum ? text.length : new TextEncoder().encode(text).length;
  let ver = 1;
  while (ver <= 40 && (alnum ? alnumCapacityM(ver) : byteCapacityM(ver)) < len) ver++;
  return ver;
}

/** Centre positions of the alignment patterns along one axis. */
export function alignmentPositions(ver: number): number[] {
  if (ver === 1) return [];
  const n = Math.floor(ver / 7) + 2;
  const size = ver * 4 + 17;
  const step = Math.floor((ver * 8 + n * 3 + 5) / (n * 4 - 4)) * 2;
  const out = [6];
  for (let pos = size - 7; out.length < n; pos -= step) out.splice(1, 0, pos);
  return out;
}

// ------------------------------------------------------------------ Reed–Solomon over GF(256), polynomial 0x11D

const EXP = new Uint8Array(512);
const LOG = new Uint8Array(256);
{
  let x = 1;
  for (let i = 0; i < 255; i++) {
    EXP[i] = x;
    LOG[x] = i;
    x <<= 1;
    if (x & 0x100) x ^= 0x11d;
  }
  for (let i = 255; i < 512; i++) EXP[i] = EXP[i - 255];
}

export function gfMul(a: number, b: number): number {
  return a === 0 || b === 0 ? 0 : EXP[LOG[a] + LOG[b]];
}

/** Generator polynomial of the given degree, highest power first, leading 1 left out. */
function rsGenerator(degree: number): Uint8Array {
  const g = new Uint8Array(degree);
  g[degree - 1] = 1; // start with the polynomial 1
  let root = 1;
  for (let i = 0; i < degree; i++) {
    // multiply by (x - root)
    for (let j = 0; j < degree; j++) {
      g[j] = gfMul(g[j], root);
      if (j + 1 < degree) g[j] ^= g[j + 1];
    }
    root = gfMul(root, 0x02);
  }
  return g;
}

/** Error correction codewords for one block of data. */
export function rsRemainder(data: ArrayLike<number>, degree: number): Uint8Array {
  const gen = rsGenerator(degree);
  const rem = new Uint8Array(degree);
  for (let i = 0; i < data.length; i++) {
    const factor = data[i] ^ rem[0];
    rem.copyWithin(0, 1);
    rem[degree - 1] = 0;
    for (let j = 0; j < degree; j++) rem[j] ^= gfMul(gen[j], factor);
  }
  return rem;
}

// ------------------------------------------------------------------ data codewords

type Segment = { alnum: false; bytes: Uint8Array } | { alnum: true; text: string };

/** The data codewords (mode, count, data, terminator, padding) for a version. */
function dataCodewords(seg: Segment, ver: number): Uint8Array {
  const cap = dataCodewordsM(ver);
  const bits: number[] = [];
  const put = (val: number, len: number) => { for (let i = len - 1; i >= 0; i--) bits.push((val >>> i) & 1); };
  if (seg.alnum) {
    const t = seg.text;
    put(0b0010, 4);
    put(t.length, alnumCountBits(ver));
    for (let i = 0; i + 1 < t.length; i += 2) put(ALNUM_CHARS.indexOf(t[i]) * 45 + ALNUM_CHARS.indexOf(t[i + 1]), 11);
    if (t.length % 2) put(ALNUM_CHARS.indexOf(t[t.length - 1]), 6);
  } else {
    put(0b0100, 4);
    put(seg.bytes.length, ver <= 9 ? 8 : 16);
    for (const b of seg.bytes) put(b, 8);
  }
  put(0, Math.min(4, cap * 8 - bits.length));
  put(0, (8 - (bits.length % 8)) % 8);
  const out = new Uint8Array(cap);
  for (let i = 0; i < bits.length; i += 8) {
    let v = 0;
    for (let j = 0; j < 8; j++) v = (v << 1) | bits[i + j];
    out[i >> 3] = v;
  }
  for (let i = bits.length >> 3, pad = 0xec; i < cap; i++, pad ^= 0xec ^ 0x11) out[i] = pad;
  return out;
}

/** Splits the data into blocks, adds error correction to each and interleaves them. */
function interleaved(data: Uint8Array, ver: number): Uint8Array {
  const nBlocks = BLOCKS_M[ver];
  const ecc = ECC_PER_BLOCK_M[ver];
  const total = totalCodewords(ver);
  const nShort = nBlocks - (total % nBlocks);
  const shortLen = Math.floor(total / nBlocks); // data + ecc of a short block
  const blocks: { d: Uint8Array; e: Uint8Array }[] = [];
  for (let i = 0, k = 0; i < nBlocks; i++) {
    const len = shortLen - ecc + (i < nShort ? 0 : 1);
    const d = data.slice(k, k + len);
    k += len;
    blocks.push({ d, e: rsRemainder(d, ecc) });
  }
  const out: number[] = [];
  const maxData = shortLen - ecc + 1;
  for (let i = 0; i < maxData; i++) for (const b of blocks) if (i < b.d.length) out.push(b.d[i]);
  for (let i = 0; i < ecc; i++) for (const b of blocks) out.push(b.e[i]);
  if (out.length !== total) throw new Error("QR: codeword count mismatch");
  return Uint8Array.from(out);
}

// ------------------------------------------------------------------ matrix

export function formatBits(mask: number): number {
  const data = (0 << 3) | mask; // level M is 00
  let rem = data;
  for (let i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
  return ((data << 10) | rem) ^ 0x5412;
}

export function versionBits(ver: number): number {
  let rem = ver;
  for (let i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >>> 11) * 0x1f25);
  return (ver << 12) | rem;
}

export function maskBit(mask: number, x: number, y: number): boolean {
  switch (mask) {
    case 0: return (x + y) % 2 === 0;
    case 1: return y % 2 === 0;
    case 2: return x % 3 === 0;
    case 3: return (x + y) % 3 === 0;
    case 4: return (Math.floor(x / 3) + Math.floor(y / 2)) % 2 === 0;
    case 5: return ((x * y) % 2) + ((x * y) % 3) === 0;
    case 6: return (((x * y) % 2) + ((x * y) % 3)) % 2 === 0;
    default: return (((x + y) % 2) + ((x * y) % 3)) % 2 === 0;
  }
}

class Matrix {
  readonly ver: number;
  readonly size: number;
  readonly m: boolean[][];
  readonly fn: boolean[][];

  constructor(ver: number) {
    this.ver = ver;
    this.size = ver * 4 + 17;
    this.m = Array.from({ length: this.size }, () => new Array<boolean>(this.size).fill(false));
    this.fn = Array.from({ length: this.size }, () => new Array<boolean>(this.size).fill(false));
  }

  set(x: number, y: number, dark: boolean): void {
    this.m[y][x] = dark;
    this.fn[y][x] = true;
  }

  drawFunctionPatterns(): void {
    const s = this.size;
    for (let i = 0; i < s; i++) { this.set(6, i, i % 2 === 0); this.set(i, 6, i % 2 === 0); }
    for (const [cx, cy] of [[3, 3], [s - 4, 3], [3, s - 4]]) {
      for (let dy = -4; dy <= 4; dy++) for (let dx = -4; dx <= 4; dx++) {
        const x = cx + dx, y = cy + dy;
        if (x < 0 || y < 0 || x >= s || y >= s) continue;
        const d = Math.max(Math.abs(dx), Math.abs(dy));
        this.set(x, y, d !== 2 && d !== 4);
      }
    }
    const pos = alignmentPositions(this.ver);
    const last = pos.length - 1;
    for (let i = 0; i < pos.length; i++) for (let j = 0; j < pos.length; j++) {
      if ((i === 0 && j === 0) || (i === 0 && j === last) || (i === last && j === 0)) continue;
      for (let dy = -2; dy <= 2; dy++) for (let dx = -2; dx <= 2; dx++) this.set(pos[i] + dx, pos[j] + dy, Math.max(Math.abs(dx), Math.abs(dy)) !== 1);
    }
    this.drawFormat(0); // reserves the area; drawn again with the real mask
    if (this.ver >= 7) {
      const bits = versionBits(this.ver);
      for (let i = 0; i < 18; i++) {
        const dark = ((bits >>> i) & 1) !== 0;
        const a = s - 11 + (i % 3), b = Math.floor(i / 3);
        this.set(a, b, dark);
        this.set(b, a, dark);
      }
    }
  }

  drawFormat(mask: number): void {
    const bits = formatBits(mask);
    const bit = (i: number) => ((bits >>> i) & 1) !== 0;
    const s = this.size;
    for (let i = 0; i <= 5; i++) this.set(8, i, bit(i));
    this.set(8, 7, bit(6));
    this.set(8, 8, bit(7));
    this.set(7, 8, bit(8));
    for (let i = 9; i < 15; i++) this.set(14 - i, 8, bit(i));
    for (let i = 0; i < 8; i++) this.set(s - 1 - i, 8, bit(i));
    for (let i = 8; i < 15; i++) this.set(8, s - 15 + i, bit(i));
    this.set(8, s - 8, true); // the dark module
  }

  drawCodewords(data: Uint8Array): void {
    const s = this.size;
    let i = 0;
    for (let right = s - 1; right >= 1; right -= 2) {
      if (right === 6) right = 5;
      const upward = ((right + 1) & 2) === 0;
      for (let v = 0; v < s; v++) for (let j = 0; j < 2; j++) {
        const x = right - j, y = upward ? s - 1 - v : v;
        if (this.fn[y][x]) continue;
        if (i < data.length * 8) { this.m[y][x] = ((data[i >>> 3] >>> (7 - (i & 7))) & 1) !== 0; i++; }
      }
    }
  }

  applyMask(mask: number): void {
    for (let y = 0; y < this.size; y++) for (let x = 0; x < this.size; x++) if (!this.fn[y][x] && maskBit(mask, x, y)) this.m[y][x] = !this.m[y][x];
  }
}

/** Standard penalty score (rules 1–4); lower is better. */
export function penalty(m: boolean[][]): number {
  const s = m.length;
  let score = 0;
  const line = (get: (i: number) => boolean) => {
    let run = 1;
    for (let i = 1; i <= s; i++) {
      if (i < s && get(i) === get(i - 1)) { run++; continue; }
      if (run >= 5) score += 3 + (run - 5);
      run = 1;
    }
    // finder-like 1:1:3:1:1 with four light modules on one side (light beyond the edge counts)
    const at = (i: number) => (i >= 0 && i < s ? get(i) : false);
    for (let i = -4; i < s; i++) {
      if (at(i) && !at(i + 1) && at(i + 2) && at(i + 3) && at(i + 4) && !at(i + 5) && at(i + 6)) {
        const before = !at(i - 1) && !at(i - 2) && !at(i - 3) && !at(i - 4);
        const after = !at(i + 7) && !at(i + 8) && !at(i + 9) && !at(i + 10);
        if (before) score += 40;
        if (after) score += 40;
      }
    }
  };
  for (let y = 0; y < s; y++) line((i) => m[y][i]);
  for (let x = 0; x < s; x++) line((i) => m[i][x]);
  let dark = 0;
  for (let y = 0; y < s; y++) for (let x = 0; x < s; x++) {
    if (m[y][x]) dark++;
    if (x < s - 1 && y < s - 1) {
      const c = m[y][x];
      if (c === m[y][x + 1] && c === m[y + 1][x] && c === m[y + 1][x + 1]) score += 3;
    }
  }
  const total = s * s;
  score += (Math.ceil(Math.abs(dark * 20 - total * 10) / total) - 1) * 10;
  return score;
}

export interface QrOptions {
  /** Smallest version to use (default 1). */
  minVersion?: number;
  /** Force one mask (0–7) instead of picking the one with the lowest penalty. */
  mask?: number;
}

/**
 * Encodes bytes (or text as UTF-8) as a QR code, level M, in the smallest version that fits: alphanumeric mode when a text
 * only uses its 45 characters, byte mode otherwise.
 */
export function encodeQr(input: string | Uint8Array, opts: QrOptions = {}): QrCode {
  const seg: Segment = typeof input === "string" && isAlnum(input)
    ? { alnum: true, text: input }
    : { alnum: false, bytes: typeof input === "string" ? new TextEncoder().encode(input) : input };
  const len = seg.alnum ? seg.text.length : seg.bytes.length;
  const capOf = seg.alnum ? alnumCapacityM : byteCapacityM;
  let ver = Math.max(1, Math.min(40, opts.minVersion ?? 1));
  while (ver <= 40 && capOf(ver) < len) ver++;
  if (ver > 40) throw new Error(`Too much to fit in a QR code (${len} ${seg.alnum ? "characters" : "bytes"}; the most is ${capOf(40)}).`);
  const codewords = interleaved(dataCodewords(seg, ver), ver);
  const base = new Matrix(ver);
  base.drawFunctionPatterns();
  base.drawCodewords(codewords);
  const tryMask = (mask: number) => {
    const mx = new Matrix(ver);
    for (let y = 0; y < mx.size; y++) { mx.m[y] = base.m[y].slice(); mx.fn[y] = base.fn[y].slice(); }
    mx.applyMask(mask);
    mx.drawFormat(mask);
    return mx;
  };
  if (opts.mask !== undefined) {
    const mask = opts.mask | 0;
    if (mask < 0 || mask > 7) throw new Error("QR mask must be 0 to 7");
    const mx = tryMask(mask);
    return { version: ver, size: mx.size, mask, modules: mx.m };
  }
  let best: Matrix | null = null, bestMask = 0, bestScore = Infinity;
  for (let mask = 0; mask < 8; mask++) {
    const mx = tryMask(mask);
    const p = penalty(mx.m);
    if (p < bestScore) { best = mx; bestMask = mask; bestScore = p; }
  }
  return { version: ver, size: best!.size, mask: bestMask, modules: best!.m };
}
