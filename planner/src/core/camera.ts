// Camera maths for the supported drones: how much ground one photo covers, how sharp it is (GSD),
// and how far apart photos and flight lines sit for a given overlap. Same field-of-view maths as the Android app.
import type { DroneKind } from "./types";
import { rad } from "./geo";

export interface CameraSpec {
  label: string;
  /** Lens field of view across the photo's diagonal, degrees. */
  diagonalFovDeg: number;
  /** Photo width / height (4:3, or 3:2 on the 1" 20 MP cameras). */
  photoAspect: number;
  defaultPhotoWidthPx: number;
  photoWidthOptions: number[];
  /** Shortest time between two photos the camera can manage, seconds. */
  minPhotoIntervalS: number;
  /** Maker's rated flight time on one battery, minutes. */
  ratedFlightMin: number;
}

// DJI's published specs. Photo interval is 2 s JPEG for all: no per-drone figure is sourced.
const SPECS: Record<DroneKind, CameraSpec> = {
  MAVIC_AIR_2: { label: "DJI Mavic Air 2", diagonalFovDeg: 84, photoAspect: 4 / 3, defaultPhotoWidthPx: 4000, photoWidthOptions: [4000, 8000], minPhotoIntervalS: 2, ratedFlightMin: 34 },
  MINI_2: { label: "DJI Mini 2", diagonalFovDeg: 83, photoAspect: 4 / 3, defaultPhotoWidthPx: 4000, photoWidthOptions: [4000], minPhotoIntervalS: 2, ratedFlightMin: 31 },
  // 1" 20 MP, 22 mm, 5472 x 3648
  AIR_2S: { label: "DJI Air 2S", diagonalFovDeg: 88, photoAspect: 3 / 2, defaultPhotoWidthPx: 5472, photoWidthOptions: [5472], minPhotoIntervalS: 2, ratedFlightMin: 31 },
  // 1/2.3" 12 MP, 24 mm, 4000 x 3000
  MINI_SE: { label: "DJI Mini SE", diagonalFovDeg: 83, photoAspect: 4 / 3, defaultPhotoWidthPx: 4000, photoWidthOptions: [4000], minPhotoIntervalS: 2, ratedFlightMin: 30 },
  // 1" 20 MP, 28 mm, 5472 x 3648
  MAVIC_2_PRO: { label: "DJI Mavic 2 Pro", diagonalFovDeg: 77, photoAspect: 3 / 2, defaultPhotoWidthPx: 5472, photoWidthOptions: [5472], minPhotoIntervalS: 2, ratedFlightMin: 31 },
  // 1/2.3" 12 MP, 24-48 mm zoom; planned at 24 mm (83°), 4000 x 3000
  MAVIC_2_ZOOM: { label: "DJI Mavic 2 Zoom", diagonalFovDeg: 83, photoAspect: 4 / 3, defaultPhotoWidthPx: 4000, photoWidthOptions: [4000], minPhotoIntervalS: 2, ratedFlightMin: 31 },
  // 1" 20 MP with a mechanical shutter, 24 mm, 84°, 5472 x 3648
  PHANTOM_4_PRO_V2: { label: "DJI Phantom 4 Pro V2", diagonalFovDeg: 84, photoAspect: 3 / 2, defaultPhotoWidthPx: 5472, photoWidthOptions: [5472], minPhotoIntervalS: 2, ratedFlightMin: 30 },
};

/** Every drone the planner plans for, in picker order. */
export const DRONE_KINDS = Object.keys(SPECS) as DroneKind[];

export const isDroneKind = (v: unknown): v is DroneKind => typeof v === "string" && Object.hasOwn(SPECS, v);

/** Camera and battery facts for a drone. */
export function cameraSpec(drone: DroneKind): CameraSpec {
  return SPECS[drone] ?? SPECS.MAVIC_AIR_2;
}

