// Line of sight for the 3D studio: where along the flight the drone would be hidden from the pilot by hills, trees,
// buildings or towers, and a nearby place to stand that sees more of it. Pure (no three.js), so tests can run it.
// Local metres: x east, y north, heights above home. Everything is drawn into one height grid (ground, then the top
// of whatever stands on it), and a sight line is blocked where it passes below that top.
import type { SurfacePoint, Tree } from "./trees";
import { inside, type Structure } from "./structures";

/** Pilot's eyes above the ground they stand on. */
export const EYE_M = 1.5;
export type Blocker = "hill" | "tree" | "building" | "tower";
const KINDS: Blocker[] = ["hill", "tree", "building", "tower"];

export interface SightGrid {
  x0: number;
  y0: number;
  step: number;
  cols: number;
  rows: number;
  /** Ground above home; NaN where unknown. */
  ground: Float32Array;
  /** Top of whatever stands there (>= ground); NaN where the ground is unknown. */
  top: Float32Array;
  /** Index into KINDS of what sets `top`. */
  kind: Uint8Array;
}

export interface P { x: number; y: number; h: number }

/** The height grid over a box: ground from `sample`, then trees (crowns counted solid), buildings and towers. */
export function sightGrid(
  sample: (x: number, y: number) => SurfacePoint,
  box: { x0: number; y0: number; x1: number; y1: number },
  step: number,
  trees: Tree[],
  structures: Structure[],
): SightGrid {
  const cols = Math.max(1, Math.floor((box.x1 - box.x0) / step) + 1),
    rows = Math.max(1, Math.floor((box.y1 - box.y0) / step) + 1),
    ground = new Float32Array(cols * rows),
    top = new Float32Array(cols * rows),
    kind = new Uint8Array(cols * rows);
  for (let r = 0; r < rows; r++)
    for (let c = 0; c < cols; c++) {
      const g = sample(box.x0 + c * step, box.y0 + r * step).ground;
      ground[r * cols + c] = top[r * cols + c] = g ?? NaN;
    }
  const g: SightGrid = { x0: box.x0, y0: box.y0, step, cols, rows, ground, top, kind };
  const raise = (cx: number, cy: number, reach: number, h: number, k: number, keep: (x: number, y: number) => boolean) => {
    const c0 = Math.max(0, Math.floor((cx - reach - g.x0) / step)), c1 = Math.min(cols - 1, Math.ceil((cx + reach - g.x0) / step)),
      r0 = Math.max(0, Math.floor((cy - reach - g.y0) / step)), r1 = Math.min(rows - 1, Math.ceil((cy + reach - g.y0) / step));
    for (let r = r0; r <= r1; r++)
      for (let c = c0; c <= c1; c++) {
        const i = r * cols + c;
        if (!(top[i] < h) || !keep(g.x0 + c * step, g.y0 + r * step)) continue; // NaN (unknown ground) stays unknown
        top[i] = h;
        kind[i] = k;
      }
  };
  // At least half a cell, so a thin tower or small crown still lands in one.
  const half = step / 2;
  for (const t of trees) {
    const reach = Math.max(t.crownM, half);
    raise(t.x, t.y, reach, t.top, 1, (x, y) => Math.hypot(x - t.x, y - t.y) <= reach);
  }
  for (const s of structures) {
    // shortcut: power line wires aren't counted (too thin to hide a drone); poles drawn as part of a line aren't either.
    if (s.shape === "line") continue;
    const tops = s.pts.map((_, i) => (s.grounds[i] ?? 0) + s.heightM);
    if (s.shape === "polygon") {
      const xs = s.pts.map((p) => p.x), ys = s.pts.map((p) => p.y),
        cx = (Math.min(...xs) + Math.max(...xs)) / 2, cy = (Math.min(...ys) + Math.max(...ys)) / 2,
        reach = Math.max(half, (Math.max(...xs) - Math.min(...xs)) / 2, (Math.max(...ys) - Math.min(...ys)) / 2);
      const small = reach <= half;
      raise(cx, cy, reach, Math.max(...tops), 2, (x, y) => small || inside({ x, y }, s.pts));
    } else
      s.pts.forEach((p, i) => {
        const reach = Math.max(1.5, half);
        raise(p.x, p.y, reach, tops[i], s.kind === "building" ? 2 : 3, (x, y) => Math.hypot(x - p.x, y - p.y) <= reach);
      });
  }
  return g;
}

function cell(g: SightGrid, x: number, y: number): number {
  const c = Math.round((x - g.x0) / g.step), r = Math.round((y - g.y0) / g.step);
  return c < 0 || r < 0 || c >= g.cols || r >= g.rows ? -1 : r * g.cols + c;
}

/** Ground at a point, or null when unknown or outside the grid. */
export function groundAt(g: SightGrid, x: number, y: number): number | null {
  const i = cell(g, x, y);
  return i < 0 || Number.isNaN(g.ground[i]) ? null : g.ground[i];
}

/**
 * What hides `p` from `eye`, or null when the line between them is clear. The first 3 m from the eye are skipped (a
 * pilot steps out from under a branch) and so is the last 1 m (the drone sits over what it is over). Unknown ground
 * doesn't block.
 */
