// Fixes each spot's height against the ground (terrain follow), checks how close each straight leg comes to the ground,
// says which parts of the route have no ground data, and adds terrain spots inside legs where the ground bends.
// Wording rule for everything built on this: a sampled profile is a planning check, never a guarantee of clearance.
import type { ElevationFn, LatLon, RawWaypoint, RouteWaypoint } from "./types";
import { APP_MAX_WAYPOINTS } from "./types";
import { distanceM, lerp } from "./geo";
import { isTurnSpot } from "./shapes";

/** Ground height or null; NaN and Infinity count as unknown. 0 m (sea level) is a real height. */
function groundAt(elev: ElevationFn | null, p: LatLon): number | null {
  if (!elev) return null;
  const g = elev(p);
  return g != null && Number.isFinite(g) ? g : null;
}

/**
 * Gives each spot its altM (height above the planned takeoff point, which is what the drone flies) and groundM.
 *
 * All or nothing, so a route never mixes ground-corrected and uncorrected heights:
 * - terrain follow on and the ground known at the takeoff and at every spot: altM = ground here - ground at takeoff
 *   + aglM, heightRef "terrain";
 * - otherwise (terrain follow off, or on but any ground height missing): altM = aglM for every spot, heightRef "launch".
 *   With terrain follow on, that route is only a draft: buildMissionFile refuses to save it (see missionFile.ts).
 * groundM is filled whenever the ground height is known, either way.
 */
export function applyHeights(raw: RawWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null, terrainFollow: boolean): RouteWaypoint[] {
  const takeoffGround = takeoff ? groundAt(elev, takeoff) : null;
  const grounds = raw.map((w) => groundAt(elev, w));
  const complete = terrainFollow && takeoffGround != null && grounds.every((g) => g != null);
  return raw.map((w, index) => {
    const groundM = grounds[index];
    const altM = complete ? (groundM as number) - (takeoffGround as number) + w.aglM : w.aglM;
    return { ...w, actions: w.actions.map((a) => ({ ...a })), index, altM, groundM, heightRef: complete ? "terrain" : "launch" };
  });
}

export interface LegClearance {
  /** 0 for the first leg (from takeoff when there is one). */
  leg: number;
  /** -1 = the takeoff point. */
  fromIndex: number;
  toIndex: number;
  /** Lowest height above the ground along the leg's sampled points, metres, or null when no point could be sampled. */
  minClearanceM: number | null;
  /** Where that lowest point is. */
  at: LatLon;
  /** Straight length of the leg, metres. */
  lengthM: number;
  /** Ground looked up at both ends of the leg (the takeoff end counts when the takeoff ground is known). */
  endpointsKnown: boolean;
  /** Ground points looked up between the ends (the ends themselves not counted), and how many of them had no data. */
  interiorSamples: number;
  interiorMissing: number;
  /** Stretches of the leg with no ground data, as [from, to] metres from the leg's start. Empty when fully sampled. */
  unsampled: Array<[number, number]>;
}

interface Node { p: LatLon; altM: number; index: number }

function nodes(route: RouteWaypoint[], takeoff: LatLon | null): Node[] {
  const list: Node[] = route.map((w) => ({ p: { lat: w.lat, lon: w.lon }, altM: w.altM, index: w.index }));
  if (takeoff) list.unshift({ p: takeoff, altM: 0, index: -1 });
  return list;
}

/**
 * For each straight leg (takeoff to first spot, then spot to spot), the lowest height above the ground at the points
 * looked up, and which stretches had no ground data. The drone's height is blended in a straight line between the
 * leg's ends; the ground is looked up every stepM metres. The takeoff point itself is skipped for the clearance (the
 * drone is on the ground there by definition), but counts as an end for endpointsKnown.
 * Ground heights are relative to sea level, so the takeoff ground height must be known for any clearance; otherwise
 * every leg is null. Ground between samples (trees, wires, a narrow gully) is never seen: this is a planning check.
 */
