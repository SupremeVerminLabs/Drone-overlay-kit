// Above-obstacles heights: flies each spot a clearance above the highest known surface (treetops, roofs, towers) within a
// buffer of the flight line, instead of above bare ground.
//
// Surface = bare ground (the same AWS Terrain Tiles / USGS 3DEP ground the rest of the planner uses, so the takeoff
// reference stays the same) + the lidar's height above ground (USGS 3DEP lidar "height above ground", 2 m cells, from
// first returns minus classified ground), + an allowance for tree growth since the lidar was flown. A camera check flight
// can add "raises": places where its photos saw something taller. Raises only ever lift the surface; nothing here lowers
// a height below the lidar's answer.
//
// Unknown is never treated as clear: a point with no lidar (or no ground) is "unknown", and a route with unknown points
// can't be saved unless the pilot sets an assumed obstacle height for those places (shown as its own source).
//
// Thin wires, bare dead snags and anything built or grown since the data was collected can be missed. Every message built
// on this says so; a sampled surface is a planning aid, never a guarantee of clearance.
import type { ElevationFn, LatLon, RouteWaypoint, SurfaceSourceInfo } from "./types";
import { APP_MAX_WAYPOINTS, APP_MIN_ALT_M } from "./types";
import { distanceM, fromLocal, lerp, toLocal } from "./geo";
import { lonLatToTile } from "./elevation";
import { eptTopAt, type EptGrid } from "./ept";

export const DEFAULT_SURFACE_CLEARANCE_M = 10;
export const DEFAULT_SURFACE_BUFFER_M = 10;
export const DEFAULT_GROWTH_M_PER_YEAR = 0.5;
/** Lidar tiles are read at this web-map zoom: about 1 m per pixel in mid latitudes, finer than the 2 m lidar cells, so
 *  every lidar cell shows up in at least one pixel (nearest-neighbour). */
export const SURFACE_ZOOM = 17;
/** Spacing of the points looked up along a leg, metres. The disk around each point is widened by half this. */
export const SURFACE_STEP_M = 4;
/** Spacing of the grid points looked up inside each disk, metres (lidar cells are 2 m). */
const DISK_STEP_M = 1.5;
/** Height-above-ground values below this are noise (negative lidar heights); they count as ground. */
const MIN_HAG_M = 0;
/** A lidar cell this much higher than all 8 of its neighbours and over 60 m is listed as a possible spike (bird, noise),
 *  but still used: it may be a mast. */
const SPIKE_STEP_M = 20;
const SPIKE_MIN_M = 60;

export const UNKNOWN_SOURCE_ID = "unknown";
export const ASSUMED_SOURCE_ID = "assumed";

/** One web-map tile of lidar height above ground, from one lidar collection. NaN = no data. Rows from the top (north). */
export interface HagTile {
  z: number;
  x: number;
  y: number;
  width: number;
  height: number;
  values: Float32Array;
  sourceId: string;
}

/** Something a camera check saw: a surface top (metres above sea level) around a spot. Only ever raises the surface. */
export interface CameraRaise extends LatLon {
  topM: number;
  radiusM: number;
  sourceId: string;
}

export interface SurfaceOptions {
  clearanceM?: number;
  bufferM?: number;
  growthMPerYear?: number;
  /** Assume obstacles this tall above the ground where no lidar exists (metres); null = unknown stays unknown. */
  assumeUnknownM?: number | null;
  /** The year "now" is, for lidar age (tests pass a fixed one). */
  nowYear?: number;
  stepM?: number;
  maxSpots?: number;
}

function opt(o: SurfaceOptions) {
  const pos = (v: number | null | undefined, d: number) => (v != null && Number.isFinite(v) && v >= 0 ? v : d);
  return {
    clearanceM: pos(o.clearanceM, DEFAULT_SURFACE_CLEARANCE_M),
    bufferM: pos(o.bufferM, DEFAULT_SURFACE_BUFFER_M),
    growth: pos(o.growthMPerYear, DEFAULT_GROWTH_M_PER_YEAR),
    assume: o.assumeUnknownM != null && Number.isFinite(o.assumeUnknownM) && o.assumeUnknownM >= 0 ? o.assumeUnknownM : null,
    nowYear: o.nowYear ?? new Date().getFullYear(),
    stepM: o.stepM != null && o.stepM > 0 ? o.stepM : SURFACE_STEP_M,
    maxSpots: o.maxSpots ?? APP_MAX_WAYPOINTS,
  };
}

