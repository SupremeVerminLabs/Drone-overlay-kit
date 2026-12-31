// DJI Fly waypoint files, for DJI drones no third-party app can fly (Air 3, Mavic 3 and 4, Mini 4 Pro, Mini 5 Pro).
// DJI publishes no waypoint format for DJI Fly. The layout here follows files other people have read out of DJI Fly
// (handoff notes: github.com/jedrula/dji-waypoints and others), so nothing here is confirmed by DJI or tested from this
// planner. Same writer as the interchange WPML export (wpml.ts), with DJI Fly's namespace, author, drone code, action ids
// from 1 and no takeOffSecurityHeight. Pure, no DOM.
import JSZip from "jszip";
import { distanceM } from "./geo";
import { numText, type LossNote } from "./importCommon";
import { assertRouteHeightsComplete } from "./missionFile";
import type { Plan, RouteWaypoint } from "./types";
import { buildWpml, speedOf, type WpmlStyle } from "./wpml";

export type DjiFlyDroneId = "MINI_4_PRO" | "MINI_5_PRO" | "AIR_3" | "AIR_3S" | "MAVIC_3" | "MAVIC_4_PRO" | "MINI_4K";

export interface DjiFlyDrone {
  id: DjiFlyDroneId;
  label: string;
  /** DJI Fly offers waypoint flights on this drone. */
  waypoints: boolean;
  /** Shortest gap between two photos, seconds (one planner's table; not from DJI). */
  minPhotoGapS: number;
  /** The drone code was seen in a file DJI Fly itself wrote for this drone. */
  enumSeen: boolean;
}

/** In picker order. Mini 4K / Mini 2 SE are listed so the refusal is clear. */
export const DJI_FLY_DRONES: readonly DjiFlyDrone[] = [
  { id: "MINI_4_PRO", label: "DJI Mini 4 Pro", waypoints: true, minPhotoGapS: 1.0, enumSeen: true },
  { id: "MINI_5_PRO", label: "DJI Mini 5 Pro", waypoints: true, minPhotoGapS: 1.0, enumSeen: true },
  { id: "AIR_3", label: "DJI Air 3", waypoints: true, minPhotoGapS: 1.0, enumSeen: false },
  { id: "AIR_3S", label: "DJI Air 3S", waypoints: true, minPhotoGapS: 1.0, enumSeen: true },
  { id: "MAVIC_3", label: "DJI Mavic 3 / 3 Classic / 3 Pro", waypoints: true, minPhotoGapS: 0.7, enumSeen: false },
  { id: "MAVIC_4_PRO", label: "DJI Mavic 4 Pro", waypoints: true, minPhotoGapS: 0.7, enumSeen: true },
  { id: "MINI_4K", label: "DJI Mini 4K / Mini 2 SE", waypoints: false, minPhotoGapS: 2, enumSeen: false },
];

export const djiFlyDrone = (id: DjiFlyDroneId): DjiFlyDrone => DJI_FLY_DRONES.find((d) => d.id === id) ?? DJI_FLY_DRONES[0];

/** DJI Fly refuses a mission with more waypoints than this. */
export const DJI_FLY_MAX_POINTS = 200;
/** Fastest speed written (m/s). DJI Fly's own top waypoint speed per drone isn't published. */
export const DJI_FLY_SPEED_CAP_MPS = 15;
/** DJI Fly's default height limit above takeoff, metres. */
export const DJI_FLY_DEFAULT_CEILING_M = 120;

export const DJI_FLY_WARNING =
  "DJI Fly waypoint file, untested: DJI publishes no format for it, so this follows files other people have read out of DJI Fly. If DJI Fly doesn't show the mission after loading, it refused the file (DJI Fly gives no error).";

const STYLE: WpmlStyle = {
  ns: "http://www.uav.com/wpmz/1.0.2",
  author: "fly",
  // 68 is what DJI Fly writes on the Mini 4 Pro, Mini 5 Pro, Air 3S and Mavic 4 Pro; DJI publishes no codes for consumer drones
  droneEnum: 68,
  actionIdStart: 1,
  takeOffSecurityHeightM: null,
  speedCapMps: DJI_FLY_SPEED_CAP_MPS,
  comment: DJI_FLY_WARNING,
};

/**
 * The route cut into parts of at most [DJI_FLY_MAX_POINTS] spots, numbered from 0. Each later part starts on the spot the
 * last one ended on, without that spot's actions, so no photo is taken twice and the path stays joined.
 */
export function djiFlyParts(route: RouteWaypoint[], max = DJI_FLY_MAX_POINTS): RouteWaypoint[][] {
  const parts: RouteWaypoint[][] = [];
  let from = 0;
  while (from < route.length) {
    const to = Math.min(route.length, from + max);
    const slice = route.slice(from, to).map((w, i) => ({ ...w, index: i, actions: from > 0 && i === 0 ? [] : w.actions }));
    parts.push(slice);
    if (to >= route.length) break;
    from = to - 1;
  }
  return parts;
}

/** Photo spots reached sooner than the drone can take the next photo, at the file's single speed (hovers count). */
export function tooQuickPhotos(route: RouteWaypoint[], speedMps: number, gapS: number): number {
  let n = 0, since = Infinity;
  route.forEach((w, i) => {
    if (i > 0) since += distanceM(route[i - 1], w) / speedMps;
    const photo = w.actions.some((a) => a.type === "photo");
    if (photo && since < gapS) n++;
    if (photo) since = 0;
    for (const a of w.actions) if (a.type === "hover") since += a.seconds;
  });
  return n;
}

