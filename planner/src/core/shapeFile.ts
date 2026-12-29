// File reading and writing for the newer shape fields (MISSION_FORMAT.md, "Additions for the Dronelink-style features"):
// corridor, panorama and inspection items, the extra orbit, grid, facade and path point fields, top-level POIs and the
// route spots' poiId and pano tags. Kept apart from missionFile.ts so that file only calls in here.
import type {
  CorridorItem, FacadeItem, GridItem, InspectionItem, InspectionPoint, InspectionShot, LatLon, OrbitItem, PanoramaItem, PanoTag,
  PlanItem, Poi, RawWaypoint,
} from "./types";
import { destination, normDeg } from "./geo";
import { CORRIDOR_MAX_PASSES, INSPECTION_MAX_SHOTS } from "./shapes";

type Obj = Record<string, unknown>;
const isObj = (v: unknown): v is Obj => !!v && typeof v === "object" && !Array.isArray(v);
const num = (v: unknown, d: number): number => (typeof v === "number" && Number.isFinite(v) ? v : d);
const isNum = (v: unknown): v is number => typeof v === "number" && Number.isFinite(v);
const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v));
const isLatLon = (v: unknown): v is LatLon =>
  isObj(v) && isNum(v.lat) && isNum(v.lon) && Math.abs(v.lat) <= 90 && Math.abs(v.lon) <= 180;
const ll = (v: LatLon): LatLon => ({ lat: v.lat, lon: v.lon });
const idText = (v: unknown): string | undefined => (typeof v === "string" && v ? v.slice(0, 64) : undefined);

export type NewShapeType = "corridor" | "panorama" | "inspection";
export const NEW_SHAPE_TYPES: NewShapeType[] = ["corridor", "panorama", "inspection"];
export const isNewShapeType = (t: unknown): t is NewShapeType => NEW_SHAPE_TYPES.includes(t as NewShapeType);

/** Default numbers for the newer shapes (also fill gaps in files). */
export const NEW_SHAPE_DEFAULTS = {
  corridor: { aglM: 60, speedMps: 3, gimbalPitchDeg: -90, widthM: 40, frontOverlapPct: 75, sideOverlapPct: 65 },
  panorama: { aglM: 50, speedMps: 3, gimbalPitchDeg: 0, kind: "360" as const, headingDeg: 0, hoverS: 1 },
  inspection: { aglM: 20, speedMps: 2, gimbalPitchDeg: -30 },
};

/** Fields this planner reads and writes, beyond each type's older ones (missionFile.ts KNOWN_ITEM_FIELDS). */
export const EXTRA_ITEM_FIELDS: Record<string, string[]> = {
  orbit: ["laps", "arcDeg", "endRadiusM", "endAglM", "poiId"],
  grid: ["obliqueDeg", "obliquePasses", "canopyM"],
  facade: ["shape", "center", "radiusM"],
  corridor: ["path", "widthM", "passes", "frontOverlapPct", "sideOverlapPct"],
  panorama: ["center", "kind", "headingDeg", "hoverS", "rows", "perRow"],
  inspection: ["points"],
};

/** A starting shape of a newer type around `at`. */
export function newShapeItem(type: NewShapeType, id: string, name: string, at: LatLon): PlanItem {
  switch (type) {
    case "corridor":
      // 120 m line running west to east through `at`.
      return { id, name, type, ...NEW_SHAPE_DEFAULTS.corridor, passes: null, path: [destination(at, 270, 60), destination(at, 90, 60)] };
    case "panorama":
      return { id, name, type, ...NEW_SHAPE_DEFAULTS.panorama, center: ll(at) };
    case "inspection":
      return { id, name, type, ...NEW_SHAPE_DEFAULTS.inspection, points: [newInspectionPoint(at, NEW_SHAPE_DEFAULTS.inspection.aglM, NEW_SHAPE_DEFAULTS.inspection.gimbalPitchDeg)] };
  }
}

/** One inspection point with a single shot facing north. */
export function newInspectionPoint(at: LatLon, aglM: number, gimbalPitchDeg: number): InspectionPoint {
  return { lat: at.lat, lon: at.lon, aglM, shots: [{ headingDeg: 0, gimbalPitchDeg }] };
}

