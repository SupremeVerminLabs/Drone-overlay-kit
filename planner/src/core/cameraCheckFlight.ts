// The camera check flight as its own mission (cameraCheck.ts is the photo matcher): a circle of straight-down photos high above everything, facing north at
// every spot, so a later step can match neighbouring photos and RAISE the obstacle heights wherever it sees something
// taller than the lidar (it never lowers them). This file only builds the plan; the photo matching lives elsewhere.
// Pure (no DOM), so it is tested in Node.
import type { Plan, WaypointsItem } from "./types";
import type { CameraCheckPlan } from "./surface";
import { defaultSettings } from "./missionFile";
import { DEFAULT_SAFE_START_M } from "./safeStart";

/** Speed along the circle, m/s: slow enough for sharp photos at the planned spacing. */
export const CAMERA_CHECK_SPEED_MPS = 2;

/** The separate mission that flies a camera check: one spots shape around the circle, fixed height above the takeoff. */
export function cameraCheckMission(base: Plan, check: CameraCheckPlan): Plan {
  const s = defaultSettings();
  const item: WaypointsItem = {
    id: "camera-check",
    name: "Camera check circle",
    type: "waypoints",
    aglM: check.altM,
    speedMps: CAMERA_CHECK_SPEED_MPS,
    gimbalPitchDeg: -90,
    points: check.spots.map((p, i) => ({
      id: `cc-${i + 1}`,
      lat: p.lat, lon: p.lon,
      aglM: check.altM,
      headingDeg: 0,
      gimbalPitchDeg: -90,
      speedMps: CAMERA_CHECK_SPEED_MPS,
      actions: [{ type: "photo" as const }],
    })),
  };
  return {
    name: `${base.name.trim() || "Mission"} camera check`,
    drone: base.drone,
    takeoff: base.takeoff ? { ...base.takeoff } : null,
    settings: {
      ...s,
      elevationSource: base.settings.elevationSource,
      speedMps: CAMERA_CHECK_SPEED_MPS,
      // Fixed height above the takeoff for every photo (same scale in every picture), so no terrain follow, and
      // heights measured from the ground, not obstacles: the circle is planned above everything with room to spare.
      terrainFollow: false,
      heightMode: "ground",
      finishAction: base.settings.finishAction,
      maxLegM: base.settings.maxLegM,
      safeStartM: base.settings.safeStartM ?? DEFAULT_SAFE_START_M,
      obstacleBufferM: base.settings.obstacleBufferM ?? s.obstacleBufferM,
      obstacleClearanceM: base.settings.obstacleClearanceM ?? s.obstacleClearanceM,
    },
    items: [item],
    // the pilot's own no-fly zones, trees and measured heights count for this flight too
    ...structuredClone({ zones: base.zones, trees: base.trees, measured: base.measured }),
  };
}

const ft = (m: number) => `${Math.round(m * 3.28084).toLocaleString("en-US")} ft`;

/** What the pilot reads before saving the camera check: what it flies and what to do with the photos afterwards. */
export function cameraCheckText(check: CameraCheckPlan, o: { minutes: number; problems: string[] }): string[] {
  return [
    `A circle ${ft(check.radiusM * 2)} across around the middle of your plan, ${check.spots.length} photos straight down, ${ft(check.spacingM)} apart, at a fixed ${ft(check.altM)} above the takeoff, facing north at every spot, at ${Math.round(CAMERA_CHECK_SPEED_MPS * 2.237 * 10) / 10} mph. About ${Math.max(1, Math.round(o.minutes))} minutes.`,
    `Make sure ${ft(check.altM)} is well above every tree, tower and wire around the circle before you fly it. It was planned from the same lidar, which can miss things.`,
    check.short ? `At the planner's height limit the circle is only ${ft(check.roomM)} above the highest thing found around it, less than planned.` : "",
    check.gaps ? "Ground or obstacle heights are missing for part of the circle, so its height there is a guess." : "",
    o.problems.length ? `The checks found ${o.problems.length} problem${o.problems.length === 1 ? "" : "s"} with this flight: ${o.problems.slice(0, 3).join(" ")}${o.problems.length > 3 ? " (and more)" : ""}` : "",
    "Afterwards: copy all of its photos (with their GPS and time stamps) to this PC and keep them together in one folder. A later planner step reads them and raises the obstacle heights wherever they show something taller than the lidar. Photos never lower a height.",
    "The camera check is a separate mission file. It doesn't change this plan.",
  ].filter((x) => x);
}
