// Turns the shapes the user drew (paths, area grids, orbits, facades) into the list of spots the drone flies to.
import type { DroneKind, FacadeItem, GridItem, LatLon, OrbitItem, Plan, PlanItem, RawWaypoint, WaypointsItem } from "./types";
import { APP_SPEED_CAP_MPS } from "./types";
import { bearingDeg, centroid, deg, destination, distanceM, fromLocal, lerp, normDeg, rotateCw, toLocal, type XY } from "./geo";
import { footprintM, spacingM } from "./camera";

/** Most spots one shape may make. Far beyond any real flight; stops a typo from freezing the app. */
export const MAX_WAYPOINTS = 5000;

function tooMany(): never {
  throw new Error(
    `This would need more than ${MAX_WAYPOINTS} spots. Make the area smaller, fly higher or lower the overlap.`,
  );
}

/** Spots for one shape, in flying order. itemIndex is stored on each spot so the map can tell which shape it came from. */
export function generateItem(item: PlanItem, drone: DroneKind, itemIndex: number): RawWaypoint[] {
  switch (item.type) {
    case "waypoints":
      return genWaypoints(item, itemIndex);
    case "grid":
      return genGrid(item, drone, itemIndex);
    case "orbit":
      return genOrbit(item, itemIndex);
    case "facade":
      return genFacade(item, drone, itemIndex);
  }
}

function genWaypoints(item: WaypointsItem, itemIndex: number): RawWaypoint[] {
  return item.points.map((p) => ({
    lat: p.lat,
    lon: p.lon,
    aglM: p.aglM ?? item.aglM,
    speedMps: item.speedMps,
    headingDeg: p.headingDeg ?? null,
    gimbalPitchDeg: p.gimbalPitchDeg ?? item.gimbalPitchDeg,
    actions: p.actions ? p.actions.map((a) => ({ ...a })) : [],
    item: itemIndex,
  }));
}

/** One stretch of a flight line inside the polygon, in the turned frame (lines run along +y). */
interface Seg { x: number; y1: number; y2: number }

/**
 * Lawnmower lines over a polygon (concave shapes too). The polygon is turned so the lines run "north" (+y),
 * then each line is crossed with every edge; the crossings, sorted, pair up into the stretches inside.
 */
function sweep(rot: XY[], lineSpacingM: number, marginM: number): Seg[][] {
  let minX = Infinity, maxX = -Infinity;
  for (const q of rot) { minX = Math.min(minX, q.x); maxX = Math.max(maxX, q.x); }
  const w = maxX - minX;
  const n = Math.max(1, Math.ceil(w / lineSpacingM - 1e-9));
  if (n > MAX_WAYPOINTS) tooMany();
  // Centre the lines so the leftover is split evenly at both sides.
  const x0 = minX + (w - (n - 1) * lineSpacingM) / 2;
  const lines: Seg[][] = [];
  for (let i = 0; i < n; i++) {
    const c = x0 + i * lineSpacingM;
    const ys: number[] = [];
    for (let k = 0; k < rot.length; k++) {
      const p = rot[k];
      const q = rot[(k + 1) % rot.length];
      if (p.x > c !== q.x > c) ys.push(p.y + ((c - p.x) * (q.y - p.y)) / (q.x - p.x));
    }
    ys.sort((a, b) => a - b);
    const segs: Seg[] = [];
    for (let k = 0; k + 1 < ys.length; k += 2) {
      const s = { x: c, y1: ys[k] - marginM, y2: ys[k + 1] + marginM };
      const last = segs[segs.length - 1];
      // With the margin added, two stretches may now touch: fly them as one.
      if (last && s.y1 <= last.y2) last.y2 = Math.max(last.y2, s.y2);
      else segs.push(s);
    }
    if (segs.length) lines.push(segs);
  }
  return lines;
}

