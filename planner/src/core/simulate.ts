// Playback of a route, for the preview bar under the map. Purely visual: it never talks to a drone.
// buildTimeline turns the route into moving and waiting segments; stateAt says where the drone is at a given second.
// "app" pace matches core/estimate.ts appTimeS exactly (the drone app's own pace: each leg at 2 m/s across or 1 m/s up
// and down, whichever is slower, then 15 s at each spot it stops at (core/estimate.ts stopsAt) plus any hover). "planned" pace flies each leg at its planned speed
// (climbs at 3 m/s), 2 s per photo plus hovers, and stops at the last spot (no return or landing shown).
import type { DroneKind, LatLon, RouteWaypoint } from "./types";
import { APP_HORIZONTAL_MPS, APP_LEVEL_M, APP_SECONDS_PER_WAYPOINT, APP_VERTICAL_MPS, BATTERY_BUDGET_SHARE, CLIMB_MPS, SECONDS_PER_PHOTO, stopsAt } from "./estimate";
import { cameraSpec, halfFovTangents } from "./camera";
import { bearingDeg, distanceM, lerp, rad, type XY } from "./geo";

export type Pace = "app" | "planned";

interface Node { p: LatLon; altM: number; headingDeg: number; gimbalPitchDeg: number }

export interface SimSegment {
  kind: "move" | "spot";
  t0: number;
  t1: number;
  from: Node;
  to: Node;
  /** Route index of the spot being flown to (move) or waited at (spot). */
  spot: number;
  /** For a spot: seconds of hover in it (the rest is the app's per-spot time or photo time). */
  hoverS: number;
}

export interface Timeline {
  segments: SimSegment[];
  totalS: number;
  /** One battery's planning budget (70 % of the rated flight time), seconds. */
  budgetS: number;
  spots: number;
  pace: Pace;
}

const hoverOf = (w: RouteWaypoint) => w.actions.reduce((s, a) => s + (a.type === "hover" ? Math.max(0, a.seconds || 0) : 0), 0);
const photosOf = (w: RouteWaypoint) => w.actions.filter((a) => a.type === "photo").length;

export function buildTimeline(route: RouteWaypoint[], takeoff: LatLon | null, drone: DroneKind, pace: Pace): Timeline {
  const budgetS = BATTERY_BUDGET_SHARE * cameraSpec(drone).ratedFlightMin * 60;
  const segments: SimSegment[] = [];
  let t = 0;
  // Facing at each spot: its own, else the direction of the leg into it, else the last one.
  let lastHeading = 0;
  const nodes: Node[] = route.map((w, i) => {
    const prev: LatLon | null = i > 0 ? route[i - 1] : takeoff;
    let legBearing: number | null = null;
    if (prev && distanceM(prev, w) > 0.5) legBearing = bearingDeg(prev, w);
    const h = w.headingDeg ?? legBearing ?? lastHeading;
    lastHeading = h;
    return { p: { lat: w.lat, lon: w.lon }, altM: w.altM, headingDeg: h, gimbalPitchDeg: w.gimbalPitchDeg };
  });
  let prev: Node | null = takeoff && route.length
    ? { p: takeoff, altM: 0, headingDeg: nodes[0].headingDeg, gimbalPitchDeg: nodes[0].gimbalPitchDeg }
    : null;
  route.forEach((w, i) => {
    const to = nodes[i];
    if (prev) {
      const hM = distanceM(prev.p, to.p);
      const vM = Math.abs(to.altM - prev.altM);
      let d: number;
      if (pace === "app" && vM > APP_LEVEL_M) {
        // The app climbs straight up before it moves across, and moves across before it comes down.
        const up = to.altM > prev.altM;
        const mid: Node = up ? { ...prev, altM: to.altM } : { ...to, altM: prev.altM };
        const d1 = up ? vM / APP_VERTICAL_MPS : hM / APP_HORIZONTAL_MPS;
        const d2 = up ? hM / APP_HORIZONTAL_MPS : vM / APP_VERTICAL_MPS;
        segments.push({ kind: "move", t0: t, t1: t + d1, from: prev, to: mid, spot: i, hoverS: 0 });
        segments.push({ kind: "move", t0: t + d1, t1: t + d1 + d2, from: mid, to, spot: i, hoverS: 0 });
        t += d1 + d2;
        d = -1;
      } else if (pace === "app") d = Math.max(hM / APP_HORIZONTAL_MPS, vM / APP_VERTICAL_MPS);
      else {
        const v = w.speedMps > 0 ? w.speedMps : 3;
        d = i === 0 && takeoff ? vM / CLIMB_MPS + hM / v : Math.max(hM / v, vM / CLIMB_MPS);
      }
      if (d >= 0) {
        segments.push({ kind: "move", t0: t, t1: t + d, from: prev, to, spot: i, hoverS: 0 });
        t += d;
      }
    }
    const hover = hoverOf(w);
    // the app stops only where the plan asks for something; other spots are flown through
    const wait = (pace === "app" ? (stopsAt(route, i) ? APP_SECONDS_PER_WAYPOINT : 0) : SECONDS_PER_PHOTO * photosOf(w)) + hover;
    segments.push({ kind: "spot", t0: t, t1: t + wait, from: to, to, spot: i, hoverS: hover });
    t += wait;
    prev = to;
  });
  return { segments, totalS: t, budgetS, spots: route.length, pace };
}

