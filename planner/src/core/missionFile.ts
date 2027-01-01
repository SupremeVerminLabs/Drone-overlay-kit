// Reading and writing .dsmission files (docs/MISSION_FORMAT.md), plus the starting plan and starting shapes.
import type {
  Action, DroneKind, Estimate, FacadeItem, GridItem, LatLon, MissionSettings, OrbitItem, PathPoint, PatrolItem, Plan, PlanItem,
  PlanExtras, Poi, ReviewBoundary, RouteWaypoint, SurfaceSourceInfo, WaypointsItem,
} from "./types";
import { parseBoundary } from "./boundary";
import { DEFAULT_SAFE_START_M, parseSafeStart } from "./safeStart";
import { APP_MAX_WAYPOINTS, APP_SPEED_CAP_MPS, MISSION_FORMAT, MISSION_VERSION } from "./types";
import { normDeg } from "./geo";
import { destination, fromLocal } from "./geo";
import { cameraSpec, isDroneKind } from "./camera";
import { PATROL_MAX_LAPS } from "./generate";
import {
  circleFacadeEnds, EXTRA_ITEM_FIELDS, isNewShapeType, NEW_SHAPE_DEFAULTS, newShapeItem, parseNewShape, parsePointPoi, parsePois,
  parseRouteTags, parseShapeExtras, writePois, writeRouteTags,
} from "./shapeFile";
import { parseZones, writeZones } from "./zones";
import { parseTrees, writeTrees } from "./trees";
import { parseMeasured } from "./measured";
import { MAX_PART_S, MIN_PART_S, partsOfRoute } from "./split";
import { parsePowerLinePlans, type PowerLineFileEntry } from "./powerLines";

export const DEFAULT_ELEVATION_SOURCE = "AWS Terrain Tiles (USGS 3DEP in the US)";

/** Settings a file gets when it leaves one out. */
export function defaultSettings(): MissionSettings {
  return { speedMps: 3, terrainFollow: true, elevationSource: "", finishAction: "hover", maxLegM: 95, ignoredObstacles: [], obstacleBufferM: 30, obstacleClearanceM: 15, safeStartM: DEFAULT_SAFE_START_M };
}

/** A fresh, empty plan. */
export function defaultPlan(): Plan {
  return {
    name: "New mission",
    drone: "MAVIC_AIR_2",
    takeoff: null,
    settings: { ...defaultSettings(), elevationSource: DEFAULT_ELEVATION_SOURCE },
    items: [],
  };
}

// ---------- new shapes ----------

let idCounter = 0;
function newId(type: string): string {
  idCounter++;
  return `${type}-${idCounter}-${Math.random().toString(36).slice(2, 7)}`;
}

const TYPE_NAMES: Record<PlanItem["type"], string> = {
  waypoints: "Path", grid: "Area grid", orbit: "Orbit", patrol: "Patrol", facade: "Facade", corridor: "Corridor", panorama: "Panorama", inspection: "Inspection",
};

/** Default numbers for each shape (also used to fill gaps in older files). */
const DEFAULTS = {
  waypoints: { aglM: 50, speedMps: 3, gimbalPitchDeg: -90 },
  grid: { aglM: 60, speedMps: 3, gimbalPitchDeg: -90, frontOverlapPct: 75, sideOverlapPct: 65, angleDeg: 0, marginM: 5, crosshatch: false, treeDensityPct: 0, photoWidthPx: 4000 },
  orbit: { aglM: 40, speedMps: 3, gimbalPitchDeg: -90, radiusM: 30, points: 12, clockwise: true, targetHeightM: 0, startAngleDeg: 0, autoGimbal: true },
  patrol: { aglM: 40, speedMps: 3, gimbalPitchDeg: -30, closed: true, laps: 1, photoEveryM: 0, video: true },
  facade: { aglM: 5, speedMps: 3, gimbalPitchDeg: 0, distanceM: 15, minAglM: 5, maxAglM: 30, frontOverlapPct: 70, sideOverlapPct: 60 },
  ...NEW_SHAPE_DEFAULTS,
} as const;

/** A sensible starting shape of the given type, placed around `at`. */
export function newItem(type: PlanItem["type"], at: LatLon, drone: DroneKind): PlanItem {
  const id = newId(type);
  const name = `${TYPE_NAMES[type]} ${idCounter}`;
  switch (type) {
    case "waypoints":
      return { id, name, type, ...DEFAULTS.waypoints, points: [{ lat: at.lat, lon: at.lon }, destination(at, 90, 50)] };
    case "grid": {
      const h = 50; // 100 m square centred on `at`
      const polygon = [{ x: -h, y: -h }, { x: h, y: -h }, { x: h, y: h }, { x: -h, y: h }].map((q) => fromLocal(at, q));
      return { id, name, type, ...DEFAULTS.grid, photoWidthPx: cameraSpec(drone).defaultPhotoWidthPx, polygon };
    }
    case "orbit":
      return { id, name, type, ...DEFAULTS.orbit, center: { lat: at.lat, lon: at.lon } };
    case "patrol": {
      const h = 40; // 80 m square loop centred on `at`
      const path = [{ x: -h, y: -h }, { x: h, y: -h }, { x: h, y: h }, { x: -h, y: h }].map((q) => fromLocal(at, q));
      return { id, name, type, ...DEFAULTS.patrol, path };
    }
    case "facade":
      // 40 m wall running west to east through `at`; the drone stands on its north side.
      return { id, name, type, ...DEFAULTS.facade, start: destination(at, 270, 20), end: destination(at, 90, 20) };
    case "corridor":
    case "panorama":
    case "inspection":
      return newShapeItem(type, id, name, at);
  }
}

// ---------- writing ----------

