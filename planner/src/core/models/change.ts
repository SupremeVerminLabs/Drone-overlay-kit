// Models, change between two visits: lay an earlier model of the same site under a later one and show where the top
// surface rose (growth, new piles, fill) or dropped (felled trees, dug-out or hauled-away material). Pure, no DOM.
//  - Both models must sit on the same UTM map reference; a model with no map reference can't be placed by position.
//  - Each model becomes a top-surface grid (mean height of its points per cell) over the area both cover. Cells
//    either model has no points in stay gaps; nothing is filled in.
//  - GPS-scaled models of two visits are often a metre or two apart sideways and several metres apart in height.
//    So, when asked, the later grid is moved sideways (whole cells up to MAX_SHIFT_M, then quarter cells) to the place
//    where the two agree best, and levelled by the middle difference. Both rest on one assumption, said out loud in the UI: most of
//    the area didn't change.
import type { PointCloud } from "./pointCloud";

export const MAX_SHIFT_M = 3;
const MAX_CHANGE_CELLS = 250_000;
const FIT_SAMPLE = 20_000;

export interface ChangeOptions {
  /** Differences smaller than this count as unchanged (metres). */
  thresholdM: number;
  /** Move the later model sideways to where the two agree best. */
  fitShift: boolean;
  /** Take out the middle height difference (for models whose heights don't share a reference). */
  level: boolean;
}

export interface ChangeResult {
  cols: number; rows: number; cellM: number;
  /** Map position (UTM metres) of the grid's south-west corner. */
  x0: number; y0: number;
  /** Later minus earlier, metres, row by row from the south edge; NaN where either has no data. */
  diff: Float32Array;
  /** How far the later model was moved to line up (metres east, north), and how much was taken off its heights. */
  shift: { x: number; y: number };
  levelM: number;
  /** Typical mismatch where nothing changed (robust spread of the differences), metres. */
  noiseM: number;
  thresholdM: number;
  sharedM2: number;
  raisedM2: number; loweredM2: number;
  raisedM3: number; loweredM3: number;
  /** Biggest rise and drop seen (metres). */
  maxRiseM: number; maxDropM: number;
}

type Utm = Extract<NonNullable<PointCloud["crs"]>, { kind: "utm" }>;

/** Why two models can't be compared by position, or null when they can. */
export function changeProblem(earlier: PointCloud, later: PointCloud): string | null {
  const a = earlier.crs, b = later.crs;
  if (a?.kind !== "utm" || b?.kind !== "utm") return "Both models need a map reference (UTM) to be laid over each other. A model scaled without GPS or control can't be placed by position.";
  if (!sameUtm(a, b)) return `The two models use different map references (${a.label} and ${b.label}), so they can't be laid over each other here.`;
  const o = overlap(earlier, later);
  if (!o) return "The two models don't cover any of the same ground.";
  return null;
}

const sameUtm = (a: Utm, b: Utm) => a.zone === b.zone && a.south === b.south && a.datum === b.datum;

function overlap(a: PointCloud, b: PointCloud): { x0: number; y0: number; x1: number; y1: number } | null {
  const x0 = Math.max(a.bounds.minX, b.bounds.minX), y0 = Math.max(a.bounds.minY, b.bounds.minY);
  const x1 = Math.min(a.bounds.maxX, b.bounds.maxX), y1 = Math.min(a.bounds.maxY, b.bounds.maxY);
  return x1 - x0 > 1 && y1 - y0 > 1 ? { x0, y0, x1, y1 } : null;
}

function pointsIn(c: PointCloud, box: { x0: number; y0: number; x1: number; y1: number }): number {
  let n = 0;
  for (let i = 0; i < c.count; i++) {
    const x = c.xyz[i * 3] + c.origin[0], y = c.xyz[i * 3 + 1] + c.origin[1];
    if (x >= box.x0 && x <= box.x1 && y >= box.y0 && y <= box.y1) n++;
  }
  return n;
}

