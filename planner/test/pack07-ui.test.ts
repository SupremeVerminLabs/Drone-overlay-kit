// Pack 07 helpers: the batch change preview (old → new for every selected spot, blank fields keep values) and the
// number boxes' units (feet/mph or metres/m/s; the plan always stores metres).
import { describe, it, expect } from "vitest";
import { batchPreview } from "../src/core/batch";
import { destination } from "../src/core/geo";
import type { LatLon, PathPoint } from "../src/core/types";
import { entryText, entryUnit, fmtClockShort, fmtEntry, fmtShortDistance, fromEntry, toEntry } from "../src/ui/units";

// Synthetic place, not a real site.
const O: LatLon = { lat: 40.0, lon: -105.0 };
const D = { aglM: 50, gimbalPitchDeg: -90, speedMps: 3 };
const pts = (): PathPoint[] => [
  { id: "a", ...destination(O, 90, 0) },
  { id: "b", ...destination(O, 90, 20), aglM: 47.5488, gimbalPitchDeg: -35 },
  { id: "c", ...destination(O, 90, 40), aglM: 64.008, gimbalPitchDeg: -35 },
  { id: "d", ...destination(O, 90, 60) },
];

describe("batchPreview", () => {
  it("lists every selected spot in path order with old and new values; nothing is applied", () => {
    const before = pts();
    const { rows, changedCount } = batchPreview(before, ["c", "b"], { offsetAglM: 6.096 }, D);
    expect(rows.map((r) => r.index)).toEqual([1, 2]);
    expect(changedCount).toBe(2);
    expect(rows[0].before.aglM).toBeCloseTo(47.5488, 4);
    expect(rows[0].after.aglM).toBeCloseTo(53.64, 2);
    expect(rows[0].changed).toEqual(["aglM"]);
    // 156 ft → 176 ft and 210 ft → 230 ft, as in the frame
    expect(entryText("len", rows[0].before.aglM, "imperial")).toBe("156");
    expect(entryText("len", rows[0].after.aglM, "imperial")).toBe("176");
    expect(entryText("len", rows[1].before.aglM, "imperial")).toBe("210");
    expect(entryText("len", rows[1].after.aglM, "imperial")).toBe("230");
    expect(before[1].aglM).toBe(47.5488); // the input path is untouched
  });

  it("blank fields keep each spot's own value; a spot already matching counts as unchanged", () => {
    const { rows, changedCount } = batchPreview(pts(), ["b", "c"], { gimbalPitchDeg: -35 }, D);
    expect(changedCount).toBe(0);
    expect(rows.every((r) => r.changed.length === 0)).toBe(true);
    expect(rows.map((r) => r.after.aglM)).toEqual(rows.map((r) => r.before.aglM));
  });

  it("several fields at once, and values held inside the app's limits are flagged", () => {
    const { rows } = batchPreview(pts(), ["a", "d"], { setAglM: 200, gimbalPitchDeg: -45, photo: "add" }, D);
    expect(rows).toHaveLength(2);
    for (const r of rows) {
      expect(r.after.aglM).toBe(120);
      expect(r.clamped).toBe(true);
      expect(r.changed).toEqual(["aglM", "gimbalPitchDeg", "photo"]);
    }
  });

  it("unselected spots never appear", () => {
    expect(batchPreview(pts(), [], { setAglM: 10 }, D).rows).toEqual([]);
  });
});

describe("entry units", () => {
  it("feet and mph by default view, metres and m/s on request", () => {
    expect(entryUnit("len", "imperial")).toBe("ft");
    expect(entryUnit("speed", "metric")).toBe("m/s");
    expect(entryText("len", 50, "imperial")).toBe("164"); // the default first climb
    expect(entryText("len", 50, "metric")).toBe("50");
    expect(entryText("speed", 2.7, "imperial")).toBe("6");
    expect(fmtEntry("speed", 3, "imperial")).toBe("6.7 mph");
  });
  it("round-trips through the box", () => {
    for (const u of ["imperial", "metric"] as const) {
      expect(fromEntry("len", toEntry("len", 37.5, u), u)).toBeCloseTo(37.5, 9);
      expect(fromEntry("speed", toEntry("speed", 2.2, u), u)).toBeCloseTo(2.2, 9);
    }
    expect(fromEntry("len", 164, "imperial")).toBeCloseTo(49.987, 3);
  });
  it("short distance and clock text", () => {
    expect(fmtShortDistance(1158.7, "imperial")).toBe("0.72 mi");
    expect(fmtShortDistance(120, "imperial")).toBe("394 ft");
    expect(fmtShortDistance(1200, "metric")).toBe("1.20 km");
    expect(fmtClockShort(1392)).toBe("23m 12s");
    expect(fmtClockShort(45)).toBe("45s");
  });
});
