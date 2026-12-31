// Buildings, power lines and towers for the 3D studio: the known obstacles (OpenStreetMap, FAA, the pilot's own) and
// every OpenStreetMap building outline, with roofs measured from the lidar where there is some. Pure (no three.js).
// Local metres: x east, y north, heights above home.
import type { LatLon } from "../core/types";
import type { Obstacle, ObstacleGeometry, ObstacleKind } from "../core/obstacleTypes";
import type { Footprint } from "../core/osmObstacles";
import { pathGap, type SurfacePoint, type Tree } from "./trees";
import { bubbleWidth } from "../core/powerLineBubble";
import { chooseRoof, type Roof } from "../core/roofs";

export type HeightSource = "you" | "lidar" | "map" | "floors" | "faa" | "assumed";
export interface XY { x: number; y: number }
export interface Structure {
  id: string;
  kind: ObstacleKind;
  name: string;
  shape: "point" | "line" | "polygon";
  pts: XY[];
  /** Ground under each point, above home (0 where unknown). */
  grounds: number[];
  heightM: number;
  source: HeightSource;
  /** The lidar source id, for a roof measured from lidar. */
  src?: string | null;
  /** Height the route check uses, when it differs from heightM (a map height beside a lidar roof). */
  checkedM?: number;
  /** Latitude/longitude shape, kept to save a height set by hand. */
  geometry: ObstacleGeometry;
  /**
   * Power lines and aerial cables: the keep-out bubble (core/powerLineBubble.ts), half-width either side, its top above
   * the ground (line top + obstacle clearance), and the wires' own spread either side.
   */
  bubble?: { halfWidthM: number; topAboveGroundM: number; spreadM: number };
  /** A building's roof shape, for drawing only (core/roofs.ts): its ridge is heightM, which the checks keep using. */
  roof?: Roof;
}

/** Inside a ring (even-odd rule). */
export function inside(p: XY, ring: XY[]): boolean {
  let hit = false;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const a = ring[i],
      b = ring[j];
    if (a.y > p.y !== b.y > p.y && p.x < ((b.x - a.x) * (p.y - a.y)) / (b.y - a.y) + a.x) hit = !hit;
  }
  return hit;
}

function box(pts: XY[]) {
  return {
    x0: Math.min(...pts.map((p) => p.x)), x1: Math.max(...pts.map((p) => p.x)),
    y0: Math.min(...pts.map((p) => p.y)), y1: Math.max(...pts.map((p) => p.y)),
  };
}

/**
 * Roof height from the lidar: the 90th percentile of surface minus ground (and minus the tree growth allowance,
 * which buildings don't get) at points every `step` m inside the outline, so an aerial or an overhanging tree
 * doesn't set it. Null when under half the outline has lidar.
 */
export function roofHeight(ring: XY[], sample: (x: number, y: number) => SurfacePoint, step = 2): { heightM: number; src: string | null } | null {
  const b = box(ring);
  const hs: number[] = [];
  let n = 0,
    src: string | null = null;
  for (let y = b.y0 + step / 2; y < b.y1; y += step)
    for (let x = b.x0 + step / 2; x < b.x1; x += step) {
      if (!inside({ x, y }, ring)) continue;
      n++;
      const s = sample(x, y);
      if (s.ground == null || s.top == null) continue;
      hs.push(Math.max(0, s.top - s.ground - (s.growth ?? 0)));
      src ??= s.src ?? null;
    }
  if (n === 0) {
    // Smaller than one step: read the middle.
    const c = { x: (b.x0 + b.x1) / 2, y: (b.y0 + b.y1) / 2 },
      s = sample(c.x, c.y);
    return s.ground != null && s.top != null ? { heightM: Math.max(0, s.top - s.ground - (s.growth ?? 0)), src: s.src ?? null } : null;
  }
  if (hs.length < n / 2) return null;
  hs.sort((a, c) => a - c);
  return { heightM: hs[Math.min(hs.length - 1, Math.floor(hs.length * 0.9))], src };
}

