// USGS 3DEP lidar "height above ground" from Microsoft's Planetary Computer: finding the lidar collections over an area
// (STAC search) and reading one web-map tile of heights as a NumPy array (the data API, TiTiler).
//
// Collection 3dep-lidar-hag: height above ground from USGS 3DEP lidar, 2 m cells, float32 metres, NaN = no data
// (https://planetarycomputer.microsoft.com/api/stac/v1/collections/3dep-lidar-hag). Each item is one USGS lidar
// project; start/end_datetime say when it was flown.
//
// The Windows side (electron/lidar.ts) runs this with Electron's net.fetch, so requests carry the planner's own name as
// User-Agent and the page never talks to the server itself. This file has no Electron or DOM code: the fetch function is
// passed in, so tests run it with fakes. Nothing here throws; every problem comes back as plain English in `error`.
import { isHeightType, parseNpyTile, poolMax2 } from "./npy";
import type { BBox } from "./geo";

export const LIDAR_COLLECTION = "3dep-lidar-hag";
export const LIDAR_HOSTS: ReadonlySet<string> = new Set(["planetarycomputer.microsoft.com"]);
export const STAC_SEARCH_URL = "https://planetarycomputer.microsoft.com/api/stac/v1/search";
export const LIDAR_TIMEOUT_MS = 20_000;
export const LIDAR_MAX_BYTES = 4 * 1024 * 1024;
export const LIDAR_CONCURRENCY = 6;
/** Largest search box, degrees on a side (about 55 km): a mission is far smaller; this only stops nonsense. */
export const LIDAR_MAX_SPAN_DEG = 0.5;
/** "next" pages followed after the first search answer. */
const MAX_NEXT_PAGES = 3;
/** Tiles are read at these zooms only (the planner uses 17). */
const MIN_Z = 10, MAX_Z = 18;
/** Query parameters that would turn the tile into a coloured picture instead of heights. */
const RENDER_PARAMS = ["rescale", "colormap_name", "colormap", "color_formula", "format", "tile_format", "return_mask", "resampling", "reproject", "resampling_method"];

/** One lidar collection (a USGS project) over the area. */
export interface LidarItem {
  id: string;
  /** USGS project id, e.g. "CA_NoCAL_Wildfires_B5b_2018". */
  usgsId: string | null;
  /** Year the lidar was flown (the end of the collection), or null. */
  year: number | null;
  /** [west, south, east, north]. */
  bbox: [number, number, number, number];
  /** The item's TileJSON link, when it has one on an allowed host. */
  tilejson: string | null;
}

export interface LidarItemsResult { items: LidarItem[]; error?: string }

/** One tile of heights above ground (rows from the top, NaN = no data), or empty (no lidar in this tile), or an error. */
export interface LidarTileResult {
  width?: number;
  height?: number;
  values?: Float32Array;
  empty?: boolean;
  error?: string;
}

export interface ResponseLike {
  ok: boolean;
  status: number;
  headers: { get(name: string): string | null };
  arrayBuffer(): Promise<ArrayBuffer>;
  body?: { getReader(): { read(): Promise<{ done: boolean; value?: Uint8Array }>; cancel(): Promise<void> } } | null;
}
export interface FetchInit { method?: string; headers?: Record<string, string>; body?: string; signal?: AbortSignal }
export type FetchLike = (url: string, init?: FetchInit) => Promise<ResponseLike>;

export interface LidarClientOptions { timeoutMs?: number; maxBytes?: number; concurrency?: number }

// ---------------------------------------------------------------- argument checks (the page's requests)

/** The search box the page asked for, or null when it isn't a sensible area. */
export function validLidarBox(v: unknown): BBox | null {
  if (!v || typeof v !== "object") return null;
  const b = v as Record<string, unknown>;
  const n = (k: string) => (typeof b[k] === "number" && Number.isFinite(b[k]) ? (b[k] as number) : NaN);
  const bb = { west: n("west"), south: n("south"), east: n("east"), north: n("north") };
  if (Object.values(bb).some((x) => Number.isNaN(x))) return null;
  if (bb.west >= bb.east || bb.south >= bb.north || bb.south < -90 || bb.north > 90 || bb.west < -180 || bb.east > 180) return null;
  if (bb.east - bb.west > LIDAR_MAX_SPAN_DEG || bb.north - bb.south > LIDAR_MAX_SPAN_DEG) return null;
  return bb;
}

