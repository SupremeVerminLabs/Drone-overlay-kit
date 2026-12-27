// The GeoTIFF ground model reader (core/geotiff.ts) and UTM maths (core/utm.ts), with small GeoTIFFs written by the
// test itself: float32, int16 and uint16 heights; uncompressed, Deflate and LZW; strips and tiles; predictors;
// latitude/longitude and UTM; plain refusals for what the planner can't read.
import { describe, it, expect } from "vitest";
import {
  GeoTiffError, GroundModel, crsFromKeys, groundModelNameOf, groundModelSource, lzwDecode, readGeoTiff, withGroundModel,
} from "../src/core/geotiff";
import { fromUtm, toUtm, GRS80 } from "../src/core/utm";

// ------------------------------------------------------------------------------------------------ a tiny TIFF writer

type Kind = "f32" | "i16" | "u16";
interface TiffSpec {
  width: number;
  height: number;
  kind: Kind;
  /** Heights row by row from the top. */
  value: (col: number, row: number) => number;
  compression?: 1 | 5 | 8;
  predictor?: 1 | 2 | 3;
  tile?: number;
  rowsPerStrip?: number;
  /** GeoKey id → value. */
  keys: Record<number, number>;
  /** Pixel size (x, y) and the map position of the top-left corner of pixel (0, 0). */
  scale: [number, number];
  origin: [number, number];
  noData?: string;
  bigEndian?: boolean;
  bigTiff?: boolean;
}

async function deflate(data: Uint8Array): Promise<Uint8Array> {
  const s = new Blob([data as BlobPart]).stream().pipeThrough(new CompressionStream("deflate"));
  return new Uint8Array(await new Response(s).arrayBuffer());
}

/** TIFF LZW: MSB-first codes of 9 to 12 bits, written in step with the reader's "early change" table growth. */
function lzwEncode(data: Uint8Array): Uint8Array {
  const out: number[] = [];
  let acc = 0, nbits = 0;
  let width = 9, dnext = 258, first = true; // the reader's table, mirrored
  const put = (code: number) => {
    acc = (acc << width) | code; nbits += width;
    while (nbits >= 8) { out.push((acc >>> (nbits - 8)) & 0xff); nbits -= 8; }
    acc &= (1 << nbits) - 1;
    if (code === 256) { width = 9; dnext = 258; first = true; return; }
    if (first) { first = false; return; }
    dnext++;
    if (dnext + 1 >= 1 << width && width < 12) width++;
  };
  put(256);
  let dict = new Map<number, number>();
  let next = 258;
  let w = -1;
  for (const b of data) {
    if (w < 0) { w = b; continue; }
    const key = w * 256 + b;
    const hit = dict.get(key);
    if (hit !== undefined) { w = hit; continue; }
    put(w);
    dict.set(key, next++);
    w = b;
    if (next >= 4000) { put(w); put(256); dict = new Map(); next = 258; w = -1; }
  }
  if (w >= 0) put(w);
  put(257);
  if (nbits > 0) out.push((acc << (8 - nbits)) & 0xff);
  return new Uint8Array(out);
}

