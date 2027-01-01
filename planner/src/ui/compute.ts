// Turns the plan into everything the screen shows: route, heights, clearances, estimate and warnings.
// Pure (no DOM), so it is tested in Node.
import type { DroneKind, ElevationFn, GridItem, LatLon, Plan, RawWaypoint, RouteWaypoint, Warning } from "../core/types";
import { generateItem, generateRoute } from "../core/generate";
import { addTerrainSpots, applyHeights, legClearances, terrainGaps, type LegClearance, type TerrainGaps, type TerrainSpotResult } from "../core/heights";
import { estimate, stopsAt, type MissionEstimate } from "../core/estimate";
import { slowLegs, type SlowLeg } from "../core/legTiming";
import { fmtEntry } from "./units";
import { checkMission, fmtHeight } from "../core/warnings";
import { checkRoute, type Zone } from "../core/airspace";
import { addSafeStart, type SafeStartResult } from "../core/safeStart";
import { checkObstacles, obstacleWarnings, DEFAULT_OBSTACLE_OPTIONS } from "../core/obstacles";
import type { Obstacle, ObstacleConflict } from "../core/obstacleTypes";
import { cameraSpec, effectiveOverlap, footprintM, gsdCmPerPx, overlapAtPct, shutterForSharp, spacingM } from "../core/camera";
import { areaM2, distanceM } from "../core/geo";
import { checkBoundary, type BoundaryResult } from "../core/boundary";
import { spotList } from "../core/missionFile";
import { retargetOrbitGimbals } from "../core/targeting";
import { heightChecks, warningChecks, type Check } from "../core/checks";
import { applySurfaceHeights, SurfaceModel, type SurfaceHeightsResult } from "../core/surface";
import { surfaceOptions, surfaceReport, surfaceWarnings, type SurfaceLoaderInfo, type SurfaceReport } from "../core/surfaceReport";
import { checkZones, zoneWarnings, ZONE_DISCLAIMER, type ZoneConflict } from "../core/zones";
import { defaultPartTimeS, MAX_PARTS, measureParts, splitByBattery, type MissionPart, type SplitResult } from "../core/split";
import { APP_MAX_LEG_M } from "../core/warnings";
import {
  applyPowerLinePlans, crossingReadouts, lidarFacts, effectiveObstacles, powerLinesForFile, underAllowed, OLD_LIDAR_YEARS, DEFAULT_UNDER_FLOOR_M, DEFAULT_UNDER_MARGIN_M,
  TOP_SOURCE_TEXT, type CrossingReadout, type PowerLineFileEntry, type PowerLineOptions,
} from "../core/powerLines";
import { bufferForObstacle } from "../core/powerLineBubble";

/** What the ground-height loader is doing (ui/terrain.ts). */
export type TerrainLoaderStatus = "idle" | "loading" | "ready" | "partial" | "offline" | "tooBig";

export interface TerrainLoaderInfo {
  status: TerrainLoaderStatus;
  /** False when some of these points lie in tiles the loader hasn't tried yet (the plan changed since the last load). */
  isFresh?: (points: LatLon[]) => boolean;
  /** A loaded ground model (File › Load ground model…): whether it has a height at p, and its name. */
  groundModel?: { name: string; covers: (p: LatLon) => boolean };
}

export type HeightsState = "none" | "loading" | "stale" | "unavailable" | "incomplete" | "ready";

export interface HeightsReport {
  terrainFollow: boolean;
  state: HeightsState;
  /** One line for the status area, e.g. "Ground heights: incomplete (12 of 340 points have no data)". */
  text: string;
  gaps: TerrainGaps;
  /** True when a flight file can't be saved: terrain follow is on and the heights can't all be set against the ground. */
  blocked: boolean;
  /** Exactly what is missing or why it waits, one line each. */
  blockLines: string[];
}

