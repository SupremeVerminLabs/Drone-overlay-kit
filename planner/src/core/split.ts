// Split by battery: cuts the route into parts that each fit one battery, so the pilot can land, swap and carry on.
// Each part's time is the drone app's pace (core/estimate.ts) from the takeoff out to the part's first spot, through
// every spot in it, and back from its last spot to the takeoff (across at the app's speed, then down at its vertical
// speed); the planning budget per battery (70 % of the rated flight time) keeps a 30 % reserve on top of that.
// When a part has to end, the cut moves back (giving up at most 30 % of the part) to where a shape, a lap or a photo
// line ends, so the pilot doesn't land halfway along a line.
// A part never starts inside a turn-and-shoot group (a spot within 0.5 m across and up or down of the one before) or a
// panorama group, and never between the safe start climb and the first spot. With climbEachPart, every part after the
// first starts with the safe start climb straight up over the takeoff. The drone app never flies parts by itself.
import type { DroneKind, ElevationFn, LatLon, RouteWaypoint } from "./types";
import { APP_MAX_ALT_M } from "./types";
import { bearingDeg, distanceM } from "./geo";
import { cameraSpec } from "./camera";
import {
  APP_HORIZONTAL_MPS, APP_SECONDS_PER_WAYPOINT, APP_VERTICAL_MPS, BATTERY_BUDGET_SHARE, appSpeed, estimate, stopsAt,
} from "./estimate";
import { DEFAULT_SAFE_START_M, STRAIGHT_UP_M } from "./safeStart";

/** A spot this close across and up or down to the one before is a turn in place (docs/MISSION_FORMAT.md). */
export const TURN_IN_PLACE_M = 0.5;
/** Shortest and longest flight time per battery the planner accepts, seconds. */
export const MIN_PART_S = 120;
export const MAX_PART_S = 60 * 60;
/** Most parts a split makes. */
export const MAX_PARTS = 50;
/** A cut may move back to a nicer place (end of a line, lap or shape) as long as the part keeps this share of its time. */
export const PREFER_BREAK_KEEP = 0.7;
/** The route turning more than this at a spot ends a photo line there, degrees. */
export const LINE_END_TURN_DEG = 45;

export interface PartEstimate { distanceM: number; flightTimeS: number; photos: number }

/** One part as the file writes it (top-level `parts`). from/to are route indexes, inclusive. */
export interface MissionPart { index: number; name: string; from: number; to: number; estimate: PartEstimate }

export interface SplitResult {
  /** The route with each spot's `part` set and, with climbEachPart, a climb spot at the start of every later part. */
  route: RouteWaypoint[];
  parts: MissionPart[];
  /** The per-battery time used, seconds. */
  budgetS: number;
  /** The whole route as one part: out, every spot, and back. What "fits one battery" is judged on when `parts` is empty. */
  whole: MissionPart;
  /** Parts longer than one battery, out and back included, that aren't `tooFar` (1-based; 1 = the whole route when `parts` is empty). */
  overBudget: number[];
  /**
   * Parts that start so far from the takeoff that flying out to the first spot and back alone takes more than one
   * battery (1-based, as overBudget). Their length is set by the flying inside the part only.
   */
  tooFar: number[];
  /** Climb spots added at part starts. */
  climbs: number;
}

/** The drone's planning budget per battery: 70 % of its rated flight time (keeping a 30 % reserve), seconds. */
export function defaultPartTimeS(drone: DroneKind): number {
  return BATTERY_BUDGET_SHARE * cameraSpec(drone).ratedFlightMin * 60;
}

/** Time the drone app takes for one leg (climbing or coming down on the way), as core/estimate.ts works it out. */
export function appLegTimeS(acrossM: number, upDownM: number, speedMps = APP_HORIZONTAL_MPS): number {
  return Math.max(acrossM / appSpeed({ speedMps }), Math.abs(upDownM) / APP_VERTICAL_MPS);
}

/** Time from a part's last spot back to the takeoff: across at the app's speed at that height, then straight down. */
export function returnTimeS(w: RouteWaypoint, takeoff: LatLon | null): number {
  // flown home by the pilot or DJI's Return home: across, then straight down
  return takeoff ? distanceM(w, takeoff) / APP_HORIZONTAL_MPS + w.altM / APP_VERTICAL_MPS : 0;
}

