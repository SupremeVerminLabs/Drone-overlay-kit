// Models, viewer (W05-W07) and exports: point clouds from LAS, LAZ (decoded by laz-perf in a worker, records parsed
// here) and PLY files, kept as float32 positions relative to an origin (so UTM coordinates keep their precision), with
// colour, classification and (when the file has them) view counts. Also thinning that keeps holes as holes, the
// coverage grid (where the model is supported and where it has nothing), and the map reference written in LAS files.
// Pure, no DOM.

export interface Bounds { minX: number; minY: number; minZ: number; maxX: number; maxY: number; maxZ: number }

export type CloudCrs =
  | { kind: "utm"; zone: number; south: boolean; datum: "WGS 84" | "NAD83"; epsg: number | null; vertical: VerticalRef; label: string }
  | { kind: "other"; vertical: VerticalRef; label: string };
export type VerticalRef = "navd88" | "ellipsoid" | "unknown";

export interface PointCloud {
  count: number;
  /** x, y, z per point, metres relative to origin. */
  xyz: Float32Array;
  rgb: Uint8Array | null;
  /** LAS classification (2 = ground), or null. */
  cls: Uint8Array | null;
  /** How many cameras saw each point (some PLY files), or null. */
  views: Uint8Array | null;
  origin: [number, number, number];
  bounds: Bounds;
  crs: CloudCrs | null;
  format: "las" | "laz" | "ply";
  /** Points in the file (before any reading cap). */
  inFile: number;
}

export class CloudError extends Error {}

// ------------------------------------------------------------------------------------------------- LAS / LAZ

export interface LasHeader {
  version: string;
  pointFormat: number;
  compressed: boolean;
  recordLength: number;
  count: number;
  dataOffset: number;
  scale: [number, number, number];
  offset: [number, number, number];
  bounds: Bounds;
  crs: CloudCrs | null;
}

/** Reads a LAS/LAZ header and its map reference (GeoKey directory or WKT record). */
export function readLasHeader(b: Uint8Array): LasHeader {
  if (b.length < 227 || b[0] !== 0x4c || b[1] !== 0x41 || b[2] !== 0x53 || b[3] !== 0x46) throw new CloudError("This isn't a LAS or LAZ file.");
  const dv = new DataView(b.buffer, b.byteOffset, b.byteLength);
  const major = b[24], minor = b[25];
  const headerSize = dv.getUint16(94, true), dataOffset = dv.getUint32(96, true), nVlr = dv.getUint32(100, true);
  const fmtByte = b[104], recordLength = dv.getUint16(105, true);
  let count = dv.getUint32(107, true);
  if (minor >= 4 && b.length >= 255 && headerSize >= 375) { const c64 = Number(dv.getBigUint64(247, true)); if (c64) count = c64; }
  const f = (o: number) => dv.getFloat64(o, true);
  const h: LasHeader = {
    version: `${major}.${minor}`, pointFormat: fmtByte & 0x3f, compressed: (fmtByte & 0xc0) !== 0, recordLength, count, dataOffset,
    scale: [f(131), f(139), f(147)], offset: [f(155), f(163), f(171)],
    bounds: { maxX: f(179), minX: f(187), maxY: f(195), minY: f(203), maxZ: f(211), minZ: f(219) },
    crs: null,
  };
  if (h.pointFormat > 10 || recordLength < 20) throw new CloudError(`This LAS file uses point format ${h.pointFormat}, which the planner can't read.`);
  // VLRs: GeoKeyDirectory (LASF_Projection 34735) or OGC WKT (2112).
  let o = headerSize, keys: number[] | null = null, wkt: string | null = null;
  for (let i = 0; i < nVlr && o + 54 <= b.length; i++) {
    const user = new TextDecoder().decode(b.subarray(o + 2, o + 18)).replace(/\0.*$/s, "");
    const rec = dv.getUint16(o + 18, true), len = dv.getUint16(o + 20, true);
    const at = o + 54;
    if (at + len > b.length) break;
    if (user === "LASF_Projection" && rec === 34735 && len >= 8) { keys = []; for (let k = 0; k + 1 < len; k += 2) keys.push(dv.getUint16(at + k, true)); }
    if (user === "LASF_Projection" && rec === 2112) wkt = new TextDecoder().decode(b.subarray(at, at + len)).replace(/\0+$/, "");
    o = at + len;
  }
  h.crs = crsFromWkt(wkt) ?? crsFromGeoKeys(keys);
  // Heights in feet (e.g. NAVD88 height (ftUS)) become metres here, so every reader of the points works in metres.
  const k = verticalScale(keys, wkt);
  if (k !== 1) { h.scale[2] *= k; h.offset[2] *= k; h.bounds.minZ *= k; h.bounds.maxZ *= k; }
  return h;
}

