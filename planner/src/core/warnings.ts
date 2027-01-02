// Plain-English checks on a mission before it is saved. "danger" means the drone app would refuse it or it is unsafe;
// "caution" means look again; "info" is just good to know.
import type { DroneKind, Plan, RouteWaypoint, Warning } from "./types";
import { APP_MAX_ALT_M, APP_MAX_WAYPOINTS, APP_MIN_ALT_M } from "./types";
import type { LegClearance } from "./heights";
import { distanceM } from "./geo";
import { cameraSpec, gsdCmPerPx, maxSpeedMps, sensorStopMps } from "./camera";
import { BATTERY_BUDGET_SHARE, estimate } from "./estimate";
import { spotList } from "./missionFile";

/** The drone app's Top speed for automated flight out of the box (core/AutoSpeed.kt DEFAULT_MS, 11 mph). */
export const APP_DEFAULT_TOP_MPS = 5;

/** Legal height limit in the US (400 ft). */
export const LEGAL_MAX_AGL_M = 120;
/** The drone app refuses straight legs longer than this (core/LegSupervisor.kt MAX_LEG_M). */
export const APP_MAX_LEG_M = 1000;
/** Legs passing closer than this to the ground get a caution. */
export const MIN_CLEARANCE_M = 10;
/** A grid sharper than this is fine for most maps. */
export const MAX_GOOD_GSD_CM = 5;
/** Most single lines of one kind shown before the rest are summed up. */
const MAX_LISTED = 5;

/** "60 m (197 ft)". */
export function fmtHeight(m: number): string {
  return `${Math.round(m)} m (${Math.round(m * 3.28084)} ft)`;
}

/** Spots are shown to people counting from 1. */
const spot = (index: number) => (index < 0 ? "takeoff" : `spot ${index + 1}`);
const legName = (c: { fromIndex: number; toIndex: number }) => `the leg from ${spot(c.fromIndex)} to ${spot(c.toIndex)}`;

/** Adds one line per problem, up to MAX_LISTED, then one line saying how many more. */
function listed(out: Warning[], level: Warning["level"], lines: { text: string; waypoint?: number }[], more: (n: number) => string, kind?: Warning["kind"]) {
  const k = kind ? { kind } : {};
  lines.slice(0, MAX_LISTED).forEach((l) => out.push({ level, text: l.text, waypoint: l.waypoint, ...k }));
  if (lines.length > MAX_LISTED) out.push({ level, text: more(lines.length - MAX_LISTED), ...k });
}

/** Every warning for a mission. elevKnown says whether ground heights could be looked up. */
/** Warns when the route has more spots than the drone app opens. */
function tooManySpots(route: RouteWaypoint[]): Warning | null {
  if (route.length <= APP_MAX_WAYPOINTS) return null;
  return { level: "danger", text: `This mission has ${route.length.toLocaleString("en-US")} spots, but the drone app opens at most ${APP_MAX_WAYPOINTS.toLocaleString("en-US")}. Make the area smaller, fly higher, lower the overlap or tree density, or split it into several missions.` };
}

