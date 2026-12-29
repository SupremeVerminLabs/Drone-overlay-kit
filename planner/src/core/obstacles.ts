// Checks the route against known obstacles (power lines, towers, tall buildings) from OpenStreetMap and the FAA,
// on top of the ground check in heights.ts. Each obstacle the route comes too close to is reported once, at its worst
// spot, and the user can override any of them after checking it themselves.
import type { ElevationFn, LatLon, RouteWaypoint, Warning } from "./types";
import type { Obstacle, ObstacleCheckOptions, ObstacleConflict, ObstacleKind, ObstacleSource } from "./obstacleTypes";
import { EARTH_R, distanceM, rad } from "./geo";
import { fmtHeight, LEGAL_MAX_AGL_M } from "./warnings";

/** 30 m sideways, 15 m above the top. */
export const DEFAULT_OBSTACLE_OPTIONS: ObstacleCheckOptions = { horizontalBufferM: 30, verticalClearanceM: 15, overrides: [] };

/** Each leg is checked every this many metres, plus both ends. */
export const OBSTACLE_SAMPLE_STEP_M = 5;

/** Size of one square of the lookup grid, degrees (about 280 m north-south). */
const CELL_DEG = 0.0025;
/** Shapes covering more squares than this are just checked against every leg. */
const MAX_CELLS_PER_SHAPE = 2500;

const KX_PER_DEG = rad(1) * EARTH_R;

interface Prepared {
  ob: Obstacle;
  /** 0 point, 1 line, 2 polygon. */
  shape: 0 | 1 | 2;
  pts: LatLon[];
  minLat: number; maxLat: number; minLon: number; maxLon: number;
  /** Lines only: [minLat, maxLat, minLon, maxLon] for each segment. */
  seg?: Float64Array;
  /** Points only: ground height under it, looked up once. undefined = not looked up yet. */
  ground?: number | null;
  /** This obstacle's sideways buffer, metres (opts.bufferFor, never under the global buffer). */
  buf: number;
}

function prepare(ob: Obstacle): Prepared | null {
  const g = ob.geometry;
  const pts = g.type === "point" ? [g.p] : g.type === "line" ? g.pts : g.ring;
  const good = pts.filter((p) => p && Number.isFinite(p.lat) && Number.isFinite(p.lon));
  if (good.length === 0 || !Number.isFinite(ob.heightM)) return null;
  let shape: 0 | 1 | 2 = g.type === "point" ? 0 : g.type === "line" ? 1 : 2;
  if (good.length === 1) shape = 0;
  else if (shape === 2 && good.length < 3) shape = 1;
  let minLat = Infinity, maxLat = -Infinity, minLon = Infinity, maxLon = -Infinity;
  for (const p of good) {
    minLat = Math.min(minLat, p.lat); maxLat = Math.max(maxLat, p.lat);
    minLon = Math.min(minLon, p.lon); maxLon = Math.max(maxLon, p.lon);
  }
  const out: Prepared = { ob, shape, pts: good, minLat, maxLat, minLon, maxLon, buf: 0 };
  if (shape === 1) {
    const seg = new Float64Array((good.length - 1) * 4);
    for (let i = 0; i + 1 < good.length; i++) {
      const a = good[i], b = good[i + 1];
      seg[i * 4] = Math.min(a.lat, b.lat); seg[i * 4 + 1] = Math.max(a.lat, b.lat);
      seg[i * 4 + 2] = Math.min(a.lon, b.lon); seg[i * 4 + 3] = Math.max(a.lon, b.lon);
    }
    out.seg = seg;
  }
  return out;
}

const cellKey = (ix: number, iy: number) => (ix + 100000) * 1e6 + (iy + 100000);
const cellOf = (deg: number) => Math.floor(deg / CELL_DEG);

/** A coarse grid so each leg only looks at obstacles near it. */
class Grid {
  private cells = new Map<number, number[]>();
  readonly everywhere: number[] = [];

