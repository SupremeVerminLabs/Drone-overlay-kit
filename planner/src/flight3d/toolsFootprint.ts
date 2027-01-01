// The camera's footprint on the ground in the 3D view: the same outline the map's playback draws (core/simulate.ts),
// laid over the ground heights. Worked out for level ground at the height under the drone, so on a hillside it's approximate.
import { cameraFootprint } from "../core/simulate";
import type { DroneKind } from "../core/types";
import type { Pose } from "./path";

/** Points along each side, so the outline follows the ground. */
const PER_SIDE = 12;

/**
 * The outline in runs of points, broken where the ground isn't known. Empty when the ground under the drone isn't known
 * or the drone is at or below it. clipped: part of the picture is at or over the horizon, so that side is cut short.
 */
export function footprintRuns(p: Pose, ground: (x: number, y: number) => number | null, drone: DroneKind): { runs: Array<Array<{ x: number; y: number; h: number }>>; clipped: boolean } {
  const g = ground(p.x, p.y), agl = g == null ? 0 : p.h - g;
  if (!(agl > 0)) return { runs: [], clipped: false };
  const { corners, clipped } = cameraFootprint(agl, p.pitch, p.yaw, drone, Math.max(100, agl * 6));
  const runs: Array<Array<{ x: number; y: number; h: number }>> = [];
  let run: Array<{ x: number; y: number; h: number }> = [];
  for (let k = 0; k <= corners.length * PER_SIDE; k++) {
    const i = Math.floor(k / PER_SIDE) % corners.length, a = corners[i], b = corners[(i + 1) % corners.length], t = (k % PER_SIDE) / PER_SIDE;
    const x = p.x + a.x + (b.x - a.x) * t, y = p.y + a.y + (b.y - a.y) * t, h = ground(x, y);
    if (h == null) { if (run.length > 1) runs.push(run); run = []; } else run.push({ x, y, h });
  }
  if (run.length > 1) runs.push(run);
  return { runs, clipped };
}
