// Terrain and lidar files for an area from free public sources, offered beside the planner's file imports
// (docs/AREA_DOWNLOADS.md). No account, key or sign-up for any of them:
//  - USGS 3DEP ground heights, cut to the area by the 3DEP elevation service (bare earth, 1 m where USGS has lidar,
//    10 m or 30 m elsewhere; US only). Public domain.
//  - USGS 3DEP lidar point cloud tiles (LAZ), listed by The National Map's TNM Access API. Public domain.
//  - Copernicus DEM GLO-30 tiles on AWS Open Data (worldwide, 30 m, surface heights: tree and roof tops).
//    Free to use with the credit line below.
// Pure: the Windows side passes its own fetch (electron/areaDownloads.ts) and does the saving. Every address is built
// here or comes from the TNM answer, and is checked against DOWNLOAD_HOSTS before it's asked for.
import { EARTH_R, deg, rad, type BBox } from "./geo";
import type { FetchLike, ResponseLike } from "./lidar";

export type DownloadKind = "terrain" | "lidar";
export type DownloadSource = "usgs-dem" | "usgs-lidar" | "copernicus";

export interface AreaOption {
  /** Stable for the same file (a hash of its address), so a saved copy is found again. */
  id: string;
  kind: DownloadKind;
  source: DownloadSource;
  title: string;
  /** One plain line: what it is and how detailed. */
  detail: string;
  url: string;
  /** Suggested file name on disk. */
  fileName: string;
  /** Size in bytes; exact when the server says so, else an estimate; null when unknown. */
  bytes: number | null;
  exact: boolean;
  /** Where the file covers. */
  box: BBox;
  /** Share of the asked-for area the file covers, 0..1. */
  cover: number;
  /** Collection or publication date (YYYY-MM-DD), when known. */
  date: string | null;
  credit: string;
}

export const DOWNLOAD_HOSTS: ReadonlySet<string> = new Set([
  "tnmaccess.nationalmap.gov",
  "elevation.nationalmap.gov",
  "rockyweb.usgs.gov",
  "prd-tnm.s3.amazonaws.com",
  "prd-tnm.s3.us-west-2.amazonaws.com",
  "copernicus-dem-30m.s3.amazonaws.com",
]);

export const USGS_CREDIT = "U.S. Geological Survey, 3D Elevation Program (public domain).";
export const COPERNICUS_CREDIT = "Copernicus DEM GLO-30: © DLR e.V. 2010-2014 and © Airbus Defence and Space GmbH 2014-2018, provided under COPERNICUS by the European Union and ESA; all rights reserved.";

/** Widest area offered, degrees (about 55 km). */
export const MAX_AREA_DEG = 0.5;
/** Sides of the cut USGS ground file, pixels (the service allows 8000). */
const MAX_DEM_SIDE = 4000;
const MAX_LIDAR_TILES = 50;
const MAX_COPERNICUS_TILES = 4;
const DEM_SERVICE = "https://elevation.nationalmap.gov/arcgis/rest/services/3DEPElevation/ImageServer/exportImage";
const TNM_PRODUCTS = "https://tnmaccess.nationalmap.gov/api/v1/products";

export function allowedUrl(u: string): boolean {
  try {
    const x = new URL(u);
    return x.protocol === "https:" && DOWNLOAD_HOSTS.has(x.hostname) && !x.username && !x.password && !x.port;
  } catch {
    return false;
  }
}

/** The area the page asked for, or null when it isn't a sensible one. */
export function validArea(v: unknown): BBox | null {
  if (!v || typeof v !== "object") return null;
  const b = v as Record<string, unknown>;
  const n = (k: string) => (typeof b[k] === "number" && Number.isFinite(b[k]) ? (b[k] as number) : NaN);
  const bb = { west: n("west"), south: n("south"), east: n("east"), north: n("north") };
  if (Object.values(bb).some(Number.isNaN)) return null;
  if (bb.west >= bb.east || bb.south >= bb.north || bb.south < -90 || bb.north > 90 || bb.west < -180 || bb.east > 180) return null;
  if (bb.east - bb.west > MAX_AREA_DEG || bb.north - bb.south > MAX_AREA_DEG) return null;
  return bb;
}