export interface SimState {
  t: number;
  totalS: number;
  remainingS: number;
  pos: LatLon;
  /** Height above the takeoff point, metres. */
  altM: number;
  headingDeg: number;
  gimbalPitchDeg: number;
  /** Route index of the spot being flown to or waited at (-1 when the route is empty). */
  spot: number;
  phase: "move" | "spot" | "done" | "empty";
  /** Share of one battery's planning budget used so far (1 = one full budget). */
  batteryUsed: number;
  /** In a spot: seconds of hover still to go in it (0 when none). */
  hoverLeftS: number;
}

/** Where the drone is t seconds into the timeline (t is held between 0 and the end). */
export function stateAt(tl: Timeline, tIn: number): SimState {
  const segs = tl.segments;
  if (segs.length === 0) {
    return { t: 0, totalS: 0, remainingS: 0, pos: { lat: 0, lon: 0 }, altM: 0, headingDeg: 0, gimbalPitchDeg: 0, spot: -1, phase: "empty", batteryUsed: 0, hoverLeftS: 0 };
  }
  const t = Math.min(tl.totalS, Math.max(0, Number.isFinite(tIn) ? tIn : 0));
  // First segment that ends at or after t (binary search; zero-length segments are skipped over naturally).
  let lo = 0, hi = segs.length - 1;
  while (lo < hi) {
    const mid = (lo + hi) >> 1;
    if (segs[mid].t1 < t) lo = mid + 1; else hi = mid;
  }
  const s = segs[lo];
  const dur = s.t1 - s.t0;
  const f = dur > 0 ? Math.min(1, Math.max(0, (t - s.t0) / dur)) : 1;
  const done = t >= tl.totalS;
  const pos = s.kind === "move" ? lerp(s.from.p, s.to.p, f) : s.to.p;
  const altM = s.kind === "move" ? s.from.altM + (s.to.altM - s.from.altM) * f : s.to.altM;
  // Facing: the spot ahead's (its own, or the direction of travel into it).
  const headingDeg = s.to.headingDeg;
  const hoverLeftS = s.kind === "spot" && s.hoverS > 0 ? Math.min(s.hoverS, s.t1 - t) : 0;
  return {
    t, totalS: tl.totalS, remainingS: tl.totalS - t, pos, altM, headingDeg,
    gimbalPitchDeg: s.to.gimbalPitchDeg, spot: s.spot, phase: done ? "done" : s.kind,
    batteryUsed: tl.budgetS > 0 ? t / tl.budgetS : 0, hoverLeftS,
  };
}

export interface Footprint {
  /** Corners in metres east (x) and north (y) of the drone: near-left, near-right, far-right, far-left. */
  corners: XY[];
  /** True when the top of the picture reaches the horizon, so the far edge was cut at maxRangeM. */
  clipped: boolean;
}

/**
 * The ground a photo covers from heightM above flat ground, with the gimbal at pitchDeg (-90 down .. 0 level) and the
 * drone facing headingDeg. Straight down it is the usual rectangle (core/camera.ts footprintM); tilted it is a
 * trapezoid, wider at the far edge. The far edge is cut at maxRangeM where it would reach the horizon.
 */
export function cameraFootprint(heightM: number, pitchDeg: number, headingDeg: number, drone: DroneKind, maxRangeM = 500): Footprint {
  const H = Math.max(0, heightM);
  const th = rad(Math.min(90, Math.max(0, -pitchDeg)));
  const { tanH, tanV } = halfFovTangents(drone);
  const psi = rad(headingDeg);
  const F = { x: Math.sin(psi), y: Math.cos(psi) }; // forward, east/north
  const R = { x: Math.cos(psi), y: -Math.sin(psi) }; // right
  let clipped = false;
  const corner = (a: number, b: number): XY => {
    const dF = Math.cos(th) + b * tanV * Math.sin(th);
    const dR = a * tanH;
    const dZ = -Math.sin(th) + b * tanV * Math.cos(th);
    let f: number, r: number;
    const flat = Math.hypot(dF, dR) || 1;
    if (dZ < -1e-6 && H > 0) {
      const k = H / -dZ;
      f = dF * k; r = dR * k;
      if (Math.hypot(f, r) > maxRangeM) { f = (dF / flat) * maxRangeM; r = (dR / flat) * maxRangeM; clipped = true; }
    } else if (H > 0) {
      f = (dF / flat) * maxRangeM; r = (dR / flat) * maxRangeM; clipped = true;
    } else { f = 0; r = 0; }
    return { x: F.x * f + R.x * r, y: F.y * f + R.y * r };
  };
  return { corners: [corner(-1, -1), corner(1, -1), corner(1, 1), corner(-1, 1)], clipped };
}
