// Flight time, distance, photo count and battery estimate for a route.
import type { DroneKind, Estimate, LatLon, RouteWaypoint } from "./types";
import { distanceM } from "./geo";
import { cameraSpec } from "./camera";

export interface MissionEstimate extends Estimate {
  /** Time the way the drone app flies it: one reviewed leg or fluid run at a time, 15 s at each stop. Seconds. */
  appTimeS: number;
  /** Time if flown smoothly at the planned speed, with climb, photos, return and landing. Seconds. */
  continuousTimeS: number;
}

/** The drone app's leg pace (mirrors the app's own estimate). */
export const APP_HORIZONTAL_MPS = 2.0;
export const APP_VERTICAL_MPS = 1.0;
export const APP_SECONDS_PER_WAYPOINT = 15;
/** A height change up to this is flown together with the move across; more is flown on its own (climb first, descend last). */
export const APP_LEVEL_M = 1.5;
/** Smooth-flight assumptions. */
export const CLIMB_MPS = 3;
export const SECONDS_PER_PHOTO = 2;
/** Share of the rated flight time we plan on, keeping a 30 % reserve. */
export const BATTERY_BUDGET_SHARE = 0.7;

/**
 * Whether the drone app stops at route[i] (core/Mission.kt MissionRoute.flyThrough): the spot asks for something (a photo,
 * hover, video, panorama or "Stop here"), it is the last spot or the last of a battery part, or the next spot sits on it.
 * Every other spot is flown through without stopping, in one fluid run.
 */
export function stopsAt(route: { lat: number; lon: number; actions: unknown[]; stop?: boolean; pano?: unknown; part?: number }[], i: number): boolean {
  const w = route[i], next = route[i + 1];
  return !next || !!w.stop || w.actions.length > 0 || !!w.pano || next.part !== w.part || distanceM(w, next) < 2;
}

/**
 * Estimate for a route. flightTimeS is the drone app's time (appTimeS), since that is how the mission is flown today.
 * Batteries come from 70 % of the drone's rated flight time per battery.
 */
export function estimate(route: RouteWaypoint[], takeoff: LatLon | null, drone: DroneKind, plannedSpeedMps: number): MissionEstimate {
  const speed = plannedSpeedMps > 0 ? plannedSpeedMps : 3;
  const path: { p: LatLon; altM: number }[] = route.map((w) => ({ p: w, altM: w.altM }));
  if (takeoff) path.unshift({ p: takeoff, altM: 0 });

  let dist = 0;
  let appTime = 0;
  let smooth = 0;
  for (let i = 1; i < path.length; i++) {
    const h = distanceM(path[i - 1].p, path[i].p);
    const climb = Math.abs(path[i].altM - path[i - 1].altM);
    dist += h;
    // The app climbs before it moves across and moves across before it comes down, so a real height change adds its time.
    appTime += climb > APP_LEVEL_M ? h / APP_HORIZONTAL_MPS + climb / APP_VERTICAL_MPS : Math.max(h / APP_HORIZONTAL_MPS, climb / APP_VERTICAL_MPS);
    if (takeoff && i === 1) smooth += climb / CLIMB_MPS + h / speed; // straight up first, then across
    else smooth += Math.max(h / speed, climb / CLIMB_MPS);
  }

  let photos = 0;
  let hover = 0;
  for (const w of route) {
    for (const a of w.actions) {
      if (a.type === "photo") photos++;
      else if (a.type === "hover") hover += Math.max(0, a.seconds || 0);
    }
  }
  appTime += APP_SECONDS_PER_WAYPOINT * route.filter((_, i) => stopsAt(route, i)).length + hover;
  smooth += SECONDS_PER_PHOTO * photos + hover;

  // Smooth flight: fly back to takeoff at the last height, then come down.
  if (route.length > 0) {
    const last = route[route.length - 1];
    if (takeoff) smooth += distanceM(last, takeoff) / speed;
    smooth += Math.max(0, last.altM) / CLIMB_MPS;
  }

  const budgetS = BATTERY_BUDGET_SHARE * cameraSpec(drone).ratedFlightMin * 60;
  const batteryFraction = appTime / budgetS;
  return {
    distanceM: dist,
    flightTimeS: appTime,
    photos,
    batteries: Math.max(1, Math.ceil(batteryFraction - 1e-9)),
    batteryFraction,
    appTimeS: appTime,
    continuousTimeS: smooth,
  };
}
