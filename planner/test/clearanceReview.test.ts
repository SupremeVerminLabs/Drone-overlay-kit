import { describe, expect, it } from "vitest";
import { clearanceReview, placeAt, type ReviewData } from "../src/core/clearanceReview";
import { lonLatToTile, tileToLonLat } from "../src/core/elevation";
import { destination, distanceM, toLocal } from "../src/core/geo";
import { SURFACE_ZOOM, SurfaceModel } from "../src/core/surface";
import type { Obstacle } from "../src/core/obstacleTypes";
import type { LatLon } from "../src/core/types";

const HOME: LatLon = { lat: 38.905, lon: -120.838 };
const at = (north: number, east = 0) => destination(destination(HOME, 0, north), 90, east);

/** Lidar height above ground round HOME from fn (NaN = no data). */
function lidar(fn: (p: LatLon) => number): SurfaceModel {
  const m = new SurfaceModel(), W = 64;
  m.addSource({ id: "lidar:A", kind: "lidar", label: "TEST", year: 2026 });
  const nw = lonLatToTile(at(500, -500).lat, at(500, -500).lon, SURFACE_ZOOM), se = lonLatToTile(at(-300, 500).lat, at(-300, 500).lon, SURFACE_ZOOM);
  for (let x = Math.floor(nw.x); x <= Math.floor(se.x); x++) for (let y = Math.floor(nw.y); y <= Math.floor(se.y); y++) {
    const values = new Float32Array(W * W);
    for (let j = 0; j < W; j++) for (let i = 0; i < W; i++) values[j * W + i] = fn(tileToLonLat(x + (i + 0.5) / W, y + (j + 0.5) / W, SURFACE_ZOOM));
    m.addTile({ z: SURFACE_ZOOM, x, y, width: W, height: W, values, sourceId: "lidar:A" });
  }
  return m;
}
const open = lidar(() => 0);
const data = (o: Partial<ReviewData> = {}): ReviewData => ({
  home: HOME, elev: () => 800, model: open, surface: { bufferM: 5, growthMPerYear: 0, nowYear: 2026 }, obstacles: [], obstacleBufferM: 30,
  obstaclesUnknown: () => null, ...o,
});
/** North from home at one height: 0, 150 and 300 m. */
const north = (altM = 40) => [0, 150, 300].map((n) => ({ ...at(n), altM }));
const line = (o: Partial<Obstacle> = {}): Obstacle => ({
  id: "w", source: "osm", kind: "powerline", name: "Power line", heightM: 25, heightKnown: false,
  geometry: { type: "line", pts: [at(200, -300), at(200, 300)] }, ...o,
});

