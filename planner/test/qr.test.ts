// QR encoder for Send to phone: checked against reference symbols made by an independent encoder (segno 1.6, byte mode,
// level M, fixed mask, at full capacity so no padding choices differ), the published capacity table, and a decoder
// written here that reads the symbol back (format info, Reed–Solomon check of every block, the byte-mode payload).
import { describe, it, expect } from "vitest";
import { createHash } from "node:crypto";
import { alignmentPositions, alnumCapacityM, byteCapacityM, encodeQr, formatBits, isAlnum, maskBit, totalCodewords, versionBits, versionFor, ALNUM_CHARS, type QrCode } from "../src/core/qr";

const ALPHA = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-./:#&=";
const fullText = (v: number) => Array.from({ length: byteCapacityM(v) }, (_, i) => ALPHA[(i * 7 + v) % ALPHA.length]).join("");
const alnumText = (v: number) => Array.from({ length: alnumCapacityM(v) }, (_, i) => ALNUM_CHARS[(i * 7 + v) % 45]).join("");
// Alphanumeric capacity at level M, versions 1–40 (ISO/IEC 18004 table 7; segno agrees).
const ALNUM_CAPACITY_M = [20, 38, 61, 90, 122, 154, 178, 221, 262, 311, 366, 419, 483, 528, 600, 656, 734, 816, 909, 970, 1035, 1134, 1248, 1326, 1451, 1542, 1637, 1732, 1839, 1994, 2113, 2238, 2369, 2506, 2632, 2780, 2894, 3054, 3220, 3391];
// SHA-256 of the rows of alphanumeric reference symbols of alnumText(v) from segno (mode alphanumeric, no boost): [version, mask, hash].
const ALNUM_REFERENCE: Array<[number, number, string]> = [
  [1, 3, "d4eb06c4841d04b4970d003fc3fe02284f2a0a7c11bc2c34a6e1540610934a39"],
  [5, 0, "bd450cb67cec39e53ed73acd0b9d5f47ff9c508896d85ce6b9b743d44677906b"],
  [23, 6, "cfdaec75ed0f8bd89c48defd5bab4c4e8d035e759119ec58efc9b7290012e1e2"],
];
const rowsOf = (q: QrCode) => q.modules.map((r) => r.map((b) => (b ? "1" : "0")).join(""));
const sha = (s: string) => createHash("sha256").update(s).digest("hex");

// ISO/IEC 18004 table 7: byte-mode capacity at level M, versions 1–40.
const CAPACITY_M = [14, 26, 42, 62, 84, 106, 122, 152, 180, 213, 251, 287, 331, 362, 412, 450, 504, 560, 624, 666, 711, 779, 857, 911, 997, 1059, 1125, 1190, 1264, 1370, 1452, 1538, 1628, 1722, 1809, 1911, 1989, 2099, 2213, 2331];
// Error correction blocks at level M (ISO table 9), as [count, data codewords] groups, for the versions decoded below.
const BLOCKS: Record<number, Array<[number, number]>> = {
  1: [[1, 16]], 2: [[1, 28]], 5: [[2, 43]], 7: [[4, 31]], 9: [[3, 36], [2, 37]], 10: [[4, 43], [1, 44]], 14: [[4, 40], [5, 41]], 27: [[22, 45], [3, 46]], 40: [[18, 47], [31, 48]],
};

// Version 1, mask 2, of fullText(1), from segno.
const V1_MASK2 = ["111111100001001111111", "100000100001001000001", "101110101011001011101", "101110101001101011101", "101110101000101011101", "100000101100101000001", "111111101010101111111", "000000001110100000000", "101111100110001111100", "000110001101001000001", "011011100001110001110", "000100011011100111101", "111100110000111101000", "000000001001010000101", "111111100011110000110", "100000101110000011101", "101110101010001111011", "101110101110011101100", "101110101011111001000", "100000100001010101100", "111111101010101000110"];
// SHA-256 of the rows ("0"/"1", joined by newlines) of larger reference symbols from segno: [version, mask, hash].
const REFERENCE: Array<[number, number, string]> = [
  [2, 5, "131a291cea62211b2e64ab9446bb1aa18f360061ee4928c452de0c4a3c86aed3"],
  [7, 0, "c34c02fdd06469b07766016e126494a5c3c583bbc31526980b4c8db4d4fb7dfe"],
  [10, 3, "3af1dbcb54e9eed88246eaee6d4ff157543bc3dc3cc2825788cfbd482b7a7db1"],
  [14, 6, "5eb392abd29bfe32bfa04a7b1714b3705a4e9f5f95d5821bcb47e3b88ef7db2a"],
  [27, 1, "30c94d5a9baf5c2e565b7ab7fa2a3118784ddf5008c660a556c6ce43b2e6ec10"],
  [32, 4, "51c82e8bd2d4e65b40907ea4dec31f19997bc70553c9fa314194c67994264534"],
  [40, 7, "84fe8ec892b7b7347383654577cb975a83031e86d072978900ad880d7bda9516"],
];

