// The newer shapes (corridor, panorama, inspection) and the helpers they share with the older ones: facing a point of
// interest, and turn-and-shoot spots. Pure maths, no DOM. Contract: docs/MISSION_FORMAT.md, "Additions for the
// Dronelink-style features".
import type {
  AimPoint, CorridorItem, DroneKind, InspectionItem, LatLon, PanoramaItem, Poi, RawWaypoint,
} from "./types";
import { bearingDeg, distanceM, fromLocal, normDeg, toLocal, centroid, type XY } from "./geo";
import { spacingM } from "./camera";
import { pitchFor } from "./targeting";

/** Same limit as generate.ts MAX_WAYPOINTS (kept here so this file doesn't import generate.ts). */
const MAX_SPOTS = 5000;
function tooMany(): never {
  throw new Error(`This would need more than ${MAX_SPOTS} spots. Make the shape smaller, fly higher or lower the overlap.`);
}

// ---------------------------------------------------------------------------------------------------------------
// Turn-and-shoot spots
// ---------------------------------------------------------------------------------------------------------------

/** A spot this close across and up or down to the one before is flown as a turn in place (MISSION_FORMAT.md). */
export const TURN_SPOT_M = 0.5;

/** True when b is a turn-and-shoot spot after a: within 0.5 m across and 0.5 m up or down. */
export function isTurnSpot(a: LatLon & { aglM: number }, b: LatLon & { aglM: number }): boolean {
  return distanceM(a, b) <= TURN_SPOT_M && Math.abs(a.aglM - b.aglM) <= TURN_SPOT_M;
}

// ---------------------------------------------------------------------------------------------------------------
// Points of interest
// ---------------------------------------------------------------------------------------------------------------

export function findPoi(pois: Poi[] | undefined, id: string | undefined): Poi | undefined {
  return id && pois ? pois.find((p) => p.id === id) : undefined;
}

export interface Facing {
  /** null when the POI is straight below (keep facing the way of travel). */
  headingDeg: number | null;
  pitchDeg: number;
  aim: AimPoint;
}

/**
 * Heading and tilt from a spot aglM above the ground to a POI's aim point, assuming the ground under the spot is as
 * high as the ground at the POI (the route's real ground heights correct the tilt later: targeting.retargetAims).
 * Headings and tilts are rounded to 0.01 degree.
 */
export function facePoi(spot: LatLon, aglM: number, poi: Poi): Facing {
  const horizontal = distanceM(spot, poi);
  const { pitchDeg } = pitchFor(aglM - poi.heightM, horizontal);
  const r = (v: number) => Math.round(v * 100) / 100;
  return {
    headingDeg: horizontal < 0.01 ? null : r(bearingDeg(spot, poi)),
    pitchDeg: r(pitchDeg) + 0,
    aim: { at: { lat: poi.lat, lon: poi.lon }, heightM: poi.heightM, groundM: poi.groundM },
  };
}

/** Sets a spot's heading, tilt, poiId and aim to face the POI. Returns the spot. */
export function applyFacing(w: RawWaypoint, poi: Poi): RawWaypoint {
  const f = facePoi(w, w.aglM, poi);
  if (f.headingDeg !== null) w.headingDeg = f.headingDeg;
  w.gimbalPitchDeg = f.pitchDeg;
  w.poiId = poi.id;
  w.aim = f.aim;
  return w;
}

let poiCounter = 0;
/** A new POI at `at`. */
export function newPoi(at: LatLon, existing: Poi[] = []): Poi {
  poiCounter++;
  let n = existing.length + 1;
  const names = new Set(existing.map((p) => p.name));
  while (names.has(`POI ${n}`)) n++;
  return { id: `poi-${Date.now().toString(36)}${poiCounter}`, name: `POI ${n}`, lat: at.lat, lon: at.lon, groundM: null, heightM: 0 };
}

// ---------------------------------------------------------------------------------------------------------------
// Corridor
// ---------------------------------------------------------------------------------------------------------------

export const CORRIDOR_MAX_PASSES = 9;

/** Line spacing and photo spacing for a corridor (same camera maths as an area grid), and the passes it flies. */
export function corridorLayout(item: CorridorItem, drone: DroneKind): { passes: number; lineSpacingM: number; photoSpacingM: number } {
  if (!(item.aglM > 0)) throw new Error("The corridor's height must be above 0 m.");
  const { photoSpacingM, lineSpacingM } = spacingM(item.aglM, drone, item.frontOverlapPct, item.sideOverlapPct, 0);
  if (!(photoSpacingM > 0.1) || !(lineSpacingM > 0.1)) tooMany();
  let passes: number;
  if (item.passes != null && Number.isFinite(item.passes)) passes = Math.round(item.passes);
  else passes = Math.ceil(Math.max(0, item.widthM) / lineSpacingM - 1e-9);
  passes = Math.min(CORRIDOR_MAX_PASSES, Math.max(1, passes));
  return { passes, lineSpacingM, photoSpacingM };
}

