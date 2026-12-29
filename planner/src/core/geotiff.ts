// A small reader for single-band GeoTIFF ground models (lidar DEMs): 32-bit float, 16-bit signed or unsigned heights,
// stored uncompressed, Deflate (zlib) or LZW compressed, in strips or tiles, with or without a predictor. The map
// position comes from the GeoTIFF keys; only latitude/longitude (EPSG:4326, NAD83) and UTM zones on NAD83 or WGS 84
// are read, anything else is refused with a plain message. Pure (no DOM): the Deflate step is passed in, so the app
// uses the browser's DecompressionStream and the tests use the same (Node has it too).
import type { ElevationFn, LatLon } from "./types";
import { EARTH_R, rad } from "./geo";
import { fromUtm, GRS80, toUtm, WGS84, type Ellipsoid } from "./utm";

/** Biggest raster read, pixels (200 MB of heights). */
export const MAX_GROUND_PIXELS = 50_000_000;
/** Heights outside this range (metres) are taken as "no data" (files often use -9999 or -3.4e38 without saying so). */
const MIN_GROUND_M = -1000, MAX_GROUND_M = 10000;

export class GeoTiffError extends Error {
  constructor(message: string) { super(message); this.name = "GeoTiffError"; }
}

export type Inflate = (data: Uint8Array) => Promise<Uint8Array>;

/** zlib (TIFF "Deflate") decompression with the platform's DecompressionStream (browsers, Electron, Node 18+). */
export async function streamInflate(data: Uint8Array): Promise<Uint8Array> {
  const stream = new Blob([data as BlobPart]).stream().pipeThrough(new DecompressionStream("deflate"));
  return new Uint8Array(await new Response(stream).arrayBuffer());
}

export type GroundCrs =
  | { kind: "geographic"; epsg: number; label: string }
  | { kind: "utm"; epsg: number; zone: number; south: boolean; ellipsoid: Ellipsoid; label: string };

export interface GeoTiffGrid {
  width: number;
  height: number;
  /** Heights in metres, row by row from the top; NaN = no data. */
  data: Float32Array;
  crs: GroundCrs;
  /** Map position of the centre of pixel (0, 0), and the step per column and per row (rows usually go south: dy < 0). */
  originX: number;
  originY: number;
  dx: number;
  dy: number;
}

// ------------------------------------------------------------------------------------------------- TIFF structure

const TYPE_SIZE: Record<number, number> = { 1: 1, 2: 1, 3: 2, 4: 4, 5: 8, 6: 1, 7: 1, 8: 2, 9: 4, 10: 8, 11: 4, 12: 8 };

interface Entry { type: number; count: number; at: number }

export const damaged = () => new GeoTiffError("This GeoTIFF looks damaged: it ends before all of its data.");

export class Tiff {
  readonly dv: DataView;
  readonly le: boolean;
  readonly tags = new Map<number, Entry>();

  constructor(readonly bytes: Uint8Array) {
    if (bytes.length < 8) throw new GeoTiffError("This isn't a GeoTIFF file: it's too short.");
    this.dv = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
    const b0 = bytes[0], b1 = bytes[1];
    if (b0 === 0x49 && b1 === 0x49) this.le = true;
    else if (b0 === 0x4d && b1 === 0x4d) this.le = false;
    else throw new GeoTiffError("This isn't a GeoTIFF file (it doesn't start like a TIFF).");
    const magic = this.u16(2);
    if (magic === 43) throw new GeoTiffError("This is a BigTIFF file, which the planner can't read. Save it as a regular GeoTIFF (under 4 GB) and try again.");
    if (magic !== 42) throw new GeoTiffError("This isn't a GeoTIFF file (it doesn't start like a TIFF).");
    const ifd = this.u32(4);
    const n = this.u16(ifd);
    for (let k = 0; k < n; k++) {
      const o = ifd + 2 + k * 12;
      const tag = this.u16(o), type = this.u16(o + 2), count = this.u32(o + 4);
      const size = (TYPE_SIZE[type] ?? 0) * count;
      if (!size) continue; // unknown field type: skipped
      const at = size <= 4 ? o + 8 : this.u32(o + 8);
      if (at + size > bytes.length) throw damaged();
      this.tags.set(tag, { type, count, at });
    }
  }

