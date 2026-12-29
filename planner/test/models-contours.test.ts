import { describe, expect, it } from "vitest";
import { cloudGrid, contoursDxf, contoursKml, groundToGrid, intervalM, smooth, traceContours, type HeightGrid } from "../src/core/models/contours";
import { crsFromEpsg, type PointCloud } from "../src/core/models/pointCloud";

/** A 101 x 101 grid, 1 m cells, a cone 0.5 m down per metre from (50.5, 50.5) where it is 100 m high. */
function cone(hole?: (c: number, r: number) => boolean): HeightGrid {
  const z = new Float32Array(101 * 101);
  for (let r = 0; r < 101; r++) for (let c = 0; c < 101; c++) z[r * 101 + c] = hole?.(c, r) ? NaN : 100 - 0.5 * Math.hypot(c - 50, r - 50);
  return { x0: 0, y0: 0, cols: 101, rows: 101, cellM: 1, z };
}

describe("contour lines", () => {
  it("traces closed rings of the right size round a hill", () => {
    const r = traceContours(cone(), 1);
    const ring = r.lines.find((l) => l.level === 90)!;
    expect(ring.closed).toBe(true);
    for (const [x, y] of ring.pts) expect(Math.hypot(x - 50.5, y - 50.5)).toBeCloseTo(20, 0);
    // 76..99 m fit inside the grid as full rings, and each level is one line.
    const closed = r.lines.filter((l) => l.closed).map((l) => l.level);
    for (let L = 76; L <= 99; L++) expect(closed).toContain(L);
    const inner = r.lines.filter((l) => l.level >= 76);
    expect(new Set(inner.map((l) => l.level)).size).toBe(inner.length);
    expect(r.lines.find((l) => l.level === 90)!.index).toBe(true);
    expect(r.lines.find((l) => l.level === 91)!.index).toBe(false);
  });

  it("stops lines at gaps instead of bridging them", () => {
    const r = traceContours(cone((c) => c >= 48 && c <= 52), 1);
    const at90 = r.lines.filter((l) => l.level === 90);
    expect(at90.length).toBe(2);
    for (const l of at90) {
      expect(l.closed).toBe(false);
      for (const [x] of l.pts) expect(x < 48.5 || x > 52.5).toBe(true);
    }
  });

  it("uses whole feet in feet", () => {
    expect(intervalM(2, "ft")).toBeCloseTo(0.6096, 6);
    const r = traceContours(cone(), intervalM(5, "ft"));
    for (const l of r.lines) { const ft = l.level / 0.3048; expect(Math.abs(ft - 5 * Math.round(ft / 5))).toBeLessThan(1e-6); }
  });

  it("smooths without filling gaps", () => {
    const g = cone((c, r) => c === 10 && r === 10);
    const s = smooth(g, 2);
    expect(Number.isNaN(s.z[10 * 101 + 10])).toBe(true);
    expect(s.z[50 * 101 + 50]).toBeLessThan(100);
  });

  it("writes DXF polylines at their heights and KML lines", () => {
    const r = traceContours(cone(), 5);
    const dxf = contoursDxf(r, [500000, 4000000], ["Heights: NAVD88"]);
    expect(dxf.startsWith("999\r\nHeights: NAVD88\r\n0\r\nSECTION")).toBe(true);
    expect(dxf.trimEnd().endsWith("EOF")).toBe(true);
    expect(dxf.split("POLYLINE").length - 1).toBe(r.lines.length);
    expect(dxf).toContain("CONTOUR_INDEX");
    expect(dxf).toMatch(/\r\n10\r\n5000\d\d\.\d{3}\r\n/);
    const kml = contoursKml(r, (x, y) => ({ lat: 34 + y / 111000, lon: -118 + x / 92000 }), "ft", "Site <1>");
    expect(kml.split("<Placemark>").length - 1).toBe(r.lines.length);
    expect(kml).toContain("Site &lt;1&gt;");
    expect(kml).toContain("<name>295.28 ft</name>");
  });

  it("grids a cloud and refuses ground-only when nothing is ground", () => {
    const pts: number[] = [];
    for (let y = 0; y < 40; y += 0.5) for (let x = 0; x < 40; x += 0.5) pts.push(x - 20, y - 20, 0.1 * x);
    const origin: [number, number, number] = [500020, 4000020, 50];
    const c: PointCloud = {
      count: pts.length / 3, xyz: Float32Array.from(pts), rgb: null, cls: null, views: null, origin, crs: crsFromEpsg(32611, "unknown"), format: "las", inFile: pts.length / 3,
      bounds: { minX: 500000, minY: 4000000, minZ: 50, maxX: 500039.5, maxY: 4000039.5, maxZ: 54 },
    };
    expect(cloudGrid(c, true)).toHaveProperty("error");
    const g = cloudGrid(c, false) as HeightGrid;
    const r = traceContours(g, 1);
    expect(r.lines.map((l) => l.level)).toEqual([51, 52, 53]);
    // Each line runs north-south at x = (level - 50) / 0.1 - 20 in the frame.
    for (const l of r.lines) for (const [x] of l.pts) expect(Math.abs(x - ((l.level - 50) / 0.1 - 20))).toBeLessThan(g.cellM);
  });

  it("turns the step 5 ground grid the right way up", () => {
    const g = groundToGrid({ cols: 2, rows: 3, cellM: 2, originX: -1, originY: 5, heights: Float32Array.from([1, 1, 2, 2, 3, 3]), support: new Uint8Array(6) }, 10);
    expect(g.y0).toBe(-1);
    expect([...g.z]).toEqual([13, 13, 12, 12, 11, 11]);
  });
});
