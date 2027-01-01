// DJI WPML waypoint files: the KMZ that DJI Fly (Mini 4 Pro, Air 3 and newer) and DJI Pilot 2 use, holding
// wpmz/template.kml (the plan) and wpmz/waylines.wpml (what the drone executes), in the namespace
// http://www.dji.com/wpmz/1.0.x.
//
// IMPORTANT: the Mavic Air 2 and Mini 2 can't fly these files (DJI Fly has no waypoint missions for them, and our drone
// app flies .dsmission, not WPML). Import turns a WPML mission into a plain waypoint path so it can be checked and
// re-saved as a .dsmission. Export is interchange only: for other planning software, never as a flight file.
//
// The element names below follow DJI's public WPML description as used by other open-source planners; we read the
// writer and parser in fcsonline/droneroute (MIT, packages/backend/src/lib/wpml.ts and services/kmzParser.ts at
// 2b27ac2d) to learn the layout. No code was copied; this is written from scratch.
import JSZip from "jszip";
import { bearingDeg, distanceM, normDeg } from "./geo";
import {
  child, children, findFirst, localName, newGridItem, newItemId, numText, parseXmlDocument, text,
  type ImportResult, type LossNote, type XmlParser, type XNode,
} from "./importCommon";
import type { Action, LatLon, PathPoint, Plan, PlanItem, RouteWaypoint, WaypointsItem } from "./types";
import { APP_SPEED_CAP_MPS } from "./types";
import { assertRouteHeightsComplete } from "./missionFile";
import { stopsAt } from "./estimate";

/** The WPML namespace we write. Readers match elements by local name, so any 1.0.x version imports. */
export const WPML_NS = "http://www.dji.com/wpmz/1.0.2";

/** True for the files that make a KMZ a DJI WPML mission (at the top level or under wpmz/). */
export function isWpmlEntry(name: string): boolean {
  return /(^|\/)(template\.kml|waylines\.wpml)$/i.test(name) && !/(^|\/)__MACOSX\//.test(name);
}

// ---------------------------------------------------------------------------------------------------------------
// Import
// ---------------------------------------------------------------------------------------------------------------

type HeightKind = "takeoff" | "ground" | "msl" | "ellipsoid";

interface WPoint extends LatLon {
  index: number;
  height: number | null;
  kind: HeightKind;
  headingDeg: number | null;
  /** True when the file said what heading to use (so a template value shouldn't override it). */
  headingSet: boolean;
  gimbal: number | null;
  speed: number | null;
  actions: Action[];
}

interface Parsed {
  /** One list per Folder (wayline) that holds waypoints, sorted by wpml:index. */
  lines: WPoint[][];
  polygons: LatLon[][];
  templateType: string;
  notes: Set<string>;
  ignoredActions: Map<string, number>;
  intervalGroups: number;
  passTurns: boolean;
  manualHeading: boolean;
  manualGimbal: boolean;
  autoSpeed: number | null;
  finishAction: string;
  takeoff?: LatLon;
  droneEnum: string;
}

const num = (s: string): number | null => {
  if (s === "") return null;
  const v = Number(s);
  return Number.isFinite(v) ? v : null;
};
const numOf = (n: XNode | undefined, name: string) => num(text(child(n, name)));

function heightKindOf(mode: string): HeightKind | null {
  switch (mode) {
    case "relativeToStartPoint": return "takeoff";
    case "aboveGroundLevel":
    case "realTimeFollowSurface": return "ground";
    case "EGM96": return "msl";
    case "WGS84": return "ellipsoid";
    default: return null;
  }
}

/** DJI headings run -180..180 (0 = north, clockwise). Ours run 0..360. */
const fromDjiHeading = (v: number) => Math.round(normDeg(v) * 10) / 10;

