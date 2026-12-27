import { describe, expect, it } from "vitest";
import { EPT_INDEX, eptFromJson, eptToJson, eptTopAt, mercator, readEptCorridor, type EptPoint } from "../src/core/ept";
import { SurfaceModel, applySurfaceHeights, surfaceAround } from "../src/core/surface";
import { destination } from "../src/core/geo";
import type { LatLon, RouteWaypoint } from "../src/core/types";

const HOME: LatLon = { lat: 38.905, lon: -120.838 };
const END = destination(HOME, 90, 60);
const NOW = 2026;
const at = (p: LatLon) => mercator(p.lat, p.lon);

/** A fake work unit whose cube bounds hold the route; points come from the node reader. */
function fakeJson(opts: { failHierarchy?: boolean } = {}) {
  const h = at(HOME);
  return async (url: string) => {
    if (url.startsWith(EPT_INDEX)) return { features: [{ attributes: { workunit: "CA_Test_2021", collect_end: Date.UTC(2021, 4, 1), vert_crs: "5703" } }] };
    if (url.endsWith("ept.json")) return { bounds: [h.x - 1000, h.y - 1000, 0, h.x + 1000, h.y + 1000, 2000], srs: { horizontal: "3857" }, hierarchyType: "json", dataType: "laszip" };
    if (opts.failHierarchy && url.includes("2-2-2-0.json")) throw new Error("3DEP request failed (500)");
    // root has two data nodes and a sub-page; the far node "2-0-0-0" lies outside the corridor
    return url.endsWith("0-0-0-0.json") ? { "0-0-0-0": 10, "2-0-0-0": 5, "2-2-2-0": -1 } : { "2-2-2-0": 3 };
  };
}

describe("readEptCorridor", () => {
  it("walks additive pages, skips far nodes, drops noise and withheld returns, keeps the highest per cell", async () => {
    const urls: string[] = [];
    const tree = destination(HOME, 90, 30);
    const read = async (url: string, emit: (p: EptPoint) => void) => {
      urls.push(url);
      const m = at(tree);
      emit({ x: m.x, y: m.y, z: 110, classification: 2 });
      if (url.endsWith("0-0-0-0.laz")) emit({ x: m.x, y: m.y, z: 131.5, classification: 5 });
      for (const classification of [7, 18]) emit({ x: m.x, y: m.y, z: 999, classification });
      emit({ x: m.x, y: m.y, z: 1000, classification: 1, withheld: true });
    };
    const g = await readEptCorridor([HOME, END], 12, fakeJson(), read);
    expect(g.incomplete).toBe(false);
    expect(urls.map((u) => u.split("/").pop()).sort()).toEqual(["0-0-0-0.laz", "2-2-2-0.laz"]);
    expect(eptTopAt(g, tree)?.z).toBe(131.5);
    expect(eptTopAt(g, tree)?.source.year).toBe(2021);
    expect(eptTopAt(g, destination(HOME, 90, 50))).toBeNull();
    // survives the plain-object round trip used for the worker and the disk cache
    expect(eptTopAt(eptFromJson(JSON.parse(JSON.stringify(eptToJson(g)))), tree)?.z).toBe(131.5);
  });

  it("flags any failed read as incomplete, and the model refuses an incomplete grid", async () => {
    const g = await readEptCorridor([HOME, END], 12, fakeJson({ failHierarchy: true }), async () => {});
    expect(g.incomplete).toBe(true);
    expect(g.error).toMatch(/couldn't be read/);
    expect(new SurfaceModel().setEpt(g)).toBe(false);
  });

  it("refuses an area too large for one request", async () => {
    const g = await readEptCorridor([HOME, destination(HOME, 0, 200_000)], 10, fakeJson(), async () => {});
    expect(g.incomplete).toBe(true);
  });
});

describe("point-cloud surface in the height model", () => {
  it("is used where it is, counts as lidar with its year, and the highest source wins", async () => {
    const tree = destination(HOME, 90, 30);
    const g = await readEptCorridor([HOME, END], 12, fakeJson(), async (_url, emit) => {
      // returns over the whole corridor: ground at 100 m, one tree at 125 m
      for (let d = -14; d <= 74; d += 1) for (let s = -14; s <= 14; s += 1) {
        const q = destination(destination(HOME, 90, d), 0, s), m = at(q);
        emit({ x: m.x, y: m.y, z: 100, classification: 2 });
      }
      const m = at(tree);
      emit({ x: m.x, y: m.y, z: 125, classification: 5 });
    });
    const model = new SurfaceModel();
    expect(model.setEpt(g)).toBe(true);
    const flat = () => 100;
    const s = surfaceAround(model, flat, tree, 3, { nowYear: NOW, growthMPerYear: 0.5 });
    expect(s.sourceId).toBe("ept:CA_Test_2021");
    expect(s.topM).toBeCloseTo(125 + 0.5 * 5, 3);
    const wp = (p: LatLon, index: number): RouteWaypoint => ({ ...p, index, altM: 20, aglM: 20, groundM: 100, heightRef: "terrain", speedMps: 3, headingDeg: null, gimbalPitchDeg: -90, actions: [], item: 0 });
    const r = applySurfaceHeights([wp(destination(HOME, 90, 2), 0), wp(destination(HOME, 90, 58), 1)], HOME, flat, model, { nowYear: NOW, growthMPerYear: 0 });
    expect(r.complete).toBe(true);
    expect(Math.max(...r.route.map((w) => w.altM))).toBeCloseTo(35, 0);
    expect(r.sources[0].label).toContain("CA_Test_2021");
  });
});