const r7 = (v: number) => Math.round(v * 1e7) / 1e7;
const r2 = (v: number) => Math.round(v * 100) / 100;

/** Rounds lat/lon to 7 decimals and every other number to 2, all the way down. */
function roundDeep<T>(v: T, key = ""): T {
  if (typeof v === "number") return ((key === "lat" || key === "lon" ? r7(v) : r2(v)) as unknown) as T;
  if (Array.isArray(v)) return (v.map((x) => roundDeep(x)) as unknown) as T;
  if (v && typeof v === "object") {
    const o: Record<string, unknown> = {};
    for (const [k, x] of Object.entries(v as Record<string, unknown>)) if (x !== undefined) o[k] = roundDeep(x, k);
    return o as T;
  }
  return v;
}

export interface MissionFileJson {
  format: string;
  version: number;
  name: string;
  createdBy: string;
  createdAt: string;
  drone: DroneKind;
  takeoff: { lat: number; lon: number; groundM: number | null };
  settings: MissionSettings;
  estimate: { distanceM: number; flightTimeS: number; photos: number; batteries: number };
  route: RouteWaypoint[];
  plan: { items: PlanItem[] };
  pois?: Poi[];
}

/**
 * Terrain follow was asked for, but the ground heights it needs are missing. The planner never quietly saves such a
 * route as heights above the takeoff: the pilot either waits for the ground heights or chooses "Plan heights relative
 * to launch instead" (terrain follow off), which recomputes the whole route.
 */
export class HeightsIncompleteError extends Error {
  constructor(readonly missingTakeoff: boolean, readonly missingSpots: number[]) {
    super(heightsIncompleteText(missingTakeoff, missingSpots));
    this.name = "HeightsIncompleteError";
  }
}

/** Spots counted from 1, at most 8 listed: "spots 2, 5 and 9", "spots 1-8 and 12 more". */
export function spotList(indexes: number[], max = 8): string {
  const shown = indexes.slice(0, max).map((i) => String(i + 1));
  const more = indexes.length - shown.length;
  if (more > 0) return `spots ${shown.join(", ")} and ${more} more`;
  if (shown.length === 1) return `spot ${shown[0]}`;
  return `spots ${shown.slice(0, -1).join(", ")} and ${shown[shown.length - 1]}`;
}

export function heightsIncompleteText(missingTakeoff: boolean, missingSpots: number[]): string {
  const parts: string[] = [];
  if (missingTakeoff) parts.push("the takeoff point");
  if (missingSpots.length) parts.push(spotList(missingSpots));
  return `Terrain follow is on, but the ground height is missing at ${parts.join(" and ") || "some spots"}. `
    + "The file can't be saved until the ground heights load, or until you choose to plan heights relative to launch instead.";
}

/** Throws HeightsIncompleteError when terrain follow is on but the route's heights couldn't all be set against the ground. */
export function assertHeightsComplete(plan: Plan, route: RouteWaypoint[], takeoffGroundM: number | null): void {
  if (!plan.settings.terrainFollow) return;
  const missing = route.filter((w) => w.groundM == null || w.heightRef === "launch").map((w) => w.index);
  if (takeoffGroundM == null || missing.length) throw new HeightsIncompleteError(takeoffGroundM == null, route.filter((w) => w.groundM == null).map((w) => w.index));
}

/** Why a mission with too many spots can't be saved: the drone app refuses the whole file. */
export function tooManySpotsText(n: number): string {
  return `This mission has ${n.toLocaleString("en-US")} spots, but the drone app opens at most ${APP_MAX_WAYPOINTS.toLocaleString("en-US")}, so it would refuse the whole file. `
    + "Make the area smaller, fly higher, lower the overlap or tree density, or split it into several missions.";
}

/** For exporters with no takeoff ground: throws when terrain follow is on and any spot's ground height is missing. */
export function assertRouteHeightsComplete(plan: Plan, route: RouteWaypoint[]): void {
  assertSurfaceRoute(plan, route);
  if (!plan.settings.terrainFollow) return;
  const missing = route.filter((w) => w.groundM == null || w.heightRef === "launch").map((w) => w.index);
  if (missing.length) throw new HeightsIncompleteError(false, missing);
}

const r1m = (b: ReviewBoundary) => ({ center: { lat: r7(b.center.lat), lon: r7(b.center.lon) }, radiusM: r2(b.radiusM) });

/**
 * The mission file as a JSON object, per docs/MISSION_FORMAT.md.
 * takeoffGroundM is the ground height at the takeoff point, or null when unknown.
 * Throws HeightsIncompleteError when terrain follow is on but any ground height is missing (never a silent switch to
 * heights above the takeoff). Fields an opened file had that the planner doesn't use (plan.extras) are written back.
 */