function parseShots(v: unknown, gimbal: number): InspectionShot[] {
  const out: InspectionShot[] = [];
  if (Array.isArray(v)) {
    for (const s of v.slice(0, INSPECTION_MAX_SHOTS)) {
      if (!isObj(s)) continue;
      out.push({ headingDeg: normDeg(num(s.headingDeg, 0)), gimbalPitchDeg: clamp(num(s.gimbalPitchDeg, gimbal), -90, 0) });
    }
  }
  return out.length ? out : [{ headingDeg: 0, gimbalPitchDeg: gimbal }];
}

/**
 * Reads a newer shape from file JSON. base holds the shared fields already read (id, name, aglM, speedMps, gimbal).
 * bad throws the "shape n is damaged" error.
 */
export function parseNewShape(type: NewShapeType, o: Obj, base: Pick<PlanItem, "id" | "name" | "aglM" | "speedMps" | "gimbalPitchDeg">, bad: (what: string) => never): PlanItem {
  switch (type) {
    case "corridor": {
      const d = NEW_SHAPE_DEFAULTS.corridor;
      if (!Array.isArray(o.path) || o.path.length < 2 || !o.path.every(isLatLon)) bad("its corridor line needs at least 2 points");
      const item: CorridorItem = {
        ...base, type, path: (o.path as LatLon[]).map(ll),
        widthM: clamp(num(o.widthM, d.widthM), 1, 1000),
        passes: isNum(o.passes) ? clamp(Math.round(o.passes), 1, CORRIDOR_MAX_PASSES) : null,
        frontOverlapPct: num(o.frontOverlapPct, d.frontOverlapPct), sideOverlapPct: num(o.sideOverlapPct, d.sideOverlapPct),
      };
      return item;
    }
    case "panorama": {
      const d = NEW_SHAPE_DEFAULTS.panorama;
      if (!isLatLon(o.center)) bad("its panorama spot is missing");
      const kind = o.kind === "180" || o.kind === "custom" ? o.kind : "360";
      const item: PanoramaItem = {
        ...base, type, center: ll(o.center as LatLon), kind, headingDeg: normDeg(num(o.headingDeg, d.headingDeg)),
        hoverS: clamp(num(o.hoverS, d.hoverS), 0, 60),
      };
      if (Array.isArray(o.rows)) item.rows = (o.rows as unknown[]).filter(isNum).slice(0, 10).map((v) => clamp(v, -90, 0));
      if (isNum(o.perRow)) item.perRow = clamp(Math.round(o.perRow), 1, 36);
      if (kind === "custom") { item.rows ??= [0, -45]; item.perRow ??= 8; }
      return item;
    }
    case "inspection": {
      if (!Array.isArray(o.points) || !o.points.every(isLatLon)) bad("its inspection points are missing or have no position");
      const points: InspectionPoint[] = (o.points as unknown as Obj[]).slice(0, 500).map((p) => {
        const q: InspectionPoint = { lat: p.lat as number, lon: p.lon as number, aglM: clamp(num(p.aglM, base.aglM), 1, 120), shots: parseShots(p.shots, base.gimbalPitchDeg) };
        const poi = idText(p.poiId);
        if (poi) q.poiId = poi;
        return q;
      });
      const item: InspectionItem = { ...base, type, points };
      return item;
    }
  }
}