  add(i: number, minLat: number, maxLat: number, minLon: number, maxLon: number, allowBig: boolean): void {
    const x0 = cellOf(minLon), x1 = cellOf(maxLon), y0 = cellOf(minLat), y1 = cellOf(maxLat);
    if ((x1 - x0 + 1) * (y1 - y0 + 1) > MAX_CELLS_PER_SHAPE) {
      if (allowBig && !this.everywhere.includes(i)) this.everywhere.push(i);
      return;
    }
    for (let x = x0; x <= x1; x++) for (let y = y0; y <= y1; y++) {
      const k = cellKey(x, y);
      const list = this.cells.get(k);
      if (list) { if (list[list.length - 1] !== i) list.push(i); } else this.cells.set(k, [i]);
    }
  }

  /** Calls fn for every obstacle index stored in squares touching the box (may repeat). Returns false if the box is huge. */
  query(minLat: number, maxLat: number, minLon: number, maxLon: number, fn: (i: number) => void): boolean {
    const x0 = cellOf(minLon), x1 = cellOf(maxLon), y0 = cellOf(minLat), y1 = cellOf(maxLat);
    if ((x1 - x0 + 1) * (y1 - y0 + 1) > 40000) return false;
    for (let x = x0; x <= x1; x++) for (let y = y0; y <= y1; y++) {
      const list = this.cells.get(cellKey(x, y));
      if (list) for (const i of list) fn(i);
    }
    for (const i of this.everywhere) fn(i);
    return true;
  }
}

function buildGrid(prep: Prepared[]): Grid {
  const grid = new Grid();
  prep.forEach((p, i) => {
    if (p.shape === 1 && p.seg) {
      const s = p.seg;
      for (let k = 0; k < s.length; k += 4) grid.add(i, s[k], s[k + 1], s[k + 2], s[k + 3], true);
    } else grid.add(i, p.minLat, p.maxLat, p.minLon, p.maxLon, true);
  });
  return grid;
}

/** Shortest distance from (px, py) to the segment (ax, ay)-(bx, by); writes the nearest point into near. */
function segDist(px: number, py: number, ax: number, ay: number, bx: number, by: number, near: Float64Array): number {
  const dx = bx - ax, dy = by - ay;
  const len2 = dx * dx + dy * dy;
  let t = len2 > 0 ? ((px - ax) * dx + (py - ay) * dy) / len2 : 0;
  if (t < 0) t = 0; else if (t > 1) t = 1;
  const nx = ax + dx * t, ny = ay + dy * t;
  near[0] = nx; near[1] = ny;
  return Math.hypot(px - nx, py - ny);
}

function insideRing(px: number, py: number, xs: Float64Array, ys: Float64Array): boolean {
  let inside = false;
  for (let i = 0, j = xs.length - 1; i < xs.length; j = i++) {
    if (ys[i] > py !== ys[j] > py && px < ((xs[j] - xs[i]) * (py - ys[i])) / (ys[j] - ys[i]) + xs[i]) inside = !inside;
  }
  return inside;
}

/** One obstacle's shape in flat metres around a leg's start, cut down to the parts near the leg. */
interface LocalShape { p: Prepared; xs: Float64Array; ys: Float64Array; /** Lines: pairs of indices into xs/ys. */ segs?: number[] }

interface Node { p: LatLon; altM: number; index: number }

interface Best {
  conflict: ObstacleConflict;
  legKeys: Set<string>;
}

const okNum = (v: number | null | undefined): v is number => v != null && Number.isFinite(v);

