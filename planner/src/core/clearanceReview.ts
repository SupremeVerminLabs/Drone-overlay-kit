// The 3D view's low-clearance review list: where a path passes less than a chosen height over what is known below it,
// and where that height isn't known. DISPLAY ONLY: its threshold is the pilot's filter for the list. Nothing here feeds
// the mission checks (core/obstacles.ts, core/surface.ts, ui/compute.ts), changes them, or accepts a warning for them.
// The sums are theirs: surfaceProfile for the ground and lidar surface, crossingReadouts and checkObstacles for the rest.
import { distanceM } from "./geo";
import { checkObstacles } from "./obstacles";
import type { Obstacle } from "./obstacleTypes";
import { bufferForObstacle } from "./powerLineBubble";
import { crossingReadouts, effectiveObstacles, isWire, type PowerLinePlan } from "./powerLines";
import { surfaceProfile, SURFACE_STEP_M, type SurfaceModel, type SurfaceOptions, type SurfaceProfileSample } from "./surface";
import type { ElevationFn, LatLon, RouteWaypoint } from "./types";

/** Most points looked up along one path: a longer path is read at wider steps, each covering its whole step. */
const MAX_SAMPLES = 1500;

/** What a path is reviewed against. Heights along the path are metres above home. */
export interface ReviewData {
  home: LatLon;
  /** Bare ground above sea level (Terrarium tiles or the pilot's own ground model). */
  elev: ElevationFn;
  /** Lidar heights above the ground: treetops and roofs. A separate layer from elev. */
  model: SurfaceModel;
  surface: SurfaceOptions;
  obstacles: Obstacle[];
  obstacleBufferM: number;
  /** Measured tops in here count; an over or under choice doesn't change what is listed. */
  plans?: Record<string, PowerLinePlan>;
  /** Why the known obstacles can't be relied on for this path (off, loading, failed), or null when they loaded. */
  obstaclesUnknown(path: LatLon[]): string | null;
}

export interface ReviewSpot {
  /** ground: bare earth, with no lidar height over it. surface: lidar treetops, roofs or rising ground within the buffer. */
  kind: "home" | "ground" | "surface" | "wire" | "obstacle";
  /** Path above the top there (negative: below it), metres. Null: not known, which is never the same as clear. */
  gapM: number | null;
  /** The path leg it is on (path[leg] to path[leg + 1]) and how far along, 0 to 1. Null: the whole path. */
  at: { leg: number; t: number } | null;
  /** Length of the stretch, metres (ground and surface only). */
  lengthM?: number;
  /** Obstacles: its name, whether its height is assumed, and whether the pilot planned to fly under it. */
  name?: string;
  assumed?: boolean;
  under?: boolean;
  /** Whole-path rows: why. */
  why?: string;
}

export interface ClearanceReview {
  thresholdM: number;
  /** Lowest clearance first, then every unknown in path order. */
  spots: ReviewSpot[];
  /** The ground, surface and path heights the list was read from, for the height profile. */
  samples: SurfaceProfileSample[];
  /** Distance of each path point from the path's start, metres. */
  cumM: number[];
}

/** The leg and place along it at a distance from the path's start. */
export function placeAt(cumM: number[], distM: number): { leg: number; t: number } {
  let leg = 0;
  while (leg < cumM.length - 2 && cumM[leg + 1] <= distM) leg++;
  const len = cumM[leg + 1] - cumM[leg];
  return { leg, t: len > 0 ? Math.min(1, Math.max(0, (distM - cumM[leg]) / len)) : 0 };
}

const finite = (v: number | null | undefined) => (v != null && Number.isFinite(v) ? v : null);

