import { describe, it, expect } from "vitest";
import { inside, probes, roofHeight, structureGap, toStructures, type Structure } from "../src/flight3d/structures";
import { makeMeasured, parseMeasured, withMeasured } from "../src/core/measured";
import { overpassBuildingsQuery, parseBuildings } from "../src/core/osmObstacles";
import type { Obstacle } from "../src/core/obstacleTypes";

const square = [{ x: 0, y: 0 }, { x: 20, y: 0 }, { x: 20, y: 20 }, { x: 0, y: 20 }];
/** Flat ground; a 9 m roof over the square with a 25 m aerial at one spot; lidar source "L", 1.5 m growth allowance. */
const sample = (x: number, y: number) => {
  const onRoof = x > 0 && x < 20 && y > 0 && y < 20;
  const aerial = Math.hypot(x - 3, y - 3) < 1.5;
  return { ground: 0, top: aerial ? 26.5 : onRoof ? 10.5 : 0, src: "L", growth: 1.5 };
};
// Local metres to lat/lon and back, 1e-5 degrees per metre (only for these tests).
const toXY = (p: { lat: number; lon: number }) => ({ x: (p.lon + 105) * 1e5, y: (p.lat - 40) * 1e5 });
const ll = (x: number, y: number) => ({ lat: 40 + y * 1e-5, lon: -105 + x * 1e-5 });

describe("3D buildings and lines", () => {
  it("tells inside from outside", () => {
    expect(inside({ x: 5, y: 5 }, square)).toBe(true);
    expect(inside({ x: 25, y: 5 }, square)).toBe(false);
  });
  it("reads a roof from the lidar without the aerial or the tree growth allowance", () => {
    expect(roofHeight(square, sample)).toEqual({ heightM: 9, src: "L" });
    expect(roofHeight(square, () => ({ ground: null, top: null }))).toBeNull();
  });
  it("draws obstacles and outlines, lidar roofs first, and skips buildings with no height", () => {
    const line: Obstacle = { id: "osm:way/1", source: "osm", kind: "powerline", name: "Power line", heightM: 25, heightKnown: false,
      geometry: { type: "line", pts: [ll(-50, 40), ll(50, 40)] } };
    const tall: Obstacle = { id: "osm:way/2", source: "osm", kind: "building", name: "Building", heightM: 15, heightKnown: true,
      geometry: { type: "polygon", ring: square.map((p) => ll(p.x, p.y)) } };
    const tree: Obstacle = { id: "you:t", source: "you", kind: "tree", name: "Tree", heightM: 9, heightKnown: true, geometry: { type: "point", p: ll(0, 0) } };
    const fps = [
      { id: "osm:way/2", ring: tall.geometry.type === "polygon" ? tall.geometry.ring : [], mapHeightM: 15, mapHeightKnown: true, name: "Building" },
      { id: "osm:way/3", ring: [ll(100, 100), ll(110, 100), ll(110, 110)], mapHeightM: 6, mapHeightKnown: false, name: "Building" },
      { id: "osm:way/4", ring: [ll(200, 200), ll(210, 200), ll(210, 210)], mapHeightM: null, mapHeightKnown: false, name: "Building" },
    ];
    const out = toStructures([line, tall, tree], fps, toXY, (x, y) => (x > 90 ? { ground: 0, top: null } : sample(x, y)));
    expect(out.map((s) => [s.id, s.source, Math.round(s.heightM)])).toEqual([
      ["osm:way/1", "assumed", 25], ["osm:way/2", "lidar", 9], ["osm:way/3", "floors", 6],
    ]);
    expect(out[1].checkedM).toBe(15);
    // The flat lidar roof stays flat; the outline with no lidar or tags has no house guess.
    expect(out[1].roof?.shape).toBe("flat");
    expect(out[2].roof?.shape).toBe("flat");
  });
  it("gives houses a roof shape whose ridge is the height the checks use", () => {
    const fp = { id: "osm:way/5", ring: [ll(100, 100), ll(112, 100), ll(112, 108), ll(100, 108)], mapHeightM: 8, mapHeightKnown: false,
      name: "Building", roof: { building: "house" } };
    const [house] = toStructures([], [fp], toXY, () => ({ ground: 0, top: null }));
    expect(house.roof).toMatchObject({ shape: "gabled", source: "guess", ridgeM: 8 });
    expect(house.heightM).toBe(8);
    expect(probes(house).every((p) => p.top === 8)).toBe(true);
  });
  it("measures the line against a roof's middle, not only its edges", () => {
    const big: Structure = { id: "b", kind: "building", name: "Warehouse", shape: "polygon", pts: [{ x: 0, y: 0 }, { x: 100, y: 0 }, { x: 100, y: 100 }, { x: 0, y: 100 }],
      grounds: [0, 0, 0, 0], heightM: 12, source: "lidar", geometry: { type: "point", p: ll(0, 0) } };
    expect(structureGap(big, [{ x: 50, y: 50, h: 20 }, { x: 50, y: 51, h: 20 }], 5)).toBe(8);
    expect(structureGap(big, [{ x: 400, y: 400, h: 20 }], 5)).toBeNull();
  });
  it("measures a power line along the wire", () => {
    const wire: Structure = { id: "w", kind: "powerline", name: "Power line", shape: "line", pts: [{ x: 0, y: 0 }, { x: 200, y: 0 }],
      grounds: [0, 20], heightM: 25, source: "assumed", geometry: { type: "point", p: ll(0, 0) } };
    // Crossing at the middle: the wire is 25 + 10 = 35 m up there.
    expect(structureGap(wire, [{ x: 100, y: -50, h: 40 }, { x: 100, y: 50, h: 40 }], 2)).toBeCloseTo(5, 6);
  });
});

