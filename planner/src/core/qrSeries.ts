// Send to phone without Wi-Fi (docs/MISSION_TRANSFER.md, "Without Wi-Fi: the mission in the QR code itself", format
// DSQ2): the mission is packed (route and other lists of like objects written as columns, numbers in columns as whole-number
// steps), compressed with raw DEFLATE, and shown as a numbered series of small codes that the phone reads in any order.
// Each code is "DSQ2" + base45 + ".", all in the QR alphanumeric set. Codes stay at version 8 (49 x 49 modules) so a phone
// camera reads them off an ordinary laptop or phone screen; bigger codes (up to version 25) needed a huge screen to scan.
// Pure logic, no DOM: the page and the tests share it. The phone still reads DSQ1 codes and the old big DSQ2 codes.
// CompressionStream / DecompressionStream ("deflate-raw") are built into Chromium (the planner's page) and Node 18+.
import { ALNUM_CHARS, alnumCapacityM, versionFor } from "./qr";
import { toHex, transferFileName } from "./transfer";

/** The format version in every code ("DSQ2"). */
export const DSQ_VERSION = 2;
export const DSQ_PREFIX = `DSQ${DSQ_VERSION}`;
/** Ends every code, so a scanner that trims spaces can't cut base45's space off the end. */
export const DSQ_END = ".";
/** Each code of a series fits in this version at level M: 49 x 49 modules, 138 bytes of mission per code. */
export const SERIES_VERSION = 8;
/** One code only when the whole mission fits a code as small as a series code. */
export const SINGLE_MAX_VERSION = SERIES_VERSION;
/** A series longer than this isn't offered; the window picks the Wi-Fi link instead. */
export const SERIES_MAX_PARTS = 120;
/** Codes a second, by speed setting: normal, slower, slowest. */
export const SERIES_RATES = [4, 2, 1] as const;
/** The phone refuses more than this once inflated (5 MB). */
export const DSQ_MAX_BYTES = 5 * 1024 * 1024;

// ------------------------------------------------------------------ base45 (RFC 9285)

/** Bytes as base45: each pair of bytes is three characters, a last odd byte two (RFC 9285). */
export function base45(bytes: Uint8Array): string {
  let out = "";
  for (let i = 0; i < bytes.length; i += 2) {
    if (i + 1 < bytes.length) {
      let n = bytes[i] * 256 + bytes[i + 1];
      for (let j = 0; j < 3; j++) { out += ALNUM_CHARS[n % 45]; n = Math.floor(n / 45); }
    } else {
      out += ALNUM_CHARS[bytes[i] % 45] + ALNUM_CHARS[Math.floor(bytes[i] / 45)];
    }
  }
  return out;
}

/** base45 back to bytes; throws on any other character, an impossible length or a group over its range. */
export function fromBase45(s: string): Uint8Array {
  if (s.length % 3 === 1) throw new Error("Not base45");
  const out: number[] = [];
  const at = (c: string) => { const v = ALNUM_CHARS.indexOf(c); if (v < 0) throw new Error("Not base45"); return v; };
  for (let i = 0; i < s.length; i += 3) {
    if (i + 2 < s.length) {
      const n = at(s[i]) + at(s[i + 1]) * 45 + at(s[i + 2]) * 2025;
      if (n > 0xffff) throw new Error("Not base45");
      out.push(n >> 8, n & 0xff);
    } else {
      const n = at(s[i]) + at(s[i + 1]) * 45;
      if (n > 0xff) throw new Error("Not base45");
      out.push(n);
    }
  }
  return Uint8Array.from(out);
}

// ------------------------------------------------------------------ packing the mission JSON

const TABLE = "~t", COLS = "c", DELTA = "~d";
/** Powers of ten written out, so both ends divide by exactly the same number. */
const DEC = [1, 10, 100, 1e3, 1e4, 1e5, 1e6, 1e7];
type Obj = Record<string, unknown>;
const isObj = (v: unknown): v is Obj => !!v && typeof v === "object" && !Array.isArray(v);

