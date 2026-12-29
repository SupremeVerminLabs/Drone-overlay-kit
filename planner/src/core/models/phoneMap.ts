// Models, phone map copy: the overhead picture (ODM's odm_orthophoto.tif) shrunk for the phone and written as the .dsmap
// zip described in docs/PHONE_MAP.md. The phone shows it on its map under the drone and the phone's own position, with no
// signal needed. Pure (no DOM): the picture is encoded by the page (WebP from a canvas) and passed in.
import JSZip from "jszip";
import { GeoTiffError, T, Tiff, blockList, crsFromKeys, damaged, geoKeys, lzwDecode, pixelGrid, streamInflate, type Inflate } from "../geotiff";
import { fromUtm } from "../utm";
import type { LatLon } from "../types";

export const PHONE_MAP_FORMAT = "dronesurvey-map";
export const PHONE_MAP_EXTENSION = "dsmap";
/** Longest side of the phone's picture, pixels: one GPU texture on every phone the app runs on. */
export const PHONE_MAP_MAX_SIDE = 4096;
/** The phone refuses bigger files. */
export const PHONE_MAP_MAX_BYTES = 64 * 1024 * 1024;

export interface Orthophoto {
  width: number;
  height: number;
  /** Red, green, blue, alpha, row by row from the top; alpha 0 where the picture has nothing. */
  rgba: Uint8ClampedArray;
  /** Outer corners of the picture: top-left, top-right, bottom-right, bottom-left. */
  corners: [LatLon, LatLon, LatLon, LatLon];
  /** Ground size of one output pixel, metres (about, for a lat/lon file). */
  metresPerPixel: number;
  crsLabel: string;
}

/**
 * Reads an 8-bit RGB or RGBA GeoTIFF (pixel-interleaved, uncompressed, Deflate or LZW, any predictor GDAL writes for bytes)
 * and averages it down so the longer side is at most [maxSide]. Decodes one block at a time, so the full-size picture
 * is never held in memory.
 */
export async function readOrthophoto(bytes: Uint8Array, maxSide = PHONE_MAP_MAX_SIDE, inflate: Inflate = streamInflate): Promise<Orthophoto> {
  const t = new Tiff(bytes);
  const width = t.num(T.width) ?? 0, height = t.num(T.height) ?? 0;
  if (!(width > 0 && height > 0)) throw new GeoTiffError("This GeoTIFF has no picture size.");
  const spp = t.num(T.samples, 1) ?? 1;
  const bits = t.nums(T.bits) ?? [8];
  if ((spp !== 3 && spp !== 4) || bits.some((b) => b !== 8)) throw new GeoTiffError("This isn't an overhead picture: it should have 3 or 4 bands of 8-bit colour.");
  if ((t.num(T.planar, 1) ?? 1) !== 1) throw new GeoTiffError("This picture stores each colour separately (band interleaved), which the planner can't read. Save it pixel interleaved.");
  const compression = t.num(T.compression, 1) ?? 1;
  if (compression !== 1 && compression !== 8 && compression !== 32946 && compression !== 5) {
    throw new GeoTiffError(`This picture uses a compression the planner can't read (type ${compression}${compression === 7 ? ", JPEG" : ""}). Build it again with Deflate or LZW.`);
  }
  const predictor = t.num(T.predictor, 1) ?? 1;
  if (predictor !== 1 && predictor !== 2) throw new GeoTiffError("This picture uses a predictor the planner can't read.");

  const keys = geoKeys(t);
  const crs = crsFromKeys(keys);
  const { x0, y0, dx, dy } = pixelGrid(t, keys);

  const step = Math.max(1, Math.ceil(Math.max(width, height) / maxSide));
  const ow = Math.ceil(width / step), oh = Math.ceil(height / step);
  // Colour sums weighted by alpha, then alpha sums and pixel counts.
  const acc = new Float64Array(ow * oh * 5);
  for (const b of blockList(t, width, height, spp)) {
    if (b.cnt === 0) continue;
    if (b.off + b.cnt > bytes.length) throw damaged();
    const raw = bytes.subarray(b.off, b.off + b.cnt);
    const need = b.w * b.h * spp;
    let buf: Uint8Array;
    if (compression === 1) buf = raw;
    else if (compression === 5) buf = lzwDecode(raw, need);
    else {
      try { buf = await inflate(raw); } catch { throw new GeoTiffError("This picture's compressed data couldn't be unpacked (it may be damaged)."); }
    }
    const rowBytes = b.w * spp;
    const rows = Math.min(b.h, Math.floor(buf.length / rowBytes));
    const row = new Uint8Array(rowBytes);
    for (let r = 0; r < rows; r++) {
      const gy = b.y + r;
      if (gy >= height) break;
      row.set(buf.subarray(r * rowBytes, (r + 1) * rowBytes));
      if (predictor === 2) for (let k = spp; k < rowBytes; k++) row[k] = (row[k] + row[k - spp]) & 0xff;
      const oy = Math.floor(gy / step) * ow;
      for (let c = 0; c < b.w; c++) {
        const gx = b.x + c;
        if (gx >= width) break;
        const p = c * spp;
        const a = spp === 4 ? row[p + 3] : 255;
        const o = (oy + Math.floor(gx / step)) * 5;
        acc[o] += row[p] * a; acc[o + 1] += row[p + 1] * a; acc[o + 2] += row[p + 2] * a; acc[o + 3] += a; acc[o + 4]++;
      }
    }
  }
  const rgba = new Uint8ClampedArray(ow * oh * 4);
  for (let i = 0; i < ow * oh; i++) {
    const a = acc[i * 5 + 3], n = acc[i * 5 + 4];
    if (!a || !n) continue;
    rgba[i * 4] = acc[i * 5] / a; rgba[i * 4 + 1] = acc[i * 5 + 1] / a; rgba[i * 4 + 2] = acc[i * 5 + 2] / a; rgba[i * 4 + 3] = a / n;
  }

  const xe = x0 + width * dx, ye = y0 + height * dy;
  const at = (x: number, y: number): LatLon => (crs.kind === "utm" ? fromUtm(x, y, crs.zone, crs.south, crs.ellipsoid) : { lat: y, lon: x });
  const corners: [LatLon, LatLon, LatLon, LatLon] = [at(x0, y0), at(xe, y0), at(xe, ye), at(x0, ye)];
  const mpp = crs.kind === "utm" ? Math.abs(dx) * step : Math.abs(dx) * step * 111_320 * Math.cos((corners[0].lat * Math.PI) / 180);
  return { width: ow, height: oh, rgba, corners, metresPerPixel: mpp, crsLabel: crs.label };
}