export function buildMissionFile(
  plan: Plan, route: RouteWaypoint[], est: Estimate, appVersion: string, nowIso: string, takeoffGroundM: number | null,
  poiGround?: (p: LatLon) => number | null,
  surface?: SurfaceSaveInfo | null,
  /** Power line crossings for the file's top-level powerLines (core/powerLines.ts powerLinesForFile). */
  powerLines?: PowerLineFileEntry[],
): MissionFileJson {
  if (!plan.takeoff) throw new Error("Set a takeoff point before saving: every height in the file is measured from it.");
  if (route.length > APP_MAX_WAYPOINTS) throw new Error(tooManySpotsText(route.length));
  const tg: number | null = takeoffGroundM;
  assertHeightsComplete(plan, route, tg);
  assertSurfaceComplete(plan, route, tg, surface);
  const s = plan.settings;
  const settings: MissionSettings = {
    ...((plan.extras?.settings ?? {}) as object),
    speedMps: r2(s.speedMps),
    terrainFollow: s.terrainFollow,
    elevationSource: s.elevationSource,
    finishAction: s.finishAction,
    maxLegM: r2(s.maxLegM),
    ignoredObstacles: [...(s.ignoredObstacles ?? [])],
    obstacleBufferM: s.obstacleBufferM ?? 30,
    obstacleClearanceM: s.obstacleClearanceM ?? 15,
  };
  if (s.terrainSpots !== undefined) settings.terrainSpots = s.terrainSpots;
  if (s.terrainSpotToleranceM !== undefined) settings.terrainSpotToleranceM = r2(s.terrainSpotToleranceM);
  if (s.reviewBoundary) settings.reviewBoundary = r1m(s.reviewBoundary);
  if (s.obstacleOverrideNotes && Object.keys(s.obstacleOverrideNotes).length) settings.obstacleOverrideNotes = { ...s.obstacleOverrideNotes };
  if (s.overrideReasons && Object.keys(s.overrideReasons).length) settings.overrideReasons = { ...s.overrideReasons };
  if (s.safeStartM !== undefined) settings.safeStartM = s.safeStartM === null ? null : r2(s.safeStartM);
  Object.assign(settings, surfaceFileSettings(s, surface));
  if (s.powerLinePlans && Object.keys(s.powerLinePlans).length) settings.powerLinePlans = JSON.parse(JSON.stringify(s.powerLinePlans));
  if (s.powerLineUnderMarginM !== undefined) settings.powerLineUnderMarginM = r2(s.powerLineUnderMarginM);
  if (s.powerLineUnderFloorM !== undefined) settings.powerLineUnderFloorM = r2(s.powerLineUnderFloorM);
  if (s.powerLineLidarMeasured) settings.powerLineLidarMeasured = true;
  if (s.batterySplit) settings.batterySplit = { flightTimeS: s.batterySplit.flightTimeS == null ? null : Math.round(s.batterySplit.flightTimeS), climbEachPart: s.batterySplit.climbEachPart };
  const known = {
    format: MISSION_FORMAT,
    version: MISSION_VERSION,
    name: plan.name,
    createdBy: `DroneSurvey Planner ${appVersion}`,
    createdAt: nowIso,
    drone: plan.drone,
    takeoff: { lat: r7(plan.takeoff.lat), lon: r7(plan.takeoff.lon), groundM: tg == null ? null : r2(tg) },
    settings,
    estimate: {
      distanceM: Math.round(est.distanceM),
      flightTimeS: Math.round(est.flightTimeS),
      photos: est.photos,
      batteries: est.batteries,
    },
    route: route.map((w, i) => ({
      index: i,
      lat: r7(w.lat),
      lon: r7(w.lon),
      altM: r2(w.altM),
      aglM: r2(w.aglM),
      groundM: w.groundM == null ? null : r2(w.groundM),
      speedMps: r2(w.speedMps),
      headingDeg: w.headingDeg == null ? null : r2(w.headingDeg),
      gimbalPitchDeg: r2(w.gimbalPitchDeg),
      actions: roundDeep(w.actions),
      item: w.item,
      ...surfaceSpotFields(w, s),
      ...writeRouteTags(w),
      ...(w.part !== undefined ? { part: w.part } : {}),
      ...(w.stop ? { stop: true } : {}),
    })),
    plan: { ...((plan.extras?.plan ?? {}) as object), items: roundDeep(plan.items) },
    ...(plan.pois?.length ? { pois: writePois(plan.pois, poiGround) } : {}),
  };
  // Split by battery and the pilot's zones (docs/MISSION_FORMAT.md additions): written only when there are any.
  const parts = partsOfRoute(route, plan.takeoff, plan.drone, s.speedMps);
  if (!parts) for (const w of known.route) delete (w as { part?: number }).part;
  const additions: { parts?: object[]; zones?: object[]; powerLines?: object[]; trees?: object[]; measured?: object[] } = {};
  if (parts) additions.parts = parts;
  if (powerLines?.length) additions.powerLines = powerLines;
  if (plan.zones?.length) additions.zones = writeZones(plan.zones);
  if (plan.trees?.length) additions.trees = writeTrees(plan.trees);
  if (plan.measured?.length) additions.measured = plan.measured;
  // Unknown top-level fields first, so a known field always wins.
  return { ...((plan.extras?.top ?? {}) as object), ...known, ...additions } as MissionFileJson;
}

/** The file's text: 2-space indented JSON. */
export function serializeMission(obj: MissionFileJson | object): string {
  return JSON.stringify(obj, null, 2);
}

// ---------- reading ----------

type Obj = Record<string, unknown>;
const isObj = (v: unknown): v is Obj => !!v && typeof v === "object" && !Array.isArray(v);
const num = (v: unknown, d: number): number => (typeof v === "number" && Number.isFinite(v) ? v : d);
const bool = (v: unknown, d: boolean): boolean => (typeof v === "boolean" ? v : d);
const str = (v: unknown, d: string): string => (typeof v === "string" ? v : d);
const isLatLon = (v: unknown): v is LatLon =>
  isObj(v) && typeof v.lat === "number" && typeof v.lon === "number" && Number.isFinite(v.lat) && Number.isFinite(v.lon)
  && Math.abs(v.lat) <= 90 && Math.abs(v.lon) <= 180;
const ll = (v: LatLon): LatLon => ({ lat: v.lat, lon: v.lon });

function parseActions(v: unknown): Action[] {
  if (!Array.isArray(v)) return [];
  const out: Action[] = [];
  for (const a of v) {
    if (!isObj(a)) continue;
    if (a.type === "photo" || a.type === "videoStart" || a.type === "videoStop") out.push({ type: a.type });
    else if (a.type === "hover") out.push({ type: "hover", seconds: Math.max(0, num(a.seconds, 0)) });
    // Unknown action types are dropped.
  }
  return out;
}