/** Lidar tiles and camera raises the planner has loaded, answering "how tall is what stands here?". */
export class SurfaceModel {
  readonly sources = new Map<string, SurfaceSourceInfo>();
  private tiles = new Map<string, HagTile[]>();
  /** Tiles whose lidar lookup finished (with or without data), so "no lidar here" is told apart from "not loaded yet". */
  private tried = new Set<string>();
  raises: CameraRaise[] = [];
  /** Point-cloud lidar (core/ept.ts), used beside the height-above-ground tiles. Only a complete grid is kept. */
  ept: EptGrid | null = null;

  constructor(readonly zoom = SURFACE_ZOOM) {}

  /** Sets (or clears) the point-cloud grid. An incomplete grid is refused: a failed node could hide a treetop. */
  setEpt(grid: EptGrid | null): boolean {
    if (grid && grid.incomplete) return false;
    this.ept = grid;
    if (grid) for (const s of grid.sources) this.addSource({ id: s.id, kind: "lidar", label: s.label, year: s.year });
    return true;
  }

  /**
   * Highest surface at a spot over every lidar source (metres above sea level), given the bare ground there, with the
   * growth allowance included, or null when no source has data here.
   */
  topAt(p: LatLon, ground: number, growthMPerYear: number, nowYear: number): { topM: number; growthM: number; sourceId: string } | null {
    let best: { topM: number; growthM: number; sourceId: string } | null = null;
    const h = this.hagAt(p, growthMPerYear, nowYear);
    if (h) best = { topM: ground + h.hagM + h.growthM, growthM: h.growthM, sourceId: h.sourceId };
    const e = this.ept ? eptTopAt(this.ept, p) : null;
    if (e) {
      const hag = Math.max(0, e.z - ground);
      const growthM = hag > 2 ? growthMPerYear * Math.max(0, e.source.year == null ? 0 : nowYear - e.source.year) : 0;
      const top = ground + hag + growthM;
      if (!best || top > best.topM) best = { topM: top, growthM, sourceId: e.source.id };
    }
    return best;
  }

  private key(x: number, y: number) {
    return `${x}/${y}`;
  }

  addSource(s: SurfaceSourceInfo): void {
    this.sources.set(s.id, s);
  }

  /** Adds one tile; a tile with the wrong size or zoom is refused. */
  addTile(t: HagTile): boolean {
    if (t.z !== this.zoom || t.width <= 0 || t.height <= 0 || t.values.length < t.width * t.height) return false;
    const k = this.key(t.x, t.y);
    const list = this.tiles.get(k) ?? [];
    const i = list.findIndex((o) => o.sourceId === t.sourceId);
    if (i >= 0) list[i] = t; else list.push(t);
    this.tiles.set(k, list);
    return true;
  }

  markTried(x: number, y: number): void {
    this.tried.add(this.key(x, y));
  }

  /** True when the lidar lookup for the tile under this spot has finished. */
  isTried(p: LatLon): boolean {
    const t = lonLatToTile(p.lat, p.lon, this.zoom);
    return this.tried.has(this.key(Math.floor(t.x), Math.floor(t.y)));
  }

  /** Lidar tile count (for status lines). */
  get tileCount(): number {
    let n = 0;
    for (const l of this.tiles.values()) n += l.length;
    return n;
  }

  addRaises(r: CameraRaise[]): void {
    this.raises.push(...r.filter((x) => Number.isFinite(x.topM) && x.radiusM > 0));
  }

  clearRaises(sourceId?: string): void {
    this.raises = sourceId ? this.raises.filter((r) => r.sourceId !== sourceId) : [];
  }