export interface PhoneMapJson {
  format: typeof PHONE_MAP_FORMAT; version: 1; name: string; createdBy: string; createdAt: string;
  source: string; date: string | null; image: "map.webp";
  width: number; height: number; metresPerPixel: number;
  /** Top-left, top-right, bottom-right, bottom-left. */
  corners: Array<{ lat: number; lon: number }>;
}

export interface PhoneMapInput {
  name: string; createdBy: string; createdAt: string; source: string; date: string | null;
  ortho: Pick<Orthophoto, "width" | "height" | "corners" | "metresPerPixel">;
  /** The picture, already encoded as WebP (keeps the see-through edges). */
  webp: Uint8Array;
}

/** Writes the .dsmap zip. */
export async function writePhoneMap(m: PhoneMapInput): Promise<Uint8Array> {
  const json: PhoneMapJson = {
    format: PHONE_MAP_FORMAT, version: 1, name: m.name.slice(0, 80), createdBy: m.createdBy, createdAt: m.createdAt, source: m.source, date: m.date,
    image: "map.webp", width: m.ortho.width, height: m.ortho.height, metresPerPixel: Math.round(m.ortho.metresPerPixel * 1000) / 1000,
    corners: m.ortho.corners.map((c) => ({ lat: Math.round(c.lat * 1e7) / 1e7, lon: Math.round(c.lon * 1e7) / 1e7 })),
  };
  const zip = new JSZip();
  zip.file("map.json", JSON.stringify(json, null, 1));
  zip.file("map.webp", m.webp, { compression: "STORE" });
  const out = await zip.generateAsync({ type: "uint8array", compression: "DEFLATE" });
  if (out.length > PHONE_MAP_MAX_BYTES) throw new Error(`The phone map came out at ${(out.length / 2 ** 20).toFixed(0)} MB; the phone opens up to ${PHONE_MAP_MAX_BYTES / 2 ** 20} MB.`);
  return out;
}

/** Reopens a .dsmap and checks what the phone checks; throws a plain reason. */
export async function readPhoneMap(bytes: Uint8Array): Promise<PhoneMapJson> {
  const zip = await JSZip.loadAsync(bytes);
  const text = await zip.file("map.json")?.async("string");
  if (!text) throw new Error("map.json is missing.");
  const j = JSON.parse(text) as PhoneMapJson;
  if (j.format !== PHONE_MAP_FORMAT || j.version !== 1) throw new Error("map.json has the wrong format.");
  if (j.corners?.length !== 4 || j.corners.some((c) => !(Math.abs(c.lat) <= 85 && Math.abs(c.lon) <= 180))) throw new Error("map.json corners are wrong.");
  const img = await zip.file(j.image)?.async("uint8array");
  if (!img || String.fromCharCode(...img.subarray(8, 12)) !== "WEBP") throw new Error("The picture isn't a WebP.");
  return j;
}