/**
 * Finds every obstacle the route passes too close to: within opts.horizontalBufferM sideways and less than
 * opts.verticalClearanceM above its top. Each leg (takeoff to spot 1, then spot to spot) is checked every 5 m.
 *
 * Heights: the drone's height above sea level is takeoffGroundM plus the planned height above takeoff (altM), blended
 * in a straight line along each leg. An obstacle's top is the FAA's top-above-sea-level when given, else the ground
 * under the obstacle plus its height, else the takeoff ground plus its height. When takeoffGroundM is null (ground
 * heights not loaded) everything is compared as height above the takeoff point, as if the ground were flat at the
 * takeoff's level.
 *
 * The takeoff leg assumes the pilot climbs straight up to spot 1's height first, then flies across, so spot 1's height
 * is used along the whole leg. Obstacles right next to the takeoff point get their own "near takeoff" entry
 * (fromIndex and toIndex -1) unless the takeoff leg already reports them.
 *
 * Returns one conflict per obstacle, at its worst spot, sorted along the route.
 */
export function checkObstacles(
  route: RouteWaypoint[],
  takeoff: LatLon | null,
  elev: ElevationFn | null,
  takeoffGroundM: number | null,
  obstacles: Obstacle[],
  opts: ObstacleCheckOptions,
): ObstacleConflict[] {
  if (obstacles.length === 0 || (route.length === 0 && !takeoff)) return [];
  const buffer = Math.max(0, opts.horizontalBufferM);
  const clearance = opts.verticalClearanceM;
  const overrides = new Set(opts.overrides ?? []);
  const underLines = opts.underLines ?? {};
  const tg = okNum(takeoffGroundM) ? takeoffGroundM : null;
  const ground = (p: LatLon): number | null => {
    if (!elev) return null;
    const g = elev(p);
    return okNum(g) ? g : null;
  };

  const prep: Prepared[] = [];
  for (const ob of obstacles) {
    const p = prepare(ob);
    if (!p) continue;
    // A wider buffer for some obstacles (a power line's keep-out bubble), never narrower than the global one.
    const own = opts.bufferFor ? opts.bufferFor(ob) : buffer;
    p.buf = Number.isFinite(own) ? Math.max(buffer, own) : buffer;
    prep.push(p);
  }
  if (prep.length === 0) return [];
  /** The widest buffer: how far around each leg to look. */
  const maxBuffer = prep.reduce((m, p) => Math.max(m, p.buf), buffer);
  const grid = buildGrid(prep);
  const stamp = new Int32Array(prep.length);
  let stampId = 0;

  const nodes: Node[] = route.map((w, i) => ({ p: { lat: w.lat, lon: w.lon }, altM: w.altM, index: i }));
  if (takeoff) nodes.unshift({ p: takeoff, altM: 0, index: -1 });

  const best = new Map<string, Best>();
  const near = new Float64Array(2);
  const tmp = new Float64Array(2);

  /** Obstacle top relative to the same zero as the drone's height (sea level, or the takeoff point when tg is null). */
  // Set by topOf: the ground under the obstacle wasn't known, so its top was placed at the takeoff's ground level and
  // could really be higher. Such an obstacle within the buffer is always reported (it can't be shown to be clear).
  let topGroundUnknown = false;
  const topOf = (p: Prepared, nearPt: LatLon): number => {
    topGroundUnknown = false;
    if (tg == null) return p.ob.heightM;
    if (okNum(p.ob.topMslM)) return p.ob.topMslM;
    let g: number | null;
    if (p.shape === 0) {
      if (p.ground === undefined) p.ground = ground(p.pts[0]);
      g = p.ground;
    } else g = ground(nearPt);
    if (g == null) { topGroundUnknown = true; return tg + p.ob.heightM; }
    return g + p.ob.heightM;
  };

  const record = (p: Prepared, c: Omit<ObstacleConflict, "obstacleId" | "legs" | "overridden">, leg: [number, number]) => {
    const id = p.ob.id;
    const cur = best.get(id);
    const key = `${leg[0]}:${leg[1]}`;
    if (!cur) {
      best.set(id, { conflict: { obstacleId: id, ...c, legs: [leg], overridden: overrides.has(id) }, legKeys: new Set([key]) });
      return;
    }
    if (!cur.legKeys.has(key)) { cur.legKeys.add(key); cur.conflict.legs.push(leg); }
    const b = cur.conflict;
    if (c.groundUnknown) b.groundUnknown = true;
    if (c.marginM < b.marginM - 1e-9 || (Math.abs(c.marginM - b.marginM) <= 1e-9 && c.distanceM < b.distanceM)) {
      Object.assign(b, c);
    }
  };

  for (let li = 1; li < nodes.length; li++) {
    const a = nodes[li - 1];
    const b = nodes[li];
    const fromTakeoff = a.index === -1;
    // Flat metres around the leg's start.
    const kx = KX_PER_DEG * Math.cos(rad(a.p.lat));
    const ky = KX_PER_DEG;
    const bx = (b.p.lon - a.p.lon) * kx;
    const by = (b.p.lat - a.p.lat) * ky;
    const padLat = maxBuffer / ky;
    const padLon = maxBuffer / Math.max(kx, 1e-6);
    const minLat = Math.min(a.p.lat, b.p.lat) - padLat, maxLat = Math.max(a.p.lat, b.p.lat) + padLat;
    const minLon = Math.min(a.p.lon, b.p.lon) - padLon, maxLon = Math.max(a.p.lon, b.p.lon) + padLon;

    stampId++;
    const shapes: LocalShape[] = [];
    const consider = (i: number) => {
      if (stamp[i] === stampId) return;
      stamp[i] = stampId;
      const p = prep[i];
      if (p.maxLat < minLat || p.minLat > maxLat || p.maxLon < minLon || p.minLon > maxLon) return;
      const xs = new Float64Array(p.pts.length);
      const ys = new Float64Array(p.pts.length);
      for (let k = 0; k < p.pts.length; k++) { xs[k] = (p.pts[k].lon - a.p.lon) * kx; ys[k] = (p.pts[k].lat - a.p.lat) * ky; }
      if (p.shape === 1 && p.seg) {
        const segs: number[] = [];
        const s = p.seg;
        for (let k = 0; k * 4 < s.length; k++) {
          if (s[k * 4 + 1] < minLat || s[k * 4] > maxLat || s[k * 4 + 3] < minLon || s[k * 4 + 2] > maxLon) continue;
          segs.push(k);
        }
        if (segs.length === 0) return;
        shapes.push({ p, xs, ys, segs });
      } else shapes.push({ p, xs, ys });
    };
    if (!grid.query(minLat, maxLat, minLon, maxLon, consider)) for (let i = 0; i < prep.length; i++) consider(i);
    if (shapes.length === 0) continue;

    const len = Math.hypot(bx, by);
    const n = Math.max(1, Math.ceil(len / OBSTACLE_SAMPLE_STEP_M));
    const leg: [number, number] = [a.index, b.index];
    for (let j = 0; j <= n; j++) {
      const t = j / n;
      const sx = bx * t, sy = by * t;
      const alt = fromTakeoff ? b.altM : a.altM + (b.altM - a.altM) * t;
      const drone = (tg ?? 0) + alt;
      let sample: LatLon | null = null;
      let sampleGround: number | null | undefined;
      for (const sh of shapes) {
        let d: number;
        if (sh.p.shape === 0) {
          near[0] = sh.xs[0]; near[1] = sh.ys[0];
          d = Math.hypot(sx - near[0], sy - near[1]);
        } else if (sh.p.shape === 1) {
          d = Infinity;
          for (const k of sh.segs as number[]) {
            const dd = segDist(sx, sy, sh.xs[k], sh.ys[k], sh.xs[k + 1], sh.ys[k + 1], tmp);
            if (dd < d) { d = dd; near[0] = tmp[0]; near[1] = tmp[1]; }
          }
        } else if (insideRing(sx, sy, sh.xs, sh.ys)) {
          d = 0; near[0] = sx; near[1] = sy;
        } else {
          d = Infinity;
          const m = sh.xs.length;
          for (let k = 0; k < m; k++) {
            const k2 = (k + 1) % m;
            const dd = segDist(sx, sy, sh.xs[k], sh.ys[k], sh.xs[k2], sh.ys[k2], tmp);
            if (dd < d) { d = dd; near[0] = tmp[0]; near[1] = tmp[1]; }
          }
        }
        if (d > sh.p.buf) continue;
        const nearPt = { lat: a.p.lat + near[1] / ky, lon: a.p.lon + near[0] / kx };
        const top = topOf(sh.p, nearPt);
        const unknownGround = topGroundUnknown;
        const margin = drone - top;
        if (margin >= clearance && !unknownGround) continue;
        const under = Object.hasOwn(underLines, sh.p.ob.id) ? underLines[sh.p.ob.id] : undefined;
        if (under && tg != null) {
          // Planned under: clear when far enough below the lowest wire. Unknown ground under the wire is never clear.
          const gn = ground(nearPt);
          if (gn != null && drone <= gn + under.bottomAglM - under.marginM + 0.05) continue;
        }
        if (!sample) sample = { lat: a.p.lat + sy / ky, lon: a.p.lon + sx / kx };
        let gs: number | null;
        if (tg == null) gs = 0; // flat ground at the takeoff's level
        else {
          if (sampleGround === undefined) sampleGround = ground(sample);
          gs = sampleGround;
        }
        record(sh.p, {
          fromIndex: a.index, toIndex: b.index, at: sample, distanceM: d, marginM: margin,
          droneAglM: gs != null ? drone - gs : null,
          neededAglM: gs != null ? top + clearance - gs : null,
          neededAboveTakeoffM: top + clearance - (tg ?? 0),
          ...(under ? { plannedUnder: true, underCeilingAglM: under.bottomAglM - under.marginM } : {}),
          ...(unknownGround ? { groundUnknown: true } : {}),
        }, leg);
      }
    }
  }

  // Obstacles right beside the takeoff point (the pilot launches next to them).
  if (takeoff) {
    const kx = KX_PER_DEG * Math.cos(rad(takeoff.lat));
    const padLat = maxBuffer / KX_PER_DEG, padLon = maxBuffer / Math.max(kx, 1e-6);
    stampId++;
    const consider = (i: number) => {
      if (stamp[i] === stampId) return;
      stamp[i] = stampId;
      const p = prep[i];
      if (best.has(p.ob.id)) return;
      if (p.maxLat < takeoff.lat - padLat || p.minLat > takeoff.lat + padLat || p.maxLon < takeoff.lon - padLon || p.minLon > takeoff.lon + padLon) return;
      const d = distanceToPrepared(takeoff, p, near);
      if (d > p.buf) return;
      const nearPt = { lat: takeoff.lat + near[1] / KX_PER_DEG, lon: takeoff.lon + near[0] / kx };
      const top = topOf(p, nearPt);
      const base = tg ?? 0;
      const margin = base - top;
      if (!(margin < 0)) return;
      best.set(p.ob.id, {
        conflict: {
          obstacleId: p.ob.id, fromIndex: -1, toIndex: -1, legs: [[-1, -1]], at: { ...takeoff }, distanceM: d, marginM: margin,
          droneAglM: 0, neededAglM: top + clearance - base, neededAboveTakeoffM: top + clearance - (tg ?? 0), overridden: overrides.has(p.ob.id),
        },
        legKeys: new Set(["-1:-1"]),
      });
    };
    if (!grid.query(takeoff.lat - padLat, takeoff.lat + padLat, takeoff.lon - padLon, takeoff.lon + padLon, consider)) {
      for (let i = 0; i < prep.length; i++) consider(i);
    }
  }

  const out = [...best.values()].map((b) => b.conflict);
  for (const c of out) c.legs.sort((x, y) => x[0] - y[0] || x[1] - y[1]);
  out.sort((x, y) => x.legs[0][0] - y.legs[0][0] || x.fromIndex - y.fromIndex || x.marginM - y.marginM);
  return out;
}

