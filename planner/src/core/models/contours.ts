// Models, contour lines: height lines from a model's top surface, its ground-classified points or the step 5 ground,
// saved as a DXF drawing (CAD, QGIS) and a KML file (Google Earth). Pure, no DOM.
// Heights are averaged onto a grid, lightly smoothed, then traced with marching squares through the cell centres.
// Gaps stay gaps: a line stops where the grid has no data and nothing is filled in across a hole.
import type { LatLon } from "../types";
import { escapeXml } from "../kml";
import type { PointCloud } from "./pointCloud";
import type { GroundGrid } from "./ground";

/** Heights on a regular grid in the model frame. Row 0 is the south edge; z is absolute metres, NaN where empty. */
export interface HeightGrid { x0: number; y0: number; cols: number; rows: number; cellM: number; z: Float32Array }

export interface ContourLine { level: number; index: boolean; closed: boolean; pts: Array<[number, number]> }

export interface ContourResult { lines: ContourLine[]; levels: number; cellM: number; minZ: number; maxZ: number; cut: boolean }

export type HeightUnit = "m" | "ft";

/** International foot. */
export const M_PER_FT = 0.3048;

/** Most cells a grid gets, so a big site stays quick. */
export const MAX_CONTOUR_CELLS = 600_000;
/** Most lines traced, so a tiny interval on a rough surface can't run away. */
export const MAX_CONTOUR_LINES = 20_000;
/** Every this many-th line is an index line (drawn thicker, its own layer). */
export const INDEX_EVERY = 5;

/** Grid of mean heights from the cloud's points (all of them, or only class 2 = ground). */
export function cloudGrid(c: PointCloud, onlyGround: boolean): HeightGrid | { error: string } {
  // Bounds are absolute; the grid is in the frame (relative to the cloud's origin, like xyz).
  const b = { minX: c.bounds.minX - c.origin[0], minY: c.bounds.minY - c.origin[1], maxX: c.bounds.maxX - c.origin[0], maxY: c.bounds.maxY - c.origin[1] };
  let n = 0;
  for (let i = 0; i < c.count; i++) if (!onlyGround || c.cls?.[i] === 2) n++;
  if (n < 16) return { error: onlyGround ? "This model has no points marked as ground." : "This model has too few points for contour lines." };
  const w = Math.max(b.maxX - b.minX, 0.01), h = Math.max(b.maxY - b.minY, 0.01);
  // About three points a cell, at least 0.5 m: finer than that only traces noise.
  const cellM = Math.round(Math.max(0.5, Math.sqrt((3 * w * h) / n), Math.sqrt((w * h) / MAX_CONTOUR_CELLS)) * 100) / 100;
  const cols = Math.max(2, Math.ceil(w / cellM)), rows = Math.max(2, Math.ceil(h / cellM));
  const sum = new Float64Array(cols * rows), num = new Uint32Array(cols * rows);
  for (let i = 0; i < c.count; i++) {
    if (onlyGround && c.cls?.[i] !== 2) continue;
    const col = Math.floor((c.xyz[i * 3] - b.minX) / cellM), row = Math.floor((c.xyz[i * 3 + 1] - b.minY) / cellM);
    if (col < 0 || row < 0 || col >= cols || row >= rows) continue;
    sum[row * cols + col] += c.xyz[i * 3 + 2] + c.origin[2];
    num[row * cols + col]++;
  }
  const z = new Float32Array(cols * rows);
  for (let k = 0; k < z.length; k++) z[k] = num[k] ? sum[k] / num[k] : NaN;
  return { x0: b.minX, y0: b.minY, cols, rows, cellM, z };
}

/** The step 5 ground grid (rows from the north, heights above the frame origin) as a HeightGrid. */
export function groundToGrid(g: GroundGrid, originZ: number): HeightGrid {
  const z = new Float32Array(g.cols * g.rows);
  for (let r = 0; r < g.rows; r++) for (let c = 0; c < g.cols; c++) z[r * g.cols + c] = g.heights[(g.rows - 1 - r) * g.cols + c] + originZ;
  return { x0: g.originX, y0: g.originY - g.rows * g.cellM, cols: g.cols, rows: g.rows, cellM: g.cellM, z };
}