async function writeTiff(t: TiffSpec): Promise<Uint8Array> {
  const le = !t.bigEndian;
  const bps = t.kind === "f32" ? 4 : 2;
  const comp = t.compression ?? 1, pred = t.predictor ?? 1;
  const bw = t.tile ?? t.width, bh = t.tile ?? Math.min(t.height, t.rowsPerStrip ?? t.height);
  const across = Math.ceil(t.width / bw), down = Math.ceil(t.height / bh);
  const blocks: Uint8Array[] = [];
  for (let by = 0; by < down; by++) for (let bx = 0; bx < across; bx++) {
    const rows = t.tile ? bh : Math.min(bh, t.height - by * bh);
    const buf = new Uint8Array(bw * rows * bps);
    for (let r = 0; r < rows; r++) {
      const rowBytes = new Uint8Array(bw * bps);
      const rv = new DataView(rowBytes.buffer);
      for (let c = 0; c < bw; c++) {
        const gx = bx * bw + c, gy = by * bh + r;
        const v = gx < t.width && gy < t.height ? t.value(gx, gy) : 0;
        if (t.kind === "f32") rv.setFloat32(c * 4, v, le);
        else if (t.kind === "i16") rv.setInt16(c * 2, v, le);
        else rv.setUint16(c * 2, v, le);
      }
      if (pred === 2) {
        for (let c = bw - 1; c > 0; c--) {
          const a = rv.getUint16(c * 2, le), b = rv.getUint16((c - 1) * 2, le);
          rv.setUint16(c * 2, (a - b) & 0xffff, le);
        }
        buf.set(rowBytes, r * bw * bps);
      } else if (pred === 3) {
        // Floating point predictor: bytes of each value split into planes (most significant first), then differenced.
        const planes = new Uint8Array(bw * 4);
        for (let c = 0; c < bw; c++) {
          const be = new DataView(new ArrayBuffer(4));
          be.setFloat32(0, rv.getFloat32(c * 4, le), false);
          for (let k = 0; k < 4; k++) planes[k * bw + c] = be.getUint8(k);
        }
        for (let k = planes.length - 1; k > 0; k--) planes[k] = (planes[k] - planes[k - 1]) & 0xff;
        buf.set(planes, r * bw * bps);
      } else buf.set(rowBytes, r * bw * bps);
    }
    blocks.push(comp === 8 ? await deflate(buf) : comp === 5 ? lzwEncode(buf) : buf);
  }

  // Tags: [tag, type, values]
  const keyIds = Object.keys(t.keys).map(Number).sort((a, b) => a - b);
  const geoDir = [1, 1, 0, keyIds.length, ...keyIds.flatMap((k) => [k, 0, 1, t.keys[k]])];
  const offsetsTag = t.tile ? 324 : 273, countsTag = t.tile ? 325 : 279;
  const tags: [number, number, number[] | string][] = [
    [256, 4, [t.width]], [257, 4, [t.height]], [258, 3, [bps * 8]], [259, 3, [comp]], [262, 3, [1]],
    [277, 3, [1]], [284, 3, [1]], [339, 3, [t.kind === "f32" ? 3 : t.kind === "i16" ? 2 : 1]],
    [33550, 12, [t.scale[0], t.scale[1], 0]], [33922, 12, [0, 0, 0, t.origin[0], t.origin[1], 0]], [34735, 3, geoDir],
    [offsetsTag, 4, blocks.map(() => 0)], [countsTag, 4, blocks.map((b) => b.length)],
  ];
  if (pred !== 1) tags.push([317, 3, [pred]]);
  if (t.tile) tags.push([322, 3, [t.tile]], [323, 3, [t.tile]]);
  else tags.push([278, 4, [bh]]);
  if (t.noData) tags.push([42113, 2, t.noData + "\0"]);
  tags.sort((a, b) => a[0] - b[0]);

  const size = (type: number) => ({ 2: 1, 3: 2, 4: 4, 12: 8 }[type] as number);
  const count = (v: number[] | string) => (typeof v === "string" ? v.length : v.length);
  const ifdAt = 8;
  const ifdLen = 2 + tags.length * 12 + 4;
  let extraAt = ifdAt + ifdLen;
  const extras: { at: number; type: number; v: number[] | string }[] = [];
  const entries = tags.map(([tag, type, v]) => {
    const bytes = size(type) * count(v);
    let at = -1;
    if (bytes > 4) { at = extraAt; extras.push({ at, type, v }); extraAt += bytes + (bytes % 2); }
    return { tag, type, v, at };
  });
  let dataAt = extraAt;
  const blockAt = blocks.map((b) => { const a = dataAt; dataAt += b.length; return a; });
  const offEntry = entries.find((e) => e.tag === offsetsTag)!;
  offEntry.v = blockAt;
  const ex = extras.find((e) => e.at === offEntry.at);
  if (ex) ex.v = blockAt;

  const out = new Uint8Array(dataAt);
  const dv = new DataView(out.buffer);
  out[0] = out[1] = le ? 0x49 : 0x4d;
  dv.setUint16(2, t.bigTiff ? 43 : 42, le);
  dv.setUint32(4, ifdAt, le);
  dv.setUint16(ifdAt, entries.length, le);
  const writeVals = (at: number, type: number, v: number[] | string) => {
    if (typeof v === "string") { for (let i = 0; i < v.length; i++) out[at + i] = v.charCodeAt(i); return; }
    v.forEach((x, i) => {
      if (type === 3) dv.setUint16(at + i * 2, x, le);
      else if (type === 4) dv.setUint32(at + i * 4, x, le);
      else if (type === 12) dv.setFloat64(at + i * 8, x, le);
    });
  };
  entries.forEach((e, k) => {
    const o = ifdAt + 2 + k * 12;
    dv.setUint16(o, e.tag, le);
    dv.setUint16(o + 2, e.type, le);
    dv.setUint32(o + 4, count(e.v), le);
    if (e.at >= 0) { dv.setUint32(o + 8, e.at, le); writeVals(e.at, e.type, e.v); }
    else writeVals(o + 8, e.type, e.v);
  });
  dv.setUint32(ifdAt + 2 + entries.length * 12, 0, le);
  blocks.forEach((b, i) => out.set(b, blockAt[i]));
  return out;
}

