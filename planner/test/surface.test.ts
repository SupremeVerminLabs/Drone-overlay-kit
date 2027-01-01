import { describe, expect, it } from "vitest";
import {
  ASSUMED_SOURCE_ID, POINT_CACHE_MAX, SURFACE_ZOOM, SurfaceModel, UNKNOWN_SOURCE_ID, applySurfaceHeights, planCameraCheck, sourceText,
  surfaceAround, surfaceProfile, type HagTile, type PointCache,
} from "../src/core/surface";
import { lonLatToTile, tileToLonLat } from "../src/core/elevation";
import { destination, distanceM, lerp } from "../src/core/geo";
import type { LatLon, RouteWaypoint } from "../src/core/types";

const HOME: LatLon = { lat: 38.905, lon: -120.838 };
const NOW = 2026;

/** Tiles covering a box around HOME, height above ground from fn (NaN = no data). */
function model(fn: (p: LatLon) => number, opts: { year?: number | null; padM?: number; skip?: (x: number, y: number) => boolean } = {}): SurfaceModel {
  const m = new SurfaceModel();
  m.addSource({ id: "lidar:A", kind: "lidar", label: "USGS 3DEP lidar, TEST_A", year: opts.year === undefined ? NOW : opts.year });
  const pad = opts.padM ?? 400;
  const nw = lonLatToTile(destination(HOME, 0, pad).lat, destination(HOME, 270, pad).lon, SURFACE_ZOOM);
  const se = lonLatToTile(destination(HOME, 180, pad).lat, destination(HOME, 90, pad).lon, SURFACE_ZOOM);
  const W = 64;
  for (let x = Math.floor(nw.x); x <= Math.floor(se.x); x++) for (let y = Math.floor(nw.y); y <= Math.floor(se.y); y++) {
    m.markTried(x, y);
    if (opts.skip?.(x, y)) continue;
    const values = new Float32Array(W * W);
    for (let j = 0; j < W; j++) for (let i = 0; i < W; i++) values[j * W + i] = fn(tileToLonLat(x + (i + 0.5) / W, y + (j + 0.5) / W, SURFACE_ZOOM));
    const t: HagTile = { z: SURFACE_ZOOM, x, y, width: W, height: W, values, sourceId: "lidar:A" };
    m.addTile(t);
  }
  return m;
}

const flat = () => 100;
const tree = (at: LatLon, r: number, h: number) => (p: LatLon) => (distanceM(p, at) <= r ? h : 0);

function wp(p: LatLon, index: number, altM = 30): RouteWaypoint {
  return { ...p, index, altM, aglM: altM, groundM: 100, heightRef: "terrain", speedMps: 3, headingDeg: null, gimbalPitchDeg: -90, actions: [{ type: "photo" }], item: 0 };
}