/** NaN-aware 3 x 3 mean, `passes` times. Empty cells stay empty. */
export function smooth(g: HeightGrid, passes: number): HeightGrid {
  let z = g.z;
  for (let p = 0; p < passes; p++) {
    const out = new Float32Array(z.length);
    for (let r = 0; r < g.rows; r++) for (let c = 0; c < g.cols; c++) {
      const k = r * g.cols + c;
      if (Number.isNaN(z[k])) { out[k] = NaN; continue; }
      let s = 0, n = 0;
      for (let dr = -1; dr <= 1; dr++) for (let dc = -1; dc <= 1; dc++) {
        const rr = r + dr, cc = c + dc;
        if (rr < 0 || cc < 0 || rr >= g.rows || cc >= g.cols) continue;
        const v = z[rr * g.cols + cc];
        if (!Number.isNaN(v)) { s += v; n++; }
      }
      out[k] = s / n;
    }
    z = out;
  }
  return { ...g, z };
}

/** Interval in metres for a choice made in feet or metres. */
export const intervalM = (v: number, unit: HeightUnit) => (unit === "ft" ? v * M_PER_FT : v);

// Marching squares cases (corners above the level: 1 = south-west, 2 = south-east, 4 = north-east, 8 = north-west).
// Edges: 0 south, 1 east, 2 north, 3 west. Saddles (5, 10) are decided by the square's mean.
const CASES: number[][][] = [[], [[3, 0]], [[0, 1]], [[3, 1]], [[1, 2]], [], [[0, 2]], [[3, 2]], [[3, 2]], [[0, 2]], [], [[1, 2]], [[3, 1]], [[0, 1]], [[3, 0]], []];

