/// <reference types="vite/client" />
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
import { eptFromJson, type EptGridJson } from "../core/ept";
import { surfacePadM } from "../core/surfaceLoad";
import type { Canopy } from "../flight3d/trees";

/** The point-cloud fallback (core/ept.ts): only runs when the height-above-ground tiles leave tiles uncovered or fail. */
export type EptStatus = "idle" | "loading" | "ready" | "failed" | "none";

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
  eptStatus: EptStatus = "idle";
  eptMessage = "";
  eptNodes = 0;
  private eptWorker: Worker | null = null;
  private eptKey = "";
  /** With opts.canopy: the point cloud's canopy height model and treetops for the last complete read, else null. */
  canopy: Canopy | null = null;
  /** The point-cloud surveys behind `canopy` (canopy.tops[].src indexes into it). */
  canopySources: import("../core/ept").EptSource[] = [];

  /** opts.canopy: always read the point clouds too (not only for gaps), keeping their canopy model (3D view trees). */
  constructor(private readonly onChange: (loadedNew: boolean) => void, private readonly opts: { canopy?: boolean } = {}) {}

  /**
   * Loads lidar for these points padded by the buffer (debounced). Does nothing (status idle) when not enabled.
   * eptPoints: the corridor to read the point clouds along instead of points (one read has a size limit).
   */
  request(points: LatLon[], bufferM: number | undefined, enabled: boolean, eptPoints: LatLon[] = points): void {
    clearTimeout(this.timer);
    if (!enabled) {
      this.gen++; // drop any answer still out
      this.stopEpt();
      if (this.status !== "idle") { this.lastKey = ""; this.setStatus("idle", false); }
      return;
    }
    this.timer = window.setTimeout(() => void this.load(points, bufferM, eptPoints), 600);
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

  private async load(points: LatLon[], bufferM: number | undefined, eptPoints: LatLon[]): Promise<void> {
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
      if (this.opts.canopy) this.startEpt(eptPoints, bufferM, gen);
      return;
    }
    this.setStatus("loading", false);
    const found = await api.lidarItems(bb);
    if (gen !== this.gen) return;
    if (found.error && !found.items.length) {
      this.lastKey = "";
      this.message = found.error;
      // Looked up (and failed): the points read "unknown" until the point-cloud fallback fills them.
      for (let x = range.x0; x <= range.x1; x++) for (let y = range.y0; y <= range.y1; y++) { this.tried.add(`${x}/${y}`); this.model.markTried(x, y); }
      this.setStatus("offline", false);
      this.startEpt(eptPoints, bufferM, gen);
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
    // Gaps (tiles no collection covers, failed tiles, or no collection at all): try the point clouds for the corridor.
    const uncovered = [...plan.perTile.values()].some((ids) => ids.length === 0);
    if (failed || found.error || uncovered || this.opts.canopy) this.startEpt(eptPoints, bufferM, gen);
  }

  /** Starts the point-cloud worker for this corridor (once per corridor). Its grid joins the model when complete. */
  private startEpt(points: LatLon[], bufferM: number | undefined, gen: number): void {
    const key = points.map((p) => `${p.lat.toFixed(6)},${p.lon.toFixed(6)}`).join("/") + `|${bufferM ?? ""}`;
    if (key === this.eptKey && (this.eptStatus === "loading" || this.eptStatus === "ready" || this.eptStatus === "none")) return;
    this.stopEpt();
    this.eptKey = key;
    this.eptStatus = "loading";
    this.eptNodes = 0;
    this.eptMessage = "";
    void (async () => {
      try {
        const { default: EptWorker } = await import("./eptWorker?worker&inline");
        if (gen !== this.gen) return;
        const w: Worker = new EptWorker();
        this.eptWorker = w;
        w.onmessage = (e: MessageEvent<{ nodes?: number; grid?: EptGridJson; canopy?: Canopy; failed?: string }>) => {
          if (gen !== this.gen || w !== this.eptWorker) return;
          if (e.data.nodes != null) { this.eptNodes = e.data.nodes; return; }
          w.terminate();
          this.eptWorker = null;
          if (e.data.grid) {
            const grid = eptFromJson(e.data.grid);
            if (grid.incomplete) { this.eptStatus = "failed"; this.eptMessage = grid.error; this.model.setEpt(null); }
            else if (!grid.cells.size) { this.eptStatus = "none"; this.model.setEpt(null); }
            else { this.model.setEpt(grid); this.eptStatus = "ready"; }
            // A canopy from an incomplete read could miss a treetop, so it's only kept from a complete one.
            this.canopy = this.eptStatus === "ready" ? e.data.canopy ?? null : null;
            this.canopySources = this.canopy ? grid.sources : [];
          } else { this.eptStatus = "failed"; this.eptMessage = e.data.failed ?? ""; }
          this.onChange(this.eptStatus === "ready");
        };
        w.onerror = () => { if (w === this.eptWorker) { this.stopEpt(); this.eptStatus = "failed"; this.onChange(false); } };
        w.postMessage({ route: points.map(({ lat, lon }) => ({ lat, lon })), marginM: surfacePadM(bufferM), canopy: !!this.opts.canopy });
      } catch (e) {
        this.eptStatus = "failed";
        this.eptMessage = String((e as Error)?.message ?? e);
        this.onChange(false);
      }
    })();
  }

  private stopEpt(): void {
    this.eptWorker?.terminate();
    this.eptWorker = null;
    if (this.eptStatus === "loading") this.eptStatus = "idle";
    this.eptKey = "";
  }

  /** One line about the point-cloud fallback, or "" when it hasn't run. */
  eptText(): string {
    switch (this.eptStatus) {
      case "idle": return "";
      case "loading": return `Filling gaps from USGS lidar point clouds… ${this.eptNodes} tiles read`;
      case "ready": return "Gaps filled from USGS lidar point clouds where they exist";
      case "none": return "No USGS lidar point clouds cover the gaps either";
      case "failed": return `The lidar point clouds didn't load completely, so they weren't used${this.eptMessage ? ` (${this.eptMessage.replace(/\.$/, "")})` : ""}`;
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