function readHeading(param: XNode | undefined, at: LatLon, out: Parsed): { deg: number | null; set: boolean } {
  if (!param) return { deg: null, set: false };
  const mode = text(child(param, "waypointHeadingMode"));
  const angle = numOf(param, "waypointHeadingAngle");
  switch (mode) {
    case "followWayline": return { deg: null, set: true };
    case "manually": out.manualHeading = true; return { deg: null, set: true };
    case "fixed":
    case "smoothTransition": return { deg: angle === null ? null : fromDjiHeading(angle), set: true };
    case "towardPOI": {
      const poi = text(child(param, "waypointPoiPoint")).split(",").map((s) => Number(s.trim()));
      if (poi.length >= 2 && poi.every((v, i) => i > 2 || Number.isFinite(v)) && Math.abs(poi[0]) <= 90 && Math.abs(poi[1]) <= 180 && (poi[0] !== 0 || poi[1] !== 0)) {
        out.notes.add("Spots that faced a point of interest were given the compass heading toward it at each spot (the drone won't keep turning toward it between spots).");
        return { deg: Math.round(bearingDeg(at, { lat: poi[0], lon: poi[1] }) * 10) / 10, set: true };
      }
      return { deg: angle === null ? null : fromDjiHeading(angle), set: angle !== null };
    }
    default: return { deg: angle === null ? null : fromDjiHeading(angle), set: angle !== null };
  }
}

const clampPitch = (v: number, out: Parsed) => {
  if (v > 0 || v < -90) out.notes.add("Gimbal angles above level or past straight down were limited to the planner's range (level to straight down).");
  return Math.min(0, Math.max(-90, v));
};

interface Group { start: number; end: number; trigger: string; actions: XNode[]; id: number }

function readGroups(n: XNode, fallbackIndex: number): Group[] {
  return children(n, "actionGroup").map((g) => ({
    id: numOf(g, "actionGroupId") ?? 0,
    start: numOf(g, "actionGroupStartIndex") ?? fallbackIndex,
    end: numOf(g, "actionGroupEndIndex") ?? numOf(g, "actionGroupStartIndex") ?? fallbackIndex,
    trigger: text(findFirst(g, "actionTriggerType")) || "reachPoint",
    actions: children(g, "action"),
  }));
}

/** Applies a Folder's action groups to its points. Point-triggered groups add actions; interval groups are counted. */
function applyGroups(points: WPoint[], groups: Group[], out: Parsed) {
  const byIndex = new Map(points.map((p) => [p.index, p]));
  for (const g of groups.sort((a, b) => a.id - b.id)) {
    if (g.trigger === "multipleTiming" || g.trigger === "multipleDistance") { out.intervalGroups++; continue; }
    for (const a of g.actions) {
      const func = text(child(a, "actionActuatorFunc"));
      const prm = child(a, "actionActuatorFuncParam");
      // gimbalEvenlyRotate tilts over the leg and reaches its angle at the group's last spot.
      const target = byIndex.get(func === "gimbalEvenlyRotate" ? g.end : g.start);
      if (!target) continue;
      switch (func) {
        case "takePhoto": target.actions.push({ type: "photo" }); break;
        case "startRecord": target.actions.push({ type: "videoStart" }); break;
        case "stopRecord": target.actions.push({ type: "videoStop" }); break;
        case "hover": {
          const s = numOf(prm, "hoverTime");
          target.actions.push({ type: "hover", seconds: s === null ? 2 : Math.min(600, Math.max(0, s)) });
          break;
        }
        case "rotateYaw": {
          const h = numOf(prm, "aircraftHeading");
          if (h !== null) { target.headingDeg = fromDjiHeading(h); target.headingSet = true; }
          break;
        }
        case "gimbalRotate":
        case "gimbalEvenlyRotate": {
          const enabled = text(child(prm, "gimbalPitchRotateEnable"));
          const p = numOf(prm, "gimbalPitchRotateAngle");
          if (p !== null && enabled !== "0") target.gimbal = clampPitch(p, out);
          break;
        }
        case "orientedShoot": {
          // A photo taken at a set gimbal angle and aircraft heading.
          const p = numOf(prm, "gimbalPitchRotateAngle");
          const h = numOf(prm, "aircraftHeading");
          if (p !== null) target.gimbal = clampPitch(p, out);
          if (h !== null) { target.headingDeg = fromDjiHeading(h); target.headingSet = true; }
          target.actions.push({ type: "photo" });
          break;
        }
        default:
          out.ignoredActions.set(func || "unnamed", (out.ignoredActions.get(func || "unnamed") ?? 0) + 1);
      }
    }
  }
}

