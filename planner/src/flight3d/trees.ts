// Trees for the 3D studio: treetops picked out of the surface heights (lidar top minus bare ground), the pilot's own
// trees on top, and how far the flight line passes above each one. Pure (no three.js), so tests can run it.
// Local metres: x east, y north, heights above home.
import { crownFromHeight } from "../core/trees";
import { canopyCell, canopyKey, type CanopyRaw } from "../core/ept";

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
  /**
   * Where the tree came from. measured: a treetop in a lidar point cloud the survey classed as vegetation, at its
   * measured spot and height. lidarObject: a measured point-cloud top (spot and height measured) in a survey that
   * doesn't class vegetation, so it may be a pole, wall or roof edge. guess: a bump in the lidar height raster, which
   * can be anything 3 m tall. Unset (old callers, the pilot's own) counts as guess unless `mine`.
   */
  kind?: "measured" | "lidarObject" | "guess";
  /** 0 to 1: how likely this is a tree of this height. Measured and the pilot's own are 1. */
  confidence?: number;
  /** Share of the crown disk at half the treetop's height or more (a real crown fills it, a wire or pole doesn't). */
  fill?: number;
  /** "YYYY-MM" (or "YYYY") the lidar was flown, for measured trees. */
  date?: string | null;
  /** Set when the lidar point cloud covers this spot and shows nothing 3 m tall there. */
  contradicted?: boolean;
}
export type Clearance = "clear" | "close" | "below" | "none";

/** Anything shorter than this isn't drawn as a tree (bushes, cars, sheds). */
export const MIN_TREE_HEIGHT_M = 3;
/** Most trees drawn at once (tallest first); every found tree up to MAX_TREES_COUNTED still counts in the checks. */
export const MAX_TREES_SHOWN = 20_000;
/** Most trees found and counted in one view: enough for a 3 x 3 km area of thick woods. */
export const MAX_TREES_COUNTED = 200_000;

/**
 * Treetops in a box, read every `step` metres: the highest point of each crown, tallest first. A point counts as a new
 * tree only if it's outside the crown of every taller tree already found (crown size from height, crownFromHeight).
 */
export function findTrees(
  sample: (x: number, y: number) => SurfacePoint,
  box: { x0: number; y0: number; x1: number; y1: number },
  step: number,
  max = MAX_TREES_COUNTED,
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
      let top = true, disk = 0, full = 0;
      for (let i = Math.max(0, r - w); i <= Math.min(rows - 1, r + w) && top; i++)
        for (let j = Math.max(0, c - w); j <= Math.min(cols - 1, c + w); j++) {
          if ((i - r) ** 2 + (j - c) ** 2 > w * w + 1) continue; // + 1: the diagonals count at w = 1
          const v = hs[i * cols + j];
          if (v > h) { top = false; break; }
          disk++;
          if (v >= h / 2) full++;
        }
      if (!top) continue;
      const s = points[r * cols + c]!;
      found.push({ x: box.x0 + c * step, y: box.y0 + r * step, ground: s.ground!, top: s.top!, heightM: s.top! - s.ground!, crownM: crownFromHeight(h), src: s.src ?? null, growthM: s.growth ?? 0, fill: disk ? full / disk : 0 });
    }
  return suppress(found, max);
}

