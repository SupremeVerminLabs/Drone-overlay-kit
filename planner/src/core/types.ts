// Shared types for the planner. Pure data: no DOM, no Electron, so every core module can be unit tested in Node.
// The saved file format these map onto is docs/MISSION_FORMAT.md.
import type { ManualTree } from "./trees";
import type { Measured } from "./measured";

export interface LatLon { lat: number; lon: number }

export type DroneKind = "MAVIC_AIR_2" | "MINI_2" | "AIR_2S" | "MINI_SE" | "MAVIC_2_PRO" | "MAVIC_2_ZOOM" | "PHANTOM_4_PRO_V2";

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
  /** Face this point of interest: heading and tilt are worked out (overrides headingDeg and gimbalPitchDeg). */
  poiId?: string;
  /** "Stop here": the drone stops at this point even with nothing to do (points with no action are flown through). */
  stop?: boolean;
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
  /** Photo width in pixels (4000 for 12 MP, 8000 for 48 MP on Mavic Air 2, 5472 for 20 MP). */
  photoWidthPx: number;
  /** Height above the ground of what's being mapped (treetops, roofs), metres. Spacing is worked out at that height,
   *  so the overlap set holds on top of it, where it's lowest; 0 or missing = the ground. */
  canopyM?: number;
  /** Camera tilt off straight down, 0 (default) or 10 to 45 degrees. See generate.ts obliqueSpacing. */
  obliqueDeg?: number;
  /** "four": after the straight-down pass, four passes facing north, east, south and west at obliqueDeg. */
  obliquePasses?: "none" | "four";
}

export interface OrbitItem extends ItemBase {
  type: "orbit";
  center: LatLon;
  radiusM: number;
  /** Photo spots per full circle (a partial arc gets the same spacing). */
  points: number;
  clockwise: boolean;
  /** Height of the thing being circled, for the gimbal angle. 0 = ground level. */
  targetHeightM: number;
  startAngleDeg: number;
  /** When true the gimbal is aimed at the centre (overrides gimbalPitchDeg). */
  autoGimbal: boolean;
  /** Times round, 1 to 10. Missing = 1. A partial arc flies back and forth that many times. */
  laps?: number;
  /** Part of the circle to fly, 30 to 360 degrees from startAngleDeg. Missing = 360 (a full circle). */
  arcDeg?: number;
  /** Radius and height at the end; different from the start values makes a spiral. Missing = the start values. */
  endRadiusM?: number;
  endAglM?: number;
  /** Aim at this point of interest instead of the centre (overrides autoGimbal and targetHeightM). */
  poiId?: string;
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
  /** "line" (default): start to end along a wall. "circle": all the way round center at radiusM (towers, tanks). */
  shape?: "line" | "circle";
  /** Circle only: middle of the tower and its radius (to its surface), metres. distanceM is from that surface. */
  center?: LatLon;
  radiusM?: number;
}

/** Parallel passes along a line (a road, a stream, a power line), alternating direction. */
export interface CorridorItem extends ItemBase {
  type: "corridor";
  /** The centre line, 2+ points. */
  path: LatLon[];
  /** Width of the strip to cover, across the line, metres. */
  widthM: number;
  /** 1 to 9 passes; overrides widthM when set. null or missing = worked out from widthM and the side overlap. */
  passes?: number | null;
  frontOverlapPct: number;
  sideOverlapPct: number;
}

/** A panorama at one spot: turn-and-shoot photos in rows. */
export interface PanoramaItem extends ItemBase {
  type: "panorama";
  center: LatLon;
  /** "360": rows at 0, -30, -60 with 8 headings each plus straight down. "180": 5 headings 45 degrees apart. */
  kind: "360" | "180" | "custom";
  /** 360: first heading. 180: the middle heading. custom: first heading of each row. */
  headingDeg: number;
  /** Hover before each photo, seconds. */
  hoverS: number;
  /** custom: gimbal pitch of each row, top row first (-90 to 0). */
  rows?: number[];
  /** custom: headings per row, evenly round the circle. */
  perRow?: number;
}

export interface InspectionShot { headingDeg: number; gimbalPitchDeg: number }

export interface InspectionPoint extends LatLon {
  aglM: number;
  /** One photo per shot, turning in place between them. At least one. */
  shots: InspectionShot[];
  /** The first shot looks at this point of interest (its heading and tilt are worked out); other shots stay as set. */
  poiId?: string;
}

/** Spots with several photos each, e.g. a headframe from a few angles. */
export interface InspectionItem extends ItemBase {
  type: "inspection";
  points: InspectionPoint[];
}

export type PlanItem = WaypointsItem | GridItem | OrbitItem | PatrolItem | FacadeItem | CorridorItem | PanoramaItem | InspectionItem;