function readFolder(folder: XNode, isWaylines: boolean, out: Parsed): WPoint[] {
  const coordSys = child(folder, "waylineCoordinateSysParam");
  const mode = isWaylines ? text(child(folder, "executeHeightMode")) || text(child(coordSys, "heightMode")) : text(child(coordSys, "heightMode")) || text(child(folder, "executeHeightMode"));
  const kind: HeightKind = heightKindOf(mode) ?? (isWaylines ? "ellipsoid" : "msl");
  if (mode && !heightKindOf(mode)) out.notes.add(`Unknown height mode "${mode}"; heights were treated as above sea level.`);
  const globalHeight = numOf(folder, "globalHeight");
  const globalHeading = child(folder, "globalWaypointHeadingParam");
  const speed = numOf(folder, "autoFlightSpeed");
  if (speed !== null && out.autoSpeed === null) out.autoSpeed = speed;
  if (/Pass|coordinateTurn/i.test(text(child(folder, "globalWaypointTurnMode")))) out.passTurns = true;
  if (!isWaylines && text(child(folder, "gimbalPitchMode")) === "manual") out.manualGimbal = true;
  const usePointGimbal = isWaylines || text(child(folder, "gimbalPitchMode")) !== "manual";

  const points: WPoint[] = [];
  const groups: Group[] = readGroups(folder, 0);
  children(folder, "Placemark").forEach((pm, i) => {
    const pt = child(pm, "Point");
    if (!pt) {
      const poly = findFirst(pm, "Polygon");
      if (poly) {
        const ring = parseRing(text(findFirst(poly, "coordinates")));
        if (ring.length >= 3) out.polygons.push(ring);
      }
      return;
    }
    const parts = text(findFirst(pt, "coordinates")).split(",").map((s) => Number(s.trim()));
    const lon = parts[0], lat = parts[1];
    if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) return;
    const index = numOf(pm, "index") ?? i;
    let height: number | null;
    if (isWaylines) height = numOf(pm, "executeHeight");
    else height = text(child(pm, "useGlobalHeight")) === "1" ? globalHeight : numOf(pm, "height") ?? globalHeight;
    const own = child(pm, "waypointHeadingParam");
    const ug = text(child(pm, "useGlobalHeadingParam"));
    const useGlobal = !isWaylines && (ug === "1" || (ug === "" && !own));
    const h = readHeading(useGlobal ? globalHeading : own ?? globalHeading, { lat, lon }, out);
    if (/Pass|coordinateTurn/i.test(text(findFirst(child(pm, "waypointTurnParam") ?? pm, "waypointTurnMode")))) out.passTurns = true;
    const gp = numOf(pm, "gimbalPitchAngle");
    const wsp = text(child(pm, "useGlobalSpeed")) === "1" ? null : numOf(pm, "waypointSpeed");
    points.push({
      lat, lon, index, height, kind, headingDeg: h.deg, headingSet: h.set,
      gimbal: gp !== null && usePointGimbal ? clampPitch(gp, out) : null, speed: wsp, actions: [],
    });
    groups.push(...readGroups(pm, index));
  });
  points.sort((a, b) => a.index - b.index);
  applyGroups(points, groups, out);
  return points;
}

function parseRing(s: string): LatLon[] {
  const out: LatLon[] = [];
  for (const t of s.trim().split(/\s+/)) {
    const [lon, lat] = t.split(",").map(Number);
    if (Number.isFinite(lat) && Number.isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180) out.push({ lat, lon });
  }
  while (out.length > 1 && out[0].lat === out[out.length - 1].lat && out[0].lon === out[out.length - 1].lon) out.pop();
  return out;
}

function readDoc(root: XNode, isWaylines: boolean, out: Parsed): WPoint[][] {
  const doc = localName(root) === "Document" ? root : child(root, "Document") ?? root;
  const mc = child(doc, "missionConfig");
  if (mc) {
    out.finishAction ||= text(child(mc, "finishAction"));
    out.droneEnum ||= text(findFirst(mc, "droneEnumValue"));
    const ref = text(child(mc, "takeOffRefPoint")).split(",").map((s) => Number(s.trim()));
    if (!out.takeoff && ref.length >= 2 && Number.isFinite(ref[0]) && Number.isFinite(ref[1]) && Math.abs(ref[0]) <= 90 && Math.abs(ref[1]) <= 180 && (ref[0] !== 0 || ref[1] !== 0)) {
      out.takeoff = { lat: ref[0], lon: ref[1] };
    }
  }
  const lines: WPoint[][] = [];
  for (const folder of children(doc, "Folder")) {
    if (!isWaylines) out.templateType ||= text(child(folder, "templateType"));
    const pts = readFolder(folder, isWaylines, out);
    if (pts.length) lines.push(pts);
  }
  return lines;
}

const DEFAULT_AGL = 50;

