// Fixes each spot's height against the ground (terrain follow) and checks how close each straight leg comes to the ground.
import type { ElevationFn, LatLon, RawWaypoint, RouteWaypoint } from "./types";
import { distanceM, lerp } from "./geo";

/**
 * Gives each spot its altM (height above the planned takeoff point, which is what the drone flies) and groundM.
 * With terrain follow on and both ground heights known: altM = ground here - ground at takeoff + aglM.
 * Otherwise altM = aglM. groundM is filled whenever the ground height is known.
 */
export function applyHeights(raw: RawWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null, terrainFollow: boolean): RouteWaypoint[] {
  const takeoffGround = takeoff && elev ? elev(takeoff) : null;
  return raw.map((w, index) => {
    const g = elev ? elev(w) : null;
    const groundM = g != null && Number.isFinite(g) ? g : null;
    const altM = terrainFollow && groundM != null && takeoffGround != null ? groundM - takeoffGround + w.aglM : w.aglM;
    return { ...w, actions: w.actions.map((a) => ({ ...a })), index, altM, groundM };
  });
}

export interface LegClearance {
  /** 0 for the first leg (from takeoff when there is one). */
  leg: number;
  /** -1 = the takeoff point. */
  fromIndex: number;
  toIndex: number;
  /** Lowest height above the ground along the leg, metres, or null when the ground is unknown. */
  minClearanceM: number | null;
  /** Where that lowest point is. */
  at: LatLon;
}

interface Node { p: LatLon; altM: number; index: number }

function nodes(route: RouteWaypoint[], takeoff: LatLon | null): Node[] {
  const list: Node[] = route.map((w) => ({ p: { lat: w.lat, lon: w.lon }, altM: w.altM, index: w.index }));
  if (takeoff) list.unshift({ p: takeoff, altM: 0, index: -1 });
  return list;
}

/**
 * For each straight leg (takeoff to first spot, then spot to spot), the lowest height above the ground.
 * The drone's height is blended in a straight line between the leg's ends; the ground is looked up every stepM metres.
 * The takeoff point itself is skipped (the drone is on the ground there by definition).
 * Ground heights are relative to sea level, so the takeoff ground height must be known; otherwise every leg is null.
 */
export function legClearances(route: RouteWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null, stepM = 10): LegClearance[] {
  const ns = nodes(route, takeoff);
  const takeoffGround = takeoff && elev ? elev(takeoff) : null;
  const step = stepM > 0 ? stepM : 10;
  const out: LegClearance[] = [];
  for (let i = 1; i < ns.length; i++) {
    const a = ns[i - 1];
    const b = ns[i];
    const len = distanceM(a.p, b.p);
    const n = Math.max(1, Math.ceil(len / step));
    let min: number | null = null;
    let at: LatLon = b.p;
    if (elev && takeoffGround != null) {
      for (let j = a.index === -1 ? 1 : 0; j <= n; j++) {
        const t = j / n;
        const p = lerp(a.p, b.p, t);
        const g = elev(p);
        if (g == null || !Number.isFinite(g)) continue;
        const clearance = takeoffGround + a.altM + (b.altM - a.altM) * t - g;
        if (min === null || clearance < min) { min = clearance; at = p; }
      }
    }
    out.push({ leg: i - 1, fromIndex: a.index, toIndex: b.index, minClearanceM: min, at });
  }
  return out;
}

export interface ProfileSample {
  /** Distance flown from the start of the route (the takeoff when set), metres. */
  distM: number;
  groundM: number | null;
  /** Drone height above sea level when the takeoff ground height is known, else above the takeoff point. */
  droneM: number;
}

/** Samples along the whole route, every stepM metres plus every spot, for a height chart. */
export function profile(route: RouteWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null, stepM = 10): ProfileSample[] {
  const ns = nodes(route, takeoff);
  if (ns.length === 0) return [];
  const takeoffGround = takeoff && elev ? elev(takeoff) : null;
  const base = takeoffGround ?? 0;
  const ground = (p: LatLon) => {
    const g = elev ? elev(p) : null;
    return g != null && Number.isFinite(g) ? g : null;
  };
  const step = stepM > 0 ? stepM : 10;
  const out: ProfileSample[] = [{ distM: 0, groundM: ground(ns[0].p), droneM: base + ns[0].altM }];
  let dist = 0;
  for (let i = 1; i < ns.length; i++) {
    const a = ns[i - 1];
    const b = ns[i];
    const len = distanceM(a.p, b.p);
    const n = Math.max(1, Math.ceil(len / step));
    for (let j = 1; j <= n; j++) {
      const t = j / n;
      out.push({ distM: dist + len * t, groundM: ground(lerp(a.p, b.p, t)), droneM: base + a.altM + (b.altM - a.altM) * t });
    }
    dist += len;
  }
  return out;
}