/** A point of interest a spot or a shape can face. */
export interface Poi extends LatLon {
  id: string;
  name: string;
  /** Ground height above sea level at the POI, when known. */
  groundM: number | null;
  /** Height of the aim point above the ground under it, metres. */
  heightM: number;
}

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
  /** Longest straight leg; longer ones get plain spots in between. The drone app refuses automated legs over 1,000 m (LegSupervisor.MAX_LEG_M). */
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
  /** The pilot's own words for why an override is fine ("owner said yes"), by override id. Shown on the phone's review. */
  overrideReasons?: Record<string, string>;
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
  /**
   * Power line crossings (core/powerLines.ts, docs/POWER_LINES.md): the pilot's choice for each crossed line, by obstacle
   * id: fly "over" or "under" it, or "warn" (only the warning, as without a plan). topAglM / bottomAglM are heights
   * above the ground at the crossing, metres; flying under needs bottomAglM, and a bypass unless bottomSource is "manual"
   * or it's "lidar" treated as measured (lidarMeasured, else powerLineLidarMeasured, with enough lidarPoints).
   */
  powerLinePlans?: Record<string, {
    mode: "over" | "under" | "warn"; topAglM?: number; bottomAglM?: number;
    bottomSource?: "manual" | "lidar" | "estimate"; bottomSourceUnset?: true; lidarSurvey?: string; lidarYear?: number; lidarPoints?: number;
    lidarMeasured?: boolean; bypass?: { confirmedAt: string };
  }>;
  /**
   * "Treat lidar wire points as measured": the default for every line whose lowest wire came from lidar wire points.
   * Missing = off. Like a bypass, kept only by the planner's own autosave and undo, never read from an opened file.
   */
  powerLineLidarMeasured?: boolean;
  /** Flying under a line: how far below its lowest wire, metres. Missing = 5. */
  powerLineUnderMarginM?: number;
  /** Flying under a line: the least height above the ground along the stretch, metres. Missing = 5. */
  powerLineUnderFloorM?: number;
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
  /**
   * Planner only: split the route into one part per battery (core/split.ts; the file's top-level `parts`). null or
   * missing = one part. flightTimeS null = the drone's own planning budget (70 % of its rated flight time).
   * climbEachPart: each part after the first starts with the safe start climb straight up over the takeoff.
   */
  batterySplit?: BatterySplit | null;
}

export interface BatterySplit { flightTimeS: number | null; climbEachPart: boolean }

/**
 * The pilot's own planning zone (docs/MISSION_FORMAT.md, top-level `zones`). Planning checks only: nothing in the file
 * makes the drone obey it, and the drone app never writes it to the drone.
 */
export interface PlanZone {
  id: string;
  name: string;
  kind: "noFly" | "keepIn";
  shape: "circle" | "polygon";
  /** Circle only. */
  center?: LatLon;
  radiusM?: number;
  /** Polygon only, 3+ corners. */
  polygon?: LatLon[];
  /** Above the ground, metres. null = from the ground / no ceiling. */
  floorM: number | null;
  ceilingM: number | null;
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
  /** Points of interest (top-level `pois` in the file). Missing = none. */
  pois?: Poi[];
  /** The pilot's own no-fly and keep-in zones (planning checks only). Missing = none. */
  zones?: PlanZone[];
  /** Trees the pilot measured or set by hand in the 3D view (top-level `trees` in the file). Missing = none. */
  trees?: ManualTree[];
  /** Buildings, power lines and towers whose height the pilot set in the 3D view (top-level `measured`). Missing = none. */
  measured?: Measured[];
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
   * legs under the drone app's limit. "climb": the safe start, straight above the takeoff. "obstacle": above-obstacles
   * heights over a mid-leg treetop. "powerline": either side of a power line crossing planned over or under it.
   */
  added?: "terrain" | "split" | "climb" | "obstacle" | "powerline";
  /** The spot's heading and tilt were worked out to face this POI (saved). */
  poiId?: string;
  /** One photo of a panorama (saved). */
  pano?: PanoTag;
  /** Planner only (not saved): what the tilt was aimed at, so it can be worked out again with real ground heights. */
  aim?: AimPoint;
  /** Split by battery: index into the file's top-level `parts` (core/split.ts). Missing = one part. */
  part?: number;
  /** "Stop here" (saved): the drone app stops here even with nothing to do. */
  stop?: boolean;
}

export interface PanoTag { group: string; shot: number; of: number }

/** A point the camera is aimed at: heightM above the ground at `at` (groundM when the elevation data has none). */
export interface AimPoint { at: LatLon; heightM: number; groundM?: number | null }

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

/**
 * The fastest the drone app flies any drone by itself (DJI's virtual stick limit, docs/AUTO_STICKS.md). Files are held to it;
 * plans are held to the chosen drone's own top speed (core/camera.ts maxSpeedMps), which can be lower.
 */
export const APP_SPEED_CAP_MPS = 15;
/** The planner's own minimum height above takeoff, 16 ft. The drone app has no floor (core/Mission.kt MissionCheck) and flies lower spots as planned. */
export const APP_MIN_ALT_M = 5;
/** The drone app refuses legs above 400 ft above takeoff. */
export const APP_MAX_ALT_M = 120;
/** The drone app refuses a mission file with more spots than this (ScanPlanner.MAX_SPOTS). */
export const APP_MAX_WAYPOINTS = 2000;