  u16(o: number): number { if (o + 2 > this.bytes.length) throw damaged(); return this.dv.getUint16(o, this.le); }
  u32(o: number): number { if (o + 4 > this.bytes.length) throw damaged(); return this.dv.getUint32(o, this.le); }

  /** A numeric field's values, or undefined when it isn't there. */
  nums(tag: number): number[] | undefined {
    const e = this.tags.get(tag);
    if (!e) return undefined;
    const out: number[] = [];
    const dv = this.dv, le = this.le;
    for (let i = 0; i < e.count; i++) {
      switch (e.type) {
        case 1: case 7: out.push(dv.getUint8(e.at + i)); break;
        case 6: out.push(dv.getInt8(e.at + i)); break;
        case 3: out.push(dv.getUint16(e.at + i * 2, le)); break;
        case 8: out.push(dv.getInt16(e.at + i * 2, le)); break;
        case 4: out.push(dv.getUint32(e.at + i * 4, le)); break;
        case 9: out.push(dv.getInt32(e.at + i * 4, le)); break;
        case 5: out.push(dv.getUint32(e.at + i * 8, le) / (dv.getUint32(e.at + i * 8 + 4, le) || 1)); break;
        case 10: out.push(dv.getInt32(e.at + i * 8, le) / (dv.getInt32(e.at + i * 8 + 4, le) || 1)); break;
        case 11: out.push(dv.getFloat32(e.at + i * 4, le)); break;
        case 12: out.push(dv.getFloat64(e.at + i * 8, le)); break;
        default: return undefined;
      }
    }
    return out;
  }

  num(tag: number, d?: number): number | undefined { return this.nums(tag)?.[0] ?? d; }

  ascii(tag: number): string | undefined {
    const e = this.tags.get(tag);
    if (!e || e.type !== 2) return undefined;
    let s = "";
    for (let i = 0; i < e.count; i++) s += String.fromCharCode(this.bytes[e.at + i]);
    return s;
  }
}

export const T = {
  width: 256, height: 257, bits: 258, compression: 259, stripOffsets: 273, samples: 277, rowsPerStrip: 278,
  stripCounts: 279, planar: 284, predictor: 317, tileW: 322, tileH: 323, tileOffsets: 324, tileCounts: 325,
  sampleFormat: 339, pixelScale: 33550, tiepoint: 33922, transform: 34264, geoKeys: 34735, geoDoubles: 34736,
  geoAscii: 34737, noData: 42113,
};

// ------------------------------------------------------------------------------------------------- GeoTIFF keys

const K = { modelType: 1024, rasterType: 1025, geographic: 2048, projected: 3072, linearUnits: 3076, verticalUnits: 4099 };

export function geoKeys(t: Tiff): Map<number, number> {
  const dir = t.nums(T.geoKeys);
  if (!dir || dir.length < 4) throw new GeoTiffError("This TIFF has no map position (it isn't a GeoTIFF), so the planner can't tell where it is.");
  const keys = new Map<number, number>();
  const doubles = t.nums(T.geoDoubles) ?? [];
  const n = dir[3];
  for (let k = 0; k < n; k++) {
    const o = 4 + k * 4;
    if (o + 3 >= dir.length) break;
    const id = dir[o], loc = dir[o + 1], value = dir[o + 3];
    if (loc === 0) keys.set(id, value);
    else if (loc === T.geoDoubles && doubles[value] !== undefined) keys.set(id, doubles[value]);
    // Text keys (citations) aren't needed.
  }
  return keys;
}