const FT = 0.3048, US_FT = 1200 / 3937;

/** Metres per height unit in the file's map reference: 1 unless the vertical part says feet or US survey feet. */
export function verticalScale(keys: number[] | null, wkt: string | null): number {
  if (wkt) {
    const vert = wkt.split(/VERT_?CS|VERTCRS/i).slice(1).join(" ");
    if (/US survey foot|foot_us|ftUS/i.test(vert)) return US_FT;
    if (/\b(foot|feet|ft)\b/i.test(vert)) return FT;
    if (vert) return 1;
  }
  if (keys && keys.length >= 4) {
    let vert = 0, unit = 0;
    for (let i = 4; i + 3 < keys.length && i < 4 + keys[3] * 4; i += 4) {
      if (keys[i] === 4096 && keys[i + 1] === 0) vert = keys[i + 3];
      if (keys[i] === 4099 && keys[i + 1] === 0) unit = keys[i + 3];
    }
    if (unit === 9003 || vert === 6360) return US_FT;
    if (unit === 9002 || vert === 8228) return FT;
  }
  return 1;
}

export function crsFromEpsg(code: number, vertical: VerticalRef): CloudCrs | null {
  if (code >= 32601 && code <= 32660) return { kind: "utm", zone: code - 32600, south: false, datum: "WGS 84", epsg: code, vertical, label: `UTM zone ${code - 32600}N (WGS 84)` };
  if (code >= 32701 && code <= 32760) return { kind: "utm", zone: code - 32700, south: true, datum: "WGS 84", epsg: code, vertical, label: `UTM zone ${code - 32700}S (WGS 84)` };
  if (code >= 26901 && code <= 26923) return { kind: "utm", zone: code - 26900, south: false, datum: "NAD83", epsg: code, vertical, label: `UTM zone ${code - 26900}N (NAD83)` };
  if (code >= 6330 && code <= 6348) { const zone = code - 6329; return { kind: "utm", zone, south: false, datum: "NAD83", epsg: code, vertical, label: `UTM zone ${zone}N (NAD83 2011)` }; }
  return null;
}

function crsFromGeoKeys(keys: number[] | null): CloudCrs | null {
  if (!keys || keys.length < 4) return null;
  let projected = 0, vert = 0;
  for (let i = 4; i + 3 < keys.length && i < 4 + keys[3] * 4; i += 4) {
    if (keys[i] === 3072 && keys[i + 1] === 0) projected = keys[i + 3];
    if (keys[i] === 4096 && keys[i + 1] === 0) vert = keys[i + 3];
  }
  const v: VerticalRef = vert === 5703 || vert === 6360 || vert === 8228 ? "navd88" : "unknown";
  return projected ? crsFromEpsg(projected, v) ?? { kind: "other", vertical: v, label: `EPSG:${projected} (not read by the planner)` } : null;
}