/** Reads the newer optional fields of an orbit, grid or facade onto the item (missing fields stay missing). */
export function parseShapeExtras(item: PlanItem, o: Obj): void {
  if (item.type === "orbit") {
    const it: OrbitItem = item;
    if (isNum(o.laps)) it.laps = clamp(Math.round(o.laps), 1, 10);
    if (isNum(o.arcDeg)) it.arcDeg = clamp(o.arcDeg, 30, 360);
    if (isNum(o.endRadiusM)) it.endRadiusM = clamp(o.endRadiusM, 1, 1000);
    if (isNum(o.endAglM)) it.endAglM = clamp(o.endAglM, 1, 120);
    const poi = idText(o.poiId);
    if (poi) it.poiId = poi;
  } else if (item.type === "grid") {
    const it: GridItem = item;
    if (isNum(o.obliqueDeg)) it.obliqueDeg = o.obliqueDeg < 5 ? 0 : clamp(o.obliqueDeg, 10, 45);
    if (o.obliquePasses === "four" || o.obliquePasses === "none") it.obliquePasses = o.obliquePasses;
    if (isNum(o.canopyM) && o.canopyM > 0) it.canopyM = clamp(o.canopyM, 0, 120);
  } else if (item.type === "facade") {
    const it: FacadeItem = item;
    if (o.shape === "circle" && isLatLon(o.center)) {
      it.shape = "circle";
      it.center = ll(o.center);
      it.radiusM = clamp(num(o.radiusM, 10), 0.5, 500);
    } else if (o.shape === "line") it.shape = "line";
  }
}

/** A circular facade in a file needs no start and end: they are filled in on the circle so older code has a wall. */
export function circleFacadeEnds(o: Obj): { start: LatLon; end: LatLon } | null {
  if (o.shape !== "circle" || !isLatLon(o.center)) return null;
  const r = clamp(num(o.radiusM, 10), 0.5, 500);
  return { start: destination(o.center, 270, r), end: destination(o.center, 90, r) };
}

/** A path point's poiId from file JSON, or undefined. */
export const parsePointPoi = (p: Obj): string | undefined => idText(p.poiId);

// ---------- POIs ----------

/** POIs from file JSON (bad entries dropped, at most 200). */
export function parsePois(v: unknown): Poi[] | undefined {
  if (!Array.isArray(v)) return undefined;
  const out: Poi[] = [];
  const seen = new Set<string>();
  for (const p of v.slice(0, 200)) {
    if (!isLatLon(p)) continue;
    const o = p as unknown as Obj;
    const id = idText(o.id) ?? `poi-${out.length + 1}`;
    if (seen.has(id)) continue;
    seen.add(id);
    out.push({
      id, name: (typeof o.name === "string" && o.name ? o.name : `POI ${out.length + 1}`).slice(0, 80),
      lat: p.lat, lon: p.lon, groundM: isNum(o.groundM) ? o.groundM : null, heightM: clamp(num(o.heightM, 0), 0, 500),
    });
  }
  return out;
}

const r7 = (v: number) => Math.round(v * 1e7) / 1e7;
const r2 = (v: number) => Math.round(v * 100) / 100;

/** POIs for the file: groundM filled from the elevation data where it is known now. */
export function writePois(pois: Poi[], groundAt?: (p: LatLon) => number | null): Poi[] {
  return pois.map((p) => {
    const g = groundAt?.(p) ?? p.groundM;
    return { id: p.id, name: p.name, lat: r7(p.lat), lon: r7(p.lon), groundM: g == null || !Number.isFinite(g) ? null : r2(g), heightM: r2(p.heightM) };
  });
}

// ---------- route spot tags ----------

/** A route spot's poiId and pano tag from file JSON. */
export function parseRouteTags(o: Obj): { poiId?: string; pano?: PanoTag } {
  const out: { poiId?: string; pano?: PanoTag } = {};
  const poi = idText(o.poiId);
  if (poi) out.poiId = poi;
  const p = o.pano;
  if (isObj(p) && typeof p.group === "string" && isNum(p.shot) && isNum(p.of)) {
    out.pano = { group: p.group.slice(0, 64), shot: Math.max(1, Math.round(p.shot)), of: Math.max(1, Math.round(p.of)) };
  }
  return out;
}

/** The tags written after a route spot's other fields; nothing when it has none (older files stay byte for byte). */
export function writeRouteTags(w: Pick<RawWaypoint, "poiId" | "pano">): { poiId?: string; pano?: PanoTag } {
  const out: { poiId?: string; pano?: PanoTag } = {};
  if (w.poiId) out.poiId = w.poiId;
  if (w.pano) out.pano = { group: w.pano.group, shot: w.pano.shot, of: w.pano.of };
  return out;
}