/** The tile the page asked for, or null. Item ids are plain names (letters, digits, _ - .). */
export function validTileArgs(itemId: unknown, z: unknown, x: unknown, y: unknown): { itemId: string; z: number; x: number; y: number } | null {
  if (typeof itemId !== "string" || !/^[A-Za-z0-9_.-]{1,200}$/.test(itemId)) return null;
  if (typeof z !== "number" || !Number.isInteger(z) || z < MIN_Z || z > MAX_Z) return null;
  const max = 2 ** z;
  if (typeof x !== "number" || !Number.isInteger(x) || x < 0 || x >= max) return null;
  if (typeof y !== "number" || !Number.isInteger(y) || y < 0 || y >= max) return null;
  return { itemId, z, x, y };
}

/** True for an https address on an allowed host. */
export function allowedUrl(url: string): boolean {
  try {
    const u = new URL(url);
    return u.protocol === "https:" && LIDAR_HOSTS.has(u.hostname) && !u.username && !u.password && (u.port === "" || u.port === "443");
  } catch {
    return false;
  }
}

// ---------------------------------------------------------------- answers

const yearOf = (v: unknown): number | null => {
  if (typeof v !== "string") return null;
  const m = /^(\d{4})-/.exec(v);
  const y = m ? Number(m[1]) : NaN;
  return y >= 1990 && y <= 2100 ? y : null;
};

/** One STAC feature as a LidarItem, or null when it lacks an id or a usable bbox. */
export function parseLidarItem(f: unknown): LidarItem | null {
  if (!f || typeof f !== "object") return null;
  const o = f as Record<string, unknown>;
  if (typeof o.id !== "string" || !/^[A-Za-z0-9_.-]{1,200}$/.test(o.id)) return null;
  const bb = o.bbox;
  if (!Array.isArray(bb) || bb.length < 4) return null;
  // A 3-D bbox is [w, s, zmin, e, n, zmax].
  const four = bb.length >= 6 ? [bb[0], bb[1], bb[3], bb[4]] : bb.slice(0, 4);
  if (!four.every((v) => typeof v === "number" && Number.isFinite(v))) return null;
  const [w, s, e, n] = four as number[];
  if (w > e || s > n) return null;
  const p = (o.properties && typeof o.properties === "object" ? o.properties : {}) as Record<string, unknown>;
  const usgs = typeof p["3dep:usgs_id"] === "string" ? (p["3dep:usgs_id"] as string).slice(0, 120) : null;
  const year = yearOf(p.end_datetime) ?? yearOf(p.start_datetime) ?? yearOf(p.datetime);
  const assets = (o.assets && typeof o.assets === "object" ? o.assets : {}) as Record<string, unknown>;
  const tj = assets.tilejson as Record<string, unknown> | undefined;
  const href = tj && typeof tj.href === "string" && allowedUrl(tj.href) ? tj.href : null;
  return { id: o.id, usgsId: usgs, year, bbox: [w, s, e, n], tilejson: href };
}

/** The tile address template from a TileJSON answer, made to send heights (.npy, nearest neighbour, no colouring). */
export function npyTemplate(tilejson: unknown): string | null {
  if (!tilejson || typeof tilejson !== "object") return null;
  const tiles = (tilejson as Record<string, unknown>).tiles;
  if (!Array.isArray(tiles) || typeof tiles[0] !== "string") return null;
  const raw = tiles[0];
  if (!/\{z\}/.test(raw) || !/\{x\}/.test(raw) || !/\{y\}/.test(raw)) return null;
  // URL() would escape the braces; work on the text and check the host with a filled-in copy.
  const q = raw.indexOf("?");
  let path = q >= 0 ? raw.slice(0, q) : raw;
  const query = q >= 0 ? raw.slice(q + 1) : "";
  if (!allowedUrl(path.replace("{z}", "0").replace("{x}", "0").replace("{y}", "0"))) return null;
  if (!/\.npy$/.test(path)) {
    path = path.replace(/\.(png|jpe?g|webp|tif|tiff|jp2|pngraw|npy)$/i, "");
    path = /@\dx$/.test(path) ? `${path}.npy` : `${path}@1x.npy`;
  }
  const keep = query.split("&").filter((kv) => kv && !RENDER_PARAMS.includes(decodeURIComponent(kv.split("=")[0])));
  keep.push("resampling=nearest");
  return `${path}?${keep.join("&")}`;
}

/** The data API's own tile address for an item (used when the item's TileJSON route fails). */
export function fallbackTileUrl(itemId: string, z: number, x: number, y: number): string {
  return `https://planetarycomputer.microsoft.com/api/data/v1/item/tiles/WebMercatorQuad/${z}/${x}/${y}@1x.npy`
    + `?collection=${LIDAR_COLLECTION}&item=${encodeURIComponent(itemId)}&assets=data&resampling=nearest`;
}

