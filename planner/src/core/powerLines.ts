// Power line crossings (docs/POWER_LINES.md): where the route crosses a power line or an aerial cable, how high the line's
// top and lowest wire are there, and the pilot's choice to fly over or under it instead of only getting a warning.
// A choice adds plain spots (no photos) before and after the line; every check then runs on the final heights.
//
// Rules that never change: an unknown top uses the line's high default; an unknown lowest wire can't be planned under
// (only the pilot's own measurement counts); missing ground at a crossing blocks its plan.
import type { ElevationFn, LatLon, RouteWaypoint } from "./types";
import { APP_MAX_ALT_M, APP_MIN_ALT_M } from "./types";
import type { Obstacle } from "./obstacleTypes";
import { EARTH_R, deg, distanceM, rad } from "./geo";
import { bubbleAt, bufferForObstacle, type Bubble } from "./powerLineBubble";
/** The legal 400 ft above the ground (same as warnings.ts; kept here so this file needs nothing from warnings.ts). */
const LEGAL_MAX_AGL_M = 120;

export type PowerLinePlanMode = "over" | "under" | "warn";

/** The pilot's choice and measurements for one line (settings.powerLinePlans[id]). Heights above the ground, metres. */
export interface PowerLinePlan {
  mode: PowerLinePlanMode;
  /** The pilot's measured top (highest wire or tower) at the crossing. Replaces the map data. */
  topAglM?: number;
  /** The lowest wire at the crossing, above the ground: measured by the pilot, taken from lidar wire points, or an estimate. */
  bottomAglM?: number;
  /**
   * Where bottomAglM came from: "manual" (the pilot measured it), "lidar" (lowest classified lidar wire point, an
   * estimate) or "estimate" (a guess or the code minimum). Missing with a bottomAglM = "manual" (older plans were
   * measurements). Only "manual" plans under the line without a bypass.
   */
  bottomSource?: BottomSource;
  /**
   * The pilot typed a lowest wire but hasn't said how they know it yet (the card's "How do you know?" asks). Stored with
   * bottomSource "estimate", so every reader (older planners, the drone app) treats it as an estimate until they choose.
   */
  bottomSourceUnset?: true;
  /** With bottomSource "lidar": the survey and the year it was flown, and how many classified wire points it had. */
  lidarSurvey?: string;
  lidarYear?: number;
  lidarPoints?: number;
  /**
   * With bottomSource "lidar": treat the lidar wire points as measured for this line (true), or not (false). Missing =
   * the mission's default (settings.powerLineLidarMeasured). Like a bypass, never read from an opened file.
   */
  lidarMeasured?: boolean;
  /**
   * Flying under on an estimate (typed or lidar) needs this deliberate bypass (docs/POWER_LINES.md); never set by one
   * tap, and never read from an opened file (parsePowerLinePlans drops it), so each pilot makes their own.
   */
  bypass?: { confirmedAt: string };
}

export type BottomSource = "manual" | "lidar" | "estimate";

/** Lidar used as the lowest wire gets a caution past this age, years. */
export const OLD_LIDAR_YEARS = 5;

/** The bottom source of a plan's lowest wire: older plans without one were measurements. */
export function bottomSourceOf(plan: PowerLinePlan | undefined): BottomSource | null {
  if (!plan || !(typeof plan.bottomAglM === "number" && Number.isFinite(plan.bottomAglM) && plan.bottomAglM > 0)) return null;
  return plan.bottomSource ?? "manual";
}

/**
 * True when the lowest wire is an estimate: typed as one, or taken from lidar. The lowest classified lidar point is
 * only an upper bound on the lowest wire (thin lower wires get missed, and a winter survey sits above summer sag), so
 * it counts as an estimate too.
 */
export function isEstimateSource(src: BottomSource | null | undefined): boolean {
  return src === "estimate" || src === "lidar";
}

/** Lidar wire points count as measured only with at least this many classified points (one stray point can't). */
export const MIN_LIDAR_MEASURED_POINTS = 3;

/**
 * How far the lowest wire can be trusted: "measured" (the pilot's measurement), "lidar-measured" (lidar wire points the
 * pilot chose to treat as measured, with enough points) or "estimate" (anything else). Null when there's no lowest wire.
 * lidarDefault is the mission's "Treat lidar wire points as measured" setting.
 */
export type BottomTrust = "measured" | "lidar-measured" | "estimate";
export function bottomTrustOf(plan: PowerLinePlan | undefined, lidarDefault = false): BottomTrust | null {
  const src = bottomSourceOf(plan);
  if (src == null) return null;
  if (src === "manual") return "measured";
  if (src === "lidar" && lidarMeasuredWanted(plan, lidarDefault) && (plan?.lidarPoints ?? 0) >= MIN_LIDAR_MEASURED_POINTS) return "lidar-measured";
  return "estimate";
}

/** The pilot asked for this line's lidar wire points to count as measured (its own choice, else the mission default). */
export function lidarMeasuredWanted(plan: PowerLinePlan | undefined, lidarDefault = false): boolean {
  return (plan?.lidarMeasured ?? lidarDefault) === true;
}

/**
 * True when flying under this line stands on a measured lowest wire, on lidar wire points treated as measured, or on an
 * estimate with the pilot's bypass.
 */
export function underAllowed(plan: PowerLinePlan | undefined, lidarDefault = false): boolean {
  const trust = bottomTrustOf(plan, lidarDefault);
  if (trust == null) return false;
  return trust !== "estimate" || !!plan?.bypass?.confirmedAt;
}

/**
 * After the pilot types (or clears) a lowest wire in the card: a bypass was for one value, a typed value isn't the
 * lidar's any more, and a first value has no source until they pick one in "How do you know?" (an estimate meanwhile,
 * never measured by default).
 */
export function lowestWireTyped(p: PowerLinePlan): void {
  delete p.bypass;
  if (p.bottomAglM == null) { delete p.bottomSource; delete p.bottomSourceUnset; }
  else if (p.bottomSource == null) { p.bottomSource = "estimate"; p.bottomSourceUnset = true; }
  else if (p.bottomSource === "lidar") p.bottomSource = "estimate";
  delete p.lidarSurvey; delete p.lidarYear; delete p.lidarPoints; delete p.lidarMeasured;
}

/** The pilot picked how they know the lowest wire in "How do you know?". */
export function bottomSourceChosen(p: PowerLinePlan, v: BottomSource): void {
  p.bottomSource = v;
  delete p.bottomSourceUnset;
  delete p.bypass;
  if (v !== "lidar") { delete p.lidarSurvey; delete p.lidarYear; delete p.lidarPoints; delete p.lidarMeasured; }
}