/** A column of numbers as [decimals, first, step, step, ...] in whole numbers, or null when it can't be exact. */
function deltas(col: unknown[]): number[] | null {
  if (col.length < 3 || !col.every((x) => typeof x === "number" && Number.isFinite(x))) return null;
  const xs = col as number[];
  for (let k = 0; k < DEC.length; k++) {
    const ns = xs.map((x) => Math.round(x * DEC[k]));
    if (!ns.every((n, i) => Number.isSafeInteger(n) && n / DEC[k] === xs[i])) continue;
    const out = [k, ns[0]];
    for (let i = 1; i < ns.length; i++) out.push(ns[i] - ns[i - 1]);
    return out.every(Number.isSafeInteger) ? out : null;
  }
  return null;
}

/**
 * Writes every list of three or more objects with the same keys in the same order as {"~t": keys, "c": columns}, and a
 * column of numbers as {"~d": [decimals, first, steps...]}. unpackJson undoes it; packMission checks that it does.
 */
export function packJson(v: unknown): unknown {
  if (Array.isArray(v)) {
    if (v.length >= 3 && v.every(isObj)) {
      const keys = Object.keys(v[0]);
      const same = (o: Obj) => { const k = Object.keys(o); return k.length === keys.length && k.every((x, i) => x === keys[i]); };
      if (keys.length > 0 && v.every(same)) {
        return { [TABLE]: keys, [COLS]: keys.map((k) => { const col = v.map((o) => o[k]); const d = deltas(col); return d ? { [DELTA]: d } : packJson(col); }) };
      }
    }
    return v.map(packJson);
  }
  if (isObj(v)) return Object.fromEntries(Object.entries(v).map(([k, x]) => [k, packJson(x)]));
  return v;
}

/** packJson undone; throws on a table or step column that doesn't add up. */
export function unpackJson(v: unknown): unknown {
  if (Array.isArray(v)) return v.map(unpackJson);
  if (!isObj(v)) return v;
  const keys = Object.keys(v);
  if (keys.length === 1 && keys[0] === DELTA) {
    const d = v[DELTA];
    if (!Array.isArray(d) || d.length < 2 || !d.every(Number.isSafeInteger) || d[0] < 0 || d[0] >= DEC.length) throw new Error("Bad number column");
    const k = d[0] as number, out: number[] = [];
    let n = 0;
    for (let i = 1; i < d.length; i++) { n += d[i] as number; if (!Number.isSafeInteger(n)) throw new Error("Bad number column"); out.push(n / DEC[k]); }
    return out;
  }
  if (keys.length === 2 && keys[0] === TABLE && keys[1] === COLS) {
    const names = v[TABLE], cols = v[COLS];
    if (!Array.isArray(names) || !names.every((x) => typeof x === "string") || !Array.isArray(cols) || cols.length !== names.length) throw new Error("Bad table");
    const lists = cols.map(unpackJson);
    if (!lists.every((c) => Array.isArray(c) && c.length === (lists[0] as unknown[]).length)) throw new Error("Bad table");
    return (lists[0] as unknown[]).map((_, i) => Object.fromEntries((names as string[]).map((k, j) => [k, (lists[j] as unknown[])[i]])));
  }
  return Object.fromEntries(keys.map((k) => [k, unpackJson(v[k])]));
}

// ------------------------------------------------------------------ compression and hashing

async function pump(data: Uint8Array, stream: CompressionStream | DecompressionStream, cap = Infinity): Promise<Uint8Array> {
  const writer = stream.writable.getWriter();
  const done = writer.write(data as Uint8Array<ArrayBuffer>).then(() => writer.close()).catch(() => undefined);
  const reader = stream.readable.getReader();
  const parts: Uint8Array[] = [];
  let total = 0;
  for (;;) {
    const r = await reader.read();
    if (r.done) break;
    total += r.value.length;
    if (total > cap) { await reader.cancel().catch(() => undefined); throw new Error("Too big once unpacked"); }
    parts.push(r.value);
  }
  await done;
  const out = new Uint8Array(total);
  let at = 0;
  for (const p of parts) { out.set(p, at); at += p.length; }
  return out;
}

/** Raw DEFLATE (RFC 1951, no zlib or gzip header). */
export function deflateRaw(data: Uint8Array): Promise<Uint8Array> {
  return pump(data, new CompressionStream("deflate-raw"));
}

