// Reading and writing .dsmission files (docs/MISSION_FORMAT.md), plus the starting plan and starting shapes.
import type {
  Action, DroneKind, Estimate, FacadeItem, GridItem, LatLon, MissionSettings, OrbitItem, PathPoint, PatrolItem, Plan, PlanItem,
  RouteWaypoint, WaypointsItem,
} from "./types";
import { APP_SPEED_CAP_MPS, MISSION_FORMAT, MISSION_VERSION } from "./types";
import { normDeg } from "./geo";
import { destination, fromLocal } from "./geo";
import { cameraSpec } from "./camera";
import { PATROL_MAX_LAPS } from "./generate";

export const DEFAULT_ELEVATION_SOURCE = "AWS Terrain Tiles (USGS 3DEP in the US)";

/** Settings a file gets when it leaves one out. */
export function defaultSettings(): MissionSettings {
  return { speedMps: 3, terrainFollow: true, elevationSource: "", finishAction: "hover", maxLegM: 95, ignoredObstacles: [], obstacleBufferM: 30, obstacleClearanceM: 15 };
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

const TYPE_NAMES: Record<PlanItem["type"], string> = { waypoints: "Path", grid: "Area grid", orbit: "Orbit", patrol: "Patrol", facade: "Facade" };

/** Default numbers for each shape (also used to fill gaps in older files). */
const DEFAULTS = {
  waypoints: { aglM: 50, speedMps: 3, gimbalPitchDeg: -90 },
  grid: { aglM: 60, speedMps: 3, gimbalPitchDeg: -90, frontOverlapPct: 75, sideOverlapPct: 65, angleDeg: 0, marginM: 5, crosshatch: false, treeDensityPct: 0, photoWidthPx: 4000 },
  orbit: { aglM: 40, speedMps: 3, gimbalPitchDeg: -90, radiusM: 30, points: 12, clockwise: true, targetHeightM: 0, startAngleDeg: 0, autoGimbal: true },
  patrol: { aglM: 40, speedMps: 3, gimbalPitchDeg: -30, closed: true, laps: 1, photoEveryM: 0, video: true },
  facade: { aglM: 5, speedMps: 3, gimbalPitchDeg: 0, distanceM: 15, minAglM: 5, maxAglM: 30, frontOverlapPct: 70, sideOverlapPct: 60 },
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
}

/**
 * The mission file as a JSON object, per docs/MISSION_FORMAT.md.
 * takeoffGroundM is the ground height at the takeoff point, or null when unknown.
 */
export function buildMissionFile(
  plan: Plan, route: RouteWaypoint[], est: Estimate, appVersion: string, nowIso: string, takeoffGroundM: number | null,
): MissionFileJson {
  if (!plan.takeoff) throw new Error("Set a takeoff point before saving: every height in the file is measured from it.");
  const tg: number | null = takeoffGroundM;
  // The file only claims terrain follow when every spot really was set against the ground.
  const terrainApplied = plan.settings.terrainFollow && tg != null && route.every((w) => w.groundM != null);
  return {
    format: MISSION_FORMAT,
    version: MISSION_VERSION,
    name: plan.name,
    createdBy: `DroneSurvey Planner ${appVersion}`,
    createdAt: nowIso,
    drone: plan.drone,
    takeoff: { lat: r7(plan.takeoff.lat), lon: r7(plan.takeoff.lon), groundM: tg == null ? null : r2(tg) },
    settings: {
      speedMps: r2(plan.settings.speedMps),
      terrainFollow: terrainApplied,
      elevationSource: plan.settings.elevationSource,
      finishAction: plan.settings.finishAction,
      maxLegM: r2(plan.settings.maxLegM),
      ignoredObstacles: [...(plan.settings.ignoredObstacles ?? [])],
      obstacleBufferM: plan.settings.obstacleBufferM ?? 30,
      obstacleClearanceM: plan.settings.obstacleClearanceM ?? 15,
    },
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
    })),
    plan: { items: roundDeep(plan.items) },
  };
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

function parseItem(v: unknown, i: number): PlanItem {
  const bad = (what: string): never => {
    throw new Error(`Shape ${i + 1} in this file is damaged (${what}).`);
  };
  if (!isObj(v)) bad("not an object");
  const o = v as Obj;
  const type = o.type;
  if (type !== "waypoints" && type !== "grid" && type !== "orbit" && type !== "patrol" && type !== "facade") bad(`unknown type "${String(type)}"`);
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
        return q;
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
      if (!isLatLon(o.start) || !isLatLon(o.end)) bad("its wall start or end is missing");
      const item: FacadeItem = {
        ...base, type: t, start: ll(o.start as LatLon), end: ll(o.end as LatLon),
        distanceM: num(o.distanceM, g.distanceM), minAglM: num(o.minAglM, g.minAglM), maxAglM: num(o.maxAglM, g.maxAglM),
        frontOverlapPct: num(o.frontOverlapPct, g.frontOverlapPct), sideOverlapPct: num(o.sideOverlapPct, g.sideOverlapPct),
      };
      return item;
    }
  }
}

/** Reads a .dsmission file's text. Throws an Error with a plain reason when the file can't be used. */
/** Mission settings with defaults for anything missing or unusable. */
function parseSettings(v: unknown): MissionSettings {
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
  };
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
    drone: v.drone === "MINI_2" ? "MINI_2" : "MAVIC_AIR_2",
    takeoff: isLatLon(v.takeoff) ? ll(v.takeoff as LatLon) : null,
    settings: parseSettings(v.settings),
    items,
  };
  return { plan, dropped };
}

/** Gimbal tilt the drone app accepts: -90 (straight down) to 0 (level). */
function clampGimbal(v: number): number {
  return Math.min(0, Math.max(-90, v));
}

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
    if (j.drone !== "MAVIC_AIR_2" && j.drone !== "MINI_2") throw new Error(`This mission file is for a drone this planner doesn't know ("${String(j.drone)}").`);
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
      });
    });
  }

  return {
    plan: { name: str(j.name, "") || "Opened mission", drone, takeoff: ll(j.takeoff), settings, items },
    route,
  };
}