/** True when spot i is a turn in place after spot i-1. */
export function isTurnInPlace(route: RouteWaypoint[], i: number): boolean {
  if (i <= 0 || i >= route.length) return false;
  const a = route[i - 1], b = route[i];
  return distanceM(a, b) <= TURN_IN_PLACE_M && Math.abs(a.altM - b.altM) <= TURN_IN_PLACE_M;
}

/** The panorama group a spot belongs to, when the route marks it (docs/MISSION_FORMAT.md `pano`). */
function panoGroup(w: RouteWaypoint): string | null {
  const p = (w as { pano?: { group?: unknown } }).pano;
  return p && typeof p.group === "string" && p.group ? p.group : null;
}

/** True when a part may start at spot i (it isn't tied to the spot before it). */
export function canStartPartAt(route: RouteWaypoint[], i: number): boolean {
  if (i <= 0 || i >= route.length) return false;
  if (route[i - 1].added === "climb") return false; // never between a climb and the spot it climbs for
  if (isTurnInPlace(route, i)) return false;
  const g = panoGroup(route[i]);
  if (g && g === panoGroup(route[i - 1])) return false;
  return true;
}

/**
 * How good each spot is as the first spot of a part: 3 = a new shape starts there, 2 = a lap of an orbit or patrol just
 * ended at the spot before, 1 = a photo line just ended at the spot before (the route turns more than 45° there), 0 =
 * the middle of a line. Turns in place (no move across) don't count as turns.
 */
export function breakRanks(route: RouteWaypoint[]): Uint8Array {
  const n = route.length;
  const rank = new Uint8Array(n);
  let inBearing: number | null = null; // bearing of the last real move into the current spot
  let cum = 0; // turning since the shape started, degrees (signed)
  let laps = 0;
  for (let m = 0; m < n; m++) {
    if (m > 0 && route[m].item !== route[m - 1].item) { rank[m] = 3; inBearing = null; cum = 0; laps = 0; }
    if (m + 1 >= n) break;
    const a = route[m], b = route[m + 1];
    if (b.item !== a.item || distanceM(a, b) <= TURN_IN_PLACE_M) continue;
    const out = bearingDeg(a, b);
    if (inBearing != null) {
      const turn = ((out - inBearing + 540) % 360) - 180;
      cum += turn;
      if (Math.abs(turn) > LINE_END_TURN_DEG) rank[m + 1] = Math.max(rank[m + 1], 1);
      const l = Math.floor((Math.abs(cum) + 10) / 360);
      if (l > laps) { laps = l; rank[m + 1] = Math.max(rank[m + 1], 2); }
    }
    inBearing = out;
  }
  return rank;
}

const spotCost = (route: RouteWaypoint[], k: number) => (stopsAt(route, k) ? APP_SECONDS_PER_WAYPOINT : 0) + route[k].actions.reduce((s, a) => s + (a.type === "hover" ? Math.max(0, a.seconds || 0) : 0), 0);

export interface SplitOptions {
  /** Flight time per battery, seconds (clamped to MIN_PART_S..MAX_PART_S). */
  budgetS: number;
  /** Start every part after the first with the safe start climb over the takeoff. */
  climbEachPart: boolean;
  /** Safe start height above the takeoff, metres (null = the default 50 m). */
  safeStartM?: number | null;
  takeoffGroundM?: number | null;
  /** For the parts' estimates (default Mavic Air 2; the times don't depend on it). */
  drone?: DroneKind;
  speedMps?: number;
  /**
   * With climbEachPart: the way out from the climb to a part's first spot gets plain spots at the climb height so no
   * leg is longer than this (the drone app refuses automated legs over 1,000 m). Default 95 m.
   */
  maxLegM?: number;
  /** Ground heights, for the plain spots added on the way out (their groundM; null where unknown). */
  elev?: ElevationFn | null;
}

