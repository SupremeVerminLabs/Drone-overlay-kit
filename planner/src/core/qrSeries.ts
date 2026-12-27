// Send to phone without Wi-Fi (docs/MISSION_TRANSFER.md, "Without Wi-Fi: the mission in the QR code itself", format
// DSQ1): the mission bytes are compressed with raw DEFLATE, written in base64url without padding (the "blob"), and shown
// either in one QR code or as a numbered series of codes. Pure logic, no DOM: the page and the tests share it.
// CompressionStream / DecompressionStream ("deflate-raw") are built into Chromium (the planner's page) and Node 18+.
import { byteCapacityM } from "./qr";
import { isSha256Hex, toHex, transferFileName } from "./transfer";

/** The format version in every code ("DSQ1:"). */
export const DSQ_VERSION = 1;
export const DSQ_PREFIX = `DSQ${DSQ_VERSION}:`;
/** One code when the whole text fits in a QR code of this version at error correction M (997 bytes). */
export const SINGLE_MAX_VERSION = 25;
/** Characters of the blob in each code of a series. */
export const SERIES_CHUNK = 700;
/** A series longer than this isn't offered; the window picks the Wi-Fi link instead. */
export const SERIES_MAX_PARTS = 120;
/** Codes a second, by speed setting: normal, slower, slowest. */
export const SERIES_RATES = [4, 2, 1] as const;
/** The phone refuses more than this once inflated (5 MB). */
export const DSQ_MAX_BYTES = 5 * 1024 * 1024;

// ------------------------------------------------------------------ base64url (no padding)

const B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

/** Bytes as base64url without padding (RFC 4648 section 5). */
export function base64url(bytes: Uint8Array): string {
  let out = "";
  let i = 0;
  for (; i + 2 < bytes.length; i += 3) {
    const n = (bytes[i] << 16) | (bytes[i + 1] << 8) | bytes[i + 2];
    out += B64[(n >> 18) & 63] + B64[(n >> 12) & 63] + B64[(n >> 6) & 63] + B64[n & 63];
  }
  const rest = bytes.length - i;
  if (rest === 1) {
    const n = bytes[i] << 16;
    out += B64[(n >> 18) & 63] + B64[(n >> 12) & 63];
  } else if (rest === 2) {
    const n = (bytes[i] << 16) | (bytes[i + 1] << 8);
    out += B64[(n >> 18) & 63] + B64[(n >> 12) & 63] + B64[(n >> 6) & 63];
  }
  return out;
}

/** base64url without padding back to bytes; throws on any other character or an impossible length. */
export function fromBase64url(s: string): Uint8Array {
  if (s.length % 4 === 1 || !/^[A-Za-z0-9_-]*$/.test(s)) throw new Error("Not base64url");
  const out = new Uint8Array(Math.floor((s.length * 3) / 4));
  let o = 0, acc = 0, bits = 0;
  for (const c of s) {
    acc = (acc << 6) | B64.indexOf(c);
    bits += 6;
    if (bits >= 8) { bits -= 8; out[o++] = (acc >> bits) & 0xff; }
  }
  return out;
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

export interface DsqMission {
  /** SHA-256 of the original .dsmission bytes. */
  sha256: string;
  /** Size of the original .dsmission in bytes. */
  size: number;
  /** URL-safe file name (no extension). */
  name: string;
  /** The compressed mission in base64url. */
  blob: string;
}

/** One code's text: DSQ1:<part>/<total>:<sha256>:<size>:<name>:<chunk>. */
export function dsqText(part: number, total: number, m: Omit<DsqMission, "blob">, chunk: string): string {
  if (!Number.isInteger(total) || total < 1 || !Number.isInteger(part) || part < 1 || part > total) throw new Error("Bad part number");
  if (!isSha256Hex(m.sha256)) throw new Error("Bad SHA-256");
  if (!Number.isInteger(m.size) || m.size < 1) throw new Error("Bad size");
  if (!/^[A-Za-z0-9_-]{1,64}$/.test(m.name)) throw new Error("Bad name");
  if (!/^[A-Za-z0-9_-]+$/.test(chunk)) throw new Error("Bad chunk");
  return `${DSQ_PREFIX}${part}/${total}:${m.sha256}:${m.size}:${m.name}:${chunk}`;
}

/** The blob cut into slices of `size` characters (all the same length but the last). */
export function chunkBlob(blob: string, size = SERIES_CHUNK): string[] {
  if (blob.length === 0) throw new Error("Nothing to send");
  const out: string[] = [];
  for (let i = 0; i < blob.length; i += size) out.push(blob.slice(i, i + size));
  return out;
}

/** True when a text fits in one QR code of version 25 at level M (all DSQ text is ASCII, so characters are bytes). */
export function fitsSingle(text: string): boolean {
  return text.length <= byteCapacityM(SINGLE_MAX_VERSION);
}

/** The single code's text, or null when the mission doesn't fit in one code. */
export function singleCode(m: DsqMission): string | null {
  const t = dsqText(1, 1, m, m.blob);
  return fitsSingle(t) ? t : null;
}

/** The series' texts (part 1 first). Always made, however many parts; the caller decides whether to offer it. */
export function seriesCodes(m: DsqMission, chunk = SERIES_CHUNK): string[] {
  const slices = chunkBlob(m.blob, chunk);
  return slices.map((s, i) => dsqText(i + 1, slices.length, m, s));
}

/** Packs the exact .dsmission bytes: hash, size, URL-safe name and the compressed blob. */
export async function packMission(fileName: string, bytes: Uint8Array): Promise<DsqMission> {
  if (bytes.length === 0) throw new Error("Nothing to send");
  const [sha256, deflated] = await Promise.all([sha256Hex(bytes), deflateRaw(bytes)]);
  return { sha256, size: bytes.length, name: transferFileName(fileName), blob: base64url(deflated) };
}

/** What the phone does with the codes, for tests: joins slices, decodes, inflates, checks size and hash. */
export async function unpackCodes(texts: string[]): Promise<Uint8Array> {
  const re = /^DSQ1:([1-9][0-9]*)\/([1-9][0-9]*):([0-9a-f]{64}):([1-9][0-9]*):([A-Za-z0-9_-]{1,64}):([A-Za-z0-9_-]+)$/;
  const parts = texts.map((t) => {
    const m = re.exec(t);
    if (!m) throw new Error(`Not a DSQ1 code: ${t.slice(0, 40)}`);
    return { part: Number(m[1]), total: Number(m[2]), sha: m[3], size: Number(m[4]), chunk: m[6] };
  });
  const total = parts[0].total;
  const byPart = new Map<number, string>();
  for (const p of parts) {
    if (p.total !== total || p.sha !== parts[0].sha || p.size !== parts[0].size) throw new Error("Codes from different missions");
    if (!byPart.has(p.part)) byPart.set(p.part, p.chunk);
  }
  if (byPart.size !== total) throw new Error("Missing parts");
  const blob = Array.from({ length: total }, (_, i) => byPart.get(i + 1)!).join("");
  const bytes = await inflateRaw(fromBase64url(blob));
  if (bytes.length !== parts[0].size || (await sha256Hex(bytes)) !== parts[0].sha) throw new Error("Failed its check");
  return bytes;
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
