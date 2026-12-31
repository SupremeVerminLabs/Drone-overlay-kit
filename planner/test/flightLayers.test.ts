import { describe, expect, it } from "vitest";
import { LAYERS, layerUrl, QUICK_PX, type LayerKey } from "../src/flight3d/layers";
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
  it("asks for a small aerial photo first, the same box, while the sharp one is drawn", () => {
    const quick = new URL(layerUrl("aerial", sw, ne, QUICK_PX)), sharp = new URL(layerUrl("aerial", sw, ne));
    expect(quick.searchParams.get("size")).toBe("1024,512");
    expect(quick.searchParams.get("bbox")).toBe(sharp.searchParams.get("bbox"));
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