export function legClearances(route: RouteWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null, stepM = 10): LegClearance[] {
  const ns = nodes(route, takeoff);
  const takeoffGround = takeoff ? groundAt(elev, takeoff) : null;
  const step = stepM > 0 ? stepM : 10;
  const out: LegClearance[] = [];
  for (let i = 1; i < ns.length; i++) {
    const a = ns[i - 1];
    const b = ns[i];
    const len = distanceM(a.p, b.p);
    const n = Math.max(1, Math.ceil(len / step));
    let min: number | null = null;
    let at: LatLon = b.p;
    const known: boolean[] = [];
    for (let j = 0; j <= n; j++) {
      const t = j / n;
      const p = lerp(a.p, b.p, t);
      const g = groundAt(elev, p);
      known.push(g != null);
      if (g == null || takeoffGround == null) continue;
      if (a.index === -1 && j === 0) continue;
      const clearance = takeoffGround + a.altM + (b.altM - a.altM) * t - g;
      if (min === null || clearance < min) { min = clearance; at = p; }
    }
    // Unsampled stretches: each missing sample covers half a step either side (clipped to the leg).
    const unsampled: Array<[number, number]> = [];
    for (let j = 0; j <= n; j++) {
      if (known[j]) continue;
      const from = Math.max(0, ((j - 0.5) / n) * len);
      const to = Math.min(len, ((j + 0.5) / n) * len);
      const last = unsampled[unsampled.length - 1];
      if (last && from <= last[1] + 1e-9) last[1] = to; else unsampled.push([from, to]);
    }
    const interior = known.slice(1, -1);
    out.push({
      leg: i - 1, fromIndex: a.index, toIndex: b.index, minClearanceM: takeoffGround == null ? null : min, at,
      lengthM: len, endpointsKnown: known[0] && known[n], interiorSamples: interior.length,
      interiorMissing: interior.filter((k) => !k).length, unsampled,
    });
  }
  return out;
}

/** Where ground data is missing, in words a pilot can act on. */
export interface TerrainGaps {
  takeoffKnown: boolean;
  /** 0-based route indexes with no ground height. */
  missingSpots: number[];
  /** Legs with unsampled stretches between their ends (the ends alone don't show a ridge or a gully). */
  partialLegs: Array<{ fromIndex: number; toIndex: number; unsampledM: number; lengthM: number }>;
  /** Every ground point looked up (takeoff, spots and leg interiors) and how many had no data. */
  samples: number;
  missing: number;
}

export function terrainGaps(route: RouteWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null, clearances: LegClearance[]): TerrainGaps {
  const takeoffKnown = !!takeoff && groundAt(elev, takeoff) != null;
  const missingSpots = route.filter((w) => w.groundM == null).map((w) => w.index);
  const partialLegs = clearances
    .filter((c) => c.interiorMissing > 0)
    .map((c) => ({ fromIndex: c.fromIndex, toIndex: c.toIndex, unsampledM: c.unsampled.reduce((s, [a, b]) => s + (b - a), 0), lengthM: c.lengthM }));
  let samples = (takeoff ? 1 : 0) + route.length;
  let missing = (takeoff && !takeoffKnown ? 1 : 0) + missingSpots.length;
  for (const c of clearances) { samples += c.interiorSamples; missing += c.interiorMissing; }
  return { takeoffKnown, missingSpots, partialLegs, samples, missing };
}

export interface ProfileSample {
  /** Distance flown from the start of the route (the takeoff when set), metres. */
  distM: number;
  /** null = no ground data at this sample. */
  groundM: number | null;
  /** Drone height above sea level when the takeoff ground height is known, else above the takeoff point. */
  droneM: number;
  /** True at a route spot or the takeoff (an end of a leg), false at a point looked up between two ends. */
  endpoint: boolean;
  /** At an endpoint: its 0-based route index, -1 for the takeoff. */
  spot?: number;
}