export function clearanceReview(points: Array<LatLon & { altM: number }>, thresholdM: number, d: ReviewData): ClearanceReview {
  const path = points.length === 1 ? [points[0], points[0]] : points; // the obstacle check reads legs
  const route: RouteWaypoint[] = path.map((p, index) => ({
    lat: p.lat, lon: p.lon, altM: p.altM, aglM: p.altM, index, groundM: null, speedMps: 1, headingDeg: null, gimbalPitchDeg: 0, actions: [], item: 0,
  }));
  const cumM: number[] = [0];
  for (let i = 1; i < route.length; i++) cumM.push(cumM[i - 1] + distanceM(route[i - 1], route[i]));
  const out: ClearanceReview = { thresholdM, spots: [], samples: [], cumM };
  if (!route.length) return out;
  const homeGround = finite(d.elev(d.home));
  if (homeGround == null) {
    out.spots.push({ kind: "home", gapM: null, at: null, why: "The ground height at home isn't known, so no clearance can be worked out." });
    return out;
  }
  /** Anything not shown to be at least the threshold is listed, so a bad number can't read as clear. */
  const low = (gap: number) => !(gap >= thresholdM);

  const stepM = Math.max(SURFACE_STEP_M, cumM[cumM.length - 1] / MAX_SAMPLES);
  // The pilot's assumed height for places without lidar is left out: here those places stay unknown.
  const s = (out.samples = surfaceProfile(route, d.home, d.elev, d.model, { ...d.surface, assumeUnknownM: null, stepM }));
  /** One row per run of neighbouring samples of the same kind, at its lowest gap (unknown runs: their middle). */
  const runs = (kindOf: (p: SurfaceProfileSample) => "ground" | "surface" | null, gapOf: (p: SurfaceProfileSample) => number | null) => {
    for (let i = 0; i < s.length; i++) {
      const kind = kindOf(s[i]);
      if (!kind) continue;
      const from = i;
      while (i + 1 < s.length && kindOf(s[i + 1]) === kind) i++;
      let at = (from + i) >> 1, gapM: number | null = null;
      for (let k = from; k <= i; k++) {
        const g = gapOf(s[k]);
        if (g != null && (gapM == null || g < gapM)) { gapM = g; at = k; }
      }
      // A treetop counts at every sample within the buffer of it, all with about the same gap: point to their middle, beside it.
      if (gapM != null) {
        const same = (k: number) => { const g = k >= from && k <= i ? gapOf(s[k]) : null; return g != null && g <= gapM! + 0.3; };
        let a = at, b = at;
        while (same(a - 1)) a--;
        while (same(b + 1)) b++;
        at = (a + b) >> 1;
      }
      // Each sample stands for half the way to its neighbours.
      const a = from > 0 ? (s[from - 1].distM + s[from].distM) / 2 : s[from].distM;
      const b = i + 1 < s.length ? (s[i].distM + s[i + 1].distM) / 2 : s[i].distM;
      out.spots.push({ kind, gapM, at: placeAt(cumM, s[at].distM), lengthM: b - a });
    }
  };
  const gapOver = (p: SurfaceProfileSample) => {
    const top = Math.max(p.groundM ?? -Infinity, p.surfaceM ?? -Infinity);
    return finite(p.droneM - top);
  };
  runs((p) => { const g = gapOver(p); return g != null && low(g) ? (p.surfaceM == null ? "ground" : "surface") : null; }, gapOver);
  runs((p) => (p.groundM == null || !Number.isFinite(p.droneM) ? "ground" : p.unknown || p.surfaceM == null ? "surface" : null), () => null);

  const nowYear = d.surface.nowYear ?? new Date().getFullYear();
  // "warn" measures every crossing over the line's top, so a crossing planned under it is listed like any other.
  const plans = d.plans && Object.fromEntries(Object.entries(d.plans).map(([id, p]) => [id, { ...p, mode: "warn" as const }]));
  const crossings = crossingReadouts(route, null, d.elev, homeGround, d.obstacles, plans, {
    bufferM: d.obstacleBufferM, clearanceM: thresholdM, underMarginM: 0, underFloorM: 0, lidarHag: (p) => d.model.hagAt(p, 0, nowYear)?.hagM ?? null,
  });
  const tops = effectiveObstacles(d.obstacles, crossings);
  const byId = new Map(tops.map((o) => [o.id, o]));
  const wires = new Map<string, Array<number | null>>();
  const obstacle = (id: string, gapM: number | null, at: { leg: number; t: number }) => {
    const o = byId.get(id)!;
    out.spots.push({
      kind: isWire(o) ? "wire" : "obstacle", gapM, at, name: o.name, assumed: !o.heightKnown,
      ...(d.plans?.[id]?.mode === "under" ? { under: true } : {}),
    });
  };
  for (const c of crossings) {
    const gapM = finite(c.clearanceM);
    if (gapM != null && !low(gapM)) continue;
    wires.set(c.obstacleId, [...(wires.get(c.obstacleId) ?? []), gapM]);
    const len = cumM[c.toIndex] - cumM[c.fromIndex];
    obstacle(c.obstacleId, gapM, { leg: c.fromIndex, t: len > 0 ? Math.min(1, distanceM(route[c.fromIndex], c.at) / len) : 0 });
  }
  const near = checkObstacles(route, null, d.elev, homeGround, tops, {
    horizontalBufferM: d.obstacleBufferM, verticalClearanceM: thresholdM, overrides: [], bufferFor: (o) => bufferForObstacle(o, d.obstacleBufferM),
  });
  for (const c of near) {
    const gapM = c.groundUnknown ? null : finite(c.marginM);
    // A line already listed at a crossing is listed again only where the path runs lower beside it.
    if (wires.get(c.obstacleId)?.some((g) => (gapM == null ? g == null : g != null && g <= gapM + 0.05))) continue;
    const len = cumM[c.toIndex] - cumM[c.fromIndex];
    obstacle(c.obstacleId, gapM, { leg: c.fromIndex, t: len > 0 ? Math.min(1, distanceM(route[c.fromIndex], c.at) / len) : 0 });
  }
  const why = d.obstaclesUnknown(route);
  if (why) out.spots.push({ kind: "obstacle", gapM: null, at: null, why });

  const along = (p: ReviewSpot) => (p.at ? p.at.leg + p.at.t : -1);
  out.spots.sort((a, b) => (a.gapM ?? Infinity) - (b.gapM ?? Infinity) || along(a) - along(b));
  return out;
}
