import { describe, it, expect } from "vitest";
import { parseBuildings } from "../src/core/osmObstacles";
import { area, chooseRoof, minRect, roofFaces, type Roof, type XY } from "../src/core/roofs";

const rect = (w: number, d: number, turn = 0, cx = 0, cy = 0): XY[] =>
  [[-w / 2, -d / 2], [w / 2, -d / 2], [w / 2, d / 2], [-w / 2, d / 2]].map(([x, y]) => ({
    x: cx + x * Math.cos(turn) - y * Math.sin(turn), y: cy + x * Math.sin(turn) + y * Math.cos(turn),
  }));
const facesArea = (r: ReturnType<typeof roofFaces>) => r.faces.reduce((m, f) => m + area(f.pts), 0);
const along = (a: number, b: number) => Math.abs(Math.cos(a - b)) > 0.99;

describe("house roofs", () => {
  it("finds the smallest rectangle round a turned house", () => {
    const r = minRect(rect(10, 6, 0.4, 5, 7));
    expect(r.halfL).toBeCloseTo(5);
    expect(r.halfW).toBeCloseTo(3);
    expect(r.cx).toBeCloseTo(5);
    expect(r.cy).toBeCloseTo(7);
    expect(along(r.angle, 0.4)).toBe(true);
  });

  it("builds a gable: two faces over the whole house, walls up to the ridge at the ends", () => {
    const ring = rect(10, 6), roof: Roof = { shape: "gabled", eaveM: 4, ridgeM: 7, angle: 0, source: "map" };
    const r = roofFaces(ring, roof);
    expect(r.faces).toHaveLength(2);
    expect(facesArea(r)).toBeCloseTo(60);
    for (const f of r.faces) f.pts.forEach((p, i) => expect(f.h[i]).toBeCloseTo(Math.abs(p.y) < 1e-6 ? 7 : 4));
    expect(r.walls).toHaveLength(6);
    expect(r.walls.filter((w) => Math.abs(w.h - 7) < 1e-6)).toHaveLength(2);
  });

  it("builds a hip roof with its ridge short of the ends", () => {
    const r = roofFaces(rect(10, 6), { shape: "hipped", eaveM: 3, ridgeM: 6, angle: 0, source: "map" });
    expect(r.faces).toHaveLength(4);
    expect(facesArea(r)).toBeCloseTo(60);
    const top = r.faces.flatMap((f) => f.pts.filter((_, i) => Math.abs(f.h[i] - 6) < 1e-6));
    expect(Math.max(...top.map((p) => Math.abs(p.x)))).toBeCloseTo(2, 2);
    expect(r.walls.every((w) => Math.abs(w.h - 3) < 1e-6)).toBe(true);
  });

  it("covers an L-shaped outline exactly", () => {
    const ring = [{ x: 0, y: 0 }, { x: 12, y: 0 }, { x: 12, y: 5 }, { x: 5, y: 5 }, { x: 5, y: 10 }, { x: 0, y: 10 }];
    for (const shape of ["gabled", "hipped", "pyramidal", "skillion", "flat"] as const) {
      const r = roofFaces(ring, chooseRoof(ring, 8, { shape }));
      expect(facesArea(r)).toBeCloseTo(area(ring), 3);
      expect(Math.max(...r.faces.flatMap((f) => f.h))).toBeLessThanOrEqual(8 + 1e-9);
    }
  });

  it("reads the map's roof tags", () => {
    const ring = rect(10, 6);
    expect(chooseRoof(ring, 9, { shape: "hipped", heightM: 2.5 })).toMatchObject({ shape: "hipped", eaveM: 6.5, ridgeM: 9, source: "map" });
    expect(chooseRoof(ring, 9, { shape: "flat" })).toMatchObject({ shape: "flat", eaveM: 9, ridgeM: 9 });
    expect(along(chooseRoof(ring, 9, { shape: "gabled", across: true }).angle, Math.PI / 2)).toBe(true);
    // Never leaves walls lower than 2.4 m, and the top stays the building's height.
    const low = chooseRoof(ring, 4, { shape: "gabled", heightM: 3 });
    expect(low.eaveM).toBeCloseTo(2.4);
    expect(low.ridgeM).toBe(4);
  });

  it("fits the roof to the lidar", () => {
    const ring = rect(12, 8, 0.3);
    const local = (x: number, y: number) => ({ s: x * Math.cos(0.3) + y * Math.sin(0.3), t: -x * Math.sin(0.3) + y * Math.cos(0.3) });
    const gable = (x: number, y: number) => 4 + 3 * (1 - Math.abs(local(x, y).t) / 4);
    const g = chooseRoof(ring, 7, {}, gable);
    expect(g).toMatchObject({ shape: "gabled", source: "lidar" });
    expect(g.eaveM).toBeCloseTo(4, 0);
    expect(along(g.angle, 0.3)).toBe(true);
    // A ridge across the short way, and a tree hanging over one corner, still read right.
    const across = (x: number, y: number) => 4 + 3 * Math.max(0, 1 - Math.abs(local(x, y).s) / 6);
    expect(along(chooseRoof(ring, 7, {}, across).angle, 0.3 + Math.PI / 2)).toBe(true);
    const tree = (x: number, y: number) => (local(x, y).s > 4 && local(x, y).t > 2 ? 12 : gable(x, y));
    expect(chooseRoof(ring, 7, {}, tree).shape).toBe("gabled");
    expect(chooseRoof(ring, 7, {}, (x, y) => 7 + 0.1 * Math.sin(x * y)).shape).toBe("flat");
    const hip = (x: number, y: number) => 4 + 3 * Math.min(1 - Math.abs(local(x, y).t) / 4, (6 - Math.abs(local(x, y).s)) / 4);
    expect(chooseRoof(ring, 7, {}, hip).shape).toBe("hipped");
  });

  it("reads a gable through 2 m lidar cells with ground showing at the edges", () => {
    const ring = rect(12, 9);
    // Nearest 2 m cell; cells reaching past the walls read part ground.
    const cell = (v: number) => Math.round(v / 2) * 2;
    const lidar = (roof: (x: number, y: number) => number) => (x: number, y: number) => {
      const cx = cell(x), cy = cell(y);
      return Math.abs(cx) > 5 || Math.abs(cy) > 3.5 ? roof(cx, cy) * 0.4 : roof(cx, cy);
    };
    expect(chooseRoof(ring, 7.5, {}, lidar((_x, y) => 4.5 + 3 * Math.max(0, 1 - Math.abs(y) / 4.5))).shape).toBe("gabled");
    expect(chooseRoof(ring, 7.5, {}, lidar(() => 7.5)).shape).toBe("flat");
  });

  it("guesses a gable for a small house with no tags or lidar, and flat for anything else", () => {
    const ring = rect(12, 8);
    const house = chooseRoof(ring, 7, { building: "house" });
    expect(house).toMatchObject({ shape: "gabled", source: "guess", ridgeM: 7 });
    expect(house.ridgeM - house.eaveM).toBeCloseTo(4 * Math.tan(Math.PI / 6));
    expect(chooseRoof(ring, 7, { building: "commercial" }).shape).toBe("flat");
    expect(chooseRoof(rect(40, 30), 7, { building: "house" }).shape).toBe("flat");
    expect(chooseRoof(ring, 7, { building: "yes" }).shape).toBe("gabled");
    expect(chooseRoof(rect(20, 20), 7, { building: "yes" }).shape).toBe("flat");
  });

  it("keeps the map's roof tags with each outline", () => {
    const geom = [{ lat: 40, lon: -105 }, { lat: 40, lon: -104.9999 }, { lat: 40.0001, lon: -104.9999 }, { lat: 40, lon: -105 }];
    const [a, b] = parseBuildings({ elements: [
      { type: "way", id: 1, tags: { building: "house", "roof:shape": "Hipped", "roof:height": "3 m", "roof:orientation": "across" }, geometry: geom },
      { type: "way", id: 2, tags: { building: "yes" }, geometry: geom },
    ] });
    expect(a.roof).toMatchObject({ building: "house", shape: "hipped", heightM: 3, across: true });
    expect(b.roof).toMatchObject({ building: "yes" });
  });
});
