import { describe, expect, it } from "vitest";
import { closeupRoute, convexHull, HEIGHT_ROOM_M, ringRound, SIDE_ROOM_M, type Closeup } from "../src/core/closeup";
import { distanceM } from "../src/core/geo";
import { latLonToFrame, type ModelFrame } from "../src/core/models/ground";
import type { ElevationFn, LatLon } from "../src/core/types";

const frame: ModelFrame = { scale: "approximate", crs: { kind: "utm", zone: 10, south: false, datum: "WGS 84", epsg: 32610, vertical: "unknown", label: "UTM 10N" }, origin: [690000, 4310000, 300], vertical: "unknown" };
type P = [number, number, number];
/** A box of points on a flat (or sloping) floor. */
function scene(o: { w?: number; d?: number; h?: number; slope?: number; extra?: P[] } = {}): Float32Array {
  const { w = 12, d = 8, h = 9, slope = 0 } = o, pts: P[] = [];
  for (let x = -60; x <= 60; x += 2) for (let y = -60; y <= 60; y += 2) pts.push([x, y, slope * x]);
  for (let x = -w / 2; x <= w / 2; x += 0.5) for (let y = -d / 2; y <= d / 2; y += 0.5) pts.push([x, y, h]);
  for (let z = 0; z <= h; z += 0.5) for (let x = -w / 2; x <= w / 2; x += 0.5) pts.push([x, -d / 2, z], [x, d / 2, z]);
  return Float32Array.from([...pts, ...(o.extra ?? [])].flat());
}
const outline = [{ x: -9, y: -7 }, { x: 9, y: -7 }, { x: 9, y: 7 }, { x: -9, y: 7 }];
const flat: ElevationFn = () => 800;
const make = (xyz: Float32Array, dist = 20, ground = flat) => closeupRoute(xyz, xyz.length / 3, frame, outline, [-1e9, 1e9], dist, "MAVIC_AIR_2", ground);
const ok = (r: Closeup | { error: string }) => { if ("error" in r) throw new Error(r.error); return r; };
const local = (p: LatLon) => latLonToFrame(frame, p)!;
const toBox = (p: { x: number; y: number }) => Math.hypot(Math.max(0, Math.abs(p.x) - 6), Math.max(0, Math.abs(p.y) - 4));
const tree = (x: number, y: number, h: number): P[] => Array.from({ length: h * 4 }, (_, i) => [x, y, i / 4]);

describe("close-up route", () => {
  it("keeps the whole ring, corners cut and all, at the distance", () => {
    const hull = convexHull([{ x: 0, y: 0 }, { x: 10, y: 0 }, { x: 10, y: 6 }, { x: 0, y: 6 }, { x: 5, y: 3 }]);
    expect(hull).toHaveLength(4);
    const ring = ringRound(hull, 20, 9);
    ring.forEach((a, i) => {
      const b = ring[(i + 1) % ring.length];
      expect(Math.hypot(b.x - a.x, b.y - a.y)).toBeLessThanOrEqual(9.001);
      for (let t = 0; t <= 1; t += 0.1) {
        const x = a.x + (b.x - a.x) * t, y = a.y + (b.y - a.y) * t;
        expect(Math.hypot(Math.max(0, -x, x - 10), Math.max(0, -y, y - 6))).toBeGreaterThan(19.95);
      }
    });
  });

  it("goes over first, then down the sides, facing the structure", () => {
    const r = ok(make(scene()));
    expect(r.structureHeightM).toBeCloseTo(9, 1);
    expect(r.ringsM[0]).toBeCloseTo(19, 1);
    expect(r.ringsM.at(-1)).toBeCloseTo(6, 1);
    expect(r.ringsLeftOut).toBe(0);
    expect(r.uncheckedShare).toBe(0);
    for (const p of r.points) {
      const q = local(p);
      expect(toBox(q)).toBeGreaterThan(19.9);
      const a = (p.headingDeg! * Math.PI) / 180, on = toBox({ x: q.x + Math.sin(a) * 20, y: q.y + Math.cos(a) * 20 });
      expect(on).toBeLessThan(3);
    }
    expect(r.points[0].gimbalPitchDeg!).toBeLessThan(-15);
    expect(r.points.at(-2)!.gimbalPitchDeg).toBe(0);
    for (let i = 1; i < r.points.length; i++) if (Math.abs(r.points[i].aglM! - r.points[i - 1].aglM!) > 0.01) expect(distanceM(r.points[i], r.points[i - 1])).toBeLessThan(0.01);
  });

  it("never comes nearer than the least distance, whatever is asked", () => {
    for (const p of ok(make(scene(), 3)).points) expect(toBox(local(p))).toBeGreaterThan(14.9);
  });

  it("leaves out rings beside a tree, and lifts the top ring over a tall one", () => {
    const low = ok(make(scene({ extra: tree(26, 0, 8) })));
    expect(low.ringsLeftOut).toBeGreaterThan(0);
    for (const h of low.ringsM) expect(h).toBeGreaterThanOrEqual(7.75 + HEIGHT_ROOM_M);
    const tall = ok(make(scene({ extra: tree(26, 0, 30) })));
    expect(tall.ringsM).toEqual([29.75 + HEIGHT_ROOM_M]);
    expect(ok(make(scene({ extra: tree(26 + SIDE_ROOM_M + 3, 0, 30) }))).ringsLeftOut).toBe(0);
  });

  it("keeps rings level on a slope", () => {
    const slope: ElevationFn = (p) => 800 + 0.1 * local(p).x;
    const r = ok(make(scene({ slope: 0.1, h: 14 }), 20, slope));
    const lap = r.points.slice(0, r.points.length / r.ringsM.length).map((p) => p.aglM! + slope(p)!);
    expect(Math.max(...lap) - Math.min(...lap)).toBeLessThan(0.01);
    expect(Math.min(...r.points.map((p) => p.aglM!))).toBeGreaterThanOrEqual(5);
    expect(r.ringsLeftOut).toBeGreaterThan(0); // the hill is in the way of the lowest one
  });

  it("says why there is no route", () => {
    const err = (r: Closeup | { error: string }) => ("error" in r ? r.error : "");
    const s = scene();
    expect(err(closeupRoute(s, s.length / 3, { ...frame, scale: "local" }, outline, [-1e9, 1e9], 20, "MINI_2", flat))).toMatch(/no place on the map/);
    expect(err(make(scene({ h: 1 })))).toMatch(/Nothing stands up/);
    expect(err(make(s, 20, () => null))).toMatch(/Ground heights/);
    expect(err(make(scene({ extra: tree(26, 0, 125) })))).toMatch(/400 ft/);
  });

  it("reports how much of the ring the model doesn't cover", () => {
    const s = scene(), kept = Float32Array.from(Array.from({ length: s.length / 3 }, (_, i) => [s[i * 3], s[i * 3 + 1], s[i * 3 + 2]] as P).filter((p) => p[0] < 10).flat());
    expect(ok(make(kept)).uncheckedShare).toBeGreaterThan(0.2);
  });
});
