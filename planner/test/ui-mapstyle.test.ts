import { describe, it, expect } from "vitest";
import { readFileSync } from "node:fs";
import { validateStyleMin, featureFilter, expression, latest } from "@maplibre/maplibre-gl-style-spec";
import { BASEMAPS, DEFAULT_BASEMAP, style } from "../src/ui/mapStyle";

type Spec = Record<string, Record<string, unknown>>;
const spec = latest as unknown as Spec;

/** Sample features of the kinds the planner draws into each source. */
const SAMPLES: Record<string, { type: "Polygon" | "LineString" | "Point"; properties: Record<string, unknown> }[]> = {
  airspace: [
    { type: "Polygon", properties: { kind: "laanc", ceiling: 200, name: "X", detail: "d" } },
    { type: "Polygon", properties: { kind: "laanc", ceiling: 0, name: "X", detail: "d" } },
    { type: "Polygon", properties: { kind: "security", ceiling: -1, name: "Y", detail: "d" } },
  ],
  obstacles: [
    { type: "Point", properties: { id: "osm:node/1", name: "Tower", height: 30, known: false, source: "osm", hit: true } },
    { type: "LineString", properties: { id: "osm:way/2", name: "Power line", height: 25, known: false, source: "osm", hit: false } },
    { type: "Polygon", properties: { id: "osm:way/3", name: "Building", height: 40, known: true, source: "osm", hit: false } },
  ],
  conflicts: [
    { type: "Point", properties: { id: "osm:node/1", overridden: false } },
    { type: "Point", properties: { id: "osm:way/2", overridden: true } },
  ],
  zones: [
    { type: "Polygon", properties: { id: "zone-1", kind: "noFly", hit: true } },
    { type: "Polygon", properties: { id: "zone-2", kind: "keepIn", hit: false } },
  ],
  groundmodel: [{ type: "LineString", properties: {} }],
  plan: [
    { type: "Polygon", properties: { itemId: "a", sel: true, kind: "area" } },
    { type: "Polygon", properties: { itemId: "b", sel: false, kind: "orbit" } },
    { type: "LineString", properties: { itemId: "c", sel: false, kind: "wall" } },
    { type: "LineString", properties: { itemId: "c", sel: true, kind: "standoff" } },
    { type: "LineString", properties: { itemId: "d", sel: true, kind: "patrol" } },
    { type: "LineString", properties: { itemId: "d", sel: false, kind: "patrol-close" } },
  ],
  route: [
    { type: "LineString", properties: { kind: "takeoff" } },
    { type: "LineString", properties: { kind: "leg", item: 0, sel: true } },
    { type: "LineString", properties: { kind: "leg", item: 1, sel: false, part: 2 } },
    { type: "LineString", properties: { kind: "flown", item: 0, sel: false, part: 1 } },
  ],
  spots: [
    { type: "Point", properties: { photo: true, sel: false, index: 3, item: 0 } },
    { type: "Point", properties: { photo: false, sel: true, index: 4, item: 1 } },
  ],
  drawing: [{ type: "Polygon", properties: {} }, { type: "LineString", properties: {} }],
  edit: [
    { type: "LineString", properties: { kind: "aim", clamped: false } },
    { type: "LineString", properties: { kind: "aim", clamped: true } },
    { type: "Point", properties: { kind: "ghost" } },
    { type: "Point", properties: { kind: "target" } },
  ],
  boundary: [
    { type: "LineString", properties: { out: false } },
    { type: "LineString", properties: { out: true } },
    { type: "Point", properties: {} },
  ],
  "boundary-out": [{ type: "LineString", properties: { leg: 2 } }],
  sim: [
    { type: "Polygon", properties: { kind: "footprint", clipped: false } },
    { type: "Polygon", properties: { kind: "footprint", clipped: true } },
  ],
  // The check last located (pack 07): a leg or one spot.
  focus: [
    { type: "LineString", properties: {} },
    { type: "Point", properties: {} },
  ],
};

