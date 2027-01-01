import { describe, expect, it } from "vitest";
import type { ClearanceReview, ReviewSpot } from "../src/core/clearanceReview";
import { spotText, summaryText } from "../src/flight3d/review";
import { footprintRuns } from "../src/flight3d/toolsFootprint";
import { profileSvg } from "../src/flight3d/reviewProfile";

const at = { leg: 0, t: 0 };
const review = (o: Partial<ClearanceReview> = {}): ClearanceReview => ({ thresholdM: 10, spots: [], samples: [], cumM: [0, 100], ...o });
const sample = (distM: number, o = {}) => ({ distM, groundM: 800, surfaceM: 805, unknown: false, assumed: false, droneM: 840, ...o });

describe("review list words", () => {
  it("says unknown for every kind whose clearance isn't known, never in the amber used for a known gap", () => {
    for (const kind of ["home", "ground", "surface", "wire", "obstacle"] as const)
      for (const place of [at, null]) {
        const t = spotText({ kind, gapM: null, at: place, lengthM: 20, name: "Tower" }, 10);
        expect(t.title, kind).toMatch(/unknown/i);
        expect(t.cls).toBe("bad3");
      }
  });
  it("keeps bare ground and the lidar surface apart, and says above or below", () => {
    const ground = spotText({ kind: "ground", gapM: 3, at, lengthM: 20 }, 10);
    expect(ground.title).toBe("10 ft above bare ground");
    expect(ground.note).toMatch(/treetops and roofs are unknown/);
    const top: ReviewSpot = { kind: "surface", gapM: -3, at, lengthM: 20 };
    expect(spotText(top, 10)).toMatchObject({ title: "10 ft below the lidar surface", cls: "bad3" });
    expect(spotText({ kind: "wire", gapM: 3, at, name: "Power line", assumed: true, under: true }, 10).note).toMatch(/assumed.*fly under it/);
  });
  it("counts unknowns apart and never calls an empty list clear", () => {
    expect(summaryText(review({ spots: [{ kind: "ground", gapM: 1, at }, { kind: "ground", gapM: null, at }] }))).toBe("1 low, 1 unknown.");
    expect(summaryText(review())).toMatch(/isn't proof/);
  });
});

describe("profileSvg", () => {
  it("breaks the surface line and marks the place where it isn't known", () => {
    const samples = [0, 25, 50, 75, 100].map((d) => sample(d, d === 50 ? { surfaceM: null, unknown: true } : {}));
    const svg = profileSvg(review({ samples }));
    const surface = /<path d="([^"]+)"[^>]*#5fbf60/.exec(svg)![1];
    expect(surface.match(/M/g)).toHaveLength(2);
    expect(svg).toMatch(/<rect x="375.0" width="250.0"/);
  });
  it("ticks a listed power line, which the lidar surface doesn't show", () => {
    const svg = profileSvg(review({ samples: [sample(0), sample(100)], spots: [{ kind: "wire", gapM: null, at: { leg: 0, t: 0.3 } }] }));
    expect(svg).toMatch(/data-tick d="M300.0 0/);
  });
  it("marks low stretches and draws nothing for a path with no length", () => {
    expect(profileSvg(review({ samples: [sample(0), sample(100, { droneM: 810 })] }))).toMatch(/stroke="#ff7a6b"/);
    expect(profileSvg(review({ samples: [sample(0), sample(100)] }))).not.toMatch(/stroke="#ff7a6b"/);
    expect(profileSvg(review({ cumM: [0, 0], samples: [sample(0), sample(0)] }))).toBe("");
  });
});

describe("footprintRuns", () => {
  const pose = { x: 10, y: 20, h: 60, yaw: 0, pitch: -90 };
  it("closes round the drone looking straight down, lying on the ground", () => {
    const { runs, clipped } = footprintRuns(pose, (x) => x / 10, "MINI_2");
    expect(clipped).toBe(false);
    expect(runs).toHaveLength(1);
    expect(runs[0][0]).toEqual(runs[0].at(-1));
    for (const q of runs[0]) expect(q.h).toBeCloseTo(q.x / 10, 9);
    const mid = (k: "x" | "y") => (Math.min(...runs[0].map((q) => q[k])) + Math.max(...runs[0].map((q) => q[k]))) / 2;
    expect(mid("x")).toBeCloseTo(10, 6);
    expect(mid("y")).toBeCloseTo(20, 6);
  });
  it("breaks where the ground isn't known, and draws nothing with unknown ground under the drone or the drone below it", () => {
    expect(footprintRuns(pose, (x) => (x > 15 ? null : 0), "MINI_2").runs.flat().every((q) => q.x <= 15)).toBe(true);
    expect(footprintRuns(pose, () => null, "MINI_2").runs).toEqual([]);
    expect(footprintRuns(pose, () => 70, "MINI_2").runs).toEqual([]);
  });
  it("says when the picture reaches the horizon", () => {
    expect(footprintRuns({ ...pose, pitch: 0 }, () => 0, "MINI_2").clipped).toBe(true);
  });
});
