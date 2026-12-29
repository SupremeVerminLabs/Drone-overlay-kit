// Second lidar source for the above-obstacles mode: the USGS 3DEP lidar point clouds themselves, published on AWS as
// Entwine Point Tiles (EPT) in the public usgs-lidar-public bucket, found through the USGS 3DEP work-unit index.
// Used when the Planetary Computer height-above-ground tiles (core/lidar.ts) are unreachable or leave gaps.
//
// Adapted from Astra's pack 10 reader (DroneSurvey-10-Obstacle-Heights, NOTES.md): same index query, EPT hierarchy walk,
// noise and withheld-return filtering and per-cell highest return. Changes: it fills cells for SurfaceModel instead of
// a separate surface function, takes the corridor margin from the plan's buffer, and a grid with any failed read is
// flagged incomplete so the planner doesn't use it at all (a missing octree node could hide the treetop in a cell that
// still has lower points from another node).
//
// Cells are 2 m on the ground, in Web Mercator metres (EPT data here is EPSG:3857 horizontally, NAVD88 metres
// vertically, EPSG:5703). Heights are absolute (metres above sea level), not heights above ground.
import { bbox, distanceM, lerp, rad } from "./geo";
import type { LatLon } from "./types";

export const EPT_INDEX = "https://index.nationalmap.gov/arcgis/rest/services/3DEPElevationIndex/MapServer/24/query";
export const EPT_BUCKET = "https://usgs-lidar-public.s3.amazonaws.com";
export const EPT_HOSTS: ReadonlySet<string> = new Set(["index.nationalmap.gov", "usgs-lidar-public.s3.amazonaws.com"]);
/** Corridor blocks are 32 x 32 cells. */
const BLOCK = 32;
const MAX_BLOCKS = 512;
const MAX_PAGES = 128;
const MAX_NODES = 2048;
const R = 6378137;

export const mercator = (lat: number, lon: number) => ({ x: R * rad(lon), y: R * Math.asinh(Math.tan(rad(lat))) });

export interface EptPoint { x: number; y: number; z: number; classification: number; withheld?: boolean }
/** Reads one LAZ node and calls emit for every point (the worker decodes with laz-perf; tests pass fakes). */
export type ReadNode = (url: string, emit: (p: EptPoint) => void) => Promise<void>;
export type ReadJson = (url: string) => Promise<unknown>;

export interface EptSource { id: string; workunit: string; label: string; year: number | null; /** "YYYY-MM" the survey ended, when known. */ date?: string | null }

/** Highest usable return per cell. Plain object fields so it survives postMessage and IndexedDB. */
export interface EptGrid {
  /** Cell size in Web Mercator metres (2 m on the ground at the plan's latitude). */
  size: number;
  /** "i/j" -> [highest z, index into sources]. */
  cells: Map<string, [number, number]>;
  sources: EptSource[];
  /** "i/j" of every 32 x 32 block the corridor covers (cells outside them weren't looked for). */
  blocks: string[];
  /** True when any index, hierarchy or node read failed: the grid must not be used for heights. */
  incomplete: boolean;
  /** Plain words about what went wrong, or "". */
  error: string;
  /**
   * Only when asked for (opts.wires): points classed as wires (ASPRS 13 wire guard, 14 wire conductor) inside the
   * blocks, as [x, y, z, source index] in Web Mercator metres and metres above sea level. Display only (wireHint).
   */
  wires?: Array<[number, number, number, number]>;
  /** Only when asked for (opts.canopy): raw per-cell heights for a canopy height model (flight3d/trees.ts canopyFrom). */
  canopy?: CanopyRaw;
}

/**
 * Per 2 m cell, keyed by canopyKey(i, j): the highest vegetation return (ASPRS 3/4/5), the highest unclassified return
 * (0/1, used only for surveys that never class vegetation) and the lowest ground return (2). `vegSources`: indexes of
 * the surveys that class vegetation at all (many USGS surveys only class ground).
 */