  /**
   * Lidar height above ground at a spot (nearest pixel), the highest over every collection that covers it, with the growth
   * allowance for that collection's age added. null when no collection has a value here.
   */
  hagAt(p: LatLon, growthMPerYear: number, nowYear: number): { hagM: number; growthM: number; sourceId: string } | null {
    const t = lonLatToTile(p.lat, p.lon, this.zoom);
    const tx = Math.floor(t.x), ty = Math.floor(t.y);
    const list = this.tiles.get(this.key(tx, ty));
    if (!list) return null;
    let best: { hagM: number; growthM: number; sourceId: string } | null = null;
    for (const tile of list) {
      const i = Math.min(tile.width - 1, Math.max(0, Math.floor((t.x - tx) * tile.width)));
      const j = Math.min(tile.height - 1, Math.max(0, Math.floor((t.y - ty) * tile.height)));
      const v = tile.values[j * tile.width + i];
      if (!Number.isFinite(v)) continue;
      const hag = Math.max(MIN_HAG_M, v);
      const year = this.sources.get(tile.sourceId)?.year ?? null;
      // Growth only where something stands (over 2 m): bare ground and roads don't grow.
      const growthM = hag > 2 ? growthMPerYear * Math.max(0, year == null ? 0 : nowYear - year) : 0;
      if (!best || hag + growthM > best.hagM + best.growthM) best = { hagM: hag, growthM, sourceId: tile.sourceId };
    }
    return best;
  }

  /** Possible spikes (one cell far above all its neighbours) inside a box, for a caution. Still used for heights. */
  spikes(points: LatLon[], padM: number): LatLon[] {
    const out: LatLon[] = [];
    if (!points.length) return out;
    let n = -90, s = 90, e = -180, w = 180;
    for (const p of points) { n = Math.max(n, p.lat); s = Math.min(s, p.lat); e = Math.max(e, p.lon); w = Math.min(w, p.lon); }
    const pad = padM / 111_320;
    const padLon = pad / Math.max(0.01, Math.cos((n * Math.PI) / 180));
    const nw = lonLatToTile(n + pad, w - padLon, this.zoom), se = lonLatToTile(s - pad, e + padLon, this.zoom);
    for (const [k, list] of this.tiles) {
      const [x, y] = k.split("/").map(Number);
      if (x < Math.floor(nw.x) || x > Math.floor(se.x) || y < Math.floor(nw.y) || y > Math.floor(se.y)) continue;
      for (const t of list) {
        for (let j = 1; j < t.height - 1; j++) for (let i = 1; i < t.width - 1; i++) {
          const v = t.values[j * t.width + i];
          if (!(v > SPIKE_MIN_M)) continue;
          let nb = -Infinity;
          for (let dj = -1; dj <= 1; dj++) for (let di = -1; di <= 1; di++) {
            if (!di && !dj) continue;
            const u = t.values[(j + dj) * t.width + i + di];
            if (Number.isFinite(u)) nb = Math.max(nb, u);
          }
          if (v - nb > SPIKE_STEP_M) {
            const z2 = 2 ** this.zoom;
            const lon = ((x + (i + 0.5) / t.width) / z2) * 360 - 180;
            const yy = y + (j + 0.5) / t.height;
            const lat = (Math.atan(Math.sinh(Math.PI * (1 - (2 * yy) / z2))) * 180) / Math.PI;
            out.push({ lat, lon });
            if (out.length >= 50) return out;
          }
        }
      }
    }
    return out;
  }
}

/** The highest surface found around one point. */
export interface SurfaceSample {
  /** Highest surface (metres above sea level) over the known points in the disk, or null when none was known. */
  topM: number | null;
  /** Source of that highest value: a lidar or camera id, ASSUMED_SOURCE_ID, or UNKNOWN_SOURCE_ID. */
  sourceId: string;
  /** Growth allowance included in topM, metres. */
  growthM: number;
  /** Points in the disk with no surface data (no lidar, or no ground). */
  unknown: number;
  /** Of those, how many were filled with the pilot's assumed height. */
  assumed: number;
  total: number;
}