/** The map projection from the GeoTIFF keys, or a plain refusal. */
export function crsFromKeys(keys: Map<number, number>): GroundCrs {
  const projected = keys.get(K.projected);
  const model = keys.get(K.modelType);
  const refuse = (what: string) => new GeoTiffError(
    `This ground model uses ${what}, which the planner can't read. Save it in latitude/longitude (EPSG:4326) or in a UTM zone on NAD83 or WGS 84 (for example EPSG:26910 or EPSG:32610), then load it again.`,
  );
  if (projected !== undefined && model !== 2) {
    const c = projected;
    const units = keys.get(K.linearUnits);
    if (units !== undefined && units !== 9001) throw new GeoTiffError("This ground model's map position is in feet or another unit, not metres. Save it in metres (UTM or latitude/longitude) and load it again.");
    const utm = (zone: number, south: boolean, el: Ellipsoid, datum: string): GroundCrs => ({ kind: "utm", epsg: c, zone, south, ellipsoid: el, label: `UTM zone ${zone}${south ? "S" : "N"} (${datum}, EPSG:${c})` });
    if (c >= 32601 && c <= 32660) return utm(c - 32600, false, WGS84, "WGS 84");
    if (c >= 32701 && c <= 32760) return utm(c - 32700, true, WGS84, "WGS 84");
    if (c >= 26901 && c <= 26923) return utm(c - 26900, false, GRS80, "NAD83");
    if (c === 6328 || c === 6329) return utm(c - 6328 + 59, false, GRS80, "NAD83(2011)");
    if (c >= 6330 && c <= 6348) return utm(c - 6329, false, GRS80, "NAD83(2011)");
    throw refuse(c === 32767 ? "a custom map projection" : `map projection EPSG:${c}`);
  }
  const g = keys.get(K.geographic);
  if (model === 2 || g !== undefined) {
    if (g === 4326 || g === undefined) return { kind: "geographic", epsg: 4326, label: "latitude/longitude (WGS 84, EPSG:4326)" };
    if (g === 4269 || g === 6318) return { kind: "geographic", epsg: g, label: `latitude/longitude (NAD83, EPSG:${g})` };
    throw refuse(g === 32767 ? "a custom datum" : `datum EPSG:${g}`);
  }
  throw new GeoTiffError("This GeoTIFF doesn't say which map projection it uses, so the planner can't place it.");
}

function verticalScale(keys: Map<number, number>): number {
  const u = keys.get(K.verticalUnits);
  if (u === undefined || u === 9001) return 1;
  if (u === 9002) return 0.3048;
  if (u === 9003) return 1200 / 3937;
  throw new GeoTiffError("This ground model's heights are in a unit the planner doesn't know. Save the heights in metres or feet.");
}

/** Map position of the top-left corner of pixel (0, 0), and the step per column and per row (rows usually go south: dy < 0). */
export function pixelGrid(t: Tiff, keys: Map<number, number>): { x0: number; y0: number; dx: number; dy: number } {
  let x0: number, y0: number, dx: number, dy: number;
  const tr = t.nums(T.transform);
  if (tr && tr.length >= 16) {
    if (Math.abs(tr[1]) > 1e-12 || Math.abs(tr[4]) > 1e-12) throw new GeoTiffError("This GeoTIFF is rotated, which the planner can't read. Save it north-up and try again.");
    dx = tr[0]; x0 = tr[3]; dy = tr[5]; y0 = tr[7];
  } else {
    const scale = t.nums(T.pixelScale), tie = t.nums(T.tiepoint);
    if (!scale || scale.length < 2 || !tie || tie.length < 6) throw new GeoTiffError("This GeoTIFF has no pixel size or position, so the planner can't place it.");
    dx = scale[0]; dy = -scale[1];
    x0 = tie[3] - tie[0] * dx; y0 = tie[4] - tie[1] * dy;
  }
  if (!(Number.isFinite(dx) && Number.isFinite(dy) && dx !== 0 && dy !== 0 && Number.isFinite(x0) && Number.isFinite(y0))) {
    throw new GeoTiffError("This GeoTIFF's pixel size or position is damaged.");
  }
  // A "point" raster gives pixel centres: move to the corner.
  if (keys.get(K.rasterType) === 2) { x0 -= dx / 2; y0 -= dy / 2; }
  return { x0, y0, dx, dy };
}

