import { describe, it, expect } from "vitest";
import { clearanceOf, findTrees, pathGap, withMine, type Tree } from "../src/flight3d/trees";
import { crownFromHeight, makeTree, parseTrees, treeObstacles, writeTrees } from "../src/core/trees";
import { defaultPlan, buildMissionFile, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { computeMission } from "../src/ui/compute";
import { checkObstacles } from "../src/core/obstacles";

/** Flat ground at 0 with two round trees: 20 m tall at (0, 0), 10 m tall at (30, 0); lidar source "L". */
function forest(x: number, y: number) {
  const a = Math.max(0, 20 - 2 * Math.hypot(x, y)),
    b = Math.max(0, 10 - 2 * Math.hypot(x - 30, y));
  const h = Math.max(a, b);
  return { ground: 0, top: h > 0 ? h : 0, src: "L", growth: 1 };
}
const tree = (x: number, y: number, h: number, extra: Partial<Tree> = {}): Tree =>
  ({ x, y, ground: 0, top: h, heightM: h, crownM: crownFromHeight(h), src: null, growthM: 0, ...extra });

describe("3D trees", () => {
  it("finds one tree per crown, tallest first, with its source", () => {
    const trees = findTrees(forest, { x0: -50, y0: -50, x1: 50, y1: 50 }, 1);
    expect(trees.map((t) => [t.x, t.y, t.heightM])).toEqual([[0, 0, 20], [30, 0, 10]]);
    expect(trees[0].src).toBe("L");
    expect(trees[0].growthM).toBe(1);
    expect(trees[0].crownM).toBeCloseTo(3.06, 1);
  });
  it("skips short things and places with no heights, and keeps to the cap", () => {
    expect(findTrees(() => ({ ground: 0, top: 2.5 }), { x0: 0, y0: 0, x1: 20, y1: 20 }, 2)).toEqual([]);
    expect(findTrees(() => ({ ground: null, top: 30 }), { x0: 0, y0: 0, x1: 20, y1: 20 }, 2)).toEqual([]);
    expect(findTrees(forest, { x0: -50, y0: -50, x1: 50, y1: 50 }, 1, 1)).toHaveLength(1);
  });
  it("lets the pilot's tree replace a found tree it overlaps", () => {
    const mine = tree(1, 0, 25, { mine: "t1" });
    const out = withMine([tree(0, 0, 20), tree(30, 0, 10)], [mine]);
    expect(out.map((t) => t.heightM)).toEqual([25, 10]);
  });
  it("measures how far the line passes above a treetop, only where it comes near", () => {
    const t = tree(0, 0, 20);
    const line = [{ x: -100, y: 5, h: 40 }, { x: 100, y: 5, h: 40 }];
    expect(pathGap(t, line, 10)).toBe(20);
    // Climbing line: the lowest point within reach counts, not the closest point.
    const climb = [{ x: -100, y: 0, h: 0 }, { x: 100, y: 0, h: 100 }];
    const reach = 10 + t.crownM;
    expect(pathGap(t, climb, 10)).toBeCloseTo(50 - (reach / 200) * 100 - 20, 6);
    expect(pathGap(t, [{ x: -100, y: 50, h: 5 }, { x: 100, y: 50, h: 5 }], 10)).toBeNull();
    expect(pathGap(t, [{ x: 2, y: 2, h: 15 }], 10)).toBe(-5);
  });
  it("names the clearance", () => {
    expect(clearanceOf(null, 10)).toBe("none");
    expect(clearanceOf(-1, 10)).toBe("below");
    expect(clearanceOf(4, 10)).toBe("close");
    expect(clearanceOf(12, 10)).toBe("clear");
  });
});

describe("Trees you measured", () => {
  it("keeps heights within limits and drops damaged entries", () => {
    expect(makeTree({ lat: 40, lon: -105 }, 500)!.heightM).toBe(130);
    expect(makeTree({ lat: 40, lon: -105 }, NaN)).toBeNull();
    const parsed = parseTrees([{ id: "a", lat: 40, lon: -105, heightM: 22.04, crownM: 4 }, { lat: "x", heightM: 3 }, { id: "a", lat: 40, lon: -105, heightM: 9 }]);
    expect(parsed).toHaveLength(2);
    expect(parsed[0]).toEqual({ id: "a", lat: 40, lon: -105, heightM: 22, crownM: 4 });
    expect(parsed[1].id).not.toBe("a");
  });
  it("round-trips through the mission file", () => {
    const p = defaultPlan();
    p.takeoff = { lat: 40, lon: -105 };
    p.settings.terrainFollow = false;
    p.trees = [makeTree({ lat: 40.0001, lon: -105 }, 18, undefined, "t1")!];
    const c = computeMission(p, null, []);
    const file = JSON.parse(serializeMission(buildMissionFile(p, c.route, c.est, "0.1.0", "x", null)));
    expect(file.trees).toEqual(writeTrees(p.trees));
    const back = parseMissionFile(JSON.stringify(file));
    expect(back.plan.trees).toEqual(p.trees);
  });
  it("is checked like a known obstacle", () => {
    const t = makeTree({ lat: 40.0005, lon: -105 }, 30, undefined, "t1")!;
    const route = [{ lat: 40, lon: -105.001, altM: 20 }, { lat: 40.001, lon: -104.999, altM: 20 }].map((w) => ({ ...w })) as never;
    const hits = checkObstacles(route, null, null, null, treeObstacles([t]), { horizontalBufferM: 30, verticalClearanceM: 15, overrides: [] });
    expect(hits.map((h) => h.obstacleId)).toEqual(["you:t1"]);
  });
});

describe("bareTop (pile volume in the Flight studio)", () => {
  it("takes the growth allowance off, so a pile isn't measured as if it grew like a tree", async () => {
    const { bareTop } = await import("../src/flight3d/trees");
    const { pileVolume } = await import("../src/core/measure");
    // a 5 m flat-topped pile on 2015 lidar, with 5.5 m of growth allowance added to everything over 2 m
    const pile = (x: number, y: number) => (Math.abs(x) < 5 && Math.abs(y) < 5 ? { ground: 0, top: 10.5, growth: 5.5 } : { ground: 0, top: 0, growth: 0 });
    const outline = [{ x: -6, y: -6, z: 0 }, { x: 6, y: -6, z: 0 }, { x: 6, y: 6, z: 0 }, { x: -6, y: 6, z: 0 }];
    const v = pileVolume(outline, (x, y) => bareTop(pile(x, y)), 0.5);
    expect(v.fillM3).toBeGreaterThan(480);
    expect(v.fillM3).toBeLessThan(520);
    expect(bareTop({ ground: 3, top: null })).toBe(3);
  });
});