/**
 * Highest surface within radiusM of a point: looked up on a 1.5 m grid inside the disk (and at the centre). Each point's
 * surface = ground there + lidar height above ground (+ growth), raised by any camera raise covering it. A point with no
 * lidar, or no ground height, is unknown, unless an assumed height is given (then ground + that height, if the ground is
 * known).
 */
export function surfaceAround(model: SurfaceModel, elev: ElevationFn | null, center: LatLon, radiusM: number, o: SurfaceOptions = {}, cache?: PointCache): SurfaceSample {
  const p = opt(o);
  let topM: number | null = null, sourceId = UNKNOWN_SOURCE_ID, growthM = 0;
  let unknown = 0, assumed = 0, total = 0;
  const r = Math.max(0, radiusM);
  // Points on a fixed grid (1.5 m cells in latitude/longitude), so neighbouring disks share points and the cache works.
  // Each row's longitude step comes from the row's own latitude, never the centre's: a cache key i,j is always one place.
  const dLat = DISK_STEP_M / 111_320;
  const ci = Math.round(center.lat / dLat);
  const n = Math.ceil(r / DISK_STEP_M) + 1;
  const raises = model.raises.filter((x) => distanceM(x, center) <= r + x.radiusM + DISK_STEP_M);
  const visit = (q: LatLon, key: string | null) => {
    total++;
    let pt = key && cache ? cache.get(key) : undefined;
    if (!pt) {
      const g = elev ? elev(q) : null;
      const ground = g != null && Number.isFinite(g) ? g : null;
      const h = ground == null ? null : model.topAt(q, ground, p.growth, p.nowYear);
      if (ground != null && h) pt = { top: h.topM, src: h.sourceId, gr: h.growthM, ground };
      else pt = { top: null, src: UNKNOWN_SOURCE_ID, gr: 0, ground };
      if (key && cache) {
        if (cache.size >= POINT_CACHE_MAX) cache.clear(); // only costs looking points up again
        cache.set(key, pt);
      }
    }
    let top = pt.top, src = pt.src, gr = pt.gr;
    if (top == null) {
      unknown++;
      if (pt.ground != null && p.assume != null) { top = pt.ground + p.assume; src = ASSUMED_SOURCE_ID; assumed++; }
    }
    // Camera raises lift what is known; they never turn unknown into known (a photo can't see past what blocks it).
    if (top != null) for (const c of raises) if (c.topM > top && distanceM(c, q) <= c.radiusM) { top = c.topM; src = c.sourceId; gr = 0; }
    if (top != null && (topM == null || top > topM)) { topM = top; sourceId = src; growthM = gr; }
  };
  visit(center, null);
  if (r > 0) for (let i = ci - n; i <= ci + n; i++) {
    const lat = i * dLat, dLon = dLat / Math.max(0.01, Math.cos((lat * Math.PI) / 180));
    const cj = Math.round(center.lon / dLon);
    for (let j = cj - n; j <= cj + n; j++) {
      const q = { lat, lon: j * dLon };
      if (distanceM(center, q) <= r) visit(q, `${i},${j}`);
    }
  }
  return { topM, sourceId, growthM, unknown, assumed, total };
}

/** Looked-up points shared between neighbouring disks within one computation (ground + lidar per grid point). */
export type PointCache = Map<string, { top: number | null; src: string; gr: number; ground: number | null }>;
/** Most points a PointCache holds (about 40 MB). */
export const POINT_CACHE_MAX = 200_000;

/** A stretch of a leg whose surface couldn't be looked up in full. */
export interface UnknownStretch {
  fromIndex: number;
  toIndex: number;
  /** Metres of the leg with at least one unknown point in the disk. */
  unknownM: number;
  lengthM: number;
  at: LatLon;
}

