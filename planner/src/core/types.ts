// Shared types for the planner. Pure data: no DOM, no Electron, so every core module can be unit tested in Node.
// The saved file format these map onto is docs/MISSION_FORMAT.md.

export interface LatLon { lat: number; lon: number }

export type DroneKind = "MAVIC_AIR_2" | "MINI_2";

export type Action =
  | { type: "photo" }
  | { type: "hover"; seconds: number }
  | { type: "videoStart" }
  | { type: "videoStop" };

/** One spot in a waypoint path, as the user drew it. Missing fields take the item's defaults. */
export interface PathPoint extends LatLon {
  /**
   * Stable id, so selection and actions stay with the point through moves, reorders, undo, save and reopen.
   * Optional in files (older files have none); the planner gives one to every point that lacks it.
   */
  id?: string;
  aglM?: number;
  headingDeg?: number | null;
  gimbalPitchDeg?: number;
  /** Speed of the leg arriving at this point, m/s. Missing = the shape's speed. */
  speedMps?: number;
  actions?: Action[];
}

interface ItemBase {
  id: string;
  name: string;
  /** Height above the ground under each spot. */
  aglM: number;
  speedMps: number;
  gimbalPitchDeg: number;
}

export interface WaypointsItem extends ItemBase {
  type: "waypoints";
  points: PathPoint[];
}

export interface GridItem extends ItemBase {
  type: "grid";
  polygon: LatLon[];
  frontOverlapPct: number;
  sideOverlapPct: number;
  /** Direction the flight lines run, degrees clockwise from north. */
  angleDeg: number;
  /** Extra distance flown past the polygon edge on each side, metres. */
  marginM: number;
  /** Adds a second pass with lines at 90 degrees (better 3D models). */
  crosshatch: boolean;
  /** 0 (open ground) to 100 (very dense trees). Raises overlap, so photos and lines sit closer together. */
  treeDensityPct: number;
  /** Photo width in pixels (4000 for 12 MP, 8000 for 48 MP on Mavic Air 2). */
  photoWidthPx: number;
}

export interface OrbitItem extends ItemBase {
  type: "orbit";
  center: LatLon;
  radiusM: number;
  points: number;
  clockwise: boolean;
  /** Height of the thing being circled, for the gimbal angle. 0 = ground level. */
  targetHeightM: number;
  startAngleDeg: number;
  /** When true the gimbal is aimed at the centre (overrides gimbalPitchDeg). */
  autoGimbal: boolean;
}

/** Fly around an outline (closed) or along a path and back (open), lap after lap. */
export interface PatrolItem extends ItemBase {
  type: "patrol";
  /** Corners or points, at least 2. */
  path: LatLon[];
  /** true: around the outline and back to the first corner. false: to the end of the path and back. */
  closed: boolean;
  /** 1 to 20. */
  laps: number;
  /** A photo spot about every this many metres along the path (and at each corner). 0 = no photos. */
  photoEveryM: number;
  /** Start recording at the first spot and stop at the last. */
  video: boolean;
}

export interface FacadeItem extends ItemBase {
  type: "facade";
  /** Along the wall. The wall is on the drone's right when going from start to end. */
  start: LatLon;
  end: LatLon;
  distanceM: number;
  minAglM: number;
  maxAglM: number;
  frontOverlapPct: number;
  sideOverlapPct: number;
}

export type PlanItem = WaypointsItem | GridItem | OrbitItem | PatrolItem | FacadeItem;

export interface MissionSettings {
  speedMps: number;
  terrainFollow: boolean;
  elevationSource: string;
  finishAction: "hover" | "returnHome";
  /** Obstacle ids the user chose to fly near anyway (planner only; the drone app ignores it). */
  ignoredObstacles?: string[];
  /** Obstacle check distances, metres. */
  obstacleBufferM?: number;
  obstacleClearanceM?: number;
  /** Longest straight leg; longer ones get plain spots in between. The drone app refuses legs over 100 m. */
  maxLegM: number;
  /**
   * Terrain spots (planner only): with terrain follow on, add plain spots inside a straight leg where the ground departs
   * from the straight height line by more than terrainSpotToleranceM, so the drone keeps its height above the ground
   * over humps and dips. Missing = on.
   */
  terrainSpots?: boolean;
  /** Metres, default 5. */
  terrainSpotToleranceM?: number;
  /** A circle the pilot wants the whole route to stay inside (planning review only; it can't hold the drone in flight). */
  reviewBoundary?: ReviewBoundary | null;
  /**
   * Planner only: for each obstacle override, a short note of the conflict it was set for ("leg 2-3, -4 m"), so the
   * planner can ask the pilot to look again when the route or the obstacle data changes. The override still applies.
   */
  obstacleOverrideNotes?: Record<string, string>;
  /**
   * Safe start: climb straight up over the takeoff to this height above it (metres) before moving toward the first spot.
   * null = off. Missing = the default (50 m).
   */
  safeStartM?: number | null;
  /**
   * What each spot's height is measured from. "ground" (missing): the shape's height above the ground (terrain follow
   * on) or above launch. "obstacles": surfaceClearanceM above the highest known treetop, roof or other surface within
   * surfaceBufferM of the flight line (USGS 3DEP lidar height above ground, raised where a camera check saw something
   * taller). See core/surface.ts and docs/OBSTACLE_HEIGHTS.md.
   */
  heightMode?: "ground" | "obstacles";
  /** Above-obstacles mode: clearance over the highest surface, metres. Missing = 10. */
  surfaceClearanceM?: number;
  /** Above-obstacles mode: how far either side of the flight line (and around each spot) surfaces count, metres. Missing = 10. */
  surfaceBufferM?: number;
  /** Above-obstacles mode: tree growth allowed per year of lidar age, metres. Missing = 0.5. */
  surfaceGrowthMPerYear?: number;
  /**
   * Above-obstacles mode: where no surface data exists, assume obstacles this tall above the ground (metres) instead of
   * refusing to save. null/missing = off (unknown blocks saving).
   */
  surfaceAssumeUnknownM?: number | null;
  /** Above-obstacles mode, written on save: every surface source the route's heights used, with its age. */
  surfaceSources?: SurfaceSourceInfo[];
}