export interface CanopyRaw {
  veg: Map<number, [number, number]>;
  other: Map<number, [number, number]>;
  ground: Map<number, number>;
  vegSources: number[];
}
export const VEG_CLASSES: ReadonlySet<number> = new Set([3, 4, 5]);
/** One number per cell (cell indexes stay well under 2^25 in Web Mercator at 2 m). */
export const canopyKey = (i: number, j: number) => i * 67_108_864 + (j + 33_554_432);
export const canopyCell = (k: number): [number, number] => {
  const i = Math.floor(k / 67_108_864);
  return [i, k - i * 67_108_864 - 33_554_432];
};

/** ASPRS classes for wires: 13 wire guard (shield), 14 wire conductor (phase). */
export const WIRE_CLASSES: ReadonlySet<number> = new Set([13, 14]);
/** The most wire points one read keeps. */
export const MAX_WIRE_POINTS = 50_000;

export interface EptReadOptions {
  /** Also collect classified wire points (grid.wires). */
  wires?: boolean;
  /** Treat the route as separate points (windows around each), not a path joining them. */
  separate?: boolean;
  /** Also keep the per-cell vegetation, unclassified and ground returns (grid.canopy) for measured trees. */
  canopy?: boolean;
}

export const eptSourceId = (workunit: string) => `ept:${workunit}`;

const key = (i: number, j: number) => `${i}/${j}`;
const blockOf = (i: number) => Math.floor(i / BLOCK);

/** Cell key of a spot in a grid of this size. */
export function eptCellKey(size: number, p: LatLon): string {
  const m = mercator(p.lat, p.lon);
  return key(Math.floor(m.x / size), Math.floor(m.y / size));
}

/** Highest return in the cell under a spot, with its source, or null (no returns there, or outside the corridor). */
export function eptTopAt(grid: EptGrid, p: LatLon): { z: number; source: EptSource } | null {
  const c = grid.cells.get(eptCellKey(grid.size, p));
  if (!c) return null;
  const source = grid.sources[c[1]];
  return source ? { z: c[0], source } : null;
}

interface Meta { bounds: number[]; dataType: string; hierarchyType: string; srs: { horizontal: string } }
interface Survey { workunit: string; collect_end: number | null; vert_crs: string | number }

/** The point-cloud blocks a corridor read touches, or null past MAX_BLOCKS (the read would fail). */
function corridorBlocks(route: LatLon[], marginM: number, size: number, separate?: boolean): Map<string, [number, number]> | null {
  const reach = Math.ceil((marginM + 4) / 2); // cells either side
  const blocks = new Map<string, [number, number]>();
  const pts = route.length === 1 ? [route[0], route[0]] : route;
  // Separate windows: each point is its own zero-length leg, so nothing between them is read.
  const legs: Array<[LatLon, LatLon]> = separate ? route.map((p) => [p, p]) : pts.slice(1).map((b, i) => [pts[i], b]);
  for (const [a, b] of legs) {
    const n = Math.max(1, Math.ceil(distanceM(a, b) / 5));
    for (let j = 0; j <= n; j++) {
      const q = lerp(a, b, j / n), m = mercator(q.lat, q.lon);
      const ci = m.x / size, cj = m.y / size;
      for (const dx of [-reach, 0, reach]) for (const dy of [-reach, 0, reach]) {
        const x = blockOf(Math.floor(ci + dx)), y = blockOf(Math.floor(cj + dy));
        blocks.set(key(x, y), [x, y]);
      }
      if (blocks.size > MAX_BLOCKS) return null;
    }
  }
  return blocks;
}

/**
 * Back-and-forth rows across a box, `gap` apart, top and bottom edges included: as a corridor route, a read with a margin
 * of at least gap / 2 covers the whole box.
 */