describe("map style", () => {
  it("is a valid MapLibre style", () => {
    expect(validateStyleMin(style() as never)).toEqual([]);
  });

  it("has one raster layer per basemap, NAIP aerial shown first", () => {
    const s = style();
    const base = s.layers.filter((l) => l.id.startsWith("base-"));
    expect(base.map((l) => l.id)).toEqual(BASEMAPS.filter((b) => !b.keyed).map((b) => `base-${b.id}`));
    expect(base.filter((l) => (l.layout as { visibility?: string }).visibility === "visible").map((l) => l.id)).toEqual(["base-naip"]);
    expect(DEFAULT_BASEMAP).toBe("naip");
    // USGS's cached imagery sits just under NAIP, shown with it, so tiles NAIP fails to draw aren't holes
    const under = s.layers.findIndex((l) => l.id === "under-naip");
    expect(under).toBe(s.layers.findIndex((l) => l.id === "base-naip") - 1);
    expect(s.layers[under]).toMatchObject({ source: "usgsImagery", layout: { visibility: "visible" } });
    expect(s.glyphs).toBeUndefined();
    expect(s.layers.some((l) => l.type === "symbol")).toBe(false);
  });

  it("basemaps are sharp: NAIP asks for 512 px per 256 px tile, the cached sources overzoom past their last level", () => {
    const s = style();
    expect(BASEMAPS[1].id).toBe("esri");
    const naip = BASEMAPS[0];
    expect(naip.id).toBe("naip");
    expect(naip.label).toMatch(/NAIP/);
    expect(naip.tiles).toContain("{bbox-epsg-3857}");
    expect(naip.tiles).toContain("size=512,512");                    // 1024 px pictures timed out at USGS
    expect(naip.tiles).toContain("format=jpgpng&");                  // same address as the phone app: shared web cache
    expect(naip.tiles).toMatch(/^https:\/\/imagery\.nationalmap\.gov\//);
    const src = (id: string) => s.sources[id] as { tileSize: number; maxzoom: number; attribution: string };
    expect(src("naip")).toMatchObject({ tileSize: 256, minzoom: 15, maxzoom: 19, attribution: "USGS, USDA: NAIP orthoimagery" });
    expect(s.layers.find((l) => l.id === "base-naip")).toMatchObject({ minzoom: 15 });   // quick USGS imagery alone below 15
    expect(src("esri")).toMatchObject({ maxzoom: 19, attribution: "Esri, Maxar, Earthstar Geographics" });
    expect(BASEMAPS.find((b) => b.id === "esri")?.label).toMatch(/online only/);   // Esri's terms: no saving its tiles
    expect(src("usgsImagery").maxzoom).toBe(16);
    expect(BASEMAPS.find((b) => b.id === "usgsImagery")?.label).toMatch(/lower detail/);
    // every basemap host is allowed by the page's security policy
    const html = readFileSync(new URL("../index.html", import.meta.url), "utf8");
    const csp = /Content-Security-Policy"\s+content="([^"]+)"/.exec(html)?.[1] ?? "";
    const dir = (name: string) => csp.split(";").map((d) => d.trim()).find((d) => d.startsWith(`${name} `)) ?? "";
    for (const b of BASEMAPS) {
      const origin = new URL(b.tiles.replace(/\{[^}]+\}/g, "0")).origin;
      expect(dir("img-src"), b.id).toContain(origin);
      expect(dir("connect-src"), b.id).toContain(origin);
    }
    expect(dir("connect-src")).toContain("https://overpass-api.de");
  });

  it("Google's satellite map waits for the pilot's own key: not in the starting style, no key in the code", () => {
    const g = BASEMAPS.find((b) => b.id === "google")!;
    expect(g).toMatchObject({ keyed: true, maxzoom: 22 });
    expect(g.label).toMatch(/your own key/);
    expect(g.tiles).not.toMatch(/key=/);
    expect(style().sources.google).toBeUndefined();
    expect(BASEMAPS[0].id).toBe("naip");   // the free map stays the default
  });

  it("every filter and paint expression evaluates on the features the planner draws", () => {
    const s = style();
    for (const layer of s.layers) {
      if (layer.type === "background" || layer.type === "raster") continue;
      const src = (layer as { source: string }).source;
      const samples = SAMPLES[src];
      expect(samples, src).toBeDefined();
      const filter = featureFilter((layer as { filter?: unknown }).filter as never);
      let matched = 0;
      for (const sf of samples) {
        const f = { type: sf.type === "Point" ? 1 : sf.type === "LineString" ? 2 : 3, properties: sf.properties, geometry: [] } as never;
        if (!filter.filter({ zoom: 15 } as never, f)) continue;
        matched++;
        const paint = (layer as { paint?: Record<string, unknown> }).paint ?? {};
        for (const [prop, value] of Object.entries(paint)) {
          if (!expression.isExpression(value)) continue; // plain constants are covered by validateStyleMin
          const ps = spec[`paint_${layer.type}`][prop] as never;
          const parsed = expression.createPropertyExpression(value as never, ps);
          expect(parsed.result, `${layer.id} ${prop}`).toBe("success");
          if (parsed.result !== "success") continue;
          const v = (parsed.value as { evaluate: (g: unknown, f: unknown) => unknown }).evaluate({ zoom: 15 }, f);
          expect(v, `${layer.id} ${prop}`).not.toBeUndefined();
        }
      }
      expect(matched, `${layer.id} should draw at least one sample`).toBeGreaterThan(0);
    }
  });
});
