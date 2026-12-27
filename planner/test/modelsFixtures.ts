// Small files built in memory for the Models tests: JPEGs with EXIF and DJI XMP, LAS point clouds, PLY files.

type Val = { tag: number; type: number; count: number; data: Uint8Array };

const le16 = (v: number) => new Uint8Array([v & 255, (v >> 8) & 255]);
const le32 = (v: number) => new Uint8Array([v & 255, (v >>> 8) & 255, (v >>> 16) & 255, (v >>> 24) & 255]);
const cat = (...parts: Uint8Array[]) => { const o = new Uint8Array(parts.reduce((s, p) => s + p.length, 0)); let i = 0; for (const p of parts) { o.set(p, i); i += p.length; } return o; };
const ascii = (tag: number, s: string): Val => { const d = new TextEncoder().encode(`${s}\0`); return { tag, type: 2, count: d.length, data: d }; };
const short = (tag: number, v: number): Val => ({ tag, type: 3, count: 1, data: cat(le16(v), new Uint8Array(2)) });
const long = (tag: number, v: number): Val => ({ tag, type: 4, count: 1, data: le32(v) });
const rationals = (tag: number, ...vs: number[]): Val => ({ tag, type: 5, count: vs.length, data: cat(...vs.flatMap((v) => [le32(Math.round(v * 10000)), le32(10000)])) });
const byte = (tag: number, v: number): Val => ({ tag, type: 1, count: 1, data: new Uint8Array([v, 0, 0, 0]) });

/** Lays out IFDs (each a list of values) starting at `start` in a TIFF; pointer tags get fixed up by the callback. */
function ifd(vals: Val[], start: number): { bytes: Uint8Array; end: number } {
  const head = 2 + vals.length * 12 + 4;
  let dataAt = start + head;
  const entries: Uint8Array[] = [], extra: Uint8Array[] = [];
  for (const v of vals) {
    let field: Uint8Array;
    if (v.data.length <= 4) field = cat(v.data, new Uint8Array(4 - v.data.length));
    else { field = le32(dataAt); extra.push(v.data); dataAt += v.data.length + (v.data.length % 2); if (v.data.length % 2) extra.push(new Uint8Array(1)); }
    entries.push(cat(le16(v.tag), le16(v.type), le32(v.count), field));
  }
  const bytes = cat(le16(vals.length), ...entries, le32(0), ...extra);
  return { bytes, end: start + bytes.length };
}

export interface JpegSpec {
  make?: string; model?: string; orientation?: number; time?: string; focal?: number; focal35?: number; w?: number; h?: number;
  gps?: { lat: number; lon: number; alt?: number }; xmp?: Record<string, number>; zoom?: number; noExif?: boolean;
}

function exifTiff(s: JpegSpec): Uint8Array {
  const exifVals: Val[] = [];
  if (s.time) exifVals.push(ascii(0x9003, s.time));
  if (s.focal) exifVals.push(rationals(0x920a, s.focal));
  if (s.w) exifVals.push(long(0xa002, s.w));
  if (s.h) exifVals.push(long(0xa003, s.h));
  if (s.zoom) exifVals.push(rationals(0xa404, s.zoom));
  if (s.focal35) exifVals.push(short(0xa405, s.focal35));
  const gpsVals: Val[] = [];
  if (s.gps) {
    const dms = (v: number) => { const a = Math.abs(v), d = Math.floor(a), m = Math.floor((a - d) * 60); return [d, m, (a - d - m / 60) * 3600]; };
    gpsVals.push(ascii(1, s.gps.lat < 0 ? "S" : "N"), rationals(2, ...dms(s.gps.lat)), ascii(3, s.gps.lon < 0 ? "W" : "E"), rationals(4, ...dms(s.gps.lon)));
    if (s.gps.alt != null) gpsVals.push(byte(5, s.gps.alt < 0 ? 1 : 0), rationals(6, Math.abs(s.gps.alt)));
  }
  // Two passes: lay out IFD0 with placeholder pointers to learn its size, then the sub-IFDs after it.
  const ifd0Vals = (exifAt: number, gpsAt: number): Val[] => {
    const v: Val[] = [];
    if (s.make) v.push(ascii(0x010f, s.make));
    if (s.model) v.push(ascii(0x0110, s.model));
    if (s.orientation) v.push(short(0x0112, s.orientation));
    v.push(long(0x8769, exifAt));
    if (gpsVals.length) v.push(long(0x8825, gpsAt));
    return v;
  };
  const first = ifd(ifd0Vals(0, 0), 8);
  const ex = ifd(exifVals, first.end);
  const gp = ifd(gpsVals, ex.end);
  const i0 = ifd(ifd0Vals(first.end, ex.end), 8);
  return cat(new Uint8Array([0x49, 0x49, 42, 0]), le32(8), i0.bytes, ex.bytes, gpsVals.length ? gp.bytes : new Uint8Array(0));
}

const seg = (marker: number, body: Uint8Array) => cat(new Uint8Array([0xff, marker, (body.length + 2) >> 8, (body.length + 2) & 255]), body);