/** The plain reason a plan under an estimated lowest wire is refused without a bypass. */
export const ESTIMATE_REFUSED_TEXT = "Flying under needs a measured lowest wire. This height is an estimate (typed or from lidar wire points): measure it on site, or make a bypass in the Power lines card to fly under it anyway.";

/**
 * Why lidar wire points the pilot wants treated as measured still need a bypass (too few points, or a count that wasn't
 * kept), or null when that isn't the reason.
 */
export function lidarRefusedText(plan: PowerLinePlan | undefined, lidarDefault = false): string | null {
  if (bottomSourceOf(plan) !== "lidar" || !lidarMeasuredWanted(plan, lidarDefault)) return null;
  const n = plan?.lidarPoints;
  if (n != null && n >= MIN_LIDAR_MEASURED_POINTS) return null;
  return n == null
    ? `Lidar wire points count as measured only with at least ${MIN_LIDAR_MEASURED_POINTS} points, and this lowest wire has no point count: look for lidar wire points again and use the find, or make a bypass.`
    : `Lidar wire points count as measured only with at least ${MIN_LIDAR_MEASURED_POINTS} points; this find has ${n}. Make a bypass to fly under it, or measure the wire on site.`;
}

/** The bypass dialog's warning (planner card); the same facts the drone app repeats. */
export const BYPASS_WARNING_TEXT = "This lowest-wire height is an estimate, not a measurement. Lidar wire points are an estimate too: thin lower wires are often missed, and the survey may have been flown when the wires hung higher. The real wire can be lower: lines sag more in summer heat, under heavy load and with ice; wind swings the wires sideways; maps miss towers, extra wires and newer lines; and the drone's own sensors don't see wires. Flying under on an estimate is your decision. The keep-out bubble is still drawn, and the mission and the drone app's flight log mark this crossing as a bypass.";

export type TopSource = "manual" | "osm-height" | "osm-default" | "tower" | "faa" | "lidar";

export const DEFAULT_UNDER_MARGIN_M = 5;
export const DEFAULT_UNDER_FLOOR_M = 5;
/** A path crossing a line at less than this angle can't be planned over or under (it would run along the wire). */
export const MIN_CROSSING_ANGLE_DEG = 25;
/** Plain spots go this far past the obstacle buffer, so the climb or descent happens clear of the line. */
export const SPAN_EXTRA_M = 2;
/** Towers and FAA obstacles this close to a line's corner point count for its top. */
export const TOWER_SNAP_M = 10;
/** Lidar near the crossing: within this distance of the line, and this far along it either side. */
export const LIDAR_SIDE_M = 4;
export const LIDAR_ALONG_M = 20;
/** The most points one line's shape keeps in the file. */
export const MAX_FILE_POINTS = 200;

/**
 * The US electrical code's lowest legal wire heights over open ground (NESC Table 232-1, areas with truck traffic). Shown
 * as a reference only: the planner never plans with them, because older or sagging lines and other wires can be lower.
 */
export const NESC_REFERENCE_TEXT =
  "Not measured. By the US electrical code, wires over open ground can hang as low as about 15.5 ft (4.7 m) for phone and cable lines and 18.5 ft (5.6 m) for most power lines, and older or sagging lines can be lower. Measure the lowest wire at the crossing (a laser rangefinder works) before planning under it.";

export const isWire = (ob: Obstacle): boolean => (ob.kind === "powerline" || ob.kind === "aerialway") && ob.geometry.type === "line" && ob.geometry.pts.length >= 2;

/** One place a leg of the route crosses a wire. */
export interface LineCrossing {
  obstacleId: string;
  /** Route indexes of the leg (−1 = the takeoff point). */
  fromIndex: number;
  toIndex: number;
  /** 0..1 along the leg. */
  t: number;
  at: LatLon;
  /** Angle between the leg and the wire, 0..90 degrees. */
  angleDeg: number;
  /** The wire's segment index (its corner points k and k+1). */
  segIndex: number;
}

interface XY { x: number; y: number }

/** A flat east/north frame around one origin (fine for a mission's few kilometres). */
class Frame {
  private kx: number;
  constructor(readonly o: LatLon) { this.kx = rad(1) * EARTH_R * Math.cos(rad(o.lat)); }
  xy(p: LatLon): XY { return { x: (p.lon - this.o.lon) * this.kx, y: (p.lat - this.o.lat) * rad(1) * EARTH_R }; }
  ll(q: XY): LatLon { return { lat: this.o.lat + q.y / (rad(1) * EARTH_R), lon: this.o.lon + q.x / this.kx }; }
}

interface PathNode { p: LatLon; altM: number; index: number }

function nodesOf(route: RouteWaypoint[], takeoff: LatLon | null): PathNode[] {
  const nodes: PathNode[] = route.map((w, i) => ({ p: { lat: w.lat, lon: w.lon }, altM: w.altM, index: i }));
  if (takeoff) nodes.unshift({ p: takeoff, altM: 0, index: -1 });
  return nodes;
}

/** Where segment a-b meets segment c-d: t along a-b and u along c-d, or null when they don't cross. */
function intersect(a: XY, b: XY, c: XY, d: XY): { t: number; u: number } | null {
  const rx = b.x - a.x, ry = b.y - a.y, sx = d.x - c.x, sy = d.y - c.y;
  const den = rx * sy - ry * sx;
  if (Math.abs(den) < 1e-9) return null;
  const qx = c.x - a.x, qy = c.y - a.y;
  const t = (qx * sy - qy * sx) / den;
  const u = (qx * ry - qy * rx) / den;
  if (t < 0 || t > 1 || u < 0 || u > 1) return null;
  return { t, u };
}

function angleBetween(a: XY, b: XY, c: XY, d: XY): number {
  const v1 = Math.atan2(b.y - a.y, b.x - a.x), v2 = Math.atan2(d.y - c.y, d.x - c.x);
  let ang = Math.abs(deg(v1 - v2)) % 180;
  if (ang > 90) ang = 180 - ang;
  return ang;
}

