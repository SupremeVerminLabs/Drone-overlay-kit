// "Test pattern": a small manual-review pattern around a centre point, with a review boundary. For offline software
// checks and a first careful field test: centre, 40 ft north, centre, 40 ft east, centre, hovering 5 s at each point,
// facing north with the camera level, 150 ft above the ground, 1 m/s, no photos, hover when finished.
import type { LatLon, Plan, WaypointsItem } from "./types";
import { destination } from "./geo";
import { defaultPlan, DEFAULT_ELEVATION_SOURCE } from "./missionFile";
import { DEFAULT_REVIEW_RADIUS_M } from "./boundary";

const FT = 0.3048;

export const TEST_PATTERN = {
  /** 40 ft. */
  offsetM: 40 * FT,
  /** 150 ft. */
  aglM: 150 * FT,
  speedMps: 1,
  hoverS: 5,
  headingDeg: 0,
  gimbalPitchDeg: 0,
  /** 100 ft. */
  radiusM: DEFAULT_REVIEW_RADIUS_M,
} as const;

let n = 0;

/** The pattern as one waypoint path. Each visit to the centre is its own point with its own hover. */
export function testPatternItem(center: LatLon, offsetM: number = TEST_PATTERN.offsetM): WaypointsItem {
  n++;
  const c = { lat: center.lat, lon: center.lon };
  const north = destination(c, 0, offsetM);
  const east = destination(c, 90, offsetM);
  const pt = (p: LatLon) => ({
    lat: p.lat, lon: p.lon, headingDeg: TEST_PATTERN.headingDeg, gimbalPitchDeg: TEST_PATTERN.gimbalPitchDeg,
    actions: [{ type: "hover" as const, seconds: TEST_PATTERN.hoverS }],
  });
  return {
    id: `test-${n}-${Math.random().toString(36).slice(2, 7)}`,
    name: "Test pattern",
    type: "waypoints",
    aglM: TEST_PATTERN.aglM,
    speedMps: TEST_PATTERN.speedMps,
    gimbalPitchDeg: TEST_PATTERN.gimbalPitchDeg,
    points: [pt(c), pt(north), pt(c), pt(east), pt(c)],
  };
}

/** Settings the pattern asks for: target height above the ground (terrain follow), slow, hover at the end, boundary. */
export function applyTestPatternSettings(plan: Plan, center: LatLon, radiusM: number = TEST_PATTERN.radiusM): void {
  plan.drone = "MAVIC_AIR_2";
  plan.settings.speedMps = TEST_PATTERN.speedMps;
  plan.settings.terrainFollow = true;
  plan.settings.finishAction = "hover";
  plan.settings.reviewBoundary = { center: { lat: center.lat, lon: center.lon }, radiusM };
}

/** A whole plan with the pattern, taking off at the centre. */
export function testPatternPlan(center: LatLon, name = "Basic test pattern"): Plan {
  const p = defaultPlan();
  p.name = name;
  p.takeoff = { lat: center.lat, lon: center.lon };
  p.settings.elevationSource = DEFAULT_ELEVATION_SOURCE;
  applyTestPatternSettings(p, center);
  p.items.push(testPatternItem(center));
  return p;
}
