import { describe, it, expect } from "vitest";
import { along, bestSpot, blocked, direction, sightGrid, viewFrom, EYE_M } from "../src/flight3d/sight";
import type { Structure } from "../src/flight3d/structures";
import type { Tree } from "../src/flight3d/trees";

const flat = () => ({ ground: 0, top: null });
const box = { x0: -200, y0: -200, x1: 400, y1: 200 };
const tree = (x: number, y: number, h: number, crown = 4): Tree => ({ x, y, ground: 0, top: h, heightM: h, crownM: crown, src: null, growthM: 0 });
const building = (x0: number, y0: number, x1: number, y1: number, h: number): Structure => ({
  id: "b", kind: "building", name: "Building", shape: "polygon", heightM: h, source: "map",
  pts: [{ x: x0, y: y0 }, { x: x1, y: y0 }, { x: x1, y: y1 }, { x: x0, y: y1 }], grounds: [0, 0, 0, 0],
  geometry: { type: "polygon", ring: [] },
});
const eye = { x: 0, y: 0, h: EYE_M };

describe("line of sight", () => {
  it("sees a low drone over flat open ground", () => {
    const g = sightGrid(flat, box, 2, [], []);
    expect(blocked(g, eye, { x: 300, y: 0, h: 10 })).toBeNull();
  });
  it("is hidden behind a tall tree, and seen once it climbs over the tree's shadow", () => {
    const g = sightGrid(flat, box, 2, [tree(20, 0, 15)], []);
    expect(blocked(g, eye, { x: 100, y: 0, h: 30 })).toBe("tree");
    // From 1.5 m, a 15 m top 16 m away (crown edge) needs the drone above about 1.5 + 13.5 * 100 / 16 ≈ 86 m at 100 m.
    expect(blocked(g, eye, { x: 100, y: 0, h: 95 })).toBeNull();
    expect(blocked(g, eye, { x: 100, y: 30, h: 30 })).toBeNull();
  });
  it("is hidden behind a building and behind a hill", () => {
    const g = sightGrid(flat, box, 2, [], [building(40, -20, 60, 20, 12)]);
    expect(blocked(g, eye, { x: 150, y: 0, h: 20 })).toBe("building");
    const hill = sightGrid((x) => ({ ground: Math.max(0, 25 - Math.abs(x - 80)), top: null }), box, 2, [], []);
    expect(blocked(hill, eye, { x: 200, y: 0, h: 15 })).toBe("hill");
  });
  it("doesn't count power line wires, but counts a tower", () => {
    const wire: Structure = { ...building(0, 0, 0, 0, 30), id: "w", kind: "powerline", shape: "line", pts: [{ x: 50, y: -100 }, { x: 50, y: 100 }], grounds: [0, 0] };
    const tower: Structure = { ...building(0, 0, 0, 0, 40), id: "t", kind: "tower", shape: "point", pts: [{ x: 50, y: 0 }], grounds: [0] };
    expect(blocked(sightGrid(flat, box, 2, [], [wire]), eye, { x: 150, y: 0, h: 20 })).toBeNull();
    expect(blocked(sightGrid(flat, box, 2, [], [tower]), eye, { x: 150, y: 0, h: 20 })).toBe("tower");
  });
  it("lets unknown ground through", () => {
    const g = sightGrid(() => ({ ground: null, top: null }), box, 2, [tree(20, 0, 15)], []);
    expect(blocked(g, eye, { x: 100, y: 0, h: 30 })).toBeNull();
  });
  it("finds the hidden stretch of a line and how much is in view", () => {
    const g = sightGrid(flat, box, 2, [], [building(40, -10, 60, 10, 20)]);
    const pts = along([{ x: 100, y: -100, h: 25 }, { x: 100, y: 100, h: 25 }], 5);
    const v = viewFrom(g, eye, pts);
    expect(v.lengthM).toBeCloseTo(200);
    expect(v.hidden.length).toBe(1);
    expect(v.hidden[0].by).toBe("building");
    // The building's shadow at x = 100 spans y from about -25 to 25.
    expect(v.hidden[0].from).toBeGreaterThan(60);
    expect(v.hidden[0].to).toBeLessThan(140);
    expect(v.share).toBeGreaterThan(0.6);
    expect(v.share).toBeLessThan(0.9);
  });
  it("suggests a nearby spot that sees the whole line, off the building", () => {
    const g = sightGrid(flat, box, 2, [], [building(40, -10, 60, 10, 20)]);
    const pts = along([{ x: 100, y: -100, h: 25 }, { x: 100, y: 100, h: 25 }], 10);
    const s = bestSpot(g, { x: 0, y: 0 }, pts, 150, 10)!;
    expect(s.share).toBe(1);
    expect(s.share).toBeGreaterThan(viewFrom(g, eye, pts).share);
    expect(s.x >= 38 && s.x <= 62 && s.y >= -12 && s.y <= 12).toBe(false);
  });
  it("names a direction", () => {
    expect(direction(30, 30)).toBe("42 m north-east");
    expect(direction(0, -10)).toBe("10 m south");
  });
});