// ------------------------------------------------------------------ a small decoder, written separately from the encoder

const EXP: number[] = [], LOG: number[] = [];
for (let i = 0, x = 1; i < 255; i++) { EXP[i] = x; LOG[x] = i; x = (x << 1) ^ (x & 0x80 ? 0x11d : 0); x &= 0xff; }
const mul = (a: number, b: number) => (a && b ? EXP[(LOG[a] + LOG[b]) % 255] : 0);

/** Reed–Solomon syndromes of one block (all zero when the block is intact). */
function syndromes(block: number[], ecc: number): number[] {
  const out: number[] = [];
  for (let i = 0; i < ecc; i++) {
    let s = 0;
    for (const c of block) s = mul(s, EXP[i]) ^ c;
    out.push(s);
  }
  return out;
}

function functionMap(ver: number): boolean[][] {
  const s = ver * 4 + 17;
  const f = Array.from({ length: s }, () => new Array<boolean>(s).fill(false));
  const box = (x0: number, y0: number, x1: number, y1: number) => { for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) f[y][x] = true; };
  box(0, 0, 8, 8); box(s - 8, 0, s - 1, 8); box(0, s - 8, 8, s - 1); // finders, separators, format areas
  box(6, 0, 6, s - 1); box(0, 6, s - 1, 6); // timing
  const p = alignmentPositions(ver), last = p.length - 1;
  p.forEach((cx, i) => p.forEach((cy, j) => {
    if (!((i === 0 && j === 0) || (i === 0 && j === last) || (i === last && j === 0))) box(cx - 2, cy - 2, cx + 2, cy + 2);
  }));
  if (ver >= 7) { box(s - 11, 0, s - 9, 5); box(0, s - 11, 5, s - 9); }
  return f;
}

function decode(q: QrCode): { mask: number; text: string; version: number } {
  const m = q.modules, s = m.length, ver = (s - 17) / 4;
  // format information, both copies
  let a = 0, b = 0;
  const A: Array<[number, number]> = [[8, 0], [8, 1], [8, 2], [8, 3], [8, 4], [8, 5], [8, 7], [8, 8], [7, 8], [5, 8], [4, 8], [3, 8], [2, 8], [1, 8], [0, 8]];
  A.forEach(([x, y], i) => { if (m[y][x]) a |= 1 << i; });
  for (let i = 0; i < 8; i++) if (m[8][s - 1 - i]) b |= 1 << i;
  for (let i = 8; i < 15; i++) if (m[s - 15 + i][8]) b |= 1 << i;
  expect(b).toBe(a);
  const raw = a ^ 0x5412;
  expect(raw >> 13).toBe(0); // level M
  const mask = (raw >> 10) & 7;
  expect(m[s - 8][8]).toBe(true); // dark module
  if (ver >= 7) {
    let v = 0;
    for (let i = 0; i < 18; i++) if (m[Math.floor(i / 3)][s - 11 + (i % 3)]) v |= 1 << i;
    expect(v >> 12).toBe(ver);
  }
  // codewords in zigzag order, unmasked
  const f = functionMap(ver);
  const bits: number[] = [];
  for (let right = s - 1; right >= 1; right -= 2) {
    if (right === 6) right = 5;
    for (let v = 0; v < s; v++) for (let j = 0; j < 2; j++) {
      const x = right - j, y = ((right + 1) & 2) === 0 ? s - 1 - v : v;
      if (!f[y][x]) bits.push(Number(m[y][x] !== maskBit(mask, x, y)));
    }
  }
  const cw: number[] = [];
  for (let i = 0; i + 8 <= bits.length; i += 8) cw.push(bits.slice(i, i + 8).reduce((acc, bit) => acc * 2 + bit, 0));
  expect(cw.length).toBe(totalCodewords(ver));
  // de-interleave and check each block
  const groups = BLOCKS[ver];
  const dataLens = groups.flatMap(([n, d]) => new Array<number>(n).fill(d));
  const ecc = (cw.length - dataLens.reduce((x, y) => x + y, 0)) / dataLens.length;
  const blocks = dataLens.map(() => [] as number[]);
  let k = 0;
  for (let i = 0; i < Math.max(...dataLens); i++) dataLens.forEach((d, bi) => { if (i < d) blocks[bi].push(cw[k++]); });
  for (let i = 0; i < ecc; i++) blocks.forEach((bl) => bl.push(cw[k++]));
  for (const bl of blocks) expect(syndromes(bl, ecc).every((x) => x === 0)).toBe(true);
  const data = blocks.flatMap((bl, bi) => bl.slice(0, dataLens[bi]));
  const dbits = data.flatMap((c) => Array.from({ length: 8 }, (_, i) => (c >> (7 - i)) & 1));
  const take = (n: number, at: number) => dbits.slice(at, at + n).reduce((acc, bit) => acc * 2 + bit, 0);
  if (take(4, 0) === 0b0010) { // alphanumeric-mode payload
    const cb = ver <= 9 ? 9 : ver <= 26 ? 11 : 13;
    const n = take(cb, 4);
    let text = "", at = 4 + cb;
    for (let i = 0; i + 1 < n; i += 2, at += 11) { const v = take(11, at); text += ALNUM_CHARS[Math.floor(v / 45)] + ALNUM_CHARS[v % 45]; }
    if (n % 2) text += ALNUM_CHARS[take(6, at)];
    return { mask, version: ver, text };
  }
  // byte-mode payload
  expect(take(4, 0)).toBe(0b0100);
  const cc = ver <= 9 ? 8 : 16;
  const len = take(cc, 4);
  const bytes = Array.from({ length: len }, (_, i) => take(8, 4 + cc + i * 8));
  return { mask, version: ver, text: new TextDecoder().decode(Uint8Array.from(bytes)) };
}

