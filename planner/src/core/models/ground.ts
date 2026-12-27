// Models, ground (W08-W11, W17): bringing a ground source next to a photo model honestly.
//  - A source is a terrain grid (GeoTIFF, read by core/geotiff.ts) or a lidar file whose ground-classified returns
//    (class 2) are used. A lidar file with no ground class is refused as ground: lowest returns aren't bare earth.
//  - The ground is resampled onto a grid in the model's frame. Cells with no data stay NaN; nothing is interpolated
//    across a gap. Each cell says how it is supported: observed returns, unknown (a finished grid doesn't say), or none.
//  - Overlays are refused until the horizontal match is checked and confirmed by the pilot; heights are compared (3D
//    swipe, linked same-angle views) only when both sources state the same height reference. A good-looking match
//    never unlocks anything by itself.
import type { LatLon } from "../types";
import { fromUtm, GRS80, toUtm, WGS84 } from "../utm";
import type { GroundModel } from "../geotiff";
import type { Bounds, CloudCrs, Coverage, PointCloud, VerticalRef } from "./pointCloud";
import type { ScaleMode } from "./scale";

export interface ModelFrame {
  scale: ScaleMode;
  crs: CloudCrs | null;
  /** Absolute position of the frame's (0, 0, 0) in the crs. */
  origin: [number, number, number];
  vertical: VerticalRef;
}

export type GroundSource =
  | { kind: "grid"; name: string; model: GroundModel; vertical: VerticalRef; date: string | null }
  | { kind: "points"; name: string; cloud: PointCloud; groundCount: number; vertical: VerticalRef; date: string | null };

export const SUPPORT_NONE = 0, SUPPORT_OBSERVED = 1, SUPPORT_UNKNOWN = 2;

export interface GroundGrid {
  cols: number; rows: number; cellM: number;
  /** Local x, y (model frame) of the grid's north-west corner. */
  originX: number; originY: number;
  /** Heights in the model frame (metres above the frame's origin z), row by row from the north edge; NaN = no data. */
  heights: Float32Array;
  support: Uint8Array;
}

const ell = (c: Extract<CloudCrs, { kind: "utm" }>) => (c.datum === "NAD83" ? GRS80 : WGS84);

/** Latitude/longitude of a local frame position, or null when the frame has no map reference. */
export function frameToLatLon(f: ModelFrame, x: number, y: number): LatLon | null {
  if (f.scale === "local" || f.crs?.kind !== "utm") return null;
  return fromUtm(f.origin[0] + x, f.origin[1] + y, f.crs.zone, f.crs.south, ell(f.crs));
}

export function latLonToFrame(f: ModelFrame, p: LatLon): { x: number; y: number } | null {
  if (f.scale === "local" || f.crs?.kind !== "utm") return null;
  const u = toUtm(p, f.crs.zone, f.crs.south, ell(f.crs));
  return { x: u.e - f.origin[0], y: u.n - f.origin[1] };
}

/** Why a ground source can't be used as bare earth, or null. */
export function groundSourceProblem(s: GroundSource): string | null {
  if (s.kind === "points") {
    if (!s.groundCount) return "This lidar file has no ground-classified points (class 2). It can be looked at as a raw point cloud, but it isn't bare earth, and the lowest returns aren't used in its place. Find a classified file or a terrain grid.";
    if (s.cloud.crs?.kind !== "utm") return `This lidar file's map reference (${s.cloud.crs?.label ?? "not stated"}) isn't one the planner can place. It needs a UTM reference.`;
  }
  return null;
}

/**
 * The ground on a grid covering the model's bounds, in the model's frame. shift (east, north metres) moves the ground
 * the way the pilot confirmed in the alignment step. Returns an error in plain words when it can't be placed.
 */