export interface Computed {
  raw: RawWaypoint[];
  route: RouteWaypoint[];
  clearances: LegClearance[];
  est: MissionEstimate;
  warnings: Warning[];
  /** generateRoute's error, in plain English, when the route couldn't be built. */
  error: string | null;
  /** True when ground heights were known for the takeoff and the route. */
  elevKnown: boolean;
  takeoffGroundM: number | null;
  /** Where the route passes too close to a known obstacle (one per obstacle). */
  conflicts: ObstacleConflict[];
  heights: HeightsReport;
  /** Terrain spots added inside legs (null when terrain follow or terrain spots are off). */
  terrainSpots: TerrainSpotResult | null;
  /** The review boundary check (null when no boundary is set). */
  boundary: BoundaryResult | null;
  /** Obstacle ids whose override was set for a different conflict than the one there now. */
  overridesToReview: string[];
  /** The safe start climb added before the first leg (climbM null when none). */
  safeStart: SafeStartResult;
  /** Ground-data and clearance checks along the route, each with its place on the map (core/checks.ts). */
  heightChecks: Check[];
  /** Every other warning (not info) as a check row with its place on the map, when it names one. */
  otherChecks: Check[];
  /** Split by battery (null when off); parts is empty when the route fits one battery. */
  split: SplitResult | null;
  parts: MissionPart[];
  /** Where the route breaks the pilot's own zones (one per zone). */
  zoneConflicts: ZoneConflict[];
  /** With a ground model loaded: route spots it doesn't cover (online tiles used there), and whether the takeoff is outside. */
  outsideGroundModel: { spots: number[]; takeoff: boolean } | null;
  /** Above-obstacles mode: the surface heights step's result (null in ground mode). */
  surface?: SurfaceHeightsResult | null;
  /** Above-obstacles mode: the state of the obstacle heights and whether saving is blocked (null in ground mode). */
  surfaceReport?: SurfaceReport | null;
  /** Every power line crossing on the final route, with its heights, plan and clearance (core/powerLines.ts). */
  powerLines?: CrossingReadout[];
  /** The same, as the file's top-level powerLines. */
  powerLineFile?: PowerLineFileEntry[];
  /** Plain spots the power line plans added. */
  powerLineSpots?: number;
}

/**
 * Above-obstacles mode stands on the ground heights exactly as terrain follow does (spot heights need the ground under
 * them), so the ground part runs with terrain follow on. Terrain spots are off: the surface step adds its own spots.
 */
function groundPartOf(plan: Plan): Plan {
  return { ...plan, settings: { ...plan.settings, terrainFollow: true, terrainSpots: false } };
}

const ORDER: Record<Warning["level"], number> = { danger: 0, caution: 1, info: 2 };
/** The drone app skips a hover action longer than this (core Mission.kt, waypoint parsing). */
export const APP_MAX_HOVER_S = 600;
const MAX_LISTED = 5;

const spotName = (i: number, n: number) => (i < 0 ? "takeoff" : i >= n ? "takeoff (return home)" : `spot ${i + 1}`);

/**
 * The short note an override remembers: which shape (or the takeoff), how far from the obstacle and how far above (+)
 * or below (-) its top, to 1 m. Not keyed by spot numbers, which shift when terrain or long-leg spots are added.
 */
export function overrideNote(c: Pick<ObstacleConflict, "toIndex" | "distanceM" | "marginM">, route: RouteWaypoint[], plan: Plan): string {
  const w = c.toIndex >= 0 ? route[c.toIndex] : undefined;
  const it = w ? plan.items[w.item] : undefined;
  const where = c.toIndex < 0 ? "takeoff" : it ? it.name : "route";
  const d = Math.round(c.distanceM) || 0;
  const m = Math.round(c.marginM) || 0;
  return `${where}, ${d} m away, ${m > 0 ? "+" : ""}${m} m`;
}

/** True when two override notes describe the same conflict: same shape, distance and margin within 2 m. */
export function sameOverrideNote(a: string | undefined, b: string): boolean {
  if (!a) return false;
  if (a === b) return true;
  const re = /^(.*), (-?\d+) m away, \+?(-?\d+) m$/;
  const x = re.exec(a), y = re.exec(b);
  if (!x || !y || x[1] !== y[1]) return false;
  return Math.abs(Number(x[2]) - Number(y[2])) <= 2 && Math.abs(Number(x[3]) - Number(y[3])) <= 2;
}

/** The state of the ground heights for this plan, and whether a terrain-follow file is blocked. */
export function heightsReport(plan: Plan, route: RouteWaypoint[], gaps: TerrainGaps, loader: TerrainLoaderInfo | undefined, fresh: boolean): HeightsReport {
  const tf = plan.settings.terrainFollow;
  const status = loader?.status ?? "ready";
  const anything = !!plan.takeoff || route.length > 0;
  const known = gaps.samples - gaps.missing;
  let state: HeightsState;
  if (!anything) state = "none";
  else if (status === "loading") state = "loading";
  else if (!fresh) state = "stale";
  else if (gaps.missing === 0) state = "ready";
  else if (known === 0 || status === "tooBig") state = "unavailable";
  else state = "incomplete";

  const pts = `${gaps.samples.toLocaleString("en-US")} points`;
  const text = {
    none: "Ground heights: waiting for a takeoff point and a route",
    loading: "Ground heights: loading…",
    stale: "Ground heights: out of date (the plan changed; loading for the new area)",
    unavailable: status === "tooBig"
      ? "Ground heights: unavailable (the area is too large to load at once)"
      : `Ground heights: unavailable (offline?): none of ${pts} could be looked up`,
    incomplete: `Ground heights: incomplete (${gaps.missing.toLocaleString("en-US")} of ${pts} have no data)`,
    ready: `Ground heights: complete for the takeoff, ${route.length.toLocaleString("en-US")} spot${route.length === 1 ? "" : "s"} and the legs between them`,
  }[state];

  const lines: string[] = [];
  const heightsMissing = !gaps.takeoffKnown || gaps.missingSpots.length > 0;
  if (tf && route.length > 0) {
    if (state === "loading") lines.push("Ground heights are still loading.");
    if (state === "stale") lines.push("The plan changed since the ground heights were loaded; they are being loaded for the new area.");
    if (!plan.takeoff) lines.push("No takeoff point is set.");
    else if (!gaps.takeoffKnown) lines.push("No ground height at the takeoff point, so no height can be measured against the ground.");
    if (gaps.missingSpots.length) lines.push(`No ground height at ${gaps.missingSpots.length} of ${route.length} spots: ${spotList(gaps.missingSpots)}.`);
  }
  const blocked = tf && route.length > 0 && (heightsMissing || state === "loading" || state === "stale");
  return { terrainFollow: tf, state, text, gaps, blocked, blockLines: blocked ? lines : [] };
}

