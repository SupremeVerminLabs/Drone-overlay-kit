// House roofs for the 3D view: flat, gabled, hipped, pyramid or lean-to, from the map's roof tags, else fitted to the
// lidar, else a guess for small houses. For looking only: the route checks keep using each building's top (heightM),
// which is the ridge, so a pitched roof never makes a building count as lower than it is. Pure (no three.js).
// Local metres: x east, y north.
export interface XY { x: number; y: number }

export type RoofShape = "flat" | "gabled" | "hipped" | "pyramidal" | "skillion";
/** Where a roof's shape came from: the map's roof:shape tag, the lidar, or a guess for a house with neither. */
export type RoofSource = "map" | "lidar" | "guess";
export interface Roof {
  shape: RoofShape;
  /** Height of the roof's lowest edge (the walls' top) and of its ridge, metres above the building's base. */
  eaveM: number;
  ridgeM: number;
  /** Ridge direction, radians from +x (east) toward +y (north). */
  angle: number;
  source: RoofSource;
  /** For a lidar fit: heights read, and how far they sit from the flat and the best pitched fit (RMS metres). */
  fit?: { n: number; flatRms: number; pitchedRms: number | null };
}
/** The map's roof tags for one building (OpenStreetMap roof:shape, roof:height, roof:orientation) and its building= value. */
export interface RoofTags {
  shape?: string;
  heightM?: number | null;
  across?: boolean;
  building?: string;
}
/** One flat face of a roof: its outline, and the roof's height above the base at each corner. */
export interface RoofFace { pts: XY[]; h: number[] }

/** OpenStreetMap roof:shape values drawn as the nearest of the five shapes here. */
const OSM_SHAPES: Record<string, RoofShape> = {
  flat: "flat", gabled: "gabled", hipped: "hipped", pyramidal: "pyramidal", skillion: "skillion", lean_to: "skillion",
  "half-hipped": "hipped", side_hipped: "hipped", gambrel: "gabled", saltbox: "gabled", round: "gabled", mansard: "hipped",
  dome: "pyramidal", onion: "pyramidal", cone: "pyramidal", side_half_hipped: "hipped",
};
/** building= values that are usually a house with a pitched roof (a guess, for looks only). */
const HOUSES = new Set(["house", "detached", "semidetached_house", "terrace", "bungalow", "residential", "farm", "cabin", "garage", "shed", "barn", "hut", "church", "chapel"]);
/** Biggest outline still guessed to be a house, square metres, and the guessed pitch (about 30 degrees). */
const HOUSE_MAX_AREA_M2 = 400;
/** A building=yes outline this small (square metres) is guessed to be a house too. */
const YES_HOUSE_MAX_M2 = 300;
const GUESS_PITCH = Math.tan((30 * Math.PI) / 180);
/** A guessed or tagged-only roof never takes more than this, nor leaves walls lower than WALL_MIN_M. */
const ROOF_MAX_M = 6;
const WALL_MIN_M = 2.4;

export function area(ring: XY[]): number {
  let a = 0;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) a += (ring[j].x + ring[i].x) * (ring[j].y - ring[i].y);
  return Math.abs(a) / 2;
}

/** The smallest rectangle round the outline: centre, long-axis angle, half length (along it) and half width. */
export function minRect(ring: XY[]): { cx: number; cy: number; angle: number; halfL: number; halfW: number } {
  const hull = convexHull(ring);
  let best = { cx: 0, cy: 0, angle: 0, halfL: 0, halfW: 0, a: Infinity };
  for (let i = 0; i < hull.length; i++) {
    const p = hull[i], q = hull[(i + 1) % hull.length], ang = Math.atan2(q.y - p.y, q.x - p.x);
    const c = Math.cos(ang), s = Math.sin(ang);
    let s0 = Infinity, s1 = -Infinity, t0 = Infinity, t1 = -Infinity;
    for (const h of hull) {
      const u = h.x * c + h.y * s, v = -h.x * s + h.y * c;
      s0 = Math.min(s0, u); s1 = Math.max(s1, u); t0 = Math.min(t0, v); t1 = Math.max(t1, v);
    }
    const a = (s1 - s0) * (t1 - t0);
    if (a < best.a - 1e-9) {
      const um = (s0 + s1) / 2, vm = (t0 + t1) / 2, long = s1 - s0 >= t1 - t0;
      best = { cx: um * c - vm * s, cy: um * s + vm * c, angle: long ? ang : ang + Math.PI / 2,
        halfL: Math.max(s1 - s0, t1 - t0) / 2, halfW: Math.min(s1 - s0, t1 - t0) / 2, a };
    }
  }
  const { a: _a, ...r } = best;
  return r;
}

