// Turns the shapes the user drew (paths, area grids, orbits, facades) into the list of spots the drone flies to.
import type { Action, DroneKind, FacadeItem, GridItem, LatLon, OrbitItem, PatrolItem, Plan, PlanItem, Poi, RawWaypoint, WaypointsItem } from "./types";
import { bearingDeg, centroid, deg, destination, distanceM, fromLocal, lerp, normDeg, rad, rotateCw, toLocal, type XY } from "./geo";
import { footprintM, maxSpeedMps, spacingM } from "./camera";
import { applyFacing, findPoi, genCorridor, genInspection, genPanorama, isTurnSpot } from "./shapes";

/** Most spots one shape may make. Far beyond any real flight; stops a typo from freezing the app. */
export const MAX_WAYPOINTS = 5000;

function tooMany(): never {
  throw new Error(
    `This would need more than ${MAX_WAYPOINTS} spots. Make the area smaller, fly higher or lower the overlap.`,
  );
}

/**
 * Spots for one shape, in flying order. itemIndex is stored on each spot so the map can tell which shape it came from.
 * start (the takeoff, or where the drone is before this shape) lets an area grid begin at its nearest corner.
 */
export function generateItem(item: PlanItem, drone: DroneKind, itemIndex: number, start?: LatLon, pois?: Poi[]): RawWaypoint[] {
  switch (item.type) {
    case "waypoints":
      return genWaypoints(item, itemIndex, pois);
    case "grid":
      return genGrid(item, drone, itemIndex, start);
    case "orbit":
      return genOrbit(item, itemIndex, pois);
    case "patrol":
      return genPatrol(item, itemIndex);
    case "facade":
      return genFacade(item, drone, itemIndex);
    case "corridor":
      return genCorridor(item, drone, itemIndex);
    case "panorama":
      return genPanorama(item, itemIndex);
    case "inspection":
      return genInspection(item, itemIndex, pois);
  }
}