export function checkMission(plan: Plan, route: RouteWaypoint[], clearances: LegClearance[], elevKnown: boolean): Warning[] {
  const out: Warning[] = [];

  if (!plan.takeoff) {
    out.push({ level: "danger", text: "No takeoff point is set. Every height is measured from the takeoff point, so set one where you will launch." });
  }
  if (route.length === 0) {
    out.push({ level: "danger", text: "The route is empty. Add a path, area, orbit or facade." });
  }
  const many = tooManySpots(route);
  if (many) out.push(many);
  if (plan.settings.terrainFollow && !elevKnown && route.length > 0) {
    const missing = route.filter((w) => w.groundM == null).map((w) => w.index);
    const takeoffMissing = !!plan.takeoff && route.every((w) => w.heightRef !== "terrain");
    const where = [takeoffMissing && missing.length === 0 ? "the takeoff point" : "", missing.length ? `${missing.length} of ${route.length} spots (${spotList(missing)})` : ""].filter(Boolean).join(" and ");
    out.push({
      level: "danger",
      action: "launchRelative",
      text: `Terrain follow is on, but ground heights are missing for ${where || "the takeoff point"} (still loading, offline, or the area is too big). `
        + "Until they load, every height shown is measured from the takeoff point, not the ground, and the mission can't be saved. "
        + "Wait for ground heights, or choose to plan heights relative to launch instead.",
    });
  }

  const low = route.filter((w) => w.altM < APP_MIN_ALT_M);
  listed(out, "danger",
    low.map((w) => ({ waypoint: w.index, text: `${cap(spot(w.index))} is ${fmtHeight(w.altM)} above takeoff, below ${fmtHeight(APP_MIN_ALT_M)}. People, vehicles, bushes and rising ground can be in the way. The drone app has no lower limit and will fly it, so raise the spot unless you mean to fly this low.` })),
    (n) => `${n} more spots are below ${fmtHeight(APP_MIN_ALT_M)} above takeoff.`);
  const high = route.filter((w) => w.altM > APP_MAX_ALT_M);
  listed(out, "danger",
    high.map((w) => ({ waypoint: w.index, text: `${cap(spot(w.index))} is ${fmtHeight(w.altM)} above takeoff, above the drone app's ${fmtHeight(APP_MAX_ALT_M)} upper limit. The app will refuse that leg.` })),
    (n) => `${n} more spots are above ${fmtHeight(APP_MAX_ALT_M)} above takeoff.`);
  const tall = route.filter((w) => w.aglM > LEGAL_MAX_AGL_M);
  listed(out, "danger",
    tall.map((w) => ({ waypoint: w.index, text: `${cap(spot(w.index))} is planned ${fmtHeight(w.aglM)} above the ground, over the ${fmtHeight(LEGAL_MAX_AGL_M)} legal limit.` })),
    (n) => `${n} more spots are over the ${fmtHeight(LEGAL_MAX_AGL_M)} legal limit.`);

  const inGround = clearances.filter((c) => c.minClearanceM != null && c.minClearanceM < 0);
  listed(out, "danger",
    inGround.map((c) => ({ waypoint: c.toIndex, text: `The route goes into the ground on ${legName(c)} (${fmtHeight(-(c.minClearanceM as number))} below the surface at its lowest sampled point). Fly higher there or add a spot to go over.` })),
    (n) => `${n} more legs go into the ground.`, "height");
  // The takeoff leg starts on the ground, so it only gets the "into the ground" check.
  const close = clearances.filter((c) => c.fromIndex !== -1 && c.minClearanceM != null && c.minClearanceM >= 0 && c.minClearanceM < MIN_CLEARANCE_M);
  listed(out, "caution",
    close.map((c) => ({ waypoint: c.toIndex, text: `${cap(legName(c))} passes only ${fmtHeight(c.minClearanceM as number)} above the ground at its lowest sampled point. Watch for trees and wires.` })),
    (n) => `${n} more legs pass under ${fmtHeight(MIN_CLEARANCE_M)} above the ground.`, "height");

  const long: { waypoint: number; text: string }[] = [];
  for (let i = 0; i < route.length; i++) {
    const from = i === 0 ? plan.takeoff : route[i - 1];
    if (!from) continue;
    // Split by battery: the way back to the next part's climb over the takeoff isn't a leg to fly (you land and
    // swap batteries there; the drone app refuses it if it's over its limit).
    if (i > 0 && route[i].added === "climb" && route[i].part !== undefined && route[i].part !== route[i - 1].part) continue;
    const d = distanceM(from, route[i]);
    if (d > APP_MAX_LEG_M) {
      long.push({ waypoint: route[i].index, text: `${cap(legName({ fromIndex: i === 0 ? -1 : route[i - 1].index, toIndex: route[i].index }))} is ${fmtHeight(d)} long. The drone app refuses legs over ${fmtHeight(APP_MAX_LEG_M)}.` });
    }
  }
  listed(out, "danger", long, (n) => `${n} more legs are over ${fmtHeight(APP_MAX_LEG_M)} long.`);

  out.push(...speedWarnings(plan, route));

  if (route.length > 0) {
    const est = estimate(route, plan.takeoff, plan.drone, plan.settings.speedMps);
    if (est.batteries > 1) {
      out.push({ level: "info", text: `This mission needs about ${est.batteries} batteries (planning on 70% of each, keeping a 30% reserve).` });
    }
  }

  plan.items.forEach((item) => {
    if (item.type !== "grid") return;
    const gsd = gsdCmPerPx(item.aglM, plan.drone, item.photoWidthPx);
    if (gsd > MAX_GOOD_GSD_CM) {
      out.push({ level: "info", text: `"${item.name}" gives about ${gsd.toFixed(1)} cm per pixel, coarser than ${MAX_GOOD_GSD_CM} cm. Fly lower for more detail.` });
    }
  });

  return out;
}