/** Every place the route (takeoff leg included) crosses a power line or aerial cable, in route order. */
export function findCrossings(route: RouteWaypoint[], takeoff: LatLon | null, obstacles: Obstacle[]): LineCrossing[] {
  const nodes = nodesOf(route, takeoff);
  const wires = obstacles.filter(isWire);
  if (nodes.length < 2 || wires.length === 0) return [];
  const f = new Frame(nodes[0].p);
  const pts = nodes.map((n) => f.xy(n.p));
  const out: LineCrossing[] = [];
  for (const ob of wires) {
    const wp = (ob.geometry as { pts: LatLon[] }).pts.map((p) => f.xy(p));
    for (let li = 1; li < nodes.length; li++) {
      const a = pts[li - 1], b = pts[li];
      if (Math.hypot(b.x - a.x, b.y - a.y) < 0.01) continue;
      const minX = Math.min(a.x, b.x), maxX = Math.max(a.x, b.x), minY = Math.min(a.y, b.y), maxY = Math.max(a.y, b.y);
      for (let k = 0; k + 1 < wp.length; k++) {
        const c = wp[k], d = wp[k + 1];
        if (Math.max(c.x, d.x) < minX || Math.min(c.x, d.x) > maxX || Math.max(c.y, d.y) < minY || Math.min(c.y, d.y) > maxY) continue;
        const hit = intersect(a, b, c, d);
        if (!hit) continue;
        // A path that touches a corner point shared by two segments counts once.
        if (out.some((x) => x.obstacleId === ob.id && x.fromIndex === nodes[li - 1].index && Math.abs(x.t - hit.t) < 1e-6)) continue;
        out.push({
          obstacleId: ob.id, fromIndex: nodes[li - 1].index, toIndex: nodes[li].index, t: hit.t,
          at: f.ll({ x: a.x + (b.x - a.x) * hit.t, y: a.y + (b.y - a.y) * hit.t }),
          angleDeg: angleBetween(a, b, c, d), segIndex: k,
        });
      }
    }
  }
  out.sort((x, y) => x.fromIndex - y.fromIndex || x.t - y.t);
  return out;
}

/** The line's heights at one crossing. Heights above the ground in metres; *MslM above sea level (null: ground unknown). */
export interface CrossingHeights {
  topAglM: number;
  topSource: TopSource;
  /** True when the top came from a measurement or tagged data, not a default. */
  topKnown: boolean;
  /** What the map data and lidar say, before any manual entry. */
  dataTopAglM: number;
  dataTopSource: TopSource;
  lidarTopAglM: number | null;
  bottomAglM: number | null;
  bottomSource: BottomSource | null;
  groundM: number | null;
  /** The wire can't be higher than where it hangs: top over the highest of the ground here and at both corner points. */
  topMslM: number | null;
  bottomMslM: number | null;
}

const okNum = (v: number | null | undefined): v is number => v != null && Number.isFinite(v);

/**
 * Highest height above ground the lidar saw within 4 m of the wire, 20 m either side of the crossing (null when none), and
 * whether any spot in that window had no lidar (a gap can hide a taller wire or tower).
 */
function lidarNear(ob: Obstacle, c: LineCrossing, hag: (p: LatLon) => number | null): { top: number | null; gaps: boolean } {
  const pts = (ob.geometry as { pts: LatLon[] }).pts;
  const f = new Frame(c.at);
  const a = f.xy(pts[c.segIndex]), b = f.xy(pts[c.segIndex + 1]);
  const len = Math.hypot(b.x - a.x, b.y - a.y);
  if (len < 0.01) return { top: null, gaps: true };
  const ux = (b.x - a.x) / len, uy = (b.y - a.y) / len;
  let best: number | null = null;
  let gaps = false;
  for (let s = -LIDAR_ALONG_M; s <= LIDAR_ALONG_M; s += 2) {
    for (let o = -LIDAR_SIDE_M; o <= LIDAR_SIDE_M; o += 2) {
      const v = hag(f.ll({ x: ux * s - uy * o, y: uy * s + ux * o }));
      if (okNum(v)) { if (best == null || v > best) best = v; } else gaps = true;
    }
  }
  return { top: best, gaps };
}

/**
 * The top and lowest wire of a line at a crossing. Top: the pilot's measurement if given, else the highest of the line's
 * own height (tagged, or its voltage default), towers and FAA obstacles within 10 m of the corner points either side,
 * and lidar near the crossing. Lowest wire: the pilot's measurement only.
 */
export function crossingHeights(
  ob: Obstacle, c: LineCrossing, obstacles: Obstacle[], elev: ElevationFn | null, plan?: PowerLinePlan,
  lidarHag?: ((p: LatLon) => number | null) | null,
): CrossingHeights {
  const ground = (p: LatLon): number | null => { if (!elev) return null; const g = elev(p); return okNum(g) ? g : null; };
  const pts = (ob.geometry as { pts: LatLon[] }).pts;
  const corners = [pts[c.segIndex], pts[c.segIndex + 1]];
  let top = ob.heightM;
  let src: TopSource = ob.heightKnown ? "osm-height" : "osm-default";
  let known = ob.heightKnown;
  for (const o of obstacles) {
    if (o.kind === "powerline" || o.kind === "aerialway" || o.geometry.type !== "point") continue;
    const p = o.geometry.p;
    const corner = corners.find((q) => distanceM(p, q) <= TOWER_SNAP_M);
    if (!corner) continue;
    let h = o.heightM;
    if (o.source === "faa" && okNum(o.topMslM)) { const g = ground(p); if (g != null) h = Math.max(h, o.topMslM - g); }
    if (h > top) { top = h; src = o.source === "faa" ? "faa" : "tower"; }
    if (o.heightKnown) known = true;
  }
  const near = lidarHag ? lidarNear(ob, c, lidarHag) : null;
  const lidar = near?.top ?? null;
  // Lidar only makes the top "known" when it covered the whole window: with gaps it can still raise the top, never vouch for it.
  if (lidar != null) { if (!near?.gaps) known = true; if (lidar > top) { top = lidar; src = "lidar"; } }
  const dataTop = top, dataSrc = src;
  const manualTop = plan && okNum(plan.topAglM) && plan.topAglM > 0 ? plan.topAglM : null;
  const manualBottom = plan && okNum(plan.bottomAglM) && plan.bottomAglM > 0 ? plan.bottomAglM : null;
  const topAgl = manualTop ?? dataTop;
  const g0 = ground(c.at), gA = ground(corners[0]), gB = ground(corners[1]);
  const topMsl = g0 != null && gA != null && gB != null ? Math.max(g0, gA, gB) + topAgl : null;
  return {
    topAglM: topAgl, topSource: manualTop != null ? "manual" : dataSrc, topKnown: manualTop != null || known,
    dataTopAglM: dataTop, dataTopSource: dataSrc, lidarTopAglM: lidar,
    bottomAglM: manualBottom, bottomSource: manualBottom != null ? bottomSourceOf(plan) : null,
    groundM: g0, topMslM: topMsl, bottomMslM: g0 != null && manualBottom != null ? g0 + manualBottom : null,
  };
}