/** Samples along the whole route, every stepM metres plus every spot, for a height chart. */
export function profile(route: RouteWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null, stepM = 10): ProfileSample[] {
  const ns = nodes(route, takeoff);
  if (ns.length === 0) return [];
  const takeoffGround = takeoff ? groundAt(elev, takeoff) : null;
  const base = takeoffGround ?? 0;
  const step = stepM > 0 ? stepM : 10;
  const out: ProfileSample[] = [{ distM: 0, groundM: groundAt(elev, ns[0].p), droneM: base + ns[0].altM, endpoint: true, spot: ns[0].index }];
  let dist = 0;
  for (let i = 1; i < ns.length; i++) {
    const a = ns[i - 1];
    const b = ns[i];
    const len = distanceM(a.p, b.p);
    const n = Math.max(1, Math.ceil(len / step));
    for (let j = 1; j <= n; j++) {
      const t = j / n;
      out.push({ distM: dist + len * t, groundM: groundAt(elev, lerp(a.p, b.p, t)), droneM: base + a.altM + (b.altM - a.altM) * t, endpoint: j === n, ...(j === n ? { spot: b.index } : {}) });
    }
    dist += len;
  }
  return out;
}

// ---------------------------------------------------------------------------------------------------------------
// Terrain spots inside long legs
// ---------------------------------------------------------------------------------------------------------------

export const TERRAIN_SPOT_TOLERANCE_M = 5;
/** Ground is looked up about this often along a leg: close to one pixel of the zoom-14 elevation tiles. */
export const TERRAIN_SPOT_STEP_M = 7;
/** When the spots would go over the app's limit, the tolerance is doubled up to this many times. */
const MAX_RELAX = 6;

export interface TerrainSpotResult {
  route: RawWaypoint[];
  added: number;
  /** The tolerance actually used (larger than asked when the spot limit forced it), metres. */
  toleranceM: number;
  /** Legs left as they were because some ground along them had no data. */
  skippedLegs: number;
  /** Plain-English note when nothing could be added or the tolerance had to be relaxed. */
  note: string | null;
}

/**
 * With terrain follow, a straight leg between two spots blends the drone's height in a straight line, so a hump or a
 * dip in the middle of the leg changes the height above the ground. This adds plain spots (no actions, same heading,
 * tilt, speed and shape as the leg's end, height above the ground blended between the ends) wherever the ground departs
 * from the straight line between the leg's ends by more than toleranceM, splitting at the worst point first (like line
 * simplification), so an even slope adds nothing. Added spots only make legs shorter, so the longest-leg limit holds.
 *
 * Nothing is added when the takeoff ground or any spot's ground is unknown, and a leg with any unsampled ground is
 * left alone. The leg from takeoff is left alone (the drone climbs there first). When the result would go over
 * maxSpots, the tolerance is doubled (up to 6 times); if it still doesn't fit, nothing is added and note says why.
 * Our own implementation of the idea behind FlyPath's terrain densify step (no code from it).
 */
