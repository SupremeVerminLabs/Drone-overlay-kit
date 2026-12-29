// Known obstacles beyond the ground itself: power lines, towers, tall buildings. Shared by the parsers (OSM, FAA DOF),
// the route check and the UI.
import type { LatLon } from "./types";

/** "you": a tree the pilot measured or set by hand (core/trees.ts). */
export type ObstacleSource = "faa" | "osm" | "you";
export type ObstacleKind = "powerline" | "tower" | "building" | "wind" | "aerialway" | "tree" | "other";

export type ObstacleGeometry =
  | { type: "point"; p: LatLon }
  | { type: "line"; pts: LatLon[] }
  | { type: "polygon"; ring: LatLon[] };

export interface Obstacle {
  /** Stable across loads, e.g. "osm:way/123456" or "faa:06-012345". Used to remember overrides. */
  id: string;
  source: ObstacleSource;
  kind: ObstacleKind;
  /** Short plain name for people, e.g. "Power line", "Tower (FAA)", "Building, 4 floors". */
  name: string;
  /** Height above its own ground, metres. */
  heightM: number;
  /** False when heightM is an assumption (no height in the data). */
  heightKnown: boolean;
  /** Top above mean sea level when the source gives it (FAA does), metres. */
  topMslM?: number;
  /** Power lines: highest voltage in kilovolts when the map gives it (OSM voltage tag). */
  voltageKv?: number;
  /** Power lines: OpenStreetMap power=minor_line (a small distribution line). */
  minorLine?: boolean;
  geometry: ObstacleGeometry;
}

/** A place where the route passes too close to an obstacle. One per obstacle (its worst spot). */
export interface ObstacleConflict {
  obstacleId: string;
  /** Route leg: from spot index (-1 = takeoff) to spot index, both 0-based. */
  fromIndex: number;
  toIndex: number;
  /** All legs that conflict with this obstacle, as [from, to] pairs. */
  legs: Array<[number, number]>;
  at: LatLon;
  /** Horizontal distance from the route to the obstacle there, metres. */
  distanceM: number;
  /** How far the drone is above (+) or below (-) the obstacle's top there, metres. */
  marginM: number;
  /** Drone height above the ground there, metres (null when the ground is unknown). */
  droneAglM: number | null;
  /** Height above the ground the leg would need there to clear the top by the vertical clearance. */
  neededAglM: number | null;
  /** Height above the takeoff point the leg would need there to clear the top by the vertical clearance. */
  neededAboveTakeoffM: number;
  /** True when the user chose to override this obstacle. */
  overridden: boolean;
  /** Power line planned under (core/powerLines.ts): the route isn't low enough under it here. */
  plannedUnder?: boolean;
  /** With plannedUnder: the most the drone may be above the ground under the line (lowest wire − margin), metres. */
  underCeilingAglM?: number;
  /**
   * The ground under the obstacle wasn't known, so its top was placed at the takeoff's ground level: on higher ground it is
   * really higher. Reported whatever the margin, because the clearance can't be shown.
   */
  groundUnknown?: boolean;
}

export interface ObstacleCheckOptions {
  /** Count an obstacle when the route passes within this horizontal distance. Default 30 m. */
  horizontalBufferM: number;
  /** Required height above an obstacle's top inside the buffer. Default 15 m. */
  verticalClearanceM: number;
  /** Ids the user chose to fly near anyway. */
  overrides: string[];
  /**
   * Lines planned under (core/powerLines.ts), by id: inside the buffer the drone is clear when it is at least marginM
   * below the lowest wire (bottomAglM above the ground under the wire). Where that ground isn't known, it isn't clear.
   */
  underLines?: Record<string, { bottomAglM: number; marginM: number }>;
  /**
   * Optional sideways buffer per obstacle (power lines use their keep-out bubble, core/powerLineBubble.ts). It is never
   * used narrower than horizontalBufferM.
   */
  bufferFor?: (ob: Obstacle) => number;
}