export interface PowerLineOptions {
  /** The obstacle check's sideways buffer and clearance over a top (settings.obstacleBufferM / obstacleClearanceM). */
  bufferM: number;
  clearanceM: number;
  /** Under: how far below the lowest wire, and the least height above the ground. */
  underMarginM: number;
  underFloorM: number;
  /** Lidar height above ground (above-obstacles mode), or null. */
  lidarHag?: ((p: LatLon) => number | null) | null;
  /** Lidar wire points found near a crossing (ui/wireHints.ts), when looked for. Display only. */
  wireHint?: ((obstacleId: string, at: LatLon) => LidarWireHint | null | undefined) | null;
  /** The mission's "Treat lidar wire points as measured" default (settings.powerLineLidarMeasured). Missing = off. */
  lidarMeasuredDefault?: boolean;
}

/** What one crossing looks like on the final route. */
export interface CrossingReadout {
  obstacleId: string;
  name: string;
  /** Route indexes of the final leg (−1 = takeoff). */
  fromIndex: number;
  toIndex: number;
  at: LatLon;
  angleDeg: number;
  heights: CrossingHeights;
  /** The pilot's choice (warn when none). */
  plan: PowerLinePlanMode;
  /** Drone height at the crossing as planned, above sea level (null when the ground at the takeoff is unknown). */
  droneMslM: number | null;
  /** Over/warn: drone above the top. Under: drone below the lowest wire. Null when unknown. */
  clearanceM: number | null;
  /** Under: drone above the ground at the crossing. */
  droneAglM: number | null;
  /** The clearance meets the pilot's margin (warn: the obstacle clearance over the top). Unknown is never ok. */
  ok: boolean;
  /** Why a chosen plan couldn't be made (the crossing then stays as it was). */
  reason: string | null;
  /** The line's keep-out bubble at this crossing (core/powerLineBubble.ts). */
  bubble: Bubble;
  /** Lidar wire points near the crossing (display only; core/ept.ts wireHint), when looked for. */
  lidarWire?: LidarWireHint | null;
  /** Under, as planned: true when it stands on an estimated lowest wire with the pilot's bypass. */
  bypass: boolean;
  /** Under, as planned: true when it stands on lidar wire points treated as measured (no bypass needed). */
  lidarMeasured: boolean;
  /** How far the lowest wire can be trusted (null when there's none). */
  bottomTrust: BottomTrust | null;
  /** Under, as planned: route indexes of the spots either side of the line (the stretch flown under it); −1 = takeoff. */
  underFromIndex: number | null;
  underToIndex: number | null;
  /** With the lowest wire from lidar: the survey, its year and its number of wire points. */
  lidarSurvey: string | null;
  lidarYear: number | null;
  lidarPoints: number | null;
}

/** "USGS 3DEP lidar, CA_X (2018), 40 points": a lidar lowest wire's source, survey year and point count. */
export const lidarFacts = (r: Pick<CrossingReadout, "lidarSurvey" | "lidarYear" | "lidarPoints">) =>
  `${r.lidarSurvey ?? "survey not named"} (${r.lidarYear ?? "year not given"}), ${r.lidarPoints ?? "?"} point${r.lidarPoints === 1 ? "" : "s"}`;

/** What a lidar point cloud's classified wire points say near a crossing. Display only: never used for planning. */
export interface LidarWireHint {
  lowestAglM: number;
  highestAglM: number;
  points: number;
  source: string;
  year: number | null;
}

export interface PowerLinePlanResult {
  route: RouteWaypoint[];
  /** Plain spots added (spots already inside a span are moved, not counted). */
  added: number;
  /** Plans that couldn't be made: obstacle id, where, and why in plain words. */
  failures: Array<{ obstacleId: string; at: LatLon; reason: string }>;
}

const ft = (m: number) => `${Math.round(m * 3.28084)} ft (${Math.round(m)} m)`;

interface Span {
  s0: number; s1: number;
  ids: string[];
  over: number | null;
  ceiling: number | null;
  floor: number | null;
  /** Where each crossing is, for reporting failures. */
  ats: LatLon[];
}

/**
 * Applies the pilot's over/under choices: for each crossing with a plan, a span of path from the obstacle buffer + 2 m
 * before the line to the same distance after it, flown level over the top + clearance (over) or under the lowest wire −
 * margin (under). Plain spots mark the span's ends; spots already inside it get the span's height. Spans that overlap
 * merge. A plan that can't be made leaves the route as it was there and says why.
 */