function crsFromWkt(wkt: string | null): CloudCrs | null {
  if (!wkt) return null;
  const vertical: VerticalRef = /NAVD.?88/i.test(wkt) ? "navd88" : "unknown";
  const head = wkt.split(/VERT_?CS|VERTCRS/i)[0];
  const ids = [...head.matchAll(/(?:AUTHORITY|ID)\[\s*"EPSG"\s*,\s*"?(\d+)"?\s*\]/gi)].map((m) => Number(m[1]));
  for (const id of ids.reverse()) { const c = crsFromEpsg(id, vertical); if (c) return c; }
  const m = /UTM zone (\d{1,2})\s*([NS])/i.exec(head);
  // a UTM grid in feet isn't the metre grid the planner reads
  if (m && /UNIT\[\s*"[^"]*(foot|feet)/i.test(head)) return { kind: "other", vertical, label: `UTM zone ${m[1]}${m[2].toUpperCase()} in feet (not read by the planner)` };
  if (m) {
    const zone = Number(m[1]), south = m[2].toUpperCase() === "S", nad = /NAD.?83/i.test(head);
    return { kind: "utm", zone, south, datum: nad ? "NAD83" : "WGS 84", epsg: nad || south ? null : 32600 + zone, vertical, label: `UTM zone ${zone}${south ? "S" : "N"} (${nad ? "NAD83" : "WGS 84"})` };
  }
  return { kind: "other", vertical, label: "a map reference the planner doesn't read" };
}

const RGB_AT: Record<number, number> = { 2: 20, 3: 28, 5: 28, 7: 30, 8: 30, 10: 30 };

/** One raw point record (any LAS format) decoded. */
export function decodeLasRecord(dv: DataView, at: number, format: number, h: Pick<LasHeader, "scale" | "offset">):
  { x: number; y: number; z: number; cls: number; withheld: boolean; r: number; g: number; b: number; hasRgb: boolean } {
  const x = dv.getInt32(at, true) * h.scale[0] + h.offset[0];
  const y = dv.getInt32(at + 4, true) * h.scale[1] + h.offset[1];
  const z = dv.getInt32(at + 8, true) * h.scale[2] + h.offset[2];
  const flags = dv.getUint8(at + 15);
  const cls = format < 6 ? flags & 31 : dv.getUint8(at + 16);
  const withheld = !!(flags & (format < 6 ? 128 : 4));
  const ra = RGB_AT[format];
  return ra != null
    ? { x, y, z, cls, withheld, r: dv.getUint16(at + ra, true), g: dv.getUint16(at + ra + 2, true), b: dv.getUint16(at + ra + 4, true), hasRgb: true }
    : { x, y, z, cls, withheld, r: 0, g: 0, b: 0, hasRgb: false };
}

/** Collects decoded points into a PointCloud, keeping every stride-th point and dropping withheld and noise points. */
export class CloudBuilder {
  private xyz: Float32Array; private raw: Uint16Array; private cls: Uint8Array; private views: Uint8Array | null;
  private n = 0; private rgbSeen = false; private rgbMax = 0;
  readonly bounds: Bounds = { minX: Infinity, minY: Infinity, minZ: Infinity, maxX: -Infinity, maxY: -Infinity, maxZ: -Infinity };

  constructor(private capacity: number, readonly origin: [number, number, number], withViews = false) {
    this.xyz = new Float32Array(capacity * 3); this.raw = new Uint16Array(capacity * 3); this.cls = new Uint8Array(capacity);
    this.views = withViews ? new Uint8Array(capacity) : null;
  }

  add(x: number, y: number, z: number, cls: number, r: number, g: number, b: number, hasRgb: boolean, views = 0): void {
    if (this.n >= this.capacity || !Number.isFinite(x + y + z)) return;
    const i = this.n++;
    this.xyz[i * 3] = x - this.origin[0]; this.xyz[i * 3 + 1] = y - this.origin[1]; this.xyz[i * 3 + 2] = z - this.origin[2];
    if (hasRgb) {
      this.rgbSeen = true; this.rgbMax = Math.max(this.rgbMax, r, g, b);
      this.raw[i * 3] = r; this.raw[i * 3 + 1] = g; this.raw[i * 3 + 2] = b;
    }
    this.cls[i] = cls;
    if (this.views) this.views[i] = Math.min(255, views);
    const bd = this.bounds;
    if (x < bd.minX) bd.minX = x; if (x > bd.maxX) bd.maxX = x;
    if (y < bd.minY) bd.minY = y; if (y > bd.maxY) bd.maxY = y;
    if (z < bd.minZ) bd.minZ = z; if (z > bd.maxZ) bd.maxZ = z;
  }