function parseItemKnown(v: unknown, i: number): PlanItem {
  const bad = (what: string): never => {
    throw new Error(`Shape ${i + 1} in this file is damaged (${what}).`);
  };
  if (!isObj(v)) bad("not an object");
  const o = v as Obj;
  const type = o.type;
  if (type !== "waypoints" && type !== "grid" && type !== "orbit" && type !== "patrol" && type !== "facade" && !isNewShapeType(type)) bad(`unknown type "${String(type)}"`);
  const t = type as PlanItem["type"];
  const d = DEFAULTS[t];
  const base = {
    id: str(o.id, "") || newId(t),
    name: str(o.name, "") || `${TYPE_NAMES[t]} ${i + 1}`,
    aglM: num(o.aglM, d.aglM),
    speedMps: num(o.speedMps, d.speedMps),
    gimbalPitchDeg: clampGimbal(num(o.gimbalPitchDeg, d.gimbalPitchDeg)),
  };
  switch (t) {
    case "waypoints": {
      if (!Array.isArray(o.points) || !o.points.every(isLatLon)) bad("its points are missing or have no position");
      const points: PathPoint[] = (o.points as Obj[]).map((p) => {
        const q: PathPoint = { lat: p.lat as number, lon: p.lon as number };
        if (typeof p.aglM === "number") q.aglM = p.aglM;
        if (typeof p.headingDeg === "number" && Number.isFinite(p.headingDeg)) q.headingDeg = normDeg(p.headingDeg);
        else if (p.headingDeg === null) q.headingDeg = null;
        if (typeof p.gimbalPitchDeg === "number") q.gimbalPitchDeg = clampGimbal(p.gimbalPitchDeg);
        if (Array.isArray(p.actions)) q.actions = parseActions(p.actions);
        if (typeof p.id === "string" && p.id) q.id = p.id.slice(0, 64);
        if (typeof p.speedMps === "number" && Number.isFinite(p.speedMps)) q.speedMps = Math.min(APP_SPEED_CAP_MPS, Math.max(0.5, p.speedMps));
        const poiId = parsePointPoi(p);
        if (poiId) q.poiId = poiId;
        if (p.stop === true) q.stop = true;
        return keepUnknown(q, p, KNOWN_POINT_FIELDS);
      });
      const item: WaypointsItem = { ...base, type: t, points };
      return item;
    }
    case "grid": {
      const g = DEFAULTS.grid;
      if (!Array.isArray(o.polygon) || o.polygon.length < 3 || !o.polygon.every(isLatLon)) bad("its area outline needs at least 3 corners");
      const item: GridItem = {
        ...base, type: t, polygon: (o.polygon as LatLon[]).map(ll),
        frontOverlapPct: num(o.frontOverlapPct, g.frontOverlapPct), sideOverlapPct: num(o.sideOverlapPct, g.sideOverlapPct),
        angleDeg: num(o.angleDeg, g.angleDeg), marginM: num(o.marginM, g.marginM), crosshatch: bool(o.crosshatch, g.crosshatch),
        treeDensityPct: num(o.treeDensityPct, g.treeDensityPct), photoWidthPx: num(o.photoWidthPx, g.photoWidthPx),
      };
      return item;
    }
    case "orbit": {
      const g = DEFAULTS.orbit;
      if (!isLatLon(o.center)) bad("its centre is missing");
      const item: OrbitItem = {
        ...base, type: t, center: ll(o.center as LatLon),
        radiusM: num(o.radiusM, g.radiusM), points: num(o.points, g.points), clockwise: bool(o.clockwise, g.clockwise),
        targetHeightM: num(o.targetHeightM, g.targetHeightM), startAngleDeg: num(o.startAngleDeg, g.startAngleDeg),
        autoGimbal: bool(o.autoGimbal, g.autoGimbal),
      };
      return item;
    }
    case "patrol": {
      const g = DEFAULTS.patrol;
      if (!Array.isArray(o.path) || o.path.length < 2 || !o.path.every(isLatLon)) bad("its patrol path needs at least 2 points");
      const laps = num(o.laps, g.laps);
      const every = num(o.photoEveryM, g.photoEveryM);
      const item: PatrolItem = {
        ...base, type: t, path: (o.path as LatLon[]).map(ll), closed: bool(o.closed, g.closed),
        laps: Math.min(PATROL_MAX_LAPS, Math.max(1, Math.round(laps))),
        photoEveryM: Math.min(1000, Math.max(0, every)),
        video: bool(o.video, g.video),
      };
      return item;
    }
    case "facade": {
      const g = DEFAULTS.facade;
      const ends = isLatLon(o.start) && isLatLon(o.end) ? { start: o.start as LatLon, end: o.end as LatLon } : circleFacadeEnds(o);
      if (!ends) bad("its wall start or end is missing");
      const item: FacadeItem = {
        ...base, type: t, start: ll(ends!.start), end: ll(ends!.end),
        distanceM: num(o.distanceM, g.distanceM), minAglM: num(o.minAglM, g.minAglM), maxAglM: num(o.maxAglM, g.maxAglM),
        frontOverlapPct: num(o.frontOverlapPct, g.frontOverlapPct), sideOverlapPct: num(o.sideOverlapPct, g.sideOverlapPct),
      };
      return item;
    }
    case "corridor":
    case "panorama":
    case "inspection":
      return parseNewShape(t, o, base, bad);
  }
}