/** Raw DEFLATE back to bytes, refusing more than cap bytes out (as the phone does). */
export function inflateRaw(data: Uint8Array, cap = DSQ_MAX_BYTES): Promise<Uint8Array> {
  return pump(data, new DecompressionStream("deflate-raw"), cap);
}

/** SHA-256 as 64 lowercase hex characters (Web Crypto, in the page and in Node). */
export async function sha256Hex(data: Uint8Array): Promise<string> {
  return toHex(new Uint8Array(await crypto.subtle.digest("SHA-256", data as Uint8Array<ArrayBuffer>)));
}

// ------------------------------------------------------------------ the codes

/** What the mission body in a DSQ2 stream is: the file's text (minified when it was JSON), or packJson of it as JSON. */
export const Body = { Text: 0, Packed: 1 } as const;
export type Body = (typeof Body)[keyof typeof Body];

export interface DsqMission {
  /** First 4 bytes of the body's SHA-256: every code carries it so the phone keeps one mission's parts together. */
  id: Uint8Array;
  /** Body kind, body size, name and the body's SHA-256, then the compressed body: what the codes carry, cut into parts. */
  stream: Uint8Array;
  /** URL-safe file name (no extension). */
  name: string;
  /** Size of the original .dsmission in bytes (shown in the window). */
  size: number;
}

function varint(n: number, out: number[]): void {
  while (n >= 0x80) { out.push((n & 0x7f) | 0x80); n = Math.floor(n / 128); }
  out.push(n);
}

function readVarint(b: Uint8Array, at: number): [number, number] {
  let n = 0, mul = 1;
  for (let i = at; i < b.length && i < at + 5; i++) {
    n += (b[i] & 0x7f) * mul;
    if (!(b[i] & 0x80)) return [n, i + 1];
    mul *= 128;
  }
  throw new Error("Bad number");
}

/** One code's text: DSQ2 + base45(part, total, id, slice) + ".". part counts from 1. */
export function dsqText(part: number, total: number, id: Uint8Array, slice: Uint8Array): string {
  if (!Number.isInteger(total) || total < 1 || !Number.isInteger(part) || part < 1 || part > total) throw new Error("Bad part number");
  if (id.length !== 4) throw new Error("Bad id");
  if (slice.length === 0) throw new Error("Nothing to send");
  const head: number[] = [];
  varint(part, head); varint(total, head); head.push(...id);
  const frame = new Uint8Array(head.length + slice.length);
  frame.set(head); frame.set(slice, head.length);
  return DSQ_PREFIX + base45(frame) + DSQ_END;
}

/** Bytes that fit in one code of `version` after the prefix, the end mark and a frame head of `head` bytes. */
function sliceBytes(version: number, head: number): number {
  const chars = alnumCapacityM(version) - DSQ_PREFIX.length - DSQ_END.length;
  return Math.floor(chars / 3) * 2 + (chars % 3 === 2 ? 1 : 0) - head;
}

/** The single code's text, or null when the mission doesn't fit in one small code (SINGLE_MAX_VERSION). */
export function singleCode(m: DsqMission): string | null {
  const t = dsqText(1, 1, m.id, m.stream);
  return versionFor(t) <= SINGLE_MAX_VERSION ? t : null;
}

/** The series' texts (part 1 first), slices as even as possible, each code at most `version`. Always made. */
export function seriesCodes(m: DsqMission, version = SERIES_VERSION): string[] {
  const n = m.stream.length;
  let parts = Math.ceil(n / sliceBytes(version, 6)); // part and total under 128: one byte each
  if (parts >= 128) parts = Math.ceil(n / sliceBytes(version, 4 + 2 * (parts >= 16384 ? 3 : 2)));
  const size = Math.ceil(n / parts);
  const slices: Uint8Array[] = [];
  for (let at = 0; at < n; at += size) slices.push(m.stream.subarray(at, at + size));
  return slices.map((s, i) => dsqText(i + 1, slices.length, m.id, s));
}