/**
 * Everything to draw: the known obstacles (trees the pilot set are drawn as trees instead), then building outlines that
 * aren't already a known obstacle. Buildings take the lidar roof where there is one, then the map's height; a building
 * with neither isn't drawn.
 */
export function toStructures(
  obstacles: Obstacle[],
  footprints: Footprint[],
  toXY: (p: LatLon) => XY,
  sample: (x: number, y: number) => SurfacePoint,
  /** The obstacle check's clearance over a top, for the power line bubbles' height (settings.obstacleClearanceM). */
  clearanceM = 15,
): Structure[] {
  const out: Structure[] = [];
  const ground = (q: XY) => sample(q.x, q.y).ground ?? 0;
  /** The lidar surface above the ground (without the tree growth allowance), for fitting a roof's shape. */
  const overGround = (x: number, y: number) => {
    const p = sample(x, y);
    return p.ground != null && p.top != null ? p.top - (p.growth ?? 0) - p.ground : null;
  };
  const known = new Set<string>();
  for (const o of obstacles) {
    if (o.kind === "tree") continue;
    known.add(o.id);
    const g = o.geometry,
      ll = g.type === "point" ? [g.p] : g.type === "line" ? g.pts : g.ring,
      pts = ll.map(toXY);
    const shape = g.type;
    let heightM = o.heightM,
      source: HeightSource = o.source === "you" ? "you" : o.source === "faa" ? "faa" : o.heightKnown ? "map" : "assumed",
      src: string | null = null,
      checkedM: number | undefined;
    if (o.kind === "building" && shape === "polygon" && o.source !== "you") {
      const roof = roofHeight(pts, sample);
      if (roof && roof.heightM >= 2) {
        if (Math.abs(roof.heightM - heightM) > 2) checkedM = heightM;
        heightM = roof.heightM;
        source = "lidar";
        src = roof.src;
      } else if (!o.heightKnown) source = "floors";
    }
    const roof = o.kind === "building" && shape === "polygon" ? chooseRoof(pts, heightM, {}, source === "lidar" ? overGround : undefined) : undefined;
    const wire = (o.kind === "powerline" || o.kind === "aerialway") && shape === "line";
    const bw = wire ? bubbleWidth(o) : null;
    out.push({
      id: o.id, kind: o.kind, name: o.name, shape, pts, grounds: pts.map(ground), heightM, source, src, checkedM, geometry: g,
      ...(roof ? { roof } : {}),
      ...(bw ? { bubble: { halfWidthM: bw.halfWidthM, topAboveGroundM: heightM + clearanceM, spreadM: bw.spreadM } } : {}),
    });
  }
  for (const f of footprints) {
    if (known.has(f.id)) continue;
    const pts = f.ring.map(toXY),
      roof = roofHeight(pts, sample);
    const heightM = roof && roof.heightM >= 2 ? roof.heightM : f.mapHeightM;
    if (heightM == null) continue;
    const source: HeightSource = roof && roof.heightM >= 2 ? "lidar" : f.mapHeightKnown ? "map" : "floors";
    out.push({ id: f.id, kind: "building", name: f.name, shape: "polygon", pts, grounds: pts.map(ground), heightM, source,
      src: source === "lidar" ? roof!.src : null, geometry: { type: "polygon", ring: f.ring },
      roof: chooseRoof(pts, heightM, f.roof, source === "lidar" ? overGround : undefined) });
  }
  return out;
}

/**
 * Points to measure the line against: along every edge every 5 m, and inside a building every 10 m, each covering the
 * gap to its neighbours (crownM) so nothing between them is missed.
 */