/** Distance in metres from p to an obstacle's shape (0 inside a building outline); nearest point (flat metres around p) into near. */
function distanceToPrepared(p: LatLon, s: Prepared, near: Float64Array): number {
  const kx = KX_PER_DEG * Math.cos(rad(p.lat));
  const ky = KX_PER_DEG;
  const xs = new Float64Array(s.pts.length), ys = new Float64Array(s.pts.length);
  for (let k = 0; k < s.pts.length; k++) { xs[k] = (s.pts[k].lon - p.lon) * kx; ys[k] = (s.pts[k].lat - p.lat) * ky; }
  if (s.shape === 0) { near[0] = xs[0]; near[1] = ys[0]; return Math.hypot(xs[0], ys[0]); }
  if (s.shape === 2 && insideRing(0, 0, xs, ys)) { near[0] = 0; near[1] = 0; return 0; }
  const tmp = new Float64Array(2);
  let d = Infinity;
  const m = xs.length;
  const last = s.shape === 2 ? m : m - 1;
  for (let k = 0; k < last; k++) {
    const k2 = (k + 1) % m;
    const dd = segDist(0, 0, xs[k], ys[k], xs[k2], ys[k2], tmp);
    if (dd < d) { d = dd; near[0] = tmp[0]; near[1] = tmp[1]; }
  }
  return d;
}