/** Plain spots on the way out, at the climb height, so no leg from the climb to `to` is longer than maxLegM. */
function wayOut(from: LatLon, to: RouteWaypoint, climbM: number, part: number, maxLegM: number, takeoffGroundM: number | null, elev: ElevationFn | null): RouteWaypoint[] {
  const d = distanceM(from, to);
  const n = Math.ceil(d / Math.max(10, maxLegM));
  const out: RouteWaypoint[] = [];
  for (let k = 1; k < n; k++) {
    const t = k / n;
    const p = { lat: from.lat + (to.lat - from.lat) * t, lon: from.lon + (to.lon - from.lon) * t };
    const g = elev ? elev(p) : null;
    const groundM = g != null && Number.isFinite(g) ? g : null;
    const aglM = groundM != null && takeoffGroundM != null ? takeoffGroundM + climbM - groundM : climbM;
    out.push({
      ...p, index: 0, item: to.item, added: "split", part, altM: climbM, aglM, groundM, heightRef: to.heightRef,
      speedMps: to.speedMps, headingDeg: null, gimbalPitchDeg: to.gimbalPitchDeg, actions: [],
    });
  }
  return out;
}

/**
 * Cuts the route into parts of at most budgetS each (see the top of this file). A route that fits one battery comes
 * back as one part, with no climbs added. Indexes are renumbered when climbs are added.
 */
export function splitByBattery(route: RouteWaypoint[], takeoff: LatLon | null, opts: SplitOptions): SplitResult {
  const budgetS = Math.min(MAX_PART_S, Math.max(MIN_PART_S, Number.isFinite(opts.budgetS) ? opts.budgetS : MIN_PART_S));
  const n = route.length;
  const done = (r: RouteWaypoint[], climbs: number): SplitResult =>
    ({ route: r, budgetS, climbs, ...measureParts(r, takeoff, opts.drone ?? "MAVIC_AIR_2", opts.speedMps ?? 3, budgetS) });
  const one = () => done(route.map((w, i) => ({ ...w, index: i, part: 0 })), 0);
  if (n === 0) return done(route, 0);

  const safe = Math.min(APP_MAX_ALT_M, Math.max(0, opts.safeStartM ?? DEFAULT_SAFE_START_M));
  // Prefix sums: leg time into each spot, and each spot's own time (15 s plus hovers).
  const legTo = new Float64Array(n + 1); // legTo[k] = sum of legs 1..k
  const spotTo = new Float64Array(n + 1); // spotTo[k + 1] = sum of spot costs 0..k
  for (let k = 0; k < n; k++) {
    spotTo[k + 1] = spotTo[k] + spotCost(route, k);
    if (k > 0) legTo[k] = legTo[k - 1] + appLegTimeS(distanceM(route[k - 1], route[k]), route[k].altM - route[k - 1].altM, route[k].speedMps);
  }
  const climbAt = (i: number): number | null => {
    if (!opts.climbEachPart || !takeoff || i === 0) return null;
    if (distanceM(takeoff, route[i]) < STRAIGHT_UP_M) return null;
    return Math.min(APP_MAX_ALT_M, Math.max(safe, route[i].altM));
  };
  /** Time out from the takeoff to spot i, with the climb spot when a part starts with one. */
  const outTime = (i: number): number => {
    if (!takeoff) return 0;
    const across = distanceM(takeoff, route[i]);
    const c = climbAt(i);
    if (c == null) return appLegTimeS(across, route[i].altM, route[i].speedMps);
    // the plain spots on the way out stay at the climb height (wayOut), so only the last leg comes down
    const legs = Math.max(1, Math.ceil(across / Math.max(10, opts.maxLegM ?? 95)));
    return appLegTimeS(0, c) + APP_SECONDS_PER_WAYPOINT + appLegTimeS((across * (legs - 1)) / legs, 0, route[i].speedMps) + appLegTimeS(across / legs, route[i].altM - c, route[i].speedMps);
  };
  // (the drone stops at a part's last spot even when the whole route flies through it)
  const backTime = (j: number) => (stopsAt(route, j) ? 0 : APP_SECONDS_PER_WAYPOINT) + returnTimeS(route[j], takeoff);
  /** Out, through spots i..j, and back home. */
  const partTime = (i: number, j: number) => outTime(i) + (legTo[j] - legTo[i]) + (spotTo[j + 1] - spotTo[i]) + backTime(j);
  /** Only the flying inside spots i..j. */
  const insideTime = (i: number, j: number) => partTime(i, j) - outTime(i) - backTime(j);
  const ranks = breakRanks(route);

  if (partTime(0, n - 1) <= budgetS) return one();

  const ranges: [number, number][] = [];
  let i = 0;
  while (i < n) {
    if (ranges.length === MAX_PARTS - 1) {
      // The last part allowed takes the rest (measureParts says so when that's more than one battery).
      ranges.push([i, n - 1]);
      break;
    }
    // Too far out for one battery even to reach: size the part by its own flying.
    const far = partTime(i, i) > budgetS;
    const used = (j: number) => (far ? insideTime(i, j) : partTime(i, j));
    const fits = (j: number) => used(j) <= budgetS;
    let j = i;
    while (j + 1 < n && fits(j + 1)) j++;
    if (j === n - 1) { ranges.push([i, j]); break; }
    // The next part would start at j + 1; move back to a spot a part may start at.
    let cut = j + 1;
    while (cut > i + 1 && !canStartPartAt(route, cut)) cut--;
    if (cut > i && canStartPartAt(route, cut)) {
      // Prefer the end of a shape, then a lap, then a photo line, while the part keeps most of its time.
      const floor = PREFER_BREAK_KEEP * used(cut - 1);
      let best = cut;
      for (let k = cut - 1; k > i && used(k - 1) >= floor; k--) {
        if (ranks[k] > ranks[best] && canStartPartAt(route, k)) best = k;
      }
      cut = best;
    }
    if (cut <= i || !canStartPartAt(route, cut)) {
      // Even the first group of this part is longer than one battery: keep the group whole.
      cut = j + 1;
      while (cut < n && !canStartPartAt(route, cut)) cut++;
    }
    ranges.push([i, cut - 1]);
    i = cut;
  }
  if (ranges.length <= 1) return one();

  // Build the route: part numbers, and a climb spot at the start of each later part.
  const out: RouteWaypoint[] = [];
  let climbs = 0;
  ranges.forEach(([a, b], p) => {
    const c = climbAt(a);
    let raiseTo: number | null = null;
    if (p > 0 && c != null && takeoff) {
      const first = route[a];
      out.push({
        lat: takeoff.lat, lon: takeoff.lon, index: 0, item: first.item, added: "climb", part: p,
        altM: c, aglM: c, groundM: opts.takeoffGroundM ?? null, heightRef: first.heightRef,
        speedMps: first.speedMps, headingDeg: null, gimbalPitchDeg: first.gimbalPitchDeg, actions: [],
      });
      climbs++;
      raiseTo = c;
      out.push(...wayOut(takeoff, first, c, p, opts.maxLegM ?? 95, opts.takeoffGroundM ?? null, opts.elev ?? null));
    }
    for (let k = a; k <= b; k++) {
      const w: RouteWaypoint = { ...route[k], part: p };
      // Like the first safe start: plain spots on the way out stay at least at the climb height.
      if (raiseTo != null) {
        if ((w.added === "split" || w.added === "terrain") && w.altM < raiseTo) { const d = raiseTo - w.altM; w.altM += d; w.aglM += d; }
        else if (w.added !== "split" && w.added !== "terrain") raiseTo = null;
      }
      out.push(w);
    }
  });
  out.forEach((w, k) => { w.index = k; });
  return done(out, climbs);
}