const fill = (tpl: string, z: number, x: number, y: number) => tpl.replace("{z}", String(z)).replace("{x}", String(x)).replace("{y}", String(y));

class HttpError extends Error {
  constructor(readonly status: number) { super(`HTTP ${status}`); }
}

/** Plain words for a failed request. */
export function lidarErrorText(e: unknown): string {
  const m = e instanceof Error ? e.message : String(e);
  if (e instanceof HttpError) return `the lidar server answered with an error (HTTP ${e.status})`;
  if (/abort|timed? ?out/i.test(m)) return "the lidar server didn't answer in time";
  if (/too large/i.test(m)) return "the lidar answer was larger than expected, so it wasn't used";
  if (/not allowed/i.test(m)) return "the lidar answer pointed somewhere the planner doesn't fetch from";
  if (/JSON|Unexpected token|NumPy|read/i.test(m)) return "the lidar server sent an answer the planner couldn't read";
  return "the lidar server couldn't be reached (offline?)";
}

// ---------------------------------------------------------------- the client

/** Reads and caches lidar for the planner. One per app; safe to call from many requests at once. */
export class LidarClient {
  private readonly timeoutMs: number;
  private readonly maxBytes: number;
  private readonly concurrency: number;
  private active = 0;
  private queue: Array<() => void> = [];
  /** Item id → its TileJSON link (from searches). */
  private tilejson = new Map<string, string>();
  /** Item id → its .npy tile template, or null when its TileJSON couldn't be used (then the fallback address is used). */
  private templates = new Map<string, Promise<string | null>>();

  constructor(private readonly fetchFn: FetchLike, private readonly userAgent: string, o: LidarClientOptions = {}) {
    this.timeoutMs = o.timeoutMs ?? LIDAR_TIMEOUT_MS;
    this.maxBytes = o.maxBytes ?? LIDAR_MAX_BYTES;
    this.concurrency = Math.max(1, o.concurrency ?? LIDAR_CONCURRENCY);
  }

  private async slot<T>(fn: () => Promise<T>): Promise<T> {
    if (this.active >= this.concurrency) await new Promise<void>((r) => this.queue.push(r));
    this.active++;
    try {
      return await fn();
    } finally {
      this.active--;
      this.queue.shift()?.();
    }
  }

  /** One request with the timeout, size cap and host allow-list. Resolves to the body bytes and status. */
  private request(url: string, init: FetchInit = {}): Promise<{ status: number; bytes: Uint8Array }> {
    return this.slot(async () => {
      if (!allowedUrl(url)) throw new Error("address not allowed");
      const ctl = new AbortController();
      const timer = setTimeout(() => ctl.abort(), this.timeoutMs);
      try {
        const res = await this.fetchFn(url, {
          ...init,
          signal: ctl.signal,
          headers: { "User-Agent": this.userAgent, ...(init.headers ?? {}) },
        });
        if (res.status === 204 || res.status === 404) return { status: res.status, bytes: new Uint8Array(0) };
        if (!res.ok) throw new HttpError(res.status);
        const len = Number(res.headers.get("content-length") ?? "");
        if (Number.isFinite(len) && len > this.maxBytes) throw new Error("answer too large");
        return { status: res.status, bytes: await this.readCapped(res) };
      } finally {
        clearTimeout(timer);
      }
    });
  }