export interface SurfaceHeightsResult {
  route: RouteWaypoint[];
  /** True when every spot and every looked-up point along the legs had a surface (assumed heights count as known). */
  complete: boolean;
  takeoffKnown: boolean;
  /** Spots added inside legs to keep the clearance over rising surfaces. */
  added: number;
  /** True when the spot limit was reached and each leg was flown flat at its highest needed height instead. */
  flatLegs: boolean;
  unknownStretches: UnknownStretch[];
  /** Points looked up (every disk point at every spot and leg sample), unknown ones, and those filled with the assumed height. */
  samples: number;
  unknown: number;
  assumed: number;
  /** Per source: share of the looked-up samples (spots and leg points) whose highest surface came from it. */
  sources: SurfaceSourceInfo[];
  /** Largest growth allowance used, metres. */
  maxGrowthM: number;
  /** Spots whose height a camera raise lifted. */
  cameraRaisedSpots: number;
  spikes: LatLon[];
  /** Plain-English notes for warnings. */
  notes: string[];
}

interface Need { req: number | null; s: SurfaceSample }

/**
 * Sets every spot's altM (height above the takeoff point) to clearanceM above the highest surface within bufferM of the
 * spot, and adds plain spots inside legs wherever the surface along the leg rises above the straight height line between
 * its ends, so that every looked-up point along every leg keeps at least the clearance.
 *
 * The drone app flies a leg as: climb first, then across, then down (docs/MISSION_FORMAT.md), so its real path is never
 * lower than the straight line assumed here.
 *
 * The first leg from the ground at the takeoff isn't checked (the drone is on the ground there); a climb spot straight
 * above the takeoff (safe start) is treated like any other spot, keeping its own height as a floor. Every other spot gets
 * at least the planner's 5 m minimum.
 *
 * When the takeoff ground is unknown nothing can be set: the route keeps its heights, heightRef "launch", complete false.
 * Unknown points (no lidar, no assumed height) make complete false; the spots near them get the highest known surface
 * nearby, which may be too low, so saving is refused (missionFile.ts) until the data is there or an assumed height is set.
 */
