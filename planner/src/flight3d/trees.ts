// Trees for the 3D studio: treetops picked out of the surface heights (lidar top minus bare ground), the pilot's own
// trees on top, and how far the flight line passes above each one. Pure (no three.js), so tests can run it.
// Local metres: x east, y north, heights above home.
import { crownFromHeight } from "../core/trees";

export interface SurfacePoint {
  ground: number | null;
  top: number | null;
  /** Id of the source that gave `top`, when known. */
  src?: string | null;
  /** Growth allowance included in `top`, metres. */
  growth?: number;
}
/** The surface without the tree growth allowance (what is there now by the lidar), else the bare ground. */
export const bareTop = (s: SurfacePoint): number | null => (s.top != null ? s.top - (s.growth ?? 0) : s.ground);

export interface Tree {
  x: number;
  y: number;
  ground: number;
  top: number;
  heightM: number;
  crownM: number;
  src: string | null;
  growthM: number;
  /** Set for the pilot's own trees: the saved tree's id. */
  mine?: string;
}
export type Clearance = "clear" | "close" | "below" | "none";

/** Anything shorter than this isn't drawn as a tree (bushes, cars, sheds). */
export const MIN_TREE_HEIGHT_M = 3;
export const MAX_TREES_SHOWN = 4000;

/**
 * Treetops in a box, read every `step` metres: the highest point of each crown, tallest first. A point counts as a new
 * tree only if it's outside the crown of every taller tree already found (crown size from height, crownFromHeight).
 */
export function findTrees(
  sample: (x: number, y: number) => SurfacePoint,
  box: { x0: number; y0: number; x1: number; y1: number },
  step: number,
  max = MAX_TREES_SHOWN,
): Tree[] {
  const cols = Math.floor((box.x1 - box.x0) / step) + 1,
    rows = Math.floor((box.y1 - box.y0) / step) + 1,
    hs = new Float32Array(cols * rows).fill(NaN),
    points: Array<SurfacePoint | null> = [];
  for (let r = 0; r < rows; r++)
    for (let c = 0; c < cols; c++) {
      const s = sample(box.x0 + c * step, box.y0 + r * step);
      points.push(s);
      if (s.ground != null && s.top != null) hs[r * cols + c] = s.top - s.ground;
    }
  // Keep only points that are the highest within their own crown (a crown's sloping sides aren't treetops).
  const found: Tree[] = [];
  for (let r = 0; r < rows; r++)
    for (let c = 0; c < cols; c++) {
      const h = hs[r * cols + c];
      if (!(h >= MIN_TREE_HEIGHT_M)) continue;
      const w = Math.max(1, Math.floor(crownFromHeight(h) / step));
      let top = true;
      for (let i = Math.max(0, r - w); i <= Math.min(rows - 1, r + w) && top; i++)
        for (let j = Math.max(0, c - w); j <= Math.min(cols - 1, c + w); j++)
          if (hs[i * cols + j] > h && (i - r) ** 2 + (j - c) ** 2 <= w * w) { top = false; break; }
      if (!top) continue;
      const s = points[r * cols + c]!;
      found.push({ x: box.x0 + c * step, y: box.y0 + r * step, ground: s.ground!, top: s.top!, heightM: s.top! - s.ground!, crownM: crownFromHeight(h), src: s.src ?? null, growthM: s.growth ?? 0 });
    }
  found.sort((a, b) => b.heightM - a.heightM);
  const cell = 8, // >= the biggest crown radius
    hash = new Map<string, Tree[]>(),
    out: Tree[] = [];
  for (const t of found) {
    const cx = Math.floor(t.x / cell),
      cy = Math.floor(t.y / cell);
    let inside = false;
    for (let i = -1; i <= 1 && !inside; i++)
      for (let j = -1; j <= 1 && !inside; j++)
        for (const o of hash.get(`${cx + i},${cy + j}`) ?? []) if (Math.hypot(o.x - t.x, o.y - t.y) < o.crownM) inside = true;
    if (inside) continue;
    out.push(t);
    const k = `${cx},${cy}`;
    hash.set(k, [...(hash.get(k) ?? []), t]);
    if (out.length >= max) break;
  }
  return out;
}

/** The pilot's trees replace any found tree whose crown overlaps theirs. */
export function withMine(found: Tree[], mine: Tree[]): Tree[] {
  return [...mine, ...found.filter((t) => !mine.some((m) => Math.hypot(m.x - t.x, m.y - t.y) < m.crownM + t.crownM))];
}

/**
 * How far the flight line passes above the treetop (negative: below it), at its lowest within `reachM` of the crown's
 * edge, or null when the line doesn't come that close.
 */
export function pathGap(tree: Pick<Tree, "x" | "y" | "top" | "crownM">, path: Array<{ x: number; y: number; h: number }>, reachM: number): number | null {
  let gap: number | null = null;
  const limit = reachM + tree.crownM;
  for (let i = 0; i < path.length; i++) {
    const a = path[i],
      b = path[i + 1] ?? a,
      dx = b.x - a.x,
      dy = b.y - a.y,
      len2 = dx * dx + dy * dy;
    if (tree.x < Math.min(a.x, b.x) - limit || tree.x > Math.max(a.x, b.x) + limit || tree.y < Math.min(a.y, b.y) - limit || tree.y > Math.max(a.y, b.y) + limit) continue;
    // The part of the segment within reach is one stretch [t0, t1]; heights change linearly, so its lowest is an end.
    const ex = a.x - tree.x,
      ey = a.y - tree.y,
      c = ex * ex + ey * ey - limit * limit;
    let t0 = 0,
      t1 = 0;
    if (len2) {
      const half = (dx * ex + dy * ey) / len2,
        disc = half * half - c / len2;
      if (disc < 0) continue;
      t0 = Math.max(0, -half - Math.sqrt(disc));
      t1 = Math.min(1, -half + Math.sqrt(disc));
      if (t0 > t1) continue;
    } else if (c > 0) continue;
    for (const t of [t0, t1]) {
      const g = a.h + (b.h - a.h) * t - tree.top;
      if (gap == null || g < gap) gap = g;
    }
  }
  return gap;
}

/** below: the line is under the treetop. close: over it by less than the margin. */
export function clearanceOf(gap: number | null, marginM: number): Clearance {
  if (gap == null) return "none";
  return gap < 0 ? "below" : gap < marginM ? "close" : "clear";
}