export function blocked(g: SightGrid, eye: P, p: P): Blocker | null {
  const dx = p.x - eye.x, dy = p.y - eye.y, len = Math.hypot(dx, dy);
  if (len < 4) return null;
  const n = Math.ceil(len / (g.step / 2));
  for (let k = 1; k < n; k++) {
    const u = k / n, d = u * len;
    if (d < 3 || len - d < 1) continue;
    const i = cell(g, eye.x + dx * u, eye.y + dy * u);
    if (i < 0) continue;
    if (eye.h + (p.h - eye.h) * u < g.top[i]) return KINDS[g.kind[i]];
  }
  return null;
}

/** Points along a path every `everyM` metres (and its corners), each with the distance flown so far. */
export function along(path: P[], everyM: number): Array<P & { d: number }> {
  const out: Array<P & { d: number }> = [];
  let d = 0;
  for (let i = 0; i < path.length; i++) {
    const a = path[i], b = path[i + 1];
    out.push({ x: a.x, y: a.y, h: a.h, d });
    if (!b) break;
    const len = Math.hypot(b.x - a.x, b.y - a.y, b.h - a.h), n = Math.floor(len / everyM);
    for (let k = 1; k < n; k++) {
      const u = k / n;
      out.push({ x: a.x + (b.x - a.x) * u, y: a.y + (b.y - a.y) * u, h: a.h + (b.h - a.h) * u, d: d + len * u });
    }
    d += len;
  }
  return out;
}

export interface Stretch { from: number; to: number; by: Blocker; pts: P[] }
export interface View {
  /** Share of the path's length in view, 0–1. */
  share: number;
  /** Total path length, metres. */
  lengthM: number;
  /** Hidden stretches in order; `by` is what hides most of it. */
  hidden: Stretch[];
}

/** How much of the path `eye` sees, and the stretches it doesn't. */
export function viewFrom(g: SightGrid, eye: P, pts: Array<P & { d: number }>): View {
  const lengthM = pts.at(-1)?.d ?? 0, hidden: Stretch[] = [];
  let seen = 0, run: { pts: Array<P & { d: number }>; by: Blocker[] } | null = null;
  const close = () => {
    if (!run) return;
    const counts = new Map<Blocker, number>();
    for (const b of run.by) counts.set(b, (counts.get(b) ?? 0) + 1);
    const by = [...counts].sort((a, b) => b[1] - a[1])[0][0];
    hidden.push({ from: run.pts[0].d, to: run.pts.at(-1)!.d, by, pts: run.pts });
    run = null;
  };
  pts.forEach((p, i) => {
    const b = blocked(g, eye, p), next = pts[i + 1], prev = pts[i - 1];
    // Each point stands for half the distance to each neighbour.
    const w = ((next ? next.d - p.d : 0) + (prev ? p.d - prev.d : 0)) / 2;
    if (!b) { seen += w; close(); return; }
    if (!run) run = { pts: prev ? [prev] : [], by: [] }; // start at the last spot in view so the shading meets the line
    run.pts.push(p);
    run.by.push(b);
  });
  close();
  return { share: lengthM > 0 ? seen / lengthM : pts.length && !blocked(g, eye, pts[0]) ? 1 : 0, lengthM, hidden };
}

/** Nothing stands within a cell of here (not under a crown, in a building or against a wall). */
function open(g: SightGrid, x: number, y: number): boolean {
  for (let j = -1; j <= 1; j++)
    for (let k = -1; k <= 1; k++) {
      const i = cell(g, x + k * g.step, y + j * g.step);
      if (i >= 0 && g.top[i] > g.ground[i] + 0.5) return false;
    }
  return true;
}

export interface Spot { x: number; y: number; ground: number; share: number }

/**
 * The place within `radiusM` of `home`, on open ground (not under a crown or in a building), that sees the most of
 * the path; nearer wins a tie. Null when nowhere has known ground.
 */
export function bestSpot(g: SightGrid, home: { x: number; y: number }, pts: Array<P & { d: number }>, radiusM = 150, stepM = 10): Spot | null {
  let best: Spot | null = null, bestD = Infinity;
  for (let y = -radiusM; y <= radiusM; y += stepM)
    for (let x = -radiusM; x <= radiusM; x += stepM) {
      const d = Math.hypot(x, y);
      if (d > radiusM) continue;
      const px = home.x + x, py = home.y + y, i = cell(g, px, py);
      if (i < 0 || Number.isNaN(g.ground[i]) || !open(g, px, py)) continue;
      const share = viewFrom(g, { x: px, y: py, h: g.ground[i] + EYE_M }, pts).share;
      if (!best || share > best.share + 1e-9 || (Math.abs(share - best.share) <= 1e-9 && d < bestD)) {
        best = { x: px, y: py, ground: g.ground[i], share };
        bestD = d;
      }
    }
  return best;
}

/** "40 m north-east". */
export function direction(dx: number, dy: number): string {
  const names = ["north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"];
  const deg = ((Math.atan2(dx, dy) * 180) / Math.PI + 360) % 360;
  return `${Math.round(Math.hypot(dx, dy))} m ${names[Math.round(deg / 45) % 8]}`;
}