export function probes(s: Structure): Array<{ x: number; y: number; top: number; crownM: number }> {
  const out: Array<{ x: number; y: number; top: number; crownM: number }> = [];
  const top = (i: number) => (s.grounds[i] ?? 0) + s.heightM;
  const roof = Math.max(...s.pts.map((_, i) => top(i)));
  const edges = s.shape === "polygon" ? s.pts.length : s.pts.length - 1;
  if (s.pts.length === 1 || edges < 1) return s.pts.map((p, i) => ({ ...p, top: top(i), crownM: 1 }));
  for (let i = 0; i < edges; i++) {
    const j = (i + 1) % s.pts.length,
      a = s.pts[i],
      b = s.pts[j],
      n = Math.max(1, Math.ceil(Math.hypot(b.x - a.x, b.y - a.y) / 5));
    for (let k = 0; k < n; k++) {
      const u = k / n;
      out.push({ x: a.x + (b.x - a.x) * u, y: a.y + (b.y - a.y) * u, top: s.shape === "polygon" ? roof : top(i) + (top(j) - top(i)) * u, crownM: 2.5 });
    }
  }
  if (s.shape === "polygon") {
    const b = box(s.pts);
    for (let y = b.y0 + 5; y < b.y1; y += 10) for (let x = b.x0 + 5; x < b.x1; x += 10) if (inside({ x, y }, s.pts)) out.push({ x, y, top: roof, crownM: 7.1 });
  } else out.push({ ...s.pts.at(-1)!, top: top(s.pts.length - 1), crownM: 0 });
  return out;
}

/** How far the line passes above the structure's top at its lowest within reach (negative: below), or null. */
export function structureGap(s: Structure, path: Array<{ x: number; y: number; h: number }>, reachM: number): number | null {
  let gap: number | null = null;
  for (const p of probes(s)) {
    const g = pathGap(p, path, reachM);
    if (g != null && (gap == null || g < gap)) gap = g;
  }
  return gap;
}

/** Trees this close to a tower point are the tower itself in the lidar. */
export const TOWER_TREE_M = 6;
/** Least half-width of a wire corridor where lidar "trees" are dropped. */
export const MIN_WIRE_CORRIDOR_M = 6;

function segDistXY(p: XY, a: XY, b: XY): number {
  const dx = b.x - a.x, dy = b.y - a.y, l2 = dx * dx + dy * dy;
  const t = l2 > 0 ? Math.min(1, Math.max(0, ((p.x - a.x) * dx + (p.y - a.y) * dy) / l2)) : 0;
  return Math.hypot(p.x - a.x - dx * t, p.y - a.y - dy * t);
}

/**
 * Drops lidar "trees" that are really power line wires or towers: lidar sees the wires and towers as tall points, so
 * without this the 3D view grows a row of trees under every line. Inside each line's wire corridor (the wires' spread
 * + 2 m, at least 6 m either side) and within 6 m of a tower, a found tree isn't drawn. The pilot's own trees are kept.
 * Drawing only: the surface heights and every route check still use all of the lidar.
 */
export function notOnWires(trees: Tree[], structures: Structure[]): Tree[] {
  const lines = structures.filter((s) => (s.kind === "powerline" || s.kind === "aerialway") && s.shape === "line" && s.pts.length >= 2)
    .map((s) => ({ pts: s.pts, w: Math.max(MIN_WIRE_CORRIDOR_M, (s.bubble?.spreadM ?? 0) + 2), b: box(s.pts) }));
  const towers = structures.filter((s) => s.shape === "point" && s.kind !== "building" && s.kind !== "tree").map((s) => s.pts[0]);
  if (!lines.length && !towers.length) return trees;
  return trees.filter((t) => {
    if (t.mine) return true;
    if (towers.some((p) => Math.hypot(p.x - t.x, p.y - t.y) <= TOWER_TREE_M)) return false;
    for (const l of lines) {
      if (t.x < l.b.x0 - l.w || t.x > l.b.x1 + l.w || t.y < l.b.y0 - l.w || t.y > l.b.y1 + l.w) continue;
      for (let i = 1; i < l.pts.length; i++) if (segDistXY(t, l.pts[i - 1], l.pts[i]) <= l.w) return false;
    }
    return true;
  });
}
