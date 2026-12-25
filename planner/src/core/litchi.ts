// Litchi CSV: the waypoint file Litchi Mission Hub imports and exports. Litchi is a third-party flight app that flies
// waypoint missions on the Mavic Air 2 and Mini 2 today, so this is a fallback for the pilot while our own drone app is
// pre-alpha. Nothing here has been flown on the pilot's aircraft from this planner; the UI says so.
//
// Column layout and codes were checked against prinako/DJI-Mapper (MIT, packages/litchi_waypoint_engine at df62e80e)
// and the third-party Litchi Mission Utilities CSV reference. Two of DJI-Mapper's traps are avoided here:
//   - altitudemode: Litchi's 0 means "above takeoff" and 1 "above ground" (DJI-Mapper's enum names say the opposite).
//   - photo_timeinterval is in seconds, not milliseconds.
// Litchi's speed column is for the leg LEAVING a waypoint; ours (RouteWaypoint.speedMps) is for the leg ARRIVING, so
// every speed moves up one row. This file is our own code; nothing was copied.
import { bearingDeg, deg, distanceM, normDeg } from "./geo";
import { newItemId, numText, type ImportResult, type LossNote } from "./importCommon";
import type { Action, PathPoint, Plan, RouteWaypoint, WaypointsItem } from "./types";
import { APP_SPEED_CAP_MPS } from "./types";
import { assertRouteHeightsComplete } from "./missionFile";

/** Litchi allows at most this many actions per waypoint. */
export const LITCHI_MAX_ACTIONS = 15;
/** Often quoted as Litchi's waypoint limit, but not confirmed in Litchi's own documentation. */
export const LITCHI_WAYPOINT_LIMIT_UNCONFIRMED = 99;
/** Longest single "stay for" action. This is the DJI SDK's limit (32767 ms); assumed, not confirmed, for Litchi. */
export const LITCHI_MAX_STAY_MS = 32000;

export const LITCHI_LABEL = "For Litchi (third-party app). Not tested on your aircraft from this planner.";

/** Litchi action codes. */
export const LitchiAction = { none: -1, stay: 0, photo: 1, startRecord: 2, stopRecord: 3, rotate: 4, tilt: 5 } as const;

/**
 * The header we write: metre units and always 15 action pairs, the layout of Litchi Mission Hub's own exports as
 * commonly seen (DJI-Mapper writes only as many pairs as the busiest waypoint needs; Mission Hub reads both).
 */
export const LITCHI_HEADER: readonly string[] = [
  "latitude", "longitude", "altitude(m)", "heading(deg)", "curvesize(m)", "rotationdir", "gimbalmode", "gimbalpitchangle",
  ...Array.from({ length: LITCHI_MAX_ACTIONS }, (_, i) => [`actiontype${i + 1}`, `actionparam${i + 1}`]).flat(),
  "altitudemode", "speed(m/s)", "poi_latitude", "poi_longitude", "poi_altitude(m)", "poi_altitudemode",
  "photo_timeinterval", "photo_distinterval",
];

export interface LitchiExport {
  csv: string;
  header: string[];
  rows: string[][];
  /** Everything Litchi can't represent, what was converted, and what to set by hand in Mission Hub. */
  report: LossNote[];
}

/** The heading each row writes: the spot's own heading, else the direction of travel (toward the next spot). */
function rowHeadings(route: RouteWaypoint[]): number[] {
  return route.map((w, i) => {
    if (w.headingDeg !== null) return normDeg(w.headingDeg);
    if (i + 1 < route.length) return bearingDeg(w, route[i + 1]);
    if (i > 0) return bearingDeg(route[i - 1], w);
    return 0;
  });
}

const wholeDeg = (d: number) => {
  const r = Math.round(normDeg(d));
  return r === 360 ? 0 : r;
};

