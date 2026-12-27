// Obstacle heights for the above-obstacles mode: asks the Windows side for the USGS 3DEP lidar collections over the plan
// and every zoom-17 tile of height above ground under it, and keeps them in a SurfaceModel the route builder reads.
// Like ui/terrain.ts: debounced, a generation counter so a slow answer can't overwrite newer data, and isFresh() to tell
// "out of date" from "no data". Loads only while the plan's heights are measured above obstacles.
import type { LatLon } from "../core/types";
import { SURFACE_ZOOM, SurfaceModel } from "../core/surface";
import {
  MAX_SURFACE_FETCHES, MAX_SURFACE_TILES_KEPT, lidarLabel, lidarSourceId, planSurfaceFetches, surfaceBox, tileRange,
} from "../core/surfaceLoad";
import type { LidarTileResult } from "../core/lidar";

/** idle: not loading (ground mode or no plan). none: the lookup worked and no USGS lidar covers the area. */
export type SurfaceStatus = "idle" | "loading" | "ready" | "partial" | "none" | "offline" | "tooBig";

const PARALLEL = 6;

export class SurfaceLoader {
  model = new SurfaceModel(SURFACE_ZOOM);
  status: SurfaceStatus = "idle";
  /** Plain words about the last problem (offline, a server error), or "". */
  message = "";
  /** Tiles whose lidar didn't load in the last load (they stay unknown). */
  failedTiles = 0;
  private timer: number | undefined;
  private gen = 0;
  private lastKey = "";
  /** "itemId x/y" already in the model, or known to be empty. */
  private have = new Set<string>();
  /** Tiles a finished load has looked up ("x/y"), loaded or not, so "not loaded yet" differs from "no lidar". */
  private tried = new Set<string>();

  constructor(private readonly onChange: (loadedNew: boolean) => void) {}

  /** Loads lidar for these points padded by the buffer (debounced). Does nothing (status idle) when not enabled. */
  request(points: LatLon[], bufferM: number | undefined, enabled: boolean): void {
    clearTimeout(this.timer);
    if (!enabled) {
      this.gen++; // drop any answer still out
      if (this.status !== "idle") { this.lastKey = ""; this.setStatus("idle", false); }
      return;
    }
    this.timer = window.setTimeout(() => void this.load(points, bufferM), 600);
  }

  /** True when every tile under these points (padded by the buffer) has been looked up by a finished load. */
  isFresh(points: LatLon[], bufferM: number | undefined): boolean {
    if (this.status === "tooBig" || this.status === "idle") return true; // nothing newer is coming
    const bb = surfaceBox(points, bufferM);
    if (!bb) return true;
    const r = tileRange(bb);
    if (r.count > MAX_SURFACE_FETCHES) return true;
    for (let x = r.x0; x <= r.x1; x++) for (let y = r.y0; y <= r.y1; y++) if (!this.tried.has(`${x}/${y}`)) return false;
    return true;
  }