/** Shape and path point fields this planner reads or writes. Anything else is kept on the object and written back. */
const KNOWN_BASE_FIELDS = ["type", "id", "name", "aglM", "speedMps", "gimbalPitchDeg"];
export const KNOWN_ITEM_FIELDS: Record<PlanItem["type"], string[]> = {
  waypoints: [...KNOWN_BASE_FIELDS, "points"],
  grid: [...KNOWN_BASE_FIELDS, "polygon", "frontOverlapPct", "sideOverlapPct", "angleDeg", "marginM", "crosshatch", "treeDensityPct", "photoWidthPx", ...EXTRA_ITEM_FIELDS.grid],
  orbit: [...KNOWN_BASE_FIELDS, "center", "radiusM", "points", "clockwise", "targetHeightM", "startAngleDeg", "autoGimbal", ...EXTRA_ITEM_FIELDS.orbit],
  patrol: [...KNOWN_BASE_FIELDS, "path", "closed", "laps", "photoEveryM", "video"],
  facade: [...KNOWN_BASE_FIELDS, "start", "end", "distanceM", "minAglM", "maxAglM", "frontOverlapPct", "sideOverlapPct", ...EXTRA_ITEM_FIELDS.facade],
  corridor: [...KNOWN_BASE_FIELDS, ...EXTRA_ITEM_FIELDS.corridor],
  panorama: [...KNOWN_BASE_FIELDS, ...EXTRA_ITEM_FIELDS.panorama],
  inspection: [...KNOWN_BASE_FIELDS, ...EXTRA_ITEM_FIELDS.inspection],
};
export const KNOWN_POINT_FIELDS = ["lat", "lon", "id", "aglM", "headingDeg", "gimbalPitchDeg", "speedMps", "actions", "poiId", "stop"];

/** Copies the fields of `src` this planner doesn't know onto `out` (a known field always wins), so a save keeps them. */
function keepUnknown<T extends object>(out: T, src: unknown, known: string[]): T {
  const extra = unknownOf(src, known);
  if (!extra) return out;
  for (const [k, v] of Object.entries(extra).slice(0, 50)) if (!(k in out)) (out as Record<string, unknown>)[k] = v;
  return out;
}

function parseItem(v: unknown, i: number): PlanItem {
  const item = parseItemKnown(v, i);
  if (isObj(v)) parseShapeExtras(item, v);
  return keepUnknown(item, v, KNOWN_ITEM_FIELDS[item.type]);
}

/** A shape from file JSON (as parseMissionFile reads it), for other readers such as the KML import. Throws when damaged. */
export function itemFromJson(v: unknown, i = 0): PlanItem {
  return parseItem(v, i);
}

/** Mission settings with defaults for anything missing or unusable. */
/** keepBypass: true only for the planner's own autosave and undo, never for an opened mission file. */
function parseSettings(v: unknown, keepBypass = false): MissionSettings {
  const ds = defaultSettings();
  const s = isObj(v) ? v : {};
  const maxLeg = num(s.maxLegM, ds.maxLegM);
  return {
    speedMps: Math.min(APP_SPEED_CAP_MPS, Math.max(0.5, num(s.speedMps, ds.speedMps))),
    terrainFollow: bool(s.terrainFollow, ds.terrainFollow),
    elevationSource: str(s.elevationSource, ds.elevationSource),
    finishAction: s.finishAction === "returnHome" ? "returnHome" : "hover",
    maxLegM: maxLeg >= 20 && maxLeg <= 95 ? maxLeg : ds.maxLegM,
    ignoredObstacles: Array.isArray(s.ignoredObstacles) ? (s.ignoredObstacles as unknown[]).filter((x): x is string => typeof x === "string").slice(0, 500) : [],
    obstacleBufferM: Math.min(200, Math.max(5, num(s.obstacleBufferM, 30))),
    obstacleClearanceM: Math.min(60, Math.max(3, num(s.obstacleClearanceM, 15))),
    terrainSpots: typeof s.terrainSpots === "boolean" ? s.terrainSpots : undefined,
    terrainSpotToleranceM: typeof s.terrainSpotToleranceM === "number" && Number.isFinite(s.terrainSpotToleranceM)
      ? Math.min(50, Math.max(1, s.terrainSpotToleranceM)) : undefined,
    reviewBoundary: parseBoundary(s.reviewBoundary) ?? undefined,
    obstacleOverrideNotes: parseNotes(s.obstacleOverrideNotes),
    overrideReasons: parseNotes(s.overrideReasons),
    // Missing in an older file: the default climb, since it only makes the start safer. null in the file = off.
    safeStartM: (() => { const v = parseSafeStart(s.safeStartM); return v === undefined ? DEFAULT_SAFE_START_M : v; })(),
    ...parseSurfaceSettings(s),
    ...parsePowerLineSettings(s, keepBypass),
    ...(() => { const b = parseBatterySplit(s.batterySplit); return b !== undefined ? { batterySplit: b } : {}; })(),
  };
}

/**
 * Power line plans and margins from saved JSON (docs/POWER_LINES.md); missing or unusable = not set. A power line
 * bypass is kept only with keepBypass (the planner's own autosave and undo): an opened file never arrives bypassed.
 */
function parsePowerLineSettings(s: Obj, keepBypass = false): Partial<MissionSettings> {
  const out: Partial<MissionSettings> = {};
  const plans = parsePowerLinePlans(s.powerLinePlans, { keepBypass });
  if (plans) out.powerLinePlans = plans;
  if (typeof s.powerLineUnderMarginM === "number" && Number.isFinite(s.powerLineUnderMarginM)) out.powerLineUnderMarginM = Math.min(30, Math.max(2, s.powerLineUnderMarginM));
  if (typeof s.powerLineUnderFloorM === "number" && Number.isFinite(s.powerLineUnderFloorM)) out.powerLineUnderFloorM = Math.min(30, Math.max(2, s.powerLineUnderFloorM));
  // Treating lidar wire points as measured stands in for a bypass: an opened file never brings it either.
  if (keepBypass && s.powerLineLidarMeasured === true) out.powerLineLidarMeasured = true;
  return out;
}