/** Tallest first, drops any treetop inside a taller tree's crown, at most `max`. */
export function suppress(found: Tree[], max = MAX_TREES_COUNTED): Tree[] {
  found = [...found].sort((a, b) => b.heightM - a.heightM);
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

const clamp01 = (v: number) => Math.min(1, Math.max(0, v));
/** Crown shape score: a filled disk is 1, a wire (about 0.4 to 0.6 filled) or a pole (0.2) is low. */
const shapeOf = (fill: number | undefined) => clamp01(((fill ?? 0) - 0.35) / 0.45);

/**
 * How likely a tree is real and this tall, 0 to 1. Measured and the pilot's own trees are 1. A point-cloud top in a
 * survey without vegetation classes has a measured height, so 0.45 to 0.95 by crown shape. A height-raster bump is
 * 0.1 to 0.9 by crown shape (and height, for a crown), and at most 0.1 where the point cloud covers the spot and shows nothing tall.
 * Rules of thumb, not fitted to field checks (docs/OBSTACLE_HEIGHTS.md, Tree confidence).
 */
export function confidenceOf(t: Tree): number {
  if (t.mine || t.kind === "measured") return 1;
  const shape = shapeOf(t.fill);
  if (t.kind === "lidarObject") return Math.min(0.95, 0.45 + 0.5 * shape);
  // Height only counts with a crown: a tall wire or pole is still a wire or pole.
  const c = 0.1 + shape * (0.55 + 0.25 * clamp01((t.heightM - MIN_TREE_HEIGHT_M) / 7));
  return Math.round(100 * (t.contradicted ? Math.min(c, 0.1) : c)) / 100;
}

/** A canopy height model from a point cloud: 32 x 32 cells per block, NaN where no ground is known within 6 m. */
export interface Canopy {
  /** Cell size on the ground (metres) and in Web Mercator metres. */
  cellM: number;
  size: number;
  /** "bi/bj" -> canopy height above ground per cell, row j major (index (j - bj*32) * 32 + (i - bi*32)). */
  blocks: Map<string, Float32Array>;
  /** Treetops: cell, measured height above ground, crown fill, survey index, whether the survey classed it as vegetation. */
  tops: Array<{ i: number; j: number; heightM: number; crownM: number; fill: number; src: number; veg: boolean }>;
}
const B = 32;

/** Canopy height at a cell, NaN when not known. */
export function canopyAt(c: Canopy, i: number, j: number): number {
  const bi = Math.floor(i / B), bj = Math.floor(j / B);
  const b = c.blocks.get(`${bi}/${bj}`);
  return b ? b[(j - bj * B) * B + (i - bi * B)] : NaN;
}

/**
 * Canopy height model (highest return minus ground, per 2 m cell) and its treetops. Vegetation returns count where the
 * survey classes vegetation; elsewhere unclassified returns do (and those tops are lidarObject, not measured trees).
 * Ground is the cell's lowest ground return, else the mean of the nearest ring of cells with one (up to 3 cells out).
 */
export function canopyFrom(raw: CanopyRaw, size: number, cellM = 2, max = MAX_TREES_COUNTED): Canopy {
  const vegSrc = new Set(raw.vegSources);
  const groundAt = (i: number, j: number): number | null => {
    const g = raw.ground.get(canopyKey(i, j));
    if (g != null) return g;
    for (let r = 1; r <= 3; r++) {
      let sum = 0, n = 0;
      for (let a = -r; a <= r; a++) for (let b = -r; b <= r; b++) {
        if (Math.max(Math.abs(a), Math.abs(b)) !== r) continue;
        const v = raw.ground.get(canopyKey(i + a, j + b));
        if (v != null) { sum += v; n++; }
      }
      if (n) return sum / n;
    }
    return null;
  };
  const blocks = new Map<string, Float32Array>(), vegCell = new Map<number, [number, boolean]>();
  const keys = new Set<number>([...raw.veg.keys(), ...raw.other.keys(), ...raw.ground.keys()]);
  for (const k of keys) {
    const [i, j] = canopyCell(k);
    const g = groundAt(i, j);
    const v = raw.veg.get(k), u = raw.other.get(k);
    const top = v ?? (u && !vegSrc.has(u[1]) ? u : null);
    const bi = Math.floor(i / B), bj = Math.floor(j / B), bk = `${bi}/${bj}`;
    let blk = blocks.get(bk);
    if (!blk) blocks.set(bk, (blk = new Float32Array(B * B).fill(NaN)));
    blk[(j - bj * B) * B + (i - bi * B)] = g == null ? NaN : top ? Math.max(0, top[0] - g) : 0;
    if (top) vegCell.set(k, [top[1], !!v]);
  }
  const c: Canopy = { cellM, size, blocks, tops: [] };
  // Treetops block by block (padded by the widest crown), in cell-metres (x = i * cellM), kept where they fall inside.
  const found: Tree[] = [];
  const pad = 8;
  for (const bk of blocks.keys()) {
    const [bi, bj] = bk.split("/").map(Number);
    const x0 = bi * B * cellM, y0 = bj * B * cellM, x1 = x0 + (B - 1) * cellM, y1 = y0 + (B - 1) * cellM;
    const sample = (x: number, y: number): SurfacePoint => {
      const h = canopyAt(c, Math.round(x / cellM), Math.round(y / cellM));
      return Number.isFinite(h) ? { ground: 0, top: h } : { ground: null, top: null };
    };
    for (const t of findTrees(sample, { x0: x0 - pad, y0: y0 - pad, x1: x1 + pad, y1: y1 + pad }, cellM, Infinity))
      if (t.x >= x0 && t.x <= x1 && t.y >= y0 && t.y <= y1) found.push(t);
  }
  for (const t of suppress(found, max)) {
    const i = Math.round(t.x / cellM), j = Math.round(t.y / cellM), v = vegCell.get(canopyKey(i, j));
    if (v) c.tops.push({ i, j, heightM: t.heightM, crownM: t.crownM, fill: t.fill ?? 0, src: v[0], veg: v[1] });
  }
  return c;
}

/** The point cloud's tallest canopy within r metres of a spot (cell indexes in, NaN when none is known there). */
export function canopyNear(c: Canopy, i: number, j: number, rM: number): number {
  const w = Math.ceil(rM / c.cellM);
  let best = NaN;
  for (let a = -w; a <= w; a++) for (let b = -w; b <= w; b++) {
    if (a * a + b * b > w * w) continue;
    const h = canopyAt(c, i + a, j + b);
    if (Number.isFinite(h) && !(h <= best)) best = h;
  }
  return best;
}

/**
 * Point-cloud trees first; a height-raster guess is dropped where a point-cloud tree's crown overlaps it, and marked
 * contradicted where the point cloud covers it (`cloudHeight` not NaN) and shows nothing 3 m tall within its crown.
 * Every tree gets its confidence.
 */
export function mergeTrees(cloud: Tree[], guesses: Tree[], cloudHeight: (t: Tree) => number): Tree[] {
  const out = cloud.map((t) => ({ ...t, confidence: confidenceOf(t) }));
  // Hashed by two of the widest crowns, so tens of thousands of trees merge quickly.
  const cell = [...cloud, ...guesses].reduce((w, t) => Math.max(w, 2 * t.crownM), 16), hash = new Map<string, Tree[]>();
  for (const m of cloud) {
    const k = `${Math.floor(m.x / cell)},${Math.floor(m.y / cell)}`;
    hash.set(k, [...(hash.get(k) ?? []), m]);
  }
  const near = (g: Tree) => {
    const cx = Math.floor(g.x / cell), cy = Math.floor(g.y / cell);
    for (let i = -1; i <= 1; i++) for (let j = -1; j <= 1; j++)
      for (const m of hash.get(`${cx + i},${cy + j}`) ?? []) if (Math.hypot(m.x - g.x, m.y - g.y) < m.crownM + g.crownM) return true;
    return false;
  };
  for (const g of guesses) {
    if (near(g)) continue;
    const h = cloudHeight(g);
    const t: Tree = { ...g, kind: g.kind ?? "guess", contradicted: Number.isFinite(h) && h < MIN_TREE_HEIGHT_M };
    out.push({ ...t, confidence: confidenceOf(t) });
  }
  return out;
}

/** Trees shown at a least-confidence setting: measured and the pilot's own always. */
export const shownAt = (trees: Tree[], least: number) => trees.filter((t) => t.mine || t.kind === "measured" || (t.confidence ?? confidenceOf(t)) >= least);
