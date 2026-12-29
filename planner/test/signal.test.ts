import { describe, it, expect } from "vitest";
import { sightGrid, along, type P } from "../src/flight3d/sight";
import {
  DEFAULT_MODEL, estimate, estimateFile, foliageDb, knifeEdgeDb, noiseAt, parseModel, pilotNoiseOf, producersNear, sheet,
  sourcesFrom, type Sources,
} from "../src/flight3d/signal";
import type { Structure } from "../src/flight3d/structures";
import type { Tree } from "../src/flight3d/trees";

const m = DEFAULT_MODEL;
const none: Sources = { buildings: [], towers: [], lines: [] };
const quiet = { "2.4": 0, "5.8": 0 };
const flat = () => ({ ground: 0, top: null });
const pilot: P = { x: 0, y: 0, h: m.controllerM };
const tree = (x: number, y: number, h: number, crown = 6): Tree => ({ x, y, ground: 0, top: h, heightM: h, crownM: crown, src: null, growthM: 0 });
const struct = (kind: Structure["kind"], name: string, shape: Structure["shape"], pts: Array<{ x: number; y: number }>, h = 20): Structure => ({
  id: name, kind, name, shape, pts, grounds: pts.map(() => 0), heightM: h, source: "map", geometry: { type: "point", p: { lat: 0, lon: 0 } },
});

