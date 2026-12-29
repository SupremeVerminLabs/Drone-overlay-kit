import { describe, expect, it } from "vitest";
import { changeHeadline, changePixels, changeProblem, compareModels } from "../src/core/models/change";
import { crsFromEpsg, type PointCloud } from "../src/core/models/pointCloud";

const UTM = crsFromEpsg(32611, "unknown")!;

/** A 60 x 60 m site on a grid of points every 0.5 m, heights from `z`, all moved by `dx, dy, dz` like a GPS error. */
function site(z: (x: number, y: number) => number, dx = 0, dy = 0, dz = 0, crs: PointCloud["crs"] = UTM): PointCloud {
  const pts: number[] = [];
  for (let y = 0; y < 60; y += 0.5) for (let x = 0; x < 60; x += 0.5) pts.push(x + dx, y + dy, z(x, y) + dz);
  const xyz = Float32Array.from(pts), count = pts.length / 3, origin: [number, number, number] = [500000, 4000000, 100];
  return {
    count, xyz, rgb: null, cls: null, views: null, origin, crs, format: "las", inFile: count,
    bounds: { minX: origin[0] + dx, minY: origin[1] + dy, minZ: 100, maxX: origin[0] + 59.5 + dx, maxY: origin[1] + 59.5 + dy, maxZ: 110 },
  };
}

// Rolling ground with a shed, so a sideways error shows up at the shed's walls.
const ground = (x: number, y: number) => 0.05 * x + 0.5 * Math.sin(y / 9) + (x > 10 && x < 18 && y > 10 && y < 20 ? 3 : 0);
// A 3 m high pile, 8 x 8 m, added between visits.
const withPile = (x: number, y: number) => ground(x, y) + (x >= 40 && x < 48 && y >= 40 && y < 48 ? 3 : 0);

describe("change between two visits", () => {
  it("refuses models that can't be placed by position", () => {
    expect(changeProblem(site(ground, 0, 0, 0, null), site(ground))).toMatch(/map reference/);
    expect(changeProblem(site(ground), site(ground, 0, 0, 0, crsFromEpsg(32612, "unknown")))).toMatch(/different map references/);
    expect(changeProblem(site(ground), site(ground, 200, 0))).toMatch(/same ground/);
    expect(compareModels(site(ground), site(ground, 200, 0), { thresholdM: 0.3, fitShift: false, level: false })).toHaveProperty("error");
  });

  it("finds a new pile and its volume", () => {
    const r = compareModels(site(ground), site(withPile), { thresholdM: 0.3, fitShift: false, level: false });
    if ("error" in r) throw new Error(r.error);
    expect(r.raisedM3).toBeGreaterThan(192 * 0.9);
    expect(r.raisedM3).toBeLessThan(192 * 1.1);
    expect(r.loweredM2).toBe(0);
    expect(r.maxRiseM).toBeCloseTo(3, 1);
    expect(changeHeadline(r)).toMatch(/rose/);
  });

  it("lines up and levels a GPS-scaled later model before measuring", () => {
    const later = site(withPile, 1.5, -1, 4); // 1.5 m east, 1 m south, 4 m high
    const raw = compareModels(site(ground), later, { thresholdM: 0.3, fitShift: false, level: false });
    if ("error" in raw) throw new Error(raw.error);
    expect(raw.raisedM2 / raw.sharedM2).toBeGreaterThan(0.9); // everything looks raised before fixing
    const r = compareModels(site(ground), later, { thresholdM: 0.3, fitShift: true, level: true });
    if ("error" in r) throw new Error(r.error);
    // Moves come in quarter cells and points here are 0.5 m apart, so a few tenths of a metre is as close as it gets.
    expect(Math.abs(r.shift.x + 1.5)).toBeLessThanOrEqual(r.cellM / 4 + 1e-6);
    expect(Math.abs(r.shift.y - 1)).toBeLessThanOrEqual(r.cellM / 4 + 1e-6);
    expect(r.levelM).toBeCloseTo(4, 1);
    expect(r.raisedM3).toBeGreaterThan(192 * 0.85);
    expect(r.raisedM3).toBeLessThan(192 * 1.15);
    expect(r.loweredM3).toBeLessThan(192 * 0.1); // thin bands left at the shed's walls
  });

  it("says nothing changed when nothing did, and draws gaps clear", () => {
    const r = compareModels(site(ground), site(ground), { thresholdM: 0.3, fitShift: true, level: true });
    if ("error" in r) throw new Error(r.error);
    expect(r.shift).toEqual({ x: -0, y: -0 });
    expect(changeHeadline(r)).toMatch(/Almost nothing/);
    const px = changePixels(r);
    expect(px.length).toBe(r.cols * r.rows * 4);
    expect(px[3]).toBe(255);
    r.diff[0] = NaN;
    expect(changePixels(r)[((r.rows - 1) * r.cols) * 4 + 3]).toBe(0); // the south-west cell is drawn bottom left
  });
});