/** Packs the mission: packed or plain JSON, whichever compresses smaller (packed only if it unpacks to the same JSON). */
export async function packMission(fileName: string, bytes: Uint8Array): Promise<DsqMission> {
  if (bytes.length === 0) throw new Error("Nothing to send");
  const enc = new TextEncoder();
  const options: Array<{ kind: Body; body: Uint8Array }> = [];
  let json: unknown, ok = false;
  try { json = JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(bytes)); ok = true; } catch { /* not JSON: sent as it is */ }
  if (ok) {
    const plain = JSON.stringify(json);
    options.push({ kind: Body.Text, body: enc.encode(plain) });
    const packed = JSON.stringify(packJson(json));
    if (JSON.stringify(unpackJson(JSON.parse(packed))) === plain) options.push({ kind: Body.Packed, body: enc.encode(packed) });
  } else {
    options.push({ kind: Body.Text, body: bytes });
  }
  const done = await Promise.all(options.map(async (o) => ({ ...o, deflated: await deflateRaw(o.body) })));
  const best = done.reduce((a, b) => (b.deflated.length < a.deflated.length ? b : a));
  const sha = new Uint8Array(await crypto.subtle.digest("SHA-256", best.body as Uint8Array<ArrayBuffer>));
  const name = transferFileName(fileName);
  const head: number[] = [best.kind];
  varint(best.body.length, head);
  varint(name.length, head);
  head.push(...enc.encode(name), ...sha);
  const stream = new Uint8Array(head.length + best.deflated.length);
  stream.set(head); stream.set(best.deflated, head.length);
  return { id: sha.slice(0, 4), stream, name, size: bytes.length };
}

const CODE = /^DSQ2([0-9A-Z $%*+\-./:]+)\.$/;

/** What the phone does with the codes, for tests: joins parts in any order, checks, inflates and unpacks to JSON text. */
export async function unpackCodes(texts: string[]): Promise<{ name: string; kind: Body; text: string }> {
  const parts = texts.map((t) => {
    const m = CODE.exec(t);
    if (!m) throw new Error(`Not a DSQ2 code: ${t.slice(0, 40)}`);
    const f = fromBase45(m[1]);
    const [part, a] = readVarint(f, 0);
    const [total, b] = readVarint(f, a);
    return { part, total, id: toHex(f.subarray(b, b + 4)), slice: f.subarray(b + 4) };
  });
  const { total, id } = parts[0];
  const byPart = new Map<number, Uint8Array>();
  for (const p of parts) {
    if (p.total !== total || p.id !== id) throw new Error("Codes from different missions");
    if (!byPart.has(p.part)) byPart.set(p.part, p.slice);
  }
  if (byPart.size !== total) throw new Error("Missing parts");
  const slices = Array.from({ length: total }, (_, i) => byPart.get(i + 1)!);
  const s = new Uint8Array(slices.reduce((n, x) => n + x.length, 0));
  slices.reduce((at, x) => { s.set(x, at); return at + x.length; }, 0);
  const kind = s[0] as Body;
  const [size, a] = readVarint(s, 1);
  const [nameLen, b] = readVarint(s, a);
  const name = new TextDecoder().decode(s.subarray(b, b + nameLen));
  const sha = toHex(s.subarray(b + nameLen, b + nameLen + 32));
  const body = await inflateRaw(s.subarray(b + nameLen + 32), Math.min(size, DSQ_MAX_BYTES));
  if (body.length !== size || (await sha256Hex(body)) !== sha || sha.slice(0, 8) !== id) throw new Error("Failed its check");
  const text = new TextDecoder().decode(body);
  return { name, kind, text: kind === Body.Packed ? JSON.stringify(unpackJson(JSON.parse(text))) : text };
}

// ------------------------------------------------------------------ picking the method

export type SendMethod = "single" | "series" | "wifi" | "file";

export interface MethodChoice {
  method: SendMethod;
  /** Why the window picked it, shown under the code. */
  reason: string;
}

export interface MethodOptions {
  /** True when one code holds the mission. */
  single: boolean;
  /** Number of codes the series would take. */
  parts: number;
  /** True when the Wi-Fi link can be used at all (the Windows app, file not over 5 MB). */
  wifi: boolean;
}

/** Codes are offered as a series only up to SERIES_MAX_PARTS. */
export function seriesAllowed(parts: number): boolean {
  return parts >= 2 && parts <= SERIES_MAX_PARTS;
}