/** A source of surface (obstacle top) heights, as saved in the mission file. */
export interface SurfaceSourceInfo {
  id: string;
  /** "lidar": USGS 3DEP lidar height above ground. "camera": a camera check flight. "assumed": the pilot's assumed height where data is missing. */
  kind: "lidar" | "camera" | "assumed";
  /** Plain words, e.g. "USGS 3DEP lidar, CA_SierraNevada_B22 (2022)". */
  label: string;
  /** Year the data was collected (lidar: the end of the collection), or null. */
  year: number | null;
  /** Camera check: when the photos were taken (ISO), or null. */
  capturedAt?: string | null;
  /** Share of the route's looked-up surface points whose highest value came from this source, 0..1. */
  share?: number;
}

/** A horizontal review circle. */
export interface ReviewBoundary { center: LatLon; radiusM: number }

export interface Plan {
  name: string;
  drone: DroneKind;
  takeoff: LatLon | null;
  settings: MissionSettings;
  items: PlanItem[];
  /**
   * Fields an opened file had that this planner doesn't use (top level, settings, plan), kept so saving the file again
   * doesn't drop them. Never shown or edited.
   */
  extras?: PlanExtras;
}

export interface PlanExtras {
  top?: Record<string, unknown>;
  settings?: Record<string, unknown>;
  plan?: Record<string, unknown>;
}

/** A spot the drone flies to, before heights are fixed against the ground. */
export interface RawWaypoint extends LatLon {
  aglM: number;
  speedMps: number;
  headingDeg: number | null;
  gimbalPitchDeg: number;
  actions: Action[];
  /** Index into Plan.items. */
  item: number;
  /**
   * Planner only (not saved): why a plain spot was added. "terrain": inside a leg to follow the ground. "split": to keep
   * legs under the drone app's limit. "climb": the safe start, straight above the takeoff.
   */
  added?: "terrain" | "split" | "climb" | "obstacle";
}

/** A route waypoint as saved in the mission file. */
export interface RouteWaypoint extends RawWaypoint {
  index: number;
  altM: number;
  groundM: number | null;
  /**
   * Planner only (not saved): what altM was worked out from. "terrain": ground here - ground at takeoff + aglM.
   * "launch": altM = aglM (terrain follow off, or on but waiting for ground heights; see applyHeights).
   */
  heightRef?: "terrain" | "launch" | "surface";
  /** Above-obstacles mode: highest surface (treetop, roof...) within the buffer around this spot, metres above sea level; null = unknown. */
  surfaceM?: number | null;
  /** Above-obstacles mode: id of the source (SurfaceSourceInfo.id) that gave surfaceM. */
  surfaceSource?: string | null;
}

export interface Estimate {
  distanceM: number;
  flightTimeS: number;
  photos: number;
  batteries: number;
  /** Share of one battery's planning budget the mission uses, 0..n. */
  batteryFraction: number;
}

/** Ground height lookup in metres above sea level, or null when unknown. */
export type ElevationFn = (p: LatLon) => number | null;

export interface Warning {
  level: "info" | "caution" | "danger";
  text: string;
  waypoint?: number;
  /** A button the warning offers. "launchRelative": switch terrain follow off and recompute the whole route. */
  action?: "launchRelative";
  /** Planner only: "height" = a ground-clearance or ground-data finding that core/checks.ts heightChecks also lists. */
  kind?: "height";
}

export const MISSION_FORMAT = "dronesurvey-mission";
export const MISSION_VERSION = 1;

/** The drone app's automated-sticks speed cap (docs/AUTO_STICKS.md). The planner keeps every speed at or under it. */
export const APP_SPEED_CAP_MPS = 3;
/** The drone app refuses legs below 16 ft and above 400 ft above takeoff. */
export const APP_MIN_ALT_M = 5;
export const APP_MAX_ALT_M = 120;
/** The drone app refuses a mission file with more spots than this (ScanPlanner.MAX_SPOTS). */
export const APP_MAX_WAYPOINTS = 2000;