describe("surfaceAround", () => {
  it("finds a tree inside the disk and adds nothing outside it", () => {
    const t = destination(HOME, 90, 50);
    const m = model(tree(t, 3, 20));
    const near = surfaceAround(m, flat, destination(t, 0, 8), 10, { nowYear: NOW });
    expect(near.topM).toBeCloseTo(120, 0);
    expect(near.sourceId).toBe("lidar:A");
    expect(near.unknown).toBe(0);
    const far = surfaceAround(m, flat, destination(t, 0, 30), 10, { nowYear: NOW });
    expect(far.topM).toBeCloseTo(100, 0);
  });

  it("adds growth for the lidar's age, only where something stands", () => {
    const t = destination(HOME, 90, 50);
    const m = model(tree(t, 3, 20), { year: 2016 });
    const s = surfaceAround(m, flat, t, 5, { nowYear: NOW, growthMPerYear: 0.5 });
    expect(s.growthM).toBeCloseTo(5, 5);
    expect(s.topM).toBeCloseTo(125, 0);
    const open = surfaceAround(m, flat, destination(t, 0, 60), 5, { nowYear: NOW, growthMPerYear: 0.5 });
    expect(open.topM).toBeCloseTo(100, 0);
  });

  it("treats missing lidar as unknown, never as clear, unless an assumed height is set", () => {
    const m = model(() => NaN);
    const s = surfaceAround(m, flat, HOME, 10, { nowYear: NOW });
    expect(s.topM).toBeNull();
    expect(s.sourceId).toBe(UNKNOWN_SOURCE_ID);
    expect(s.unknown).toBe(s.total);
    const a = surfaceAround(m, flat, HOME, 10, { nowYear: NOW, assumeUnknownM: 40 });
    expect(a.topM).toBeCloseTo(140, 5);
    expect(a.sourceId).toBe(ASSUMED_SOURCE_ID);
    expect(a.assumed).toBe(a.total);
  });

  it("camera raises only lift the surface", () => {
    const m = model(tree(HOME, 3, 20));
    m.addSource({ id: "camera:1", kind: "camera", label: "Camera check", year: NOW, capturedAt: "2026-12-26T20:00:00Z" });
    m.addRaises([{ ...destination(HOME, 0, 40), topM: 135, radiusM: 3, sourceId: "camera:1" }]);
    m.addRaises([{ ...HOME, topM: 105, radiusM: 3, sourceId: "camera:1" }]); // lower than the lidar tree: ignored
    expect(surfaceAround(m, flat, destination(HOME, 0, 40), 5, { nowYear: NOW }).topM).toBe(135);
    const atTree = surfaceAround(m, flat, HOME, 2, { nowYear: NOW });
    expect(atTree.topM).toBeCloseTo(120, 0);
    expect(atTree.sourceId).toBe("lidar:A");
  });

  it("uses the highest of two overlapping lidar collections", () => {
    const m = model(tree(HOME, 3, 20));
    m.addSource({ id: "lidar:B", kind: "lidar", label: "USGS 3DEP lidar, TEST_B", year: NOW });
    const t = lonLatToTile(HOME.lat, HOME.lon, SURFACE_ZOOM);
    const W = 64, values = new Float32Array(W * W).fill(28);
    m.addTile({ z: SURFACE_ZOOM, x: Math.floor(t.x), y: Math.floor(t.y), width: W, height: W, values, sourceId: "lidar:B" });
    const s = surfaceAround(m, flat, HOME, 1, { nowYear: NOW });
    expect(s.topM).toBeCloseTo(128, 3);
    expect(s.sourceId).toBe("lidar:B");
  });

  it("gives the same answer from a shared cache as from a fresh look-up, wherever the disk moves", () => {
    const m = new SurfaceModel();
    const o = { nowYear: NOW, assumeUnknownM: 0 }; // no lidar: the top is the ground itself
    for (const lat of [-62, -33.9, 0, 38.905, 64.1]) for (const lon of [-120.838, 0.0003, 151.2]) {
      const c = { lat, lon };
      for (const east of [-10, 10]) {
        // the ground steps up 30 m at a line 10 m to one side
        const edge = destination(c, 90, east).lon;
        const rise = (p: LatLon) => ((east > 0 ? p.lon >= edge : p.lon <= edge) ? 30 : 0);
        for (const [bearing, dist] of [[0, 4], [180, 4], [0, 1], [45, 6], [0, 11], [180, 400]]) {
          const cache: PointCache = new Map();
          surfaceAround(m, rise, c, 12, o, cache);
          const moved = destination(c, bearing, dist);
          const warm = surfaceAround(m, rise, moved, 12, o, cache);
          expect(warm, `${lat},${lon} edge ${east} m, moved ${dist} m at ${bearing}`).toEqual(surfaceAround(m, rise, moved, 12, o));
          if (bearing !== 45) expect(warm.topM).toBe(30); // the diagonal move can leave the step out of reach
        }
      }
    }
  });

  it("keeps the cache within its limit without changing the answer", () => {
    const m = model(tree(destination(HOME, 90, 8), 3, 20));
    const filler = { top: 0, src: "x", gr: 0, ground: 0 };
    const cache: PointCache = new Map(Array.from({ length: POINT_CACHE_MAX - 50 }, (_, i) => [`filler ${i}`, filler]));
    const s = surfaceAround(m, flat, HOME, 12, { nowYear: NOW }, cache); // fills up part way through this disk
    expect(s).toEqual(surfaceAround(m, flat, HOME, 12, { nowYear: NOW }));
    expect(s.topM).toBeCloseTo(120, 0);
    expect(cache.size).toBeLessThan(s.total);
  });
});