  private async readCapped(res: ResponseLike): Promise<Uint8Array> {
    const reader = res.body?.getReader?.();
    if (!reader) {
      const buf = new Uint8Array(await res.arrayBuffer());
      if (buf.length > this.maxBytes) throw new Error("answer too large");
      return buf;
    }
    const parts: Uint8Array[] = [];
    let total = 0;
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      if (!value) continue;
      total += value.length;
      if (total > this.maxBytes) { await reader.cancel().catch(() => {}); throw new Error("answer too large"); }
      parts.push(value);
    }
    const out = new Uint8Array(total);
    let o = 0;
    for (const p of parts) { out.set(p, o); o += p.length; }
    return out;
  }

  private async json(url: string, init?: FetchInit): Promise<unknown> {
    const r = await this.request(url, init);
    if (r.status === 404 || r.status === 204) throw new HttpError(r.status);
    return JSON.parse(new TextDecoder().decode(r.bytes));
  }

  /** Lidar collections whose box overlaps this area. Never throws. */
  async items(bbox: unknown): Promise<LidarItemsResult> {
    const bb = validLidarBox(bbox);
    if (!bb) return { items: [], error: "That area is too big or not valid for lidar. Make the mission smaller." };
    const items = new Map<string, LidarItem>();
    try {
      let next: { url: string; init: FetchInit } | null = {
        url: STAC_SEARCH_URL,
        init: { method: "POST", headers: { "Content-Type": "application/json", Accept: "application/geo+json" }, body: JSON.stringify({ collections: [LIDAR_COLLECTION], bbox: [bb.west, bb.south, bb.east, bb.north], limit: 100 }) },
      };
      for (let page = 0; next && page <= MAX_NEXT_PAGES; page++) {
        const j = await this.json(next.url, next.init) as Record<string, unknown>;
        const feats = Array.isArray(j?.features) ? j.features : [];
        for (const f of feats) {
          const it = parseLidarItem(f);
          if (it && !items.has(it.id)) items.set(it.id, it);
        }
        next = nextPage(j, next.init.body);
      }
    } catch (e) {
      // Whatever was found before a later page failed is still real lidar, but the list may be short: say so.
      return { items: [...items.values()], error: `USGS lidar couldn't be listed: ${lidarErrorText(e)}.` };
    }
    for (const it of items.values()) if (it.tilejson) this.tilejson.set(it.id, it.tilejson);
    return { items: [...items.values()] };
  }

  private template(itemId: string): Promise<string | null> {
    let p = this.templates.get(itemId);
    if (!p) {
      const href = this.tilejson.get(itemId);
      p = href
        ? this.json(`${href}${href.includes("?") ? "&" : "?"}tile_format=npy`).then(npyTemplate).catch(() => null)
        : Promise.resolve(null);
      this.templates.set(itemId, p);
    }
    return p;
  }

  /** One tile of heights above ground for an item. A tile with no lidar is { empty: true }, not an error. Never throws. */
  async tile(itemId: unknown, z: unknown, x: unknown, y: unknown): Promise<LidarTileResult> {
    const a = validTileArgs(itemId, z, x, y);
    if (!a) return { error: "That lidar tile request isn't valid." };
    const urls: string[] = [];
    const tpl = await this.template(a.itemId);
    if (tpl) urls.push(fill(tpl, a.z, a.x, a.y));
    urls.push(fallbackTileUrl(a.itemId, a.z, a.x, a.y));
    let lastError: unknown = null;
    for (const url of urls) {
      try {
        const r = await this.request(url, { headers: { Accept: "application/x-binary, application/octet-stream, */*" } });
        if (r.status === 404 || r.status === 204 || r.bytes.length === 0) { lastError = null; continue; } // try the other address, then "no data"
        const t = parseNpyTile(r.bytes);
        if (!isHeightType(t.descr)) throw new Error(`read: answer was a picture (${t.descr}), not heights`);
        if (!t.values.some((v) => Number.isFinite(v))) return { empty: true };
        // Half size, keeping the highest value of each 2x2 block (never lowers a height; a block with a gap is a gap).
        const p = poolMax2(t.values, t.width, t.height);
        return { width: p.width, height: p.height, values: p.values };
      } catch (e) {
        lastError = e;
      }
    }
    return lastError ? { error: `A lidar tile couldn't be loaded: ${lidarErrorText(lastError)}.` } : { empty: true };
  }
}

/** The STAC answer's "next" link as a request, or null. Only allowed hosts are followed. */
function nextPage(j: Record<string, unknown>, prevBody?: string): { url: string; init: FetchInit } | null {
  const links = Array.isArray(j?.links) ? j.links : [];
  const l = links.find((x) => x && typeof x === "object" && (x as Record<string, unknown>).rel === "next") as Record<string, unknown> | undefined;
  if (!l || typeof l.href !== "string" || !allowedUrl(l.href)) return null;
  if (String(l.method ?? "GET").toUpperCase() === "POST") {
    let prev: Record<string, unknown> = {};
    try { prev = prevBody ? JSON.parse(prevBody) as Record<string, unknown> : {}; } catch { prev = {}; }
    // STAC "merge": the link's body adds to (and overrides) the previous request's body.
    const body = l.body && typeof l.body === "object" ? JSON.stringify(l.merge === true ? { ...prev, ...(l.body as object) } : l.body) : undefined;
    if (!body) return null;
    return { url: l.href, init: { method: "POST", headers: { "Content-Type": "application/json", Accept: "application/geo+json" }, body } };
  }
  return { url: l.href, init: { method: "GET", headers: { Accept: "application/geo+json" } } };
}
