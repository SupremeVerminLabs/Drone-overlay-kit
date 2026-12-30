// Lidar wire points near power line crossings (docs/POWER_LINES.md, "Lidar wire hint"): on the pilot's request, reads the
// USGS 3DEP point clouds in small windows around each crossing (the same worker and hosts as the above-obstacles
// fallback) and keeps what the classified wire points (ASPRS 13, 14) say. Nothing here changes the route or counts as
// clear; the pilot may copy the lowest point into the lowest wire, where it stays an estimate that needs a bypass.
import { eptFromJson, wireHint, type EptGridJson, type WireHintResult } from "../core/ept";
import type { CrossingReadout, LidarWireHint } from "../core/powerLines";
import type { Obstacle } from "../core/obstacleTypes";
import type { ElevationFn, LatLon } from "../core/types";

/** Point-cloud window around each crossing, metres. */
export const WIRE_WINDOW_M = 50;

export type WireHintStatus = "idle" | "loading" | "done" | "failed";

const keyOf = (id: string, at: LatLon) => `${id}@${at.lat.toFixed(5)},${at.lon.toFixed(5)}`;

export class WireHints {
  status: WireHintStatus = "idle";
  message = "";
  nodes = 0;
  private results = new Map<string, WireHintResult>();
  private worker: Worker | null = null;
  private gen = 0;

  constructor(private readonly onChange: () => void) {}

  /** What the lidar said at a crossing, or undefined when it hasn't been looked for. */
  result(id: string, at: LatLon): WireHintResult | undefined {
    return this.results.get(keyOf(id, at));
  }

  /** For the readouts and the file: only actual finds. */
  found(id: string, at: LatLon): LidarWireHint | null | undefined {
    const r = this.results.get(keyOf(id, at));
    if (!r) return undefined;
    return r.kind === "found" ? { lowestAglM: r.lowestAglM, highestAglM: r.highestAglM, points: r.points, source: r.source, year: r.year } : null;
  }

  /** Reads the point clouds around these crossings. */
  look(readouts: CrossingReadout[], obstacles: Obstacle[], elev: ElevationFn | null): void {
    if (!readouts.length) return;
    this.worker?.terminate();
    const gen = ++this.gen;
    this.status = "loading";
    this.message = "";
    this.nodes = 0;
    this.onChange();
    const byId = new Map(obstacles.map((o) => [o.id, o]));
    const ground = (p: LatLon) => { if (!elev) return null; const g = elev(p); return g != null && Number.isFinite(g) ? g : null; };
    void (async () => {
      try {
        const { default: EptWorker } = await import("./eptWorker?worker&inline");
        if (gen !== this.gen) return;
        const w: Worker = new EptWorker();
        this.worker = w;
        w.onmessage = (e: MessageEvent<{ nodes?: number; grid?: EptGridJson; failed?: string }>) => {
          if (gen !== this.gen) return;
          if (e.data.nodes != null) { this.nodes = e.data.nodes; return; }
          w.terminate();
          this.worker = null;
          if (!e.data.grid) { this.status = "failed"; this.message = e.data.failed ?? "The lidar point cloud couldn't be read."; this.onChange(); return; }
          const grid = eptFromJson(e.data.grid);
          for (const r of readouts) {
            const ob = byId.get(r.obstacleId);
            if (!ob || ob.geometry.type !== "line") continue;
            this.results.set(keyOf(r.obstacleId, r.at), wireHint(grid, r.at, ob.geometry.pts, r.bubble.halfWidthM, ground));
          }
          this.status = grid.incomplete ? "failed" : "done";
          this.message = grid.incomplete ? grid.error : "";
          this.onChange();
        };
        w.onerror = () => { if (gen === this.gen) { w.terminate(); this.worker = null; this.status = "failed"; this.message = "The lidar reader stopped."; this.onChange(); } };
        w.postMessage({ route: readouts.map((r) => ({ lat: r.at.lat, lon: r.at.lon })), marginM: WIRE_WINDOW_M, wires: true, separate: true });
      } catch (e) {
        if (gen !== this.gen) return;
        this.status = "failed";
        this.message = String((e as Error)?.message ?? e);
        this.onChange();
      }
    })();
  }
}

/**
 * The card's line for one crossing's hint, or null when not looked for. len formats a length in the pilot's units
 * (feet by default). The lowest classified point is only an upper bound on the lowest wire, so the line calls it an
 * estimate: using it to fly under still needs a bypass.
 */
export function wireHintText(r: WireHintResult | undefined, nowYear: number, len: (m: number) => string = (m) => `${Math.round(m * 3.28084)} ft`, treatedAsMeasured = false): { text: string; caution: boolean } | null {
  if (!r) return null;
  if (r.kind === "none") return { text: `Lidar wire points: ${r.reason}`, caution: false };
  const age = r.year != null ? nowYear - r.year : null;
  const when = r.year != null ? `${r.year}, ${age} year${age === 1 ? "" : "s"} old` : "year not given";
  const old = age == null || age > 5;
  return {
    text: `Lidar wire points (${r.source}, ${when}): lowest ${len(r.lowestAglM)}, highest ${len(r.highestAglM)} above the ground, from ${r.points} point${r.points === 1 ? "" : "s"}.`
      + (treatedAsMeasured
        ? " You treat lidar wire points as measured, but lidar often misses thin lower wires, so the real lowest wire can hang lower than this."
        : " An estimate only: lidar often misses thin lower wires, so the real lowest wire can hang lower than this. Flying under on it needs a bypass.")
      + (old ? " The survey is old or undated: wires sag lower in summer heat and lines get rebuilt." : ""),
    caution: old,
  };
}
