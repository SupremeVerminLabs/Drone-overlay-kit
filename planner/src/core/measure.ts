// Measuring on a 3D model (the Models point viewer and the Flight studio): straight and level distance, height
// difference, outline area, and pile volume above a base through the outline's corners. Pure, no DOM.
// Positions are local metres: x east, y north, z up. Gaps in the data stay gaps: a volume says how much of the
// outline had no surface under it instead of guessing what was there.

export interface P3 { x: number; y: number; z: number }

/** Height of the model's top surface at a spot, or null where it has nothing. */
export type Surface = (x: number, y: number) => number | null;

export function lineFacts(a: P3, b: P3): { straightM: number; levelM: number; riseM: number } {
  const levelM = Math.hypot(b.x - a.x, b.y - a.y), riseM = b.z - a.z;
  return { straightM: Math.hypot(levelM, riseM), levelM, riseM };
}

/** Area as seen from straight above, and the perimeter along the ground (closing edge included). */
export function outlineFacts(pts: P3[]): { areaM2: number; perimeterM: number } {
  let twice = 0, perimeterM = 0;
  pts.forEach((p, i) => {
    const q = pts[(i + 1) % pts.length];
    twice += p.x * q.y - q.x * p.y;
    if (pts.length > 1) perimeterM += lineFacts(p, q).straightM;
  });
  return { areaM2: Math.abs(twice) / 2, perimeterM };
}

export function insideOutline(x: number, y: number, pts: { x: number; y: number }[]): boolean {
  let inside = false;
  for (let i = 0, j = pts.length - 1; i < pts.length; j = i++) {
    const a = pts[i], b = pts[j];
    if (a.y > y !== b.y > y && x < ((b.x - a.x) * (y - a.y)) / (b.y - a.y) + a.x) inside = !inside;
  }
  return inside;
}

/** The base under a pile: the flat or tilted plane that best fits the outline's corners (least squares). */
export function basePlane(pts: P3[]): (x: number, y: number) => number {
  const n = pts.length, mx = pts.reduce((s, p) => s + p.x, 0) / n, my = pts.reduce((s, p) => s + p.y, 0) / n, mz = pts.reduce((s, p) => s + p.z, 0) / n;
  let sxx = 0, sxy = 0, syy = 0, sxz = 0, syz = 0;
  for (const p of pts) {
    const dx = p.x - mx, dy = p.y - my, dz = p.z - mz;
    sxx += dx * dx; sxy += dx * dy; syy += dy * dy; sxz += dx * dz; syz += dy * dz;
  }
  const det = sxx * syy - sxy * sxy;
  // Corners all on one line can't hold up a tilted plane: use their average height, level.
  if (Math.abs(det) < 1e-9 * Math.max(1, sxx * syy)) return () => mz;
  const b = (sxz * syy - syz * sxy) / det, c = (syz * sxx - sxz * sxy) / det;
  return (x, y) => mz + b * (x - mx) + c * (y - my);
}

export interface Volume {
  /** Above the base (the pile). */
  fillM3: number;
  /** Below the base (a dip or a hole inside the outline). */
  cutM3: number;
  areaM2: number;
  /** Share of the outline (0..1) where the surface had a height. The rest isn't counted. */
  coveredShare: number;
  cellM: number;
}

/** Most cells a volume sums, so a big outline on a fine surface stays quick. */
export const MAX_CELLS = 250_000;

/** Volume between the surface and the base plane through the outline's corners, summed on a grid of cellM squares. */
export function pileVolume(outline: P3[], surface: Surface, cellM: number): Volume {
  if (outline.length < 3) throw new Error("A volume needs at least three corners.");
  const { areaM2 } = outlineFacts(outline);
  const xs = outline.map((p) => p.x), ys = outline.map((p) => p.y);
  const x0 = Math.min(...xs), x1 = Math.max(...xs), y0 = Math.min(...ys), y1 = Math.max(...ys);
  cellM = Math.max(cellM, Math.sqrt(((x1 - x0) * (y1 - y0)) / MAX_CELLS), 1e-3);
  const base = basePlane(outline), cell2 = cellM * cellM;
  let fill = 0, cut = 0, inCells = 0, withData = 0;
  for (let y = y0 + cellM / 2; y < y1; y += cellM)
    for (let x = x0 + cellM / 2; x < x1; x += cellM) {
      if (!insideOutline(x, y, outline)) continue;
      inCells++;
      const z = surface(x, y);
      if (z == null || !Number.isFinite(z)) continue;
      withData++;
      const d = z - base(x, y);
      if (d > 0) fill += d * cell2;
      else cut -= d * cell2;
    }
  return { fillM3: fill, cutM3: cut, areaM2, coveredShare: inCells ? withData / inCells : 0, cellM };
}

/**
 * A top surface from points (x, y, z triples, local metres) over a box: the average height of the points in each
 * cell, nothing where a cell has no points. The cell size follows how close the points are, so it isn't finer than
 * the data. Points outside the box, or outside [zLow, zHigh] (the viewer's height clip), are left out.
 */
