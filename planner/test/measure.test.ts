import { describe as group, expect, it } from "vitest";
import { basePlane, describe, fmtArea, fmtLength, fmtVolume, lineFacts, outlineBox, outlineFacts, pileVolume, pointSurface, type P3 } from "../src/core/measure";

/** Points every `step` metres over a square, heights from f. */
function cloud(size: number, step: number, f: (x: number, y: number) => number | null) {
  const out: number[] = [];
  for (let y = -size; y <= size; y += step) for (let x = -size; x <= size; x += step) {
    const z = f(x, y);
    if (z != null) out.push(x, y, z);
  }
  return { xyz: new Float32Array(out), count: out.length / 3 };
}
const ring = (r: number, n: number, z: (x: number, y: number) => number): P3[] =>
  Array.from({ length: n }, (_, i) => {
    const x = r * Math.cos((2 * Math.PI * i) / n), y = r * Math.sin((2 * Math.PI * i) / n);
    return { x, y, z: z(x, y) };
  });

group("measuring", () => {
  it("gives straight, level and height difference", () => {
    const f = lineFacts({ x: 0, y: 0, z: 10 }, { x: 3, y: 4, z: 22 });
    expect(f.levelM).toBeCloseTo(5);
    expect(f.riseM).toBeCloseTo(12);
    expect(f.straightM).toBeCloseTo(13);
  });

  it("gives area from above and the perimeter", () => {
    const sq = [{ x: 0, y: 0, z: 0 }, { x: 10, y: 0, z: 0 }, { x: 10, y: 10, z: 0 }, { x: 0, y: 10, z: 0 }];
    expect(outlineFacts(sq)).toEqual({ areaM2: 100, perimeterM: 40 });
    expect(outlineFacts([...sq].reverse()).areaM2).toBe(100);
  });

  it("fits a tilted base through the corners", () => {
    const base = basePlane([{ x: 0, y: 0, z: 1 }, { x: 10, y: 0, z: 2 }, { x: 0, y: 10, z: 3 }, { x: 10, y: 10, z: 4 }]);
    expect(base(5, 5)).toBeCloseTo(2.5);
    expect(base(20, 0)).toBeCloseTo(3);
    // Corners on one line: a level base at their average height.
    expect(basePlane([{ x: 0, y: 0, z: 1 }, { x: 1, y: 1, z: 2 }, { x: 2, y: 2, z: 3 }])(9, -9)).toBeCloseTo(2);
  });

  it("measures a cone pile on flat ground from its points", () => {
    // Radius 10 m, 5 m tall: 523.6 m³.
    const c = cloud(14, 0.2, (x, y) => 2 + Math.max(0, 5 * (1 - Math.hypot(x, y) / 10)));
    const outline = ring(11, 12, () => 2);
    const s = pointSurface(c.xyz, c.count, outlineBox(outline));
    const v = pileVolume(outline, s.surface, s.cellM);
    expect(v.fillM3).toBeGreaterThan(523.6 * 0.97);
    expect(v.fillM3).toBeLessThan(523.6 * 1.03);
    expect(v.cutM3).toBeLessThan(1);
    expect(v.coveredShare).toBeGreaterThan(0.99);
  });

  it("measures a box pile on sloping ground against the tilted base", () => {
    // 4 x 4 x 2 m block on a 10% slope: 32 m³.
    const slope = (x: number) => 0.1 * x;
    const c = cloud(8, 0.1, (x, y) => slope(x) + (Math.abs(x) < 2 && Math.abs(y) < 2 ? 2 : 0));
    const outline = [-4, 4].flatMap((x) => [-4, 4].map((y) => ({ x, y, z: slope(x) })));
    const corners = [outline[0], outline[2], outline[3], outline[1]];
    const s = pointSurface(c.xyz, c.count, outlineBox(corners));
    const v = pileVolume(corners, s.surface, s.cellM);
    expect(v.fillM3).toBeGreaterThan(30.5);
    expect(v.fillM3).toBeLessThan(33.5);
  });

  it("leaves gaps out and says how much is missing", () => {
    const c = cloud(14, 0.25, (x, y) => (x < 0 ? null : 1 + Math.max(0, 5 * (1 - Math.hypot(x, y) / 10))));
    const outline = ring(11, 16, () => 1);
    const s = pointSurface(c.xyz, c.count, outlineBox(outline));
    const v = pileVolume(outline, s.surface, s.cellM);
    expect(v.coveredShare).toBeGreaterThan(0.45);
    expect(v.coveredShare).toBeLessThan(0.55);
    expect(v.fillM3).toBeLessThan(523.6 * 0.55);
    expect(describe("volume", outline, "real", s).join(" ")).toMatch(/has no surface in the model/);
  });

  it("keeps the grid small on a huge outline", () => {
    const outline = ring(5000, 8, () => 0);
    const v = pileVolume(outline, () => 1, 0.01);
    expect(v.cellM).toBeGreaterThan(10);
    expect(v.fillM3 / v.areaM2).toBeCloseTo(1, 1);
  });

  it("uses model units when the model has no real scale", () => {
    expect(fmtLength(2, "model")).toBe("2.00 model units");
    expect(fmtLength(1, "real")).toBe("3.3 ft (1.00 m)");
    expect(fmtArea(4046.8564224, "real")).toMatch(/43,560 sq ft, 1.00 acres/);
    expect(fmtVolume(1, "real")).toBe("1.3 cu yd (1.0 m³)");
    expect(describe("height", [{ x: 0, y: 0, z: 0 }, { x: 3, y: 4, z: -2 }], "model")[0]).toBe("Height difference: 2.00 model units.");
    expect(describe("distance", [{ x: 0, y: 0, z: 0 }], "real")).toEqual([]);
  });
});
