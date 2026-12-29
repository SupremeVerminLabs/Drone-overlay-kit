// Close-up route (docs/CLOSEUP_ROUTE.md): from a rough point model, a route round one structure at a generous distance:
// first a ring above it looking down, then rings down its sides with the camera level. Pure, no DOM.
//  - The structure is what stands up inside an outline the pilot drew on the model; the route goes round its convex hull.
//  - Every ring is checked against all of the model's points: the top ring goes over anything beside it, and a lower ring is
//    left out, with every ring under it, when something is in its way.
//  - No route is made when the model has no points beside part of it: what stands there is unknown.
//  - Heights inside a ring are level (ground heights take the slope out), so the check holds on a slope.
import { footprintM } from "./camera";
import { bearingDeg, deg, distanceM } from "./geo";
import { insideOutline } from "./measure";
import { frameToLatLon, type ModelFrame } from "./models/ground";
import { APP_MAX_ALT_M, APP_MIN_ALT_M, APP_MAX_WAYPOINTS, type DroneKind, type ElevationFn, type LatLon, type PathPoint } from "./types";

interface XY { x: number; y: number }

/** Distance from the structure, metres. The drone's GPS, the model's placement and a leg's allowed drift (5 m) all add up. */
export const CLOSEUP_MIN_M = 15, CLOSEUP_DEFAULT_M = 20, CLOSEUP_MAX_M = 40;
/** Nothing in the model may be this near a ring sideways and higher than HEIGHT_ROOM_M below it. */
export const SIDE_ROOM_M = 10, HEIGHT_ROOM_M = 5;
/** What stands less than this above the lowest ground inside the outline isn't a structure. */
const STANDS_M = 1.5;
/** The lowest ring, above the structure's ground. */
const LOWEST_M = HEIGHT_ROOM_M + 1;
const SIDE_OVERLAP = 0.7, ROW_OVERLAP = 0.6;

export interface Closeup {
  points: PathPoint[];
  structureHeightM: number;
  /** Ring heights above the structure's ground, in flying order (highest first). */
  ringsM: number[];
  /** Lower rings left out because something in the model is in the way or the ground is too near. */
  ringsLeftOut: number;
}

/** Convex hull, counter-clockwise (Andrew's monotone chain). */
export function convexHull(pts: XY[]): XY[] {
  const p = [...pts].sort((a, b) => a.x - b.x || a.y - b.y);
  const half = (list: XY[]) => {
    const out: XY[] = [];
    for (const q of list) {
      while (out.length > 1 && (out[out.length - 1].x - out[out.length - 2].x) * (q.y - out[out.length - 2].y) - (out[out.length - 1].y - out[out.length - 2].y) * (q.x - out[out.length - 2].x) <= 0) out.pop();
      out.push(q);
    }
    return out.slice(0, -1);
  };
  return [...half(p), ...half(p.reverse())];
}

/**
 * Evenly spaced spots round a counter-clockwise hull, at most stepM apart, each with the hull point it faces. They sit a little
 * further out than distM, so the straight lines between them (which cut the corners) stay distM away too.
 */