describe("signal estimate", () => {
  it("uses the ITU knife-edge and Weissberger curves", () => {
    expect(knifeEdgeDb(0)).toBeCloseTo(6.03, 1);
    expect(knifeEdgeDb(-1)).toBe(0);
    expect(knifeEdgeDb(2.4)).toBeGreaterThan(19);
    // The two Weissberger pieces meet at 14 m.
    expect(foliageDb(2.44, 14)).toBeCloseTo(foliageDb(2.44, 14.0001), 1);
    expect(foliageDb(5.79, 30)).toBeGreaterThan(foliageDb(2.44, 30));
  });
  it("puts DJI's published range at 0 dB over open ground, and 20 dB at a tenth of it", () => {
    const g = sightGrid(flat, { x0: -100, y0: -100, x1: 10100, y1: 100 }, 20, [], []);
    const far = estimate(m, g, none, pilot, { x: 10000, y: 0, h: 120 }, quiet);
    expect(far.marginDb).toBeCloseTo(0, 0);
    expect(far.bands["2.4"].diffractionDb).toBe(0);
    const near = estimate(m, g, none, pilot, { x: 1000, y: 0, h: 120 }, quiet);
    expect(near.marginDb).toBeCloseTo(20, 0);
    expect(near.quality).toBe("good");
    expect(far.quality).toBe(far.marginDb >= 0 ? "weak" : "lost");
    expect(estimate(m, g, none, pilot, { x: 8000, y: 0, h: 120 }, quiet).quality).toBe("weak");
    expect(estimate({ ...m, region: "CE" }, g, none, pilot, { x: 10000, y: 0, h: 120 }, quiet).quality).toBe("lost");
  });
  it("loses signal behind a hill, more at 5.8 GHz, and less as the drone climbs", () => {
    const hill = sightGrid((x) => ({ ground: Math.max(0, 30 - Math.abs(x - 200) / 2), top: null }), { x0: -50, y0: -50, x1: 800, y1: 50 }, 2, [], []);
    const low = estimate(m, hill, none, pilot, { x: 600, y: 0, h: 15 }, quiet);
    expect(low.bands["2.4"].diffractionDb).toBeGreaterThan(15);
    expect(low.bands["5.8"].diffractionDb).toBeGreaterThan(low.bands["2.4"].diffractionDb);
    expect(low.bands["2.4"].cause).toBe("hill");
    const high = estimate(m, hill, none, pilot, { x: 600, y: 0, h: 110 }, quiet);
    expect(high.bands["2.4"].diffractionDb).toBeLessThan(1);
  });
  it("counts trees as the smaller of going over them and through them", () => {
    const box = { x0: -50, y0: -50, x1: 500, y1: 50 };
    const open = estimate(m, sightGrid(flat, box, 2, [], []), none, pilot, { x: 400, y: 0, h: 10 }, quiet);
    const wood = sightGrid(flat, box, 2, [tree(30, 0, 18), tree(42, 0, 18), tree(54, 0, 18)], []);
    const e = estimate(m, wood, none, pilot, { x: 400, y: 0, h: 10 }, quiet);
    expect(e.marginDb).toBeLessThan(open.marginDb - 6);
    expect(e.bands["2.4"].cause).toBe("tree");
    const through = e.bands["2.4"].foliageDb;
    if (through > 0) expect(through).toBeLessThanOrEqual(foliageDb(2.44, 40) + 0.01);
  });
  it("raises noise near buildings, cell towers and power lines, more at 2.4 GHz", () => {
    const busy: Sources = { buildings: Array.from({ length: 100 }, (_, i) => ({ x: (i % 10) * 20, y: Math.floor(i / 10) * 20 })), towers: [], lines: [] };
    const a = noiseAt(m, "2.4", busy, 90, 90), b = noiseAt(m, "5.8", busy, 90, 90);
    expect(a.buildings).toBe(100);
    expect(a.db).toBeCloseTo(10 * Math.log10(6), 5);
    expect(b.db).toBeLessThan(a.db);
    const tower: Sources = { ...none, towers: [{ x: 0, y: 150, name: "Cell tower" }] };
    expect(noiseAt(m, "2.4", tower, 0, 0).db).toBeCloseTo(3.01, 1);
    const line: Sources = { ...none, lines: [{ pts: [{ x: -100, y: 15 }, { x: 100, y: 15 }], name: "Power line" }] };
    expect(noiseAt(m, "2.4", line, 0, 0).db).toBeCloseTo(3.01, 1);
    // A busy area at the drone pushes the link onto 5.8 GHz.
    const g = sightGrid(flat, { x0: -50, y0: -50, x1: 1200, y1: 300 }, 5, [], []);
    const e = estimate(m, g, busy, pilot, { x: 90, y: 90, h: 60 }, quiet);
    expect(e.best).toBe("5.8");
    expect(e.bands["2.4"].cause).toBe("interference");
  });
  it("sorts structures into interference producers and lists the ones near the path", () => {
    const s = sourcesFrom([
      struct("tower", "Cell tower", "point", [{ x: 100, y: 120 }]),
      struct("tower", "Water tower", "point", [{ x: 50, y: 0 }]),
      struct("tower", "Power line tower", "point", [{ x: 300, y: 40 }]),
      struct("powerline", "Power line", "line", [{ x: 0, y: 900 }, { x: 600, y: 900 }]),
      struct("building", "Building", "polygon", [{ x: 0, y: 0 }, { x: 10, y: 0 }, { x: 10, y: 10 }, { x: 0, y: 10 }]),
    ]);
    expect(s.towers.map((t) => t.name)).toEqual(["Cell tower"]);
    expect(s.lines.length).toBe(2);
    expect(s.buildings).toEqual([{ x: 5, y: 5 }]);
    const pts = along([{ x: 0, y: 0, h: 50 }, { x: 600, y: 0, h: 50 }], 10);
    const list = producersNear(m, s, pts);
    expect(list.map((p) => p.name)).toEqual(["Power line tower", "Cell tower"]);
    expect(list[1].nearestM).toBeCloseTo(120, 0);
    expect(list[1].atM).toBeCloseTo(100, 0);
  });
  it("draws a sheet that fades with distance and leaves out ground above the sheet", () => {
    const g = sightGrid((x) => ({ ground: x > 300 ? 80 : 0, top: null }), { x0: -400, y0: -400, x1: 400, y1: 400 }, 4, [], []);
    const sh = sheet(m, g, none, pilot, 50, { x0: -400, y0: -400, x1: 400, y1: 400 }, 40);
    const at = (x: number, y: number) => sh.margin[Math.round((y - sh.y0) / sh.step) * sh.cols + Math.round((x - sh.x0) / sh.step)];
    expect(at(-100, 0)).toBeGreaterThan(at(-380, 0));
    expect(at(380, 0)).toBeNaN();
  });
  it("reads a calibration file over the defaults and refuses a bad one", () => {
    const c = parseModel(JSON.stringify({ format: "dronesurvey-signal-model", version: 1, offsetDb: { "2.4": -4 }, region: "CE" }));
    expect(c.offsetDb).toEqual({ "2.4": -4, "5.8": 0 });
    expect(c.region).toBe("CE");
    expect(c.spareDb).toBe(10);
    expect(() => parseModel("{}")).toThrow(/Not a signal model/);
    expect(() => parseModel(JSON.stringify({ format: "dronesurvey-signal-model", version: 1, spareDb: "x" }))).toThrow(/spareDb/);
    expect(() => parseModel(JSON.stringify({ format: "dronesurvey-signal-model", version: 2 }))).toThrow(/version 2/);
  });
  it("writes the path estimate in the shared format", () => {
    const g = sightGrid(flat, { x0: -50, y0: -50, x1: 300, y1: 50 }, 5, [], []);
    const pts = along([{ x: 0, y: 0, h: 40 }, { x: 200, y: 0, h: 40 }], 50);
    const noise = pilotNoiseOf(m, none, pilot);
    const f = estimateFile(m, "AIR_2", pilot, { lat: 45, lon: -122 }, pts.map((p) => ({ p, e: estimate(m, g, none, pilot, p, noise) })),
      (x, y) => ({ lat: 45 + y / 111000, lon: -122 + x / 78700 }), new Date("2026-12-29T00:00:00Z"));
    expect(f.format).toBe("dronesurvey-signal-estimate");
    expect(f.points.length).toBe(pts.length);
    expect(f.points[2].distAlongM).toBe(100);
    expect(f.points[2].bands["5.8"]).toHaveProperty("marginDb");
    expect(JSON.parse(JSON.stringify(f)).model.format).toBe("dronesurvey-signal-model");
  });
});
