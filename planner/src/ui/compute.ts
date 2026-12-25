// Turns the plan into everything the screen shows: route, heights, clearances, estimate and warnings.
// Pure (no DOM), so it is tested in Node.
import type { DroneKind, ElevationFn, GridItem, Plan, RawWaypoint, RouteWaypoint, Warning } from "../core/types";
import { generateItem, generateRoute } from "../core/generate";
import { applyHeights, legClearances, type LegClearance } from "../core/heights";
import { estimate, type MissionEstimate } from "../core/estimate";
import { checkMission } from "../core/warnings";
import { checkRoute, type Zone } from "../core/airspace";
import { checkObstacles, obstacleWarnings, DEFAULT_OBSTACLE_OPTIONS } from "../core/obstacles";
import type { Obstacle, ObstacleConflict } from "../core/obstacleTypes";
import { effectiveOverlap, gsdCmPerPx, spacingM } from "../core/camera";
import { areaM2 } from "../core/geo";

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
}

const ORDER: Record<Warning["level"], number> = { danger: 0, caution: 1, info: 2 };

export function computeMission(plan: Plan, elev: ElevationFn | null, zones: Zone[], extra: Warning[] = [], obstacles: Obstacle[] = []): Computed {
  let raw: RawWaypoint[] = [];
  let error: string | null = null;
  try {
    raw = generateRoute(plan);
  } catch (e) {
    error = (e as Error).message || String(e);
  }
  const takeoffGroundM = plan.takeoff && elev ? elev(plan.takeoff) : null;
  const route = applyHeights(raw, plan.takeoff, elev, plan.settings.terrainFollow);
  const clearances = legClearances(route, plan.takeoff, elev);
  const est = estimate(route, plan.takeoff, plan.drone, plan.settings.speedMps);
  const elevKnown = takeoffGroundM != null && (route.length === 0 || route.every((w) => w.groundM != null));
  const warnings: Warning[] = [];
  if (error) warnings.push({ level: "danger", text: error });
  warnings.push(...extra);
  warnings.push(...checkMission(plan, route, clearances, elevKnown));
  if (zones.length) warnings.push(...checkRoute(route, plan.takeoff, zones));
  let conflicts: ObstacleConflict[] = [];
  if (obstacles.length && route.length) {
    conflicts = checkObstacles(route, plan.takeoff, elev, takeoffGroundM, obstacles, {
      horizontalBufferM: plan.settings.obstacleBufferM ?? DEFAULT_OBSTACLE_OPTIONS.horizontalBufferM,
      verticalClearanceM: plan.settings.obstacleClearanceM ?? DEFAULT_OBSTACLE_OPTIONS.verticalClearanceM,
      overrides: plan.settings.ignoredObstacles ?? [],
    });
    warnings.push(...obstacleWarnings(conflicts, obstacles, route, takeoffGroundM != null));
  }
  warnings.sort((a, b) => ORDER[a.level] - ORDER[b.level]);
  return { raw, route, clearances, est, warnings, error, elevKnown, takeoffGroundM, conflicts };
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
}

/** Live numbers for one area grid, shown under its sliders. */
export function gridStats(item: GridItem, drone: DroneKind, index = 0): GridStats {
  const o = effectiveOverlap(item.frontOverlapPct, item.sideOverlapPct, item.treeDensityPct ?? 0);
  const s = spacingM(item.aglM, drone, item.frontOverlapPct, item.sideOverlapPct, item.treeDensityPct ?? 0);
  let photos: number | null = null;
  let error: string | null = null;
  try {
    photos = generateItem(item, drone, index).reduce((n, w) => n + w.actions.filter((a) => a.type === "photo").length, 0);
  } catch (e) {
    error = (e as Error).message;
  }
  return {
    front: o.front, side: o.side, photoSpacingM: s.photoSpacingM, lineSpacingM: s.lineSpacingM,
    gsdCm: gsdCmPerPx(item.aglM, drone, item.photoWidthPx), areaM2: areaM2(item.polygon), photos, error,
  };
}