/** One pass of grid lines at angleDeg. */
function gridPass(item: GridItem, angleDeg: number, photoSpacingM: number, lineSpacingM: number, itemIndex: number, out: RawWaypoint[]) {
  const origin = centroid(item.polygon);
  // Turn the shape so the flight direction points up (+y).
  const rot = item.polygon.map((p) => rotateCw(toLocal(origin, p), -angleDeg));
  const lines = sweep(rot, lineSpacingM, Math.max(0, item.marginM));
  const back = (x: number, y: number): LatLon => fromLocal(origin, rotateCw({ x, y }, angleDeg));
  const gimbal = item.gimbalPitchDeg ?? -90;
  lines.forEach((segs, i) => {
    const reverse = i % 2 === 1; // serpentine: every other line flown the other way
    const ordered = reverse ? [...segs].reverse() : segs;
    const heading = normDeg(reverse ? angleDeg + 180 : angleDeg);
    for (const s of ordered) {
      const from = reverse ? s.y2 : s.y1;
      const to = reverse ? s.y1 : s.y2;
      const len = Math.abs(to - from);
      const k = len < 1e-6 ? 0 : Math.max(1, Math.ceil(len / photoSpacingM - 1e-9));
      if (out.length + k + 1 > MAX_WAYPOINTS) tooMany();
      for (let j = 0; j <= k; j++) {
        const y = k === 0 ? from : from + ((to - from) * j) / k;
        const p = back(s.x, y);
        out.push({
          lat: p.lat, lon: p.lon, aglM: item.aglM, speedMps: item.speedMps, headingDeg: heading,
          gimbalPitchDeg: gimbal, actions: [{ type: "photo" }], item: itemIndex,
        });
      }
    }
  });
}

function genGrid(item: GridItem, drone: DroneKind, itemIndex: number): RawWaypoint[] {
  if (item.polygon.length < 3) return [];
  if (!(item.aglM > 0)) throw new Error("The area grid's height must be above 0 m.");
  const { photoSpacingM, lineSpacingM } = spacingM(item.aglM, drone, item.frontOverlapPct, item.sideOverlapPct, item.treeDensityPct ?? 0);
  if (!(photoSpacingM > 0.1) || !(lineSpacingM > 0.1)) tooMany();
  const out: RawWaypoint[] = [];
  gridPass(item, item.angleDeg, photoSpacingM, lineSpacingM, itemIndex, out);
  if (item.crosshatch) gridPass(item, item.angleDeg + 90, photoSpacingM, lineSpacingM, itemIndex, out);
  return out;
}

/** Gimbal tilt that aims at a target targetHeightM tall from radiusM away at aglM up. 0 level, -90 straight down. */
export function orbitGimbalDeg(aglM: number, targetHeightM: number, radiusM: number): number {
  const g = -deg(Math.atan2(aglM - targetHeightM, Math.max(0, radiusM)));
  return Math.min(0, Math.max(-90, g));
}

function genOrbit(item: OrbitItem, itemIndex: number): RawWaypoint[] {
  const n = Math.max(1, Math.round(item.points));
  if (n > MAX_WAYPOINTS) tooMany();
  const dir = item.clockwise ? 1 : -1;
  const gimbal = item.autoGimbal ? orbitGimbalDeg(item.aglM, item.targetHeightM, item.radiusM) : item.gimbalPitchDeg;
  const out: RawWaypoint[] = [];
  for (let i = 0; i < n; i++) {
    const bearing = normDeg(item.startAngleDeg + (dir * i * 360) / n);
    const p = destination(item.center, bearing, item.radiusM);
    out.push({
      lat: p.lat, lon: p.lon, aglM: item.aglM, speedMps: item.speedMps,
      headingDeg: normDeg(bearing + 180), // look back at the centre
      gimbalPitchDeg: gimbal, actions: [{ type: "photo" }], item: itemIndex,
    });
  }
  return out;
}

/**
 * Facade: start and end lie on the wall, and the wall is on the right when walking from start to end.
 * So the drone flies a line distanceM to the LEFT of the wall (bearing - 90) and faces right (bearing + 90), at the wall.
 */