/** FNV-1a of the address, as 16 hex digits: file names for saved copies, never a path from outside. */
export function optionId(url: string): string {
  let h1 = 0x811c9dc5, h2 = 0x01000193;
  for (let i = 0; i < url.length; i++) {
    const c = url.charCodeAt(i);
    h1 = Math.imul(h1 ^ c, 0x01000193) >>> 0;
    h2 = Math.imul(h2 ^ c, 0x811c9dc5) >>> 0;
  }
  return h1.toString(16).padStart(8, "0") + h2.toString(16).padStart(8, "0");
}

const sideM = (b: BBox) => ({
  w: rad(b.east - b.west) * EARTH_R * Math.cos(rad((b.south + b.north) / 2)),
  h: rad(b.north - b.south) * EARTH_R,
});

/** Share of `area` that `file` covers. */
export function coverOf(area: BBox, file: BBox): number {
  const w = Math.max(0, Math.min(area.east, file.east) - Math.max(area.west, file.west));
  const h = Math.max(0, Math.min(area.north, file.north) - Math.max(area.south, file.south));
  return (w * h) / ((area.east - area.west) * (area.north - area.south));
}

/** Pads an area by metres on every side (still clamped to the world). */
export function padArea(b: BBox, m: number): BBox {
  const dLat = deg(m / EARTH_R), dLon = deg(m / (EARTH_R * Math.cos(rad((b.south + b.north) / 2))));
  return { west: Math.max(-180, b.west - dLon), south: Math.max(-90, b.south - dLat), east: Math.min(180, b.east + dLon), north: Math.min(90, b.north + dLat) };
}

const fix = (x: number) => x.toFixed(6);

/** USGS 3DEP ground heights cut to the area, as one float32 GeoTIFF in latitude/longitude. */
export function demOption(area: BBox): AreaOption {
  const s = sideM(area);
  const cell = Math.max(1, Math.ceil(Math.max(s.w, s.h) / MAX_DEM_SIDE));
  const w = Math.max(2, Math.round(s.w / cell)), h = Math.max(2, Math.round(s.h / cell));
  const q = new URLSearchParams({
    bbox: [area.west, area.south, area.east, area.north].map(fix).join(","),
    bboxSR: "4326", imageSR: "4326", size: `${w},${h}`, format: "tiff", pixelType: "F32", noData: "-9999",
    interpolation: "RSP_BilinearInterpolation", f: "image",
  });
  const url = `${DEM_SERVICE}?${q}`;
  return {
    id: optionId(url), kind: "terrain", source: "usgs-dem",
    title: `USGS ground heights, ${cell} m cells`,
    detail: `Bare earth for this area (${w} x ${h} cells). ${cell === 1 ? "1 m where USGS has lidar, coarser (10 m or 30 m) where it doesn't." : "A smaller area gets finer cells."} US only.`,
    url, fileName: `USGS-3DEP-ground-${cell}m-${optionId(url).slice(0, 6)}.tif`,
    bytes: w * h * 4 + 4096, exact: false, box: area, cover: 1, date: null, credit: USGS_CREDIT,
  };
}

export function tnmLidarUrl(area: BBox): string {
  const q = new URLSearchParams({
    datasets: "Lidar Point Cloud (LPC)", bbox: [area.west, area.south, area.east, area.north].map(fix).join(","),
    max: String(MAX_LIDAR_TILES), outputFormat: "JSON",
  });
  return `${TNM_PRODUCTS}?${q}`;
}

