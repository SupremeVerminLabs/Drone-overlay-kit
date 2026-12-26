// Pack 07 checks: every height check and warning names its place and maps to a location the map can pan to.
import { describe, it, expect } from "vitest";
import { applyHeights, legClearances, terrainGaps } from "../src/core/heights";
import {
  countIssues, heightChecks, legLabel, locationBounds, spotLabel, splitWarning, warningChecks, warningLocation,
} from "../src/core/checks";
import { destination, toLocal } from "../src/core/geo";
import type { ElevationFn, LatLon, RawWaypoint, Warning } from "../src/core/types";
import { checkMission } from "../src/core/warnings";
import { defaultPlan } from "../src/core/missionFile";
import { legEnds } from "../src/ui/profile";

// Synthetic place, not a real site.
const T: LatLon = { lat: 40.0, lon: -105.0 };
const wp = (p: LatLon, aglM: number): RawWaypoint => ({ ...p, aglM, speedMps: 3, headingDeg: null, gimbalPitchDeg: -90, actions: [], item: 0 });
const flat: ElevationFn = () => 800;
// A 26 m tall hump 150 m north of the takeoff: a leg at 30 m passes about 4 m over it.
const hump: ElevationFn = (p) => { const y = toLocal(T, p).y; return Math.abs(y - 150) < 10 ? 826 : 800; };
// No data between 120 and 180 m north of the takeoff.
const holey: ElevationFn = (p) => { const y = toLocal(T, p).y; return y > 120 && y < 180 ? null : 800; };

const a = destination(T, 0, 50), b = destination(T, 0, 250), c = destination(T, 90, 60);

function run(elev: ElevationFn | null, raw: RawWaypoint[], terrainFollow = true) {
  const route = applyHeights(raw, T, elev, terrainFollow);
  const cl = legClearances(route, T, elev);
  return { route, cl, gaps: terrainGaps(route, T, elev, cl) };
}

describe("labels", () => {
  it("names spots and legs the way the frames do", () => {
    expect(spotLabel(-1, 5)).toBe("Launch");
    expect(spotLabel(3, 5)).toBe("Spot 4");
    expect(legLabel(-1, 0, 5)).toBe("Launch to spot 1");
    expect(legLabel(1, 2, 5)).toBe("Spots 2–3");
    expect(legLabel(1, 4, 5)).toBe("Spot 2 to spot 5");
  });
});

describe("heightChecks", () => {
  it("flat ground at a safe height: nothing to check", () => {
    const { route, cl, gaps } = run(flat, [wp(a, 60), wp(b, 60)]);
    expect(heightChecks(route, T, cl, gaps, true)).toEqual([]);
  });

  it("low clearance over a hump names the leg and its two ends", () => {
    const { route, cl, gaps } = run(hump, [wp(a, 30), wp(b, 30)]);
    const checks = heightChecks(route, T, cl, gaps, true);
    expect(checks).toHaveLength(1);
    const k = checks[0];
    expect(k.id).toBe("low:0:1");
    expect(k.where).toBe("Spots 1–2");
    expect(k.title).toMatch(/^only \d+ ft estimated$/);
    expect(k.detail).toContain("33 ft review threshold");
    expect(k.location).toMatchObject({ kind: "leg", from: 0, to: 1 });
    expect(k.location!.points[0].lat).toBeCloseTo(route[0].lat, 9);
    expect(k.location!.points[1].lat).toBeCloseTo(route[1].lat, 9);
  });

  it("a leg into the ground is a danger", () => {
    const { route, cl, gaps } = run(hump, [wp(a, 20), wp(b, 20)]);
    const k = heightChecks(route, T, cl, gaps, true).find((x) => x.id.startsWith("ground:"));
    expect(k?.level).toBe("danger");
    expect(k?.where).toBe("Spots 1–2");
  });

  it("a gap between two spots with data: terrain gap on that leg only", () => {
    const { route, cl, gaps } = run(holey, [wp(a, 60), wp(b, 60)]);
    const checks = heightChecks(route, T, cl, gaps, true);
    expect(checks.map((x) => x.id)).toEqual(["gap:0:1"]);
    expect(checks[0].title).toBe("terrain gap");
    expect(checks[0].consequence).toMatch(/unknown/i);
  });

  it("no ground data anywhere: one row for the whole route, blocking with terrain follow", () => {
    const { route, cl, gaps } = run(() => null, [wp(a, 60), wp(b, 60), wp(c, 60)]);
    const on = heightChecks(route, T, cl, gaps, true);
    expect(on).toHaveLength(1);
    expect(on[0]).toMatchObject({ id: "gap:all", level: "danger", where: "Whole route" });
    expect(on[0].location!.points).toHaveLength(4); // takeoff + 3 spots
    expect(heightChecks(route, T, cl, gaps, false)[0].level).toBe("caution");
  });

  it("the takeoff leg gets no low-clearance check (it starts on the ground)", () => {
    const { route, cl, gaps } = run(flat, [wp(a, 6)]);
    expect(heightChecks(route, T, cl, gaps, true).filter((x) => x.id.startsWith("low:"))).toEqual([]);
  });
});