export interface Block { off: number; cnt: number; x: number; y: number; w: number; h: number }

/** The image's blocks (strips or tiles) with where each sits; [bytesPerPixel] sizes a strip that has no byte count. */
export function blockList(t: Tiff, width: number, height: number, bytesPerPixel: number): Block[] {
  const blocks: Block[] = [];
  const tileW = t.num(T.tileW), tileH = t.num(T.tileH);
  if (tileW && tileH) {
    const offs = t.nums(T.tileOffsets), cnts = t.nums(T.tileCounts);
    const across = Math.ceil(width / tileW), down = Math.ceil(height / tileH);
    if (!offs || !cnts || offs.length < across * down || cnts.length < across * down) throw new GeoTiffError("This GeoTIFF's tile list is damaged.");
    for (let ty = 0; ty < down; ty++) for (let tx = 0; tx < across; tx++) {
      const k = ty * across + tx;
      blocks.push({ off: offs[k], cnt: cnts[k], x: tx * tileW, y: ty * tileH, w: tileW, h: tileH });
    }
  } else {
    const offs = t.nums(T.stripOffsets), cnts = t.nums(T.stripCounts);
    const rps = Math.min(height, t.num(T.rowsPerStrip, height) ?? height);
    const n = Math.ceil(height / rps);
    if (!offs || offs.length < n) throw new GeoTiffError("This GeoTIFF's strip list is damaged.");
    for (let k = 0; k < n; k++) {
      const h = Math.min(rps, height - k * rps);
      blocks.push({ off: offs[k], cnt: cnts?.[k] ?? width * h * bytesPerPixel, x: 0, y: k * rps, w: width, h });
    }
  }
  return blocks;
}

// ------------------------------------------------------------------------------------------------- LZW

/** TIFF LZW (most significant bit first, 9 to 12 bit codes, "early change"). */
export function lzwDecode(src: Uint8Array, expected: number): Uint8Array {
  const out = new Uint8Array(expected);
  let op = 0;
  const prefix = new Int32Array(4096), suffix = new Uint8Array(4096), length = new Int32Array(4096);
  for (let i = 0; i < 256; i++) { prefix[i] = -1; suffix[i] = i; length[i] = 1; }
  let next = 258, width = 9, old = -1;
  let bitPos = 0;
  const totalBits = src.length * 8;
  const stack = new Uint8Array(4096);
  const emit = (code: number): number => {
    // Writes the string for code; returns its first byte.
    let len = length[code], c = code;
    for (let i = len - 1; i >= 0; i--) { stack[i] = suffix[c]; c = prefix[c]; }
    for (let i = 0; i < len && op < expected; i++) out[op++] = stack[i];
    return stack[0];
  };
  while (bitPos + width <= totalBits && op < expected) {
    let code = 0;
    for (let i = 0; i < width; i++) {
      const b = bitPos + i;
      code = (code << 1) | ((src[b >> 3] >> (7 - (b & 7))) & 1);
    }
    bitPos += width;
    if (code === 257) break;
    if (code === 256) { next = 258; width = 9; old = -1; continue; }
    if (old === -1) {
      if (code > 255) throw new GeoTiffError("This GeoTIFF's LZW data is damaged.");
      emit(code);
      old = code;
      continue;
    }
    let first: number;
    if (code < next) {
      first = emit(code);
    } else if (code === next) {
      // The string for old, plus its own first byte.
      const f = emit(old);
      if (op < expected) out[op++] = f;
      first = f;
    } else throw new GeoTiffError("This GeoTIFF's LZW data is damaged.");
    if (next < 4096) {
      prefix[next] = old; suffix[next] = first; length[next] = length[old] + 1;
      next++;
    }
    old = code;
    if (next + 1 >= 1 << width && width < 12) width++;
  }
  return op === expected ? out : out.subarray(0, op);
}

