// Altitude semantics: target AGL, height above launch, ground and its missing state, data states, the save block and
// the explicit "relative to launch" choice, and terrain spots inside legs. Synthetic places only.
import { describe, it, expect } from "vitest";
import { addTerrainSpots, applyHeights, legClearances, terrainGaps } from "../src/core/heights";
import { buildMissionFile, defaultPlan, HeightsIncompleteError, newItem, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { destination, distanceM, toLocal } from "../src/core/geo";
import { generateRoute } from "../src/core/generate";
import { estimate } from "../src/core/estimate";
import { computeMission, heightsReport } from "../src/ui/compute";
import type { ElevationFn, LatLon, Plan, RawWaypoint, WaypointsItem } from "../src/core/types";
import { APP_MAX_WAYPOINTS } from "../src/core/types";

const C: LatLon = { lat: 40.0, lon: -105.0 };
const raw = (p: LatLon, aglM: number, actions: RawWaypoint["actions"] = []): RawWaypoint =>
  ({ lat: p.lat, lon: p.lon, aglM, speedMps: 2, headingDeg: 90, gimbalPitchDeg: -45, actions, item: 0 });

function pathPlan(points: LatLon[], aglM: number, terrainFollow = true): Plan {
  const p = defaultPlan();
  p.settings.safeStartM = null; // tested on its own in safe-start.test.ts
  p.takeoff = { ...C };
  p.settings.terrainFollow = terrainFollow;
  const it = newItem("waypoints", C, p.drone) as WaypointsItem;
  it.aglM = aglM;
  it.points = points.map((q) => ({ lat: q.lat, lon: q.lon }));
  p.items.push(it);
  return p;
}

describe("rising ground (handover acceptance case)", () => {
  const wp = destination(C, 0, 60);
  // launch ground 100 m, waypoint ground 110 m
  const elev: ElevationFn = (q) => (distanceM(q, C) < 1 ? 100 : 110);

  it("terrain follow: altM = 110 - 100 + 45.72 = 55.72", () => {
    const r = applyHeights([raw(wp, 45.72)], C, elev, true);
    expect(r[0].altM).toBeCloseTo(55.72, 6);
    expect(r[0].aglM).toBe(45.72);
    expect(r[0].groundM).toBe(110);
    expect(r[0].heightRef).toBe("terrain");
  });

  it("fixed 45.72 m above launch leaves an estimated 35.72 m above the ground there", () => {
    const r = applyHeights([raw(wp, 45.72)], C, elev, false);
    expect(r[0].altM).toBe(45.72);
    expect(r[0].heightRef).toBe("launch");
    const estAgl = 100 + r[0].altM - (r[0].groundM as number);
    expect(estAgl).toBeCloseTo(35.72, 6);
  });
});

describe("missing terrain", () => {
  const a = destination(C, 0, 40), b = destination(C, 0, 80), c = destination(C, 0, 120);
  const flat: ElevationFn = () => 500;

  it("missing launch ground: every spot launch-relative, file refused while terrain follow is on", () => {
    const elev: ElevationFn = (q) => (distanceM(q, C) < 1 ? null : 500);
    const r = applyHeights([raw(a, 50), raw(b, 50)], C, elev, true);
    expect(r.every((w) => w.heightRef === "launch" && w.altM === 50)).toBe(true);
    expect(r.every((w) => w.groundM === 500)).toBe(true); // known grounds are kept
    const p = pathPlan([a, b], 50);
    expect(() => buildMissionFile(p, r, estimate(r, C, p.drone, 3), "t", "now", null)).toThrow(HeightsIncompleteError);
    try { buildMissionFile(p, r, estimate(r, C, p.drone, 3), "t", "now", null); } catch (e) {
      expect((e as HeightsIncompleteError).missingTakeoff).toBe(true);
      expect((e as Error).message).toMatch(/takeoff point/);
    }
  });

  it("one missing waypoint: no mix of corrected and uncorrected spots, the spot is named", () => {
    const elev: ElevationFn = (q) => (distanceM(q, b) < 1 ? null : 500 + toLocal(C, q).y / 10);
    const r = applyHeights([raw(a, 50), raw(b, 50), raw(c, 50)], C, elev, true);
    expect(r.map((w) => w.altM)).toEqual([50, 50, 50]);
    expect(r[1].groundM).toBeNull();
    expect(r[0].groundM).not.toBeNull();
    const p = pathPlan([a, b, c], 50);
    expect(() => buildMissionFile(p, r, estimate(r, C, p.drone, 3), "t", "now", 500)).toThrow(/spot 2/);
  });

  it("a void in the middle of a leg is reported as an unsampled stretch, not as clear ground", () => {
    const voidAt = destination(C, 0, 80);
    const elev: ElevationFn = (q) => (distanceM(q, voidAt) < 15 ? null : 500);
    const r = applyHeights([raw(a, 50), raw(c, 50)], C, elev, true);
    expect(r.every((w) => w.heightRef === "terrain")).toBe(true); // the ends are known: heights are fine
    const cl = legClearances(r, C, elev, 5);
    const mid = cl[1];
    expect(mid.endpointsKnown).toBe(true);
    expect(mid.interiorMissing).toBeGreaterThan(0);
    expect(mid.unsampled.length).toBe(1);
    const [from, to] = mid.unsampled[0];
    expect(from).toBeGreaterThan(20); expect(to).toBeLessThan(60);
    expect(mid.minClearanceM).toBeCloseTo(50, 6); // from the sampled points only
    const gaps = terrainGaps(r, C, elev, cl);
    expect(gaps.partialLegs).toHaveLength(1);
    expect(gaps.missingSpots).toEqual([]);
    // compute: a caution names the leg, and no claim of guaranteed clearance anywhere
    const p = pathPlan([a, c], 50);
    p.settings.terrainSpots = false;
    const out = computeMission(p, elev, []);
    const w = out.warnings.find((x) => /No ground data under/.test(x.text));
    expect(w?.level).toBe("caution");
    expect(w?.text).toMatch(/spot 1 to spot 2/);
    expect(out.warnings.some((x) => /guarantee/i.test(x.text) && !/not|can't/i.test(x.text))).toBe(false);
    expect(out.heights.state).toBe("incomplete");
    expect(out.heights.blocked).toBe(false); // heights themselves are complete
  });

  it("a valid 0 m (sea level) ground height counts as known", () => {
    const zero: ElevationFn = () => 0;
    const r = applyHeights([raw(a, 30)], C, zero, true);
    expect(r[0]).toMatchObject({ groundM: 0, altM: 30, heightRef: "terrain" });
    const p = pathPlan([a], 30);
    const f = buildMissionFile(p, r, estimate(r, C, p.drone, 3), "t", "now", 0);
    expect(f.takeoff.groundM).toBe(0);
    expect(f.settings.terrainFollow).toBe(true);
    expect(f.route[0].groundM).toBe(0);
    expect(computeMission(p, zero, []).heights).toMatchObject({ state: "ready", blocked: false });
    // NaN is unknown, not 0
    expect(applyHeights([raw(a, 30)], C, () => NaN, true)[0].groundM).toBeNull();
  });

  it("delayed tiles: loading, then incomplete, then ready; the draft never changes underneath", () => {
    const p = pathPlan([a, b, c], 45);
    const before = JSON.stringify(p);
    const loading = computeMission(p, null, [], [], [], { status: "loading" });
    expect(loading.heights).toMatchObject({ state: "loading", blocked: true });
    expect(loading.heights.blockLines.join(" ")).toMatch(/still loading/);
    const stale = computeMission(p, flat, [], [], [], { status: "ready", isFresh: () => false });
    expect(stale.heights).toMatchObject({ state: "stale", blocked: true });
    const half: ElevationFn = (q) => (toLocal(C, q).y < 60 ? 500 : null);
    const partial = computeMission(p, half, [], [], [], { status: "partial", isFresh: () => true });
    expect(partial.heights.state).toBe("incomplete");
    expect(partial.heights.blocked).toBe(true);
    expect(partial.heights.blockLines.join(" ")).toMatch(/spots 2 and 3/);
    expect(partial.warnings.find((w) => w.action === "launchRelative")?.level).toBe("danger");
    const offline = computeMission(p, () => null, [], [], [], { status: "offline", isFresh: () => true });
    expect(offline.heights.state).toBe("unavailable");
    const ready = computeMission(p, flat, [], [], [], { status: "ready", isFresh: () => true });
    expect(ready.heights).toMatchObject({ state: "ready", blocked: false });
    expect(JSON.stringify(p)).toBe(before);
  });

  it("the explicit choice recomputes the whole route relative to launch, and only then saves", () => {
    const half: ElevationFn = (q) => (toLocal(C, q).y < 60 ? 500 : null);
    const p = pathPlan([a, b, c], 45);
    const c1 = computeMission(p, half, []);
    expect(() => buildMissionFile(p, c1.route, c1.est, "t", "now", c1.takeoffGroundM)).toThrow(HeightsIncompleteError);
    p.settings.terrainFollow = false; // "Plan heights relative to launch instead"
    const c2 = computeMission(p, half, []);
    expect(c2.heights.blocked).toBe(false);
    const f = buildMissionFile(p, c2.route, c2.est, "t", "now", c2.takeoffGroundM);
    expect(f.settings.terrainFollow).toBe(false);
    expect(f.route.map((w) => w.altM)).toEqual([45, 45, 45]);
  });

  it("heightsReport with no plan at all is 'none' and blocks nothing", () => {
    const p = defaultPlan();
    p.settings.safeStartM = null; // tested on its own in safe-start.test.ts
    const r = heightsReport(p, [], { takeoffKnown: false, missingSpots: [], partialLegs: [], samples: 0, missing: 0 }, undefined, true);
    expect(r).toMatchObject({ state: "none", blocked: false });
  });
});

describe("save, reopen and regenerate: no silent route change", () => {
  const slope: ElevationFn = (q) => 1200 + toLocal(C, q).y * 0.2 + toLocal(C, q).x * 0.05;

  it("terrain-follow file reopens and regenerates to the same route", () => {
    const pts = [destination(C, 0, 50), destination(C, 45, 120), destination(C, 120, 90)];
    const p = pathPlan(pts, 60);
    const c1 = computeMission(p, slope, []);
    const f1 = buildMissionFile(p, c1.route, c1.est, "t", "now", c1.takeoffGroundM);
    const back = parseMissionFile(serializeMission(f1));
    const c2 = computeMission(back.plan, slope, []);
    const f2 = buildMissionFile(back.plan, c2.route, c2.est, "t", "now", c2.takeoffGroundM);
    expect(f2.route.length).toBe(f1.route.length);
    f2.route.forEach((w, i) => {
      const o = f1.route[i];
      expect(distanceM(w, o)).toBeLessThan(0.05);
      expect(Math.abs(w.altM - o.altM)).toBeLessThan(0.05);
      expect(w.headingDeg).toBe(o.headingDeg);
      expect(w.actions).toEqual(o.actions);
    });
    expect(f2.settings).toEqual(f1.settings);
    // the saved route matches what the file was read back as
    expect(back.route.map((w) => w.altM)).toEqual(f1.route.map((w) => w.altM));
  });

  it("a launch-relative file with unknown ground stays launch-relative and unchanged", () => {
    const p = pathPlan([destination(C, 0, 50), destination(C, 90, 50)], 45.72, false);
    const c1 = computeMission(p, null, []);
    const f1 = buildMissionFile(p, c1.route, c1.est, "t", "now", null);
    expect(f1.settings.terrainFollow).toBe(false);
    expect(f1.takeoff.groundM).toBeNull();
    const back = parseMissionFile(serializeMission(f1));
    const c2 = computeMission(back.plan, null, []);
    const f2 = buildMissionFile(back.plan, c2.route, c2.est, "t", "now", null);
    expect(f2.route).toEqual(f1.route);
  });
});

describe("terrain spots inside long legs", () => {
  const a = destination(C, 0, 10), b = destination(C, 0, 90);
  const y = (q: LatLon) => toLocal(C, q).y;

  it("a ridge in the middle of a leg gets a spot at its top, so the drone keeps its height above it", () => {
    const ridge: ElevationFn = (q) => 300 + Math.max(0, 25 - Math.abs(y(q) - 50)); // 25 m tall peak at 50 m
    const res = addTerrainSpots([raw(a, 40, [{ type: "photo" }]), raw(b, 40, [{ type: "photo" }])], C, ridge, { toleranceM: 5 });
    expect(res.added).toBeGreaterThanOrEqual(1);
    const added = res.route.filter((w) => w.added === "terrain");
    expect(added.every((w) => w.actions.length === 0 && w.headingDeg === 90 && w.gimbalPitchDeg === -45 && w.speedMps === 2)).toBe(true);
    expect(added.some((w) => Math.abs(y(w) - 50) < 8)).toBe(true);
    // the inserted spots keep the target height above the ground at their own spot
    const route = applyHeights(res.route, C, ridge, true);
    const before = legClearances(applyHeights([raw(a, 40), raw(b, 40)], C, ridge, true), C, ridge, 2);
    const after = legClearances(route, C, ridge, 2);
    const minBefore = Math.min(...before.slice(1).map((c) => c.minClearanceM as number));
    const minAfter = Math.min(...after.slice(1).map((c) => c.minClearanceM as number));
    expect(minBefore).toBeLessThan(20);
    expect(minAfter).toBeGreaterThan(40 - 5 - 1.5); // within the tolerance (plus sampling)
    // order is kept along the leg
    for (let i = 1; i < res.route.length; i++) expect(y(res.route[i])).toBeGreaterThan(y(res.route[i - 1]));
  });

  it("a valley gets a spot too", () => {
    const valley: ElevationFn = (q) => 300 - Math.max(0, 20 - Math.abs(y(q) - 50));
    const res = addTerrainSpots([raw(a, 40), raw(b, 40)], C, valley, { toleranceM: 5 });
    expect(res.added).toBeGreaterThanOrEqual(1);
  });

  it("an even slope adds nothing", () => {
    const slope: ElevationFn = (q) => 300 + y(q) * 0.3;
    expect(addTerrainSpots([raw(a, 40), raw(b, 40)], C, slope).added).toBe(0);
  });

  it("never inserts when any ground is missing; skips a leg with a void", () => {
    const ridge: ElevationFn = (q) => 300 + Math.max(0, 25 - Math.abs(y(q) - 50));
    expect(addTerrainSpots([raw(a, 40), raw(b, 40)], C, null).added).toBe(0);
    expect(addTerrainSpots([raw(a, 40), raw(b, 40)], C, (q) => (distanceM(q, C) < 1 ? null : ridge(q))).added).toBe(0);
    const voided: ElevationFn = (q) => (Math.abs(y(q) - 30) < 4 ? null : ridge(q));
    const res = addTerrainSpots([raw(a, 40), raw(b, 40)], C, voided);
    expect(res.added).toBe(0);
    expect(res.skippedLegs).toBe(1);
    expect(res.note).toMatch(/no data/);
  });

  it("respects the spot limit by relaxing the tolerance, or adds none", () => {
    const bumpy: ElevationFn = (q) => 300 + 12 * Math.sin(y(q) / 6);
    const free = addTerrainSpots([raw(a, 40), raw(b, 40)], C, bumpy, { toleranceM: 2 });
    expect(free.added).toBeGreaterThan(3);
    const tight = addTerrainSpots([raw(a, 40), raw(b, 40)], C, bumpy, { toleranceM: 2, maxSpots: 4 });
    expect(tight.route.length).toBeLessThanOrEqual(4);
    expect(tight.toleranceM).toBeGreaterThan(2);
    const none = addTerrainSpots([raw(a, 40), raw(b, 40)], C, bumpy, { toleranceM: 2, maxSpots: 2 });
    expect(none.added).toBe(0);
    expect(none.note).toMatch(/limit/);
  });

  it("is on by default in compute with terrain follow, off when turned off, and never with terrain follow off", () => {
    const ridge: ElevationFn = (q) => 300 + Math.max(0, 25 - Math.abs(y(q) - 50));
    const p = pathPlan([a, b], 40);
    const on = computeMission(p, ridge, []);
    expect(on.terrainSpots?.added).toBeGreaterThan(0);
    expect(on.route.length).toBeGreaterThan(2);
    expect(on.route.length).toBeLessThanOrEqual(APP_MAX_WAYPOINTS);
    // still under the max leg
    p.settings.terrainSpots = false;
    expect(computeMission(p, ridge, []).route.length).toBe(2);
    p.settings.terrainSpots = true;
    p.settings.terrainFollow = false;
    expect(computeMission(p, ridge, []).terrainSpots).toBeNull();
    // the file keeps the choice
    p.settings.terrainFollow = true;
    p.settings.terrainSpotToleranceM = 8;
    const c = computeMission(p, ridge, []);
    const f = buildMissionFile(p, c.route, c.est, "t", "now", c.takeoffGroundM);
    expect(f.settings.terrainSpots).toBe(true);
    expect(f.settings.terrainSpotToleranceM).toBe(8);
    expect(parseMissionFile(serializeMission(f)).plan.settings).toMatchObject({ terrainSpots: true, terrainSpotToleranceM: 8 });
    expect(generateRoute(p).length).toBe(2); // the shapes themselves are untouched
  });
});

describe("hand-off limits the drone app enforces", () => {
  it("warns about a hover the drone app would skip (over 600 s)", () => {
    const p = pathPlan([destination(C, 0, 20)], 40, false);
    (p.items[0] as WaypointsItem).points[0].actions = [{ type: "hover", seconds: 601 }];
    expect(computeMission(p, null, []).warnings.some((w) => /drone app skips such a hover/.test(w.text))).toBe(true);
    (p.items[0] as WaypointsItem).points[0].actions = [{ type: "hover", seconds: 600 }];
    expect(computeMission(p, null, []).warnings.some((w) => /drone app skips such a hover/.test(w.text))).toBe(false);
  });
});
