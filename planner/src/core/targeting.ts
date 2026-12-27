// Camera targeting: which way the drone should face and how far down the gimbal should tilt to look at a target point,
// using real ground heights when they are known. Pure maths, no DOM.
//
// Heights: the drone flies altM above the takeoff point. With the takeoff ground known, the drone is at
// takeoffGround + altM above sea level, and the target at targetGround + targetHeight. Without ground heights, both are
// measured from the takeoff point and the target's ground is assumed level with the takeoff (marked approximate).
// The idea of a calculated "toward the point of interest" heading and pitch follows DroneRoute (MIT), which ignores
// terrain; this version is our own and terrain-correct.
import type { ElevationFn, LatLon, Plan, RouteWaypoint } from "./types";
import { bearingDeg, deg, distanceM } from "./geo";

/** Closer than this horizontally, the target counts as straight below: tilt -90, facing left as it is. */
export const STRAIGHT_DOWN_M = 0.01;

export interface AimTarget {
  at: LatLon;
  /** Height of the aimed-at spot above the ground at the target, metres (0 = the ground itself). */
  heightM: number;
}

export interface AimResult {
  /** Degrees from north toward the target, or null when the target is straight below (keep the current facing). */
  headingDeg: number | null;
  /** Gimbal pitch, -90 (straight down) .. 0 (level). */
  pitchDeg: number;
  /** True when the target is above the drone, so the tilt was held at 0 (level). The camera can't look up. */
  clamped: boolean;
  /** True when a ground height was unknown, so heights were measured from takeoff instead. */
  approximate: boolean;
  horizontalM: number;
  /** How far the drone is above the target, metres (negative = below it). */
  dropM: number;
}

/** Pitch to look at something dropM below from horizontalM away, -90..0, plus whether it had to be held at 0. */
export function pitchFor(dropM: number, horizontalM: number): { pitchDeg: number; clamped: boolean } {
  if (horizontalM < STRAIGHT_DOWN_M) return { pitchDeg: -90, clamped: dropM < 0 };
  const raw = -deg(Math.atan2(dropM, horizontalM));
  if (raw > 0) return { pitchDeg: 0, clamped: true };
  return { pitchDeg: Math.max(-90, raw) + 0, clamped: false }; // + 0 turns -0 into 0
}

/**
 * Heading and tilt from a drone spot to a target.
 * droneAltM: height above the takeoff point (what the drone flies). takeoffGroundM / targetGroundM: sea-level ground
 * heights, null when unknown.
 */
export function aimAt(drone: LatLon, droneAltM: number, takeoffGroundM: number | null, target: AimTarget, targetGroundM: number | null): AimResult {
  const horizontalM = distanceM(drone, target.at);
  const known = takeoffGroundM != null && targetGroundM != null;
  const droneH = known ? (takeoffGroundM as number) + droneAltM : droneAltM;
  const targetH = known ? (targetGroundM as number) + target.heightM : target.heightM;
  const dropM = droneH - targetH;
  const { pitchDeg, clamped } = pitchFor(dropM, horizontalM);
  return {
    headingDeg: horizontalM < STRAIGHT_DOWN_M ? null : Math.round(bearingDeg(drone, target.at) * 100) / 100,
    pitchDeg: Math.round(pitchDeg * 100) / 100,
    clamped, approximate: !known, horizontalM, dropM,
  };
}

/**
 * Height above takeoff a path point is flown at, exactly as core/heights.ts applyHeights works it out:
 * with terrain follow and both ground heights known, ground here - ground at takeoff + aglM; otherwise aglM.
 */
export function altAboveTakeoff(aglM: number, groundHereM: number | null, takeoffGroundM: number | null, terrainFollow: boolean): number {
  return terrainFollow && groundHereM != null && takeoffGroundM != null ? groundHereM - takeoffGroundM + aglM : aglM;
}

export interface PointAim extends AimResult { id: string; index: number }

/** Aim for each point of a path (only the ids given), for the preview table and the aim lines. */
export function aimPoints(
  points: { id?: string; lat: number; lon: number; aglM?: number }[], ids: Set<string> | null, itemAglM: number,
  target: AimTarget, elev: ElevationFn | null, takeoff: LatLon | null, terrainFollow: boolean,
): PointAim[] {
  const tg = takeoff && elev ? elev(takeoff) : null;
  const targetGround = elev ? elev(target.at) : null;
  const out: PointAim[] = [];
  // Same rule as heights.applyHeights: ground heights are used only when known for the takeoff and every point,
  // otherwise every height is measured from launch (never a mix).
  const grounds = points.map((p) => (elev ? elev(p) : null));
  const allKnown = tg != null && grounds.every((g) => g != null);
  points.forEach((p, index) => {
    if (!p.id || (ids && !ids.has(p.id))) return;
    const g = allKnown ? grounds[index] : null;
    const alt = altAboveTakeoff(p.aglM ?? itemAglM, g, allKnown ? tg : null, terrainFollow);
    out.push({ id: p.id, index, ...aimAt(p, alt, tg, target, targetGround) });
  });
  return out;
}

/**
 * Camera aim with real ground heights: every spot that generate.ts aimed at something (an orbit's centre with auto-aim,
 * or a point of interest: the spot's `aim`) gets its tilt worked out again from its real height and the real ground at
 * the aim point (the POI's own groundM when the elevation data has none there). Headings don't depend on heights and are
 * kept. Spots without known ground keep the flat-ground tilt. Returns a new route; the input is not changed.
 * Wired in after applyHeights: route = retargetAims(applyHeights(...), plan, elev).
 */
export function retargetAims(route: RouteWaypoint[], plan: Plan, elev: ElevationFn | null): RouteWaypoint[] {
  if (!elev || !plan.takeoff) return route;
  const tg = elev(plan.takeoff);
  if (tg == null) return route;
  const grounds = new Map<string, number | null>();
  return route.map((w) => {
    const aim = w.aim;
    if (!aim) return w;
    const key = `${aim.at.lat},${aim.at.lon}`;
    if (!grounds.has(key)) {
      const g = elev(aim.at);
      grounds.set(key, g != null && Number.isFinite(g) ? g : aim.groundM ?? null);
    }
    const cg = grounds.get(key) ?? null;
    if (cg == null) return w;
    const a = aimAt(w, w.altM, tg, { at: aim.at, heightM: aim.heightM }, cg);
    return { ...w, gimbalPitchDeg: a.pitchDeg };
  });
}

/** The older name: orbit auto-aim is one case of retargetAims. */
export const retargetOrbitGimbals = retargetAims;
