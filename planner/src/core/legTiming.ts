// How long each leg takes, the one sum behind the estimate, the preview's app pace and the battery split: the time across
// and the time up or down, each with room to speed up and slow down, whichever is longer (the drone climbs on the way).
// Planning only: nothing here is sent to the drone app, which keeps its own limits (core/AutoSticks.kt AutoStickGuard).
import type { DroneKind, LatLon, RouteWaypoint } from "./types";
import { cameraSpec, isDroneKind, maxSpeedMps } from "./camera";
import { distanceM } from "./geo";

/**
 * The drone app's pace: its default Top speed (11 mph) across, and its Normal feel's 3 m/s up or down and 1.5 m/s² to
 * speed up and brake (core/AutoSpeed.kt DEFAULT_MS, FlightFeel.NORMAL). The phone uses the pilot's own Top speed and feel.
 */
export const APP_HORIZONTAL_MPS = 5.0;
export const APP_VERTICAL_MPS = 3.0;
export const APP_ACCEL_MPS2 = 1.5;
/** The app's top speed for a drone it has no figures for (core/AutoSpeed.kt maxMs, StickCommand.MAX_HORIZONTAL_MS). */
const UNKNOWN_DRONE_MPS = 3.0;
/** The most a stop put into a route adds to the legs into or out of it: braking across plus braking a climb. */
export const STOP_RAMP_S = (APP_HORIZONTAL_MPS + APP_VERTICAL_MPS) / (2 * APP_ACCEL_MPS2);
/** Moves shorter than this don't count as going anywhere: the drone is at rest on that axis. */
const STILL_M = 0.5;
/** A leg is reported when the climb or descent makes it at least this much slower than its set speed. */
const SLOWER_SHARE = 0.9;

interface Vertical { upSport: number; upNormal: number; downSport: number; downNormal: number }

// Max ascent and descent speed in Sport and Normal (older drones: P) mode, m/s, from DJI's product pages, read Dec 31, 2026.
const MAVIC_2: Vertical = { upSport: 5, upNormal: 4, downSport: 3, downNormal: 3 }; // dji.com/ph/support/product/mavic-2 (Pro and Zoom)
const VERTICAL: Record<DroneKind, Vertical> = {
  // dji.com/ca/mavic-air-2 (it also gives 5 m/s "during a sharp descent", which a planned leg doesn't count on)
  MAVIC_AIR_2: { upSport: 4, upNormal: 4, downSport: 3, downNormal: 3 },
  // dji.com/au/support/product/mini-2
  MINI_2: { upSport: 5, upNormal: 3, downSport: 3.5, downNormal: 3 },
  // dji.com/support/product/air-2s
  AIR_2S: { upSport: 6, upNormal: 6, downSport: 6, downNormal: 6 },
  // dji.com/ph/support/product/mini-se
  MINI_SE: { upSport: 4, upNormal: 2, downSport: 3, downNormal: 1.8 },
  MAVIC_2_PRO: MAVIC_2,
  MAVIC_2_ZOOM: MAVIC_2,
  // dji.com/support/product/phantom-4-pro-v2
  PHANTOM_4_PRO_V2: { upSport: 6, upNormal: 5, downSport: 4, downNormal: 3 },
};
/** A drone with no figures is planned at the slowest of the published ones, never faster than it may manage. */
const slowest = (k: keyof Vertical) => Math.min(...Object.values(VERTICAL).map((v) => v[k]));
const UNKNOWN: Vertical = { upSport: slowest("upSport"), upNormal: slowest("upNormal"), downSport: slowest("downSport"), downNormal: slowest("downNormal") };

/** The fastest `drone` climbs (up) or comes down on a leg planned at speedMps (over its Normal mode top = Sport mode), within the app's own pace. */
export function verticalMps(drone: DroneKind, up: boolean, speedMps: number): number {
  const v = isDroneKind(drone) ? VERTICAL[drone] : UNKNOWN;
  const sport = isDroneKind(drone) && speedMps > cameraSpec(drone).normalMps + 1e-9;
  return Math.min(APP_VERTICAL_MPS, up ? (sport ? v.upSport : v.upNormal) : sport ? v.downSport : v.downNormal);
}

/** The fastest the app flies `drone` by itself. */
const topMps = (drone: DroneKind) => (isDroneKind(drone) ? maxSpeedMps(drone) : UNKNOWN_DRONE_MPS);

/** The app's speed to a waypoint: its planned speed, the app's default Top speed or the drone's most, whichever is lowest. */
export const appSpeed = (w: { speedMps: number }, drone: DroneKind): number =>
  Math.min(APP_HORIZONTAL_MPS, topMps(drone), w.speedMps > 0 ? w.speedMps : APP_HORIZONTAL_MPS);

/**
 * Times for moves of d metres one after the other, each at up to cap m/s, at rest at every end marked in `rest` (one more
 * than d, and always at rest at both outer ends), speeding up and braking at APP_ACCEL_MPS2.
 */
