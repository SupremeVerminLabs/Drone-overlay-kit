import { describe, expect, it } from "vitest";
import { surfaceRuns } from "../src/ui/profile";

describe("profile surface runs", () => {
  it("splits known, assumed and unknown stretches; a point with no surface is unknown, never known", () => {
    const s = [
      { surfaceM: 120, unknown: false, assumed: false },
      { surfaceM: 121, unknown: false, assumed: false },
      { surfaceM: null, unknown: true, assumed: false },
      { surfaceM: 130, unknown: true, assumed: false }, // a gap in the disk: still unknown even with a top found
      { surfaceM: 140, unknown: false, assumed: true },
      { surfaceM: null, unknown: false, assumed: false },
      { surfaceM: 100, unknown: false, assumed: false },
    ];
    expect(surfaceRuns(s).map((r) => `${r.kind}:${r.from}-${r.to}`).join(" ")).toBe("known:0-1 unknown:2-3 assumed:4-4 unknown:5-5 known:6-6");
  });
});
