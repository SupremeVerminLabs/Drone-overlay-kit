// Split by battery: cuts the route into parts that each fit one battery, so the pilot can land, swap and carry on.
// Each part's time is the drone app's pace (core/estimate.ts) from the takeoff out to the part's first spot and through
// every spot in it; the planning budget per battery already keeps a 30 % reserve for the return and landing.
// A part never starts inside a turn-and-shoot group (a spot within 0.5 m across and up or down of the one before) or a
// panorama group, and never between the safe start climb and the first spot. With climbEachPart, every part after the
// first starts with the safe start climb straight up over the takeoff. The drone app never flies parts by itself.
import type { DroneKind, ElevationFn, LatLon, RouteWaypoint } from "./types";
import { APP_MAX_ALT_M } from "./types";
import { distanceM } from "./geo";
import { cameraSpec } from "./camera";
import {
  APP_HORIZONTAL_MPS, APP_LEVEL_M, APP_SECONDS_PER_WAYPOINT, APP_VERTICAL_MPS, BATTERY_BUDGET_SHARE, estimate,
} from "./estimate";
import { DEFAULT_SAFE_START_M, STRAIGHT_UP_M } from "./safeStart";

/** A spot this close across and up or down to the one before is a turn in place (docs/MISSION_FORMAT.md). */
export const TURN_IN_PLACE_M = 0.5;
/** Shortest and longest flight time per battery the planner accepts, seconds. */
export const MIN_PART_S = 120;
export const MAX_PART_S = 60 * 60;
/** Most parts a split makes. */
export const MAX_PARTS = 50;

export interface PartEstimate { distanceM: number; flightTimeS: number; photos: number }

/** One part as the file writes it (top-level `parts`). from/to are route indexes, inclusive. */
export interface MissionPart { index: number; name: string; from: number; to: number; estimate: PartEstimate }

export interface SplitResult {
  /** The route with each spot's `part` set and, with climbEachPart, a climb spot at the start of every later part. */
  route: RouteWaypoint[];
  parts: MissionPart[];
  /** The per-battery time used, seconds. */
  budgetS: number;
  /** Parts longer than one battery because a group couldn't be cut (1-based part numbers). */
  overBudget: number[];
  /**
   * Parts that start so far from the takeoff that the flight out and the first spot alone take more than one battery
   * (1-based). Their length is then set by the flying inside the part only, and they're flagged.
   */
  tooFar: number[];
  /** Climb spots added at part starts. */
  climbs: number;
}

/** The drone's planning budget per battery: 70 % of its rated flight time (keeping a 30 % reserve), seconds. */
export function defaultPartTimeS(drone: DroneKind): number {
  return BATTERY_BUDGET_SHARE * cameraSpec(drone).ratedFlightMin * 60;
}

/** Time the drone app takes for one leg (climb first, move across, come down last), as core/estimate.ts works it out. */
export function appLegTimeS(acrossM: number, upDownM: number): number {
  const climb = Math.abs(upDownM);
  return climb > APP_LEVEL_M ? acrossM / APP_HORIZONTAL_MPS + climb / APP_VERTICAL_MPS : Math.max(acrossM / APP_HORIZONTAL_MPS, climb / APP_VERTICAL_MPS);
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

const spotCost = (w: RouteWaypoint) => APP_SECONDS_PER_WAYPOINT + w.actions.reduce((s, a) => s + (a.type === "hover" ? Math.max(0, a.seconds || 0) : 0), 0);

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
   * leg is longer than this (the drone app refuses legs over 100 m). Default 95 m.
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
  const one = (): SplitResult => ({ route: route.map((w, i) => ({ ...w, index: i, part: 0 })), parts: [], budgetS, overBudget: [], tooFar: [], climbs: 0 });
  if (n === 0) return { route, parts: [], budgetS, overBudget: [], tooFar: [], climbs: 0 };

  const safe = Math.min(APP_MAX_ALT_M, Math.max(0, opts.safeStartM ?? DEFAULT_SAFE_START_M));
  // Prefix sums: leg time into each spot, and each spot's own time (15 s plus hovers).
  const legTo = new Float64Array(n + 1); // legTo[k] = sum of legs 1..k
  const spotTo = new Float64Array(n + 1); // spotTo[k + 1] = sum of spot costs 0..k
  for (let k = 0; k < n; k++) {
    spotTo[k + 1] = spotTo[k] + spotCost(route[k]);
    if (k > 0) legTo[k] = legTo[k - 1] + appLegTimeS(distanceM(route[k - 1], route[k]), route[k].altM - route[k - 1].altM);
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
    if (c == null) return appLegTimeS(across, route[i].altM);
    return appLegTimeS(0, c) + APP_SECONDS_PER_WAYPOINT + appLegTimeS(across, route[i].altM - c);
  };
  const partTime = (i: number, j: number) => outTime(i) + (legTo[j] - legTo[i]) + (spotTo[j + 1] - spotTo[i]);

  if (partTime(0, n - 1) <= budgetS) return one();

  const ranges: [number, number][] = [];
  const overBudget: number[] = [];
  const tooFar: number[] = [];
  let i = 0;
  while (i < n) {
    if (ranges.length === MAX_PARTS - 1) {
      // The last part allowed takes the rest; say so when that's more than one battery.
      if (partTime(i, n - 1) > budgetS) (partTime(i, i) > budgetS ? tooFar : overBudget).push(ranges.length + 1);
      ranges.push([i, n - 1]);
      break;
    }
    // Too far out for one battery even to reach: size the part by its own flying and flag it.
    const far = partTime(i, i) > budgetS;
    if (far) tooFar.push(ranges.length + 1);
    const fits = (j: number) => (far ? partTime(i, j) - outTime(i) : partTime(i, j)) <= budgetS;
    let j = i;
    while (j + 1 < n && fits(j + 1)) j++;
    if (j === n - 1) { ranges.push([i, j]); break; }
    // The next part would start at j + 1; move back to a spot a part may start at.
    let cut = j + 1;
    while (cut > i + 1 && !canStartPartAt(route, cut)) cut--;
    if (cut <= i || !canStartPartAt(route, cut)) {
      // Even the first group of this part is longer than one battery: keep the group whole.
      cut = j + 1;
      while (cut < n && !canStartPartAt(route, cut)) cut++;
      if (!far && partTime(i, cut - 1) > budgetS) overBudget.push(ranges.length + 1);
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
  return { route: out, parts: partsOfRoute(out, takeoff, opts.drone ?? "MAVIC_AIR_2", opts.speedMps ?? 3) ?? [], budgetS, overBudget, tooFar, climbs };
}

/**
 * The file's `parts` list from the route's `part` marks (consecutive runs), each with its own estimate: the drone
 * app's time from the takeoff out through the part's last spot, its distance (from the takeoff) and photos.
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
  return runs.map(([a, b], p) => {
    const e = estimate(route.slice(a, b + 1), takeoff, drone, speedMps);
    return { index: p, name: `Part ${p + 1}`, from: a, to: b, estimate: { distanceM: Math.round(e.distanceM), flightTimeS: Math.round(e.appTimeS), photos: e.photos } };
  });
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