/** What a DJI Fly file can't carry, in plain English. */
export function djiFlyLossReport(plan: Plan, route: RouteWaypoint[], drone: DjiFlyDrone): LossNote[] {
  const notes: LossNote[] = [];
  const speed = speedOf(route, plan, DJI_FLY_SPEED_CAP_MPS);
  const parts = djiFlyParts(route).length;
  if (parts > 1) notes.push({ kind: "changed", text: `${route.length} spots is more than DJI Fly's ${DJI_FLY_MAX_POINTS}, so the mission is saved as ${parts} files in one .zip, to fly one after another. Each part starts where the last one ended.` });
  notes.push({ kind: "changed", text: "Heights are above the takeoff point. Take off from the planned takeoff spot, or every height is off by the difference." });
  if (plan.settings.terrainFollow) notes.push({ kind: "changed", text: "DJI Fly doesn't follow the ground. Each spot keeps the height the planner worked out from its ground data, so the shape over the ground holds only from the planned takeoff spot." });
  const high = route.filter((w) => w.altM > DJI_FLY_DEFAULT_CEILING_M).length;
  if (high) notes.push({ kind: "check", text: `${high} spot${high === 1 ? " is" : "s are"} higher than ${DJI_FLY_DEFAULT_CEILING_M} m above takeoff, DJI Fly's usual height limit. DJI Fly may refuse the mission or cap those spots.` });
  const quick = tooQuickPhotos(route, speed, drone.minPhotoGapS);
  if (quick) notes.push({ kind: "check", text: `${quick} photo${quick === 1 ? " comes" : "s come"} less than ${numText(drone.minPhotoGapS, 1)} s after the last at ${numText(speed, 1)} m/s, faster than the ${drone.label.replace(/^DJI /, "")} is said to manage. Slow the mission down or space the photos out, or some may be skipped.` });
  const speeds = new Set(route.map((w) => w.speedMps));
  if (speeds.size > 1) notes.push({ kind: "lost", text: `The route uses ${speeds.size} different speeds; the file flies every leg at ${numText(speed, 1)} m/s.` });
  else if ((route[0]?.speedMps ?? 0) > DJI_FLY_SPEED_CAP_MPS) notes.push({ kind: "changed", text: `Speed capped at ${DJI_FLY_SPEED_CAP_MPS} m/s.` });
  notes.push({ kind: "check", text: `DJI Fly's own top waypoint speed for this drone isn't published; it may fly slower than ${numText(speed, 1)} m/s.` });
  notes.push({ kind: "lost", text: "None of this planner's safety checks go with the file: no power line bypass, no keep-out zones, no obstacle warnings. DJI Fly's own obstacle settings and geofencing decide what the drone does." });
  const shapes = plan.items.filter((it) => it.type !== "waypoints").length;
  if (shapes) notes.push({ kind: "lost", text: `${shapes} shape${shapes === 1 ? " (area, orbit, patrol or facade) was" : "s (areas, orbits, patrols or facades) were"} flattened into plain waypoints, with a photo at each planned photo spot.` });
  notes.push({ kind: "changed", text: "The drone stops at every spot (no smooth turns), so corners aren't cut." });
  if (!drone.enumSeen) notes.push({ kind: "check", text: `The file uses DJI Fly's drone code 68, seen in files DJI Fly wrote for the Mini 4 Pro, Mini 5 Pro, Air 3S and Mavic 4 Pro. Nobody has reported it for the ${drone.label.replace(/^DJI /, "")} yet.` });
  notes.push({ kind: "check", text: "Loading: DJI Fly has no import. Make a 2-spot waypoint mission in DJI Fly with the drone on, close DJI Fly, then replace that mission's .kmz (Android/data/dji.go.v5/files/waypoint/<folder>/<folder>.kmz) with this one, renamed to the same name. Reopen DJI Fly. Steps: planner/docs/INTEROP.md." });
  return notes;
}

/** The DJI Fly file (or a .zip of numbered parts) and what it couldn't hold. Refuses a drone DJI Fly can't fly waypoints with. */
export async function exportDjiFly(plan: Plan, route: RouteWaypoint[], droneId: DjiFlyDroneId, now = Date.now()): Promise<{ bytes: Uint8Array; zipped: boolean; parts: number; report: LossNote[]; first: { template: string; waylines: string } }> {
  const drone = djiFlyDrone(droneId);
  if (!drone.waypoints) throw new Error(`DJI Fly has no waypoint flights on the ${drone.label.replace(/^DJI /, "")}, so there's nothing to load a file into.`);
  assertRouteHeightsComplete(plan, route); // same block as saving a flight file
  const kmz = async (files: { template: string; waylines: string }) => {
    const zip = new JSZip();
    zip.file("wpmz/template.kml", files.template); // DJI Fly ignores it, but refuses a file without it
    zip.file("wpmz/waylines.wpml", files.waylines);
    return zip.generateAsync({ type: "uint8array", compression: "DEFLATE" });
  };
  const parts = djiFlyParts(route);
  const built = parts.map((p) => buildWpml(plan, p, now, STYLE));
  const report = djiFlyLossReport(plan, route, drone);
  if (built.length === 1) return { bytes: await kmz(built[0]), zipped: false, parts: 1, report, first: built[0] };
  const outer = new JSZip();
  for (let i = 0; i < built.length; i++) outer.file(`part ${i + 1} of ${built.length}.kmz`, await kmz(built[i]));
  return { bytes: await outer.generateAsync({ type: "uint8array" }), zipped: true, parts: built.length, report, first: built[0] };
}