export function applySurfaceHeights(
  route: RouteWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null, model: SurfaceModel, o: SurfaceOptions = {},
): SurfaceHeightsResult {
  const p = opt(o);
  const tgRaw = takeoff && elev ? elev(takeoff) : null;
  const tg = tgRaw != null && Number.isFinite(tgRaw) ? tgRaw : null;
  const empty: SurfaceHeightsResult = {
    route, complete: false, takeoffKnown: tg != null, added: 0, flatLegs: false, unknownStretches: [], samples: 0, unknown: 0,
    assumed: 0, sources: [], maxGrowthM: 0, cameraRaisedSpots: 0, spikes: [], notes: [],
  };
  if (route.length === 0) return { ...empty, complete: tg != null };
  if (tg == null) return { ...empty, notes: ["Heights above obstacles wait for the ground height at the takeoff point."] };

  const counts = new Map<string, number>();
  let samples = 0, unknown = 0, assumed = 0, maxGrowth = 0;
  const radius = p.bufferM + p.stepM / 2;
  const cache: PointCache = new Map();
  const need = (q: LatLon): Need => {
    const s = surfaceAround(model, elev, q, radius, o, cache);
    samples += s.total; unknown += s.unknown; assumed += s.assumed;
    counts.set(s.sourceId, (counts.get(s.sourceId) ?? 0) + s.total);
    if (s.growthM > maxGrowth) maxGrowth = s.growthM;
    return { req: s.topM == null ? null : s.topM - tg + p.clearanceM, s };
  };

  const floor = (w: RouteWaypoint) => (w.added === "climb" ? Math.max(APP_MIN_ALT_M, w.altM) : APP_MIN_ALT_M);
  const spotNeeds = route.map((w) => need(w));
  const alt = route.map((w, i) => Math.max(floor(w), spotNeeds[i].req ?? floor(w)));
  let complete = spotNeeds.every((n) => n.req != null && n.s.unknown === n.s.assumed);

  // Leg samples (interior points only; the ends are the spots).
  interface LegSamples { t: number[]; req: Array<number | null>; unknownM: number; len: number; worstUnknown: LatLon | null }
  const legs: LegSamples[] = [];
  const stretches: UnknownStretch[] = [];
  for (let i = 1; i < route.length; i++) {
    const a = route[i - 1], b = route[i];
    const len = distanceM(a, b);
    const n = Math.max(1, Math.ceil(len / p.stepM));
    const t: number[] = [], req: Array<number | null> = [];
    let unknownM = 0, worstUnknown: LatLon | null = null;
    for (let j = 1; j < n; j++) {
      const tt = j / n;
      const q = lerp(a, b, tt);
      const nd = need(q);
      t.push(tt); req.push(nd.req);
      if (nd.s.unknown > nd.s.assumed || nd.req == null) { unknownM += len / n; worstUnknown ??= q; }
    }
    // The spots' own disks: unknown there counts for the leg too.
    for (const k of [i - 1, i]) if (spotNeeds[k].s.unknown > spotNeeds[k].s.assumed || spotNeeds[k].req == null) { unknownM += Math.min(len / 2, radius); worstUnknown ??= route[k]; }
    if (unknownM > 0) {
      complete = false;
      stretches.push({ fromIndex: a.index, toIndex: b.index, unknownM: Math.min(len, unknownM), lengthM: len, at: worstUnknown ?? b });
    }
    legs.push({ t, req, unknownM, len, worstUnknown });
  }

  // Upper envelope: split a leg at its worst shortfall below the straight line until no sample is short.
  const inserts: Array<Array<{ t: number; alt: number }>> = legs.map((leg, li) => {
    const ts = [0, ...leg.t, 1];
    const rs: number[] = [alt[li], ...leg.req.map((r) => r ?? -Infinity), alt[li + 1]];
    const keep: Array<{ t: number; alt: number }> = [];
    const rec = (i0: number, i1: number, h0: number, h1: number) => {
      let worst = -1, worstShort = 0.05;
      for (let k = i0 + 1; k < i1; k++) {
        const line = h0 + ((h1 - h0) * (ts[k] - ts[i0])) / (ts[i1] - ts[i0]);
        const short = rs[k] - line;
        if (short > worstShort) { worstShort = short; worst = k; }
      }
      if (worst < 0) return;
      rec(i0, worst, h0, rs[worst]);
      keep.push({ t: ts[worst], alt: rs[worst] });
      rec(worst, i1, rs[worst], h1);
    };
    rec(0, ts.length - 1, rs[0], rs[ts.length - 1]);
    return keep;
  });

  let added = inserts.reduce((s, x) => s + x.length, 0);
  let flatLegs = false;
  const notes: string[] = [];
  if (route.length + added > p.maxSpots) {
    // Too many spots: fly each leg flat at its highest need instead (both ends raised), which needs no extra spots.
    flatLegs = true;
    added = 0;
    legs.forEach((leg, li) => {
      const top = Math.max(alt[li], alt[li + 1], ...leg.req.map((r) => r ?? -Infinity));
      alt[li] = Math.max(alt[li], top);
      alt[li + 1] = Math.max(alt[li + 1], top);
    });
    notes.push(`Following the treetops closely would take the route past the drone app's ${p.maxSpots.toLocaleString("en-US")}-spot limit, so each leg is flown level at its highest needed height instead. Split the mission to follow the trees more closely.`);
  }

  const out: RouteWaypoint[] = [];
  let raisedByCamera = 0;
  const withHeights = (w: RouteWaypoint, altM: number, s: SurfaceSample, extra: Partial<RouteWaypoint> = {}): RouteWaypoint => {
    const groundM = w.groundM ?? null;
    return {
      ...w, ...extra, actions: (extra.actions ?? w.actions).map((a) => ({ ...a })), altM,
      aglM: groundM != null ? altM + tg - groundM : altM, heightRef: "surface", surfaceM: s.topM, surfaceSource: s.sourceId,
    };
  };
  route.forEach((w, i) => {
    if (i > 0 && !flatLegs) {
      const a = route[i - 1];
      for (const ins of inserts[i - 1]) {
        const q = lerp(a, w, ins.t);
        const g = elev ? elev(q) : null;
        const s = surfaceAround(model, elev, q, radius, o, cache);
        out.push(withHeights({ ...w, lat: q.lat, lon: q.lon, groundM: g != null && Number.isFinite(g) ? g : null }, ins.alt, s, {
          actions: [], added: "obstacle",
        }));
      }
    }
    const s = spotNeeds[i].s;
    if (model.raises.some((c) => c.sourceId === s.sourceId)) raisedByCamera++;
    out.push(withHeights(w, alt[i], s));
  });
  const renumbered = out.map((w, i) => ({ ...w, index: i }));

  const known = samples || 1;
  const sources: SurfaceSourceInfo[] = [];
  for (const [id, c] of counts) {
    if (id === UNKNOWN_SOURCE_ID) continue;
    const base = id === ASSUMED_SOURCE_ID
      ? { id, kind: "assumed" as const, label: `Assumed ${p.assume ?? 0} m tall where no lidar exists`, year: null }
      : model.sources.get(id) ?? { id, kind: "lidar" as const, label: id, year: null };
    sources.push({ ...base, share: Math.round((c / known) * 1000) / 1000 });
  }
  sources.sort((x, y) => (y.share ?? 0) - (x.share ?? 0));

  if (unknown > assumed) {
    notes.push(`No lidar or ground data for ${(unknown - assumed).toLocaleString("en-US")} of ${samples.toLocaleString("en-US")} looked-up points, so the heights there are unknown, not clear.`);
  }
  return {
    route: renumbered, complete, takeoffKnown: true, added, flatLegs, unknownStretches: stretches, samples, unknown, assumed,
    sources, maxGrowthM: maxGrowth, cameraRaisedSpots: raisedByCamera,
    spikes: model.spikes(takeoff ? [takeoff, ...route] : route, p.bufferM), notes,
  };
}

