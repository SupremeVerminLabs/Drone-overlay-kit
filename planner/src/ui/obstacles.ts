// Loads known obstacles around the plan: OpenStreetMap (power lines, towers, tall buildings) from the page, and the
// FAA Digital Obstacle File through the Windows side (the FAA site doesn't allow the page to fetch it directly).
import { OVERPASS_URL, overpassQuery, parseOverpass } from "../core/osmObstacles";
import type { Obstacle } from "../core/obstacleTypes";
import { summarizeObstacles } from "../core/obstacles";
import { bbox, type BBox } from "../core/geo";
import type { LatLon } from "../core/types";

const PAD_M = 600;
const SNAP = 0.01;
const MAX_SPAN_DEG = 0.25;
/** A partial load (one source failed) is tried again on a later change, but no sooner than this. */
const PARTIAL_RETRY_MS = 60_000;

export type ObstacleStatus = "off" | "idle" | "loading" | "ready" | "partial" | "failed" | "tooBig";

function snap(bb: BBox): BBox {
  return {
    west: Math.floor(bb.west / SNAP) * SNAP,
    south: Math.floor(bb.south / SNAP) * SNAP,
    east: Math.ceil(bb.east / SNAP) * SNAP,
    north: Math.ceil(bb.north / SNAP) * SNAP,
  };
}

async function loadOsm(bb: BBox): Promise<Obstacle[]> {
  // In the Windows app the request goes out from the Windows side with the app's own name (see electron/overpass.ts).
  if (window.planner?.osmObstacles) {
    const r = await window.planner.osmObstacles(bb);
    if (r.error || r.json === undefined) throw new Error(r.error ?? "No answer from OpenStreetMap.");
    return parseOverpass(r.json);
  }
  const res = await fetch(OVERPASS_URL, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: `data=${encodeURIComponent(overpassQuery(bb))}`,
  });
  if (!res.ok) throw new Error(`OpenStreetMap answered ${res.status}`);
  return parseOverpass(await res.json());
}

export class Obstacles {
  enabled = true;
  status: ObstacleStatus = "idle";
  obstacles: Obstacle[] = [];
  private osmNote = "";
  private faaNote = "";
  private cache = new Map<string, { obstacles: Obstacle[]; osmNote: string; faaNote: string; status: ObstacleStatus }>();
  private currentKey = "";
  private timer: number | undefined;
  private partialAt = 0;
  /** Which sources failed in the last load: "OpenStreetMap" and/or "FAA". */
  missing: string[] = [];

  constructor(private readonly onChange: () => void) {}

  setEnabled(on: boolean, points: LatLon[]): void {
    this.enabled = on;
    if (!on) { this.obstacles = []; this.status = "off"; this.currentKey = ""; this.onChange(); return; }
    this.status = "idle";
    this.request(points, true);
  }

  request(points: LatLon[], now = false): void {
    if (!this.enabled) return;
    clearTimeout(this.timer);
    this.timer = window.setTimeout(() => void this.load(points), now ? 0 : 1200);
  }

  private async load(points: LatLon[]): Promise<void> {
    const raw = bbox(points, PAD_M);
    if (!raw) { this.obstacles = []; this.status = "idle"; this.currentKey = ""; this.onChange(); return; }
    const bb = snap(raw);
    if (bb.east - bb.west > MAX_SPAN_DEG || bb.north - bb.south > MAX_SPAN_DEG) {
      this.obstacles = []; this.status = "tooBig"; this.currentKey = ""; this.onChange(); return;
    }
    const key = [bb.west, bb.south, bb.east, bb.north].map((v) => v.toFixed(2)).join(",");
    if (key === this.currentKey && this.status === "ready") return;
    if (key === this.currentKey && this.status === "partial" && Date.now() - this.partialAt < PARTIAL_RETRY_MS) return;
    this.currentKey = key;
    const hit = this.cache.get(key);
    if (hit) { Object.assign(this, { obstacles: hit.obstacles, osmNote: hit.osmNote, faaNote: hit.faaNote, status: hit.status, missing: [] }); this.onChange(); return; }
    this.status = "loading";
    this.onChange();

    const [osm, faa] = await Promise.allSettled([
      loadOsm(bb),
      window.planner?.faaObstacles ? window.planner.faaObstacles(bb) : Promise.reject(new Error("FAA obstacles load only in the Windows app.")),
    ]);
    if (key !== this.currentKey) return;
    const list: Obstacle[] = [];
    const missing: string[] = [];
    let ok = 0;
    if (osm.status === "fulfilled") { list.push(...osm.value); this.osmNote = ""; ok++; }
    else missing.push("OpenStreetMap");
    if (osm.status !== "fulfilled") this.osmNote = (osm.reason as Error)?.message && /busy|OpenStreetMap/.test((osm.reason as Error).message) ? (osm.reason as Error).message : "OpenStreetMap obstacles couldn't be loaded (offline?).";
    if (faa.status === "fulfilled" && !faa.value.error) {
      list.push(...faa.value.obstacles);
      ok++;
      const age = faa.value.ageDays;
      this.faaNote = faa.value.note ?? (age != null && age >= 1 ? `FAA obstacle file is ${Math.round(age)} day${Math.round(age) === 1 ? "" : "s"} old.` : "");
    } else {
      missing.push("FAA");
      this.faaNote = faa.status === "fulfilled" ? (faa.value.error ?? "") : (faa.reason as Error).message;
    }
    this.obstacles = list;
    this.missing = missing;
    this.status = ok === 2 ? "ready" : ok === 1 ? "partial" : "failed";
    // Only a full load is cached. A partial one is shown, warned about and tried again after a minute.
    if (this.status === "ready") this.cache.set(key, { obstacles: list, osmNote: this.osmNote, faaNote: this.faaNote, status: this.status });
    else if (this.status === "partial") this.partialAt = Date.now();
    else this.currentKey = ""; // try again on the next change
    this.onChange();
  }

  statusText(): string {
    switch (this.status) {
      case "off": return "Obstacle layer is off: power lines, towers and buildings are not checked.";
      case "idle": return "";
      case "loading": return "Loading known obstacles (FAA and OpenStreetMap)…";
      case "tooBig": return "The plan covers too much ground to load obstacles at once: they are not checked. Make the mission smaller.";
      case "failed": return `Known obstacles couldn't be loaded, so power lines, towers and buildings are not checked. ${[this.osmNote, this.faaNote].filter(Boolean).join(" ")}`.trim();
      default: {
        const s = summarizeObstacles(this.obstacles);
        return [s.text ?? `${this.obstacles.length} known obstacles nearby.`, this.osmNote, this.faaNote].filter(Boolean).join(" ");
      }
    }
  }
}
