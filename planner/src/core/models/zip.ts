// Models: reading the processor's all.zip without loading it whole (it can be many gigabytes). The Windows side reads
// the end of the file, the central directory, and then each entry's bytes; this file is the pure part (record parsing,
// Zip64 sizes and offsets, and refusing entry names that would escape the destination folder).

export interface ZipEntry { name: string; method: number; compSize: number; size: number; localOffset: number; crc: number }

const u16 = (b: Uint8Array, o: number) => b[o] | (b[o + 1] << 8);
const u32 = (b: Uint8Array, o: number) => (b[o] | (b[o + 1] << 8) | (b[o + 2] << 16)) + b[o + 3] * 16777216;
const u64 = (b: Uint8Array, o: number) => u32(b, o) + u32(b, o + 4) * 4294967296;

/** Bytes to read from the end of the file to find the directory (22-byte record + longest comment + Zip64 locator). */
export const ZIP_TAIL_BYTES = 65557 + 20;

export type EocdResult =
  | { cdOffset: number; cdSize: number; count: number }
  | { zip64At: number }
  | { error: string };

/** Finds the end-of-central-directory record in the file's last bytes (tailStart = file offset of tail[0]). */
export function parseEocd(tail: Uint8Array, tailStart: number): EocdResult {
  for (let i = tail.length - 22; i >= 0; i--) {
    if (u32(tail, i) !== 0x06054b50) continue;
    const count = u16(tail, i + 10), cdSize = u32(tail, i + 12), cdOffset = u32(tail, i + 16);
    if (count === 0xffff || cdSize === 0xffffffff || cdOffset === 0xffffffff) {
      const loc = i - 20;
      if (loc < 0 || u32(tail, loc) !== 0x07064b50) return { error: "the zip's large-file directory is missing" };
      return { zip64At: u64(tail, loc + 8) };
    }
    if (tailStart + i < cdOffset + cdSize) return { error: "the zip's directory is damaged" };
    return { cdOffset, cdSize, count };
  }
  return { error: "it isn't a zip file, or it's incomplete" };
}

/** Reads the Zip64 end-of-central-directory record (56 bytes at zip64At). */
export function parseZip64Eocd(rec: Uint8Array): { cdOffset: number; cdSize: number; count: number } | { error: string } {
  if (rec.length < 56 || u32(rec, 0) !== 0x06064b50) return { error: "the zip's large-file directory is damaged" };
  return { count: u64(rec, 32), cdSize: u64(rec, 40), cdOffset: u64(rec, 48) };
}

/** Lists the entries in a central directory. */
export function parseCentralDirectory(cd: Uint8Array): ZipEntry[] {
  const out: ZipEntry[] = [];
  let o = 0;
  while (o + 46 <= cd.length && u32(cd, o) === 0x02014b50) {
    const method = u16(cd, o + 10), crc = u32(cd, o + 16);
    let compSize = u32(cd, o + 20), size = u32(cd, o + 24);
    const nLen = u16(cd, o + 28), xLen = u16(cd, o + 30), cLen = u16(cd, o + 32);
    let localOffset = u32(cd, o + 42);
    const name = new TextDecoder().decode(cd.subarray(o + 46, o + 46 + nLen));
    // Zip64 extra field: the 64-bit values appear in this order, only for fields that are 0xffffffff.
    let x = o + 46 + nLen;
    const xEnd = x + xLen;
    while (x + 4 <= xEnd) {
      const id = u16(cd, x), len = u16(cd, x + 2);
      if (id === 0x0001) {
        let p = x + 4;
        if (size === 0xffffffff) { size = u64(cd, p); p += 8; }
        if (compSize === 0xffffffff) { compSize = u64(cd, p); p += 8; }
        if (localOffset === 0xffffffff) { localOffset = u64(cd, p); }
      }
      x += 4 + len;
    }
    out.push({ name, method, compSize, size, localOffset, crc });
    o = xEnd + cLen;
  }
  return out;
}

/** Where an entry's data starts, from its 30-byte local header (plus name and extra lengths). */
export function localDataStart(localHeader: Uint8Array, localOffset: number): number | null {
  if (localHeader.length < 30 || u32(localHeader, 0) !== 0x04034b50) return null;
  return localOffset + 30 + u16(localHeader, 26) + u16(localHeader, 28);
}

/** A safe relative path for an entry, or null (absolute, drive letter, "..", empty, or a folder entry). */
export function safeEntryPath(name: string): string | null {
  const n = name.replace(/\\/g, "/");
  if (!n || n.endsWith("/") || n.startsWith("/") || /^[a-zA-Z]:/.test(n) || n.includes("\0")) return null;
  const parts = n.split("/").filter((p) => p && p !== ".");
  if (!parts.length || parts.some((p) => p === "..")) return null;
  return parts.join("/");
}

/** CRC-32 (zip, PNG). */
const CRC_TABLE = (() => {
  const t = new Uint32Array(256);
  for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; t[n] = c >>> 0; }
  return t;
})();
export function crc32(data: Uint8Array, crc = 0): number {
  let c = ~crc >>> 0;
  for (let i = 0; i < data.length; i++) c = CRC_TABLE[(c ^ data[i]) & 0xff] ^ (c >>> 8);
  return ~c >>> 0;
}