/** One point of the above-obstacles height chart. */
export interface SurfaceProfileSample {
  distM: number;
  /** Bare ground at the flight line, metres above sea level (null = unknown). */
  groundM: number | null;
  /** Highest surface within the buffer, metres above sea level (null = unknown). */
  surfaceM: number | null;
  /** Some point in the disk had no data (and no assumed height). */
  unknown: boolean;
  /** The highest value here came from the pilot's assumed height. */
  assumed: boolean;
  /** Drone height above sea level. */
  droneM: number;
}

/** Samples along the whole route for the height chart: ground, surface within the buffer, and the drone. */
export function surfaceProfile(route: RouteWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null, model: SurfaceModel, o: SurfaceOptions = {}): SurfaceProfileSample[] {
  const p = opt(o);
  const tgRaw = takeoff && elev ? elev(takeoff) : null;
  const tg = tgRaw != null && Number.isFinite(tgRaw) ? tgRaw : null;
  if (tg == null || route.length === 0) return [];
  const radius = p.bufferM + p.stepM / 2;
  const cache: PointCache = new Map();
  const at = (q: LatLon, droneM: number, distM: number): SurfaceProfileSample => {
    const s = surfaceAround(model, elev, q, radius, o, cache);
    const g = elev ? elev(q) : null;
    return { distM, groundM: g != null && Number.isFinite(g) ? g : null, surfaceM: s.topM, unknown: s.unknown > s.assumed, assumed: s.sourceId === ASSUMED_SOURCE_ID, droneM };
  };
  const out: SurfaceProfileSample[] = [at(route[0], tg + route[0].altM, 0)];
  let dist = 0;
  for (let i = 1; i < route.length; i++) {
    const a = route[i - 1], b = route[i];
    const len = distanceM(a, b);
    const n = Math.max(1, Math.ceil(len / p.stepM));
    for (let j = 1; j <= n; j++) {
      const t = j / n;
      out.push(at(lerp(a, b, t), tg + a.altM + (b.altM - a.altM) * t, dist + len * t));
    }
    dist += len;
  }
  return out;
}

/** Plain words for a source and its age, e.g. "USGS 3DEP lidar, CA_NoCAL_Wildfires_B5b (2018, 8 years old)". */
export function sourceText(s: SurfaceSourceInfo, nowYear = new Date().getFullYear()): string {
  if (s.kind === "assumed") return s.label;
  if (s.kind === "camera") return `${s.label}${s.capturedAt ? ` (${s.capturedAt.slice(0, 10)})` : ""}`;
  if (s.year == null) return `${s.label} (year unknown)`;
  const age = Math.max(0, nowYear - s.year);
  return `${s.label} (${s.year}, ${age === 0 ? "this year" : `${age} year${age === 1 ? "" : "s"} old`})`;
}