export function computeMission(
  plan: Plan, elev: ElevationFn | null, zones: Zone[], extra: Warning[] = [], obstacles: Obstacle[] = [], loader?: TerrainLoaderInfo,
  surface?: SurfaceLoaderInfo,
): Computed {
  const obstaclesMode = plan.settings.heightMode === "obstacles";
  if (obstaclesMode) plan = groundPartOf(plan);
  let raw: RawWaypoint[] = [];
  let error: string | null = null;
  try {
    raw = generateRoute(plan);
  } catch (e) {
    error = (e as Error).message || String(e);
  }
  const tgRaw = plan.takeoff && elev ? elev(plan.takeoff) : null;
  const takeoffGroundM = tgRaw != null && Number.isFinite(tgRaw) ? tgRaw : null;
  const s = plan.settings;
  let terrainSpots: TerrainSpotResult | null = null;
  let flown = raw;
  if (s.terrainFollow && s.terrainSpots !== false && raw.length > 1) {
    terrainSpots = addTerrainSpots(raw, plan.takeoff, elev, { toleranceM: s.terrainSpotToleranceM });
    flown = terrainSpots.route;
  }
  const heighted = applyHeights(flown, plan.takeoff, elev, s.terrainFollow);
  // Orbit auto-aim with real ground heights, only when every spot was set against the ground.
  const aimed = s.terrainFollow && heighted.length && heighted.every((w) => w.groundM != null) ? retargetOrbitGimbals(heighted, plan, elev) : heighted;
  // Safe start: climb straight up over the takeoff before the first leg (missing setting = off here; new plans set it).
  const safeStart = addSafeStart(aimed, plan.takeoff, takeoffGroundM, s.safeStartM ?? null);
  // Split by battery (core/split.ts): part marks on every spot and, if asked, a climb at the start of each later part.
  let split: SplitResult | null = null;
  const bs = s.batterySplit;
  if (bs && safeStart.route.length) {
    split = splitByBattery(safeStart.route, plan.takeoff, {
      budgetS: bs.flightTimeS ?? defaultPartTimeS(plan.drone), climbEachPart: bs.climbEachPart, safeStartM: s.safeStartM,
      takeoffGroundM, drone: plan.drone, speedMps: s.speedMps, maxLegM: s.maxLegM, elev,
    });
  }
  const beforeSurface = split ? split.route : safeStart.route;
  // Above obstacles: every spot a clearance over the highest surface within the buffer (core/surface.ts), after the
  // safe start and the battery split (so each part's climb and first leg are covered too), before every check, so the clearance and known-obstacle checks below run on the final heights.
  const nowYear = surface?.nowYear ?? new Date().getFullYear();
  const surfaceRes = obstaclesMode
    ? applySurfaceHeights(beforeSurface, plan.takeoff, elev, surface?.model ?? new SurfaceModel(), surfaceOptions(plan.settings, nowYear))
    : null;
  const afterSurface = surfaceRes ? retargetOrbitGimbals(surfaceRes.route, plan, elev) : beforeSurface;
  // Power line crossings planned over or under (core/powerLines.ts): after every other height step, before every check.
  const lidarModel = surface?.model;
  const plOpts: PowerLineOptions = {
    bufferM: s.obstacleBufferM ?? DEFAULT_OBSTACLE_OPTIONS.horizontalBufferM,
    clearanceM: s.obstacleClearanceM ?? DEFAULT_OBSTACLE_OPTIONS.verticalClearanceM,
    underMarginM: s.powerLineUnderMarginM ?? DEFAULT_UNDER_MARGIN_M,
    underFloorM: s.powerLineUnderFloorM ?? DEFAULT_UNDER_FLOOR_M,
    lidarHag: obstaclesMode && lidarModel ? (p: LatLon) => lidarModel.hagAt(p, 0, nowYear)?.hagM ?? null : null,
    wireHint: surface?.wireHint ?? null,
    lidarMeasuredDefault: s.powerLineLidarMeasured === true,
  };
  const plRes = obstacles.length ? applyPowerLinePlans(afterSurface, plan.takeoff, elev, takeoffGroundM, obstacles, s.powerLinePlans, plOpts) : null;
  const route = plRes ? plRes.route : afterSurface;
  // Those steps add spots after the split, so the parts are measured again on the route the file will hold.
  if (split) {
    // Spots added on the way back to the next part's climb belong to the part flying back: a part starts at its climb.
    route.forEach((w, i) => {
      if (w.added === "climb" && w.part) for (let k = i - 1; k >= 0 && route[k].part === w.part; k--) route[k].part = w.part - 1;
    });
    split = { ...split, route, ...measureParts(route, plan.takeoff, plan.drone, s.speedMps, split.budgetS) };
  }
  const powerLines = obstacles.length && route.length ? crossingReadouts(route, plan.takeoff, elev, takeoffGroundM, obstacles, s.powerLinePlans, plOpts, plRes?.failures) : [];
  const clearances = legClearances(route, plan.takeoff, elev);
  const est = estimate(route, plan.takeoff, plan.drone, s.speedMps);
  const elevKnown = takeoffGroundM != null && (route.length === 0 || route.every((w) => w.groundM != null));
  const gaps = terrainGaps(route, plan.takeoff, elev, clearances);
  const pts: LatLon[] = plan.takeoff ? [plan.takeoff, ...route] : route.slice();
  const fresh = loader?.isFresh ? loader.isFresh(pts) : true;
  const heights = heightsReport(plan, route, gaps, loader, fresh);
  const sReport = obstaclesMode
    ? surfaceReport(!!plan.takeoff, route, surfaceRes, surface, surface?.isFresh ? surface.isFresh(pts) : !!surface, heights.state, plan.settings)
    : null;

  const warnings: Warning[] = [];
  if (error) warnings.push({ level: "danger", text: error });
  warnings.push(...extra);
  warnings.push(...checkMission(plan, route, clearances, elevKnown));

  // Legs whose ground was looked up only in part: their clearance on the missing stretch is unknown.
  const partial = gaps.partialLegs.filter((l) => l.unsampledM >= 1);
  partial.slice(0, MAX_LISTED).forEach((l) => warnings.push({
    level: "caution", kind: "height", waypoint: l.toIndex >= 0 ? l.toIndex : undefined,
    text: `No ground data under ${Math.round(l.unsampledM)} of ${Math.round(l.lengthM)} m of the leg from ${spotName(l.fromIndex, route.length)} to ${spotName(l.toIndex, route.length)}, so a ridge or gully there wouldn't show. Look at that stretch yourself.`,
  }));
  if (partial.length > MAX_LISTED) warnings.push({ level: "caution", kind: "height", text: `${partial.length - MAX_LISTED} more legs have stretches with no ground data.` });

  if (terrainSpots?.added) {
    warnings.push({ level: "info", text: `Added ${terrainSpots.added} terrain spot${terrainSpots.added === 1 ? "" : "s"} inside legs where the ground bends more than ${Math.round(terrainSpots.toleranceM)} m from a straight line, so the drone keeps closer to its height above the ground.` });
  }
  if (terrainSpots?.note && heights.state !== "loading" && (terrainSpots.added || /limit|left without/.test(terrainSpots.note))) {
    warnings.push({ level: "caution", text: terrainSpots.note });
  }

  // The drone app skips a hover longer than 10 minutes (Mission.kt), so say so before the file goes over.
  const longHover = route.filter((w) => w.actions.some((a) => a.type === "hover" && a.seconds > APP_MAX_HOVER_S));
  if (longHover.length) warnings.push({ level: "danger", waypoint: longHover[0].index, text: `${longHover.length === 1 ? `Spot ${longHover[0].index + 1} has` : `${longHover.length} spots have`} a hover longer than ${APP_MAX_HOVER_S / 60} minutes. The drone app skips such a hover (it tells the pilot), so split it or shorten it.` });

  warnings.push(...slowLegWarnings(slowLegs(route, plan.takeoff, plan.drone, route.map((_, i) => stopsAt(route, i))), plan.drone));

  if (surfaceRes && surfaceRes.takeoffKnown && route.length) warnings.push(...surfaceWarnings(surfaceRes, plan.settings, nowYear));
  if (zones.length) warnings.push(...checkRoute(route, plan.takeoff, zones));
  let conflicts: ObstacleConflict[] = [];
  const overridesToReview: string[] = [];
  if (obstacles.length && route.length) {
    // A line with a plan or a measured top is checked against the top the crossing card shows; one planned under is
    // clear only far enough below the pilot's measured lowest wire.
    const plans = s.powerLinePlans ?? {};
    const checked = effectiveObstacles(obstacles, powerLines.filter((r) => Object.hasOwn(plans, r.obstacleId)));
    const underLines: Record<string, { bottomAglM: number; marginM: number }> = {};
    for (const [id, p] of Object.entries(plans)) if (p.mode === "under" && p.bottomAglM != null && p.bottomAglM > 0 && underAllowed(p, plOpts.lidarMeasuredDefault)) underLines[id] = { bottomAglM: p.bottomAglM, marginM: plOpts.underMarginM };
    conflicts = checkObstacles(route, plan.takeoff, elev, takeoffGroundM, checked, {
      horizontalBufferM: s.obstacleBufferM ?? DEFAULT_OBSTACLE_OPTIONS.horizontalBufferM,
      verticalClearanceM: s.obstacleClearanceM ?? DEFAULT_OBSTACLE_OPTIONS.verticalClearanceM,
      overrides: s.ignoredObstacles ?? [],
      underLines,
      // Each power line's keep-out bubble when it's wider than the buffer (core/powerLineBubble.ts); never narrower.
      bufferFor: (ob) => bufferForObstacle(ob, s.obstacleBufferM ?? DEFAULT_OBSTACLE_OPTIONS.horizontalBufferM),
    });
    warnings.push(...powerLineWarnings(powerLines, plRes?.added ?? 0, obstaclesMode, plOpts, nowYear));
    warnings.push(...obstacleWarnings(conflicts, obstacles, route, takeoffGroundM != null));
    // An override still applies, but if the conflict it was set for has changed, ask the pilot to look again.
    const names = new Map(obstacles.map((o) => [o.id, o.name]));
    for (const c of conflicts) {
      if (!c.overridden) continue;
      const was = s.obstacleOverrideNotes?.[c.obstacleId];
      const now = overrideNote(c, route, plan);
      if (sameOverrideNote(was, now)) continue;
      overridesToReview.push(c.obstacleId);
      const raw0 = names.get(c.obstacleId) ?? "an obstacle";
      const name = raw0.charAt(0).toLowerCase() + raw0.slice(1);
      warnings.push({
        level: "caution", waypoint: c.toIndex >= 0 ? c.toIndex : undefined,
        text: was
          ? `Your override for the ${name} needs review: it was set for ${was}, and the route or the obstacle data has changed (now ${now}). The override still applies; look at it again.`
          : `Your override for the ${name} needs review: it was set before the planner kept a note of the conflict (now ${now}). The override still applies; look at it again.`,
      });
    }
  }

  // The pilot's own no-fly and keep-in zones (planning checks only), overridden like obstacles as "zone:<id>".
  let zoneConflicts: ZoneConflict[] = [];
  if (plan.zones?.length && (route.length || plan.takeoff)) {
    const zoneOverrides = (s.ignoredObstacles ?? []).filter((id) => id.startsWith("zone:")).map((id) => id.slice(5));
    zoneConflicts = checkZones(route, plan.takeoff, elev, takeoffGroundM, plan.zones, zoneOverrides);
    warnings.push(...zoneWarnings(zoneConflicts, plan.zones, route));
    warnings.push({ level: "info", text: `Checked against your ${plan.zones.length} zone${plan.zones.length === 1 ? "" : "s"}. ${ZONE_DISCLAIMER}` });
  }

  // A loaded ground model: say where it doesn't reach (the online tiles fill in there).
  let outsideGroundModel: Computed["outsideGroundModel"] = null;
  const gm = loader?.groundModel;
  if (gm && (route.length || plan.takeoff)) {
    const spots = route.filter((w) => !gm.covers(w)).map((w) => w.index);
    const takeoffOut = !!plan.takeoff && !gm.covers(plan.takeoff);
    outsideGroundModel = { spots, takeoff: takeoffOut };
    if (spots.length || takeoffOut) {
      const what = [takeoffOut ? "the takeoff" : "", spots.length ? `${spots.length} of ${route.length} spots (first: spot ${spots[0] + 1})` : ""].filter(Boolean).join(" and ");
      warnings.push({ level: "caution", waypoint: spots[0], text: `Your ground model "${gm.name}" doesn't cover ${what}: the online ground tiles are used there, which are coarser. Load a bigger model or check those heights yourself.` });
    }
  }

  const parts = split?.parts ?? [];
  if (split) {
    const mins = Math.round(split.budgetS / 60);
    if (parts.length) warnings.push({ level: "info", text: `Split into ${parts.length} parts of up to ${mins} min each (one battery per part${split.climbs ? ", each starting with the climb over the takeoff" : ""}). Land and swap the battery between parts; the drone app never flies parts by itself.` });
    // One row per kind of problem, naming the parts, so a long split doesn't flood the list.
    const names = (ns: number[]) => {
      if (!parts.length) return "The whole route";
      const shown = ns.slice(0, 6).map((n) => `${n}`);
      return ns.length === 1 ? `Part ${ns[0]}` : `Parts ${shown.join(", ")}${ns.length > 6 ? ` and ${ns.length - 6} more` : ""}`;
    };
    const verb = (ns: number[], one: string, many: string) => (ns.length === 1 ? one : many);
    if (split.overBudget.length) {
      const ns = split.overBudget;
      warnings.push({ level: "caution", waypoint: parts[ns[0] - 1]?.from ?? 0, text: `${names(ns)} ${verb(ns, "takes", "take")} longer than one battery (${mins} min), counting the flight out and back. A long hover, a turn-and-shoot group or a panorama can't be cut, spots may have been added over trees or wires after the split, or the split reached its ${MAX_PARTS}-part limit. Shorten the hover, make the shape smaller or move the takeoff closer.` });
    }
    if (split.tooFar.length) {
      const ns = split.tooFar;
      warnings.push({ level: "caution", waypoint: parts[ns[0] - 1]?.from ?? 0, text: `${names(ns)} ${verb(ns, "starts", "start")} so far from the takeoff that flying out and back takes more than one battery (${mins} min) by itself. Move the takeoff closer, allow more flight time per battery, or make it a separate mission.` });
    }
    if (plan.takeoff && !split.climbs) {
      const far = parts.slice(1).filter((pt) => { const w = route[pt.from]; return !!w && distanceM(plan.takeoff as LatLon, w) > APP_MAX_LEG_M; });
      if (far.length) {
        const ns = far.map((pt) => pt.index + 1);
        const d = distanceM(plan.takeoff, route[far[0].from]);
        warnings.push({ level: "caution", waypoint: far[0].from, text: `${names(ns)} ${verb(ns, "starts", "start")} more than one ${fmtHeight(APP_MAX_LEG_M)} leg from the takeoff (Part ${ns[0]}: ${Math.round(d)} m, ${Math.round(d * 3.28084)} ft). Turn on "Climb over takeoff at each part" to add a way out, or fly there by hand.` });
      }
    }
  }

  let boundary: BoundaryResult | null = null;
  if (s.reviewBoundary && (route.length || plan.takeoff)) {
    boundary = checkBoundary(route, plan.takeoff, plan, s.reviewBoundary);
    const r = fmtHeight(boundary.radiusM);
    if (boundary.outsideLegs.length || boundary.spotsOutside.length || boundary.takeoffOutside) {
      const legs = boundary.outsideLegs;
      legs.slice(0, MAX_LISTED).forEach((l) => warnings.push({
        level: "danger", waypoint: l.toIndex >= 0 && l.toIndex < route.length ? l.toIndex : undefined,
        text: `${l.kind === "arc" ? "The orbit's circle" : "The leg"} from ${spotName(l.fromIndex, route.length)} to ${spotName(l.toIndex, route.length)} goes ${l.maxM.toFixed(1)} m (${Math.round(l.maxM * 3.28084)} ft) from the review centre, past the ${r} review boundary${l.kind === "arc" ? " (the drone app flies the straight chord, but the circle drawn for the orbit leaves the boundary)" : ""}.`,
      }));
      if (legs.length > MAX_LISTED) warnings.push({ level: "danger", text: `${legs.length - MAX_LISTED} more legs leave the review boundary.` });
      if (boundary.takeoffOutside) warnings.push({ level: "danger", text: `The takeoff point is outside the ${r} review boundary.` });
    } else {
      warnings.push({ level: "info", text: `Furthest planned point is ${boundary.maxM.toFixed(1)} m (${Math.round(boundary.maxM * 3.28084)} ft) from the review centre, inside the ${r} review boundary. A planning boundary can't keep the drone inside in flight.` });
    }
  }

  warnings.sort((a, b) => ORDER[a.level] - ORDER[b.level]);
  const hChecks = heightChecks(route, plan.takeoff, clearances, gaps, s.terrainFollow);
  const otherChecks = warningChecks(warnings, route, plan.takeoff);
  return { raw, route, clearances, est, warnings, error, elevKnown, takeoffGroundM, conflicts, heights, terrainSpots, boundary, overridesToReview, safeStart, heightChecks: hChecks, otherChecks, split, parts, zoneConflicts, outsideGroundModel, surface: surfaceRes, surfaceReport: sReport, powerLines, powerLineFile: powerLinesForFile(powerLines, obstacles), powerLineSpots: plRes?.added ?? 0 };
}