// ------------------------------------------------------------------------------------------------- reading

type SampleKind = "f32" | "i16" | "u16";

/** Reads a single-band GeoTIFF ground model. Throws GeoTiffError with a plain reason when it can't. */
export async function readGeoTiff(bytes: Uint8Array, inflate: Inflate = streamInflate): Promise<GeoTiffGrid> {
  const t = new Tiff(bytes);
  const width = t.num(T.width) ?? 0, height = t.num(T.height) ?? 0;
  if (!(width > 0 && height > 0)) throw new GeoTiffError("This GeoTIFF has no picture size.");
  if (width * height > MAX_GROUND_PIXELS) {
    throw new GeoTiffError(`This ground model is too big (${(width * height / 1e6).toFixed(0)} million pixels; the planner reads up to ${MAX_GROUND_PIXELS / 1e6} million). Crop it to your site and try again.`);
  }
  const spp = t.num(T.samples, 1) ?? 1;
  if (spp !== 1) throw new GeoTiffError(`This GeoTIFF has ${spp} bands; a ground model has one (the heights). Save just the height band.`);
  const bits = t.nums(T.bits)?.[0] ?? 1;
  const fmt = t.nums(T.sampleFormat)?.[0] ?? 1;
  let kind: SampleKind;
  if (bits === 32 && fmt === 3) kind = "f32";
  else if (bits === 16 && fmt === 2) kind = "i16";
  else if (bits === 16 && fmt === 1) kind = "u16";
  else throw new GeoTiffError(`This GeoTIFF stores ${bits}-bit ${fmt === 3 ? "decimal" : fmt === 2 ? "signed" : "whole"} numbers. The planner reads 32-bit decimal (float32) or 16-bit (int16, uint16) heights.`);
  const bps = bits / 8;
  const compression = t.num(T.compression, 1) ?? 1;
  if (compression !== 1 && compression !== 8 && compression !== 32946 && compression !== 5) {
    throw new GeoTiffError(`This GeoTIFF uses a compression the planner can't read (type ${compression}). Save it uncompressed or with Deflate or LZW.`);
  }
  const predictor = t.num(T.predictor, 1) ?? 1;
  if (predictor !== 1 && !(predictor === 2 && kind !== "f32") && !(predictor === 3 && kind === "f32")) {
    throw new GeoTiffError("This GeoTIFF uses a predictor the planner can't read. Save it without a predictor, or with the usual one for its number type.");
  }

  const keys = geoKeys(t);
  const crs = crsFromKeys(keys);
  const vscale = verticalScale(keys);

  const { x0, y0, dx, dy } = pixelGrid(t, keys);
  const originX = x0 + dx / 2;
  const originY = y0 + dy / 2;

  const noDataText = t.ascii(T.noData)?.replace(/\0/g, "").trim();
  const noData = noDataText ? Number(noDataText) : NaN;

  const blocks = blockList(t, width, height, bps);

  const data = new Float32Array(width * height).fill(NaN);
  for (const b of blocks) {
    if (b.cnt === 0) continue; // empty (sparse) block: no data
    if (b.off + b.cnt > bytes.length) throw damaged();
    const raw = bytes.subarray(b.off, b.off + b.cnt);
    const need = b.w * b.h * bps;
    let buf: Uint8Array;
    if (compression === 1) buf = raw;
    else if (compression === 5) buf = lzwDecode(raw, need);
    else {
      try { buf = await inflate(raw); } catch { throw new GeoTiffError("This GeoTIFF's compressed data couldn't be unpacked (it may be damaged)."); }
    }
    if (buf.length < need) {
      // A last strip written short: keep the rows that are there.
      if (buf.length < b.w * bps) throw damaged();
    }
    const rows = Math.min(b.h, Math.floor(buf.length / (b.w * bps)));
    const dv = new DataView(buf.buffer, buf.byteOffset, buf.byteLength);
    const rowBytes = b.w * bps;
    const tmp = predictor === 3 ? new Uint8Array(rowBytes) : null;
    const rowVals = new Float64Array(b.w);
    for (let r = 0; r < rows; r++) {
      const gy = b.y + r;
      if (gy >= height) break;
      const ro = r * rowBytes;
      if (predictor === 3 && tmp) {
        tmp.set(buf.subarray(ro, ro + rowBytes));
        for (let k = 1; k < rowBytes; k++) tmp[k] = (tmp[k] + tmp[k - 1]) & 0xff;
        const one = new DataView(new ArrayBuffer(4));
        for (let c = 0; c < b.w; c++) {
          one.setUint8(0, tmp[c]); one.setUint8(1, tmp[b.w + c]); one.setUint8(2, tmp[2 * b.w + c]); one.setUint8(3, tmp[3 * b.w + c]);
          rowVals[c] = one.getFloat32(0, false);
        }
      } else if (kind === "f32") {
        for (let c = 0; c < b.w; c++) rowVals[c] = dv.getFloat32(ro + c * 4, t.le);
      } else {
        let prev = 0;
        for (let c = 0; c < b.w; c++) {
          let u = dv.getUint16(ro + c * 2, t.le);
          if (predictor === 2 && c > 0) u = (u + prev) & 0xffff;
          prev = u;
          rowVals[c] = kind === "i16" && u >= 0x8000 ? u - 0x10000 : u;
        }
      }
      const base = gy * width;
      for (let c = 0; c < b.w; c++) {
        const gx = b.x + c;
        if (gx >= width) break;
        const v = rowVals[c];
        const isNoData = !Number.isFinite(v) || (Number.isFinite(noData) && Math.abs(v - noData) <= Math.max(1e-6, Math.abs(noData) * 1e-7));
        const m = v * vscale;
        data[base + gx] = isNoData || m < MIN_GROUND_M || m > MAX_GROUND_M ? NaN : m;
      }
    }
  }
  return { width, height, data, crs, originX, originY, dx, dy };
}