/** Split by battery settings from saved JSON; anything unusable = off. */
function parseBatterySplit(v: unknown): MissionSettings["batterySplit"] {
  if (!isObj(v)) return undefined;
  const t = v.flightTimeS;
  const flightTimeS = typeof t === "number" && Number.isFinite(t) ? Math.min(MAX_PART_S, Math.max(MIN_PART_S, t)) : null;
  return { flightTimeS, climbEachPart: v.climbEachPart === true };
}

function parseNotes(v: unknown): Record<string, string> | undefined {
  if (!isObj(v)) return undefined;
  const out: Record<string, string> = {};
  for (const [k, x] of Object.entries(v).slice(0, 500)) if (typeof x === "string") out[k] = x.slice(0, 200);
  return Object.keys(out).length ? out : undefined;
}

/** Top-level, settings and plan fields this planner reads or writes. Anything else in an opened file is kept as is. */
export const KNOWN_TOP_FIELDS = ["format", "version", "name", "createdBy", "createdAt", "drone", "takeoff", "settings", "estimate", "route", "plan", "pois", "zones", "parts", "powerLines", "trees", "measured"];
export const KNOWN_SETTINGS_FIELDS = [
  "speedMps", "terrainFollow", "elevationSource", "finishAction", "maxLegM", "ignoredObstacles", "obstacleBufferM", "obstacleClearanceM",
  "terrainSpots", "terrainSpotToleranceM", "reviewBoundary", "obstacleOverrideNotes", "overrideReasons", "safeStartM", "batterySplit",
  "powerLinePlans", "powerLineUnderMarginM", "powerLineUnderFloorM", "powerLineLidarMeasured",
];
export const KNOWN_PLAN_FIELDS = ["items"];

const unknownOf = (o: unknown, known: string[]): Record<string, unknown> | undefined => {
  if (!isObj(o)) return undefined;
  const out: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(o)) {
    if (known.includes(k) || v === undefined || k === "__proto__" || k === "constructor" || k === "prototype") continue;
    out[k] = JSON.parse(JSON.stringify(v ?? null));
  }
  return Object.keys(out).length ? out : undefined;
};

/** The fields of an opened file this planner doesn't use, to write back on save. undefined when there are none. */
export function extrasOf(file: unknown): PlanExtras | undefined {
  if (!isObj(file)) return undefined;
  const e: PlanExtras = {};
  const top = unknownOf(file, KNOWN_TOP_FIELDS);
  const settings = unknownOf(file.settings, KNOWN_SETTINGS_FIELDS);
  const plan = unknownOf(file.plan, KNOWN_PLAN_FIELDS);
  if (top) e.top = top;
  if (settings) e.settings = settings;
  if (plan) e.plan = plan;
  return Object.keys(e).length ? e : undefined;
}

/** Plan extras from saved JSON (autosave, undo), or undefined. Only plain JSON objects are kept. */
function parseExtras(v: unknown): PlanExtras | undefined {
  if (!isObj(v)) return undefined;
  const e: PlanExtras = {};
  for (const k of ["top", "settings", "plan"] as const) if (isObj(v[k])) e[k] = JSON.parse(JSON.stringify(v[k]));
  return Object.keys(e).length ? e : undefined;
}

/**
 * Rebuilds a plan from saved JSON (the autosave), dropping anything damaged instead of failing, so a bad autosave
 * can never stop the app from starting. Returns null when there is nothing usable.
 */
export function normalizePlan(v: unknown): { plan: Plan; dropped: number } | null {
  if (!isObj(v) || !Array.isArray(v.items)) return null;
  const base = defaultPlan();
  const items: PlanItem[] = [];
  let dropped = 0;
  (Array.isArray(v.items) ? v.items : []).forEach((it: unknown, i: number) => {
    try { items.push(parseItem(it, i)); } catch { dropped++; }
  });
  const plan: Plan = {
    name: str(v.name, base.name) || base.name,
    drone: isDroneKind(v.drone) ? v.drone : "MAVIC_AIR_2",
    takeoff: isLatLon(v.takeoff) ? ll(v.takeoff as LatLon) : null,
    settings: parseSettings(v.settings, true),
    items,
  };
  const pois = parsePois(v.pois);
  if (pois?.length) plan.pois = pois;
  const zones = parseZones(v.zones);
  if (zones.length) plan.zones = zones;
  const trees = parseTrees(v.trees);
  if (trees.length) plan.trees = trees;
  const measured = parseMeasured(v.measured);
  if (measured.length) plan.measured = measured;
  const extras = parseExtras(v.extras);
  if (extras) plan.extras = extras;
  return { plan, dropped };
}

/** Gimbal tilt the drone app accepts: -90 (straight down) to 0 (level). */
function clampGimbal(v: number): number {
  return Math.min(0, Math.max(-90, v));
}