/** Legs that can't hold their planned speed: a row each for the steep and too-fast ones, one row in all for the short ones. */
export function slowLegWarnings(legs: SlowLeg[], drone: DroneKind): Warning[] {
  const name = cameraSpec(drone).label.replace(/^DJI /, "");
  const mph = (v: number) => fmtEntry("speed", v);
  const leg = (l: SlowLeg) => `The leg from ${spotName(l.toIndex - 1, Infinity)} to ${spotName(l.toIndex, Infinity)}`;
  const slow = legs.filter((l) => l.why !== "short"), short = legs.filter((l) => l.why === "short");
  const out: Warning[] = slow.slice(0, MAX_LISTED).map((l) => ({
    level: "caution", waypoint: l.toIndex,
    text: l.why === "speed"
      ? `${leg(l)} is set to ${mph(l.setMps)}, but the drone app flies the ${name} at ${mph(l.realMps)} at most. It will take longer than planned.`
      : `${leg(l)} can't hold its set ${mph(l.setMps)}: ${l.why === "climb" ? "climbing" : "coming down"} ${fmtEntry("len", Math.abs(l.upM))} over ${fmtEntry("len", l.acrossM)} at that speed needs ${mph(l.needMps!)} ${l.why === "climb" ? "up" : "down"}, and plans for the ${name} count on ${mph(l.rateMps!)}. Expect about ${mph(l.realMps)} across.`,
  }));
  if (slow.length > MAX_LISTED) out.push({ level: "caution", waypoint: slow[MAX_LISTED].toIndex, text: `${slow.length - MAX_LISTED} more leg${slow.length === MAX_LISTED + 1 ? "" : "s"} can't hold the set speed.` });
  if (short.length) {
    const l = short.reduce((a, b) => (b.realMps / b.setMps < a.realMps / a.setMps ? b : a));
    out.push({ level: "info", waypoint: l.toIndex, text: `${short.length} leg${short.length === 1 ? " is" : "s are"} too short between stops to reach the set speed. ${leg(l)} gets to about ${mph(l.realMps)} of its ${mph(l.setMps)}. Flight times count this.` });
  }
  return out;
}

