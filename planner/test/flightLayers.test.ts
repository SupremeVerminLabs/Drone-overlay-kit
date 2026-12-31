import { describe, expect, it } from "vitest";
import { LAYERS, QUICK_TILES, layerUrl, tileCover, type LayerKey } from "../src/flight3d/layers";
import { readFileSync } from "node:fs";

describe("3D ground layers", () => {
  const sw = { lat: 38.9, lon: -120.85 }, ne = { lat: 38.91, lon: -120.83 };
  it("asks for one picture with the box's own shape", () => {
    const u = new URL(layerUrl("lidar", sw, ne));
    expect(u.searchParams.get("bbox")).toBe("-120.85,38.9,-120.83,38.91");
    expect(u.searchParams.get("size")).toBe("2048,1024");
    expect(JSON.parse(u.searchParams.get("renderingRule")!).rasterFunction).toBe("Hillshade Multidirectional");
  });
  it("asks for the aerial photo at the service's 4000 px limit, so 0.3-1 m NAIP stays sharp", () => {
    expect(new URL(layerUrl("aerial", sw, ne)).searchParams.get("size")).toBe("4000,2000");
  });
  it("covers the box with USGS's quick tiles at the deepest zoom that keeps the count down", () => {
    const c = tileCover(sw, ne);
    expect((c.x1 - c.x0 + 1) * (c.y1 - c.y0 + 1)).toBeLessThanOrEqual(64);
    expect(c.z).toBe(16);   // 1.7 by 1.1 km: about 20 zoom 16 tiles
    const wide = tileCover({ lat: 38.88, lon: -120.9 }, { lat: 38.94, lon: -120.8 });   // 8.7 by 6.7 km
    expect(wide.z).toBeLessThan(16);
    expect((wide.x1 - wide.x0 + 1) * (wide.y1 - wide.y0 + 1)).toBeLessThanOrEqual(64);
    // the crop lies inside the mosaic and keeps the box's shape (about 1.74 km by 1.11 km here)
    expect(c.crop.left).toBeGreaterThanOrEqual(0);
    expect(c.crop.top).toBeGreaterThanOrEqual(0);
    expect(c.crop.left + c.crop.width).toBeLessThanOrEqual((c.x1 - c.x0 + 1) * 256);
    expect(c.crop.top + c.crop.height).toBeLessThanOrEqual((c.y1 - c.y0 + 1) * 256);
    expect(c.crop.width / c.crop.height).toBeCloseTo((0.02 * Math.cos((38.905 * Math.PI) / 180)) / 0.01, 1);
    expect(new URL(QUICK_TILES(16, 1, 2)).pathname).toMatch(/USGSImageryOnly\/MapServer\/tile\/16\/2\/1$/);
  });
  it("allows Google's tiles host, for the 3D view's Google choice", () => {
    const csp = readFileSync("index.html", "utf8");
    expect(csp.split("connect-src")[1].split(";")[0]).toContain("https://tile.googleapis.com");
  });
  it("only uses hosts the app's security policy allows", () => {
    const csp = readFileSync("index.html", "utf8");
    for (const k of Object.keys(LAYERS) as LayerKey[]) {
      const origin = new URL(layerUrl(k, sw, ne)).origin;
      expect(csp.split("img-src")[1].split(";")[0]).toContain(origin);
      expect(csp.split("connect-src")[1].split(";")[0]).toContain(origin);
    }
  });
});