/** Reads a .dsmission file's text. Throws an Error with a plain reason when the file can't be used. */
export function parseMissionFile(text: string): { plan: Plan; route: RouteWaypoint[] } {
  let j: unknown;
  try {
    j = JSON.parse(text);
  } catch {
    throw new Error("This isn't a mission file: it isn't valid JSON.");
  }
  if (!isObj(j) || j.format !== MISSION_FORMAT) throw new Error("This isn't a DroneSurvey mission file (wrong format).");
  if (typeof j.version !== "number" || !Number.isInteger(j.version) || j.version < 1) throw new Error("This mission file has no valid version number.");
  if (j.version > MISSION_VERSION) {
    throw new Error(`This mission file is version ${j.version}, made by a newer planner. Update the planner to open it.`);
  }
  if (!isLatLon(j.takeoff)) throw new Error("This mission file has no takeoff point.");
  let drone: DroneKind = "MAVIC_AIR_2";
  if (j.drone !== undefined) {
    if (!isDroneKind(j.drone)) throw new Error(`This mission file is for a drone this planner doesn't know ("${String(j.drone)}").`);
    drone = j.drone;
  }

  const settings = parseSettings(j.settings);

  let items: PlanItem[] = [];
  if (j.plan !== undefined) {
    if (!isObj(j.plan) || (j.plan.items !== undefined && !Array.isArray(j.plan.items))) throw new Error("This mission file's shapes are damaged.");
    items = ((j.plan.items as unknown[]) ?? []).map(parseItem);
  }

  const route: RouteWaypoint[] = [];
  if (j.route !== undefined) {
    if (!Array.isArray(j.route)) throw new Error("This mission file's route is damaged.");
    j.route.forEach((w: unknown, i: number) => {
      if (!isLatLon(w)) throw new Error(`Spot ${i + 1} in this mission file has no position.`);
      const o = w as unknown as Obj;
      const aglM = num(o.aglM, num(o.altM, 0));
      route.push({
        index: i,
        lat: w.lat,
        lon: w.lon,
        altM: num(o.altM, aglM),
        aglM,
        groundM: typeof o.groundM === "number" ? o.groundM : null,
        speedMps: num(o.speedMps, settings.speedMps),
        headingDeg: typeof o.headingDeg === "number" && Number.isFinite(o.headingDeg) ? normDeg(o.headingDeg) : null,
        gimbalPitchDeg: clampGimbal(num(o.gimbalPitchDeg, -90)),
        actions: parseActions(o.actions),
        item: num(o.item, 0),
        ...parseSurfaceSpot(o),
        ...parseRouteTags(o),
        ...(typeof o.part === "number" && Number.isInteger(o.part) && o.part >= 0 ? { part: o.part } : {}),
      });
    });
  }

  const plan: Plan = { name: str(j.name, "") || "Opened mission", drone, takeoff: ll(j.takeoff), settings, items };
  const pois = parsePois(j.pois);
  if (pois?.length) plan.pois = pois;
  const zones = parseZones(j.zones);
  if (zones.length) plan.zones = zones;
  const trees = parseTrees(j.trees);
  if (trees.length) plan.trees = trees;
  const measured = parseMeasured(j.measured);
  if (measured.length) plan.measured = measured;
  const extras = extrasOf(j);
  if (extras) plan.extras = extras;
  return { plan, route };
}

// ---------- above-obstacles heights (docs/OBSTACLE_HEIGHTS.md, "Above-obstacles heights" in docs/MISSION_FORMAT.md) ----------

/** Settings fields of the above-obstacles mode. */
export const SURFACE_SETTINGS_FIELDS = ["heightMode", "surfaceClearanceM", "surfaceBufferM", "surfaceGrowthMPerYear", "surfaceAssumeUnknownM", "surfaceSources"];
KNOWN_SETTINGS_FIELDS.push(...SURFACE_SETTINGS_FIELDS);

/** What the planner knows about the obstacle heights when saving (from compute's surface report and result). */
export interface SurfaceSaveInfo {
  /** True while the obstacle heights aren't complete (loading, out of date, unknown stretches, offline). */
  blocked: boolean;
  /** Exactly what is missing, one line each. */
  lines: string[];
  /** Every source the route's heights used, with its share. */
  sources: SurfaceSourceInfo[];
}

/**
 * Above-obstacles mode was asked for, but the obstacle heights (or the ground heights they stand on) aren't complete.
 * Like HeightsIncompleteError (and a kind of it, so every "can't save yet" path treats it the same), it is never
 * quietly turned into a file with lower heights: the pilot waits, sets an assumed height, or measures from the ground.
 */
export class SurfaceIncompleteError extends HeightsIncompleteError {
  constructor(readonly lines: string[]) {
    super(false, []);
    this.name = "SurfaceIncompleteError";
    this.message = `Heights are set above obstacles, but the obstacle heights aren't complete: ${lines.join(" ")} `
      + "The file can't be saved until they are, or until you measure heights from the ground instead.";
  }
}

const isObstacles = (s: MissionSettings) => s.heightMode === "obstacles";

/** Throws SurfaceIncompleteError when the route can't be saved as above-obstacles heights. */
export function assertSurfaceComplete(plan: Plan, route: RouteWaypoint[], takeoffGroundM: number | null, surface: SurfaceSaveInfo | null | undefined): void {
  if (!isObstacles(plan.settings)) return;
  const lines: string[] = [];
  if (takeoffGroundM == null) lines.push("No ground height at the takeoff point, so no height can be measured.");
  const noGround = route.filter((w) => w.groundM == null).map((w) => w.index);
  if (noGround.length) lines.push(`No ground height at ${noGround.length} of ${route.length} spots: ${spotList(noGround)}.`);
  if (!surface) lines.push("The obstacle heights haven't been worked out for this route yet.");
  else if (surface.blocked) lines.push(...(surface.lines.length ? surface.lines : ["The obstacle heights aren't complete yet."]));
  const notSet = route.filter((w) => w.heightRef !== "surface" || w.surfaceSource === "unknown").map((w) => w.index);
  if (notSet.length && !lines.length) lines.push(`The obstacle height is unknown at ${notSet.length} of ${route.length} spots: ${spotList(notSet)}.`);
  if (lines.length) throw new SurfaceIncompleteError(lines);
}

/**
 * For exporters (Litchi, WPML), which see only the route: above obstacles, every spot must have its ground and an
 * obstacle height from a known source. The exporters' callers also check the full surface report (legs included).
 */