/** Spots a..b as one part: out from the takeoff, through them, and back. Seconds not rounded. */
function partOf(route: RouteWaypoint[], a: number, b: number, takeoff: LatLon | null, drone: DroneKind, speedMps: number): PartEstimate {
  if (b < a) return { distanceM: 0, flightTimeS: 0, photos: 0 };
  const e = estimate(route.slice(a, b + 1), takeoff, drone, speedMps);
  return { distanceM: Math.round(e.distanceM + (takeoff ? distanceM(route[b], takeoff) : 0)), flightTimeS: e.appTimeS + returnTimeS(route[b], takeoff), photos: e.photos };
}

const rounded = (e: PartEstimate): PartEstimate => ({ ...e, flightTimeS: Math.round(e.flightTimeS) });

/**
 * The parts of a marked route (partsOfRoute, as the file has them), the whole route as one, and which are over the
 * budget. Call it again on the final route: spots added after the split change both the ranges and the times.
 */
export function measureParts(route: RouteWaypoint[], takeoff: LatLon | null, drone: DroneKind, speedMps: number, budgetS: number): Pick<SplitResult, "parts" | "whole" | "overBudget" | "tooFar"> {
  const parts = partsOfRoute(route, takeoff, drone, speedMps) ?? [];
  const whole: MissionPart = { index: 0, name: "Whole route", from: 0, to: route.length - 1, estimate: rounded(partOf(route, 0, route.length - 1, takeoff, drone, speedMps)) };
  const overBudget: number[] = [], tooFar: number[] = [];
  const over = (r: RouteWaypoint[], a: number, b: number) => partOf(r, a, b, takeoff, drone, speedMps).flightTimeS > budgetS + 1e-6;
  for (const p of parts.length ? parts : [whole]) {
    if (!over(route, p.from, p.to)) continue;
    // Out to the first planned spot and back, with nothing done there: too far by itself, or too much in the part?
    let k = p.from;
    while (k < p.to && route[k].added) k++;
    const out = route.slice(p.from, k + 1).map((w) => ({ ...w, actions: [] }));
    (over(out, 0, out.length - 1) ? tooFar : overBudget).push(p.index + 1);
  }
  return { parts, whole, overBudget, tooFar };
}