const ftOf = (m: number) => `${Math.round(m * 3.28084)} ft (${Math.round(m)} m)`;

/** "Spot 3 to 6": the stretch flown under a line, else the crossing leg. */
const underLegName = (r: CrossingReadout) => (r.underFromIndex != null && r.underToIndex != null
  ? `${r.underFromIndex < 0 ? "Takeoff" : `Spot ${r.underFromIndex + 1}`} to ${r.underToIndex + 1}`
  : r.fromIndex < 0 ? `Takeoff to spot ${r.toIndex + 1}` : `Spot ${r.fromIndex + 1} to ${r.toIndex + 1}`);

/** Warnings about power line crossings: plans that couldn't be made, measured tops under the data, and planned clearances. */
export function powerLineWarnings(rs: CrossingReadout[], added: number, obstaclesMode: boolean, o: PowerLineOptions, nowYear = new Date().getFullYear()): Warning[] {
  const out: Warning[] = [];
  const at = (r: CrossingReadout) => (r.toIndex >= 0 ? r.toIndex : undefined);
  const name = (r: CrossingReadout) => r.name.charAt(0).toLowerCase() + r.name.slice(1);
  const seenTop = new Set<string>();
  for (const r of rs) {
    if (r.reason) { out.push({ level: "danger", waypoint: at(r), text: `The plan to fly ${r.plan} the ${name(r)} couldn't be made, so that crossing is only checked as it is: ${r.reason}` }); continue; }
    const h = r.heights;
    if (h.topSource === "manual" && h.topAglM < h.dataTopAglM - 0.5 && !seenTop.has(r.obstacleId)) {
      seenTop.add(r.obstacleId);
      out.push({ level: "caution", waypoint: at(r), text: `You entered a top of ${ftOf(h.topAglM)} for the ${name(r)}, lower than the ${ftOf(h.dataTopAglM)} from ${TOP_SOURCE_TEXT[h.dataTopSource]}. Your measurement is used; make sure it's the highest wire or tower at the crossing.` });
    }
    if (r.plan === "over" && r.ok && r.clearanceM != null) {
      out.push({ level: "info", waypoint: at(r), text: `Crosses over the ${name(r)} ${ftOf(r.clearanceM)} above its top (${TOP_SOURCE_TEXT[h.topSource]}).` });
    } else if (r.plan === "under" && r.ok && r.clearanceM != null) {
      const agl = r.droneAglM != null ? `, ${ftOf(r.droneAglM)} above the ground` : "";
      const what = h.bottomSource === "estimate" ? "your estimated lowest wire (bypassed)"
        : r.lidarMeasured ? "the lidar wire points, treated as measured"
        : h.bottomSource === "lidar" ? "the lidar estimate of the lowest wire (bypassed)" : "your measured lowest wire";
      out.push({ level: "info", waypoint: at(r), text: `Crosses under the ${name(r)} ${ftOf(r.clearanceM)} below ${what}${agl}.` });
      if (r.bypass) {
        const leg = underLegName(r);
        out.push({ level: "caution", waypoint: at(r), text: `${leg} flies under the ${name(r)} on an estimated wire height (bypass you confirmed). The real wire can be lower; watch the drone and be ready to take over.` });
      }
      if (r.lidarMeasured) {
        out.push({ level: "info", waypoint: at(r), text: `${underLegName(r)} flies under the ${name(r)} on lidar wire points you treat as measured: ${lidarFacts(r)}. Lidar can miss thin lower wires.` });
      }
      if (h.bottomSource === "lidar") {
        const age = r.lidarYear != null ? nowYear - r.lidarYear : null;
        if (age == null || age > OLD_LIDAR_YEARS) out.push({ level: "caution", waypoint: at(r), text: `The lowest wire for the ${name(r)} comes from lidar ${r.lidarYear != null ? `flown in ${r.lidarYear} (${age} years old)` : "with no year given"}: wires sag lower in summer heat and lines get rebuilt. Check it on site.` });
      }
      if (obstaclesMode) out.push({ level: "caution", waypoint: at(r), text: `Under the ${name(r)}, the lidar sees the wires themselves, so trees and brush there aren't checked against the lidar. Look at the stretch under the line yourself before flying.` });
    } else if (r.plan !== "warn" && !r.ok) {
      out.push({ level: "danger", waypoint: at(r), text: `The crossing ${r.plan} the ${name(r)} doesn't keep your margin as planned (${r.clearanceM == null ? "a height there isn't known" : `${ftOf(r.clearanceM)} ${r.plan === "over" ? "above the top" : "below the lowest wire"}, ${r.plan === "over" ? `wanted ${ftOf(o.clearanceM)}` : `wanted ${ftOf(o.underMarginM)} and ${ftOf(o.underFloorM)} above the ground`}`}).` });
    }
  }
  if (added > 0) out.push({ level: "info", text: `Added ${added} plain spot${added === 1 ? "" : "s"} either side of power lines you chose to fly over or under.` });
  return out;
}