export function groundInFrame(s: GroundSource, f: ModelFrame, b: Bounds, cellM: number, shift = { x: 0, y: 0 }): GroundGrid | { error: string } {
  if (!frameToLatLon(f, 0, 0)) return { error: f.scale === "local" ? "The model has only a local scale, so it has no map position to put ground under." : "The model file doesn't say its map reference, so ground can't be placed under it." };
  const p = groundSourceProblem(s);
  if (p) return { error: p };
  const w = b.maxX - b.minX, h = b.maxY - b.minY;
  let cell = Math.max(0.25, cellM);
  while (Math.ceil(w / cell) * Math.ceil(h / cell) > 1_048_576) cell *= 1.5;
  const cols = Math.max(1, Math.ceil(w / cell)), rows = Math.max(1, Math.ceil(h / cell));
  const g: GroundGrid = { cols, rows, cellM: cell, originX: b.minX, originY: b.maxY, heights: new Float32Array(cols * rows).fill(NaN), support: new Uint8Array(cols * rows) };
  if (s.kind === "grid") {
    for (let r = 0; r < rows; r++) for (let c = 0; c < cols; c++) {
      const ll = frameToLatLon(f, g.originX + (c + 0.5) * cell - shift.x, g.originY - (r + 0.5) * cell - shift.y);
      const z = ll ? s.model.sample(ll) : null;
      if (z == null) continue;
      g.heights[r * cols + c] = z - f.origin[2];
      g.support[r * cols + c] = SUPPORT_UNKNOWN;
    }
    return g;
  }
  const sc = s.cloud, scrs = sc.crs as Extract<CloudCrs, { kind: "utm" }>, fcrs = f.crs as Extract<CloudCrs, { kind: "utm" }>;
  const same = scrs.zone === fcrs.zone && scrs.south === fcrs.south && scrs.datum === fcrs.datum;
  const sum = new Float64Array(cols * rows), n = new Uint32Array(cols * rows);
  for (let i = 0; i < sc.count; i++) {
    if (sc.cls?.[i] !== 2) continue;
    let x = sc.xyz[i * 3] + sc.origin[0], y = sc.xyz[i * 3 + 1] + sc.origin[1];
    if (!same) {
      const ll = fromUtm(x, y, scrs.zone, scrs.south, ell(scrs));
      const u = toUtm(ll, fcrs.zone, fcrs.south, ell(fcrs));
      x = u.e; y = u.n;
    }
    const lx = x - f.origin[0] + shift.x, ly = y - f.origin[1] + shift.y;
    const c = Math.floor((lx - g.originX) / cell), r = Math.floor((g.originY - ly) / cell);
    if (c < 0 || r < 0 || c >= cols || r >= rows) continue;
    sum[r * cols + c] += sc.xyz[i * 3 + 2] + sc.origin[2] - f.origin[2];
    n[r * cols + c]++;
  }
  for (let k = 0; k < n.length; k++) if (n[k]) { g.heights[k] = sum[k] / n[k]; g.support[k] = SUPPORT_OBSERVED; }
  return g;
}

export interface SupportStats {
  /** Ground cells under supported model cells. */
  underModel: number;
  /** ... of which have no ground data. */
  noGround: number;
  observed: number;
  unknown: number;
  /** Ground cells with data under the model, 0..1 (0 when the model has no support at all). */
  overlap: number;
  /** Per ground cell: 0 not under the model, 1 observed ground, 2 unknown support, 3 model but no ground. */
  codes: Uint8Array;
}

/** Where ground backs the model up and where it doesn't (W11). */
export function groundSupport(g: GroundGrid, cov: Coverage): SupportStats {
  const codes = new Uint8Array(g.cols * g.rows);
  let under = 0, none = 0, obs = 0, unk = 0;
  for (let r = 0; r < g.rows; r++) for (let c = 0; c < g.cols; c++) {
    const x = g.originX + (c + 0.5) * g.cellM, y = g.originY - (r + 0.5) * g.cellM;
    const cx = Math.floor((x - cov.x0) / cov.cellM), cy = Math.floor((y - cov.y0) / cov.cellM);
    if (cx < 0 || cy < 0 || cx >= cov.cols || cy >= cov.rows || !cov.supported[cy * cov.cols + cx]) continue;
    const k = r * g.cols + c;
    under++;
    if (g.support[k] === SUPPORT_OBSERVED) { obs++; codes[k] = 1; }
    else if (g.support[k] === SUPPORT_UNKNOWN) { unk++; codes[k] = 2; }
    else { none++; codes[k] = 3; }
  }
  return { underModel: under, noGround: none, observed: obs, unknown: unk, overlap: under ? (under - none) / under : 0, codes };
}

