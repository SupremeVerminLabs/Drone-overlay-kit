import { describe, it, expect } from "vitest";
import { validateStyleMin, featureFilter, expression, latest } from "@maplibre/maplibre-gl-style-spec";
import { BASEMAPS, style } from "../src/ui/mapStyle";

type Spec = Record<string, Record<string, unknown>>;
const spec = latest as unknown as Spec;

/** Sample features of the kinds the planner draws into each source. */
const SAMPLES: Record<string, { type: "Polygon" | "LineString" | "Point"; properties: Record<string, unknown> }[]> = {
  airspace: [
    { type: "Polygon", properties: { kind: "laanc", ceiling: 200, name: "X", detail: "d" } },
    { type: "Polygon", properties: { kind: "laanc", ceiling: 0, name: "X", detail: "d" } },
    { type: "Polygon", properties: { kind: "security", ceiling: -1, name: "Y", detail: "d" } },
  ],
  plan: [
    { type: "Polygon", properties: { itemId: "a", sel: true, kind: "area" } },
    { type: "Polygon", properties: { itemId: "b", sel: false, kind: "orbit" } },
    { type: "LineString", properties: { itemId: "c", sel: false, kind: "wall" } },
    { type: "LineString", properties: { itemId: "c", sel: true, kind: "standoff" } },
  ],
  route: [
    { type: "LineString", properties: { kind: "takeoff" } },
    { type: "LineString", properties: { kind: "leg", item: 0, sel: true } },
  ],
  spots: [
    { type: "Point", properties: { photo: true, sel: false, index: 3, item: 0 } },
    { type: "Point", properties: { photo: false, sel: true, index: 4, item: 1 } },
  ],
  drawing: [{ type: "Polygon", properties: {} }, { type: "LineString", properties: {} }],
};

describe("map style", () => {
  it("is a valid MapLibre style", () => {
    expect(validateStyleMin(style() as never)).toEqual([]);
  });

  it("has one raster layer per basemap, USGS Imagery shown first", () => {
    const s = style();
    const base = s.layers.filter((l) => l.id.startsWith("base-"));
    expect(base.map((l) => l.id)).toEqual(BASEMAPS.map((b) => `base-${b.id}`));
    expect(base.filter((l) => (l.layout as { visibility?: string }).visibility === "visible").map((l) => l.id)).toEqual(["base-usgsImagery"]);
    expect(s.glyphs).toBeUndefined();
    expect(s.layers.some((l) => l.type === "symbol")).toBe(false);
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