export interface GridStats {
  front: number;
  side: number;
  photoSpacingM: number;
  lineSpacingM: number;
  gsdCm: number;
  areaM2: number;
  photos: number | null;
  error: string | null;
  /** Overlap on the ground when spacing is set on the treetops (equal to front/side with no canopy height). */
  groundFront: number; groundSide: number;
  /** Detail on the treetops or roofs, and their height (0 = none set). */
  topGsdCm: number; canopyM: number;
  /** Slowest shutter (1/N s) that keeps motion blur under a pixel on top, or null if none will. */
  shutter: number | null;
}

/** Live numbers for one area grid, shown under its sliders. */
export function gridStats(item: GridItem, drone: DroneKind, index = 0): GridStats {
  const o = effectiveOverlap(item.frontOverlapPct, item.sideOverlapPct, item.treeDensityPct ?? 0);
  const canopy = Math.max(0, item.canopyM ?? 0);
  const sp = spacingM(item.aglM, drone, item.frontOverlapPct, item.sideOverlapPct, item.treeDensityPct ?? 0, canopy);
  const ground = footprintM(item.aglM, drone);
  let photos: number | null = null;
  let error: string | null = null;
  try {
    photos = generateItem(item, drone, index).reduce((n, w) => n + w.actions.filter((a) => a.type === "photo").length, 0);
  } catch (e) {
    error = (e as Error).message;
  }
  return {
    front: o.front, side: o.side, photoSpacingM: sp.photoSpacingM, lineSpacingM: sp.lineSpacingM,
    gsdCm: gsdCmPerPx(item.aglM, drone, item.photoWidthPx), areaM2: areaM2(item.polygon), photos, error,
    groundFront: overlapAtPct(sp.photoSpacingM, ground.heightM), groundSide: overlapAtPct(sp.lineSpacingM, ground.widthM),
    topGsdCm: gsdCmPerPx(Math.max(1, item.aglM - canopy), drone, item.photoWidthPx), canopyM: canopy,
    shutter: shutterForSharp(gsdCmPerPx(Math.max(1, item.aglM - canopy), drone, item.photoWidthPx), item.speedMps),
  };
}