  private async load(points: LatLon[], bufferM: number | undefined): Promise<void> {
    const gen = ++this.gen;
    const bb = surfaceBox(points, bufferM);
    if (!bb) { this.setStatus("idle", false); return; }
    const range = tileRange(bb);
    if (range.count > MAX_SURFACE_FETCHES) {
      this.lastKey = "";
      this.message = `The plan covers ${range.count.toLocaleString("en-US")} lidar tiles; at most ${MAX_SURFACE_FETCHES} load at once.`;
      this.setStatus("tooBig", false);
      return;
    }
    const key = `${range.x0},${range.y0},${range.x1},${range.y1}`;
    if (key === this.lastKey && (this.status === "ready" || this.status === "none")) return;
    const api = window.planner;
    if (!api?.lidarItems || !api.lidarTile) {
      this.message = "Lidar loads only in the Windows app.";
      this.setStatus("offline", false);
      return;
    }
    this.setStatus("loading", false);
    const found = await api.lidarItems(bb);
    if (gen !== this.gen) return;
    if (found.error && !found.items.length) {
      this.lastKey = "";
      this.message = found.error;
      this.setStatus("offline", false);
      return;
    }
    // Memory: past the cap, start a fresh model (the next loads fill in what the plan needs).
    if (this.model.tileCount > MAX_SURFACE_TILES_KEPT) {
      this.model = new SurfaceModel(SURFACE_ZOOM);
      this.have.clear();
      this.tried.clear();
    }
    for (const it of found.items) this.model.addSource({ id: lidarSourceId(it.id), kind: "lidar", label: lidarLabel(it), year: it.year });
    const plan = planSurfaceFetches(range, found.items, this.have);
    if (plan.tooBig) {
      this.lastKey = "";
      this.message = `The plan needs over ${MAX_SURFACE_FETCHES} lidar tiles (several lidar collections overlap here).`;
      this.setStatus("tooBig", false);
      return;
    }

    // Download, PARALLEL at a time. A tile is only added once every collection covering it answered, so a tile never
    // reads lower than it is because a taller, newer collection failed to load.
    const results = new Map<string, Array<{ itemId: string; tile: LidarTileResult }>>();
    let next = 0, failed = 0, loaded = 0;
    const worker = async () => {
      while (next < plan.fetches.length) {
        const f = plan.fetches[next++];
        const tile = await api.lidarTile!(f.itemId, SURFACE_ZOOM, f.x, f.y).catch((e: unknown): LidarTileResult => ({ error: String((e as Error)?.message ?? e) }));
        if (gen !== this.gen) return;
        const k = `${f.x}/${f.y}`;
        const list = results.get(k) ?? [];
        list.push({ itemId: f.itemId, tile });
        results.set(k, list);
      }
    };
    await Promise.all(Array.from({ length: Math.min(PARALLEL, plan.fetches.length) }, worker));
    if (gen !== this.gen) return;
    const failedTiles = new Set<string>();
    for (const [k, list] of results) {
      if (list.some((r) => r.tile.error)) {
        failedTiles.add(k);
        const e = list.find((r) => r.tile.error)?.tile.error;
        if (e) this.message = e;
        continue;
      }
      const [x, y] = k.split("/").map(Number);
      for (const r of list) {
        const t = r.tile;
        if (t.values && t.width && t.height) {
          if (this.model.addTile({ z: SURFACE_ZOOM, x, y, width: t.width, height: t.height, values: t.values, sourceId: lidarSourceId(r.itemId) })) loaded++;
        }
        this.have.add(`${r.itemId} ${k}`);
      }
    }
    failed = failedTiles.size;
    // Every tile under the box was looked up (with or without lidar): mark it, so its points read "unknown", not "loading".
    for (let x = range.x0; x <= range.x1; x++) for (let y = range.y0; y <= range.y1; y++) {
      this.tried.add(`${x}/${y}`);
      this.model.markTried(x, y);
    }
    this.failedTiles = failed;
    this.lastKey = failed || found.error ? "" : key;
    if (failed || found.error) {
      if (found.error && !failed) this.message = found.error;
      this.setStatus("partial", loaded > 0);
    } else {
      this.message = "";
      this.setStatus(found.items.length ? "ready" : "none", loaded > 0);
    }
  }

  private setStatus(s: SurfaceStatus, loadedNew: boolean): void {
    this.status = s;
    this.onChange(loadedNew);
  }

  /** Short status for the side panel. */
  statusText(): string {
    switch (this.status) {
      case "idle": return "Obstacle heights: off (heights measured from the ground)";
      case "loading": return "Obstacle heights: loading USGS lidar…";
      case "ready": return `Obstacle heights: USGS lidar loaded (${this.model.tileCount.toLocaleString("en-US")} tiles)`;
      case "partial": return `Obstacle heights: ${this.failedTiles ? `${this.failedTiles} lidar tile${this.failedTiles === 1 ? "" : "s"} didn't load` : "the lidar list may be incomplete"} (offline?)`;
      case "none": return "Obstacle heights: no USGS lidar covers this area";
      case "offline": return `Obstacle heights: couldn't load lidar${this.message ? ` (${this.message.replace(/\.$/, "")})` : ""}`;
      case "tooBig": return "Obstacle heights: the plan is too large to load lidar at once; split the mission";
    }
  }
}