/** Distance in metres from a spot to an obstacle (0 inside a building outline). Handy for the map's hover text. */
export function distanceToObstacleM(p: LatLon, ob: Obstacle): number {
  const s = prepare(ob);
  if (!s) return Infinity;
  if (s.shape === 0) return distanceM(p, s.pts[0]);
  return distanceToPrepared(p, s, new Float64Array(2));
}

/** A warning about one obstacle, with what the map needs for its "Override" and "Raise this shape" buttons. */
export type ObstacleWarning = Warning & {
  obstacleId: string;
  /** Height above the ground needed to clear it, metres, when known. */
  neededAglM: number | null;
  /** Index into Plan.items of the shape the conflict is on (absent for the takeoff point). */
  itemIndex?: number;
  /**
   * What "Raise this shape" sets the shape's height to, and what that height is measured from: the ground with terrain
   * follow applied, the takeoff point otherwise (terrain follow off, or ground heights missing). Absent when unknown.
   */
  raiseToM?: number;
  raiseRef?: "ground" | "takeoff";
};

const SOURCE_LABEL: Record<ObstacleSource, string> = { osm: "OSM", faa: "FAA", you: "measured by you" };

/** "a power line (115 kV)", "an antenna, 312 ft (FAA)". */
function withArticle(name: string): string {
  const lower = name.length > 1 && /[A-Z]/.test(name[1]) ? name : name.charAt(0).toLowerCase() + name.slice(1);
  return `${/^[aeiou]/i.test(lower) ? "an" : "a"} ${lower}`;
}

