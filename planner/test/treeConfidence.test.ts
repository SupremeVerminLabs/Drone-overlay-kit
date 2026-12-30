import { describe, it, expect } from "vitest";
import { canopyAt, canopyFrom, canopyNear, confidenceOf, findTrees, mergeTrees, shownAt, type Tree } from "../src/flight3d/trees";
import { canopyCell, canopyKey, readEptCorridor, type CanopyRaw, type EptPoint } from "../src/core/ept";
import { crownFromHeight } from "../src/core/trees";

const tree = (x: number, y: number, h: number, extra: Partial<Tree> = {}): Tree =>
  ({ x, y, ground: 0, top: h, heightM: h, crownM: crownFromHeight(h), src: null, growthM: 0, ...extra });

/** Raw point-cloud cells: flat ground at 100 m everywhere in 0..39 x 0..39, one 18 m round crown at cell (20, 20). */
function rawForest(vegClass: boolean, ground = (i: number, j: number) => (i + j) % 3 !== 0): CanopyRaw {
  const raw: CanopyRaw = { veg: new Map(), other: new Map(), ground: new Map(), vegSources: vegClass ? [0] : [] };
  for (let i = 0; i < 40; i++) for (let j = 0; j < 40; j++) {
    const k = canopyKey(i, j), d = Math.hypot(i - 20, j - 20) * 2, h = Math.max(0, 18 - 3 * d);
    if (ground(i, j)) raw.ground.set(k, 100);
    if (h > 0) (vegClass ? raw.veg : raw.other).set(k, [100 + h, 0]);
  }
  return raw;
}