/** Mean height per cell (absolute metres), NaN where the model has no points. */
function topGrid(c: PointCloud, x0: number, y0: number, cols: number, rows: number, cellM: number): Float32Array {
  const sum = new Float64Array(cols * rows), num = new Uint32Array(cols * rows);
  for (let i = 0; i < c.count; i++) {
    const col = Math.floor((c.xyz[i * 3] + c.origin[0] - x0) / cellM), row = Math.floor((c.xyz[i * 3 + 1] + c.origin[1] - y0) / cellM);
    if (col < 0 || row < 0 || col >= cols || row >= rows) continue;
    sum[row * cols + col] += c.xyz[i * 3 + 2] + c.origin[2];
    num[row * cols + col]++;
  }
  const out = new Float32Array(cols * rows);
  for (let k = 0; k < out.length; k++) out[k] = num[k] ? sum[k] / num[k] : NaN;
  return out;
}

function median(v: Float32Array): number {
  if (!v.length) return NaN;
  const s = v.slice().sort();
  const m = s.length >> 1;
  return s.length % 2 ? s[m] : (s[m - 1] + s[m]) / 2;
}

/**
 * Middle difference and robust spread (1.4826 x median absolute deviation) of later - earlier at a shift, and a fit
 * score: the mean mismatch, each cell capped at 1 m. The spread ignores walls and tree edges that miss each other;
 * the score doesn't, while real change (a new pile) can only add 1 m a cell to it.
 */
function agreement(a: Float32Array, b: Float32Array, cols: number, rows: number, dc: number, dr: number, sample: Int32Array | null): { mid: number; spread: number; score: number; n: number } {
  const d: number[] = [];
  const at = (k: number) => {
    const r = Math.floor(k / cols), c = k % cols, rb = r + dr, cb = c + dc;
    if (rb < 0 || cb < 0 || rb >= rows || cb >= cols) return;
    const za = a[k], zb = b[rb * cols + cb];
    if (!Number.isNaN(za) && !Number.isNaN(zb)) d.push(zb - za);
  };
  if (sample) for (const k of sample) at(k); else for (let k = 0; k < a.length; k++) at(k);
  const f = Float32Array.from(d), mid = median(f);
  let score = 0;
  for (const x of f) score += Math.min(1, Math.abs(x - mid));
  return { mid, spread: 1.4826 * median(f.map((x) => Math.abs(x - mid))), score: score / Math.max(1, f.length), n: f.length };
}