export function ringRound(hull: XY[], distM: number, stepM: number): Array<XY & { at: XY }> {
  const r = distM + stepM ** 2 / (8 * distM), curve: Array<XY & { at: XY }> = [];
  hull.forEach((c, i) => {
    const a = hull[(i + hull.length - 1) % hull.length], b = hull[(i + 1) % hull.length];
    const from = Math.atan2(c.y - a.y, c.x - a.x) - Math.PI / 2; // outward from the edge arriving here
    let turn = Math.atan2(b.y - c.y, b.x - c.x) - Math.PI / 2 - from;
    while (turn < 0) turn += 2 * Math.PI;
    const n = Math.ceil(turn / 0.03) + 1;
    for (let k = 0; k <= n; k++) { const t = from + (turn * k) / n; curve.push({ x: c.x + r * Math.cos(t), y: c.y + r * Math.sin(t), at: c }); }
  });
  curve.push(curve[0]);
  const along = [0];
  for (let i = 1; i < curve.length; i++) along.push(along[i - 1] + Math.hypot(curve[i].x - curve[i - 1].x, curve[i].y - curve[i - 1].y));
  const total = along[along.length - 1], n = Math.max(8, Math.ceil(total / stepM));
  let i = 1;
  return Array.from({ length: n }, (_, k) => {
    const s = (total * k) / n;
    while (along[i] < s) i++;
    const p = curve[i - 1], q = curve[i], f = (s - along[i - 1]) / (along[i] - along[i - 1] || 1), mix = (u: number, v: number) => u + (v - u) * f;
    return { x: mix(p.x, q.x), y: mix(p.y, q.y), at: { x: mix(p.at.x, q.at.x), y: mix(p.at.y, q.at.y) } };
  });
}

function segmentDistance2(px: number, py: number, a: XY, b: XY): number {
  const dx = b.x - a.x, dy = b.y - a.y, l2 = dx * dx + dy * dy;
  const t = l2 ? Math.min(1, Math.max(0, ((px - a.x) * dx + (py - a.y) * dy) / l2)) : 0;
  return (a.x + t * dx - px) ** 2 + (a.y + t * dy - py) ** 2;
}

/**
 * The route, or why there isn't one. outline: the pilot's outline on the model (model frame). zLow, zHigh: the viewer's height
 * clip, so stray points can be left out of the structure (they still count as something in the way). ground: ground heights.
 */