describe("tree confidence", () => {
  it("keys cells both ways, negative indexes too", () => {
    for (const [i, j] of [[0, 0], [12345, -678], [-9_000_000, 7_000_000], [-1, -1]]) expect(canopyCell(canopyKey(i, j))).toEqual([i, j]);
  });
  it("crown fill tells a crown from a wire and a pole", () => {
    const crown = findTrees((x, y) => ({ ground: 0, top: Math.max(0, 15 - Math.hypot(x, y)) }), { x0: -20, y0: -20, x1: 20, y1: 20 }, 2)[0];
    const wire = findTrees((x, y) => ({ ground: 0, top: Math.abs(y) < 1 ? 12 - Math.abs(x) / 10 : 0 }), { x0: -20, y0: -20, x1: 20, y1: 20 }, 2)[0];
    const pole = findTrees((x, y) => ({ ground: 0, top: x === 0 && y === 0 ? 12 : 0 }), { x0: -20, y0: -20, x1: 20, y1: 20 }, 2)[0];
    expect(crown.fill).toBe(1);
    expect(wire.fill!).toBeLessThan(0.5);
    expect(pole.fill!).toBeLessThan(0.2);
    expect(confidenceOf(crown)).toBeGreaterThan(0.8);
    expect(confidenceOf(pole)).toBeLessThan(0.4);
    expect(confidenceOf(wire)).toBeLessThan(confidenceOf(crown));
  });
  it("measured and the pilot's trees are sure; a contradicted guess isn't", () => {
    expect(confidenceOf(tree(0, 0, 10, { kind: "measured", fill: 0 }))).toBe(1);
    expect(confidenceOf(tree(0, 0, 10, { mine: "a" }))).toBe(1);
    expect(confidenceOf(tree(0, 0, 20, { fill: 1, contradicted: true }))).toBe(0.1);
    const obj = confidenceOf(tree(0, 0, 20, { kind: "lidarObject", fill: 1 }));
    expect(obj).toBeGreaterThanOrEqual(0.9);
    expect(obj).toBeLessThan(1);
  });
  it("builds a canopy model and finds the measured treetop at its spot and height", () => {
    const c = canopyFrom(rawForest(true), 2);
    expect(c.tops).toHaveLength(1);
    expect(c.tops[0]).toMatchObject({ i: 20, j: 20, heightM: 18, veg: true, src: 0 });
    expect(canopyAt(c, 1, 0)).toBe(0);
    expect(canopyNear(c, 20, 22, 5)).toBe(18);
    expect(canopyAt(c, 100, 100)).toBeNaN();
  });
  it("uses unclassified returns only in surveys that don't class vegetation, as lidar objects", () => {
    expect(canopyFrom(rawForest(false), 2).tops[0]).toMatchObject({ heightM: 18, veg: false });
    const mixed = rawForest(false);
    mixed.vegSources = [0]; // the survey classes vegetation, so its unclassified points aren't trees
    expect(canopyFrom(mixed, 2).tops).toHaveLength(0);
  });
  it("leaves cells with no ground within 6 m unknown", () => {
    const c = canopyFrom(rawForest(true, (i) => i < 5), 2);
    expect(canopyAt(c, 20, 20)).toBeNaN();
    expect(canopyAt(c, 4, 20)).toBe(0);
  });
  it("merges: point-cloud trees replace overlapping guesses, and guesses the cloud doesn't see are marked", () => {
    const measured = tree(0, 0, 18, { kind: "measured" });
    const out = mergeTrees([measured], [tree(1, 1, 20, { fill: 1 }), tree(50, 0, 12, { fill: 1 }), tree(200, 0, 12, { fill: 1 })],
      (t) => (t.x === 50 ? 1 : NaN));
    expect(out.map((t) => [t.x, t.kind, t.contradicted ?? false])).toEqual([[0, "measured", false], [50, "guess", true], [200, "guess", false]]);
    expect(shownAt(out, 0.3).map((t) => t.x)).toEqual([0, 200]);
    expect(shownAt(out, 1).map((t) => t.x)).toEqual([0]);
  });
  it("collects vegetation, unclassified and ground returns from the point cloud when asked", async () => {
    const pts: EptPoint[] = [
      { x: 101, y: 101, z: 120, classification: 5 },
      { x: 101, y: 101, z: 100, classification: 2 },
      { x: 101, y: 101, z: 130, classification: 7 }, // noise
      { x: 105, y: 101, z: 110, classification: 1 },
      { x: 109, y: 101, z: 125, classification: 6 }, // building: not canopy
    ];
    // A tiny made-up survey at (0, 0): EPT bounds in Web Mercator metres.
    const readJson = async (url: string) => {
      if (url.includes("query")) return { features: [{ attributes: { workunit: "W1", collect_end: Date.UTC(2018, 3, 2), vert_crs: 5703 } }] };
      if (url.endsWith("ept.json")) return { bounds: [0, 0, 0, 1000, 1000, 100], dataType: "laszip", hierarchyType: "json", srs: { horizontal: "3857" } };
      return { "0-0-0-0": pts.length };
    };
    const g = await readEptCorridor([{ lat: 0.0009, lon: 0.0009 }], 20, readJson, async (_u, emit) => pts.forEach(emit), undefined, { canopy: true });
    expect(g.incomplete).toBe(false);
    expect(g.sources[0].date).toBe("2018-04");
    const c = g.canopy!;
    expect(c.vegSources).toEqual([0]);
    expect([...c.veg.values()]).toEqual([[120, 0]]);
    expect([...c.ground.values()]).toEqual([100]);
    expect([...c.other.values()]).toEqual([[110, 0]]);
  });
});

describe("mergeTrees over large areas", () => {
  const t = (x: number, crownM: number, kind?: Tree["kind"]): Tree => ({ x, y: 0, ground: 0, top: 10, heightM: 10, crownM, src: null, growthM: 0, kind });
  it("drops a guess under any measured crown, even a wide one a cell or two away", () => {
    const cloud = [t(0, 8, "measured"), t(1000, 20, "measured")];
    const out = mergeTrees(cloud, [t(15, 8), t(17, 8), t(1025, 8), t(1029, 8)], () => NaN);
    expect(out.filter((x) => x.kind === "guess").map((x) => x.x)).toEqual([17, 1029]);
  });
});