  finish(meta: { crs: CloudCrs | null; format: PointCloud["format"]; inFile: number; keepCls?: boolean }): PointCloud {
    const n = this.n;
    // 16-bit colour (LAS) shrinks to 8 bits; files that store 0..255 in 16-bit fields keep their values.
    const shift = this.rgbMax > 255 ? 8 : 0;
    let rgb: Uint8Array | null = null;
    if (this.rgbSeen) { rgb = new Uint8Array(n * 3); for (let i = 0; i < n * 3; i++) rgb[i] = this.raw[i] >> shift; }
    return {
      count: n, xyz: this.xyz.slice(0, n * 3), rgb, cls: meta.keepCls === false ? null : this.cls.slice(0, n),
      views: this.views ? this.views.slice(0, n) : null, origin: this.origin, bounds: n ? { ...this.bounds } : emptyBounds(), crs: meta.crs, format: meta.format, inFile: meta.inFile,
    };
  }
}

export const emptyBounds = (): Bounds => ({ minX: 0, minY: 0, minZ: 0, maxX: 0, maxY: 0, maxZ: 0 });

/** Origin used for a file: the middle of its stated bounds, rounded (keeps float32 offsets small). */
export const originOf = (b: Bounds): [number, number, number] => [Math.round((b.minX + b.maxX) / 2), Math.round((b.minY + b.maxY) / 2), Math.round(b.minZ)];

/** Reads an uncompressed LAS file, keeping at most maxPoints (evenly spread through the file). */
export function readLas(b: Uint8Array, maxPoints = 4_000_000): PointCloud {
  const h = readLasHeader(b);
  if (h.compressed) throw new CloudError("This is a compressed (LAZ) file; it's read by the LAZ reader.");
  const dv = new DataView(b.buffer, b.byteOffset, b.byteLength);
  const avail = Math.min(h.count, Math.floor((b.length - h.dataOffset) / h.recordLength));
  if (avail < h.count) throw new CloudError(`This LAS file is cut short: it has ${avail.toLocaleString()} of ${h.count.toLocaleString()} points.`);
  const stride = Math.max(1, Math.ceil(avail / maxPoints));
  const cb = new CloudBuilder(Math.ceil(avail / stride), originOf(h.bounds));
  for (let i = 0; i < avail; i += stride) {
    const p = decodeLasRecord(dv, h.dataOffset + i * h.recordLength, h.pointFormat, h);
    if (p.withheld || p.cls === 7 || p.cls === 18) continue;
    cb.add(p.x, p.y, p.z, p.cls, p.r, p.g, p.b, p.hasRgb);
  }
  return cb.finish({ crs: h.crs, format: "las", inFile: h.count });
}

// ------------------------------------------------------------------------------------------------- PLY

const PLY_TYPES: Record<string, [number, string]> = {
  char: [1, "i8"], int8: [1, "i8"], uchar: [1, "u8"], uint8: [1, "u8"], short: [2, "i16"], int16: [2, "i16"], ushort: [2, "u16"], uint16: [2, "u16"],
  int: [4, "i32"], int32: [4, "i32"], uint: [4, "u32"], uint32: [4, "u32"], float: [4, "f32"], float32: [4, "f32"], double: [8, "f64"], float64: [8, "f64"],
};

interface PlyProp { name: string; type: string; size: number; list?: { countType: string; countSize: number } }
interface PlyElement { name: string; count: number; props: PlyProp[] }

function readNum(dv: DataView, at: number, t: string, le: boolean): number {
  switch (t) {
    case "i8": return dv.getInt8(at); case "u8": return dv.getUint8(at);
    case "i16": return dv.getInt16(at, le); case "u16": return dv.getUint16(at, le);
    case "i32": return dv.getInt32(at, le); case "u32": return dv.getUint32(at, le);
    case "f32": return dv.getFloat32(at, le); default: return dv.getFloat64(at, le);
  }
}