const mph = (v: number) => `${Math.round(v * 2.23694)} mph (${v.toFixed(1)} m/s)`;

/** The limits a plan for [drone] is held to, in one line (planner settings and the drone picker's tip). */
export function droneLimitsText(drone: DroneKind): string {
  const s = cameraSpec(drone), stop = sensorStopMps(drone);
  const top = maxSpeedMps(drone);
  return `${s.label.replace(/^DJI /, "")}: the drone app flies it by itself at up to ${Math.round(top * 2.23694)} mph `
    + `(${top.toFixed(1)} m/s, ${top < s.sportMps ? "DJI's stick limit" : "Sport mode"}), ${mph(s.normalMps)} in Normal mode; `
    + (stop != null ? `front sensors can stop in time up to ${mph(stop)}; ` : "no front sensors; ")
    + `wind limit ${mph(s.windLimitMps)}; DJI rates ${s.ratedFlightMin} min per battery and plans here use ${Math.round(BATTERY_BUDGET_SHARE * s.ratedFlightMin)}.`;
}

/** What the fastest planned speed means on the chosen drone: Sport mode, its front sensors and the app's Top speed. */
export function speedWarnings(plan: Plan, route: RouteWaypoint[]): Warning[] {
  const out: Warning[] = [];
  const s = cameraSpec(plan.drone), name = s.label.replace(/^DJI /, "");
  const fast = route.reduce((a, w) => (w.speedMps > (a?.speedMps ?? 0) ? w : a), null as RouteWaypoint | null);
  if (!fast) return out;
  const v = fast.speedMps, stop = sensorStopMps(plan.drone);
  if (v > s.normalMps + 1e-9) {
    out.push({ level: "caution", waypoint: fast.index, text: `${cap(spot(fast.index))} is flown at ${mph(v)}, faster than the ${name}'s Normal mode top of ${mph(s.normalMps)}. Switch the drone to Sport mode for that; Sport mode turns its obstacle sensors off.` });
  } else if (stop != null && v > stop + 1e-9) {
    out.push({ level: "caution", waypoint: fast.index, text: `${cap(spot(fast.index))} is flown at ${mph(v)}, faster than the ${name}'s front sensors can stop for (${mph(stop)}). Something seen ahead may be too close to stop for.` });
  }
  if (v > APP_DEFAULT_TOP_MPS + 1e-9) out.push({ level: "info", text: `The drone app flies each leg at its planned speed or the pilot's Top speed (Menu > Missions > Automated sticks, ${mph(APP_DEFAULT_TOP_MPS)} out of the box), whichever is lower. Raise Top speed to ${mph(v)} to fly this plan as planned.` });
  return out;
}

function cap(s: string): string {
  return s.charAt(0).toUpperCase() + s.slice(1);
}