export function sweepRows(b: { x0: number; y0: number; x1: number; y1: number }, gap: number): Array<{ x: number; y: number }> {
  const n = Math.max(1, Math.ceil((b.y1 - b.y0) / gap)), out: Array<{ x: number; y: number }> = [];
  for (let i = 0; i <= n; i++) {
    const y = b.y0 + ((b.y1 - b.y0) * i) / n;
    out.push(...(i % 2 ? [{ x: b.x1, y }, { x: b.x0, y }] : [{ x: b.x0, y }, { x: b.x1, y }]));
  }
  return out;
}

/** True when readEptCorridor can read this corridor in one go (it fails past MAX_BLOCKS point-cloud blocks). */
export function eptCorridorFits(route: LatLon[], marginM: number): boolean {
  const bb = bbox(route, marginM + 4);
  return !!bb && bb.north - bb.south <= 1 && bb.east - bb.west <= 1 && !!corridorBlocks(route, marginM, 2 / Math.cos(rad((bb.north + bb.south) / 2)));
}

/** Reads the highest usable lidar return per 2 m cell along a corridor marginM either side of the route. Never throws. */
export async function readEptCorridor(route: LatLon[], marginM: number, readJson: ReadJson, readNode: ReadNode,
  progress?: (nodes: number) => void, opts: EptReadOptions = {}): Promise<EptGrid> {
  const grid: EptGrid = { size: 2, cells: new Map(), sources: [], blocks: [], incomplete: false, error: "" };
  if (opts.wires) grid.wires = [];
  const raw: CanopyRaw | null = opts.canopy ? { veg: new Map(), other: new Map(), ground: new Map(), vegSources: [] } : null;
  const vegSeen = new Set<number>();
  const fail = (why: string) => { grid.incomplete = true; grid.error ||= why; return grid; };
  const bb = bbox(route, marginM + 4);
  if (!bb) return grid;
  if (bb.north - bb.south > 1 || bb.east - bb.west > 1 || Math.abs(bb.north) > 85 || Math.abs(bb.south) > 85)
    return fail("The area is too large for one lidar point-cloud request. Split the mission.");
  grid.size = 2 / Math.cos(rad((bb.north + bb.south) / 2));
  const blocks = corridorBlocks(route, marginM, grid.size, opts.separate);
  if (!blocks) return fail("The lidar corridor is too large for one point-cloud request. Split the route.");
  grid.blocks = [...blocks.keys()];

  const query = new URLSearchParams({
    f: "json", geometryType: "esriGeometryEnvelope", inSR: "4326", spatialRel: "esriSpatialRelIntersects",
    geometry: [bb.west, bb.south, bb.east, bb.north].join(","), returnGeometry: "false", outFields: "workunit,collect_end,vert_crs",
  });
  let index: { features?: Array<{ attributes: Survey }>; exceededTransferLimit?: boolean };
  try { index = (await readJson(`${EPT_INDEX}?${query}`)) as typeof index; }
  catch (e) { return fail(`The USGS lidar index couldn't be reached (${(e as Error).message}).`); }
  if (!Array.isArray(index?.features) || index.exceededTransferLimit) return fail("The USGS lidar index answer was incomplete.");
  const surveys = index.features.map((f) => f.attributes)
    .filter((a) => a && String(a.vert_crs) === "5703" && typeof a.workunit === "string" && /^[a-z0-9_-]+$/i.test(a.workunit));
  surveys.sort((a, b) => (b.collect_end ?? 0) - (a.collect_end ?? 0));

  let nodesRead = 0;
  for (const survey of surveys) {
    const year = survey.collect_end ? new Date(survey.collect_end).getUTCFullYear() : null;
    const root = `${EPT_BUCKET}/${survey.workunit}`;
    let meta: Meta;
    try { meta = (await readJson(`${root}/ept.json`)) as Meta; }
    catch (e) {
      // 403/404: this work unit has no EPT publication; anything else is a failed read.
      if (!/\((403|404)\)$/.test((e as Error).message)) fail(`A lidar point cloud couldn't be read (${(e as Error).message}).`);
      continue;
    }
    if (String(meta?.srs?.horizontal) !== "3857" || meta.dataType !== "laszip" || meta.hierarchyType !== "json") continue;
    const [x0, y0, , x1, y1] = meta.bounds ?? [];
    if (!(x1 > x0 && y1 > y0)) continue;
    const side = grid.size * BLOCK;
    const touches = (id: string) => {
      const [depth, x, y] = id.split("-").map(Number);
      const w = (x1 - x0) / 2 ** depth, h = (y1 - y0) / 2 ** depth;
      const left = (x0 + x * w) / side, bottom = (y0 + y * h) / side;
      for (const [i, j] of blocks.values()) if (i + 1 >= left && i <= left + w / side && j + 1 >= bottom && j <= bottom + h / side) return true;
      return false;
    };
    const srcIndex = grid.sources.length;
    const date = survey.collect_end ? new Date(survey.collect_end).toISOString().slice(0, 7) : null;
    const source: EptSource = { id: eptSourceId(survey.workunit), workunit: survey.workunit, label: `USGS 3DEP lidar point cloud, ${survey.workunit}`, year, date };
    // EPT is additive: interior nodes hold points too, so keep every node that touches the corridor, at every depth.
    const pages = new Set(["0-0-0-0"]), nodes = new Set<string>();
    try {
      for (const page of pages) {
        const entries = (await readJson(`${root}/ept-hierarchy/${page}.json`)) as Record<string, number>;
        for (const [id, count] of Object.entries(entries ?? {})) {
          if (!/^\d+-\d+-\d+-\d+$/.test(id) || !touches(id)) continue;
          if (count === -1) pages.add(id);
          else if (count > 0) nodes.add(id);
        }
        if (pages.size > MAX_PAGES || nodes.size > MAX_NODES) throw new Error("too many lidar tiles for one request; split the mission");
      }
      const todo = [...nodes];
      const worker = async () => {
        while (todo.length) {
          const id = todo.pop()!;
          try {
            await readNode(`${root}/ept-data/${id}.laz`, (p) => {
              if (p.withheld || p.classification === 7 || p.classification === 18 || !Number.isFinite(p.z)) return;
              const i = Math.floor(p.x / grid.size), j = Math.floor(p.y / grid.size);
              if (!blocks.has(key(blockOf(i), blockOf(j)))) return;
              if (grid.wires && WIRE_CLASSES.has(p.classification) && grid.wires.length < MAX_WIRE_POINTS) grid.wires.push([p.x, p.y, p.z, srcIndex]);
              if (raw) {
                const ck = canopyKey(i, j), c = p.classification;
                if (c === 2) { const g = raw.ground.get(ck); if (g == null || p.z < g) raw.ground.set(ck, p.z); }
                else if (VEG_CLASSES.has(c) || c <= 1) {
                  const m = c <= 1 ? raw.other : raw.veg, t = m.get(ck);
                  if (c > 1) vegSeen.add(srcIndex);
                  if (!t || t[0] < p.z) m.set(ck, [p.z, srcIndex]);
                }
              }
              const k = key(i, j);
              const c = grid.cells.get(k);
              if (!c || c[0] < p.z) grid.cells.set(k, [p.z, srcIndex]);
            });
            progress?.(++nodesRead);
          } catch (e) { fail(`A lidar tile didn't load (${(e as Error).message}).`); }
        }
      };
      await Promise.all([worker(), worker(), worker(), worker()]);
    } catch (e) { fail(`A lidar point cloud couldn't be read (${(e as Error).message}).`); }
    grid.sources.push(source); // always, so cell source indexes stay aligned
  }
  if (raw) { raw.vegSources = [...vegSeen]; grid.canopy = raw; }
  return grid;
}