/**
 * The line offset sideways by offM (positive = to the right when walking along it), with mitred corners (a mitre is
 * capped at 3 times the offset so a sharp turn doesn't throw a spot far away).
 */
export function offsetLine(pts: XY[], offM: number): XY[] {
  if (pts.length < 2 || offM === 0) return pts.map((p) => ({ ...p }));
  const normals: XY[] = [];
  for (let i = 1; i < pts.length; i++) {
    const dx = pts[i].x - pts[i - 1].x, dy = pts[i].y - pts[i - 1].y;
    const len = Math.hypot(dx, dy) || 1;
    normals.push({ x: dy / len, y: -dx / len }); // right-hand normal
  }
  return pts.map((p, i) => {
    if (i === 0) return { x: p.x + normals[0].x * offM, y: p.y + normals[0].y * offM };
    if (i === pts.length - 1) { const n = normals[normals.length - 1]; return { x: p.x + n.x * offM, y: p.y + n.y * offM }; }
    const a = normals[i - 1], b = normals[i];
    let mx = a.x + b.x, my = a.y + b.y;
    const ml = Math.hypot(mx, my);
    if (ml < 1e-6) return { x: p.x + a.x * offM, y: p.y + a.y * offM };
    mx /= ml; my /= ml;
    const cos = mx * a.x + my * a.y;
    const scale = Math.min(3, 1 / Math.max(1e-6, cos));
    return { x: p.x + mx * offM * scale, y: p.y + my * offM * scale };
  });
}

/** Points along a polyline no further apart than stepM, every corner kept. */
function resample(pts: XY[], stepM: number): XY[] {
  if (pts.length === 0) return [];
  const out: XY[] = [{ ...pts[0] }];
  for (let i = 1; i < pts.length; i++) {
    const a = pts[i - 1], b = pts[i];
    const len = Math.hypot(b.x - a.x, b.y - a.y);
    if (len < 0.05) continue;
    const k = Math.max(1, Math.ceil(len / stepM - 1e-9));
    if (out.length + k > MAX_SPOTS) tooMany();
    for (let j = 1; j <= k; j++) out.push({ x: a.x + ((b.x - a.x) * j) / k, y: a.y + ((b.y - a.y) * j) / k });
  }
  return out;
}

/**
 * Corridor: `passes` parallel lines along the path, lineSpacingM apart and centred on it, from the left side to the
 * right side, alternating direction (pass 1 forward, pass 2 back, ...). Photo spots along each pass no further apart than
 * the photo spacing from the front overlap, plus one at every corner. Each spot faces the way it arrives (the first spot
 * of a pass faces the way it leaves); the camera uses the shape's tilt.
 */
export function genCorridor(item: CorridorItem, drone: DroneKind, itemIndex: number): RawWaypoint[] {
  if (item.path.length < 2) return [];
  const { passes, lineSpacingM, photoSpacingM } = corridorLayout(item, drone);
  const origin = centroid(item.path);
  const local = item.path.map((p) => toLocal(origin, p));
  const out: RawWaypoint[] = [];
  for (let k = 0; k < passes; k++) {
    const off = (k - (passes - 1) / 2) * lineSpacingM;
    let line = resample(offsetLine(local, off), photoSpacingM);
    if (k % 2 === 1) line = line.reverse();
    if (out.length + line.length > MAX_SPOTS) tooMany();
    const pts = line.map((q) => fromLocal(origin, q));
    pts.forEach((p, i) => {
      const heading = i === 0 ? bearingDeg(pts[0], pts[Math.min(1, pts.length - 1)]) : bearingDeg(pts[i - 1], p);
      out.push({
        lat: p.lat, lon: p.lon, aglM: item.aglM, speedMps: item.speedMps, headingDeg: normDeg(heading),
        gimbalPitchDeg: item.gimbalPitchDeg, actions: [{ type: "photo" }], item: itemIndex,
      });
    });
  }
  return out;
}

/** Outline of the strip a corridor covers (both edges, widthM or the passes' spread plus one line spacing), for the map. */
export function corridorEdges(item: CorridorItem, drone: DroneKind): [LatLon[], LatLon[]] | null {
  if (item.path.length < 2) return null;
  let half: number;
  try {
    const l = corridorLayout(item, drone);
    half = item.passes != null ? (l.passes * l.lineSpacingM) / 2 : Math.max(item.widthM, l.lineSpacingM) / 2;
  } catch {
    half = Math.max(1, item.widthM / 2);
  }
  const origin = centroid(item.path);
  const local = item.path.map((p) => toLocal(origin, p));
  const back = (pts: XY[]) => pts.map((q) => fromLocal(origin, q));
  return [back(offsetLine(local, -half)), back(offsetLine(local, half))];
}