describe("warnings → places", () => {
  const { route } = run(flat, [wp(a, 60), wp(b, 60), wp(c, 60)]);
  it("a warning naming a leg points at the leg flown into that spot", () => {
    const w: Warning = { level: "danger", waypoint: 2, text: "The leg from spot 2 to spot 3 is 120 m long." };
    expect(warningLocation(w, route, T)).toMatchObject({ kind: "leg", from: 1, to: 2 });
  });
  it("the first spot's leg starts at the takeoff", () => {
    const w: Warning = { level: "caution", waypoint: 0, text: "The leg goes outside the boundary." };
    const loc = warningLocation(w, route, T)!;
    expect(loc).toMatchObject({ kind: "leg", from: -1, to: 0 });
    expect(loc.points[0]).toEqual(T);
  });
  it("a warning about a spot points at that spot", () => {
    const w: Warning = { level: "danger", waypoint: 1, text: "Spot 2 is 130 m above takeoff, above the drone app's upper limit." };
    expect(warningLocation(w, route, T)).toMatchObject({ kind: "spot", from: 1, to: 1 });
  });
  it("no spot, or a spot that no longer exists: no place", () => {
    expect(warningLocation({ level: "info", text: "Needs 2 batteries." }, route, T)).toBeNull();
    expect(warningLocation({ level: "danger", waypoint: 9, text: "Spot 10 is too low." }, route, T)).toBeNull();
  });
  it("warningChecks skips height-kind warnings (heightChecks lists them) and info lines", () => {
    const ws: Warning[] = [
      { level: "caution", kind: "height", waypoint: 1, text: "The leg from spot 1 to spot 2 passes only 3 m above the ground." },
      { level: "info", text: "Needs 2 batteries." },
      { level: "danger", waypoint: 1, text: "Spot 2 is above the limit. The app will refuse that leg." },
    ];
    const rows = warningChecks(ws, route, T);
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({ where: "Spot 2", detail: "Spot 2 is above the limit.", consequence: "The app will refuse that leg." });
    expect(rows[0].warning).toBe(ws[2]);
  });
  it("checkMission tags its clearance warnings as height checks", () => {
    const r = run(hump, [wp(a, 30), wp(b, 30)]);
    const plan = defaultPlan();
    plan.takeoff = T;
    const ws = checkMission(plan, r.route, r.cl, true);
    const close = ws.filter((w) => /passes only/.test(w.text));
    expect(close.length).toBe(1);
    expect(close[0].kind).toBe("height");
  });
});

describe("helpers", () => {
  it("locationBounds wraps the points", () => {
    const bb = locationBounds({ kind: "leg", from: 0, to: 1, points: [a, b] });
    expect(bb.south).toBeCloseTo(a.lat, 9);
    expect(bb.north).toBeCloseTo(b.lat, 9);
    expect(bb.center.lat).toBeCloseTo((a.lat + b.lat) / 2, 9);
  });
  it("splitWarning keeps a one-sentence warning whole", () => {
    expect(splitWarning("Only one sentence here.")).toEqual({ detail: "Only one sentence here.", consequence: "" });
    expect(splitWarning("First 1.5 m. Then more.").consequence).toBe("Then more.");
  });
  it("countIssues ignores info", () => {
    const mk = (level: "danger" | "caution" | "info") => ({ id: level, level, where: "", title: "", detail: "", consequence: "", location: null });
    expect(countIssues([mk("danger"), mk("caution"), mk("caution"), mk("info")])).toEqual({ danger: 1, caution: 2, total: 3 });
  });
  it("legEnds gives each profile sample the spot ending its leg", () => {
    const s = [
      { endpoint: true, spot: -1 }, { endpoint: false }, { endpoint: true, spot: 0 }, { endpoint: false }, { endpoint: false }, { endpoint: true, spot: 1 },
    ];
    expect(legEnds(s)).toEqual([-1, 0, 0, 1, 1, 1]);
  });
});