const GEO = { 1024: 2, 1025: 1, 2048: 4326 };
const UTM10 = { 1024: 1, 1025: 1, 3072: 26910, 3076: 9001 };
/** Heights that change evenly across the grid, so blending between pixels gives the exact value. */
const ramp = (c: number, r: number) => 500 + c * 0.5 + r * 0.25;

async function expectRefused(spec: TiffSpec, re: RegExp): Promise<void> {
  let err: unknown = null;
  try { await readGeoTiff(await writeTiff(spec)); } catch (e) { err = e; }
  expect(err).toBeInstanceOf(GeoTiffError);
  expect((err as Error).message).toMatch(re);
}

// ------------------------------------------------------------------------------------------------ tests

describe("UTM", () => {
  it("matches known eastings and northings (WGS 84)", () => {
    const cm = toUtm({ lat: 45, lon: -123 }, 10, false);
    expect(cm.e).toBeCloseTo(500000, 3);
    expect(cm.n).toBeCloseTo(4982950.4, 1);
    const g = toUtm({ lat: 38.906, lon: -120.838 }, 10, false);
    expect(Math.abs(g.e - 687468.32)).toBeLessThan(0.05);
    expect(Math.abs(g.n - 4308567.35)).toBeLessThan(0.05);
    const s = toUtm({ lat: -20.25, lon: 15.5 }, 33, true);
    expect(Math.abs(s.e - 552220.05)).toBeLessThan(0.05);
    expect(Math.abs(s.n - 7760774.43)).toBeLessThan(0.05);
  });

  it("goes back and forth to well under a millimetre", () => {
    for (const p of [{ lat: 38.906, lon: -120.838 }, { lat: 47.6, lon: -125.9 }, { lat: 25.1, lon: -80.2 }]) {
      const zone = Math.floor((p.lon + 180) / 6) + 1;
      const u = toUtm(p, zone, false, GRS80);
      const q = fromUtm(u.e, u.n, zone, false, GRS80);
      expect(Math.abs(q.lat - p.lat)).toBeLessThan(1e-8);
      expect(Math.abs(q.lon - p.lon)).toBeLessThan(1e-8);
    }
  });
});

