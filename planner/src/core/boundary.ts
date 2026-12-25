// Review boundary: a horizontal circle the pilot wants the whole route to stay inside. A planning check only: nothing in
// a mission file can keep the drone inside a circle in flight.
import type { LatLon, Plan, ReviewBoundary, RouteWaypoint } from "./types";
import { bearingDeg, destination, distanceM, lerp, normDeg } from "./geo";

/** 100 ft. */
export const DEFAULT_REVIEW_RADIUS_M = 30.48;
/**
 * A point counts as inside when it is no further than the radius plus this. 1 cm covers the file's coordinate rounding
 * (7 decimals of a degree is about 1.1 cm), so saving and reopening a plan can't flip a spot from inside to outside.
 */
export const BOUNDARY_TOLERANCE_M = 0.01;
/** Legs are looked at every this many metres, plus both ends. */
export const BOUNDARY_STEP_M = 1;

export interface BoundaryLeg {
  /** -1 = the takeoff point; route.length = back at the takeoff (return home). */
  fromIndex: number;
  toIndex: number;
  /** Furthest point of this leg from the centre, metres, and where it is. */
  maxM: number;
  at: LatLon;
  /** "straight": the straight leg the drone app flies. "arc": the orbit's own circle between two orbit spots. */
  kind: "straight" | "arc";
  /** Stretches outside the circle, as lines for the map. Empty when the leg stays inside. */
  outside: LatLon[][];
}

export interface BoundaryResult {
  center: LatLon;
  radiusM: number;
  /** Furthest planned point from the centre over every leg, metres. */
  maxM: number;
  at: LatLon | null;
  legs: BoundaryLeg[];
  /** Legs that leave the circle. */
  outsideLegs: BoundaryLeg[];
  /** 0-based route spots outside the circle. */
  spotsOutside: number[];
  /** Whether the takeoff point itself is outside. */
  takeoffOutside: boolean;
}

export const isInside = (d: number, radiusM: number) => d <= radiusM + BOUNDARY_TOLERANCE_M;

/** Samples of a straight line, every stepM metres plus both ends. */
function straight(a: LatLon, b: LatLon, stepM: number): LatLon[] {
  const n = Math.max(1, Math.ceil(distanceM(a, b) / stepM));
  const out: LatLon[] = [];
  for (let j = 0; j <= n; j++) out.push(lerp(a, b, j / n));
  return out;
}

/**
 * Samples of the orbit circle from a to b, going the orbit's way round. null when a and b aren't both on the circle
 * (a plain spot added on a long leg into the orbit) or the arc would be more than half the circle.
 */
function orbitArc(a: LatLon, b: LatLon, center: LatLon, radiusM: number, clockwise: boolean, stepM: number): LatLon[] | null {
  if (Math.abs(distanceM(a, center) - radiusM) > 0.5 || Math.abs(distanceM(b, center) - radiusM) > 0.5) return null;
  const ba = bearingDeg(center, a), bb = bearingDeg(center, b);
  const sweep = clockwise ? normDeg(bb - ba) : -normDeg(ba - bb);
  if (Math.abs(sweep) < 1e-6 || Math.abs(sweep) > 180 + 1e-6) return null;
  const arcLen = (Math.abs(sweep) * Math.PI * radiusM) / 180;
  const n = Math.max(2, Math.ceil(arcLen / stepM));
  const out: LatLon[] = [];
  for (let j = 0; j <= n; j++) out.push(j === 0 ? a : j === n ? b : destination(center, ba + (sweep * j) / n, radiusM));
  return out;
}

function legResult(pts: LatLon[], b: ReviewBoundary, fromIndex: number, toIndex: number, kind: BoundaryLeg["kind"]): BoundaryLeg {
  let maxM = -1;
  let at = pts[0];
  const outside: LatLon[][] = [];
  let run: LatLon[] | null = null;
  pts.forEach((p, i) => {
    const d = distanceM(b.center, p);
    if (d > maxM) { maxM = d; at = p; }
    if (!isInside(d, b.radiusM)) {
      if (!run) { run = i > 0 ? [pts[i - 1], p] : [p]; outside.push(run); } else run.push(p);
    } else if (run) { run.push(p); run = null; }
  });
  // A single outside sample at the very start still needs two points to draw.
  for (const r of outside) if (r.length === 1) r.push(r[0]);
  return { fromIndex, toIndex, maxM, at, kind, outside };
}