/**
 * Builds plan items from a WPML mission's two files (either may be missing). waylines.wpml is preferred for the spots,
 * because it is what the drone executes; template.kml fills in gimbal angles and heights above takeoff or ground
 * where the waylines only give sea-level or ellipsoid heights.
 */
export function importWpml(templateText: string | null, waylinesText: string | null, parser: XmlParser): ImportResult {
  const out: Parsed = {
    lines: [], polygons: [], templateType: "", notes: new Set(), ignoredActions: new Map(), intervalGroups: 0,
    passTurns: false, manualHeading: false, manualGimbal: false, autoSpeed: null, finishAction: "", droneEnum: "",
  };
  const tLines = templateText !== null ? readDoc(parseXmlDocument(templateText, parser, "DJI WPML"), false, out) : [];
  const wLines = waylinesText !== null ? readDoc(parseXmlDocument(waylinesText, parser, "DJI WPML"), true, out) : [];
  const main = wLines.length ? wLines : tLines;
  const other = wLines.length ? tLines.flat() : [];
  const notes: string[] = ["DJI WPML waypoint file: imported as a plain waypoint path. A Mavic Air 2 or Mini 2 can't fly the original file; save this plan as a .dsmission for the DroneSurvey app."];
  const items: PlanItem[] = [];
  const kinds = new Set<HeightKind>();
  let absolute = 0, clamped = 0;
  let absRange: [number, number] | null = null;

  main.forEach((line, li) => {
    const points: PathPoint[] = [];
    const resolved = line.map((p) => {
      // Template spot at the same index and place, for details the waylines file lacks.
      const t = other.find((q) => q.index === p.index && distanceM(q, p) < 2);
      let height = p.height, kind = p.kind;
      if ((kind === "msl" || kind === "ellipsoid") && t && t.height !== null && (t.kind === "takeoff" || t.kind === "ground")) { height = t.height; kind = t.kind; }
      const gimbal = p.gimbal ?? t?.gimbal ?? null;
      const heading = p.headingSet ? p.headingDeg : t?.headingSet ? t.headingDeg : p.headingDeg;
      return { p, height, kind, gimbal, heading };
    });
    for (const r of resolved) {
      let agl: number;
      if (r.height === null) agl = DEFAULT_AGL;
      else if (r.kind === "msl" || r.kind === "ellipsoid") {
        absolute++;
        absRange = absRange ? [Math.min(absRange[0], r.height), Math.max(absRange[1], r.height)] : [r.height, r.height];
        agl = DEFAULT_AGL;
      } else agl = r.height;
      kinds.add(r.kind);
      if (agl < 1 || agl > 1000) { clamped++; agl = Math.min(1000, Math.max(1, agl)); }
      const pp: PathPoint = { lat: r.p.lat, lon: r.p.lon, aglM: Math.round(agl * 100) / 100 };
      if (r.heading !== null) pp.headingDeg = r.heading;
      if (r.gimbal !== null) pp.gimbalPitchDeg = r.gimbal;
      if (r.p.actions.length) pp.actions = r.p.actions;
      points.push(pp);
    }
    // The item's defaults: the most common height and gimbal, so per-spot values only differ where the file differed.
    const common = (vals: number[], def: number) => {
      const counts = new Map<number, number>();
      for (const v of vals) counts.set(v, (counts.get(v) ?? 0) + 1);
      let best = def, bestN = 0;
      for (const [v, n] of counts) if (n > bestN) { best = v; bestN = n; }
      return best;
    };
    const itemAgl = common(points.map((q) => q.aglM as number), DEFAULT_AGL);
    const itemPitch = common(points.filter((q) => q.gimbalPitchDeg !== undefined).map((q) => q.gimbalPitchDeg as number), -90);
    for (const q of points) {
      if (q.aglM === itemAgl) delete q.aglM;
      if (q.gimbalPitchDeg === itemPitch) delete q.gimbalPitchDeg;
    }
    const speeds = line.map((q) => q.speed).filter((s): s is number => s !== null && s > 0);
    const speedIn = speeds.length ? common(speeds, out.autoSpeed ?? APP_SPEED_CAP_MPS) : out.autoSpeed ?? APP_SPEED_CAP_MPS;
    const speedMps = Math.min(APP_SPEED_CAP_MPS, Math.max(0.1, speedIn));
    if (speedIn > APP_SPEED_CAP_MPS) out.notes.add(`The file's speed (${numText(speedIn, 1)} m/s) is above the DroneSurvey app's ${APP_SPEED_CAP_MPS} m/s limit; the path uses ${APP_SPEED_CAP_MPS} m/s.`);
    if (new Set(speeds).size > 1) out.notes.add("The file set different speeds for different legs; the path uses one speed for every leg.");
    const name = main.length > 1 ? `DJI waypoint mission ${li + 1}` : "DJI waypoint mission";
    const item: WaypointsItem = { id: newItemId("wpml"), type: "waypoints", name, aglM: itemAgl, speedMps, gimbalPitchDeg: itemPitch, points };
    items.push(item);
  });

  if (!items.length) {
    out.polygons.forEach((ring, i) => items.push(newGridItem(out.polygons.length > 1 ? `DJI area ${i + 1}` : "DJI area", ring)));
    if (out.polygons.length) notes.push("The file holds an area template without generated waypoints. Its outline became an area grid with this planner's own photo settings; DJI's overlap and camera settings weren't converted.");
  } else if (out.templateType && out.templateType !== "waypoint") {
    notes.push(`The file was made from a DJI "${out.templateType}" template. Its generated waypoints were imported; the template's own settings (overlap, camera, margins) weren't.`);
  }

  let heightRef: ImportResult["heightRef"];
  const rel = [...kinds].filter((k) => k === "takeoff" || k === "ground");
  if (rel.length === 1 && rel[0] === "takeoff" && !absolute) heightRef = "aboveTakeoff";
  else if (rel.length === 1 && rel[0] === "ground" && !absolute) heightRef = "aboveGround";
  else if (rel.length > 1 || (rel.length && absolute)) heightRef = "mixed";
  if (kinds.has("takeoff")) notes.push("Heights in the file are above the takeoff point. They were imported as heights above ground: with terrain follow off they fly exactly as in the file; with terrain follow on the planner fits them to the ground under each spot, which differs on sloping ground.");
  if (kinds.has("ground")) notes.push("Heights in the file are above the ground. They were imported as heights above ground; keep terrain follow on so the planner fits them to the ground.");
  if (absolute) {
    const [lo, hi] = absRange as unknown as [number, number];
    notes.push(`${absolute} spot${absolute === 1 ? " has a height" : "s have heights"} above sea level or the ellipsoid (${numText(lo, 1)} to ${numText(hi, 1)} m), which the planner can't convert on import. ${absolute === 1 ? "It was" : "They were"} set to ${DEFAULT_AGL} m above ground. Set the heights before flying.`);
  }
  if (clamped) notes.push(`${clamped} height${clamped === 1 ? " was" : "s were"} outside 1 to 1000 m and ${clamped === 1 ? "was" : "were"} limited to that range.`);
  if (out.manualHeading) notes.push("Some spots left the heading to the pilot (\"manually\"); they face the direction of travel here.");
  if (out.manualGimbal) notes.push("The file leaves the gimbal to the pilot; the path uses straight down unless a spot sets an angle.");
  if (out.passTurns) notes.push("The file used smooth (pass-through) turns. The DroneSurvey app stops at every spot.");
  if (out.intervalGroups) notes.push(`${out.intervalGroups} timed or distance-interval photo group${out.intervalGroups === 1 ? " was" : "s were"} dropped; add photo spots instead.`);
  if (out.ignoredActions.size) notes.push(`Actions this planner can't use were dropped: ${[...out.ignoredActions].map(([k, n]) => `${k} ×${n}`).join(", ")}.`);
  if (out.finishAction) notes.push(`The file's finish action ("${out.finishAction}") wasn't imported; set what happens at the end in Mission settings.`);
  if (out.droneEnum) notes.push(`The file was made for DJI drone model code ${out.droneEnum}.`);
  notes.push(...out.notes);
  if (!items.length && !out.takeoff) notes.push("No waypoints or areas were found in this DJI file.");
  const result: ImportResult = { items, notes };
  if (out.takeoff) result.takeoff = out.takeoff;
  if (heightRef) result.heightRef = heightRef;
  return result;
}