/** Traces lines every intervalM (absolute heights that are whole multiples of it). */
export function traceContours(g: HeightGrid, intervalMetres: number): ContourResult {
  if (!(intervalMetres > 0)) throw new Error("The interval has to be above zero.");
  const { cols, rows, z } = g;
  let minZ = Infinity, maxZ = -Infinity;
  for (const v of z) if (!Number.isNaN(v)) { if (v < minZ) minZ = v; if (v > maxZ) maxZ = v; }
  const empty: ContourResult = { lines: [], levels: 0, cellM: g.cellM, minZ, maxZ, cut: false };
  if (!Number.isFinite(minZ)) return empty;
  const lo = Math.ceil(minZ / intervalMetres), hi = Math.floor(maxZ / intervalMetres);
  if (hi < lo) return empty;
  const nodeX = (c: number) => g.x0 + (c + 0.5) * g.cellM, nodeY = (r: number) => g.y0 + (r + 0.5) * g.cellM;
  // Per level: segments as pairs of edge ids, with each edge's crossing point.
  const segs = new Map<number, number[]>(), pts = new Map<number, Map<number, [number, number]>>();
  for (let r = 0; r + 1 < rows; r++) for (let c = 0; c + 1 < cols; c++) {
    const a = z[r * cols + c], b = z[r * cols + c + 1], d = z[(r + 1) * cols + c], e = z[(r + 1) * cols + c + 1];
    if (Number.isNaN(a) || Number.isNaN(b) || Number.isNaN(d) || Number.isNaN(e)) continue;
    const sqLo = Math.ceil(Math.min(a, b, d, e) / intervalMetres), sqHi = Math.floor(Math.max(a, b, d, e) / intervalMetres);
    for (let li = Math.max(sqLo, lo); li <= Math.min(sqHi, hi); li++) {
      const L = li * intervalMetres;
      const kind = (a >= L ? 1 : 0) | (b >= L ? 2 : 0) | (e >= L ? 4 : 0) | (d >= L ? 8 : 0);
      if (kind === 0 || kind === 15) continue;
      const mid = (a + b + d + e) / 4 >= L;
      const pairs = kind === 5 ? (mid ? [[0, 1], [3, 2]] : [[3, 0], [1, 2]]) : kind === 10 ? (mid ? [[3, 0], [1, 2]] : [[0, 1], [3, 2]]) : CASES[kind];
      let list = segs.get(li), at = pts.get(li);
      if (!list) { list = []; segs.set(li, list); at = new Map(); pts.set(li, at); }
      for (const [p, q] of pairs) {
        const ids = [p, q].map((edge) => {
          // Edge ids: south/north edges are horizontal (row-major id * 2), west/east vertical (id * 2 + 1).
          const id = edge === 0 ? (r * cols + c) * 2 : edge === 2 ? ((r + 1) * cols + c) * 2 : edge === 3 ? (r * cols + c) * 2 + 1 : (r * cols + c + 1) * 2 + 1;
          if (!at!.has(id)) {
            const [v0, v1, x0, y0, x1, y1] = edge === 0 ? [a, b, nodeX(c), nodeY(r), nodeX(c + 1), nodeY(r)]
              : edge === 2 ? [d, e, nodeX(c), nodeY(r + 1), nodeX(c + 1), nodeY(r + 1)]
              : edge === 3 ? [a, d, nodeX(c), nodeY(r), nodeX(c), nodeY(r + 1)]
              : [b, e, nodeX(c + 1), nodeY(r), nodeX(c + 1), nodeY(r + 1)];
            const t = (L - v0) / (v1 - v0);
            at!.set(id, [x0 + t * (x1 - x0), y0 + t * (y1 - y0)]);
          }
          return id;
        });
        list.push(ids[0], ids[1]);
      }
    }
  }
  const lines: ContourLine[] = [];
  let cut = false;
  const minLen = 5 * g.cellM, tol = g.cellM / 4;
  for (const li of [...segs.keys()].sort((x, y) => x - y)) {
    const list = segs.get(li)!, at = pts.get(li)!;
    const byEdge = new Map<number, number[]>();
    for (let s = 0; s < list.length; s += 2) for (const id of [list[s], list[s + 1]]) {
      const v = byEdge.get(id);
      if (v) v.push(s); else byEdge.set(id, [s]);
    }
    const used = new Uint8Array(list.length / 2);
    const other = (s: number, id: number) => (list[s] === id ? list[s + 1] : list[s]);
    const next = (id: number) => (byEdge.get(id) ?? []).find((s) => !used[s / 2]);
    for (let s0 = 0; s0 < list.length; s0 += 2) {
      if (used[s0 / 2]) continue;
      // Walk back to an open end (or all the way round a loop), then forwards.
      used[s0 / 2] = 1;
      const chain = [list[s0], list[s0 + 1]];
      for (let s = next(chain[chain.length - 1]); s != null; s = next(chain[chain.length - 1])) { used[s / 2] = 1; chain.push(other(s, chain[chain.length - 1])); }
      for (let s = next(chain[0]); s != null; s = next(chain[0])) { used[s / 2] = 1; chain.unshift(other(s, chain[0])); }
      const closed = chain.length > 3 && chain[0] === chain[chain.length - 1];
      const line = simplify(chain.map((id) => at.get(id)!), tol);
      if (length(line) < minLen) continue;
      if (lines.length >= MAX_CONTOUR_LINES) { cut = true; break; }
      lines.push({ level: li * intervalMetres, index: li % INDEX_EVERY === 0, closed, pts: line });
    }
    if (cut) break;
  }
  return { lines, levels: hi - lo + 1, cellM: g.cellM, minZ, maxZ, cut };
}

function length(p: Array<[number, number]>): number {
  let s = 0;
  for (let i = 1; i < p.length; i++) s += Math.hypot(p[i][0] - p[i - 1][0], p[i][1] - p[i - 1][1]);
  return s;
}