function convexHull(pts: XY[]): XY[] {
  const p = [...pts].sort((a, b) => a.x - b.x || a.y - b.y);
  if (p.length < 3) return p;
  const cross = (o: XY, a: XY, b: XY) => (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x);
  const lo: XY[] = [], up: XY[] = [];
  for (const q of p) { while (lo.length >= 2 && cross(lo[lo.length - 2], lo[lo.length - 1], q) <= 0) lo.pop(); lo.push(q); }
  for (const q of [...p].reverse()) { while (up.length >= 2 && cross(up[up.length - 2], up[up.length - 1], q) <= 0) up.pop(); up.push(q); }
  return lo.slice(0, -1).concat(up.slice(0, -1));
}

/** The roof's shape alone, 0 at the eaves to 1 at the ridge, at (s, t) along and across the ridge. */
function rise(shape: RoofShape, s: number, t: number, L: number, W: number): number {
  const across = 1 - Math.abs(t) / W;
  if (shape === "gabled") return across;
  if (shape === "hipped") return Math.min(across, (L - Math.abs(s)) / W);
  if (shape === "pyramidal") return Math.min(across, 1 - Math.abs(s) / L);
  if (shape === "skillion") return (t + W) / (2 * W);
  return 1;
}

/** The convex flat faces of the roof over its rectangle, in (s, t) along and across the ridge. */
function regions(shape: RoofShape, L: number, W: number): Array<Array<[number, number]>> {
  const r = Math.max(0, L - W);
  if (shape === "gabled") return [[[-L, 0], [L, 0], [L, W], [-L, W]], [[-L, -W], [L, -W], [L, 0], [-L, 0]]];
  if (shape === "hipped")
    return [[[-r, 0], [r, 0], [L, W], [-L, W]], [[-L, -W], [L, -W], [r, 0], [-r, 0]], [[r, 0], [L, -W], [L, W]], [[-r, 0], [-L, W], [-L, -W]]];
  if (shape === "pyramidal") return [[[0, 0], [L, W], [-L, W]], [[0, 0], [-L, -W], [L, -W]], [[0, 0], [L, -W], [L, W]], [[0, 0], [-L, W], [-L, -W]]];
  return [[[-L, -W], [L, -W], [L, W], [-L, W]]];
}

/** Sutherland-Hodgman: the part of the outline inside one convex, anticlockwise region. */
function clip(subject: Array<[number, number]>, region: Array<[number, number]>): Array<[number, number]> {
  let out = subject;
  for (let i = 0; i < region.length && out.length; i++) {
    const a = region[i], b = region[(i + 1) % region.length];
    const side = (p: [number, number]) => (b[0] - a[0]) * (p[1] - a[1]) - (b[1] - a[1]) * (p[0] - a[0]);
    const inp = out;
    out = [];
    for (let k = 0; k < inp.length; k++) {
      const p = inp[k], q = inp[(k + 1) % inp.length], sp = side(p), sq = side(q);
      if (sp >= 0) out.push(p);
      if ((sp >= 0) !== (sq >= 0)) {
        const f = sp / (sp - sq);
        out.push([p[0] + (q[0] - p[0]) * f, p[1] + (q[1] - p[1]) * f]);
      }
    }
  }
  return out;
}

/** The roof over the outline: its faces, and the outline with a corner wherever a roof crease meets a wall. */
export function roofFaces(ring: XY[], roof: Roof): { faces: RoofFace[]; walls: Array<XY & { h: number }> } {
  const { cx, cy, halfL, halfW, angle } = minRect(ring);
  const c = Math.cos(roof.angle), s = Math.sin(roof.angle);
  // The ridge may run across the rectangle (roof:orientation=across): then its length and width swap.
  const along = Math.abs(Math.cos(roof.angle - angle)) > 0.5;
  const L = Math.max(0.01, along ? halfL : halfW), W = Math.max(0.01, along ? halfW : halfL);
  const toST = (p: XY): [number, number] => [(p.x - cx) * c + (p.y - cy) * s, -(p.x - cx) * s + (p.y - cy) * c];
  const toXY = ([u, v]: [number, number]): XY => ({ x: cx + u * c - v * s, y: cy + u * s + v * c });
  const height = ([u, v]: [number, number]) => roof.eaveM + (roof.ridgeM - roof.eaveM) * Math.max(0, Math.min(1, rise(roof.shape, u, v, L, W)));
  let st = ring.map(toST);
  if (signedArea(st) < 0) st = st.reverse();
  const faces: RoofFace[] = [];
  const regs = regions(roof.shape, L, W);
  for (const reg of regs) {
    const part = clip(st, reg);
    if (part.length >= 3 && Math.abs(signedArea(part)) > 1e-4) faces.push({ pts: part.map(toXY), h: part.map(height) });
  }
  // Walls: break each edge where it crosses a face boundary, so the wall top follows the roof exactly.
  const creases = regs.flatMap((r) => r.map((a, i) => [a, r[(i + 1) % r.length]] as const));
  const walls: Array<XY & { h: number }> = [];
  const ordered = signedArea(ring.map(toST)) < 0 ? [...ring.map(toST)].reverse() : ring.map(toST);
  for (let i = 0; i < ordered.length; i++) {
    const p = ordered[i], q = ordered[(i + 1) % ordered.length], cuts = [0];
    for (const [a, b] of creases) {
      const f = cross(p, q, a, b);
      if (f != null && f > 1e-6 && f < 1 - 1e-6) cuts.push(f);
    }
    cuts.sort((x, y) => x - y);
    for (const [k, f] of cuts.entries()) {
      if (k && f - cuts[k - 1] < 1e-6) continue;
      const m: [number, number] = [p[0] + (q[0] - p[0]) * f, p[1] + (q[1] - p[1]) * f];
      walls.push({ ...toXY(m), h: height(m) });
    }
  }
  return { faces, walls };
}