// ------------------------------------------------------------------------------------------------- ground model

const KM_PER_DEG = rad(1) * EARTH_R;

/** A loaded ground model: heights where it has data, null elsewhere (the online tiles fill in there). */
export class GroundModel {
  /** Lowest and highest height with data, metres. */
  readonly minM: number;
  readonly maxM: number;
  /** Share of pixels with data, 0..1. */
  readonly filled: number;
  /** Pixel size on the ground, metres (across). */
  readonly pixelM: number;

  constructor(readonly name: string, readonly grid: GeoTiffGrid) {
    let lo = Infinity, hi = -Infinity, ok = 0;
    for (const v of grid.data) if (!Number.isNaN(v)) { ok++; if (v < lo) lo = v; if (v > hi) hi = v; }
    this.minM = ok ? lo : NaN;
    this.maxM = ok ? hi : NaN;
    this.filled = ok / grid.data.length;
    const mid = this.toLatLon((grid.width - 1) / 2, (grid.height - 1) / 2);
    this.pixelM = grid.crs.kind === "utm" ? Math.abs(grid.dx) : Math.abs(grid.dx) * KM_PER_DEG * Math.cos(rad(mid.lat));
  }

  /** Map position (in the file's projection) of a point. */
  private toModel(p: LatLon): { x: number; y: number } {
    const c = this.grid.crs;
    if (c.kind === "geographic") return { x: p.lon, y: p.lat };
    const u = toUtm(p, c.zone, c.south, c.ellipsoid);
    return { x: u.e, y: u.n };
  }