// ---------------------------------------------------------------------------------------------------------------
// Export (interchange only)
// ---------------------------------------------------------------------------------------------------------------

/** What every WPML export says about itself, at the top of the report and the file. */
export const WPML_EXPORT_WARNING =
  "Interchange file for other planning software. DJI Fly waypoint KMZ files can't be flown by a Mavic Air 2 or Mini 2; the DroneSurvey app flies .dsmission files.";

const toDjiHeading = (d: number) => {
  const n = normDeg(d);
  return Math.round((n > 180 ? n - 360 : n) * 10) / 10;
};

const esc = (s: string) => s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");

/** How a WPML file is written. The defaults are the interchange file; DJI Fly waypoint files change these (core/djiFly.ts). */
export interface WpmlStyle {
  ns: string;
  /** wpml:author, or null for none. */
  author: string | null;
  /** wpml:droneInfo enum, or null to name no drone. */
  droneEnum: number | null;
  /** First action id in each group. */
  actionIdStart: number;
  /** takeOffSecurityHeight in metres, or null to leave it out. */
  takeOffSecurityHeightM: number | null;
  /** Highest speed written, m/s. */
  speedCapMps: number;
  /** The comment at the top of each file. */
  comment: string;
}

export const INTERCHANGE_STYLE: WpmlStyle = {
  ns: WPML_NS, author: null, droneEnum: null, actionIdStart: 0, takeOffSecurityHeightM: 20, speedCapMps: APP_SPEED_CAP_MPS, comment: WPML_EXPORT_WARNING,
};