/** A point-cloud grid made plain for postMessage / IndexedDB (Map -> entries). */
export interface EptGridJson { size: number; cells: Array<[string, [number, number]]>; sources: EptSource[]; blocks: string[]; incomplete: boolean; error: string }
export const eptToJson = (g: EptGrid): EptGridJson => ({ ...g, cells: [...g.cells] });
export const eptFromJson = (g: EptGridJson): EptGrid => ({ ...g, cells: new Map(g.cells) });

export const unMercator = (x: number, y: number): LatLon => ({ lat: (Math.atan(Math.sinh(y / R)) * 180) / Math.PI, lon: (x / R) * 180 / Math.PI });

/** What the classified wire points say near one crossing, or why there's nothing to say. Display only. */
export type WireHintResult =
  | { kind: "found"; lowestAglM: number; highestAglM: number; points: number; source: string; year: number | null }
  | { kind: "none"; reason: string };

/** Wire points this far either way along the line from the crossing count. */
export const WIRE_HINT_ALONG_M = 40;

/**
 * The lowest and highest classified wire point within halfWidthM of the line and WIRE_HINT_ALONG_M of the crossing,
 * above the ground under each point. A planning hint only: it never fills in a wire height or counts as clear.
 */
export function wireHint(grid: EptGrid, at: LatLon, line: LatLon[], halfWidthM: number, ground: (p: LatLon) => number | null): WireHintResult {
  if (grid.incomplete) return { kind: "none", reason: `The lidar point cloud couldn't be read in full${grid.error ? ` (${grid.error})` : ""}, so nothing is shown.` };
  if (!grid.wires) return { kind: "none", reason: "Wire points weren't looked for." };
  if (!grid.sources.length) return { kind: "none", reason: "No USGS lidar point cloud covers this crossing." };
  const kx = (Math.PI / 180) * 6371008.8 * Math.cos((at.lat * Math.PI) / 180), ky = (Math.PI / 180) * 6371008.8;
  const xy = (p: LatLon) => ({ x: (p.lon - at.lon) * kx, y: (p.lat - at.lat) * ky });
  const segs = line.map(xy);
  const distLine = (q: { x: number; y: number }) => {
    let d = Infinity;
    for (let k = 0; k + 1 < segs.length; k++) {
      const a = segs[k], b = segs[k + 1], dx = b.x - a.x, dy = b.y - a.y, l2 = dx * dx + dy * dy;
      const t = l2 > 0 ? Math.min(1, Math.max(0, ((q.x - a.x) * dx + (q.y - a.y) * dy) / l2)) : 0;
      d = Math.min(d, Math.hypot(q.x - a.x - dx * t, q.y - a.y - dy * t));
    }
    return d;
  };
  let lo: { agl: number; src: number } | null = null, hi = -Infinity, n = 0, noGround = 0, near = 0;
  for (const [x, y, z, src] of grid.wires) {
    const p = unMercator(x, y);
    const q = xy(p);
    if (Math.hypot(q.x, q.y) > Math.hypot(WIRE_HINT_ALONG_M, halfWidthM) || distLine(q) > halfWidthM) continue;
    near++;
    const g = ground(p);
    if (g == null || !Number.isFinite(g)) { noGround++; continue; }
    const agl = z - g;
    n++;
    if (!lo || agl < lo.agl) lo = { agl, src };
    if (agl > hi) hi = agl;
  }
  if (!lo) {
    if (near > 0) return { kind: "none", reason: "Wire points were found, but the ground height under them isn't known." };
    return grid.wires.length
      ? { kind: "none", reason: "The lidar has wire points nearby, but none within the bubble at this crossing." }
      : { kind: "none", reason: "No wire points are classified in the lidar here (many USGS surveys don't classify wires)." };
  }
  const s = grid.sources[lo.src];
  return { kind: "found", lowestAglM: lo.agl, highestAglM: hi, points: n, source: s?.label ?? "USGS 3DEP lidar point cloud", year: s?.year ?? null };
}