  /** Latitude and longitude of a fractional pixel position (column, row) measured from pixel (0, 0)'s centre. */
  toLatLon(col: number, row: number): LatLon {
    const g = this.grid;
    const x = g.originX + col * g.dx, y = g.originY + row * g.dy;
    return g.crs.kind === "geographic" ? { lat: y, lon: x } : fromUtm(x, y, g.crs.zone, g.crs.south, g.crs.ellipsoid);
  }

  /** Ground height at p in metres, blended from the four nearest pixels; null outside the model or where it has no data. */
  sample(p: LatLon): number | null {
    const g = this.grid;
    const m = this.toModel(p);
    const fc = (m.x - g.originX) / g.dx, fr = (m.y - g.originY) / g.dy;
    if (!(fc >= -0.5 && fr >= -0.5 && fc <= g.width - 0.5 && fr <= g.height - 0.5)) return null;
    const c0 = Math.max(0, Math.min(g.width - 1, Math.floor(fc))), r0 = Math.max(0, Math.min(g.height - 1, Math.floor(fr)));
    const c1 = Math.min(g.width - 1, c0 + 1), r1 = Math.min(g.height - 1, r0 + 1);
    const tx = Math.max(0, Math.min(1, fc - c0)), ty = Math.max(0, Math.min(1, fr - r0));
    const v00 = g.data[r0 * g.width + c0], v10 = g.data[r0 * g.width + c1], v01 = g.data[r1 * g.width + c0], v11 = g.data[r1 * g.width + c1];
    if (Number.isNaN(v00) || Number.isNaN(v10) || Number.isNaN(v01) || Number.isNaN(v11)) {
      // Next to a gap: the nearest pixel, if it has data.
      const v = g.data[Math.round(Math.max(0, Math.min(g.height - 1, fr))) * g.width + Math.round(Math.max(0, Math.min(g.width - 1, fc)))];
      return Number.isNaN(v) ? null : v;
    }
    return (v00 * (1 - tx) + v10 * tx) * (1 - ty) + (v01 * (1 - tx) + v11 * tx) * ty;
  }

  /** True when the model has a height at p. */
  covers(p: LatLon): boolean { return this.sample(p) != null; }

  /** The model's outer edge as lat/lon corners (its extent; inner no-data patches aren't traced). */
  outline(perSide = 16): LatLon[] {
    const g = this.grid;
    const c0 = -0.5, c1 = g.width - 0.5, r0 = -0.5, r1 = g.height - 0.5;
    const out: LatLon[] = [];
    for (let i = 0; i < perSide; i++) out.push(this.toLatLon(c0 + ((c1 - c0) * i) / perSide, r0));
    for (let i = 0; i < perSide; i++) out.push(this.toLatLon(c1, r0 + ((r1 - r0) * i) / perSide));
    for (let i = 0; i < perSide; i++) out.push(this.toLatLon(c1 - ((c1 - c0) * i) / perSide, r1));
    for (let i = 0; i < perSide; i++) out.push(this.toLatLon(c0, r1 - ((r1 - r0) * i) / perSide));
    return out;
  }

  /** What settings.elevationSource records while this model is in use. */
  get sourceLabel(): string { return groundModelSource(this.name); }
}

/** The elevation source text for a ground model: the file name, with the online tiles named for outside it. */
export function groundModelSource(name: string): string {
  return `Ground model: ${name.slice(0, 120)} (AWS Terrain Tiles outside it)`;
}

/** The ground model's file name from an elevation source text, or null when it isn't one. */
export function groundModelNameOf(source: string | undefined): string | null {
  const m = /^Ground model: (.+) \(AWS Terrain Tiles outside it\)$/.exec(source ?? "");
  return m ? m[1] : null;
}

/** Ground heights from the model where it has data, from `fallback` (the online tiles) elsewhere. */
export function withGroundModel(model: GroundModel | null, fallback: ElevationFn | null): ElevationFn | null {
  if (!model) return fallback;
  return (p) => model.sample(p) ?? (fallback ? fallback(p) : null);
}