export function pointSurface(
  xyz: Float32Array, count: number, box: { x0: number; y0: number; x1: number; y1: number },
  zLow = -Infinity, zHigh = Infinity,
): { surface: Surface; cellM: number; points: number } {
  let n = 0;
  const inBox = (i: number) => {
    const x = xyz[i * 3], y = xyz[i * 3 + 1], z = xyz[i * 3 + 2];
    return x >= box.x0 && x <= box.x1 && y >= box.y0 && y <= box.y1 && z >= zLow && z <= zHigh;
  };
  for (let i = 0; i < count; i++) if (inBox(i)) n++;
  const w = Math.max(1e-3, box.x1 - box.x0), h = Math.max(1e-3, box.y1 - box.y0);
  // About two points a cell where the points are even; never more than MAX_CELLS cells.
  const cellM = Math.max(Math.sqrt((2 * w * h) / Math.max(1, n)), Math.sqrt((w * h) / MAX_CELLS), 1e-3);
  const cols = Math.ceil(w / cellM) + 1, rows = Math.ceil(h / cellM) + 1;
  const sum = new Float64Array(cols * rows), num = new Uint32Array(cols * rows);
  for (let i = 0; i < count; i++) {
    if (!inBox(i)) continue;
    const k = Math.floor((xyz[i * 3 + 1] - box.y0) / cellM) * cols + Math.floor((xyz[i * 3] - box.x0) / cellM);
    sum[k] += xyz[i * 3 + 2];
    num[k]++;
  }
  const surface: Surface = (x, y) => {
    const c = Math.floor((x - box.x0) / cellM), r = Math.floor((y - box.y0) / cellM);
    if (c < 0 || r < 0 || c >= cols || r >= rows) return null;
    const k = r * cols + c;
    return num[k] ? sum[k] / num[k] : null;
  };
  return { surface, cellM, points: n };
}

/** The box around an outline, a little bigger so its corners have surface around them. */
export function outlineBox(pts: P3[], padM = 0.5): { x0: number; y0: number; x1: number; y1: number } {
  const xs = pts.map((p) => p.x), ys = pts.map((p) => p.y);
  return { x0: Math.min(...xs) - padM, y0: Math.min(...ys) - padM, x1: Math.max(...xs) + padM, y1: Math.max(...ys) + padM };
}

// ------------------------------------------------------------------------------------------------- wording

const M_FT = 3.28084;
export type Units = "real" | "model";

/** A length in feet with metres, or in the model's own units when it has no real scale. */
export function fmtLength(m: number, u: Units): string {
  if (u === "model") return `${m.toFixed(2)} model units`;
  return `${(m * M_FT).toLocaleString("en-US", { maximumFractionDigits: 1, minimumFractionDigits: 1 })} ft (${m.toFixed(2)} m)`;
}

export function fmtArea(m2: number, u: Units): string {
  if (u === "model") return `${m2.toFixed(2)} square model units`;
  const ft2 = m2 * M_FT * M_FT, acres = m2 / 4046.8564224;
  return `${Math.round(ft2).toLocaleString("en-US")} sq ft${acres >= 0.1 ? `, ${acres.toFixed(2)} acres` : ""} (${m2.toFixed(1)} m²)`;
}

export function fmtVolume(m3: number, u: Units): string {
  if (u === "model") return `${m3.toFixed(2)} cubic model units`;
  return `${(m3 * 1.30795062).toLocaleString("en-US", { maximumFractionDigits: 1, minimumFractionDigits: 1 })} cu yd (${m3.toFixed(1)} m³)`;
}

export type Tool = "distance" | "height" | "area" | "volume";

/** The result lines for a finished measurement. */
export function describe(tool: Tool, pts: P3[], u: Units, surface?: { surface: Surface; cellM: number }): string[] {
  if (tool === "distance" || tool === "height") {
    if (pts.length < 2) return [];
    const f = lineFacts(pts[0], pts[1]);
    const rise = `The second point is ${fmtLength(Math.abs(f.riseM), u)} ${f.riseM >= 0 ? "higher" : "lower"}.`;
    return tool === "height"
      ? [`Height difference: ${fmtLength(Math.abs(f.riseM), u)}.`, `Level distance between them: ${fmtLength(f.levelM, u)}.`]
      : [`Straight line: ${fmtLength(f.straightM, u)}.`, `Level (map) distance: ${fmtLength(f.levelM, u)}.`, rise];
  }
  if (pts.length < 3) return [];
  const o = outlineFacts(pts);
  if (tool === "area") return [`Area from above: ${fmtArea(o.areaM2, u)}.`, `Around the edge: ${fmtLength(o.perimeterM, u)}.`];
  if (!surface) return [];
  const v = pileVolume(pts, surface.surface, surface.cellM);
  const lines = [`Pile above the base: ${fmtVolume(v.fillM3, u)}.`];
  if (v.cutM3 > 0.02 * Math.max(v.fillM3, 1e-9)) lines.push(`Dips below the base inside the outline: ${fmtVolume(v.cutM3, u)}. Net ${fmtVolume(v.fillM3 - v.cutM3, u)}.`);
  lines.push(`Base: a plane through your ${pts.length} corners, so click the corners where the pile meets the ground.`);
  lines.push(`Footprint ${fmtArea(v.areaM2, u)}, summed in ${fmtLength(v.cellM, u)} squares.`);
  if (v.coveredShare < 0.98)
    lines.push(`${Math.round((1 - v.coveredShare) * 100)}% of the outline has no surface in the model, and that part isn't counted, so the real pile is likely bigger.`);
  return lines;
}
