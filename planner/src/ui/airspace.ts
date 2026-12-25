// FAA airspace around the plan (LAANC grid and national security restrictions), loaded at runtime on the user's PC.
import { FAA_FACILITY_MAP_URL, FAA_SECURITY_URL, airspaceQueryUrl, parseFacilityMap, parseSecurity, type Zone } from "../core/airspace";
import { bbox, type BBox } from "../core/geo";
import type { LatLon } from "../core/types";

export type AirspaceStatus = "off" | "idle" | "loading" | "ready" | "failed";

const PAD_M = 3000;
/** Boxes are snapped outward to this grid (degrees) so small edits reuse the cached answer. */
const SNAP = 0.05;

function snapBox(bb: BBox): BBox {
  return {
    west: Math.floor(bb.west / SNAP) * SNAP,
    south: Math.floor(bb.south / SNAP) * SNAP,
    east: Math.ceil(bb.east / SNAP) * SNAP,
    north: Math.ceil(bb.north / SNAP) * SNAP,
  };
}

async function getJson(url: string): Promise<unknown> {
  const res = await fetch(url);
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return res.json();
}

const MAX_PAGES = 5;

/** True when ArcGIS says it held back features (more than one answer holds). */
function truncated(j: unknown): boolean {
  if (!j || typeof j !== "object") return false;
  const o = j as { exceededTransferLimit?: unknown; properties?: { exceededTransferLimit?: unknown } };
  return o.exceededTransferLimit === true || o.properties?.exceededTransferLimit === true;
}

/** Every feature in the box, a page at a time (ArcGIS returns at most 2000 per answer). */
async function getAll(base: string, bb: BBox): Promise<{ features: unknown[]; partial: boolean }> {
  const features: unknown[] = [];
  for (let page = 0; page < MAX_PAGES; page++) {
    const j = await getJson(`${airspaceQueryUrl(base, bb)}&resultOffset=${features.length}`);
    const list = j && typeof j === "object" && Array.isArray((j as { features?: unknown[] }).features) ? (j as { features: unknown[] }).features : [];
    features.push(...list);
    if (!truncated(j) || list.length === 0) return { features, partial: false };
  }
  return { features, partial: true };
}

export class Airspace {
  enabled = true;
  status: AirspaceStatus = "idle";
  zones: Zone[] = [];
  /** True when the FAA had more areas than were fetched, so some may be missing. */
  partial = false;
  private cache = new Map<string, Zone[]>();
  private currentKey = "";
  private timer: number | undefined;

  constructor(private readonly onChange: () => void) {}

  setEnabled(on: boolean, points: LatLon[]): void {
    this.enabled = on;
    if (!on) { this.zones = []; this.status = "off"; this.currentKey = ""; this.onChange(); return; }
    this.status = "idle";
    this.request(points, true);
  }

  request(points: LatLon[], now = false): void {
    if (!this.enabled) return;
    clearTimeout(this.timer);
    this.timer = window.setTimeout(() => void this.load(points), now ? 0 : 800);
  }

  private async load(points: LatLon[]): Promise<void> {
    const raw = bbox(points, PAD_M);
    if (!raw) { this.zones = []; this.status = "idle"; this.currentKey = ""; this.onChange(); return; }
    const bb = snapBox(raw);
    const key = [bb.west, bb.south, bb.east, bb.north].map((v) => v.toFixed(2)).join(",");
    if (key === this.currentKey && this.status === "ready") return;
    this.currentKey = key;
    const hit = this.cache.get(key);
    if (hit) { this.zones = hit; this.status = "ready"; this.onChange(); return; }
    this.status = "loading";
    this.onChange();
    try {
      const [fac, sec] = await Promise.all([getAll(FAA_FACILITY_MAP_URL, bb), getAll(FAA_SECURITY_URL, bb)]);
      const zones = [
        ...parseFacilityMap({ type: "FeatureCollection", features: fac.features }),
        ...parseSecurity({ type: "FeatureCollection", features: sec.features }),
      ];
      this.partial = fac.partial || sec.partial;
      this.cache.set(key, zones);
      if (key !== this.currentKey || !this.enabled) return;
      this.zones = zones;
      this.status = "ready";
    } catch {
      if (key !== this.currentKey) return;
      this.zones = [];
      this.status = "failed";
      this.currentKey = ""; // try again on the next change
    }
    this.onChange();
  }

  statusText(): string {
    switch (this.status) {
      case "off": return "Airspace layer is off.";
      case "idle": return "";
      case "loading": return "Loading FAA airspace…";
      case "ready": if (this.partial) return `FAA airspace: ${this.zones.length} areas loaded, but there are more than the planner fetches at once. Some may be missing: make the mission area smaller.`;
        return this.zones.length ? `FAA airspace: ${this.zones.length} area${this.zones.length === 1 ? "" : "s"} nearby.` : "FAA airspace: no controlled or restricted areas nearby.";
      case "failed": return "Airspace data couldn't be loaded (offline?)";
    }
  }
}