function signedArea(p: Array<[number, number]>): number {
  let a = 0;
  for (let i = 0, j = p.length - 1; i < p.length; j = i++) a += (p[j][0] - p[i][0]) * (p[j][1] + p[i][1]);
  return a / 2;
}
/** Where along p->q the segment a-b crosses it (0..1), or null. */
function cross(p: [number, number], q: [number, number], a: readonly [number, number], b: readonly [number, number]): number | null {
  const rx = q[0] - p[0], ry = q[1] - p[1], sx = b[0] - a[0], sy = b[1] - a[1], d = rx * sy - ry * sx;
  if (Math.abs(d) < 1e-12) return null;
  const f = ((a[0] - p[0]) * sy - (a[1] - p[1]) * sx) / d, g = ((a[0] - p[0]) * ry - (a[1] - p[1]) * rx) / d;
  return g >= -1e-9 && g <= 1 + 1e-9 ? f : null;
}

/**
 * The roof for one building of `heightM` (its top, as the route checks use it). Tags first; then the lidar heights
 * inside the outline (`heights(x, y)`: surface above the base, or null), fitted to each shape by least squares with the
 * worst fifth dropped (an overhanging tree); then, for a small house with neither, a 30 degree gable; else flat.
 */
export function chooseRoof(ring: XY[], heightM: number, tags: RoofTags = {}, heights?: (x: number, y: number) => number | null): Roof {
  const rect = minRect(ring), flat: Roof = { shape: "flat", eaveM: heightM, ridgeM: heightM, angle: rect.angle, source: "guess" };
  const turned = tags.across && (tags.shape === "gabled" || tags.shape === "skillion" || tags.shape === "lean_to");
  const angle = turned ? rect.angle + Math.PI / 2 : rect.angle;
  const most = Math.max(0, Math.min(ROOF_MAX_M, heightM - WALL_MIN_M));
  const tagged = tags.shape ? OSM_SHAPES[tags.shape] : undefined;
  if (tagged) {
    const run = (tagged === "skillion" ? 2 : 1) * (turned ? rect.halfL : rect.halfW);
    const r = Math.min(heightM - WALL_MIN_M, tags.heightM ?? Math.min(most, run * GUESS_PITCH));
    return tagged === "flat" || r <= 0.3 ? { ...flat, source: "map" } : { shape: tagged, eaveM: heightM - r, ridgeM: heightM, angle, source: "map" };
  }
  if (heights) {
    const fit = fitRoof(ring, heightM, rect, heights);
    if (fit) return fit;
  }
  // building=yes is most US outlines: guess a house only at a house's size.
  const a = area(ring), houseSized = tags.building === "yes" && a >= 40 && a <= YES_HOUSE_MAX_M2;
  if (tags.building && (HOUSES.has(tags.building) || houseSized) && a <= HOUSE_MAX_AREA_M2 && most > 0.5) {
    const r = Math.min(most, rect.halfW * GUESS_PITCH);
    return { shape: "gabled", eaveM: heightM - r, ridgeM: heightM, angle: rect.angle, source: "guess" };
  }
  return flat;
}

/** At least this many lidar heights inside the outline to tell a pitched roof from a flat one. */
const MIN_SAMPLES = 12;