function actionXml(id: number, func: string, params: string): string {
  return `<wpml:action><wpml:actionId>${id}</wpml:actionId><wpml:actionActuatorFunc>${func}</wpml:actionActuatorFunc><wpml:actionActuatorFuncParam>${params}</wpml:actionActuatorFuncParam></wpml:action>`;
}

function groupXml(w: RouteWaypoint, withGimbal: boolean, firstId: number): string {
  const acts: string[] = [];
  let id = firstId;
  if (withGimbal) {
    acts.push(actionXml(id++, "gimbalRotate", `<wpml:gimbalHeadingYawBase>north</wpml:gimbalHeadingYawBase><wpml:gimbalRotateMode>absoluteAngle</wpml:gimbalRotateMode><wpml:gimbalPitchRotateEnable>1</wpml:gimbalPitchRotateEnable><wpml:gimbalPitchRotateAngle>${numText(w.gimbalPitchDeg, 1)}</wpml:gimbalPitchRotateAngle><wpml:gimbalRollRotateEnable>0</wpml:gimbalRollRotateEnable><wpml:gimbalRollRotateAngle>0</wpml:gimbalRollRotateAngle><wpml:gimbalYawRotateEnable>0</wpml:gimbalYawRotateEnable><wpml:gimbalYawRotateAngle>0</wpml:gimbalYawRotateAngle><wpml:gimbalRotateTimeEnable>0</wpml:gimbalRotateTimeEnable><wpml:gimbalRotateTime>0</wpml:gimbalRotateTime><wpml:payloadPositionIndex>0</wpml:payloadPositionIndex>`));
  }
  for (const a of w.actions) {
    if (a.type === "photo") acts.push(actionXml(id++, "takePhoto", "<wpml:payloadPositionIndex>0</wpml:payloadPositionIndex>"));
    else if (a.type === "videoStart") acts.push(actionXml(id++, "startRecord", "<wpml:payloadPositionIndex>0</wpml:payloadPositionIndex>"));
    else if (a.type === "videoStop") acts.push(actionXml(id++, "stopRecord", "<wpml:payloadPositionIndex>0</wpml:payloadPositionIndex>"));
    else acts.push(actionXml(id++, "hover", `<wpml:hoverTime>${numText(a.seconds, 1)}</wpml:hoverTime>`));
  }
  if (!acts.length) return "";
  return `<wpml:actionGroup><wpml:actionGroupId>${w.index}</wpml:actionGroupId><wpml:actionGroupStartIndex>${w.index}</wpml:actionGroupStartIndex><wpml:actionGroupEndIndex>${w.index}</wpml:actionGroupEndIndex><wpml:actionGroupMode>sequence</wpml:actionGroupMode><wpml:actionTrigger><wpml:actionTriggerType>reachPoint</wpml:actionTriggerType></wpml:actionTrigger>${acts.join("")}</wpml:actionGroup>`;
}

function headingXml(w: RouteWaypoint): string {
  if (w.headingDeg === null) return "<wpml:waypointHeadingParam><wpml:waypointHeadingMode>followWayline</wpml:waypointHeadingMode><wpml:waypointHeadingAngle>0</wpml:waypointHeadingAngle><wpml:waypointHeadingPathMode>followBadArc</wpml:waypointHeadingPathMode></wpml:waypointHeadingParam>";
  return `<wpml:waypointHeadingParam><wpml:waypointHeadingMode>smoothTransition</wpml:waypointHeadingMode><wpml:waypointHeadingAngle>${numText(toDjiHeading(w.headingDeg), 1)}</wpml:waypointHeadingAngle><wpml:waypointHeadingPathMode>followBadArc</wpml:waypointHeadingPathMode></wpml:waypointHeadingParam>`;
}