/** "25 m / 82 ft" (slash form, for use inside brackets). */
const slashHeight = (m: number) => `${Math.round(m)} m / ${Math.round(m * 3.28084)} ft`;

/** The obstacle's name with where it came from and, when assumed, its height: "a power line (OSM; height not ...)". */
export function describeObstacle(ob: Obstacle): string {
  const notes: string[] = [];
  if (!ob.name.includes(SOURCE_LABEL[ob.source])) notes.push(SOURCE_LABEL[ob.source]);
  if (!ob.heightKnown) notes.push(`height not in the map data, assumed ${slashHeight(ob.heightM)}`);
  const base = withArticle(ob.name);
  if (notes.length === 0) return base;
  return base.endsWith(")") ? `${base.slice(0, -1)}; ${notes.join("; ")})` : `${base} (${notes.join("; ")})`;
}

const legLabel = (from: number, to: number) => (from < 0 ? `Takeoff to spot ${to + 1}` : `Spot ${from + 1} to ${to + 1}`);

/**
 * One plain-English warning per conflict. Not overridden: "danger" (with the assumed height spelled out when the map
 * data had none). Overridden: "info". An obstacle beside the takeoff point: "caution".
 * route lets each warning say which shape it's on (itemIndex). groundKnown = false adds a note that ground heights
 * weren't loaded, so heights were compared as if the ground were flat at the takeoff's level.
 */