/** Lidar tiles from a TNM Access answer: the ones that overlap the area, most of the area first, then newest. */
export function parseTnmLidar(json: unknown, area: BBox): AreaOption[] {
  const items = (json as { items?: unknown })?.items;
  if (!Array.isArray(items)) throw new Error("the lidar list came back in an unexpected form");
  const out: AreaOption[] = [];
  for (const it of items as Array<Record<string, unknown>>) {
    const url = typeof it?.downloadURL === "string" ? it.downloadURL : "";
    if (!allowedUrl(url) || !/\.laz$/i.test(new URL(url).pathname)) continue;
    const bb = it.boundingBox as Record<string, unknown> | undefined;
    const box = bb && ["minX", "minY", "maxX", "maxY"].every((k) => typeof bb[k] === "number")
      ? { west: bb.minX as number, south: bb.minY as number, east: bb.maxX as number, north: bb.maxY as number } : null;
    if (!box) continue;
    const cover = coverOf(area, box);
    if (!(cover > 0)) continue;
    const size = typeof it.sizeInBytes === "number" && it.sizeInBytes > 0 ? it.sizeInBytes : null;
    const date = typeof it.publicationDate === "string" && /^\d{4}-\d\d-\d\d/.test(it.publicationDate) ? it.publicationDate.slice(0, 10) : null;
    const name = decodeURIComponent(new URL(url).pathname.split("/").pop() ?? "lidar.laz").replace(/[^\w.-]+/g, "_");
    const title = typeof it.title === "string" && it.title.trim() ? it.title.trim().slice(0, 120) : name;
    out.push({
      id: optionId(url), kind: "lidar", source: "usgs-lidar", title,
      detail: `USGS lidar point cloud tile (LAZ), covers ${Math.round(cover * 100)}% of this area.${date ? ` Published ${date}.` : ""}`,
      url, fileName: name, bytes: size, exact: size != null, box, cover, date, credit: USGS_CREDIT,
    });
  }
  return out.sort((a, b) => b.cover - a.cover || (b.date ?? "").localeCompare(a.date ?? ""));
}

/** Copernicus GLO-30 tiles (1 x 1 degree) that touch the area; some don't exist (open sea), the size check finds out. */
export function copernicusTiles(area: BBox): Array<{ name: string; url: string; box: BBox }> {
  const out: Array<{ name: string; url: string; box: BBox }> = [];
  for (let lat = Math.floor(area.south); lat < area.north; lat++) {
    for (let lon = Math.floor(area.west); lon < area.east; lon++) {
      const ns = `${lat < 0 ? "S" : "N"}${String(Math.abs(lat)).padStart(2, "0")}`;
      const ew = `${lon < 0 ? "W" : "E"}${String(Math.abs(lon)).padStart(3, "0")}`;
      const name = `Copernicus_DSM_COG_10_${ns}_00_${ew}_00_DEM`;
      out.push({ name, url: `https://copernicus-dem-30m.s3.amazonaws.com/${name}/${name}.tif`, box: { west: lon, south: lat, east: lon + 1, north: lat + 1 } });
    }
  }
  return out.slice(0, MAX_COPERNICUS_TILES);
}

export interface ListResult { options: AreaOption[]; errors: string[] }

/** Everything that can be downloaded for the area. Never throws: what went wrong comes back as plain words. */
export async function listAreaOptions(fetch: FetchLike, kinds: DownloadKind[], area: BBox, userAgent: string, timeoutMs = 30_000): Promise<ListResult> {
  const options: AreaOption[] = [], errors: string[] = [];
  const ask = async (url: string, method: "GET" | "HEAD"): Promise<ResponseLike> => {
    if (!allowedUrl(url)) throw new Error("blocked address");
    const ctl = new AbortController();
    const t = setTimeout(() => ctl.abort(), timeoutMs);
    try { return await fetch(url, { method, signal: ctl.signal, headers: { "User-Agent": userAgent } }); } finally { clearTimeout(t); }
  };
  const why = (e: unknown) => ((e as Error)?.name === "AbortError" ? "no answer in time" : String((e as Error)?.message ?? e));
  if (kinds.includes("terrain")) {
    options.push(demOption(area));
    const found = await Promise.all(copernicusTiles(area).map(async (t) => {
      try {
        const r = await ask(t.url, "HEAD");
        if (!r.ok) return null; // no tile there (sea), or not reachable
        const len = Number(r.headers.get("content-length"));
        const cover = coverOf(area, t.box);
        return {
          id: optionId(t.url), kind: "terrain", source: "copernicus", title: `Copernicus 30 m heights, ${t.name.slice(22, 36).replace(/_00/g, "")}`,
          detail: `Worldwide 30 m heights of the surface (tops of trees and roofs, not bare earth), one 1° tile, covers ${Math.round(cover * 100)}% of this area.`,
          url: t.url, fileName: `${t.name}.tif`, bytes: len > 0 ? len : null, exact: len > 0, box: t.box, cover, date: null, credit: COPERNICUS_CREDIT,
        } satisfies AreaOption;
      } catch (e) {
        errors.push(`Copernicus heights couldn't be checked (${why(e)}).`);
        return null;
      }
    }));
    for (const o of found) if (o) options.push(o);
  }
  if (kinds.includes("lidar")) {
    try {
      const r = await ask(tnmLidarUrl(area), "GET");
      if (!r.ok) throw new Error(`the USGS list answered ${r.status}`);
      const tiles = parseTnmLidar(JSON.parse(new TextDecoder().decode(await r.arrayBuffer())), area);
      if (!tiles.length) errors.push("USGS has no lidar point cloud tiles for this area (outside the US, or not flown yet).");
      options.push(...tiles);
    } catch (e) {
      errors.push(`USGS lidar couldn't be listed (${why(e)}).`);
    }
  }
  return { options, errors: [...new Set(errors)] };
}