function fitRoof(ring: XY[], heightM: number, rect: ReturnType<typeof minRect>, heights: (x: number, y: number) => number | null): Roof | null {
  const step = Math.max(0.7, Math.min(2, Math.sqrt(area(ring) / 150)));
  const pts: Array<{ s: number; t: number; z: number }> = [], inset = Math.min(1.2, rect.halfW * 0.3);
  const c = Math.cos(rect.angle), s = Math.sin(rect.angle);
  for (let u = -rect.halfL + step / 2; u < rect.halfL; u += step)
    for (let v = -rect.halfW + step / 2; v < rect.halfW; v += step) {
      const x = rect.cx + u * c - v * s, y = rect.cy + u * s + v * c;
      // Keep off the edges: a 2 m lidar cell there is partly ground or a neighbouring tree.
      if (!insideRing({ x, y }, ring) || edgeDistance({ x, y }, ring) < inset) continue;
      const z = heights(x, y);
      if (z != null && Number.isFinite(z)) pts.push({ s: u, t: v, z });
    }
  if (pts.length < MIN_SAMPLES) return null;
  const L = rect.halfL, W = rect.halfW;
  // Each shape with its ridge along the rectangle, and turned a quarter (and, for a lean-to, either way down).
  const tries: Array<{ shape: RoofShape; turn: number }> = [
    { shape: "flat", turn: 0 }, { shape: "gabled", turn: 0 }, { shape: "gabled", turn: 1 }, { shape: "hipped", turn: 0 },
    { shape: "pyramidal", turn: 0 }, ...[0, 1, 2, 3].map((turn) => ({ shape: "skillion" as const, turn })),
  ];
  let best: { shape: RoofShape; turn: number; a: number; b: number; rms: number } | null = null, flatRms = Infinity;
  for (const k of tries) {
    const f = (p: { s: number; t: number }) => {
      if (k.shape === "flat") return 0;
      const [u, v] = [[p.s, p.t], [p.t, -p.s], [-p.s, -p.t], [-p.t, p.s]][k.turn];
      return k.turn % 2 ? rise(k.shape, u, v, W, L) : rise(k.shape, u, v, L, W);
    };
    let fit = line(pts.map(f), pts.map((p) => p.z));
    // Drop the worst fifth (an overhanging tree, a chimney) and fit again.
    const res = pts.map((p) => Math.abs(p.z - fit.a - fit.b * f(p)));
    const cut = [...res].sort((x, y) => x - y)[Math.floor(res.length * 0.8)];
    const keep = pts.filter((_, i) => res[i] <= cut);
    fit = line(keep.map(f), keep.map((p) => p.z));
    const rms = Math.sqrt(keep.reduce((m, p) => m + (p.z - fit.a - fit.b * f(p)) ** 2, 0) / keep.length);
    if (k.shape === "flat") flatRms = rms;
    else if (fit.b > 0 && (!best || rms < best.rms)) best = { ...k, ...fit, rms };
  }
  // A pitched roof only when it fits clearly better than flat; small rises read as flat.
  const fit = { n: pts.length, flatRms: round(flatRms), pitchedRms: best ? round(best.rms) : null };
  const flat: Roof = { shape: "flat", eaveM: heightM, ridgeM: heightM, angle: rect.angle, source: "lidar", fit };
  // US houses are nearly all pitched, so a house-sized outline needs less to tip it.
  if (!best || best.b < 1 || best.rms > flatRms * (area(ring) <= HOUSE_MAX_AREA_M2 ? 0.85 : 0.7)) return flat;
  const r = Math.min(best.b, heightM - WALL_MIN_M, ROOF_MAX_M * 2);
  if (r <= 0.5) return flat;
  return { shape: best.shape, eaveM: heightM - r, ridgeM: heightM, angle: rect.angle + (best.turn * Math.PI) / 2, source: "lidar", fit };
}

const round = (v: number) => Math.round(v * 100) / 100;

/** Least squares z = a + b f. */
function line(f: number[], z: number[]): { a: number; b: number } {
  const n = f.length, mf = f.reduce((m, v) => m + v, 0) / n, mz = z.reduce((m, v) => m + v, 0) / n;
  let sff = 0, sfz = 0;
  for (let i = 0; i < n; i++) (sff += (f[i] - mf) ** 2), (sfz += (f[i] - mf) * (z[i] - mz));
  const b = sff > 1e-9 ? sfz / sff : 0;
  return { a: mz - b * mf, b };
}

function edgeDistance(p: XY, ring: XY[]): number {
  let d = Infinity;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const a = ring[j], b = ring[i], dx = b.x - a.x, dy = b.y - a.y, l = dx * dx + dy * dy;
    const f = l ? Math.max(0, Math.min(1, ((p.x - a.x) * dx + (p.y - a.y) * dy) / l)) : 0;
    d = Math.min(d, Math.hypot(p.x - a.x - f * dx, p.y - a.y - f * dy));
  }
  return d;
}

function insideRing(p: XY, ring: XY[]): boolean {
  let hit = false;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const a = ring[i], b = ring[j];
    if (a.y > p.y !== b.y > p.y && p.x < ((b.x - a.x) * (p.y - a.y)) / (b.y - a.y) + a.x) hit = !hit;
  }
  return hit;
}