export function obstacleWarnings(conflicts: ObstacleConflict[], obstacles: Obstacle[], route?: RouteWaypoint[], groundKnown = true): ObstacleWarning[] {
  const byId = new Map(obstacles.map((o) => [o.id, o]));
  const out: ObstacleWarning[] = [];
  const overridden: ObstacleWarning[] = [];
  for (const c of conflicts) {
    const ob = byId.get(c.obstacleId);
    if (!ob) continue;
    const base: Pick<ObstacleWarning, "obstacleId" | "neededAglM" | "waypoint" | "itemIndex" | "raiseToM" | "raiseRef"> = { obstacleId: ob.id, neededAglM: c.neededAglM };
    // Heights set against the ground only when this spot's height really is (terrain follow on and ground loaded).
    let fromTakeoff = false;
    if (c.toIndex >= 0) {
      base.waypoint = c.toIndex;
      const w = route?.[c.toIndex];
      if (w) {
        base.itemIndex = w.item;
        fromTakeoff = w.heightRef === "launch";
        const need = fromTakeoff ? c.neededAboveTakeoffM : c.neededAglM;
        if (need != null) { base.raiseToM = need; base.raiseRef = fromTakeoff ? "takeoff" : "ground"; }
      }
    }
    if (c.overridden) {
      overridden.push({ ...base, level: "info", text: `You chose to fly near ${withArticle(ob.name)} (override).` });
      continue;
    }
    const desc = describeObstacle(ob);
    if (c.plannedUnder && !(c.fromIndex < 0 && c.toIndex < 0)) {
      const ceil = c.underCeilingAglM;
      const at = c.droneAglM != null ? ` at ${fmtHeight(c.droneAglM)} above the ground` : "";
      const need = ceil != null ? ` It needs to stay at most ${fmtHeight(Math.max(0, ceil))} above the ground under the line (your lowest wire height less your margin), or fly over it.` : " Fly over it instead.";
      const unknown = c.droneAglM == null ? " The ground height there isn't known, so it can't be shown to be clear." : "";
      out.push({ ...base, level: "danger", text: `${legLabel(c.fromIndex, c.toIndex)} is planned under ${desc} but passes too high${at}.${need}${unknown}` });
      continue;
    }
    if (c.fromIndex < 0 && c.toIndex < 0) {
      out.push({ ...base, level: "caution", text: `There's ${desc} within ${fmtHeight(c.distanceM)} of the takeoff point: climb straight up clear of it before the first leg.` });
      continue;
    }
    const pass = c.distanceM < 1
      ? (ob.kind === "powerline" || ob.kind === "aerialway" ? "crosses" : "passes right over")
      : `passes ${fmtHeight(c.distanceM)} from`;
    let where: string;
    if (c.droneAglM != null) where = ` at ${fmtHeight(c.droneAglM)} above the ground`;
    else where = c.marginM >= 0 ? `, only ${fmtHeight(c.marginM)} above its top` : `, ${fmtHeight(-c.marginM)} below its top`;
    let fix: string;
    if (fromTakeoff) {
      // Heights measured from the takeoff point: say the target that way, not as a height above the ground.
      const need = Math.ceil(c.neededAboveTakeoffM);
      fix = `Fly at least ${fmtHeight(need)} above the takeoff point there, move the path, or override if you've checked it.`;
      if (c.neededAglM != null && Math.ceil(c.neededAglM) > LEGAL_MAX_AGL_M) fix = `Clearing it would take ${fmtHeight(Math.ceil(c.neededAglM))} above the ground, over the ${fmtHeight(LEGAL_MAX_AGL_M)} legal limit, so move the path, or override if you've checked it.`;
    } else if (c.neededAglM != null) {
      const need = Math.ceil(c.neededAglM);
      fix = need > LEGAL_MAX_AGL_M
        ? `Clearing it would take ${fmtHeight(need)}, over the ${fmtHeight(LEGAL_MAX_AGL_M)} legal limit, so move the path, or override if you've checked it.`
        : `Fly at least ${fmtHeight(need)} there, move the path, or override if you've checked it.`;
    } else {
      // Ground height under the leg unknown, so no target height above the ground can be given.
      fix = "Fly higher there, move the path, or override if you've checked it.";
    }
    const others = c.legs.length - 1;
    const also = others > 0 ? ` It's also close on ${others} other leg${others === 1 ? "" : "s"}.` : "";
    const flat = groundKnown ? (c.groundUnknown ? " The ground height under it isn't known, so its top could be higher than this: it can't be shown to be clear." : "")
      : " Ground heights aren't loaded, so this assumes flat ground at the takeoff's level.";
    out.push({ ...base, level: "danger", text: `${legLabel(c.fromIndex, c.toIndex)} ${pass} ${desc}${where}. ${fix}${also}${flat}` });
  }
  return [...out, ...overridden];
}

