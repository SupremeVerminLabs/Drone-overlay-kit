// Ground heights for the plan: downloads AWS Terrain Tiles around the takeoff and route, decodes them, and keeps
// the elevation cache the route builder reads from.
import { ElevationCache, MAX_TILES_PER_PREFETCH, lonLatToTile, terrariumUrl, type TilePixels } from "../core/elevation";
import { bbox } from "../core/geo";
import type { LatLon } from "../core/types";

export type TerrainStatus = "idle" | "loading" | "ready" | "offline" | "partial" | "tooBig";

async function fetchTile(z: number, x: number, y: number): Promise<TilePixels | null> {
  try {
    const res = await fetch(terrariumUrl(z, x, y));
    if (!res.ok) return null;
    const bmp = await createImageBitmap(await res.blob());
    const canvas = new OffscreenCanvas(bmp.width, bmp.height);
    const ctx = canvas.getContext("2d", { willReadFrequently: true });
    if (!ctx) return null;
    ctx.drawImage(bmp, 0, 0);
    const img = ctx.getImageData(0, 0, bmp.width, bmp.height);
    bmp.close();
    return { width: img.width, height: img.height, data: img.data };
  } catch {
    return null;
  }
}

const PAD_M = 150;

/** How many tiles the box around these points needs at the cache's zoom. */
function tileKey(points: LatLon[], zoom: number): { key: string; count: number } | null {
  const bb = bbox(points, PAD_M);
  if (!bb) return null;
  const nw = lonLatToTile(bb.north, bb.west, zoom);
  const se = lonLatToTile(bb.south, bb.east, zoom);
  const x0 = Math.floor(nw.x), x1 = Math.floor(se.x), y0 = Math.floor(nw.y), y1 = Math.floor(se.y);
  return { key: `${x0},${y0},${x1},${y1}`, count: (x1 - x0 + 1) * (y1 - y0 + 1) };
}

export class Terrain {
  readonly cache = new ElevationCache(fetchTile, 14);
  status: TerrainStatus = "idle";
  private lastKey = "";
  private timer: number | undefined;
  private onChange: (loadedNew: boolean) => void;
  /** Bumped by every load; an answer for an older load is ignored (the plan moved on while it was out). */
  private gen = 0;
  /** Tiles a finished load has tried (loaded or failed). A point outside them means the data is out of date for the plan. */
  private tried = new Set<string>();

  constructor(onChange: (loadedNew: boolean) => void) {
    this.onChange = onChange;
  }

  /** Loads ground heights for these points (debounced). Calls onChange(true) once new tiles are in. */
  request(points: LatLon[]): void {
    clearTimeout(this.timer);
    this.timer = window.setTimeout(() => void this.load(points), 400);
  }

  /** True when every point lies in a tile a finished load has tried, i.e. the data isn't waiting on a newer load. */
  isFresh(points: LatLon[]): boolean {
    // Too large to load: nothing newer is coming, so the data isn't "out of date"; the heights report says unavailable.
    if (this.status === "tooBig") return true;
    const z = this.cache.zoom;
    for (const p of points) {
      const t = lonLatToTile(p.lat, p.lon, z);
      if (!this.tried.has(`${Math.floor(t.x)},${Math.floor(t.y)}`)) return false;
    }
    return true;
  }

  private markTried(points: LatLon[]): void {
    const bb = bbox(points, PAD_M);
    if (!bb) return;
    const z = this.cache.zoom;
    const nw = lonLatToTile(bb.north, bb.west, z);
    const se = lonLatToTile(bb.south, bb.east, z);
    const x0 = Math.floor(nw.x), x1 = Math.floor(se.x), y0 = Math.floor(nw.y), y1 = Math.floor(se.y);
    // Only boxes a load could fetch are marked (a huge box would freeze the app counting tiles).
    if ((x1 - x0 + 1) * (y1 - y0 + 1) > MAX_TILES_PER_PREFETCH) return;
    for (let x = x0; x <= x1; x++) for (let y = y0; y <= y1; y++) this.tried.add(`${x},${y}`);
  }

  private async load(points: LatLon[]): Promise<void> {
    const gen = ++this.gen;
    const k = tileKey(points, this.cache.zoom);
    if (!k) { this.setStatus("idle", false); return; }
    if (k.count > MAX_TILES_PER_PREFETCH) { this.lastKey = ""; this.setStatus("tooBig", false); return; }
    if (k.key === this.lastKey && this.status === "ready") return;
    this.lastKey = k.key;
    this.setStatus("loading", false);
    try {
      const r = await this.cache.prefetch(points, PAD_M);
      if (gen !== this.gen) return; // a newer request took over: this answer is out of date
      this.markTried(points);
      if (r.failed > 0) {
        this.lastKey = ""; // try again next time
        this.setStatus(r.loaded > 0 || this.anyKnown(points) ? "partial" : "offline", r.loaded > 0);
      } else {
        this.setStatus("ready", r.loaded > 0);
      }
    } catch {
      if (gen !== this.gen) return;
      this.lastKey = "";
      this.markTried(points);
      this.setStatus("tooBig", false);
    }
  }

  private anyKnown(points: LatLon[]): boolean {
    return points.some((p) => this.cache.has(p));
  }

  private setStatus(s: TerrainStatus, loadedNew: boolean): void {
    this.status = s;
    this.onChange(loadedNew);
  }

  statusText(): string {
    switch (this.status) {
      case "idle": return "Ground heights: waiting for a plan";
      case "loading": return "Ground heights: loading…";
      case "ready": return "Ground heights: ready";
      case "partial": return "Ground heights: some tiles didn't load (offline?)";
      case "offline": return "Ground heights: couldn't load (offline?)";
      case "tooBig": return "Ground heights: area too large for terrain data at once";
    }
  }
}