// ------------------------------------------------------------------ tests

describe("QR encoder", () => {
  it("has the published byte capacities at level M", () => {
    expect(Array.from({ length: 40 }, (_, i) => byteCapacityM(i + 1))).toEqual(CAPACITY_M);
  });

  it("uses the standard format and version bits and alignment positions", () => {
    expect(formatBits(0)).toBe(0b101010000010010);
    expect(formatBits(5)).toBe(0b100000011001110);
    expect(formatBits(7)).toBe(0b100101010100000);
    expect(versionBits(7)).toBe(0x07c94);
    expect(versionBits(40)).toBe(0x28c69);
    expect(alignmentPositions(1)).toEqual([]);
    expect(alignmentPositions(7)).toEqual([6, 22, 38]);
    expect(alignmentPositions(32)).toEqual([6, 34, 60, 86, 112, 138]);
    expect(alignmentPositions(40)).toEqual([6, 30, 58, 86, 114, 142, 170]);
  });

  it("matches a reference version 1 symbol module for module", () => {
    const q = encodeQr(fullText(1), { mask: 2 });
    expect(q.version).toBe(1);
    expect(rowsOf(q)).toEqual(V1_MASK2);
  });

  it.each(REFERENCE)("matches the reference version %i symbol with mask %i", (v, mask, hash) => {
    const q = encodeQr(fullText(v), { mask });
    expect(q.version).toBe(v);
    expect(sha(rowsOf(q).join("\n"))).toBe(hash);
  });

  it.each([1, 2, 5, 7, 10, 14, 27, 40])("decodes back at version %i with every mask", (v) => {
    const text = fullText(v).slice(0, Math.max(1, byteCapacityM(v) - 3)); // leaves room for terminator and padding
    for (let mask = 0; mask < 8; mask++) {
      const d = decode(encodeQr(text, { mask, minVersion: v }));
      expect(d).toEqual({ mask, version: v, text });
    }
  });

  it("picks the smallest version and a mask, and decodes a real transfer URL", () => {
    const url = `http://192.168.1.20:51234/m/0123456789abcdef0123456789abcdef/North-Bench.dsmission#v=1&sha256=${"ab".repeat(32)}&size=48213`;
    const q = encodeQr(url);
    expect(url.length).toBe(169);
    expect(q.version).toBe(9); // version 8 holds 152 bytes at level M, version 9 holds 180
    const d = decode(q);
    expect(d.text).toBe(url);
    expect(d.mask).toBe(q.mask);
  });

  it("has the published alphanumeric capacities at level M", () => {
    expect(Array.from({ length: 40 }, (_, i) => alnumCapacityM(i + 1))).toEqual(ALNUM_CAPACITY_M);
  });

  it.each(ALNUM_REFERENCE)("matches the alphanumeric reference version %i symbol with mask %i", (v, mask, hash) => {
    const q = encodeQr(alnumText(v), { mask });
    expect(q.version).toBe(v);
    expect(sha(rowsOf(q).join("\n"))).toBe(hash);
  });

  it.each([1, 5, 10, 14, 27, 40])("uses alphanumeric mode for alphanumeric text and decodes back at version %i", (v) => {
    for (const text of [alnumText(v), alnumText(v).slice(0, -1)]) {
      const q = encodeQr(text, { minVersion: v });
      expect(q.version).toBe(v);
      expect(versionFor(text)).toBeLessThanOrEqual(v);
      expect(decode(q).text).toBe(text);
    }
    expect(isAlnum("DSQ2 $%*+-./:09AZ")).toBe(true);
    expect(isAlnum("dsq2")).toBe(false);
    expect(isAlnum("")).toBe(false);
  });

  it("refuses more than version 40 holds", () => {
    expect(() => encodeQr("x".repeat(2332))).toThrow(/Too much/);
    expect(encodeQr("x".repeat(2331)).version).toBe(40);
  });
});