export function applyPowerLinePlans(
  route: RouteWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null, takeoffGroundM: number | null,
  obstacles: Obstacle[], plans: Record<string, PowerLinePlan> | undefined, opts: PowerLineOptions,
): PowerLinePlanResult {
  const none: PowerLinePlanResult = { route, added: 0, failures: [] };
  const planned = plans ? Object.entries(plans).filter(([, p]) => p && (p.mode === "over" || p.mode === "under")) : [];
  if (!planned.length || route.length === 0) return none;
  const byId = new Map(obstacles.map((o) => [o.id, o]));
  const crossings = findCrossings(route, takeoff, obstacles).filter((c) => plans?.[c.obstacleId] && (plans[c.obstacleId].mode === "over" || plans[c.obstacleId].mode === "under"));
  if (!crossings.length) return none;
  const failures: PowerLinePlanResult["failures"] = [];
  const name = (id: string) => byId.get(id)?.name.toLowerCase() ?? "line";
  const ground = (p: LatLon): number | null => { if (!elev) return null; const g = elev(p); return okNum(g) ? g : null; };
  const tg = okNum(takeoffGroundM) ? takeoffGroundM : null;
  if (tg == null) {
    for (const c of crossings) failures.push({ obstacleId: c.obstacleId, at: c.at, reason: "The ground height at the takeoff isn't known, so no height over or under the line can be set." });
    return { route, added: 0, failures };
  }

  // The path as distances: node i sits at s[i] metres from the start (the takeoff when there is one).
  const nodes = nodesOf(route, takeoff);
  const s: number[] = [0];
  for (let i = 1; i < nodes.length; i++) s.push(s[i - 1] + distanceM(nodes[i - 1].p, nodes[i].p));
  const total = s[s.length - 1];
  const legOf = (x: number): number => { let i = 1; while (i < nodes.length - 1 && s[i] < x) i++; return i; };
  const posAt = (x: number): LatLon => {
    const i = legOf(x);
    const a = nodes[i - 1], b = nodes[i];
    const len = s[i] - s[i - 1];
    const t = len > 0 ? Math.min(1, Math.max(0, (x - s[i - 1]) / len)) : 0;
    return { lat: a.p.lat + (b.p.lat - a.p.lat) * t, lon: a.p.lon + (b.p.lon - a.p.lon) * t };
  };
  /** Planned height above takeoff at x: straight between spots, except the takeoff leg is flown at spot 1's height. */
  const altAt = (x: number): number => {
    const i = legOf(x);
    const a = nodes[i - 1], b = nodes[i];
    if (a.index === -1) return b.altM;
    const len = s[i] - s[i - 1];
    const t = len > 0 ? Math.min(1, Math.max(0, (x - s[i - 1]) / len)) : 0;
    return a.altM + (b.altM - a.altM) * t;
  };
  const nodeIndexOf = (idx: number) => nodes.findIndex((n) => n.index === idx);

  const spans: Span[] = [];
  for (const c of crossings) {
    const ob = byId.get(c.obstacleId);
    const plan = plans![c.obstacleId];
    if (!ob) continue;
    const fail = (reason: string) => failures.push({ obstacleId: c.obstacleId, at: c.at, reason });
    if (c.angleDeg < MIN_CROSSING_ANGLE_DEG) { fail(`The path crosses the ${name(c.obstacleId)} at only ${Math.round(c.angleDeg)}°, almost along it. Cross it closer to square (at least ${MIN_CROSSING_ANGLE_DEG}°).`); continue; }
    const h = crossingHeights(ob, c, obstacles, elev, plan, opts.lidarHag);
    const ni = nodeIndexOf(c.toIndex);
    const sc = s[ni - 1] + (s[ni] - s[ni - 1]) * c.t;
    // Spots go just outside the line's keep-out bubble (core/powerLineBubble.ts), never inside the obstacle buffer.
    const off = (bufferForObstacle(ob, opts.bufferM) + SPAN_EXTRA_M) / Math.sin(rad(c.angleDeg));
    const s0 = sc - off, s1 = sc + off;
    if (s0 < 0) { fail(`The ${takeoff ? "takeoff" : "first spot"} is too close to the ${name(c.obstacleId)} to cross it on a planned height. Start further from the line.`); continue; }
    if (s1 > total) { fail(`The route ends too close to the ${name(c.obstacleId)} to cross it on a planned height. End further from the line.`); continue; }
    if (h.groundM == null || h.topMslM == null) { fail(`The ground height at the ${name(c.obstacleId)}'s crossing isn't known, so no height over or under it can be set.`); continue; }
    const span: Span = { s0, s1, ids: [c.obstacleId], over: null, ceiling: null, floor: null, ats: [c.at] };
    if (plan.mode === "over") {
      span.over = h.topMslM - tg + opts.clearanceM;
    } else {
      if (h.bottomMslM == null) { fail(`Flying under the ${name(c.obstacleId)} needs your measured height of its lowest wire.`); continue; }
      if (!underAllowed(plan, opts.lidarMeasuredDefault)) { fail(lidarRefusedText(plan, opts.lidarMeasuredDefault) ?? ESTIMATE_REFUSED_TEXT); continue; }
      span.ceiling = h.bottomMslM - tg - opts.underMarginM;
      // Highest ground along the span (every 2 m); any gap blocks the plan.
      let gMax = -Infinity;
      let gap = false;
      for (let x = s0; x <= s1 + 1e-6; x += 2) { const g = ground(posAt(Math.min(x, s1))); if (g == null) { gap = true; break; } gMax = Math.max(gMax, g); }
      if (gap) { fail(`The ground height under part of the path beneath the ${name(c.obstacleId)} isn't known, so a safe height under it can't be set.`); continue; }
      span.floor = Math.max(gMax - tg + opts.underFloorM, APP_MIN_ALT_M);
    }
    spans.push(span);
  }

  // Merge overlapping spans; a stretch can't be both over and under.
  spans.sort((a, b) => a.s0 - b.s0);
  const merged: Span[] = [];
  for (const sp of spans) {
    const last = merged[merged.length - 1];
    if (last && sp.s0 <= last.s1 + 1) {
      last.s1 = Math.max(last.s1, sp.s1);
      last.ids.push(...sp.ids); last.ats.push(...sp.ats);
      if (sp.over != null) last.over = Math.max(last.over ?? -Infinity, sp.over);
      if (sp.ceiling != null) last.ceiling = Math.min(last.ceiling ?? Infinity, sp.ceiling);
      if (sp.floor != null) last.floor = Math.max(last.floor ?? -Infinity, sp.floor);
    } else merged.push({ ...sp, ids: [...sp.ids], ats: [...sp.ats] });
  }

  interface Ready { s0: number; s1: number; alt: (x: number) => number; under: boolean }
  const ready: Ready[] = [];
  const f = new Frame(nodes[0].p);
  for (const sp of merged) {
    const failAll = (reason: string) => sp.ids.forEach((id, i) => failures.push({ obstacleId: id, at: sp.ats[i], reason }));
    const label = sp.ids.length > 1 ? "these lines" : `the ${name(sp.ids[0])}`;
    if (sp.over != null && sp.ceiling != null) { failAll("These lines are too close together to fly over one and under the other. Choose the same way for both, or cross them further apart."); continue; }
    // The span's ends must be clear of every line in it by the buffer (a path that turns near the line isn't).
    const ends = [posAt(sp.s0), posAt(sp.s1)];
    const tooNear = sp.ids.some((id) => { const ob = byId.get(id); return !!ob && ends.some((e) => distToLine(f, e, ob) < bufferForObstacle(ob, opts.bufferM) + 1); });
    if (tooNear) { failAll(`The path turns near ${label}, so it can't be crossed on a planned height. Cross it on a straight stretch.`); continue; }
    if (sp.over != null) {
      const need = sp.over;
      if (need > APP_MAX_ALT_M) { failAll(`Flying over ${label} would take ${ft(need)} above the takeoff, over the drone app's 400 ft limit. Move the path or fly under it.`); continue; }
      // The legal 400 ft above the ground, anywhere along the span.
      let worstAgl = 0;
      let groundGap = false;
      for (let x = sp.s0; x <= sp.s1 + 1e-6; x += 5) { const g = ground(posAt(Math.min(x, sp.s1))); if (g == null) groundGap = true; else worstAgl = Math.max(worstAgl, need + tg - g); }
      if (groundGap) { failAll(`The ground height isn't known all along the crossing of ${label}, so the 400 ft legal limit can't be checked there. Load ground heights for it, or move the path.`); continue; }
      if (worstAgl > LEGAL_MAX_AGL_M) { failAll(`Flying over ${label} would take ${ft(worstAgl)} above the ground, over the 400 ft legal limit. Move the path or fly under it.`); continue; }
      ready.push({ s0: sp.s0, s1: sp.s1, under: false, alt: (x) => Math.max(need, altAt(x)) });
    } else if (sp.ceiling != null && sp.floor != null) {
      if (sp.floor > sp.ceiling) {
        const room = sp.ceiling - sp.floor;
        failAll(`There isn't room to fly under ${label}: your margin below the lowest wire and the least height above the ground (and the drone app's 16 ft above the takeoff) leave ${ft(room)}. Fly over it, or check the measurements and margins.`);
        continue;
      }
      const c = sp.ceiling;
      ready.push({ s0: sp.s0, s1: sp.s1, under: true, alt: () => c });
    }
  }
  if (!ready.length) return { route, added: 0, failures };

  // Rebuild the route: span ends become plain spots (or move a spot already there), spots inside get the span's height.
  const out: RouteWaypoint[] = [];
  let added = 0;
  const inSpan = (x: number) => ready.find((r) => x > r.s0 + 0.5 && x < r.s1 - 0.5);
  const withAlt = (w: RouteWaypoint, altM: number): RouteWaypoint => ({ ...w, actions: w.actions.map((a) => ({ ...a })), altM, aglM: w.aglM + (altM - w.altM) });
  const ends = ready.flatMap((r) => [{ x: r.s0, alt: r.alt(r.s0) }, { x: r.s1, alt: r.alt(r.s1) }]).sort((a, b) => a.x - b.x);
  if (nodes[0].index === 0) out.push(withAlt(route[0], route[0].altM));
  for (let i = 1; i < nodes.length; i++) {
    const b = route[nodes[i].index];
    for (const e of ends) {
      if (e.x <= s[i - 1] + 0.5 || e.x >= s[i] - 0.5) continue;
      const q = posAt(e.x);
      const g = ground(q);
      // stop: true: the drone app flies spots with nothing to do straight through, blending height along the stretch
      // and rounding the corner (core RouteRun.kt). At a line's approach or exit it must instead arrive at this exact
      // point at this exact height, so the span is flown level and never entered mid-climb or mid-descent.
      const spot: RouteWaypoint = {
        ...b, lat: q.lat, lon: q.lon, actions: [], added: "powerline", altM: e.alt, stop: true,
        groundM: g, aglM: g != null ? e.alt + tg - g : e.alt,
      };
      delete spot.pano;
      delete spot.poiId;
      out.push(spot);
      added++;
    }
    const x = s[i];
    const endHere = ends.find((e) => Math.abs(e.x - x) <= 0.5);
    const sp = inSpan(x);
    const kept = withAlt(b, endHere ? endHere.alt : sp ? sp.alt(x) : b.altM);
    out.push(endHere ? { ...kept, stop: true } : kept);   // a span end that lands on a spot already there: stop there too
  }
  return { route: out.map((w, i) => ({ ...w, index: i })), added, failures };
}