function genWaypoints(item: WaypointsItem, itemIndex: number, pois?: Poi[]): RawWaypoint[] {
  return item.points.map((p) => {
    const w: RawWaypoint = {
      lat: p.lat,
      lon: p.lon,
      aglM: p.aglM ?? item.aglM,
      speedMps: p.speedMps ?? item.speedMps,
      headingDeg: p.headingDeg ?? null,
      gimbalPitchDeg: p.gimbalPitchDeg ?? item.gimbalPitchDeg,
      actions: p.actions ? p.actions.map((a) => ({ ...a })) : [],
      item: itemIndex,
      ...(p.stop ? { stop: true } : {}),
    };
    // Face a POI: heading and tilt worked out from the spot (a POI that was deleted leaves the spot as set).
    const poi = findPoi(pois, p.poiId);
    if (poi) applyFacing(w, poi);
    return w;
  });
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

/** Savings smaller than this don't change the flying order, so rounding in a saved file can't flip it. */
const TIE_M = 0.5;
const gap = (a: XY, b: XY) => Math.hypot(a.x - b.x, a.y - b.y);
/** A line's two ends: the low end of its first stretch and the high end of its last. */
const lowEnd = (segs: Seg[]): XY => ({ x: segs[0].x, y: segs[0].y1 });
const highEnd = (segs: Seg[]): XY => ({ x: segs[0].x, y: segs[segs.length - 1].y2 });

/**
 * Which way to fly each line (true = high end to low end) so the empty legs between lines, and the leg from prev
 * to the first line, add up to the least. The lines' own lengths don't depend on direction, so only those legs count.
 * Two choices per line, so this is exact and quick. With no prev, the first line is flown forward (as before).
 */
function lineDirections(lines: Seg[][], prev: XY | null): { cost: number; reverse: boolean[] } {
  const n = lines.length;
  const entry = (i: number, r: number) => (r ? highEnd(lines[i]) : lowEnd(lines[i]));
  const exit = (i: number, r: number) => (r ? lowEnd(lines[i]) : highEnd(lines[i]));
  let cost = [0, 1].map((r) => (prev ? gap(prev, entry(0, r)) : r ? Infinity : 0));
  const from: number[][] = [[0, 0]];
  for (let i = 1; i < n; i++) {
    const next = [0, 0], pick = [0, 0];
    for (const r of [0, 1]) {
      const via = [0, 1].map((e) => cost[e] + gap(exit(i - 1, e), entry(i, r)));
      pick[r] = via[1] < via[0] - TIE_M ? 1 : 0; // near-ties keep the forward-flown line before
      next[r] = via[pick[r]];
    }
    cost = next;
    from.push(pick);
  }
  let r = cost[1] < cost[0] - TIE_M ? 1 : 0;
  const total = cost[r];
  const reverse: boolean[] = new Array(n);
  for (let i = n - 1; i >= 0; i--) { reverse[i] = r === 1; r = from[i][r]; }
  return { cost: total, reverse };
}

/**
 * One pass of grid lines at angleDeg. Lines are flown in the directions that keep the empty legs between them
 * shortest (see lineDirections), starting from the spot before the pass (the last spot in out, else start), so
 * concave shapes and the crosshatch pass don't add long empty legs. With a spot before it, the pass may also begin
 * from its last line instead of its first, when that is shorter. With none, the first line is flown forward, as before.
 */
function gridPass(
  item: GridItem, angleDeg: number, photoSpacingM: number, lineSpacingM: number, itemIndex: number, out: RawWaypoint[], start?: LatLon,
  opts: { polygon?: LatLon[]; headingDeg?: number; gimbalPitchDeg?: number } = {},
) {
  const polygon = opts.polygon ?? item.polygon;
  const origin = centroid(polygon);
  // Turn the shape so the flight direction points up (+y).
  const rot = polygon.map((p) => rotateCw(toLocal(origin, p), -angleDeg));
  const lines = sweep(rot, lineSpacingM, Math.max(0, item.marginM));
  const back = (x: number, y: number): LatLon => fromLocal(origin, rotateCw({ x, y }, angleDeg));
  const gimbal = opts.gimbalPitchDeg ?? item.gimbalPitchDeg ?? -90;
  const before = out.length ? out[out.length - 1] : start;
  const prev: XY | null = before ? rotateCw(toLocal(origin, before), -angleDeg) : null;
  if (!lines.length) return;
  let plan = lineDirections(lines, prev);
  if (prev && lines.length > 1) {
    const backwards = lineDirections([...lines].reverse(), prev);
    if (backwards.cost < plan.cost - TIE_M) { lines.reverse(); plan = backwards; }
  }
  lines.forEach((segs, i) => {
    const reverse = plan.reverse[i];
    const ordered = reverse ? [...segs].reverse() : segs;
    const heading = opts.headingDeg ?? normDeg(reverse ? angleDeg + 180 : angleDeg);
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

/** Oblique tilt off straight down: 0, or 10 to 45 degrees. */
export function obliqueTilt(v: number | undefined): number {
  if (v == null || !Number.isFinite(v) || v < 5) return 0;
  return Math.min(45, Math.max(10, v));
}

/**
 * Photo and line spacing for a camera tilted tiltDeg off straight down, facing along the flight line. Kept simple:
 * the photo's depth on the ground (along the line) grows about 1/cos² of the tilt and its width (across the line) about
 * 1/cos, so the straight-down spacings are stretched by those factors. That keeps roughly the asked overlap at the
 * middle of the photo; the far edge overlaps more and the near edge less. 0 returns the spacings unchanged.
 */
export function obliqueSpacing(s: { photoSpacingM: number; lineSpacingM: number }, tiltDeg: number): { photoSpacingM: number; lineSpacingM: number } {
  const c = Math.cos(rad(obliqueTilt(tiltDeg)));
  return { photoSpacingM: s.photoSpacingM / (c * c), lineSpacingM: s.lineSpacingM / c };
}

/** Facing directions of the four oblique passes. */
export const OBLIQUE_FACINGS = [0, 90, 180, 270] as const;

function genGrid(item: GridItem, drone: DroneKind, itemIndex: number, start?: LatLon): RawWaypoint[] {
  if (item.polygon.length < 3) return [];
  if (!(item.aglM > 0)) throw new Error("The area grid's height must be above 0 m.");
  if ((item.canopyM ?? 0) > 0 && item.aglM - (item.canopyM ?? 0) < 5) throw new Error("The area grid flies less than 5 m (16 ft) above the treetops or roofs set for it. Fly higher or lower that height.");
  const nadir = spacingM(item.aglM, drone, item.frontOverlapPct, item.sideOverlapPct, item.treeDensityPct ?? 0, item.canopyM ?? 0);
  const { photoSpacingM, lineSpacingM } = nadir;
  if (!(photoSpacingM > 0.1) || !(lineSpacingM > 0.1)) tooMany();
  const tilt = obliqueTilt(item.obliqueDeg);
  const four = item.obliquePasses === "four" && tilt > 0;
  const tilted = obliqueSpacing(nadir, tilt);
  const out: RawWaypoint[] = [];
  if (tilt > 0 && !four) {
    // One tilted pass (and its crosshatch): the camera looks ahead along each line, tilt degrees off straight down.
    const g = -90 + tilt;
    gridPass(item, item.angleDeg, tilted.photoSpacingM, tilted.lineSpacingM, itemIndex, out, start, { gimbalPitchDeg: g });
    if (item.crosshatch) gridPass(item, item.angleDeg + 90, tilted.photoSpacingM, tilted.lineSpacingM, itemIndex, out, undefined, { gimbalPitchDeg: g });
    return out;
  }
  gridPass(item, item.angleDeg, photoSpacingM, lineSpacingM, itemIndex, out, start);
  if (item.crosshatch) gridPass(item, item.angleDeg + 90, photoSpacingM, lineSpacingM, itemIndex, out);
  if (four) {
    // Four more passes facing north, east, south and west. Each runs its lines along its facing (so the tilted photo's
    // depth is along the line, see obliqueSpacing) and is moved back by height x tan(tilt), so the camera looks at the area.
    const back = item.aglM * Math.tan(rad(tilt));
    const origin = centroid(item.polygon);
    for (const facing of OBLIQUE_FACINGS) {
      const shift = rotateCw({ x: 0, y: -back }, facing);
      const polygon = item.polygon.map((p) => { const q = toLocal(origin, p); return fromLocal(origin, { x: q.x + shift.x, y: q.y + shift.y }); });
      gridPass(item, facing % 180, tilted.photoSpacingM, tilted.lineSpacingM, itemIndex, out, undefined, { polygon, headingDeg: facing, gimbalPitchDeg: -90 + tilt });
    }
  }
  return out;
}

/** Gimbal tilt that aims at a target targetHeightM tall from radiusM away at aglM up. 0 level, -90 straight down. */
export function orbitGimbalDeg(aglM: number, targetHeightM: number, radiusM: number): number {
  const g = -deg(Math.atan2(aglM - targetHeightM, Math.max(0, radiusM)));
  return Math.min(0, Math.max(-90, g));
}

/** Laps an orbit may fly. */
export const ORBIT_MAX_LAPS = 10;
export const ORBIT_MIN_ARC_DEG = 30;

/** The orbit's laps (1 to 10) and arc (30 to 360 degrees), with defaults for older files. */
export function orbitShape(item: Pick<OrbitItem, "laps" | "arcDeg">): { laps: number; arcDeg: number; full: boolean } {
  const laps = Math.min(ORBIT_MAX_LAPS, Math.max(1, Math.round(item.laps != null && Number.isFinite(item.laps) ? item.laps : 1)));
  const arcDeg = Math.min(360, Math.max(ORBIT_MIN_ARC_DEG, item.arcDeg != null && Number.isFinite(item.arcDeg) ? item.arcDeg : 360));
  return { laps, arcDeg, full: arcDeg >= 360 - 1e-6 };
}

/**
 * Orbit: photo spots round the centre, `points` per full circle, facing the centre (or a POI).
 * Full circle: laps x points spots going the same way round. Partial arc (arcDeg under 360): spots from startAngleDeg
 * across arcDeg with the same spacing (both ends included), flown back and forth `laps` times.
 * Spiral: with endRadiusM or endAglM set differently, radius and height change evenly with the angle flown, from the
 * start values at the first spot to the end values at the last (a full-circle spiral adds a closing spot to reach them).
 * Tilt: aimed at the POI when poiId names one, at targetHeightM over the centre with autoGimbal, else gimbalPitchDeg.
 */
function genOrbit(item: OrbitItem, itemIndex: number, pois?: Poi[]): RawWaypoint[] {
  const n = Math.max(1, Math.round(item.points));
  if (n > MAX_WAYPOINTS) tooMany();
  const dir = item.clockwise ? 1 : -1;
  const { laps, arcDeg, full } = orbitShape(item);
  const r0 = item.radiusM, h0 = item.aglM;
  const r1 = item.endRadiusM != null && Number.isFinite(item.endRadiusM) ? Math.max(1, item.endRadiusM) : r0;
  const h1 = item.endAglM != null && Number.isFinite(item.endAglM) ? item.endAglM : h0;
  const spiral = Math.abs(r1 - r0) > 1e-6 || Math.abs(h1 - h0) > 1e-6;
  // Angle from the start (always counted forward; dir turns it) for each spot.
  const angles: number[] = [];
  if (full) {
    const k = n * laps + (spiral ? 1 : 0);
    if (k > MAX_WAYPOINTS) tooMany();
    for (let i = 0; i < k; i++) angles.push((i * 360) / n);
  } else {
    const m = Math.max(1, Math.ceil((arcDeg * n) / 360 - 1e-9));
    if ((m + 1) * laps > MAX_WAYPOINTS) tooMany();
    for (let l = 0; l < laps; l++) {
      for (let j = l === 0 ? 0 : 1; j <= m; j++) angles.push((l % 2 === 0 ? j : m - j) * (arcDeg / m));
    }
  }
  const poi = findPoi(pois, item.poiId);
  const out: RawWaypoint[] = [];
  angles.forEach((a, i) => {
    const f = spiral && angles.length > 1 ? i / (angles.length - 1) : 0;
    const r = r0 + (r1 - r0) * f;
    const agl = h0 + (h1 - h0) * f;
    const bearing = normDeg(item.startAngleDeg + dir * a);
    const p = destination(item.center, bearing, r);
    const w: RawWaypoint = {
      lat: p.lat, lon: p.lon, aglM: agl, speedMps: item.speedMps,
      headingDeg: normDeg(bearing + 180), // look back at the centre
      gimbalPitchDeg: item.gimbalPitchDeg, actions: [{ type: "photo" }], item: itemIndex,
    };
    if (poi) applyFacing(w, poi);
    else if (item.autoGimbal) {
      w.gimbalPitchDeg = orbitGimbalDeg(agl, item.targetHeightM, r);
      w.aim = { at: { lat: item.center.lat, lon: item.center.lon }, heightM: item.targetHeightM };
    }
    out.push(w);
  });
  return out;
}

/** Laps a patrol may fly. */
export const PATROL_MAX_LAPS = 20;

/** The corners one patrol lap passes through, first corner at both ends: around and back, or out and back. */
export function patrolLapCorners(item: Pick<PatrolItem, "path" | "closed">): LatLon[] {
  const p = item.path;
  if (p.length < 2) return p.slice();
  return item.closed ? [...p, p[0]] : [...p, ...p.slice(0, -1).reverse()];
}

/** Length of one patrol lap, metres. */
export function patrolLapM(item: Pick<PatrolItem, "path" | "closed">): number {
  const c = patrolLapCorners(item);
  let d = 0;
  for (let i = 1; i < c.length; i++) d += distanceM(c[i - 1], c[i]);
  return d;
}

/** Laps as a whole number from 1 to 20. */
export function patrolLaps(laps: number): number {
  return Math.min(PATROL_MAX_LAPS, Math.max(1, Math.round(Number.isFinite(laps) ? laps : 1)));
}

/**
 * Patrol: corner to corner, lap after lap (closed: back to the first corner each lap; open: to the end and back).
 * With photoEveryM > 0 each stretch gets evenly spaced photo spots no further apart than that, plus a photo at every
 * corner. Each spot faces the way the drone arrives there (the first spot faces the way it leaves), so the camera looks
 * along the path. With video on, recording starts at the first spot and stops at the last.
 */
function genPatrol(item: PatrolItem, itemIndex: number): RawWaypoint[] {
  if (item.path.length < 2) return [];
  const lap = patrolLapCorners(item);
  const laps = patrolLaps(item.laps);
  const every = Number.isFinite(item.photoEveryM) && item.photoEveryM > 0 ? Math.max(1, item.photoEveryM) : 0;
  const pts: LatLon[] = [lap[0]];
  for (let l = 0; l < laps; l++) {
    for (let i = 1; i < lap.length; i++) {
      const a = lap[i - 1], b = lap[i];
      const len = distanceM(a, b);
      if (len < 0.05) continue; // a repeated corner adds nothing
      const k = every ? Math.max(1, Math.ceil(len / every - 1e-9)) : 1;
      if (pts.length + k > MAX_WAYPOINTS) tooMany();
      for (let j = 1; j <= k; j++) pts.push(j === k ? { lat: b.lat, lon: b.lon } : lerp(a, b, j / k));
    }
  }
  if (pts.length < 2) return [];
  const out: RawWaypoint[] = pts.map((p, i) => {
    const heading = i === 0 ? bearingDeg(pts[0], pts[1]) : bearingDeg(pts[i - 1], p);
    const actions: Action[] = every ? [{ type: "photo" }] : [];
    return {
      lat: p.lat, lon: p.lon, aglM: item.aglM, speedMps: item.speedMps, headingDeg: normDeg(heading),
      gimbalPitchDeg: item.gimbalPitchDeg, actions, item: itemIndex,
    };
  });
  if (item.video) {
    out[0].actions.unshift({ type: "videoStart" });
    out[out.length - 1].actions.push({ type: "videoStop" });
  }
  return out;
}

/**
 * Facade: start and end lie on the wall, and the wall is on the right when walking from start to end.
 * So the drone flies a line distanceM to the LEFT of the wall (bearing - 90) and faces right (bearing + 90), at the wall.
 */
function genFacade(item: FacadeItem, drone: DroneKind, itemIndex: number): RawWaypoint[] {
  if (item.shape === "circle" && item.center) return genFacadeCircle(item, item.center, drone, itemIndex);
  const wallBearing = bearingDeg(item.start, item.end);
  const wallLen = distanceM(item.start, item.end);
  const dist = Math.max(0.5, item.distanceM);
  const a = destination(item.start, wallBearing - 90, dist);
  const b = destination(item.end, wallBearing - 90, dist);
  const heading = normDeg(wallBearing + 90);
  // Level photo of a wall dist metres away: width across the wall, height up the wall.
  const { hStep, lo, hi, rows } = facadeSteps(item, drone);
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

/** Fewest photos round a circular facade row. */
export const FACADE_CIRCLE_MIN_PHOTOS = 8;

/** Rows and photos per row of a facade, from the overlaps and the distance (same maths for both facade shapes). */
function facadeSteps(item: FacadeItem, drone: DroneKind): { hStep: number; vStep: number; lo: number; hi: number; rows: number } {
  const dist = Math.max(0.5, item.distanceM);
  const fp = footprintM(dist, drone);
  const hStep = fp.widthM * (1 - Math.min(95, Math.max(0, item.frontOverlapPct)) / 100);
  const vStep = fp.heightM * (1 - Math.min(95, Math.max(0, item.sideOverlapPct)) / 100);
  const lo = Math.min(item.minAglM, item.maxAglM);
  const hi = Math.max(item.minAglM, item.maxAglM);
  const rows = hi - lo < 1e-6 ? 0 : Math.max(1, Math.ceil((hi - lo) / vStep - 1e-9));
  return { hStep, vStep, lo, hi, rows };
}

/** Photos per row round a circular facade: the surface's circumference over the photo step, at least 8. */
export function facadeCirclePhotos(item: FacadeItem, drone: DroneKind): number {
  const { hStep } = facadeSteps(item, drone);
  const R = Math.max(0.5, item.radiusM ?? 10);
  return Math.max(FACADE_CIRCLE_MIN_PHOTOS, Math.ceil((2 * Math.PI * R) / Math.max(0.1, hStep) - 1e-9));
}

/**
 * Circular facade (towers, tanks, headframes): rows of photos all the way round, distanceM out from the surface
 * (radiusM + distanceM from the centre), camera level and facing the centre. Bottom row first, starting north; rows go
 * round the other way each time, so each climb to the next row is straight up.
 */
function genFacadeCircle(item: FacadeItem, center: LatLon, drone: DroneKind, itemIndex: number): RawWaypoint[] {
  const { lo, hi, rows } = facadeSteps(item, drone);
  const per = facadeCirclePhotos(item, drone);
  if ((rows + 1) * per > MAX_WAYPOINTS) tooMany();
  const flyR = Math.max(0.5, item.radiusM ?? 10) + Math.max(0.5, item.distanceM);
  const out: RawWaypoint[] = [];
  for (let r = 0; r <= rows; r++) {
    const agl = rows === 0 ? lo : lo + ((hi - lo) * r) / rows;
    for (let c = 0; c < per; c++) {
      const k = r % 2 === 0 ? c : per - 1 - c;
      const bearing = normDeg((k * 360) / per);
      const p = destination(center, bearing, flyR);
      out.push({
        lat: p.lat, lon: p.lon, aglM: agl, speedMps: item.speedMps, headingDeg: normDeg(bearing + 180),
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
    const prevSpot = out.length ? out[out.length - 1] : null;
    // A turn-and-shoot spot (panorama, inspection) is never split: it's a turn in place.
    if (prev && !(prevSpot && isTurnSpot(prevSpot, p))) {
      const d = distanceM(prev, p);
      const k = Math.ceil(d / maxLegM - 1e-9);
      for (let j = 1; j < k; j++) {
        const t = j / k;
        const q = lerp(prev, p, t);
        out.push({
          lat: q.lat, lon: q.lon,
          aglM: prevAgl === null ? p.aglM : prevAgl + (p.aglM - prevAgl) * t,
          speedMps: p.speedMps, headingDeg: p.headingDeg, gimbalPitchDeg: p.gimbalPitchDeg,
          actions: [], item: p.item, added: "split",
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

/** The whole route: every shape in order, speeds kept under the chosen drone's top speed, long legs split. */
export function generateRoute(plan: Plan): RawWaypoint[] {
  const raw: RawWaypoint[] = [];
  plan.items.forEach((item, i) => {
    // Each shape starts from where the last one ended (the takeoff for the first).
    const start = raw.length ? raw[raw.length - 1] : plan.takeoff ?? undefined;
    for (const w of generateItem(item, plan.drone, i, start, plan.pois)) raw.push(w);
  });
  const top = maxSpeedMps(plan.drone);
  const capped = raw.map((w) => ({ ...w, speedMps: Math.min(top, Math.max(0.1, w.speedMps || top)) }));
  return splitLongLegs(capped, plan.settings.maxLegM, plan.takeoff ?? undefined);
}