describe("GeoTIFF projections", () => {
  it("knows latitude/longitude and UTM on NAD83 and WGS 84, and refuses the rest plainly", () => {
    expect(crsFromKeys(new Map([[1024, 2], [2048, 4326]]))).toMatchObject({ kind: "geographic", epsg: 4326 });
    expect(crsFromKeys(new Map([[1024, 2], [2048, 4269]]))).toMatchObject({ kind: "geographic", epsg: 4269 });
    expect(crsFromKeys(new Map([[1024, 1], [3072, 26910]]))).toMatchObject({ kind: "utm", zone: 10, south: false, label: "UTM zone 10N (NAD83, EPSG:26910)" });
    expect(crsFromKeys(new Map([[1024, 1], [3072, 6339]]))).toMatchObject({ kind: "utm", zone: 10 });
    expect(crsFromKeys(new Map([[1024, 1], [3072, 32733]]))).toMatchObject({ kind: "utm", zone: 33, south: true });
    expect(() => crsFromKeys(new Map([[1024, 1], [3072, 3857]]))).toThrow(/EPSG:3857.*can't read/);
    expect(() => crsFromKeys(new Map([[1024, 1], [3072, 2227]]))).toThrow(/EPSG:2227/);
    expect(() => crsFromKeys(new Map([[1024, 1], [3072, 26910], [3076, 9002]]))).toThrow(/feet/);
    expect(() => crsFromKeys(new Map())).toThrow(/doesn't say/);
  });
});

describe("reading GeoTIFF ground models", () => {
  it("float32 in strips, uncompressed, latitude/longitude", async () => {
    const spec: TiffSpec = { width: 20, height: 10, kind: "f32", value: ramp, keys: GEO, scale: [0.0001, 0.0001], origin: [-120.84, 38.91], rowsPerStrip: 3 };
    const g = await readGeoTiff(await writeTiff(spec));
    expect(g).toMatchObject({ width: 20, height: 10, dx: 0.0001, dy: -0.0001 });
    expect(g.originX).toBeCloseTo(-120.84 + 0.00005, 10);
    expect(g.data[3 * 20 + 7]).toBeCloseTo(ramp(7, 3), 5);
    const m = new GroundModel("site.tif", g);
    // At a pixel's centre, and halfway between pixels (blended).
    expect(m.sample(m.toLatLon(7, 3))).toBeCloseTo(ramp(7, 3), 4);
    expect(m.sample(m.toLatLon(7.5, 3.5))).toBeCloseTo(ramp(7.5, 3.5), 4);
    expect(m.sample({ lat: 38.95, lon: -120.84 })).toBeNull();
    expect(m.minM).toBeCloseTo(500, 4);
    expect(m.maxM).toBeCloseTo(ramp(19, 9), 4);
    expect(m.filled).toBe(1);
    expect(m.pixelM).toBeGreaterThan(8);
    expect(m.pixelM).toBeLessThan(9);
  });

  it("int16 in tiles with Deflate, big-endian, and a no-data value", async () => {
    const spec: TiffSpec = {
      width: 37, height: 21, kind: "i16", value: (c, r) => (c === 5 && r === 5 ? -9999 : 300 + c - r), keys: GEO,
      scale: [0.0001, 0.0001], origin: [-120.84, 38.91], tile: 16, compression: 8, noData: "-9999", bigEndian: true,
    };
    const g = await readGeoTiff(await writeTiff(spec));
    expect(g.data[2 * 37 + 30]).toBe(300 + 30 - 2);
    expect(g.data[20 * 37 + 36]).toBe(300 + 36 - 20);
    expect(Number.isNaN(g.data[5 * 37 + 5])).toBe(true);
    const m = new GroundModel("t.tif", g);
    expect(m.covers(m.toLatLon(5, 5))).toBe(false);
    expect(m.sample(m.toLatLon(5.4, 5))).toBeNull(); // next to the gap: the nearest pixel, which has none
    expect(m.sample(m.toLatLon(5.6, 5))).toBe(300 + 6 - 5);
  });

  it("uint16 with the horizontal predictor and Adobe-style Deflate", async () => {
    const spec: TiffSpec = {
      width: 30, height: 12, kind: "u16", value: (c, r) => 1000 + c * 3 + r, keys: GEO, scale: [0.0001, 0.0001],
      origin: [-120.84, 38.91], compression: 8, predictor: 2, rowsPerStrip: 5,
    };
    const bytes = await writeTiff(spec);
    // The same file marked as Adobe Deflate (32946) reads the same.
    const g = await readGeoTiff(bytes);
    expect(g.data[11 * 30 + 29]).toBe(1000 + 29 * 3 + 11);
    const dv = new DataView(bytes.buffer);
    const n = dv.getUint16(8, true);
    for (let k = 0; k < n; k++) if (dv.getUint16(10 + k * 12, true) === 259) dv.setUint16(10 + k * 12 + 8, 32946, true);
    const g2 = await readGeoTiff(bytes);
    expect([...g2.data]).toEqual([...g.data]);
  });

  it("float32 with the floating point predictor and LZW", async () => {
    const spec: TiffSpec = {
      width: 25, height: 9, kind: "f32", value: (c, r) => 812.5 + Math.sin(c / 3) * 10 + r * 0.125, keys: GEO,
      scale: [0.0001, 0.0001], origin: [-120.84, 38.91], compression: 5, predictor: 3, rowsPerStrip: 4,
    };
    const g = await readGeoTiff(await writeTiff(spec));
    for (const [c, r] of [[0, 0], [24, 8], [13, 4]]) expect(g.data[r * 25 + c]).toBeCloseTo(spec.value(c, r), 3);
  });

  it("LZW round trip on its own, including a long run (the KwKwK case)", () => {
    const data = new Uint8Array(5000);
    for (let i = 0; i < data.length; i++) data[i] = i < 1000 ? 7 : (i * 31) % 251;
    expect([...lzwDecode(lzwEncode(data), data.length)]).toEqual([...data]);
  });

  it("UTM zone 10 (NAD83): a point's height matches the pixel under it", async () => {
    const x0 = 687000, y0 = 4309000;
    const spec: TiffSpec = { width: 40, height: 30, kind: "f32", value: ramp, keys: UTM10, scale: [1, 1], origin: [x0, y0], compression: 8 };
    const m = new GroundModel("lidar.tif", await readGeoTiff(await writeTiff(spec)));
    expect(m.grid.crs).toMatchObject({ kind: "utm", zone: 10 });
    expect(m.pixelM).toBe(1);
    // The centre of pixel (12, 7) is at easting x0 + 12.5, northing y0 - 7.5.
    const p = fromUtm(x0 + 12.5, y0 - 7.5, 10, false, GRS80);
    expect(m.sample(p)).toBeCloseTo(ramp(12, 7), 3);
    const q = fromUtm(x0 + 20.0, y0 - 15.25, 10, false, GRS80);
    expect(m.sample(q)).toBeCloseTo(ramp(19.5, 14.75), 3);
    const outline = m.outline(4);
    expect(outline).toHaveLength(16);
    const tl = toUtm(outline[0], 10, false, GRS80);
    expect(tl.e).toBeCloseTo(x0, 3);
    expect(tl.n).toBeCloseTo(y0, 3);
  });

  it("refuses what it can't read, in plain words", async () => {
    const base: TiffSpec = { width: 4, height: 4, kind: "f32", value: ramp, keys: GEO, scale: [0.0001, 0.0001], origin: [-120.84, 38.91] };
    await expectRefused({ ...base, keys: { 1024: 1, 3072: 3857 } }, /EPSG:3857/);
    await expectRefused({ ...base, keys: {} }, /doesn't say/);
    await expectRefused({ ...base, bigTiff: true }, /BigTIFF/);
    let err: unknown = null;
    try { await readGeoTiff(new TextEncoder().encode("hello, this is not a tiff")); } catch (e) { err = e; }
    expect((err as Error).message).toMatch(/isn't a GeoTIFF/);
    const bytes = await writeTiff(base);
    try { await readGeoTiff(bytes.subarray(0, bytes.length - 20)); err = null; } catch (e) { err = e; }
    expect((err as Error).message).toMatch(/damaged/);
    // 32-bit whole numbers aren't heights the planner reads.
    const dv = new DataView(bytes.buffer);
    const n = dv.getUint16(8, true);
    for (let k = 0; k < n; k++) if (dv.getUint16(10 + k * 12, true) === 339) dv.setUint16(10 + k * 12 + 8, 1, true);
    try { await readGeoTiff(bytes); err = null; } catch (e) { err = e; }
    expect((err as Error).message).toMatch(/32-bit decimal numbers|whole numbers|reads 32-bit/);
  });
});

describe("using a ground model", () => {
  it("is used where it covers, the online tiles elsewhere, and named in the elevation source", async () => {
    const spec: TiffSpec = { width: 10, height: 10, kind: "f32", value: () => 900, keys: GEO, scale: [0.0001, 0.0001], origin: [-120.84, 38.91] };
    const m = new GroundModel("Pine Fork 1m.tif", await readGeoTiff(await writeTiff(spec)));
    const tiles = () => 750;
    const f = withGroundModel(m, tiles)!;
    expect(f(m.toLatLon(4, 4))).toBe(900);
    expect(f({ lat: 39.5, lon: -120.84 })).toBe(750);
    expect(withGroundModel(null, tiles)).toBe(tiles);
    expect(withGroundModel(m, null)!({ lat: 39.5, lon: -120.84 })).toBeNull();
    expect(m.sourceLabel).toBe(groundModelSource("Pine Fork 1m.tif"));
    expect(groundModelNameOf(m.sourceLabel)).toBe("Pine Fork 1m.tif");
    expect(groundModelNameOf("AWS Terrain Tiles (USGS 3DEP in the US)")).toBeNull();
  });
});