describe("Heights you set on obstacles", () => {
  const osm: Obstacle = { id: "osm:way/9", source: "osm", kind: "powerline", name: "Power line", heightM: 25, heightKnown: false,
    geometry: { type: "line", pts: [ll(0, 0), ll(10, 0)] } };
  it("replaces the loaded obstacle, or is added when none is loaded", () => {
    const m = makeMeasured("osm:way/9", "powerline", "Power line", 14, osm.geometry)!;
    const b = makeMeasured("osm:way/77", "building", "Barn", 8, { type: "polygon", ring: [ll(0, 0), ll(5, 0), ll(5, 5)] })!;
    const out = withMeasured([osm], [m, b]);
    expect(out.map((o) => [o.id, o.source, o.heightM, o.heightKnown])).toEqual([["osm:way/9", "you", 14, true], ["osm:way/77", "you", 8, true]]);
    expect(withMeasured([osm], undefined)).toEqual([osm]);
  });
  it("drops damaged entries and keeps heights in range", () => {
    const list = parseMeasured([
      { id: "a", kind: "building", name: "Shed", heightM: 9000, geometry: { type: "point", p: ll(0, 0) } },
      { id: "b", kind: "spaceship", name: "?", heightM: 5, geometry: { type: "point", p: ll(0, 0) } },
      { id: "c", kind: "tower", heightM: 30, geometry: { type: "line", pts: [ll(0, 0)] } },
      { id: "a", kind: "tower", heightM: 30, geometry: { type: "point", p: ll(0, 0) } },
    ]);
    expect(list.map((m) => [m.id, m.heightM])).toEqual([["a", 600]]);
  });
});

describe("OpenStreetMap building outlines", () => {
  it("asks for every building in the box only", () => {
    const q = overpassBuildingsQuery({ west: -105, south: 40, east: -104.99, north: 40.01 });
    expect(q).toContain("[bbox:40.000000,-105.000000,40.010000,-104.990000]");
    expect(q).toContain('way["building"]');
  });
  it("reads outlines with and without heights", () => {
    const geom = [{ lat: 40, lon: -105 }, { lat: 40, lon: -104.9999 }, { lat: 40.0001, lon: -104.9999 }, { lat: 40, lon: -105 }];
    const out = parseBuildings({ elements: [
      { type: "way", id: 1, tags: { building: "yes", height: "12 m", name: "Hall" }, geometry: geom },
      { type: "way", id: 2, tags: { building: "house", "building:levels": "2" }, geometry: geom },
      { type: "way", id: 3, tags: { building: "no" }, geometry: geom },
      { type: "way", id: 4, tags: { building: "yes" }, geometry: geom.slice(0, 2) },
      { type: "node", id: 5, tags: { building: "yes" }, lat: 40, lon: -105 },
    ] });
    expect(out.map((f) => [f.id, f.mapHeightM, f.mapHeightKnown, f.name, f.ring.length])).toEqual([
      ["osm:way/1", 12, true, "Hall", 3], ["osm:way/2", 8, false, "Building", 3],
    ]);
  });
});

describe("lidar trees under power lines", () => {
  it("drops found trees in a wire corridor and at towers, keeps the pilot's own and trees outside", async () => {
    const { notOnWires } = await import("../src/flight3d/structures");
    const t = (x: number, y: number, mine?: string) => ({ x, y, ground: 0, top: 20, heightM: 20, crownM: 4, src: null, growthM: 0, ...(mine ? { mine } : {}) });
    const wire: Structure = { id: "l", kind: "powerline", name: "Power line", shape: "line", pts: [{ x: 0, y: 0 }, { x: 100, y: 0 }], grounds: [0, 0], heightM: 25,
      source: "assumed", geometry: { type: "line", pts: [] }, bubble: { halfWidthM: 32, topAboveGroundM: 40, spreadM: 7 } };
    const tower: Structure = { id: "t", kind: "tower", name: "Tower", shape: "point", pts: [{ x: 50, y: 60 }], grounds: [0], heightM: 30, source: "map", geometry: { type: "point", p: { lat: 0, lon: 0 } } };
    const kept = notOnWires([t(50, 3), t(50, 8.9), t(50, 9.5), t(52, 62), t(50, 4, "you:1"), t(200, 0)], [wire, tower]);
    expect(kept.map((k) => [k.x, k.y])).toEqual([[50, 9.5], [50, 4], [200, 0]]);
  });
  it("gives every power line a keep-out bubble when drawn", () => {
    const line: Obstacle = { id: "osm:way/9", source: "osm", kind: "powerline", name: "Power line (115 kV)", heightM: 25, heightKnown: false, voltageKv: 115,
      geometry: { type: "line", pts: [ll(-50, 40), ll(50, 40)] } };
    const [s] = toStructures([line], [], toXY, () => ({ ground: 0, top: null }), 15);
    expect(s.bubble).toEqual({ halfWidthM: 25, topAboveGroundM: 40, spreadM: 5 });
  });
});