/** Reads a PLY point cloud or mesh's vertices (ASCII or binary), keeping at most maxPoints. Faces are ignored. */
export function readPly(b: Uint8Array, maxPoints = 4_000_000): PointCloud {
  const headText = new TextDecoder("latin1").decode(b.subarray(0, Math.min(b.length, 65536)));
  const end = headText.indexOf("end_header");
  if (!headText.startsWith("ply") || end < 0) throw new CloudError("This isn't a PLY file.");
  const nl = headText.indexOf("\n", end);
  const dataStart = nl + 1;
  const lines = headText.slice(0, end).split(/\r?\n/).map((l) => l.trim());
  const fmt = (lines.find((l) => l.startsWith("format ")) ?? "").split(/\s+/)[1];
  if (!["ascii", "binary_little_endian", "binary_big_endian"].includes(fmt)) throw new CloudError("This PLY file's format isn't one the planner reads.");
  const elements: PlyElement[] = [];
  for (const l of lines) {
    const f = l.split(/\s+/);
    if (f[0] === "element") elements.push({ name: f[1], count: Number(f[2]), props: [] });
    else if (f[0] === "property" && elements.length) {
      if (f[1] === "list") { const ct = PLY_TYPES[f[2]], it = PLY_TYPES[f[3]]; if (!ct || !it) throw new CloudError("This PLY file uses a type the planner doesn't read."); elements[elements.length - 1].props.push({ name: f[4], type: it[1], size: it[0], list: { countType: ct[1], countSize: ct[0] } }); }
      else { const t = PLY_TYPES[f[1]]; if (!t) throw new CloudError("This PLY file uses a type the planner doesn't read."); elements[elements.length - 1].props.push({ name: f[2], type: t[1], size: t[0] }); }
    }
  }
  const vi = elements.findIndex((e) => e.name === "vertex");
  if (vi < 0) throw new CloudError("This PLY file has no points.");
  const v = elements[vi];
  const idx = (...names: string[]) => v.props.findIndex((p) => names.includes(p.name));
  const ix = idx("x"), iy = idx("y"), iz = idx("z");
  if (ix < 0 || iy < 0 || iz < 0) throw new CloudError("This PLY file's points have no x, y, z.");
  const ir = idx("red", "diffuse_red", "r"), ig = idx("green", "diffuse_green", "g"), ib = idx("blue", "diffuse_blue", "b");
  const iv = idx("views", "view_count", "nviews");
  const icl = idx("classification", "class");
  const hasRgb = ir >= 0 && ig >= 0 && ib >= 0;
  const total = v.count;
  const stride = Math.max(1, Math.ceil(total / maxPoints));
  const values = new Float64Array(v.props.length);
  // First pass collects raw points (needs bounds for the origin): read with stride into a temporary array.
  const tmp = new Float64Array(Math.ceil(total / stride) * 3), col = new Uint16Array(Math.ceil(total / stride) * 3), vw = new Uint8Array(Math.ceil(total / stride)), cl = new Uint8Array(Math.ceil(total / stride));
  let n = 0;
  const take = (k: number) => {
    if (k % stride) return;
    tmp[n * 3] = values[ix]; tmp[n * 3 + 1] = values[iy]; tmp[n * 3 + 2] = values[iz];
    if (hasRgb) { col[n * 3] = values[ir]; col[n * 3 + 1] = values[ig]; col[n * 3 + 2] = values[ib]; }
    if (iv >= 0) vw[n] = Math.min(255, Math.max(0, values[iv]));
    if (icl >= 0) cl[n] = values[icl];
    n++;
  };
  if (fmt === "ascii") {
    const text = new TextDecoder("latin1").decode(b.subarray(dataStart));
    const rows = text.split(/\r?\n/);
    let r = 0;
    for (let e = 0; e < vi; e++) r += elements[e].count;
    for (let k = 0; k < total; k++) {
      const f = (rows[r + k] ?? "").trim().split(/\s+/);
      if (f.length < v.props.length) throw new CloudError("This PLY file is cut short.");
      for (let p = 0; p < v.props.length; p++) values[p] = Number(f[p]);
      take(k);
    }
  } else {
    const le = fmt === "binary_little_endian";
    const dv = new DataView(b.buffer, b.byteOffset, b.byteLength);
    let at = dataStart;
    const skipElement = (e: PlyElement) => {
      if (e.props.every((p) => !p.list)) { at += e.count * e.props.reduce((s, p) => s + p.size, 0); return; }
      for (let k = 0; k < e.count; k++) for (const p of e.props) {
        if (p.list) { const c = readNum(dv, at, p.list.countType, le); at += p.list.countSize + c * p.size; } else at += p.size;
      }
    };
    for (let e = 0; e < vi; e++) skipElement(elements[e]);
    if (v.props.some((p) => p.list)) throw new CloudError("This PLY file's points carry lists, which the planner doesn't read.");
    const rec = v.props.reduce((s, p) => s + p.size, 0);
    if (at + rec * total > b.length) throw new CloudError("This PLY file is cut short.");
    const offs: number[] = [];
    v.props.reduce((s, p) => { offs.push(s); return s + p.size; }, 0);
    for (let k = 0; k < total; k++) {
      if (k % stride === 0) { for (let p = 0; p < v.props.length; p++) values[p] = readNum(dv, at + offs[p], v.props[p].type, le); take(k); }
      at += rec;
    }
  }
  let bd: Bounds = { minX: Infinity, minY: Infinity, minZ: Infinity, maxX: -Infinity, maxY: -Infinity, maxZ: -Infinity };
  for (let i = 0; i < n; i++) {
    const x = tmp[i * 3], y = tmp[i * 3 + 1], z = tmp[i * 3 + 2];
    if (x < bd.minX) bd.minX = x; if (x > bd.maxX) bd.maxX = x; if (y < bd.minY) bd.minY = y; if (y > bd.maxY) bd.maxY = y; if (z < bd.minZ) bd.minZ = z; if (z > bd.maxZ) bd.maxZ = z;
  }
  if (!n) bd = emptyBounds();
  const cb = new CloudBuilder(n, originOf(bd), iv >= 0);
  for (let i = 0; i < n; i++) cb.add(tmp[i * 3], tmp[i * 3 + 1], tmp[i * 3 + 2], cl[i], col[i * 3], col[i * 3 + 1], col[i * 3 + 2], hasRgb, vw[i]);
  return cb.finish({ crs: null, format: "ply", inFile: total, keepCls: icl >= 0 });
}