const turnXml = (mode: string) => `<wpml:waypointTurnParam><wpml:waypointTurnMode>${mode}</wpml:waypointTurnMode><wpml:waypointTurnDampingDist>0</wpml:waypointTurnDampingDist></wpml:waypointTurnParam>`;
/** Stop where the plan asks for something (core/estimate.ts stopsAt); fly through, with a smooth curve, everywhere else. */
const turn = (route: RouteWaypoint[], i: number) => turnXml(stopsAt(route, i) ? "toPointAndStopWithDiscontinuityCurvature" : "toPointAndPassWithContinuityCurvature");

export function speedOf(route: RouteWaypoint[], plan: Plan, capMps = APP_SPEED_CAP_MPS): number {
  const s = route.length ? route[0].speedMps : plan.settings.speedMps;
  return Math.min(capMps, Math.max(0.1, s || APP_SPEED_CAP_MPS));
}

function missionConfig(plan: Plan, st: WpmlStyle): string {
  // The interchange file names no drone on purpose: it is for other software, and naming a DJI Fly drone would invite flying it.
  const finish = plan.settings.finishAction === "returnHome" ? "goHome" : "noAction";
  const safety = st.takeOffSecurityHeightM === null ? "" : `<wpml:takeOffSecurityHeight>${numText(st.takeOffSecurityHeightM, 1)}</wpml:takeOffSecurityHeight>`;
  const drone = st.droneEnum === null ? "" : `<wpml:droneInfo><wpml:droneEnumValue>${st.droneEnum}</wpml:droneEnumValue><wpml:droneSubEnumValue>0</wpml:droneSubEnumValue></wpml:droneInfo>`;
  return `<wpml:missionConfig><wpml:flyToWaylineMode>safely</wpml:flyToWaylineMode><wpml:finishAction>${finish}</wpml:finishAction><wpml:exitOnRCLost>executeLostAction</wpml:exitOnRCLost><wpml:executeRCLostAction>goBack</wpml:executeRCLostAction>${safety}<wpml:globalTransitionalSpeed>${numText(speedOf([], plan, st.speedCapMps), 1)}</wpml:globalTransitionalSpeed>${drone}</wpml:missionConfig>`;
}

const header = (plan: Plan, now: number, st: WpmlStyle) =>
  `<?xml version="1.0" encoding="UTF-8"?>\n<!-- ${esc(st.comment)} Written by DroneSurvey Planner. -->\n<kml xmlns="http://www.opengis.net/kml/2.2" xmlns:wpml="${st.ns}">\n<Document><name>${esc(plan.name || "mission")}</name>${st.author === null ? "" : `<wpml:author>${esc(st.author)}</wpml:author>`}<wpml:createTime>${now}</wpml:createTime><wpml:updateTime>${now}</wpml:updateTime>${missionConfig(plan, st)}`;