/** The warning every above-obstacles plan carries. */
export const SURFACE_LIMITS_TEXT =
  "Heights above obstacles come from lidar flown years ago (plus any camera check). Thin wires, bare dead snags and anything built or grown since can be missed, so they are a planning aid, not a guarantee of clearance. Watch the drone.";

/** A circle of nadir photo spots for a camera check, centred on the plan, high enough to clear everything with room. */
export interface CameraCheckPlan {
  center: LatLon;
  radiusM: number;
  /** Height above the takeoff point. */
  altM: number;
  /** Photo spots around the circle, all facing the same way (north) with the camera straight down. */
  spots: LatLon[];
  /** Distance between photos, metres (the stereo baseline). */
  spacingM: number;
  /** Height left between the circle and the highest thing around it, metres (40 m things assumed where nothing is known). */
  roomM: number;
  /** The 120 m limit cut the planned room. */
  short: boolean;
  /** Ground or obstacle heights are missing for part of the circle. */
  gaps: boolean;
}

/**
 * Plans the camera check circle: centred on the plan's points, radius so the circle passes over the middle of the area
 * (at least 25 m, at most 150 m), flown at clearance + 30 m above the highest surface found around the circle (at least
 * 60 m above the takeoff), photos every spacing metres (about 1/8 of the photo footprint's width, for strong overlap).
 * The drone faces north at every spot so neighbouring photos differ only by the move between them.
 */
export function planCameraCheck(points: LatLon[], takeoff: LatLon | null, elev: ElevationFn | null, model: SurfaceModel,
  o: SurfaceOptions & { hfovDeg?: number } = {}): CameraCheckPlan | null {
  if (!points.length) return null;
  const p = opt(o);
  const c0 = points.reduce((s, q) => ({ lat: s.lat + q.lat / points.length, lon: s.lon + q.lon / points.length }), { lat: 0, lon: 0 });
  const far = Math.max(...points.map((q) => distanceM(c0, q)));
  const radiusM = Math.min(150, Math.max(25, far * 0.6));
  const tgRaw = takeoff && elev ? elev(takeoff) : null;
  const tg = tgRaw != null && Number.isFinite(tgRaw) ? tgRaw : null;
  const n0 = Math.max(12, Math.ceil((2 * Math.PI * radiusM) / 10));
  const ring = Array.from({ length: n0 }, (_, i) => {
    const a = (2 * Math.PI * i) / n0;
    return fromLocal(c0, { x: radiusM * Math.sin(a), y: radiusM * Math.cos(a) });
  });
  let top = -Infinity, gaps = tg == null;
  if (tg != null) for (const q of ring) {
    const s = surfaceAround(model, elev, q, p.bufferM, o), g = elev!(q);
    if (s.topM == null || s.unknown > 0) gaps = true;
    if (s.topM != null) top = Math.max(top, s.topM - tg);
    else if (g != null && Number.isFinite(g)) top = Math.max(top, g - tg + 40);
  }
  if (!Number.isFinite(top)) top = 40;
  const want = Math.max(60, top + p.clearanceM + 30), altM = Math.min(120, want);
  const hfov = ((o.hfovDeg ?? 84) * Math.PI) / 180 / 1.25; // photo width is the long side; use a little under the diagonal FOV
  const footprintW = 2 * altM * Math.tan(hfov / 2);
  const spacingM = Math.max(5, Math.min(20, footprintW / 8));
  const n = Math.max(12, Math.ceil((2 * Math.PI * radiusM) / spacingM));
  const spots = Array.from({ length: n }, (_, i) => {
    const a = (2 * Math.PI * i) / n;
    return fromLocal(c0, { x: radiusM * Math.sin(a), y: radiusM * Math.cos(a) });
  });
  return { center: c0, radiusM, altM, spots, spacingM: (2 * Math.PI * radiusM) / n, roomM: altM - top, short: want > altM, gaps };
}

/** Local metres east/north of a point from a centre (re-exported for the camera check matcher). */
export const localOf = toLocal;