// ------------------------------------------------------------------------------------------------- thinning, coverage

/**
 * Thins to at most max points with a grid: one point kept per cell, cell size grown until it fits. Empty areas stay
 * empty (nothing is added or smoothed), so holes stay holes. Returns the cloud itself when it already fits.
 */
export function thinCloud(c: PointCloud, max: number): PointCloud {
  if (c.count <= max) return c;
  const b = c.bounds;
  const area = Math.max(1e-6, (b.maxX - b.minX) * (b.maxY - b.minY));
  let size = Math.sqrt(area / max) * 0.7 || 1e-3;
  let keep: number[] = [];
  for (let iter = 0; iter < 12; iter++) {
    const seen = new Set<string>();
    keep = [];
    for (let i = 0; i < c.count; i++) {
      const k = `${Math.floor(c.xyz[i * 3] / size)},${Math.floor(c.xyz[i * 3 + 1] / size)},${Math.floor(c.xyz[i * 3 + 2] / size)}`;
      if (seen.has(k)) continue;
      seen.add(k);
      keep.push(i);
    }
    if (keep.length <= max) break;
    size *= 1.3;
  }
  if (keep.length > max) { const s = keep.length / max; keep = Array.from({ length: max }, (_, i) => keep[Math.floor(i * s)]); }
  return pickPoints(c, keep);
}