/** The two files of a WPML KMZ. Heights are above the takeoff point (relativeToStartPoint), exactly the route's altM. */
export function buildWpml(plan: Plan, route: RouteWaypoint[], now = Date.now(), st: WpmlStyle = INTERCHANGE_STYLE): { template: string; waylines: string } {
  const speed = numText(speedOf(route, plan, st.speedCapMps), 1);
  const coord = (w: RouteWaypoint) => `<Point><coordinates>${numText(w.lon, 7)},${numText(w.lat, 7)}</coordinates></Point>`;
  const tPlacemarks = route.map((w, i) =>
    `<Placemark>${coord(w)}<wpml:index>${w.index}</wpml:index><wpml:ellipsoidHeight>${numText(w.altM, 2)}</wpml:ellipsoidHeight><wpml:height>${numText(w.altM, 2)}</wpml:height><wpml:useGlobalHeight>0</wpml:useGlobalHeight><wpml:useGlobalSpeed>1</wpml:useGlobalSpeed><wpml:useGlobalHeadingParam>0</wpml:useGlobalHeadingParam>${headingXml(w)}<wpml:useGlobalTurnParam>0</wpml:useGlobalTurnParam>${turn(route, i)}<wpml:gimbalPitchAngle>${numText(w.gimbalPitchDeg, 1)}</wpml:gimbalPitchAngle>${groupXml(w, false, st.actionIdStart)}</Placemark>`).join("\n");
  const template = `${header(plan, now, st)}<Folder><wpml:templateType>waypoint</wpml:templateType><wpml:templateId>0</wpml:templateId><wpml:waylineCoordinateSysParam><wpml:coordinateMode>WGS84</wpml:coordinateMode><wpml:heightMode>relativeToStartPoint</wpml:heightMode></wpml:waylineCoordinateSysParam><wpml:autoFlightSpeed>${speed}</wpml:autoFlightSpeed><wpml:gimbalPitchMode>usePointSetting</wpml:gimbalPitchMode><wpml:globalWaypointHeadingParam><wpml:waypointHeadingMode>followWayline</wpml:waypointHeadingMode><wpml:waypointHeadingPathMode>followBadArc</wpml:waypointHeadingPathMode></wpml:globalWaypointHeadingParam><wpml:globalWaypointTurnMode>toPointAndStopWithDiscontinuityCurvature</wpml:globalWaypointTurnMode>\n${tPlacemarks}\n</Folder></Document>\n</kml>\n`;
  const wPlacemarks = route.map((w, i) =>
    `<Placemark>${coord(w)}<wpml:index>${w.index}</wpml:index><wpml:executeHeight>${numText(w.altM, 2)}</wpml:executeHeight><wpml:waypointSpeed>${speed}</wpml:waypointSpeed>${headingXml(w)}${turn(route, i)}${groupXml(w, true, st.actionIdStart)}</Placemark>`).join("\n");
  const waylines = `${header(plan, now, st)}<Folder><wpml:templateId>0</wpml:templateId><wpml:executeHeightMode>relativeToStartPoint</wpml:executeHeightMode><wpml:waylineId>0</wpml:waylineId><wpml:autoFlightSpeed>${speed}</wpml:autoFlightSpeed>\n${wPlacemarks}\n</Folder></Document>\n</kml>\n`;
  return { template, waylines };
}

/** What a WPML export can't carry over, in plain English. */
export function wpmlLossReport(plan: Plan, route: RouteWaypoint[]): LossNote[] {
  const notes: LossNote[] = [{ kind: "check", text: WPML_EXPORT_WARNING }];
  notes.push({ kind: "changed", text: "Heights are written above the takeoff point (relativeToStartPoint). The mission must start from the planned takeoff spot." });
  notes.push({ kind: "check", text: "The template's ellipsoidHeight field repeats the height above takeoff; it isn't a true ellipsoid height (the planner has no geoid model). Software that reads ellipsoidHeight instead of height will put the route at the wrong height." });
  if (plan.settings.terrainFollow) notes.push({ kind: "changed", text: "Terrain follow is baked in: each spot keeps the height worked out from the planner's ground data. The file doesn't follow the ground itself." });
  const shapes = plan.items.filter((it) => it.type !== "waypoints").length;
  if (shapes) notes.push({ kind: "lost", text: `${shapes} shape${shapes === 1 ? " (area, orbit, patrol or facade) was" : "s (areas, orbits, patrols or facades) were"} flattened into plain waypoints; their settings aren't in the file.` });
  const speeds = new Set(route.map((w) => w.speedMps));
  if (speeds.size > 1) notes.push({ kind: "lost", text: `The route uses ${speeds.size} different speeds; the file uses one (${numText(speedOf(route, plan), 1)} m/s) for every leg.` });
  notes.push({ kind: "lost", text: "The takeoff point, obstacle overrides and planner warnings aren't in the file." });
  notes.push({ kind: "lost", text: "No drone model is named in the file on purpose, so DJI apps may refuse to open it." });
  return notes;
}

/** A WPML KMZ (wpmz/template.kml + wpmz/waylines.wpml) for other software, plus what it couldn't hold. */
export async function exportWpmlKmz(plan: Plan, route: RouteWaypoint[], now = Date.now()): Promise<{ bytes: Uint8Array; report: LossNote[]; files: { template: string; waylines: string } }> {
  assertRouteHeightsComplete(plan, route); // same block as saving a flight file
  const files = buildWpml(plan, route, now);
  const zip = new JSZip();
  zip.file("wpmz/template.kml", files.template);
  zip.file("wpmz/waylines.wpml", files.waylines);
  const bytes = await zip.generateAsync({ type: "uint8array", compression: "DEFLATE" });
  return { bytes, report: wpmlLossReport(plan, route), files };
}