function distToLine(f: Frame, p: LatLon, ob: Obstacle): number {
  const q = f.xy(p);
  const pts = (ob.geometry as { pts: LatLon[] }).pts.map((x) => f.xy(x));
  let best = Infinity;
  for (let k = 0; k + 1 < pts.length; k++) {
    const a = pts[k], b = pts[k + 1];
    const dx = b.x - a.x, dy = b.y - a.y;
    const l2 = dx * dx + dy * dy;
    const t = l2 > 0 ? Math.min(1, Math.max(0, ((q.x - a.x) * dx + (q.y - a.y) * dy) / l2)) : 0;
    best = Math.min(best, Math.hypot(q.x - a.x - dx * t, q.y - a.y - dy * t));
  }
  return best;
}

/**
 * How every crossing on the final route looks: heights, the drone's height there, the clearance and whether it meets the
 * margin. Plans that failed carry their reason. Unknown heights are never ok.
 */
export function crossingReadouts(
  route: RouteWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null, takeoffGroundM: number | null,
  obstacles: Obstacle[], plans: Record<string, PowerLinePlan> | undefined, opts: PowerLineOptions,
  failures: PowerLinePlanResult["failures"] = [],
): CrossingReadout[] {
  const byId = new Map(obstacles.map((o) => [o.id, o]));
  const nodes = nodesOf(route, takeoff);
  const tg = okNum(takeoffGroundM) ? takeoffGroundM : null;
  const out: CrossingReadout[] = [];
  for (const c of findCrossings(route, takeoff, obstacles)) {
    const ob = byId.get(c.obstacleId);
    if (!ob) continue;
    const plan = plans?.[c.obstacleId];
    const mode: PowerLinePlanMode = plan?.mode === "over" || plan?.mode === "under" ? plan.mode : "warn";
    const h = crossingHeights(ob, c, obstacles, elev, plan, opts.lidarHag);
    const a = nodes.find((n) => n.index === c.fromIndex)!, b = nodes.find((n) => n.index === c.toIndex)!;
    const alt = a.index === -1 ? b.altM : a.altM + (b.altM - a.altM) * c.t;
    const droneMsl = tg != null ? tg + alt : null;
    let clearance: number | null = null;
    let ok = false;
    const droneAgl = droneMsl != null && h.groundM != null ? droneMsl - h.groundM : null;
    if (mode === "under") {
      if (droneMsl != null && h.bottomMslM != null) clearance = h.bottomMslM - droneMsl;
      ok = clearance != null && droneAgl != null && clearance >= opts.underMarginM - 0.05 && droneAgl >= opts.underFloorM - 0.05;
    } else {
      if (droneMsl != null && h.topMslM != null) clearance = droneMsl - h.topMslM;
      ok = clearance != null && clearance >= opts.clearanceM - 0.05;
    }
    const failure = mode !== "warn" ? failures.find((x) => x.obstacleId === c.obstacleId && distanceM(x.at, c.at) < 3) : undefined;
    if (failure) ok = false;
    // The stretch flown under the line: the spots at the crossing's planned height either side of it, but only within
    // the span the planner sets for this crossing (applyPowerLinePlans), so a route that was already flat there marks
    // just the spots it added or moved, never the whole mission.
    let underFrom: number | null = null, underTo: number | null = null;
    if (mode === "under" && !failure && a.index >= 0) {
      const level = alt;
      const reach = (bufferForObstacle(ob, opts.bufferM) + SPAN_EXTRA_M) / Math.sin(rad(c.angleDeg)) + 1;
      const atLevel = (k: number) => Math.abs(route[k].altM - level) < 0.05;
      let i = c.fromIndex, di = distanceM(c.at, route[i]);
      while (i - 1 >= 0 && atLevel(i - 1) && di + distanceM(route[i], route[i - 1]) <= reach) { di += distanceM(route[i], route[i - 1]); i--; }
      let j = c.toIndex, dj = distanceM(c.at, route[j]);
      while (j + 1 < route.length && atLevel(j + 1) && dj + distanceM(route[j], route[j + 1]) <= reach) { dj += distanceM(route[j], route[j + 1]); j++; }
      if (Math.abs(route[c.fromIndex].altM - level) < 0.05 && Math.abs(route[c.toIndex].altM - level) < 0.05) { underFrom = i; underTo = j; }
    } else if (mode === "under" && !failure) { underFrom = -1; underTo = c.toIndex; }
    const lidarBottom = h.bottomSource === "lidar";
    const trust = h.bottomSource != null ? bottomTrustOf(plan, opts.lidarMeasuredDefault) : null;
    const plannedUnder = mode === "under" && !failure;
    out.push({
      obstacleId: c.obstacleId, name: ob.name, fromIndex: c.fromIndex, toIndex: c.toIndex, at: c.at, angleDeg: c.angleDeg,
      heights: h, plan: mode, droneMslM: droneMsl, clearanceM: clearance, droneAglM: droneAgl, ok, reason: failure?.reason ?? null,
      // The bubble's floor rises only under a plan that was made (never under a refused one).
      bubble: bubbleAt(ob, h.topMslM, h.groundM, opts.clearanceM, mode === "under" && !failure ? { bottomWireMslM: h.bottomMslM, marginM: opts.underMarginM } : null),
      lidarWire: opts.wireHint?.(c.obstacleId, c.at) ?? null,
      bypass: plannedUnder && trust === "estimate" && !!plan?.bypass?.confirmedAt,
      lidarMeasured: plannedUnder && trust === "lidar-measured",
      bottomTrust: trust,
      underFromIndex: underFrom, underToIndex: underTo,
      lidarSurvey: lidarBottom ? plan?.lidarSurvey ?? null : null,
      lidarYear: lidarBottom && typeof plan?.lidarYear === "number" ? plan.lidarYear : null,
      lidarPoints: lidarBottom && typeof plan?.lidarPoints === "number" ? plan.lidarPoints : null,
    });
  }
  return out;
}