export function compareModels(earlier: PointCloud, later: PointCloud, opts: ChangeOptions): ChangeResult | { error: string } {
  const problem = changeProblem(earlier, later);
  if (problem) return { error: problem };
  const box = overlap(earlier, later)!;
  const w = box.x1 - box.x0, h = box.y1 - box.y0;
  const n = Math.max(1, Math.min(pointsIn(earlier, box), pointsIn(later, box)));
  // About two points a cell in the sparser model, never under 0.25 m or over MAX_CHANGE_CELLS cells.
  const cellM = Math.round(Math.max(0.25, Math.sqrt((2 * w * h) / n), Math.sqrt((w * h) / MAX_CHANGE_CELLS)) * 100) / 100;
  const cols = Math.ceil(w / cellM), rows = Math.ceil(h / cellM);
  const a = topGrid(earlier, box.x0, box.y0, cols, rows, cellM);

  // The later grid is read with its corner moved by (sx, sy), so a feature at earlier (x, y) meets later (x + sx, y + sy).
  let sx = 0, sy = 0, b = topGrid(later, box.x0, box.y0, cols, rows, cellM);
  if (opts.fitShift) {
    const steps = Math.min(12, Math.floor(MAX_SHIFT_M / cellM));
    const filled: number[] = [];
    for (let k = 0; k < a.length; k++) if (!Number.isNaN(a[k])) filled.push(k);
    const every = Math.max(1, Math.floor(filled.length / FIT_SAMPLE));
    const sample = Int32Array.from(filled.filter((_, i) => i % every === 0));
    let best = agreement(a, b, cols, rows, 0, 0, sample).score, dc = 0, dr = 0;
    for (let r = -steps; r <= steps; r++) for (let c = -steps; c <= steps; c++) {
      if (!r && !c) continue;
      const g = agreement(a, b, cols, rows, c, r, sample);
      // Ask for a clear gain over staying put, and enough overlap left, so noise doesn't move the model.
      if (g.n > sample.length * 0.5 && g.score < best * 0.97) { best = g.score; dc = c; dr = r; }
    }
    // Then within the cell, in quarter-cell steps, by reading the later model again with its grid moved.
    sx = dc * cellM; sy = dr * cellM;
    let fine = { x: sx, y: sy, grid: (dc || dr) ? topGrid(later, box.x0 + sx, box.y0 + sy, cols, rows, cellM) : b };
    if (dc || dr) best = agreement(a, fine.grid, cols, rows, 0, 0, sample).score;
    for (let fy = -2; fy <= 2; fy++) for (let fx = -2; fx <= 2; fx++) {
      if (!fx && !fy) continue;
      const x = sx + (fx * cellM) / 4, y = sy + (fy * cellM) / 4, grid = topGrid(later, box.x0 + x, box.y0 + y, cols, rows, cellM);
      const g = agreement(a, grid, cols, rows, 0, 0, sample);
      if (g.n > sample.length * 0.5 && g.score < best * 0.97) { best = g.score; fine = { x, y, grid }; }
    }
    sx = fine.x; sy = fine.y; b = fine.grid;
  }
  const all = agreement(a, b, cols, rows, 0, 0, null);
  if (!all.n) return { error: "The two models have no cells with heights in common." };
  const levelM = opts.level ? all.mid : 0;

  const diff = new Float32Array(cols * rows).fill(NaN), cell2 = cellM * cellM, t = opts.thresholdM;
  let shared = 0, raised = 0, lowered = 0, up = 0, down = 0, maxRise = 0, maxDrop = 0;
  for (let k = 0; k < a.length; k++) {
    const za = a[k], zb = b[k];
    if (Number.isNaN(za) || Number.isNaN(zb)) continue;
    const d = zb - za - levelM;
    diff[k] = d;
    shared++;
    if (d > t) { raised++; up += d; maxRise = Math.max(maxRise, d); }
    else if (d < -t) { lowered++; down -= d; maxDrop = Math.max(maxDrop, -d); }
  }
  return {
    cols, rows, cellM, x0: box.x0, y0: box.y0, diff,
    // The later model sat (sx, sy) off, so it was moved back by that much.
    shift: { x: -sx, y: -sy }, levelM,
    noiseM: all.spread, thresholdM: t,
    sharedM2: shared * cell2, raisedM2: raised * cell2, loweredM2: lowered * cell2, raisedM3: up * cell2, loweredM3: down * cell2,
    maxRiseM: maxRise, maxDropM: maxDrop,
  };
}

/** One-line verdict for the change, in plain words. */
export function changeHeadline(r: ChangeResult): string {
  const big = Math.max(r.raisedM2, r.loweredM2) / Math.max(1, r.sharedM2);
  if (big < 0.01) return "Almost nothing changed between the two visits.";
  const parts: string[] = [];
  if (r.raisedM2 >= r.sharedM2 * 0.005) parts.push(`${Math.round((r.raisedM2 / r.sharedM2) * 100)}% of the shared area rose`);
  if (r.loweredM2 >= r.sharedM2 * 0.005) parts.push(`${Math.round((r.loweredM2 / r.sharedM2) * 100)}% dropped`);
  return `${parts.join(" and ")} by more than the limit.`.replace(/^./, (c) => c.toUpperCase());
}

/** RGBA picture of the change, north up: blue rose, red dropped, grey unchanged, clear where there's no data. */
export function changePixels(r: ChangeResult, fullM = Math.max(1, r.thresholdM * 6)): Uint8ClampedArray {
  const px = new Uint8ClampedArray(r.cols * r.rows * 4);
  for (let row = 0; row < r.rows; row++) for (let c = 0; c < r.cols; c++) {
    const d = r.diff[row * r.cols + c], o = ((r.rows - 1 - row) * r.cols + c) * 4;
    if (Number.isNaN(d)) continue;
    let rgb: [number, number, number];
    if (Math.abs(d) <= r.thresholdM) rgb = [150, 150, 150];
    else {
      const s = Math.min(1, (Math.abs(d) - r.thresholdM) / Math.max(1e-6, fullM - r.thresholdM));
      rgb = d > 0 ? [Math.round(150 - 120 * s), Math.round(170 - 100 * s), 255] : [255, Math.round(170 - 120 * s), Math.round(150 - 110 * s)];
    }
    px.set([rgb[0], rgb[1], rgb[2], 255], o);
  }
  return px;
}