/** Our actions as Litchi (type, param) pairs, before the 15-action limit. */
function actionPairs(w: RouteWaypoint, heading: number): { pairs: [number, number][]; splitHover: boolean } {
  const pairs: [number, number][] = [];
  let splitHover = false;
  // Turn to the planned heading first, so photos face the right way whatever heading mode Mission Hub is set to.
  if (w.headingDeg !== null && w.actions.length) pairs.push([LitchiAction.rotate, wholeDeg(heading)]);
  for (const a of w.actions) {
    if (a.type === "photo") pairs.push([LitchiAction.photo, 0]);
    else if (a.type === "videoStart") pairs.push([LitchiAction.startRecord, 0]);
    else if (a.type === "videoStop") pairs.push([LitchiAction.stopRecord, 0]);
    else {
      let ms = Math.round(Math.max(0, a.seconds) * 1000);
      if (ms > LITCHI_MAX_STAY_MS) splitHover = true;
      do {
        const part = Math.min(ms, LITCHI_MAX_STAY_MS);
        pairs.push([LitchiAction.stay, part]);
        ms -= part;
      } while (ms > 0);
    }
  }
  return { pairs, splitHover };
}

/** Quotes a CSV field only when it needs it. */
const csvField = (s: string) => (/[",\r\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s);

/** Writes the computed route as a Litchi CSV (CRLF line ends, no trailing newline) and lists what was lost. */
export function exportLitchiCsv(plan: Plan, route: RouteWaypoint[]): LitchiExport {
  assertRouteHeightsComplete(plan, route); // same block as saving a flight file
  const header = [...LITCHI_HEADER];
  const headings = rowHeadings(route);
  const rows: string[][] = [];
  const tooManyActions: number[] = [];
  let splitHovers = 0, outOfRange = 0;
  route.forEach((w, i) => {
    const { pairs, splitHover } = actionPairs(w, headings[i]);
    if (splitHover) splitHovers++;
    if (pairs.length > LITCHI_MAX_ACTIONS) tooManyActions.push(w.index + 1);
    const slots = pairs.slice(0, LITCHI_MAX_ACTIONS);
    while (slots.length < LITCHI_MAX_ACTIONS) slots.push([LitchiAction.none, 0]);
    // Turn the short way round from the last row's heading.
    let rot = 0;
    if (i > 0) {
      const d = ((wholeDeg(headings[i]) - wholeDeg(headings[i - 1]) + 540) % 360) - 180;
      rot = d < 0 ? 1 : 0;
    }
    if (w.altM < -200 || w.altM > 500) outOfRange++;
    // Litchi's speed is for the leg leaving this row, which is our next spot's arriving speed. 0 = Litchi's cruise speed.
    const leaving = i + 1 < route.length ? Math.min(APP_SPEED_CAP_MPS, route[i + 1].speedMps) : 0;
    rows.push([
      numText(w.lat, 7), numText(w.lon, 7), numText(w.altM, 1), String(wholeDeg(headings[i])), "0", String(rot),
      "2", String(Math.round(Math.min(0, Math.max(-90, w.gimbalPitchDeg)))),
      ...slots.flatMap(([t, p]) => [String(t), String(p)]),
      "0", numText(leaving, 1), "0", "0", "0", "0", "-1", "-1",
    ]);
  });
  const csv = [header, ...rows].map((r) => r.map(csvField).join(",")).join("\r\n");
  return { csv, header, rows, report: litchiLossReport(plan, route, { tooManyActions, splitHovers, outOfRange }) };
}

function litchiLossReport(plan: Plan, route: RouteWaypoint[], x: { tooManyActions: number[]; splitHovers: number; outOfRange: number }): LossNote[] {
  const r: LossNote[] = [];
  if (!route.length) { r.push({ kind: "lost", text: "The route is empty, so the file has no waypoints." }); return r; }
  r.push({ kind: "check", text: LITCHI_LABEL });
  r.push({ kind: "changed", text: "Heights are written above the takeoff point (altitudemode 0). Launch from the planned takeoff spot: launching anywhere else shifts every height by the difference in ground height." });
  const groundKnown = route.every((w) => w.groundM !== null && w.heightRef !== "launch");
  if (plan.settings.terrainFollow && groundKnown) r.push({ kind: "changed", text: "Terrain follow is baked in: each waypoint keeps the height the planner worked out from its ground data. Litchi won't follow the ground between waypoints, and its own \"above ground\" option should stay off." });
  if (route[0]?.added === "climb") r.push({ kind: "changed", text: "The safe start climb is waypoint 1, straight above the takeoff. Litchi flies to it like any waypoint; check that it climbs before moving." });
  const terrainSpots = route.filter((w) => w.added === "terrain").length;
  if (terrainSpots) r.push({ kind: "changed", text: `${terrainSpots} plain spot${terrainSpots === 1 ? "" : "s"} the planner added inside legs to follow the ground ${terrainSpots === 1 ? "is" : "are"} written as ordinary waypoints.` });
  if (route.length > LITCHI_WAYPOINT_LIMIT_UNCONFIRMED) r.push({ kind: "check", text: `${route.length} waypoints. Litchi is often said to allow at most ${LITCHI_WAYPOINT_LIMIT_UNCONFIRMED} per mission (unconfirmed); if Mission Hub refuses the file, split the mission.` });
  if (x.tooManyActions.length) r.push({ kind: "lost", text: `Waypoint${x.tooManyActions.length === 1 ? "" : "s"} ${listShort(x.tooManyActions)} had more than ${LITCHI_MAX_ACTIONS} actions; the extra actions were dropped.` });
  if (x.splitHovers) r.push({ kind: "changed", text: `${x.splitHovers} hover${x.splitHovers === 1 ? " was" : "s were"} longer than ${LITCHI_MAX_STAY_MS / 1000} s and ${x.splitHovers === 1 ? "was" : "were"} split into several "stay for" actions (the ${LITCHI_MAX_STAY_MS / 1000} s limit is the DJI SDK's, assumed for Litchi).` });
  if (route.some((w) => w.headingDeg !== null && w.actions.length)) r.push({ kind: "changed", text: "Where a waypoint has a set heading and actions, a \"rotate aircraft\" action was added first, so photos face the planned way in any heading mode." });
  const shapes = plan.items.filter((it) => it.type !== "waypoints");
  if (shapes.length) r.push({ kind: "lost", text: `${shapes.length} shape${shapes.length === 1 ? "" : "s"} (${[...new Set(shapes.map((s) => s.type === "grid" ? "area grid" : s.type))].join(", ")}) ${shapes.length === 1 ? "was" : "were"} flattened into plain waypoints. Laps, overlap and other shape settings aren't in the file; re-importing gives a plain waypoint path.` });
  r.push({ kind: "changed", text: "Speeds moved up one row: Litchi's speed is for the leg leaving a waypoint, the planner's for the leg arriving. The leg from takeoff to waypoint 1 uses Litchi's cruise speed; the last row's 0 means the same." });
  r.push({ kind: "changed", text: "Rounded: positions to 7 decimals (about 1 cm), heights and speeds to 0.1, headings and gimbal angles to whole degrees." });
  if (x.outOfRange) r.push({ kind: "lost", text: `${x.outOfRange} height${x.outOfRange === 1 ? " is" : "s are"} outside Litchi's -200 to 500 m range; Litchi may refuse or limit ${x.outOfRange === 1 ? "it" : "them"}.` });
  r.push({ kind: "check", text: "In Mission Hub set Heading Mode to Custom, Path Mode to Straight Lines, and the cruise and max speeds. These are mission settings the CSV can't carry." });
  r.push({ kind: "check", text: `Finish action: the plan says "${plan.settings.finishAction === "returnHome" ? "return home" : "hover"}". Set it in Mission Hub; the CSV can't carry it.` });
  r.push({ kind: "lost", text: "Obstacle overrides, airspace checks and the planner's warnings aren't in the file. Litchi doesn't know about them." });
  return r;
}

function listShort(ns: number[]): string {
  return ns.length > 8 ? `${ns.slice(0, 8).join(", ")} and ${ns.length - 8} more` : ns.join(", ");
}

// ---------------------------------------------------------------------------------------------------------------
// Import
// ---------------------------------------------------------------------------------------------------------------

/** Most rows a CSV import reads. */
export const CSV_MAX_ROWS = 5000;
const FT = 0.3048;
const DEFAULT_AGL = 50;

/** Splits CSV text into rows of fields (quotes, doubled quotes, CRLF/LF, a BOM and blank lines handled). */
export function parseCsv(textIn: string, delimiter = ","): string[][] {
  const src = textIn.replace(/^\uFEFF/, "");
  const rows: string[][] = [];
  let row: string[] = [];
  let field = "";
  let quoted = false;
  for (let i = 0; i < src.length; i++) {
    const c = src[i];
    if (quoted) {
      if (c === '"') {
        if (src[i + 1] === '"') { field += '"'; i++; } else quoted = false;
      } else field += c;
      continue;
    }
    if (c === '"' && field === "") quoted = true;
    else if (c === delimiter) { row.push(field); field = ""; }
    else if (c === "\n" || c === "\r") {
      if (c === "\r" && src[i + 1] === "\n") i++;
      row.push(field); field = "";
      if (row.some((f) => f.trim() !== "")) rows.push(row);
      row = [];
    } else field += c;
  }
  row.push(field);
  if (row.some((f) => f.trim() !== "")) rows.push(row);
  return rows;
}

interface Col { key: string; feet: boolean }
const ALIASES: Record<string, string> = {
  lat: "latitude", latitude: "latitude",
  lon: "longitude", lng: "longitude", long: "longitude", longitude: "longitude",
  alt: "altitude", altitude: "altitude", height: "altitude",
  heading: "heading", yaw: "heading",
  curvesize: "curvesize", rotationdir: "rotationdir", gimbalmode: "gimbalmode",
  gimbalpitchangle: "gimbalpitch", gimbalpitch: "gimbalpitch", pitch: "gimbalpitch", gimbal: "gimbalpitch",
  altitudemode: "altitudemode", speed: "speed",
  poi_latitude: "poi_latitude", poi_longitude: "poi_longitude", poi_altitude: "poi_altitude", poi_altitudemode: "poi_altitudemode",
  photo_timeinterval: "photo_timeinterval", photo_distinterval: "photo_distinterval",
};

function readHeader(cells: string[]): Col[] {
  return cells.map((c) => {
    const m = c.trim().toLowerCase().replace(/\s+/g, "").match(/^([a-z_0-9]+)(?:\(([^)]*)\))?$/);
    if (!m) return { key: "", feet: false };
    const base = m[1];
    const action = base.match(/^action(type|param)(\d+)$/);
    return { key: action ? `action${action[1]}${action[2]}` : ALIASES[base] ?? "", feet: m[2] === "ft" };
  });
}

/** True when CSV text looks like a Litchi (or plain lat/lon) waypoint file. */
export function looksLikeLitchiCsv(textIn: string): boolean {
  const first = textIn.replace(/^\uFEFF/, "").split(/\r?\n/, 1)[0] ?? "";
  const keys = new Set(readHeader(first.split(/[,;]/)).map((c) => c.key));
  return keys.has("latitude") && keys.has("longitude");
}

/**
 * Reads a Litchi CSV into one waypoint path, with per-spot heights, headings, gimbal angles and actions, and
 * plain-English notes about everything that was dropped or assumed.
 */
export function importLitchiCsv(textIn: string, name = "Litchi mission"): ImportResult {
  const firstLine = textIn.replace(/^\uFEFF/, "").split(/\r?\n/, 1)[0] ?? "";
  const delimiter = !firstLine.includes(",") && firstLine.includes(";") ? ";" : ",";
  const rows = parseCsv(textIn, delimiter);
  if (!rows.length) throw new Error("This CSV file is empty.");
  const cols = readHeader(rows[0]);
  const at = (key: string) => cols.findIndex((c) => c.key === key);
  const iLat = at("latitude"), iLon = at("longitude");
  if (iLat < 0 || iLon < 0) throw new Error("This CSV file has no latitude and longitude columns, so it isn't a Litchi waypoint file.");
  if (rows.length - 1 > CSV_MAX_ROWS) throw new Error(`This CSV file has ${rows.length - 1} rows, more than the ${CSV_MAX_ROWS} the planner will read.`);

  const iAlt = at("altitude"), iHead = at("heading"), iGm = at("gimbalmode"), iPitch = at("gimbalpitch"), iMode = at("altitudemode");
  const iSpeed = at("speed"), iCurve = at("curvesize"), iPoiLat = at("poi_latitude"), iPoiLon = at("poi_longitude");
  const iPoiAlt = at("poi_altitude"), iPoiMode = at("poi_altitudemode"), iTime = at("photo_timeinterval"), iDist = at("photo_distinterval");
  const actionCols: { t: number; p: number }[] = [];
  for (let k = 1; k <= 50; k++) {
    const t = at(`actiontype${k}`), p = at(`actionparam${k}`);
    if (t >= 0) actionCols.push({ t, p });
  }
  const metres = (row: string[], i: number) => {
    if (i < 0) return null;
    const v = Number((row[i] ?? "").trim());
    if ((row[i] ?? "").trim() === "" || !Number.isFinite(v)) return null;
    return cols[i].feet ? v * FT : v;
  };

  const points: PathPoint[] = [];
  const modes = new Set<number>();
  const speeds: number[] = [];
  /** Each kept row's speed column: Litchi's speed for the leg LEAVING that row (null = Litchi's cruise speed). */
  const leaving: (number | null)[] = [];
  let bad = 0, noAlt = 0, clamped = 0, curves = 0, intervals = 0, unknownActions = 0, extraTurns = 0, extraTilts = 0;
  let noGimbal = 0, poiGimbal = 0, poiGimbalUnknown = 0, poiOnly = 0, pitchClamped = 0, headingsSeen = 0;
  const unknownCodes = new Set<number>();
  let anyRotate = false;

  for (const row of rows.slice(1)) {
    const lat = metres(row, iLat), lon = metres(row, iLon);
    // metres() never converts lat/lon: those columns never say (ft).
    if (lat === null || lon === null || Math.abs(lat) > 90 || Math.abs(lon) > 180) { bad++; continue; }
    const mode = metres(row, iMode) === 1 ? 1 : 0;
    modes.add(mode);
    let alt = metres(row, iAlt);
    if (alt === null) { noAlt++; alt = DEFAULT_AGL; }
    if (alt < 1 || alt > 1000) { clamped++; alt = Math.min(1000, Math.max(1, alt)); }
    const pp: PathPoint = { lat, lon, aglM: Math.round(alt * 100) / 100 };

    const h = metres(row, iHead);
    if (h !== null) { pp.headingDeg = Math.round(normDeg(h) * 10) / 10; if (h !== 0) headingsSeen++; }

    const gm = iGm >= 0 ? metres(row, iGm) : iPitch >= 0 ? 2 : 0;
    const pitch = metres(row, iPitch);
    const poiLat = metres(row, iPoiLat), poiLon = metres(row, iPoiLon);
    const hasPoi = poiLat !== null && poiLon !== null && (poiLat !== 0 || poiLon !== 0) && Math.abs(poiLat) <= 90 && Math.abs(poiLon) <= 180;
    const setPitch = (v: number) => {
      if (v > 0 || v < -90) pitchClamped++;
      pp.gimbalPitchDeg = Math.round(Math.min(0, Math.max(-90, v)) * 10) / 10;
    };
    if (gm === 2 && pitch !== null) setPitch(pitch);
    else if (gm === 1 && hasPoi) {
      // Aim at the point of interest. Only exact when both heights use the same reference.
      const poiAlt = metres(row, iPoiAlt) ?? 0;
      const poiMode = metres(row, iPoiMode) === 1 ? 1 : 0;
      if (poiMode === mode) {
        const d = distanceM({ lat, lon }, { lat: poiLat as number, lon: poiLon as number });
        setPitch(d < 0.01 ? -90 : -deg(Math.atan2(alt - poiAlt, d)));
        poiGimbal++;
      } else poiGimbalUnknown++;
    } else if (gm === 0 || gm === null) noGimbal++;
    if (hasPoi && gm !== 1) poiOnly++;

    const actions: Action[] = [];
    let turned = false, tilted = false;
    for (const ac of actionCols) {
      const t = Number((row[ac.t] ?? "").trim());
      const p = ac.p >= 0 ? Number((row[ac.p] ?? "").trim()) : 0;
      const param = Number.isFinite(p) ? p : 0;
      if (!Number.isFinite(t) || t === LitchiAction.none || (row[ac.t] ?? "").trim() === "") continue;
      switch (t) {
        case LitchiAction.stay: actions.push({ type: "hover", seconds: Math.round(Math.min(600, Math.max(0, param / 1000)) * 10) / 10 }); break;
        case LitchiAction.photo: actions.push({ type: "photo" }); break;
        case LitchiAction.startRecord: actions.push({ type: "videoStart" }); break;
        case LitchiAction.stopRecord: actions.push({ type: "videoStop" }); break;
        case LitchiAction.rotate:
          anyRotate = true;
          if (!turned) { pp.headingDeg = Math.round(normDeg(param) * 10) / 10; turned = true; } else extraTurns++;
          break;
        case LitchiAction.tilt:
          if (!tilted) { setPitch(param); tilted = true; } else extraTilts++;
          break;
        default: unknownActions++; unknownCodes.add(t);
      }
    }
    if (actions.length) pp.actions = actions;

    const sp = metres(row, iSpeed);
    if (sp !== null && sp > 0) speeds.push(sp);
    leaving.push(sp !== null && sp > 0 ? sp : null);
    if ((metres(row, iCurve) ?? 0) > 0) curves++;
    if ((metres(row, iTime) ?? -1) > 0 || (metres(row, iDist) ?? -1) > 0) intervals++;
    points.push(pp);
  }

  const notes: string[] = [];
  if (!points.length) {
    notes.push("No usable waypoints were found in this CSV file.");
    if (bad) notes.push(`${bad} row${bad === 1 ? " was" : "s were"} skipped because the position couldn't be read.`);
    return { items: [], notes };
  }

  // A file whose headings are all 0 and has no turn actions most likely never set a heading: face the way of travel.
  if (!headingsSeen && !anyRotate) for (const p of points) delete p.headingDeg;

  const common = (vals: number[], def: number) => {
    const counts = new Map<number, number>();
    for (const v of vals) counts.set(v, (counts.get(v) ?? 0) + 1);
    let best = def, bestN = 0;
    for (const [v, n] of counts) if (n > bestN) { best = v; bestN = n; }
    return best;
  };
  const itemAgl = common(points.map((p) => p.aglM as number), DEFAULT_AGL);
  const itemPitch = common(points.filter((p) => p.gimbalPitchDeg !== undefined).map((p) => p.gimbalPitchDeg as number), -90);
  for (const p of points) {
    if (p.aglM === itemAgl) delete p.aglM;
    if (p.gimbalPitchDeg === itemPitch) delete p.gimbalPitchDeg;
  }
  const speedIn = speeds.length ? common(speeds, APP_SPEED_CAP_MPS) : APP_SPEED_CAP_MPS;
  const cap = (v: number) => Math.round(Math.min(APP_SPEED_CAP_MPS, Math.max(0.1, v)) * 10) / 10;
  const itemSpeed = cap(speedIn);
  // Litchi's row i speed is for the leg leaving row i, which is the leg ARRIVING at our point i + 1.
  const capped = speeds.some((v) => v > APP_SPEED_CAP_MPS);
  for (let i = 0; i + 1 < points.length; i++) {
    const v = leaving[i];
    if (v === null) continue;
    const c = cap(v);
    if (c !== itemSpeed) points[i + 1].speedMps = c;
  }
  const item: WaypointsItem = {
    id: newItemId("litchi"), type: "waypoints", name, aglM: itemAgl, speedMps: itemSpeed, gimbalPitchDeg: itemPitch, points,
  };

  notes.push("Litchi CSV: imported as one plain waypoint path.");
  let heightRef: ImportResult["heightRef"];
  if (modes.size > 1) {
    heightRef = "mixed";
    notes.push("Some heights in the file are above the takeoff point (altitudemode 0) and some above the ground (1). All were imported as heights above ground; check them, because they won't all fly as they did in Litchi.");
  } else if (modes.has(1)) {
    heightRef = "aboveGround";
    notes.push("Heights in the file are above the ground (altitudemode 1). They were imported as heights above ground; keep terrain follow on so the planner fits them to the ground under each spot.");
  } else {
    heightRef = "aboveTakeoff";
    notes.push("Heights in the file are above the takeoff point (altitudemode 0). They were imported as heights above ground: with terrain follow off they fly exactly as in Litchi; with terrain follow on the planner fits them to the ground under each spot, which differs on sloping ground.");
  }
  if (iMode < 0) notes.push("The file has no altitudemode column, so heights were taken as above the takeoff point (Litchi's default).");
  if (noAlt) notes.push(`${noAlt} row${noAlt === 1 ? " has" : "s have"} no height; ${DEFAULT_AGL} m was used.`);
  if (clamped) notes.push(`${clamped} height${clamped === 1 ? " was" : "s were"} outside 1 to 1000 m and ${clamped === 1 ? "was" : "were"} limited to that range (the planner can't store heights at or below the takeoff).`);
  if (headingsSeen || anyRotate) notes.push("Litchi only uses the heading column in its Custom heading mode, which the CSV doesn't record. Headings were imported as set; clear them (face the direction of travel) if the mission flew with Auto heading.");
  if (extraTurns) notes.push(`${extraTurns} extra "rotate aircraft" action${extraTurns === 1 ? " was" : "s were"} dropped (a spot here has one heading). Panorama-style turns need one spot per direction.`);
  if (extraTilts) notes.push(`${extraTilts} extra "tilt camera" action${extraTilts === 1 ? " was" : "s were"} dropped (a spot here has one gimbal angle).`);
  if (noGimbal) notes.push(`${noGimbal} waypoint${noGimbal === 1 ? "" : "s"} didn't control the gimbal in Litchi; ${noGimbal === 1 ? "it uses" : "they use"} the path's gimbal angle (${itemPitch}°).`);
  if (poiGimbal) notes.push(`${poiGimbal} waypoint${poiGimbal === 1 ? "" : "s"} aimed the gimbal at a point of interest; a fixed angle toward it was worked out for each.`);
  if (poiGimbalUnknown) notes.push(`${poiGimbalUnknown} waypoint${poiGimbalUnknown === 1 ? "" : "s"} aimed at a point of interest whose height uses a different reference; the angle couldn't be worked out, so the path's gimbal angle is used.`);
  if (poiOnly) notes.push("Points of interest in the file weren't imported (the planner has no point-of-interest heading for paths); only fixed headings and angles came through.");
  if (pitchClamped) notes.push("Gimbal angles above level were limited to level (the planner's range is level to straight down).");
  if (unknownActions) notes.push(`${unknownActions} action${unknownActions === 1 ? "" : "s"} with codes this planner doesn't know (${[...unknownCodes].join(", ")}) ${unknownActions === 1 ? "was" : "were"} dropped.`);
  if (curves) notes.push(`${curves} waypoint${curves === 1 ? " had a curve" : "s had curves"}; the DroneSurvey app stops at every spot.`);
  if (intervals) notes.push(`${intervals} waypoint${intervals === 1 ? "" : "s"} took photos on a timer or by distance; that was dropped. Add photo spots instead.`);
  if (new Set(speeds).size > 1) notes.push("The file set different speeds for different legs. They were kept, moved down one spot: Litchi's speed is for the leg leaving a waypoint, the planner's for the leg arriving.");
  if (capped) notes.push(`Speeds above the DroneSurvey app's ${APP_SPEED_CAP_MPS} m/s limit were lowered to ${APP_SPEED_CAP_MPS} m/s.`);
  if (leaving.length && leaving[leaving.length - 1] !== null) notes.push("The last row's speed (for a leg after the last waypoint) has no leg here and was dropped.");
  if (bad) notes.push(`${bad} row${bad === 1 ? " was" : "s were"} skipped because the position couldn't be read.`);
  notes.push("Litchi's mission settings (heading mode, path mode, finish action, cruise speed) aren't in a CSV and weren't imported.");
  return { items: [item], notes, heightRef };
}