export function addTerrainSpots(
  raw: RawWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null,
  opts: { toleranceM?: number; stepM?: number; maxSpots?: number } = {},
): TerrainSpotResult {
  const tol0 = opts.toleranceM != null && opts.toleranceM > 0 ? opts.toleranceM : TERRAIN_SPOT_TOLERANCE_M;
  const step = opts.stepM != null && opts.stepM > 0 ? opts.stepM : TERRAIN_SPOT_STEP_M;
  const maxSpots = opts.maxSpots ?? APP_MAX_WAYPOINTS;
  const none = (note: string | null, skipped = 0): TerrainSpotResult => ({ route: raw.slice(), added: 0, toleranceM: tol0, skippedLegs: skipped, note });
  if (raw.length < 2) return none(null);
  if (!takeoff || groundAt(elev, takeoff) == null) return none("Terrain spots wait for the ground height at the takeoff point.");
  const ends = raw.map((w) => groundAt(elev, w));
  if (ends.some((g) => g == null)) return none("Terrain spots wait for ground heights at every spot.");

  // Ground profile of each leg, sampled once; null when any sample is missing.
  const legs: Array<{ t: number[]; g: number[] } | null> = [];
  let skipped = 0;
  for (let i = 1; i < raw.length; i++) {
    const a = raw[i - 1], b = raw[i];
    const len = distanceM(a, b);
    const n = Math.max(1, Math.ceil(len / step));
    // A turn-and-shoot spot (panorama, inspection) is a turn in place: never any terrain spots before it.
    if (n < 2 || isTurnSpot(a, b)) { legs.push({ t: [0, 1], g: [ends[i - 1] as number, ends[i] as number] }); continue; }
    const t: number[] = [], g: number[] = [];
    let ok = true;
    for (let j = 0; j <= n; j++) {
      const tt = j / n;
      const v = j === 0 ? ends[i - 1] : j === n ? ends[i] : groundAt(elev, lerp(a, b, tt));
      if (v == null) { ok = false; break; }
      t.push(tt); g.push(v);
    }
    if (!ok) { skipped++; legs.push(null); } else legs.push({ t, g });
  }

  const splitPoints = (tol: number): number[][] => legs.map((leg) => {
    if (!leg || leg.t.length < 3) return [];
    const keep: number[] = [];
    const rec = (i0: number, i1: number) => {
      let worst = -1, worstErr = tol;
      for (let k = i0 + 1; k < i1; k++) {
        const f = (leg.t[k] - leg.t[i0]) / (leg.t[i1] - leg.t[i0]);
        const err = Math.abs(leg.g[k] - (leg.g[i0] + (leg.g[i1] - leg.g[i0]) * f));
        if (err > worstErr) { worstErr = err; worst = k; }
      }
      if (worst < 0) return;
      rec(i0, worst);
      keep.push(leg.t[worst]);
      rec(worst, i1);
    };
    rec(0, leg.t.length - 1);
    return keep;
  });

  let tol = tol0;
  let picks = splitPoints(tol);
  let count = picks.reduce((s, p) => s + p.length, 0);
  let relaxed = 0;
  while (raw.length + count > maxSpots && relaxed < MAX_RELAX) {
    tol *= 2; relaxed++;
    picks = splitPoints(tol);
    count = picks.reduce((s, p) => s + p.length, 0);
  }
  if (raw.length + count > maxSpots) {
    return none(`Terrain spots would take the route past the drone app's ${maxSpots.toLocaleString("en-US")}-spot limit even at a ${Math.round(tol)} m tolerance, so none were added. Split the mission or raise the tolerance.`, skipped);
  }

  const out: RawWaypoint[] = [raw[0]];
  for (let i = 1; i < raw.length; i++) {
    const a = raw[i - 1], b = raw[i];
    for (const t of picks[i - 1]) {
      const q = lerp(a, b, t);
      out.push({
        lat: q.lat, lon: q.lon, aglM: a.aglM + (b.aglM - a.aglM) * t, speedMps: b.speedMps, headingDeg: b.headingDeg,
        gimbalPitchDeg: b.gimbalPitchDeg, actions: [], item: b.item, added: "terrain",
      });
    }
    out.push(b);
  }
  const notes: string[] = [];
  if (relaxed) notes.push(`Terrain spot tolerance raised to ${Math.round(tol)} m to stay under the ${maxSpots.toLocaleString("en-US")}-spot limit.`);
  if (skipped) notes.push(`${skipped} leg${skipped === 1 ? " was" : "s were"} left without terrain spots because some ground along ${skipped === 1 ? "it" : "them"} has no data.`);
  return { route: out, added: count, toleranceM: tol, skippedLegs: skipped, note: notes.length ? notes.join(" ") : null };
}