/** The obstacle list the route check should use: a line with a plan or a measured top is checked against its top here. */
export function effectiveObstacles(obstacles: Obstacle[], readouts: CrossingReadout[]): Obstacle[] {
  const top = new Map<string, { h: number; known: boolean }>();
  for (const r of readouts) {
    const cur = top.get(r.obstacleId);
    if (!cur || r.heights.topAglM > cur.h) top.set(r.obstacleId, { h: r.heights.topAglM, known: r.heights.topSource === "manual" || r.heights.topKnown });
  }
  return obstacles.map((o) => {
    const t = top.get(o.id);
    if (!t || !isWire(o)) return o;
    if (Math.abs(t.h - o.heightM) < 1e-9) return o;
    return { ...o, heightM: t.h, heightKnown: t.known || o.heightKnown };
  });
}

/** One line for the file's top-level powerLines (docs/POWER_LINES.md). */
export interface PowerLineFileEntry {
  id: string;
  name: string;
  pts: LatLon[];
  topAglM: number;
  topSource: TopSource;
  bottomAglM: number | null;
  bottomSource: BottomSource | null;
  /**
   * How far the lowest wire can be trusted: "measured", "lidar-measured" (lidar wire points the pilot treated as
   * measured) or "estimate". Readers should take anything else, or a missing value with a bottomAglM, as an estimate.
   */
  bottomTrust: BottomTrust | null;
  /** With bottomSource "lidar": the survey, its year and its number of wire points. */
  lidarSurvey?: string | null;
  lidarYear?: number | null;
  lidarPoints?: number | null;
  /** Keep-out bubble half-width either side of the line, metres, and the voltage it was worked out from (null: assumed). */
  bubbleHalfWidthM: number;
  voltageKv: number | null;
  crossings: Array<{
    lat: number; lon: number; fromIndex: number; toIndex: number; groundM: number | null; topMslM: number | null;
    bottomMslM: number | null; plan: PowerLinePlanMode; droneMslM: number | null; clearanceM: number | null; ok: boolean;
    bubbleTopMslM: number | null; bubbleBottomMslM: number | null;
    lidarWire?: LidarWireHint;
    /** Under as planned: the spots either side of the line; bypass when it stands on an estimate. */
    underFromIndex?: number; underToIndex?: number; bypass?: boolean;
    /** Under as planned on lidar wire points treated as measured (never together with bypass). */
    lidarMeasured?: boolean;
  }>;
}

const r7 = (v: number) => Math.round(v * 1e7) / 1e7;
const r2n = (v: number | null) => (v == null ? null : Math.round(v * 100) / 100);

/** The line's shape near the crossings (corner points within 600 m of any crossing, plus the corners around each), at most 200 points. */
function clippedShape(ob: Obstacle, rs: CrossingReadout[]): LatLon[] {
  const pts = (ob.geometry as { pts: LatLon[] }).pts;
  const keep: number[] = [];
  pts.forEach((p, i) => { if (rs.some((r) => distanceM(p, r.at) <= 600)) keep.push(i); });
  // Always the two corners around each crossing, so the drawn wire passes through it.
  for (const r of rs) {
    let bi = 0, bd = Infinity;
    pts.forEach((p, i) => { const d = distanceM(p, r.at); if (d < bd) { bd = d; bi = i; } });
    for (const i of [bi - 1, bi, bi + 1]) if (i >= 0 && i < pts.length && !keep.includes(i)) keep.push(i);
  }
  keep.sort((a, b) => a - b);
  let out = keep.map((i) => pts[i]);
  if (out.length > MAX_FILE_POINTS) {
    const step = out.length / MAX_FILE_POINTS;
    out = Array.from({ length: MAX_FILE_POINTS }, (_, k) => out[Math.min(out.length - 1, Math.round(k * step))]);
  }
  return out.map((p) => ({ lat: r7(p.lat), lon: r7(p.lon) }));
}