// ---------------------------------------------------------------------------------------------------------------
// Panorama
// ---------------------------------------------------------------------------------------------------------------

export interface PanoShot { headingDeg: number; pitchDeg: number }

export const PANO_MAX_SHOTS = 200;

/**
 * The shots of a panorama, in flying order (top row first, headings going clockwise):
 * 360: rows at 0, -30 and -60 with 8 headings each from headingDeg, then one straight down: 25 photos.
 * 180: one level row of 5 headings 45 degrees apart, centred on headingDeg.
 * custom: each row pitch with perRow headings evenly round the circle from headingDeg.
 */
export function panoramaShots(item: Pick<PanoramaItem, "kind" | "headingDeg" | "rows" | "perRow">): PanoShot[] {
  const h0 = normDeg(Number.isFinite(item.headingDeg) ? item.headingDeg : 0);
  const out: PanoShot[] = [];
  const r2 = (v: number) => Math.round(v * 100) / 100;
  if (item.kind === "180") {
    for (let i = -2; i <= 2; i++) out.push({ headingDeg: r2(normDeg(h0 + i * 45)), pitchDeg: 0 });
    return out;
  }
  const rows = item.kind === "custom" ? (item.rows ?? []).filter((v) => Number.isFinite(v)).map((v) => Math.min(0, Math.max(-90, v))) : [0, -30, -60];
  const per = item.kind === "custom" ? Math.min(36, Math.max(1, Math.round(item.perRow ?? 8))) : 8;
  for (const pitch of rows) {
    // A row looking straight down is a single photo: turning there only spins the same view.
    if (pitch <= -89.5) { out.push({ headingDeg: h0, pitchDeg: -90 }); continue; }
    for (let i = 0; i < per; i++) out.push({ headingDeg: r2(normDeg(h0 + (i * 360) / per)), pitchDeg: pitch });
  }
  if (item.kind === "360") out.push({ headingDeg: out[out.length - 1].headingDeg, pitchDeg: -90 });
  if (out.length > PANO_MAX_SHOTS) throw new Error(`This panorama would take ${out.length} photos; the planner allows ${PANO_MAX_SHOTS}. Use fewer rows or fewer photos per row.`);
  return out;
}

/** A panorama: every shot is a turn-and-shoot spot over the centre, hover then photo, tagged with its place in the set. */
export function genPanorama(item: PanoramaItem, itemIndex: number): RawWaypoint[] {
  const shots = panoramaShots(item);
  const hover = Math.min(60, Math.max(0, Number.isFinite(item.hoverS) ? item.hoverS : 1));
  return shots.map((s, i) => ({
    lat: item.center.lat, lon: item.center.lon, aglM: item.aglM, speedMps: item.speedMps,
    headingDeg: s.headingDeg, gimbalPitchDeg: s.pitchDeg,
    actions: hover > 0 ? [{ type: "hover" as const, seconds: hover }, { type: "photo" as const }] : [{ type: "photo" as const }],
    item: itemIndex, pano: { group: item.id, shot: i + 1, of: shots.length },
  }));
}

// ---------------------------------------------------------------------------------------------------------------
// Inspection
// ---------------------------------------------------------------------------------------------------------------

export const INSPECTION_MAX_SHOTS = 12;

/**
 * Inspection: each point is one spot for its first shot, then a turn-and-shoot spot for every other shot (same place and
 * height), each with a photo. A point that faces a POI has its first shot's heading and tilt worked out to face it.
 */
export function genInspection(item: InspectionItem, itemIndex: number, pois?: Poi[]): RawWaypoint[] {
  const out: RawWaypoint[] = [];
  for (const p of item.points) {
    const shots = p.shots.length ? p.shots : [{ headingDeg: 0, gimbalPitchDeg: item.gimbalPitchDeg }];
    const agl = Number.isFinite(p.aglM) ? p.aglM : item.aglM;
    if (out.length + shots.length > MAX_SPOTS) tooMany();
    shots.forEach((s, i) => {
      const w: RawWaypoint = {
        lat: p.lat, lon: p.lon, aglM: agl, speedMps: item.speedMps, headingDeg: normDeg(s.headingDeg),
        gimbalPitchDeg: Math.min(0, Math.max(-90, s.gimbalPitchDeg)), actions: [{ type: "photo" }], item: itemIndex,
      };
      const poi = i === 0 ? findPoi(pois, p.poiId) : undefined;
      if (poi) applyFacing(w, poi);
      out.push(w);
    });
  }
  return out;
}