/**
 * The file's `parts` list from the route's `part` marks (consecutive runs), each with its own estimate: the drone
 * app's time from the takeoff out through the part's last spot and back to the takeoff, that distance, and photos.
 * undefined when the route has one part or none is marked (missing = one part).
 */
export function partsOfRoute(route: RouteWaypoint[], takeoff: LatLon | null, drone: DroneKind, speedMps: number): MissionPart[] | undefined {
  if (!route.length || route.some((w) => w.part === undefined)) return undefined;
  const runs: [number, number][] = [];
  let start = 0;
  for (let k = 1; k <= route.length; k++) {
    if (k === route.length || route[k].part !== route[k - 1].part) { runs.push([start, k - 1]); start = k; }
  }
  if (runs.length < 2) return undefined;
  return runs.map(([a, b], p) => ({ index: p, name: `Part ${p + 1}`, from: a, to: b, estimate: rounded(partOf(route, a, b, takeoff, drone, speedMps)) }));
}

/** Parts from a file's top-level `parts` (for showing an opened file); damaged or gappy lists come back as undefined. */
export function parseParts(v: unknown, routeLength: number): MissionPart[] | undefined {
  if (!Array.isArray(v) || v.length < 2) return undefined;
  const out: MissionPart[] = [];
  let next = 0;
  for (const [k, x] of v.entries()) {
    if (!x || typeof x !== "object") return undefined;
    const o = x as Record<string, unknown>;
    if (typeof o.from !== "number" || typeof o.to !== "number" || o.from !== next || o.to < o.from) return undefined;
    const e = (o.estimate && typeof o.estimate === "object" ? o.estimate : {}) as Record<string, unknown>;
    const num = (u: unknown) => (typeof u === "number" && Number.isFinite(u) ? u : 0);
    out.push({
      index: k, name: typeof o.name === "string" && o.name ? o.name.slice(0, 40) : `Part ${k + 1}`, from: o.from, to: o.to,
      estimate: { distanceM: num(e.distanceM), flightTimeS: num(e.flightTimeS), photos: num(e.photos) },
    });
    next = o.to + 1;
  }
  return next === routeLength ? out : undefined;
}

/** Start from spot (planner display only): where the pilot picked to start, as a route index. */
export type StartPick = { kind: "spot"; spot: number } | { kind: "part"; part: number };

/**
 * The route index a start pick points at (spot numbers and part numbers are 1-based, as the pilot sees them), or null
 * for no start / out of range. A part starts at its first spot.
 */
export function startIndex(pick: StartPick | null, routeLength: number, parts: MissionPart[]): number | null {
  if (!pick || routeLength <= 0) return null;
  if (pick.kind === "part") {
    const p = parts[pick.part - 1];
    return p && p.from < routeLength ? p.from : null;
  }
  const i = Math.round(pick.spot) - 1;
  return Number.isFinite(i) && i >= 0 && i < routeLength ? i : null;
}

/** The part a route index belongs to (0-based), from the parts list; 0 when there are no parts. */
export function partOfIndex(parts: MissionPart[], i: number): number {
  const p = parts.find((x) => i >= x.from && i <= x.to);
  return p ? p.index : 0;
}
