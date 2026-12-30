// Send to phone (docs/MISSION_TRANSFER.md): the pure parts. Which PC addresses may be used, the file name in the URL,
// the URL the QR code holds, and small helpers. No DOM or Node imports, so the Windows side and the page share it.

/** Minutes a send stays open. */
export const TRANSFER_MINUTES = 10;
export const TRANSFER_MS = TRANSFER_MINUTES * 60 * 1000;
/** The phone refuses anything bigger (5 MB cap in the contract). */
export const TRANSFER_MAX_BYTES = 5 * 1024 * 1024;
/** Version of the fragment the phone reads (#v=1&...). */
export const TRANSFER_VERSION = 1;

/** Parses a dotted IPv4 literal ("192.168.1.20") into its four numbers, or null. No leading zeros, no extras. */
export function parseIPv4(addr: string): [number, number, number, number] | null {
  const parts = addr.split(".");
  if (parts.length !== 4) return null;
  const out: number[] = [];
  for (const p of parts) {
    if (!/^(0|[1-9][0-9]{0,2})$/.test(p)) return null;
    const n = Number(p);
    if (n > 255) return null;
    out.push(n);
  }
  return out as [number, number, number, number];
}

/** True for a private IPv4 literal: 10.0.0.0/8, 172.16.0.0/12 or 192.168.0.0/16. */
export function isPrivateIPv4(addr: string): boolean {
  const p = parseIPv4(addr);
  if (!p) return false;
  const [a, b] = p;
  return a === 10 || (a === 172 && b >= 16 && b <= 31) || (a === 192 && b === 168);
}

/** Network interfaces as Node's os.networkInterfaces() lists them (only the fields used here). */
export type InterfaceList = Record<string, Array<{ address: string; family: string | number; internal: boolean }> | undefined>;

/**
 * The PC's private IPv4 addresses, in a stable order (192.168 first, as home Wi-Fi and hotspots usually are, then
 * 10 and 172.16), without duplicates. Loopback, IPv6 and public addresses are left out.
 */
export function privateIPv4s(ifaces: InterfaceList): string[] {
  const found: string[] = [];
  for (const list of Object.values(ifaces)) {
    for (const a of list ?? []) {
      const v4 = a.family === "IPv4" || a.family === 4;
      if (v4 && !a.internal && isPrivateIPv4(a.address) && !found.includes(a.address)) found.push(a.address);
    }
  }
  const rank = (s: string) => (s.startsWith("192.168.") ? 0 : s.startsWith("10.") ? 1 : 2);
  return found.sort((x, y) => rank(x) - rank(y));
}

/**
 * The file name used in the URL path (no extension): letters, digits, "-" and "_" only, 1 to 64 characters. Anything
 * else becomes "-", runs of "-" collapse, and an empty result becomes "mission".
 */
export function transferFileName(name: string): string {
  const base = name.replace(/\.dsmission$/i, "");
  const ascii = base.normalize("NFKD").replace(/[\u0300-\u036f]/g, "");
  const safe = ascii.replace(/[^A-Za-z0-9_-]+/g, "-").replace(/-{2,}/g, "-").replace(/^[-_]+|[-_]+$/g, "").slice(0, 64).replace(/[-_]+$/g, "");
  return safe || "mission";
}

/** True for a 128-bit token written as 32 lowercase hex characters. */
export function isToken(s: string): boolean {
  return /^[0-9a-f]{32}$/.test(s);
}

/** True for a SHA-256 written as 64 lowercase hex characters. */
export function isSha256Hex(s: string): boolean {
  return /^[0-9a-f]{64}$/.test(s);
}

/** Bytes as lowercase hex. */
export function toHex(bytes: Uint8Array): string {
  let s = "";
  for (const b of bytes) s += b.toString(16).padStart(2, "0");
  return s;
}

/** Lowercase or uppercase hex to bytes; throws on anything else. */
export function fromHex(hex: string): Uint8Array {
  if (hex.length % 2 !== 0 || !/^[0-9a-fA-F]*$/.test(hex)) throw new Error("Not hex");
  const out = new Uint8Array(hex.length / 2);
  for (let i = 0; i < out.length; i++) out[i] = parseInt(hex.slice(i * 2, i * 2 + 2), 16);
  return out;
}

/** The one path the server answers: /m/<token>/<file-name>.dsmission. */
export function transferPath(token: string, fileName: string): string {
  if (!isToken(token)) throw new Error("Bad transfer token");
  return `/m/${token}/${transferFileName(fileName)}.dsmission`;
}

export interface TransferUrlParts {
  host: string;
  port: number;
  token: string;
  fileName: string;
  sha256: string;
  size: number;
}

/** The URL the QR code holds: http://<private-ipv4>:<port>/m/<token>/<name>.dsmission#v=1&sha256=<hex>&size=<bytes>. */
export function transferUrl(p: TransferUrlParts): string {
  if (!isPrivateIPv4(p.host)) throw new Error(`${p.host} isn't a private network address`);
  if (!Number.isInteger(p.port) || p.port < 1 || p.port > 65535) throw new Error("Bad port");
  if (!isSha256Hex(p.sha256)) throw new Error("Bad SHA-256");
  if (!Number.isInteger(p.size) || p.size < 0) throw new Error("Bad size");
  return `http://${p.host}:${p.port}${transferPath(p.token, p.fileName)}#v=${TRANSFER_VERSION}&sha256=${p.sha256}&size=${p.size}`;
}

/** The address part of a transfer URL ("192.168.1.20:51234"), for the address picker. */
export function urlAddress(url: string): string {
  const m = /^http:\/\/([0-9.]+:[0-9]+)\//.exec(url);
  return m ? m[1] : url;
}

/** "9:58" for the countdown (rounded up to whole seconds, never below 0:00). */
export function formatCountdown(ms: number): string {
  const s = Math.max(0, Math.ceil(ms / 1000));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
}

/** "18 KB", "1.2 MB" for the dialog. */
export function formatBytes(n: number): string {
  if (n < 1024) return `${n} bytes`;
  if (n < 1024 * 1024) return `${Math.round(n / 1024)} KB`;
  return `${(n / (1024 * 1024)).toFixed(1)} MB`;
}

/**
 * The six-digit match code for a mission file (pack 08's "Match code"): the first 32 bits of its SHA-256, as a number,
 * last six digits, shown "482 913". The phone works out the same code from the file it got (core/MissionTransfer.kt), so
 * the pilot can see both screens show the same mission. A check by eye, not a secret.
 */
export function matchCode(sha256: string): string {
  if (!isSha256Hex(sha256)) return "";
  const d = String(parseInt(sha256.slice(0, 8), 16) % 1_000_000).padStart(6, "0");
  return `${d.slice(0, 3)} ${d.slice(3)}`;
}