export function pickPoints(c: PointCloud, keep: number[]): PointCloud {
  const n = keep.length, xyz = new Float32Array(n * 3), rgb = c.rgb ? new Uint8Array(n * 3) : null, cls = c.cls ? new Uint8Array(n) : null, views = c.views ? new Uint8Array(n) : null;
  keep.forEach((i, j) => {
    xyz[j * 3] = c.xyz[i * 3]; xyz[j * 3 + 1] = c.xyz[i * 3 + 1]; xyz[j * 3 + 2] = c.xyz[i * 3 + 2];
    if (rgb) { rgb[j * 3] = c.rgb![i * 3]; rgb[j * 3 + 1] = c.rgb![i * 3 + 1]; rgb[j * 3 + 2] = c.rgb![i * 3 + 2]; }
    if (cls) cls[j] = c.cls![i];
    if (views) views[j] = c.views![i];
  });
  return { ...c, count: n, xyz, rgb, cls, views };
}

export interface Coverage {
  cols: number; rows: number; cellM: number;
  /** Corner (min x, min y) relative to the cloud's origin. */
  x0: number; y0: number;
  counts: Uint32Array;
  /** 1 = supported, 0 = not (rows from the south edge). */
  supported: Uint8Array;
  /** Share of cells inside the cloud's outline with support, 0..1. */
  share: number;
  /** How support was judged. */
  rule: string;
}

/**
 * Where the model is supported, on a grid over its extent: a cell is supported when a point in it was seen by at least
 * two cameras (when the file says), else when it holds at least minPoints points. Cells with nothing stay unsupported.
 */
export function coverageGrid(c: PointCloud, cellM: number, minPoints = 3): Coverage {
  const b = c.bounds, o = c.origin;
  const x0 = b.minX - o[0], y0 = b.minY - o[1];
  const cols = Math.max(1, Math.ceil((b.maxX - b.minX) / cellM) || 1), rows = Math.max(1, Math.ceil((b.maxY - b.minY) / cellM) || 1);
  const counts = new Uint32Array(cols * rows), views = new Uint8Array(cols * rows);
  for (let i = 0; i < c.count; i++) {
    const cx = Math.min(cols - 1, Math.floor((c.xyz[i * 3] - x0) / cellM)), cy = Math.min(rows - 1, Math.floor((c.xyz[i * 3 + 1] - y0) / cellM));
    if (cx < 0 || cy < 0) continue;
    counts[cy * cols + cx]++;
    if (c.views && c.views[i] > views[cy * cols + cx]) views[cy * cols + cx] = c.views[i];
  }
  const supported = new Uint8Array(cols * rows);
  let ok = 0;
  for (let k = 0; k < counts.length; k++) {
    supported[k] = (c.views ? views[k] >= 2 : counts[k] >= minPoints) ? 1 : 0;
    ok += supported[k];
  }
  return { cols, rows, cellM, x0, y0, counts, supported, share: ok / counts.length, rule: c.views ? "seen by at least two cameras" : `at least ${minPoints} model points per ${cellM.toFixed(1)} m cell` };
}

/** Coverage cell size that gives about 512 cells across the longer side (at least 0.25 m). */
export const coverageCell = (b: Bounds) => Math.max(0.25, Math.max(b.maxX - b.minX, b.maxY - b.minY) / 512);

/** Middle height of the points within r of (x, y) (absolute coordinates), or null when there are fewer than 3. */
export function zNear(c: PointCloud, x: number, y: number, r = 0.5): number | null {
  const lx = x - c.origin[0], ly = y - c.origin[1], r2 = r * r;
  const z: number[] = [];
  for (let i = 0; i < c.count; i++) {
    const dx = c.xyz[i * 3] - lx, dy = c.xyz[i * 3 + 1] - ly;
    if (dx * dx + dy * dy <= r2) z.push(c.xyz[i * 3 + 2] + c.origin[2]);
  }
  if (z.length < 3) return null;
  z.sort((a, b) => a - b);
  return z[Math.floor(z.length / 2)];
}

/** Reads any supported cloud by its file name (LAZ goes to the worker, not here). */
export function readCloud(name: string, b: Uint8Array, maxPoints?: number): PointCloud {
  const lower = name.toLowerCase();
  if (lower.endsWith(".ply")) return readPly(b, maxPoints);
  if (lower.endsWith(".las")) return readLas(b, maxPoints);
  throw new CloudError("The planner opens .las, .laz and .ply point clouds.");
}