export function assertSurfaceRoute(plan: Plan, route: RouteWaypoint[]): void {
  if (!isObstacles(plan.settings)) return;
  const bad = route.filter((w) => w.groundM == null || w.heightRef !== "surface" || w.surfaceM == null || !w.surfaceSource || w.surfaceSource === "unknown").map((w) => w.index);
  if (bad.length) throw new SurfaceIncompleteError([`The obstacle height is unknown at ${bad.length} of ${route.length} spots: ${spotList(bad)}.`]);
}

const r3 = (v: number) => Math.round(v * 1000) / 1000;

/** The settings an above-obstacles file carries (terrain follow on: every height stands on the ground heights). */
function surfaceFileSettings(s: MissionSettings, surface: SurfaceSaveInfo | null | undefined): Partial<MissionSettings> {
  const out: Partial<MissionSettings> = {};
  if (!isObstacles(s)) {
    // Ground mode: keep the pilot's above-obstacles choices for next time, without sources (nothing used them).
    if (s.heightMode !== undefined) out.heightMode = s.heightMode;
    if (s.surfaceClearanceM !== undefined) out.surfaceClearanceM = r2(s.surfaceClearanceM);
    if (s.surfaceBufferM !== undefined) out.surfaceBufferM = r2(s.surfaceBufferM);
    if (s.surfaceGrowthMPerYear !== undefined) out.surfaceGrowthMPerYear = r2(s.surfaceGrowthMPerYear);
    if (s.surfaceAssumeUnknownM !== undefined) out.surfaceAssumeUnknownM = s.surfaceAssumeUnknownM === null ? null : r2(s.surfaceAssumeUnknownM);
    return out;
  }
  const pos = (v: number | undefined, d: number) => (v != null && Number.isFinite(v) && v >= 0 ? v : d);
  out.terrainFollow = true;
  out.heightMode = "obstacles";
  out.surfaceClearanceM = r2(pos(s.surfaceClearanceM, 10));
  out.surfaceBufferM = r2(pos(s.surfaceBufferM, 10));
  out.surfaceGrowthMPerYear = r2(pos(s.surfaceGrowthMPerYear, 0.5));
  out.surfaceAssumeUnknownM = s.surfaceAssumeUnknownM != null && Number.isFinite(s.surfaceAssumeUnknownM) ? r2(s.surfaceAssumeUnknownM) : null;
  out.surfaceSources = (surface?.sources ?? []).map((x) => {
    const o: SurfaceSourceInfo = { id: x.id, kind: x.kind, label: x.label, year: x.year };
    if (x.capturedAt !== undefined) o.capturedAt = x.capturedAt;
    if (x.share !== undefined) o.share = r3(x.share);
    return o;
  });
  return out;
}

/** A route spot's surface height and source, in above-obstacles mode only. */
function surfaceSpotFields(w: RouteWaypoint, s: MissionSettings): { surfaceM?: number | null; surfaceSource?: string | null } {
  if (!isObstacles(s)) return {};
  return { surfaceM: w.surfaceM == null ? null : r2(w.surfaceM), surfaceSource: w.surfaceSource ?? null };
}

/** The above-obstacles settings of a file or autosave, with defaults when the mode is on. Empty for older files. */
function parseSurfaceSettings(s: Obj): Partial<MissionSettings> {
  const out: Partial<MissionSettings> = {};
  const on = s.heightMode === "obstacles";
  if (s.heightMode === "obstacles" || s.heightMode === "ground") out.heightMode = s.heightMode;
  const inRange = (v: unknown, lo: number, hi: number) => (typeof v === "number" && Number.isFinite(v) && v >= lo && v <= hi ? v : undefined);
  const set = <K extends "surfaceClearanceM" | "surfaceBufferM" | "surfaceGrowthMPerYear">(k: K, lo: number, hi: number, d: number) => {
    const v = inRange(s[k], lo, hi);
    if (v !== undefined) out[k] = v; else if (on) out[k] = d;
  };
  set("surfaceClearanceM", 1, 120, 10);
  set("surfaceBufferM", 0, 100, 10);
  set("surfaceGrowthMPerYear", 0, 5, 0.5);
  const a = inRange(s.surfaceAssumeUnknownM, 0, 120);
  if (a !== undefined) out.surfaceAssumeUnknownM = a;
  else if (s.surfaceAssumeUnknownM === null || on) out.surfaceAssumeUnknownM = null;
  if (Array.isArray(s.surfaceSources)) {
    const list: SurfaceSourceInfo[] = [];
    for (const x of s.surfaceSources.slice(0, 50)) {
      if (!isObj(x) || typeof x.id !== "string" || (x.kind !== "lidar" && x.kind !== "camera" && x.kind !== "assumed")) continue;
      const o: SurfaceSourceInfo = { id: x.id.slice(0, 200), kind: x.kind, label: str(x.label, x.id).slice(0, 200), year: typeof x.year === "number" && Number.isInteger(x.year) ? x.year : null };
      if (typeof x.capturedAt === "string") o.capturedAt = x.capturedAt.slice(0, 40); else if (x.capturedAt === null) o.capturedAt = null;
      const sh = inRange(x.share, 0, 1);
      if (sh !== undefined) o.share = sh;
      list.push(o);
    }
    out.surfaceSources = list;
  }
  return out;
}

/** A route spot's surface fields as the file gave them. */
function parseSurfaceSpot(o: Obj): { surfaceM?: number | null; surfaceSource?: string | null } {
  const out: { surfaceM?: number | null; surfaceSource?: string | null } = {};
  if (typeof o.surfaceM === "number" && Number.isFinite(o.surfaceM)) out.surfaceM = o.surfaceM; else if (o.surfaceM === null) out.surfaceM = null;
  if (typeof o.surfaceSource === "string") out.surfaceSource = o.surfaceSource.slice(0, 200); else if (o.surfaceSource === null) out.surfaceSource = null;
  return out;
}