/** Douglas-Peucker: drops points within tol of the straight line between the ones kept. */
function simplify(p: Array<[number, number]>, tol: number): Array<[number, number]> {
  if (p.length < 3) return p;
  const keep = new Uint8Array(p.length);
  keep[0] = keep[p.length - 1] = 1;
  const stack: Array<[number, number]> = [[0, p.length - 1]];
  while (stack.length) {
    const [i, j] = stack.pop()!;
    const [ax, ay] = p[i], [bx, by] = p[j], len = Math.hypot(bx - ax, by - ay);
    let far = -1, best = tol;
    for (let k = i + 1; k < j; k++) {
      const d = len ? Math.abs((bx - ax) * (ay - p[k][1]) - (ax - p[k][0]) * (by - ay)) / len : Math.hypot(p[k][0] - ax, p[k][1] - ay);
      if (d > best) { best = d; far = k; }
    }
    if (far > 0) { keep[far] = 1; stack.push([i, far], [far, j]); }
  }
  return p.filter((_, k) => keep[k]);
}

/** A height for labels: in feet or metres. */
export const fmtLevel = (m: number, unit: HeightUnit) => (unit === "ft" ? `${+(m / M_PER_FT).toFixed(2)} ft` : `${+m.toFixed(2)} m`);

/**
 * DXF (R12, read by AutoCAD, QGIS, LibreCAD): one 2D polyline per line at its height, on layers CONTOUR and
 * CONTOUR_INDEX. x, y are the frame plus offset (the map grid's easting/northing for a placed model) and heights are
 * absolute, all in metres.
 */
export function contoursDxf(r: ContourResult, offset: [number, number], notes: string[]): string {
  const out: string[] = [];
  const g = (code: number, v: string | number) => out.push(String(code), String(v));
  for (const n of notes) g(999, n.replace(/[\r\n]+/g, " "));
  g(0, "SECTION"); g(2, "ENTITIES");
  for (const l of r.lines) {
    const layer = l.index ? "CONTOUR_INDEX" : "CONTOUR", z = l.level.toFixed(3);
    g(0, "POLYLINE"); g(8, layer); g(66, 1); g(10, 0); g(20, 0); g(30, z); g(70, l.closed ? 1 : 0);
    const pts = l.closed ? l.pts.slice(0, -1) : l.pts;
    for (const [x, y] of pts) { g(0, "VERTEX"); g(8, layer); g(10, (x + offset[0]).toFixed(3)); g(20, (y + offset[1]).toFixed(3)); g(30, z); }
    g(0, "SEQEND"); g(8, layer);
  }
  g(0, "ENDSEC"); g(0, "EOF");
  return out.join("\r\n") + "\r\n";
}

/** KML for Google Earth: lines on the ground, named by height in the chosen unit. */
export function contoursKml(r: ContourResult, toLatLon: (x: number, y: number) => LatLon | null, unit: HeightUnit, name: string): string {
  const marks: string[] = [];
  for (const l of r.lines) {
    const coords = l.pts.map(([x, y]) => toLatLon(x, y)).filter((p): p is LatLon => !!p).map((p) => `${p.lon.toFixed(7)},${p.lat.toFixed(7)},0`).join(" ");
    if (!coords) continue;
    marks.push(`<Placemark><name>${escapeXml(fmtLevel(l.level, unit))}</name><styleUrl>#${l.index ? "index" : "line"}</styleUrl><LineString><tessellate>1</tessellate><altitudeMode>clampToGround</altitudeMode><coordinates>${coords}</coordinates></LineString></Placemark>`);
  }
  return `<?xml version="1.0" encoding="UTF-8"?>\n<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>${escapeXml(name)}</name>`
    + `<Style id="line"><LineStyle><color>ff3c8cd2</color><width>1</width></LineStyle></Style>`
    + `<Style id="index"><LineStyle><color>ff1450a0</color><width>2.5</width></LineStyle></Style>`
    + `${marks.join("\n")}</Document></kml>\n`;
}