export interface ObstacleSummary {
  total: number;
  byKind: Record<ObstacleKind, number>;
  bySource: Record<ObstacleSource, number>;
  /** How many have an assumed height (none in the data). */
  assumedHeights: number;
  /** For a status line, e.g. "42 obstacles: 3 power lines, 12 towers, 27 buildings (OSM 40, FAA 2)". */
  text: string;
}

const KIND_WORDS: Record<ObstacleKind, [string, string]> = {
  powerline: ["power line", "power lines"],
  tower: ["tower", "towers"],
  building: ["tall building", "tall buildings"],
  wind: ["wind turbine", "wind turbines"],
  aerialway: ["aerial lift", "aerial lifts"],
  tree: ["measured tree", "measured trees"],
  other: ["other", "others"],
};

/** Counts obstacles by kind and source, with a one-line summary for the status bar. */
export function summarizeObstacles(obstacles: Obstacle[]): ObstacleSummary {
  const byKind: Record<ObstacleKind, number> = { powerline: 0, tower: 0, building: 0, wind: 0, aerialway: 0, tree: 0, other: 0 };
  const bySource: Record<ObstacleSource, number> = { osm: 0, faa: 0, you: 0 };
  let assumed = 0;
  for (const o of obstacles) {
    if (o.kind in byKind) byKind[o.kind]++;
    if (o.source in bySource) bySource[o.source]++;
    if (!o.heightKnown) assumed++;
  }
  const total = obstacles.length;
  if (total === 0) return { total, byKind, bySource, assumedHeights: 0, text: "No known obstacles in this area." };
  const kinds = (Object.keys(KIND_WORDS) as ObstacleKind[])
    .filter((k) => byKind[k] > 0)
    .map((k) => `${byKind[k]} ${KIND_WORDS[k][byKind[k] === 1 ? 0 : 1]}`);
  const sources = (Object.keys(bySource) as ObstacleSource[]).filter((s) => bySource[s] > 0).map((s) => `${SOURCE_LABEL[s]} ${bySource[s]}`);
  const text = `${total} known obstacle${total === 1 ? "" : "s"}: ${kinds.join(", ")} (${sources.join(", ")})`;
  return { total, byKind, bySource, assumedHeights: assumed, text };
}