/** A tiny JPEG-shaped file: SOI, APP1 Exif, APP1 XMP, SOF0 with the size, SOS, EOI. `pad` adds bytes to change the hash. */
export function buildJpeg(s: JpegSpec, pad = 0): Uint8Array {
  const parts: Uint8Array[] = [new Uint8Array([0xff, 0xd8])];
  if (!s.noExif) parts.push(seg(0xe1, cat(new TextEncoder().encode("Exif\0\0"), exifTiff(s))));
  if (s.xmp) {
    const attrs = Object.entries(s.xmp).map(([k, v]) => `drone-dji:${k}="${v >= 0 ? "+" : ""}${v}"`).join(" ");
    const xmp = `<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF><rdf:Description ${attrs} tiff:Make="DJI"/></rdf:RDF></x:xmpmeta>`;
    parts.push(seg(0xe1, cat(new TextEncoder().encode("http://ns.adobe.com/xap/1.0/\0"), new TextEncoder().encode(xmp))));
  }
  const w = s.w ?? 4000, h = s.h ?? 3000;
  parts.push(seg(0xc0, new Uint8Array([8, h >> 8, h & 255, w >> 8, w & 255, 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1])));
  if (pad) parts.push(seg(0xfe, new Uint8Array(pad).fill(7)));
  parts.push(seg(0xda, new Uint8Array([1, 1, 0, 0, 63, 0])), new Uint8Array([0x12, 0x34, 0xff, 0xd9]));
  return cat(...parts);
}

export interface LasPoint { x: number; y: number; z: number; cls?: number; withheld?: boolean; r?: number; g?: number; b?: number }

/** An uncompressed LAS 1.2 file (point format 2 or 3) with an optional GeoKey directory naming an EPSG code. */
export function buildLas(points: LasPoint[], opts: { format?: 2 | 3 | 0; epsg?: number; vertical?: number; scale?: number; offset?: [number, number, number] } = {}): Uint8Array {
  const format = opts.format ?? 2, rec = format === 3 ? 34 : format === 2 ? 26 : 20;
  const scale = opts.scale ?? 0.01, off = opts.offset ?? [0, 0, 0];
  const keys = opts.epsg ? [1, 1, 0, opts.vertical ? 2 : 1, 3072, 0, 1, opts.epsg, ...(opts.vertical ? [4096, 0, 1, opts.vertical] : [])] : null;
  const vlr = keys ? (() => {
    const data = new Uint8Array(keys.length * 2); const dv = new DataView(data.buffer); keys.forEach((k, i) => dv.setUint16(i * 2, k, true));
    const h = new Uint8Array(54); const hv = new DataView(h.buffer); h.set(new TextEncoder().encode("LASF_Projection"), 2); hv.setUint16(18, 34735, true); hv.setUint16(20, data.length, true);
    return cat(h, data);
  })() : new Uint8Array(0);
  const header = new Uint8Array(227), dv = new DataView(header.buffer);
  header.set([0x4c, 0x41, 0x53, 0x46]); header[24] = 1; header[25] = 2;
  dv.setUint16(94, 227, true); dv.setUint32(96, 227 + vlr.length, true); dv.setUint32(100, keys ? 1 : 0, true);
  header[104] = format; dv.setUint16(105, rec, true); dv.setUint32(107, points.length, true);
  [scale, scale, scale].forEach((v, i) => dv.setFloat64(131 + i * 8, v, true));
  off.forEach((v, i) => dv.setFloat64(155 + i * 8, v, true));
  const xs = points.map((p) => p.x), ys = points.map((p) => p.y), zs = points.map((p) => p.z);
  dv.setFloat64(179, Math.max(...xs), true); dv.setFloat64(187, Math.min(...xs), true);
  dv.setFloat64(195, Math.max(...ys), true); dv.setFloat64(203, Math.min(...ys), true);
  dv.setFloat64(211, Math.max(...zs), true); dv.setFloat64(219, Math.min(...zs), true);
  const body = new Uint8Array(points.length * rec), bv = new DataView(body.buffer);
  points.forEach((p, i) => {
    const o = i * rec;
    bv.setInt32(o, Math.round((p.x - off[0]) / scale), true); bv.setInt32(o + 4, Math.round((p.y - off[1]) / scale), true); bv.setInt32(o + 8, Math.round((p.z - off[2]) / scale), true);
    body[o + 15] = (p.cls ?? 1) | (p.withheld ? 128 : 0);
    const ra = format === 3 ? 28 : 20;
    if (format !== 0) { bv.setUint16(o + ra, p.r ?? 0, true); bv.setUint16(o + ra + 2, p.g ?? 0, true); bv.setUint16(o + ra + 4, p.b ?? 0, true); }
  });
  return cat(header, vlr, body);
}

/** A binary little-endian PLY of points with colours (and optional view counts), or ASCII. */
export function buildPly(points: Array<{ x: number; y: number; z: number; r: number; g: number; b: number; views?: number }>, ascii = false): Uint8Array {
  const views = points.some((p) => p.views != null);
  const head = `ply\nformat ${ascii ? "ascii" : "binary_little_endian"} 1.0\ncomment test\nelement vertex ${points.length}\nproperty float x\nproperty float y\nproperty float z\nproperty uchar red\nproperty uchar green\nproperty uchar blue\n${views ? "property uchar views\n" : ""}element face 0\nproperty list uchar int vertex_indices\nend_header\n`;
  if (ascii) return new TextEncoder().encode(head + points.map((p) => `${p.x} ${p.y} ${p.z} ${p.r} ${p.g} ${p.b}${views ? ` ${p.views ?? 0}` : ""}`).join("\n") + "\n");
  const rec = 15 + (views ? 1 : 0), body = new Uint8Array(points.length * rec), dv = new DataView(body.buffer);
  points.forEach((p, i) => { const o = i * rec; dv.setFloat32(o, p.x, true); dv.setFloat32(o + 4, p.y, true); dv.setFloat32(o + 8, p.z, true); body[o + 12] = p.r; body[o + 13] = p.g; body[o + 14] = p.b; if (views) body[o + 15] = p.views ?? 0; });
  return cat(new TextEncoder().encode(head), body);
}