/** True when the first bytes look like the kind of file expected (a TIFF, or a LAS/LAZ point cloud). */
export function looksRight(kind: DownloadKind, head: Uint8Array): boolean {
  if (kind === "lidar") return head[0] === 0x4c && head[1] === 0x41 && head[2] === 0x53 && head[3] === 0x46; // "LASF"
  return (head[0] === 0x49 && head[1] === 0x49 && head[2] === 42 && head[3] === 0) || (head[0] === 0x4d && head[1] === 0x4d && head[2] === 0 && head[3] === 42);
}

export interface StreamOptions {
  userAgent: string;
  signal?: AbortSignal;
  maxBytes: number;
  write(chunk: Uint8Array): Promise<void>;
  onProgress?(done: number, total: number | null): void;
}

/** Streams one option's file to write(). Checks the address, the first bytes, the size limit and the size the server
 *  gave. Throws Error with plain words; the caller deletes the partial file. Returns the byte count. */
export async function streamOption(fetch: FetchLike, o: AreaOption, s: StreamOptions): Promise<number> {
  if (!allowedUrl(o.url)) throw new Error("That address isn't one the planner downloads from.");
  const r = await fetch(o.url, { method: "GET", signal: s.signal, headers: { "User-Agent": s.userAgent } });
  if (!r.ok) throw new Error(`The server answered ${r.status}.`);
  const total = Number(r.headers.get("content-length")) || (o.exact ? o.bytes : null);
  if (total != null && total > s.maxBytes) throw new Error(`The file is ${fmtBytes(total)}, more than the ${fmtBytes(s.maxBytes)} this can open.`);
  const reader = r.body?.getReader();
  let done = 0, checked = false;
  const take = async (chunk: Uint8Array) => {
    if (!checked) {
      if (chunk.length < 4) throw new Error("The server sent too little to be a file.");
      if (!looksRight(o.kind, chunk)) throw new Error(o.kind === "lidar" ? "The server didn't send a point cloud (it may be busy; try again later)." : "The server didn't send a GeoTIFF (it may be busy, or has no heights here; try again later).");
      checked = true;
    }
    done += chunk.length;
    if (done > s.maxBytes) throw new Error(`The file is bigger than the ${fmtBytes(s.maxBytes)} this can open.`);
    await s.write(chunk);
    s.onProgress?.(done, total);
  };
  if (reader) {
    for (;;) {
      const { done: end, value } = await reader.read();
      if (end) break;
      if (value?.length) await take(value);
    }
  } else await take(new Uint8Array(await r.arrayBuffer()));
  if (!checked) throw new Error("The server sent an empty file.");
  if (total != null && done !== total) throw new Error(`The download stopped early (${fmtBytes(done)} of ${fmtBytes(total)}).`);
  return done;
}

export function fmtBytes(n: number): string {
  if (n >= 2 ** 30) return `${(n / 2 ** 30).toFixed(1)} GB`;
  if (n >= 2 ** 20) return `${(n / 2 ** 20).toFixed(n >= 100 * 2 ** 20 ? 0 : 1)} MB`;
  return `${Math.max(1, Math.round(n / 1024))} KB`;
}
