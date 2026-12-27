import { describe, expect, it } from "vitest";
import { MAX_SURFACE_FETCHES, itemCoversTile, lidarLabel, planSurfaceFetches, surfaceBox, surfacePadM, tileBox, tileRange } from "../src/core/surfaceLoad";
import { destination } from "../src/core/geo";
import type { LatLon } from "../src/core/types";

const C: LatLon = { lat: 38.905, lon: -120.838 };

describe("which lidar tiles a plan needs", () => {
  it("pads the plan by the buffer and covers it with zoom-17 tiles", () => {
    expect(surfacePadM(10)).toBe(18);
    expect(surfacePadM(undefined)).toBe(18);
    const bb = surfaceBox([C, destination(C, 90, 500)], 10)!;
    expect(bb.west).toBeLessThan(C.lon);
    const r = tileRange(bb);
    expect(r.count).toBe((r.x1 - r.x0 + 1) * (r.y1 - r.y0 + 1));
    expect(r.x1 - r.x0).toBeGreaterThanOrEqual(2); // 500 m is a few z17 tiles (about 240 m each here)
    const t = tileBox(r.x0, r.y0);
    expect(t.west).toBeLessThanOrEqual(bb.west);
    expect(t.north).toBeGreaterThanOrEqual(bb.north);
  });

  it("downloads each tile once per collection covering it, skipping ones in memory", () => {
    const bb = surfaceBox([C, destination(C, 90, 500)], 10)!;
    const r = tileRange(bb);
    const t0 = tileBox(r.x0, r.y0);
    const A = { id: "A", bbox: [-121, 38, -120, 39] as [number, number, number, number] };
    // B covers only the first tile column.
    const B = { id: "B", bbox: [t0.west, 38, (t0.west + t0.east) / 2, 39] as [number, number, number, number] };
    expect(itemCoversTile(B.bbox, r.x0, r.y0)).toBe(true);
    expect(itemCoversTile(B.bbox, r.x0 + 1, r.y0)).toBe(false);
    const p = planSurfaceFetches(r, [A, B]);
    expect(p.tooBig).toBe(false);
    expect(p.fetches.length).toBe(r.count + (r.y1 - r.y0 + 1));
    expect(p.perTile.get(`${r.x0}/${r.y0}`)?.join(",")).toBe("A,B");
    const have = new Set([`A ${r.x0}/${r.y0}`]);
    expect(planSurfaceFetches(r, [A, B], have).fetches.length).toBe(p.fetches.length - 1);
    // A tile no collection covers is listed with none (so it reads "no lidar", not "loading").
    expect(planSurfaceFetches(r, []).perTile.get(`${r.x0}/${r.y0}`)?.length).toBe(0);
  });

  it("is too big past the cap", () => {
    const big = { x0: 0, x1: 99, y0: 0, y1: 99, count: 10000 };
    expect(planSurfaceFetches(big, []).tooBig).toBe(true);
    const many = Array.from({ length: 30 }, (_, i) => ({ id: `I${i}`, bbox: [-180, -85, 180, 85] as [number, number, number, number] }));
    const r = { x0: 10, x1: 14, y0: 10, y1: 14, count: 25 };
    expect(25 * 30).toBeGreaterThan(MAX_SURFACE_FETCHES);
    expect(planSurfaceFetches(r, many, new Set(), 5).tooBig).toBe(true);
  });

  it("labels a collection by its USGS project", () => {
    expect(lidarLabel({ id: "x", usgsId: "CA_NoCAL_2018" })).toBe("USGS 3DEP lidar, CA_NoCAL_2018");
    expect(lidarLabel({ id: "x", usgsId: null })).toBe("USGS 3DEP lidar, x");
  });
});