function genFacade(item: FacadeItem, drone: DroneKind, itemIndex: number): RawWaypoint[] {
  const wallBearing = bearingDeg(item.start, item.end);
  const wallLen = distanceM(item.start, item.end);
  const dist = Math.max(0.5, item.distanceM);
  const a = destination(item.start, wallBearing - 90, dist);
  const b = destination(item.end, wallBearing - 90, dist);
  const heading = normDeg(wallBearing + 90);
  // Level photo of a wall dist metres away: width across the wall, height up the wall.
  const fp = footprintM(dist, drone);
  const hStep = fp.widthM * (1 - Math.min(95, Math.max(0, item.frontOverlapPct)) / 100);
  const vStep = fp.heightM * (1 - Math.min(95, Math.max(0, item.sideOverlapPct)) / 100);
  const lo = Math.min(item.minAglM, item.maxAglM);
  const hi = Math.max(item.minAglM, item.maxAglM);
  const rows = hi - lo < 1e-6 ? 0 : Math.max(1, Math.ceil((hi - lo) / vStep - 1e-9));
  const cols = wallLen < 1e-6 ? 0 : Math.max(1, Math.ceil(wallLen / hStep - 1e-9));
  if ((rows + 1) * (cols + 1) > MAX_WAYPOINTS) tooMany();
  const out: RawWaypoint[] = [];
  for (let r = 0; r <= rows; r++) {
    const agl = rows === 0 ? lo : lo + ((hi - lo) * r) / rows;
    const leftToRight = r % 2 === 0; // serpentine, bottom row first
    for (let c = 0; c <= cols; c++) {
      const t = cols === 0 ? 0 : (leftToRight ? c : cols - c) / cols;
      const p = lerp(a, b, t);
      out.push({
        lat: p.lat, lon: p.lon, aglM: agl, speedMps: item.speedMps, headingDeg: heading,
        gimbalPitchDeg: 0, actions: [{ type: "photo" }], item: itemIndex,
      });
    }
  }
  return out;
}

/**
 * Adds plain spots (no photos) so no straight leg is longer than maxLegM, including the leg from start (takeoff).
 * Each added spot copies the leg end's heading, gimbal, speed and shape; its height is blended between the leg's ends.
 * On the leg from takeoff the added spots use the first spot's height (never a blend toward the ground).
 */
export function splitLongLegs(points: RawWaypoint[], maxLegM: number, start?: LatLon): RawWaypoint[] {
  if (!(maxLegM > 0)) return points.slice();
  const out: RawWaypoint[] = [];
  let prev: LatLon | undefined = start;
  let prevAgl: number | null = null; // null = takeoff
  for (const p of points) {
    if (prev) {
      const d = distanceM(prev, p);
      const k = Math.ceil(d / maxLegM - 1e-9);
      for (let j = 1; j < k; j++) {
        const t = j / k;
        const q = lerp(prev, p, t);
        out.push({
          lat: q.lat, lon: q.lon,
          aglM: prevAgl === null ? p.aglM : prevAgl + (p.aglM - prevAgl) * t,
          speedMps: p.speedMps, headingDeg: p.headingDeg, gimbalPitchDeg: p.gimbalPitchDeg,
          actions: [], item: p.item,
        });
        if (out.length > MAX_WAYPOINTS * 4) tooMany();
      }
    }
    out.push(p);
    prev = p;
    prevAgl = p.aglM;
  }
  return out;
}

/** The whole route: every shape in order, speeds kept under the drone app's cap, long legs split. */
export function generateRoute(plan: Plan): RawWaypoint[] {
  const raw = plan.items.flatMap((item, i) => generateItem(item, plan.drone, i));
  const capped = raw.map((w) => ({ ...w, speedMps: Math.min(APP_SPEED_CAP_MPS, Math.max(0.1, w.speedMps || APP_SPEED_CAP_MPS)) }));
  return splitLongLegs(capped, plan.settings.maxLegM, plan.takeoff ?? undefined);
}