/**
 * Checks every leg of the route against the boundary: the leg from takeoff, each spot-to-spot leg (plain spots added
 * for long legs or terrain included, since they are route spots), and the flight back to the takeoff when the plan
 * asks to return home. Each straight leg is sampled along its length. Where two spots in a row belong to the same
 * orbit and both lie on its circle, the orbit's own arc between them is checked too: the drone app flies the straight
 * chord, but the circle is what the shape describes, and an arc can bulge past the boundary while both ends are inside.
 */
export function checkBoundary(route: RouteWaypoint[], takeoff: LatLon | null, plan: Plan, boundary: ReviewBoundary, stepM = BOUNDARY_STEP_M): BoundaryResult {
  const step = stepM > 0 ? stepM : BOUNDARY_STEP_M;
  const legs: BoundaryLeg[] = [];
  const pts: Array<{ p: LatLon; index: number; item: number | null }> = route.map((w) => ({ p: w, index: w.index, item: w.item }));
  if (takeoff) pts.unshift({ p: takeoff, index: -1, item: null });
  if (takeoff && route.length && plan.settings.finishAction === "returnHome") pts.push({ p: takeoff, index: route.length, item: null });
  if (pts.length === 1) legs.push(legResult([pts[0].p], boundary, pts[0].index, pts[0].index, "straight"));
  const onCircle = (p: LatLon, c: LatLon, r: number) => Math.abs(distanceM(p, c) - r) <= 0.5;
  // The last spot on its orbit's circle, so plain spots added inside a leg (terrain or long-leg spots, on the chord)
  // don't hide the arc between the two circle spots either side of them.
  let lastOn: { p: LatLon; index: number; item: number } | null = null;
  for (let i = 0; i < pts.length; i++) {
    const b = pts[i];
    if (i > 0) legs.push(legResult(straight(pts[i - 1].p, b.p, step), boundary, pts[i - 1].index, b.index, "straight"));
    const it = b.item != null ? plan.items[b.item] : undefined;
    if (!it || it.type !== "orbit") { lastOn = null; continue; }
    if (lastOn && lastOn.item !== b.item) lastOn = null;
    if (!onCircle(b.p, it.center, it.radiusM)) continue; // an added spot on the chord: keep looking for the next circle spot
    if (lastOn) {
      const arc = orbitArc(lastOn.p, b.p, it.center, it.radiusM, it.clockwise, step);
      if (arc) legs.push(legResult(arc, boundary, lastOn.index, b.index, "arc"));
    }
    lastOn = { p: b.p, index: b.index, item: b.item as number };
  }
  let maxM = 0;
  let at: LatLon | null = null;
  for (const l of legs) if (l.maxM > maxM || at === null) { maxM = Math.max(0, l.maxM); at = l.at; }
  return {
    center: boundary.center, radiusM: boundary.radiusM, maxM, at, legs,
    outsideLegs: legs.filter((l) => l.outside.length > 0),
    spotsOutside: route.filter((w) => !isInside(distanceM(boundary.center, w), boundary.radiusM)).map((w) => w.index),
    takeoffOutside: !!takeoff && !isInside(distanceM(boundary.center, takeoff), boundary.radiusM),
  };
}

/** A circle as a closed ring of points, for the map. */
export function circleRing(center: LatLon, radiusM: number, n = 96): LatLon[] {
  const out: LatLon[] = [];
  for (let i = 0; i <= n; i++) out.push(destination(center, (360 * i) / n, radiusM));
  return out;
}

/** A sane boundary from saved JSON, or null. */
export function parseBoundary(v: unknown): ReviewBoundary | null {
  if (!v || typeof v !== "object") return null;
  const o = v as Record<string, unknown>;
  const c = o.center as Record<string, unknown> | undefined;
  const r = o.radiusM;
  if (!c || typeof c.lat !== "number" || typeof c.lon !== "number" || !Number.isFinite(c.lat) || !Number.isFinite(c.lon)) return null;
  if (Math.abs(c.lat) > 90 || Math.abs(c.lon) > 180) return null;
  if (typeof r !== "number" || !Number.isFinite(r) || r < 1 || r > 20000) return null;
  return { center: { lat: c.lat, lon: c.lon }, radiusM: r };
}