export function closeupRoute(
  xyz: Float32Array, count: number, frame: ModelFrame, outline: XY[], clip: [number, number], distM: number, drone: DroneKind, ground: ElevationFn,
): Closeup | { error: string } {
  if (frame.scale === "local" || frame.crs?.kind !== "utm") return { error: "This model has no place on the map, so a route can't be made from it. Build it with the photos' GPS or with ground control." };
  if (outline.length < 3) return { error: "Draw round the structure first." };
  const d = Math.min(CLOSEUP_MAX_M, Math.max(CLOSEUP_MIN_M, distM));
  const inside: number[] = [];
  for (let i = 0; i < count; i++) if (xyz[i * 3 + 2] >= clip[0] && xyz[i * 3 + 2] <= clip[1] && insideOutline(xyz[i * 3], xyz[i * 3 + 1], outline)) inside.push(i);
  if (inside.length < 50) return { error: "There are too few model points inside the outline." };
  // the lowest points stand for the ground: a stray point below only makes the structure count as taller
  const base = inside.map((i) => xyz[i * 3 + 2]).sort((a, b) => a - b)[Math.floor(inside.length * 0.01)];
  const tall = inside.filter((i) => xyz[i * 3 + 2] > base + STANDS_M);
  const hull = convexHull(tall.map((i) => ({ x: xyz[i * 3], y: xyz[i * 3 + 1] })));
  if (hull.length < 3) return { error: "Nothing stands up inside the outline. Draw it a little wider, so it takes in some ground round the structure." };
  let top = 0;
  for (const i of tall) top = Math.max(top, xyz[i * 3 + 2] - base);

  const fp = footprintM(d, drone), ring = ringRound(hull, d, fp.widthM * (1 - SIDE_OVERLAP));
  const place = (q: XY) => frameToLatLon(frame, q.x, q.y)!;
  const mid = { x: hull.reduce((s, q) => s + q.x, 0) / hull.length, y: hull.reduce((s, q) => s + q.y, 0) / hull.length };
  const midLl = place(mid), baseGround = ground(midLl), spots = ring.map((q) => ({ ...q, ll: place(q), faces: place(q.at) }));
  const grounds = spots.map((s) => ground(s.ll));
  if (baseGround == null || grounds.some((g) => g == null)) return { error: "Ground heights for this place aren't loaded. Check the internet connection and try again." };

  // the highest model point beside the ring, anywhere along it, and which spots have any model round them
  let beside = -Infinity;
  const seen = new Uint8Array(ring.length), room2 = SIDE_ROOM_M ** 2, reach = d + 2 * SIDE_ROOM_M;
  const xs = hull.map((q) => q.x), ys = hull.map((q) => q.y), x0 = Math.min(...xs) - reach, x1 = Math.max(...xs) + reach, y0 = Math.min(...ys) - reach, y1 = Math.max(...ys) + reach;
  for (let i = 0; i < count; i++) {
    const x = xyz[i * 3], y = xyz[i * 3 + 1], z = xyz[i * 3 + 2] - base;
    if (x < x0 || x > x1 || y < y0 || y > y1) continue;
    for (let k = 0; k < ring.length; k++) {
      if ((z <= beside && seen[k]) || segmentDistance2(x, y, ring[k], ring[(k + 1) % ring.length]) > room2) continue;
      seen[k] = 1;
      beside = Math.max(beside, z);
    }
  }

  const unseen = seen.filter((s) => !s).length;
  if (unseen) return { error: `The model shows nothing beside ${unseen} of the route's ${ring.length} spots, so a tree or a wall there couldn't be checked. Pick a shorter distance, or build the model from photos that reach further out.` };

  // over everything beside it, so there is always one ring to fly
  const above = Math.max(top + d / 2, beside + HEIGHT_ROOM_M), rows = Math.max(1, Math.ceil((top - LOWEST_M) / (fp.heightM * (1 - ROW_OVERLAP)) - 1e-9));
  const planned = [above, ...(top > LOWEST_M ? Array.from({ length: rows + 1 }, (_, i) => top - ((top - LOWEST_M) * i) / rows) : [LOWEST_M])];
  const lowestAgl = (h: number) => Math.min(...grounds.map((g) => h + baseGround - g!));
  const stop = planned.findIndex((h) => beside > h - HEIGHT_ROOM_M || lowestAgl(h) < APP_MIN_ALT_M);
  const ringsM = stop < 0 ? planned : planned.slice(0, stop);
  if (!ringsM.length) return { error: "The ground round the structure rises too close to the route. Try another distance, or fly this one by hand." };
  if (Math.max(...grounds.map((g) => above + baseGround - g!)) > APP_MAX_ALT_M) return { error: "The ring above the structure (and anything tall beside it) would be over 400 ft up, so this route can't be made." };
  if (ringsM.length * (ring.length + 1) > APP_MAX_WAYPOINTS) return { error: "That's more spots than the app can open. Draw a smaller outline or pick a greater distance." };

  const points: PathPoint[] = ringsM.flatMap((h, r) => {
    // back to the first spot, so the drop to the next ring is straight down beside ground already checked
    const lap = [...spots.keys(), 0].map((k) => ({
      lat: spots[k].ll.lat, lon: spots[k].ll.lon, aglM: h + baseGround - grounds[k]!,
      headingDeg: bearingDeg(spots[k].ll, r === 0 ? midLl : spots[k].faces),
      gimbalPitchDeg: r === 0 ? -deg(Math.atan2(above - top, distanceM(spots[k].ll, midLl))) : 0, actions: [{ type: "photo" as const }],
    }));
    lap[lap.length - 1].actions = [];
    return lap;
  });
  return { points, structureHeightM: top, ringsM, ringsLeftOut: planned.length - ringsM.length };
}

/** Where ground heights are needed before asking for a route: a box round the outline, out to the ring. */
export function closeupArea(frame: ModelFrame, outline: XY[], distM: number): LatLon[] {
  const xs = outline.map((q) => q.x), ys = outline.map((q) => q.y), r = distM * 1.1;
  return [[Math.min(...xs) - r, Math.min(...ys) - r], [Math.max(...xs) + r, Math.max(...ys) + r]].flatMap(([x, y]) => frameToLatLon(frame, x, y) ?? []);
}