/** The automatic pick, with the reason shown to the pilot. */
export function chooseMethod(o: MethodOptions): MethodChoice {
  if (o.single) return { method: "single", reason: "The whole mission fits in one code, so no Wi-Fi is needed." };
  if (seriesAllowed(o.parts)) {
    return { method: "series", reason: `Too big for one code, so it's shown as ${o.parts} codes in turn. No Wi-Fi needed: hold the phone steady until every part is in.` };
  }
  if (o.wifi) {
    return { method: "wifi", reason: `Too big for codes (it would take ${o.parts} of them), so the phone downloads it from this PC over Wi-Fi.` };
  }
  return { method: "file", reason: `Too big for codes (it would take ${o.parts} of them), and the Wi-Fi link needs the Windows app. Save the file and copy it to the phone.` };
}

/** Why a method can't be picked, or null when it can. */
export function methodBlocked(method: SendMethod, o: MethodOptions): string | null {
  switch (method) {
    case "single": return o.single ? null : "Too big for one code.";
    case "series": return o.single ? "Fits in one code." : seriesAllowed(o.parts) ? null : `Would take ${o.parts} codes (the most is ${SERIES_MAX_PARTS}).`;
    case "wifi": return o.wifi ? null : "Needs the Windows app.";
    default: return null;
  }
}

/** The label of a method for the switch and the dialog line. */
export function methodLabel(method: SendMethod, parts: number): string {
  switch (method) {
    case "single": return "One code";
    case "series": return parts >= 2 ? `Series of ${parts} codes` : "Code series";
    case "wifi": return "Same Wi-Fi link";
    default: return "Save file";
  }
}

/** What a method does, shown when the pilot switches to it by hand. */
export function methodHint(method: SendMethod, parts: number): string {
  switch (method) {
    case "single": return "The whole mission in one code. No Wi-Fi needed.";
    case "series": return `The mission as ${parts} codes shown in turn. No Wi-Fi needed: hold the phone steady until every part is in.`;
    case "wifi": return "The code holds a one-time address; the phone downloads the mission from this PC over the same Wi-Fi.";
    default: return "Save the file and copy it to the phone yourself.";
  }
}

/** The next speed setting after Slower: 4 → 2 → 1 → back to 4 codes a second. */
export function nextRate(index: number): number {
  return (index + 1) % SERIES_RATES.length;
}

/** "4 codes a second", "1 code a second". */
export function rateLabel(rate: number): string {
  return `${rate} code${rate === 1 ? "" : "s"} a second`;
}

/** Milliseconds each code of a series stays on screen at a rate (codes a second). */
export function frameMs(rate: number): number {
  return Math.round(1000 / rate);
}

/** "code 7 of 42". */
export function partLabel(index: number, total: number): string {
  return `Part ${index + 1} of ${total}`;
}

/** A series loop this long (seconds) or longer gets a note pointing to the faster methods. */
export const LONG_LOOP_S = 45;

/** Seconds for one full loop of a series at a rate (codes a second). */
export function loopSeconds(parts: number, rate: number): number {
  return rate > 0 ? Math.ceil(parts / rate) : 0;
}

/** "21 s", or "About 3 minutes" for a long loop. */
export function loopLabel(seconds: number): string {
  if (seconds < 90) return `${Math.max(1, Math.round(seconds))} s`;
  const m = Math.round(seconds / 60);
  return `About ${m} minute${m === 1 ? "" : "s"}`;
}

/** The window's heading for a method (pack 08). */
export function methodTitle(method: SendMethod): string {
  switch (method) {
    case "single": return "Single code";
    case "series": return "Code series";
    case "wifi": return "Same Wi-Fi link";
    default: return "Save file / USB";
  }
}

/** One line under a method in the Change method list: what it needs, or why it can't be used. */
export function methodSummary(method: SendMethod, o: MethodOptions): string {
  const blocked = methodBlocked(method, o);
  if (blocked) return blocked;
  switch (method) {
    case "single": return "The whole mission in one code. Works without a network.";
    case "series": return `${o.parts} codes shown in turn. Works without a network.`;
    case "wifi": return "Phone and PC must be on the same Wi-Fi.";
    default: return "Move the .dsmission file to the phone yourself (USB cable, memory card or cloud storage).";
  }
}