describe("applySurfaceHeights", () => {
  const a = destination(HOME, 90, 20);
  const b = destination(HOME, 90, 120);

  it("puts every spot the clearance above the highest surface and keeps the clearance over a tree mid-leg", () => {
    const mid = lerp(a, b, 0.5);
    const m = model(tree(mid, 4, 25));
    const r = applySurfaceHeights([wp(a, 0), wp(b, 1)], HOME, flat, m, { nowYear: NOW, clearanceM: 10, bufferM: 10 });
    expect(r.complete).toBe(true);
    expect(r.route[0].altM).toBeCloseTo(10, 0);
    expect(r.route[r.route.length - 1].altM).toBeCloseTo(10, 0);
    expect(r.added).toBeGreaterThan(0);
    expect(r.route.every((w) => w.heightRef === "surface")).toBe(true);
    // Every looked-up point of the flown line clears the tree by at least the clearance.
    const prof = surfaceProfile(r.route, HOME, flat, m, { nowYear: NOW, clearanceM: 10, bufferM: 10 });
    for (const s of prof) expect(s.droneM - (s.surfaceM as number)).toBeGreaterThanOrEqual(10 - 0.06);
    // aglM is the height above the bare ground
    for (const w of r.route) expect(w.aglM).toBeCloseTo(w.altM + 100 - (w.groundM as number), 6);
    expect(r.route.filter((w) => w.added === "obstacle").every((w) => w.actions.length === 0)).toBe(true);
  });

  it("refuses to call unknown clear, and an assumed height completes it", () => {
    const tA = lonLatToTile(b.lat, b.lon, SURFACE_ZOOM);
    const m = model(() => 5, { skip: (x, y) => x === Math.floor(tA.x) && y === Math.floor(tA.y) });
    const r = applySurfaceHeights([wp(a, 0), wp(b, 1)], HOME, flat, m, { nowYear: NOW });
    expect(r.complete).toBe(false);
    expect(r.unknown).toBeGreaterThan(0);
    expect(r.unknownStretches).toHaveLength(1);
    const r2 = applySurfaceHeights([wp(a, 0), wp(b, 1)], HOME, flat, m, { nowYear: NOW, assumeUnknownM: 40 });
    expect(r2.complete).toBe(true);
    expect(r2.route[r2.route.length - 1].altM).toBeCloseTo(50, 0);
    expect(r2.sources.some((s) => s.kind === "assumed")).toBe(true);
  });

  it("waits for the takeoff ground and leaves the route alone without it", () => {
    const m = model(() => 0);
    const route = [wp(a, 0), wp(b, 1)];
    const r = applySurfaceHeights(route, HOME, () => null, m, { nowYear: NOW });
    expect(r.complete).toBe(false);
    expect(r.takeoffKnown).toBe(false);
    expect(r.route).toBe(route);
  });

  it("keeps the safe start climb's height as a floor and never goes below 5 m", () => {
    const m = model(() => 0);
    const climb = { ...wp(HOME, 0, 50), added: "climb" as const, actions: [] };
    const r = applySurfaceHeights([climb, wp(a, 1), wp(b, 2)], HOME, flat, m, { nowYear: NOW, clearanceM: 2 });
    expect(r.route[0].altM).toBe(50);
    expect(r.route[r.route.length - 1].altM).toBe(5);
  });

  it("flies legs level instead of past the spot limit", () => {
    const m = model((p) => 10 + 8 * Math.sin(distanceM(p, HOME) / 3));
    const r = applySurfaceHeights([wp(a, 0), wp(b, 1)], HOME, flat, m, { nowYear: NOW, maxSpots: 2 });
    expect(r.flatLegs).toBe(true);
    expect(r.route).toHaveLength(2);
    expect(r.route[0].altM).toBe(r.route[1].altM);
    const prof = surfaceProfile(r.route, HOME, flat, m, { nowYear: NOW });
    for (const s of prof) expect(s.droneM - (s.surfaceM as number)).toBeGreaterThanOrEqual(10 - 1e-6);
  });

  it("reports sources with their share and age", () => {
    const m = model(tree(lerp(a, b, 0.5), 4, 25), { year: 2018 });
    const r = applySurfaceHeights([wp(a, 0), wp(b, 1)], HOME, flat, m, { nowYear: NOW });
    expect(r.sources[0].id).toBe("lidar:A");
    expect(r.sources[0].share).toBeCloseTo(1, 2);
    expect(r.maxGrowthM).toBeCloseTo(4, 5);
    expect(sourceText(r.sources[0], NOW)).toBe("USGS 3DEP lidar, TEST_A (2018, 8 years old)");
  });
});

describe("planCameraCheck", () => {
  it("circles the area high above the tallest surface, all spots evenly spaced", () => {
    const m = model(tree(destination(HOME, 45, 60), 4, 35));
    const pts = [destination(HOME, 0, 100), destination(HOME, 90, 100), destination(HOME, 180, 100), destination(HOME, 270, 100)];
    const c = planCameraCheck(pts, HOME, flat, m, { nowYear: NOW });
    expect(c).not.toBeNull();
    expect(c!.altM).toBeGreaterThanOrEqual(60);
    expect(c!.radiusM).toBeGreaterThanOrEqual(25);
    expect(c!.spots.length).toBeGreaterThanOrEqual(12);
    const d = distanceM(c!.spots[0], c!.spots[1]);
    expect(Math.abs(d - c!.spacingM)).toBeLessThan(0.5);
  });
});