function moveTimes(d: number[], cap: number[], rest: boolean[]): number[] {
  const n = d.length, a = APP_ACCEL_MPS2;
  const v = rest.map((r, k) => (r || k === 0 || k === n ? 0 : Math.min(cap[k - 1], cap[k])));
  for (let k = 1; k <= n; k++) v[k] = Math.min(v[k], Math.sqrt(v[k - 1] ** 2 + 2 * a * d[k - 1]));
  for (let k = n - 1; k >= 0; k--) v[k] = Math.min(v[k], Math.sqrt(v[k + 1] ** 2 + 2 * a * d[k]));
  return d.map((len, k) => {
    const u = v[k], w = v[k + 1];
    const peak = Math.min(cap[k], Math.sqrt(a * len + (u * u + w * w) / 2)); // a short move never reaches cap
    if (!(peak > 0)) return 0;
    return (2 * peak - u - w) / a + Math.max(0, len - (2 * peak * peak - u * u - w * w) / (2 * a)) / peak;
  });
}

/**
 * Seconds for each leg at the drone app's pace; legs[i] ends at route[i] (0 for the first spot without a takeoff).
 * stops[i] says whether the drone stops at route[i]; the spots it flies through keep their speed.
 * shortcut: slowing for corners in a run (core/RouteRun.kt cornerMs) isn't counted, about 2 s at a right angle; add it if
 * flown times come out short on patrols.
 */
export function legTimesS(route: RouteWaypoint[], takeoff: LatLon | null, drone: DroneKind, stops: boolean[]): number[] {
  if (!route.length) return [];
  const first = { ...(takeoff ?? route[0]), altM: takeoff ? 0 : route[0].altM };
  const across = route.map((w, i) => distanceM(i ? route[i - 1] : first, w));
  const up = route.map((w, i) => w.altM - (i ? route[i - 1] : first).altM);
  const still = (d: number | undefined) => d === undefined || Math.abs(d) < STILL_M;
  const h = moveTimes(across, route.map((w) => appSpeed(w, drone)), [true, ...route.map((_, i) => stops[i] || still(across[i]) || still(across[i + 1]))]);
  // up and down: also at rest where the route levels off or turns from climbing to coming down
  const v = moveTimes(up.map(Math.abs), route.map((w, i) => verticalMps(drone, up[i] > 0, w.speedMps)),
    [true, ...route.map((_, i) => stops[i] || still(up[i]) || still(up[i + 1]) || up[i] > 0 !== up[i + 1] > 0)]);
  return h.map((t, i) => Math.max(t, v[i]));
}

/** One leg flown by itself, from rest to rest. upM is negative for coming down. */
export function legTimeS(acrossM: number, upM: number, speedMps: number, drone: DroneKind): number {
  const one = (d: number, cap: number) => moveTimes([d], [cap], [true, true])[0];
  return Math.max(one(acrossM, appSpeed({ speedMps }, drone)), one(Math.abs(upM), verticalMps(drone, upM > 0, speedMps)));
}

/** Time from a spot back to the takeoff, flown by the pilot or DJI's Return home: across at that height, then straight down. */
export function returnTimeS(w: RouteWaypoint, takeoff: LatLon | null, drone: DroneKind): number {
  return takeoff ? legTimeS(distanceM(w, takeoff), 0, APP_HORIZONTAL_MPS, drone) + legTimeS(0, -Math.max(0, w.altM), APP_HORIZONTAL_MPS, drone) : 0;
}

/** A leg that can't be flown at its planned speed, and why. */
export interface SlowLeg {
  /** Route index the leg ends at; it starts at the spot before, or the takeoff. */
  toIndex: number;
  why: "climb" | "descent" | "speed" | "short";
  setMps: number;
  /** About the fastest it goes across. */
  realMps: number;
  acrossM: number;
  upM: number;
  /** climb and descent: the rate the set speed asks for, and the most there is. */
  needMps?: number;
  rateMps?: number;
}

/**
 * Legs that can't hold the speed they're planned at (not the app's Top speed, which the pilot can raise): faster than the
 * drone goes, too steep to climb or come down that fast, or too short between two stops to get there.
 */
export function slowLegs(route: RouteWaypoint[], takeoff: LatLon | null, drone: DroneKind, stops: boolean[]): SlowLeg[] {
  const out: SlowLeg[] = [];
  route.forEach((w, i) => {
    const from = i ? { ...route[i - 1] } : takeoff && { ...takeoff, altM: 0 };
    // the way back to the next battery part's climb isn't flown as a leg (core/split.ts)
    if (!from || !(w.speedMps > 0) || (i > 0 && w.added === "climb")) return;
    const acrossM = distanceM(from, w), upM = w.altM - from.altM, top = topMps(drone);
    if (acrossM < 2) return; // straight up or down, or a turn in place
    const base = { toIndex: i, setMps: w.speedMps, acrossM, upM };
    const v = Math.min(w.speedMps, top), rateMps = verticalMps(drone, upM > 0, w.speedMps);
    const steep = (rateMps * acrossM) / Math.max(Math.abs(upM), 1e-9);
    const peak = Math.sqrt(APP_ACCEL_MPS2 * acrossM);
    if (steep < v * SLOWER_SHARE) out.push({ ...base, why: upM > 0 ? "climb" : "descent", realMps: steep, needMps: (v * Math.abs(upM)) / acrossM, rateMps });
    else if (w.speedMps > top + 1e-9) out.push({ ...base, why: "speed", realMps: top });
    else if (stops[i] && (i === 0 || stops[i - 1]) && peak < v * SLOWER_SHARE) out.push({ ...base, why: "short", realMps: peak });
  });
  return out;
}
