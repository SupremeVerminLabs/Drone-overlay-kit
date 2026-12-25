// Safe start: before the first leg, the drone climbs straight up over the takeoff point to a set height, and only then
// moves toward the first spot. A takeoff in a clearing among trees would otherwise climb at an angle on the way out and
// could hit the trees. Pure route maths; the drone app flies the climb as its first reviewed leg.
import type { LatLon, RouteWaypoint } from "./types";
import { APP_MAX_ALT_M } from "./types";
import { distanceM } from "./geo";

/** Default safe start height above the takeoff point, metres (164 ft: above most trees). */
export const DEFAULT_SAFE_START_M = 50;
export const MIN_SAFE_START_M = 5;
/** A first spot this close to the takeoff (horizontally) is already a straight climb: no climb spot is added. */
export const STRAIGHT_UP_M = 2;

export interface SafeStartResult {
  route: RouteWaypoint[];
  /** Height of the climb above the takeoff point, metres, or null when no climb spot was added. */
  climbM: number | null;
  /** Plain spots on the way out raised to the climb height. */
  raised: number;
}

/** A safe start height from saved JSON: null = off, undefined = the default. */
export function parseSafeStart(v: unknown): number | null | undefined {
  if (v === null) return null;
  if (typeof v !== "number" || !Number.isFinite(v)) return undefined;
  return Math.min(APP_MAX_ALT_M, Math.max(MIN_SAFE_START_M, v));
}

/**
 * Adds a climb spot straight above the takeoff, at the safe start height or the first spot's height if that is higher,
 * and raises the plain spots on the way out to the first real spot (long-leg or terrain spots) to at least that height,
 * so the drone stays up until it reaches the first spot. safeStartM null = off. Indexes are renumbered.
 */
export function addSafeStart(route: RouteWaypoint[], takeoff: LatLon | null, takeoffGroundM: number | null, safeStartM: number | null | undefined): SafeStartResult {
  const none: SafeStartResult = { route, climbM: null, raised: 0 };
  if (!takeoff || route.length === 0 || safeStartM == null) return none;
  const first = route[0];
  if (distanceM(takeoff, first) < STRAIGHT_UP_M) return none; // the first spot is already straight up
  const climbM = Math.min(APP_MAX_ALT_M, Math.max(safeStartM, first.altM));
  const climb: RouteWaypoint = {
    lat: takeoff.lat, lon: takeoff.lon, index: 0, item: first.item, added: "climb",
    altM: climbM, aglM: climbM, groundM: takeoffGroundM, heightRef: first.heightRef,
    speedMps: first.speedMps, headingDeg: null, gimbalPitchDeg: first.gimbalPitchDeg, actions: [],
  };
  let raised = 0;
  const rest = route.map((w) => ({ ...w }));
  for (const w of rest) {
    if (w.added !== "split" && w.added !== "terrain") break;
    if (w.altM < climbM) { const d = climbM - w.altM; w.altM += d; w.aglM += d; raised++; }
  }
  const out = [climb, ...rest].map((w, i) => ({ ...w, index: i }));
  return { route: out, climbM, raised };
}