/** The file's powerLines list: one entry per crossed line, each with its crossings. Empty when nothing is crossed. */
export function powerLinesForFile(readouts: CrossingReadout[], obstacles: Obstacle[]): PowerLineFileEntry[] {
  const byId = new Map(obstacles.map((o) => [o.id, o]));
  const groups = new Map<string, CrossingReadout[]>();
  for (const r of readouts) { const g = groups.get(r.obstacleId); if (g) g.push(r); else groups.set(r.obstacleId, [r]); }
  const out: PowerLineFileEntry[] = [];
  for (const [id, rs] of groups) {
    const ob = byId.get(id);
    if (!ob) continue;
    const top = rs.reduce((m, r) => (r.heights.topAglM > m.heights.topAglM ? r : m), rs[0]);
    out.push({
      id, name: ob.name, pts: clippedShape(ob, rs),
      topAglM: Math.round(top.heights.topAglM * 100) / 100, topSource: top.heights.topSource,
      bottomAglM: r2n(rs[0].heights.bottomAglM), bottomSource: rs[0].heights.bottomSource, bottomTrust: rs[0].bottomTrust,
      ...(rs[0].heights.bottomSource === "lidar" ? { lidarSurvey: rs[0].lidarSurvey, lidarYear: rs[0].lidarYear, lidarPoints: rs[0].lidarPoints } : {}),
      bubbleHalfWidthM: Math.round(rs[0].bubble.halfWidthM * 100) / 100, voltageKv: rs[0].bubble.kvKnown ? rs[0].bubble.kv : null,
      crossings: rs.map((r) => ({
        lat: r7(r.at.lat), lon: r7(r.at.lon), fromIndex: r.fromIndex, toIndex: r.toIndex, groundM: r2n(r.heights.groundM),
        topMslM: r2n(r.heights.topMslM), bottomMslM: r2n(r.heights.bottomMslM), plan: r.plan, droneMslM: r2n(r.droneMslM),
        clearanceM: r2n(r.clearanceM), ok: r.ok,
        bubbleTopMslM: r2n(r.bubble.topMslM), bubbleBottomMslM: r2n(r.bubble.bottomMslM),
        ...(r.underFromIndex != null && r.underToIndex != null ? { underFromIndex: r.underFromIndex, underToIndex: r.underToIndex } : {}),
        ...(r.bypass ? { bypass: true } : {}),
        ...(r.lidarMeasured ? { lidarMeasured: true } : {}),
        ...(r.lidarWire ? { lidarWire: { ...r.lidarWire, lowestAglM: Math.round(r.lidarWire.lowestAglM * 100) / 100, highestAglM: Math.round(r.lidarWire.highestAglM * 100) / 100 } } : {}),
      })),
    });
  }
  return out;
}

/** "OpenStreetMap height tag", "your measurement", … for the card and the AI check pack. */
export const TOP_SOURCE_TEXT: Record<TopSource, string> = {
  manual: "your measurement",
  "osm-height": "OpenStreetMap height",
  "osm-default": "assumed (no height in the map data)",
  tower: "OpenStreetMap tower height",
  faa: "FAA obstacle file",
  lidar: "lidar (highest return near the crossing)",
};

/**
 * Reads settings.powerLinePlans from saved JSON, keeping only well-formed entries. A bypass is dropped unless keepBypass
 * (the planner's own autosave and undo): a mission file opened from anyone never arrives bypassed.
 */
export function parsePowerLinePlans(v: unknown, opts: { keepBypass?: boolean } = {}): Record<string, PowerLinePlan> | undefined {
  if (!v || typeof v !== "object" || Array.isArray(v)) return undefined;
  const out: Record<string, PowerLinePlan> = {};
  for (const [id, raw] of Object.entries(v as Record<string, unknown>)) {
    if (!raw || typeof raw !== "object" || id.length > 100) continue;
    const o = raw as Record<string, unknown>;
    const mode = o.mode === "over" || o.mode === "under" || o.mode === "warn" ? o.mode : null;
    if (!mode) continue;
    const p: PowerLinePlan = { mode };
    if (typeof o.topAglM === "number" && Number.isFinite(o.topAglM) && o.topAglM > 0 && o.topAglM < 1000) p.topAglM = o.topAglM;
    if (typeof o.bottomAglM === "number" && Number.isFinite(o.bottomAglM) && o.bottomAglM > 0 && o.bottomAglM < 1000) {
      p.bottomAglM = o.bottomAglM;
      // Older plans had no source: their lowest wire was always the pilot's measurement. A source this planner doesn't
      // know never reads as measured.
      const bs = o.bottomSource;
      p.bottomSource = bs === "lidar" || bs === "estimate" || bs === "manual" ? bs : bs === undefined || bs === null ? "manual" : "estimate";
      if (p.bottomSource === "estimate" && o.bottomSourceUnset === true) p.bottomSourceUnset = true;
      if (p.bottomSource === "lidar") {
        if (typeof o.lidarSurvey === "string" && o.lidarSurvey.trim()) p.lidarSurvey = o.lidarSurvey.trim().slice(0, 120);
        if (typeof o.lidarYear === "number" && Number.isInteger(o.lidarYear) && o.lidarYear > 1990 && o.lidarYear < 2200) p.lidarYear = o.lidarYear;
        if (typeof o.lidarPoints === "number" && Number.isInteger(o.lidarPoints) && o.lidarPoints > 0 && o.lidarPoints < 1e7) p.lidarPoints = o.lidarPoints;
        // Treating lidar as measured stands in for a bypass, so it's never taken from an opened file either.
        if (opts.keepBypass && typeof o.lidarMeasured === "boolean") p.lidarMeasured = o.lidarMeasured;
      }
      // A bypass is never taken from an opened file: whoever flies it makes their own in the Power lines card.
      const b = o.bypass as Record<string, unknown> | undefined;
      if (opts.keepBypass && isEstimateSource(p.bottomSource) && b && typeof b === "object" && typeof b.confirmedAt === "string"
        && b.confirmedAt.length <= 40 && !Number.isNaN(Date.parse(b.confirmedAt))) {
        p.bypass = { confirmedAt: b.confirmedAt };
      }
    }
    out[id] = p;
  }
  return Object.keys(out).length ? out : undefined;
}
