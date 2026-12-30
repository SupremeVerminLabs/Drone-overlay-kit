import { describe, expect, it } from "vitest";
import { EPT_INDEX, eptCorridorFits, eptFromJson, eptToJson, eptTopAt, mercator, readEptCorridor, sweepRows, type EptPoint } from "../src/core/ept";
import { SurfaceModel, applySurfaceHeights, surfaceAround } from "../src/core/surface";
import { destination, fromLocal } from "../src/core/geo";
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

describe("lidar wire hint", () => {
  it("collects classified wire points only when asked and reports the lowest and highest above the ground", async () => {
    const { wireHint } = await import("../src/core/ept");
    const cross = destination(HOME, 90, 30);
    const lineEnds = [destination(cross, 0, -200), destination(cross, 0, 200)];
    const emitWires = async (_url: string, emit: (p: EptPoint) => void) => {
      for (const [d, z, c] of [[0, 112, 14], [10, 118, 14], [-15, 125, 13], [35, 90, 14]] as const) {
        const m = at(destination(cross, 0, d)); emit({ x: m.x, y: m.y, z, classification: c });
      }
      const far = at(destination(cross, 90, 60)); emit({ x: far.x, y: far.y, z: 105, classification: 14 }); // outside the bubble
      const tree = at(cross); emit({ x: tree.x, y: tree.y, z: 130, classification: 5 });
    };
    const plain = await readEptCorridor([cross], 50, fakeJson(), emitWires, undefined, { separate: true });
    expect(plain.wires).toBeUndefined();
    expect(wireHint(plain, cross, lineEnds, 25, () => 100)).toMatchObject({ kind: "none" });
    const g = await readEptCorridor([cross], 50, fakeJson(), emitWires, undefined, { wires: true, separate: true });
    const r = wireHint(eptFromJson(JSON.parse(JSON.stringify(eptToJson(g)))), cross, lineEnds, 25, () => 100);
    // the point 35 m along still counts (within 40 m); the one 60 m to the side doesn't (two fake nodes emit each point)
    expect(r).toMatchObject({ kind: "found", lowestAglM: -10, highestAglM: 25, points: 8, year: 2021 });
    const why = (x: ReturnType<typeof wireHint>) => (x.kind === "none" ? x.reason : "");
    expect(why(wireHint(g, cross, lineEnds, 25, () => null))).toMatch(/ground height/);
  });
  it("says so when no wires are classified or the read failed", async () => {
    const { wireHint } = await import("../src/core/ept");
    const cross = destination(HOME, 90, 30);
    const g = await readEptCorridor([cross], 50, fakeJson(), async () => {}, undefined, { wires: true, separate: true });
    const why = (x: ReturnType<typeof wireHint>) => (x.kind === "none" ? x.reason : "");
    expect(why(wireHint(g, cross, [HOME, END], 25, () => 100))).toMatch(/don't classify wires/);
    const bad = await readEptCorridor([cross], 50, fakeJson({ failHierarchy: true }), async () => {}, undefined, { wires: true, separate: true });
    expect(why(wireHint(bad, cross, [HOME, END], 25, () => 100))).toMatch(/couldn't be read/);
  });
});

describe("3D view area reads", () => {
  it("sweeps rows across the whole box, edges included, no farther apart than the gap", () => {
    const b = { x0: -500, y0: -300, x1: 500, y1: 300 }, rows = sweepRows(b, 70);
    const ys = [...new Set(rows.map((p) => p.y))];
    expect(ys[0]).toBe(-300);
    expect(ys.at(-1)).toBe(300);
    for (let i = 1; i < ys.length; i++) expect(ys[i] - ys[i - 1]).toBeLessThanOrEqual(70);
    expect(rows.every((p) => p.x === -500 || p.x === 500)).toBe(true);
  });
  it("says a 1 km area fits one point-cloud read and a 3 km one doesn't", () => {
    const home = { lat: 40, lon: -105 }, pad = 50;
    const area = (m: number) => sweepRows({ x0: -m / 2, y0: -m / 2, x1: m / 2, y1: m / 2 }, pad * 1.8).map((q) => fromLocal(home, q));
    expect(eptCorridorFits(area(1000), pad)).toBe(true);
    expect(eptCorridorFits(area(3000), pad)).toBe(false);
  });
});