/** Tangents of half the horizontal (long side) and vertical (short side) field of view. */
export function halfFovTangents(drone: DroneKind): { tanH: number; tanV: number } {
  const s = cameraSpec(drone);
  const a = s.photoAspect;
  const tanH = (Math.tan(rad(s.diagonalFovDeg / 2)) * a) / Math.sqrt(1 + a * a);
  return { tanH, tanV: tanH / a };
}

/**
 * Ground covered by one photo taken straight down from aglM metres up.
 * widthM is across the photo's long side, heightM across the short side.
 * Also works for a level photo of a wall aglM metres away.
 */
export function footprintM(aglM: number, drone: DroneKind): { widthM: number; heightM: number } {
  const { tanH, tanV } = halfFovTangents(drone);
  const h = Math.max(0, aglM);
  return { widthM: 2 * h * tanH, heightM: 2 * h * tanV };
}

/** Ground sample distance: how many centimetres of ground one pixel shows. Smaller is sharper. */
export function gsdCmPerPx(aglM: number, drone: DroneKind, photoWidthPx: number): number {
  if (photoWidthPx <= 0) return Infinity;
  return (footprintM(aglM, drone).widthM * 100) / photoWidthPx;
}

/** Highest overlaps the tree density slider pushes toward. */
export const DENSE_FRONT_PCT = 90;
export const DENSE_SIDE_PCT = 85;

const clampPct = (v: number) => Math.min(95, Math.max(0, v));

/**
 * The overlap actually used once the tree density slider is applied.
 * 0 = open ground (the user's overlap as set), 100 = very dense trees (front 90 %, side 85 %).
 * In between it moves in a straight line. Denser trees mean photos and lines sit closer together,
 * which gives a better 3D model and more chances to see the ground through gaps.
 * An overlap already above the dense value is left alone. Results are kept between 0 and 95 %.
 */
export function effectiveOverlap(frontPct: number, sidePct: number, treeDensityPct: number): { front: number; side: number } {
  const d = Math.min(100, Math.max(0, Number.isFinite(treeDensityPct) ? treeDensityPct : 0)) / 100;
  const raise = (base: number, max: number) => (base >= max ? base : base + (max - base) * d);
  return { front: clampPct(raise(frontPct, DENSE_FRONT_PCT)), side: clampPct(raise(sidePct, DENSE_SIDE_PCT)) };
}

/** Overlap (percent) of two photos `spacing` apart whose footprint on some surface is `footprint` long. */
export function overlapAtPct(spacing: number, footprint: number): number {
  return footprint > 0 ? Math.max(0, Math.min(100, (1 - spacing / footprint) * 100)) : 0;
}

const SHUTTERS = [60, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 4000];

/**
 * Slowest standard shutter speed (as 1/N s) that keeps motion blur under one pixel: the drone may move one GSD while
 * the shutter is open. null when even 1/4000 s isn't enough. Wind and gimbal shake add blur this doesn't count.
 */
export function shutterForSharp(gsdCm: number, speedMps: number): number | null {
  if (!(speedMps > 0)) return SHUTTERS[0];
  const need = speedMps / (gsdCm / 100); // 1/s
  return SHUTTERS.find((n) => n >= need) ?? null;
}

/**
 * Distance between photos along a flight line, and between flight lines, for a straight-down grid.
 * The drone flies with the photo's short side forward, so photo spacing uses the footprint height
 * and line spacing uses the footprint width.
 */
export function spacingM(
  aglM: number,
  drone: DroneKind,
  frontPct: number,
  sidePct: number,
  treeDensityPct: number,
  surfaceM = 0,
): { photoSpacingM: number; lineSpacingM: number } {
  // Photos overlap least on whatever stands closest to the camera, so the spacing is set there (see canopyM).
  const fp = footprintM(Math.max(1, aglM - Math.max(0, surfaceM)), drone);
  const o = effectiveOverlap(frontPct, sidePct, treeDensityPct);
  return { photoSpacingM: fp.heightM * (1 - o.front / 100), lineSpacingM: fp.widthM * (1 - o.side / 100) };
}