export interface Alignment {
  /** none: no ground; blocked: can't be placed; check: placed, waiting for the pilot to confirm; confirmed. */
  horizontal: "none" | "blocked" | "check" | "confirmed";
  vertical: "locked" | "tied";
  reasons: string[];
  /** Overhead swipe between model and ground. */
  swipe: boolean;
  /** 3D views that share a height origin (3D swipe, linked same-angle compare, height differences). */
  linked3d: boolean;
}

export const VERTICAL_TEXT: Record<VerticalRef, string> = { navd88: "NAVD88", ellipsoid: "ellipsoid (WGS 84)", unknown: "not stated" };

/** What may be overlaid (W09). confirmed = the pilot confirmed the horizontal match after checking it. */
export function alignment(f: ModelFrame, ground: { source: GroundSource; grid: GroundGrid | { error: string }; stats: SupportStats | null } | null, confirmed: boolean): Alignment {
  const a: Alignment = { horizontal: "none", vertical: "locked", reasons: [], swipe: false, linked3d: false };
  if (!ground) { a.reasons.push("No ground source is loaded."); return a; }
  if ("error" in ground.grid) { a.horizontal = "blocked"; a.reasons.push(ground.grid.error); return a; }
  if (!ground.stats || ground.stats.underModel === 0) { a.horizontal = "blocked"; a.reasons.push("The model has no supported area to compare."); return a; }
  if (ground.stats.overlap === 0) { a.horizontal = "blocked"; a.reasons.push("The ground source doesn't cover the model's area."); return a; }
  if (!confirmed) {
    a.horizontal = "check";
    a.reasons.push("Check the match: find two or three features you can see in both (a road edge, a building corner, a creek bend) and confirm they line up, or nudge the ground until they do.");
  } else a.horizontal = "confirmed";
  const mv = f.vertical, gv = ground.source.vertical;
  if (mv !== "unknown" && mv === gv) a.vertical = "tied";
  else a.reasons.push(mv === "unknown"
    ? `Heights stay apart: the model's height reference isn't known${f.scale === "approximate" ? " (photo GPS heights don't state one)" : ""}. Use surveyed control with a stated height reference to compare heights.`
    : gv === "unknown" ? "Heights stay apart: say which height reference the ground uses."
    : `Heights stay apart: the model uses ${VERTICAL_TEXT[mv]} and the ground uses ${VERTICAL_TEXT[gv]}.`);
  a.swipe = a.horizontal === "confirmed";
  a.linked3d = a.swipe && a.vertical === "tied";
  return a;
}

/** Ground cells as points in the model frame (for the viewer), coloured by support. */
export function groundPoints(g: GroundGrid): { xyz: Float32Array; support: Uint8Array; count: number } {
  let n = 0;
  for (const v of g.heights) if (!Number.isNaN(v)) n++;
  const xyz = new Float32Array(n * 3), support = new Uint8Array(n);
  let j = 0;
  for (let r = 0; r < g.rows; r++) for (let c = 0; c < g.cols; c++) {
    const k = r * g.cols + c, z = g.heights[k];
    if (Number.isNaN(z)) continue;
    xyz[j * 3] = g.originX + (c + 0.5) * g.cellM; xyz[j * 3 + 1] = g.originY - (r + 0.5) * g.cellM; xyz[j * 3 + 2] = z;
    support[j++] = g.support[k];
  }
  return { xyz, support, count: n };
}