describe("clearanceReview", () => {
  it("lists nothing over open, known ground above the threshold", () => {
    expect(clearanceReview(north(), 15, data()).spots).toEqual([]);
  });

  it("lists a treetop run once, at its lowest gap, and can jump to it", () => {
    const tree = at(100);
    const r = clearanceReview(north(), 15, data({ model: lidar((p) => (distanceM(p, tree) < 6 ? 30 : 0)) }));
    expect(r.spots).toHaveLength(1);
    expect(r.spots[0]).toMatchObject({ kind: "surface", at: { leg: 0 } });
    expect(r.spots[0].gapM).toBeCloseTo(10, 1);
    expect(Math.abs(r.spots[0].at!.t * 150 - 100)).toBeLessThan(4); // beside the tree, not where the buffer first touches it
  });

  it("lists missing lidar as unknown, and still reads the bare ground there without calling it a treetop", () => {
    const hill = (p: LatLon) => 800 + (Math.abs(toLocal(HOME, p).y - 250) < 20 ? 32 : 0);
    const r = clearanceReview(north(), 15, data({ elev: hill, model: lidar((p) => (toLocal(HOME, p).y > 200 ? NaN : 0)) }));
    const ground = r.spots.filter((s) => s.gapM != null), unknown = r.spots.filter((s) => s.gapM == null);
    expect(ground.map((s) => s.kind)).toEqual(["ground"]);
    expect(ground[0].gapM).toBeCloseTo(8, 1);
    expect(unknown).toHaveLength(1);
    expect(unknown[0].kind).toBe("surface");
    expect(unknown[0].lengthM).toBeGreaterThan(95);
  });

  it("keeps the pilot's assumed height out: a place without lidar stays unknown", () => {
    const r = clearanceReview(north(), 15, data({ model: new SurfaceModel(), surface: { bufferM: 5, assumeUnknownM: 2 } }));
    expect(r.spots).toMatchObject([{ kind: "surface", gapM: null }]);
  });

  it("lists missing ground as unknown, for the path, at home and under an obstacle", () => {
    const gap = (p: LatLon) => (toLocal(HOME, p).y > 180 ? null : 800);
    const r = clearanceReview(north(90), 15, data({ elev: gap, obstacles: [line()] }));
    expect(r.spots.map((s) => [s.kind, s.gapM])).toEqual(expect.arrayContaining([["ground", null], ["wire", null]]));
    expect(r.spots.every((s) => s.gapM == null)).toBe(true);
    const h = clearanceReview(north(), 15, data({ elev: () => null, obstacles: [line()] }));
    expect(h.spots).toMatchObject([{ kind: "home", gapM: null, at: null }]);
  });

  it("lists a power line crossing over its top, with the measured top when the pilot gave one", () => {
    const r = clearanceReview(north(), 20, data({ obstacles: [line()] }));
    expect(r.spots).toHaveLength(1);
    expect(r.spots[0]).toMatchObject({ kind: "wire", name: "Power line", assumed: true, at: { leg: 1 } });
    expect(r.spots[0].gapM).toBeCloseTo(15, 3);
    expect(r.spots[0].at!.t).toBeCloseTo(1 / 3, 2);
    const m = clearanceReview(north(), 20, data({ obstacles: [line()], plans: { w: { mode: "under", topAglM: 35, bottomAglM: 20 } } }));
    expect(m.spots).toMatchObject([{ kind: "wire", assumed: false, under: true }]);
    expect(m.spots[0].gapM).toBeCloseTo(5, 3);
  });

  it("lists an obstacle beside a path of one single spot", () => {
    const tower: Obstacle = { id: "t", source: "faa", kind: "tower", name: "Tower", heightM: 60, heightKnown: true, geometry: { type: "point", p: at(10) } };
    const r = clearanceReview([{ ...HOME, altM: 40 }], 15, data({ obstacles: [tower] }));
    expect(r.spots).toMatchObject([{ kind: "obstacle", gapM: -20, at: { leg: 0, t: 0 } }]);
  });

  it("says so when the known obstacles didn't load", () => {
    const r = clearanceReview(north(), 15, data({ obstaclesUnknown: () => "Power lines aren't loaded." }));
    expect(r.spots).toMatchObject([{ kind: "obstacle", gapM: null, at: null, why: "Power lines aren't loaded." }]);
  });

  it("never reads a broken height or threshold as clear, and puts the lowest gap first", () => {
    const bad = north().map((p, i) => (i === 1 ? { ...p, altM: NaN } : p));
    expect(clearanceReview(bad, 15, data()).spots.some((s) => s.gapM == null && s.at)).toBe(true);
    expect(clearanceReview(north(), NaN, data()).spots.length).toBeGreaterThan(0);
    const r = clearanceReview(north(), 25, data({ obstacles: [line({ heightM: 30 })], model: lidar((p) => (distanceM(p, at(60)) < 6 ? 20 : 0)) }));
    expect(r.spots.map((s) => Math.round(s.gapM!))).toEqual([10, 20]);
  });
});

describe("placeAt", () => {
  it("finds the leg, skips one with no length and stays on the path", () => {
    expect(placeAt([0, 100, 100, 200], 50)).toEqual({ leg: 0, t: 0.5 });
    expect(placeAt([0, 100, 100, 200], 100)).toEqual({ leg: 2, t: 0 });
    expect(placeAt([0, 100], 500)).toEqual({ leg: 0, t: 1 });
    expect(placeAt([0, 0], 0)).toEqual({ leg: 0, t: 0 });
  });
});
