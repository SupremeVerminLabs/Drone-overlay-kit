// Test pattern template and review boundary. Synthetic centre (the real one from the handover stays out of the repo).
import { describe, it, expect } from "vitest";
import { isInside, BOUNDARY_TOLERANCE_M, DEFAULT_REVIEW_RADIUS_M, parseBoundary } from "../src/core/boundary";
import { testPatternPlan, TEST_PATTERN } from "../src/core/testPattern";
import { buildMissionFile, defaultPlan, newItem, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { destination, distanceM } from "../src/core/geo";
import { computeMission } from "../src/ui/compute";
import type { ElevationFn, LatLon, OrbitItem, Plan, WaypointsItem } from "../src/core/types";

const C: LatLon = { lat: 40.0, lon: -105.0 };
const FT = 0.3048;
const flat: ElevationFn = () => 1600;

describe("test pattern", () => {
  const p = testPatternPlan(C);
  const c = computeMission(p, flat, []);

  it("is five ordered points, four horizontal legs, 12.192 m out and 48.768 m in all", () => {
    expect(c.route).toHaveLength(5);
    const r = c.route;
    expect(distanceM(r[0], C)).toBeLessThan(1e-6);
    expect(distanceM(r[1], C)).toBeCloseTo(12.192, 2);
    expect(distanceM(r[2], C)).toBeLessThan(1e-6);
    expect(distanceM(r[3], C)).toBeCloseTo(12.192, 2);
    expect(distanceM(r[4], C)).toBeLessThan(1e-6);
    expect(r[1].lat).toBeGreaterThan(C.lat); // north
    expect(Math.abs(r[1].lon - C.lon)).toBeLessThan(1e-9);
    expect(r[3].lon).toBeGreaterThan(C.lon); // east
    expect(Math.abs(c.est.distanceM - 48.768)).toBeLessThanOrEqual(0.05); // takeoff at the centre: 0 m first leg
    expect(Math.abs(c.boundary!.maxM - 12.192)).toBeLessThanOrEqual(0.05);
    expect(c.boundary!.outsideLegs).toHaveLength(0);
    // horizontal: every leg at the same height on flat ground
    expect(new Set(r.map((w) => w.altM)).size).toBe(1);
  });

  it("has the fixture settings: 45.72 m AGL, 1 m/s, hover 5 s at each point, heading 0, tilt 0, no photos, finish hover", () => {
    for (const w of c.route) {
      expect(w.aglM).toBeCloseTo(45.72, 6);
      expect(w.speedMps).toBe(1);
      expect(w.headingDeg).toBe(0);
      expect(w.gimbalPitchDeg).toBe(0);
      expect(w.actions).toEqual([{ type: "hover", seconds: 5 }]);
    }
    expect(c.est.photos).toBe(0);
    expect(p.settings.finishAction).toBe("hover");
    expect(p.drone).toBe("MAVIC_AIR_2");
    expect(p.settings.terrainFollow).toBe(true);
    expect(p.settings.reviewBoundary).toEqual({ center: C, radiusM: 30.48 });
    expect(TEST_PATTERN.offsetM).toBeCloseTo(12.192, 9);
  });

  it("repeated centre visits keep separate hover actions (no shared arrays, three centre hovers)", () => {
    const it0 = p.items[0] as WaypointsItem;
    expect(it0.points[0].actions).not.toBe(it0.points[2].actions);
    c.route[0].actions[0] = { type: "hover", seconds: 99 };
    expect(c.route[2].actions).toEqual([{ type: "hover", seconds: 5 }]);
    const again = computeMission(p, flat, []);
    expect(again.route.filter((w) => distanceM(w, C) < 0.01).length).toBe(3);
    expect(again.est.flightTimeS).toBeGreaterThanOrEqual(25); // 5 x 5 s hover
    const f = buildMissionFile(p, again.route, again.est, "t", "now", 1600);
    expect(f.route.filter((w) => w.actions.length === 1 && w.actions[0].type === "hover").length).toBe(5);
  });

  it("works the same for the Mini 2 profile", () => {
    const q = testPatternPlan(C);
    q.drone = "MINI_2";
    const cq = computeMission(q, flat, []);
    expect(cq.route).toHaveLength(5);
    expect(Math.abs(cq.boundary!.maxM - 12.192)).toBeLessThanOrEqual(0.05);
    expect(buildMissionFile(q, cq.route, cq.est, "t", "now", 1600).drone).toBe("MINI_2");
  });

  it("with no ground data it can't be saved as terrain follow (the old file's silent launch-relative case)", () => {
    const off = computeMission(p, null, []);
    expect(off.heights.blocked).toBe(true);
    expect(() => buildMissionFile(p, off.route, off.est, "t", "now", null)).toThrow(/Terrain follow is on/);
  });
});

function onePoint(dist: number, bearing = 0, boundaryRadius = DEFAULT_REVIEW_RADIUS_M): Plan {
  const p = defaultPlan();
  p.settings.safeStartM = null; // tested on its own in safe-start.test.ts
  p.takeoff = { ...C };
  p.settings.terrainFollow = false;
  p.settings.reviewBoundary = { center: { ...C }, radiusM: boundaryRadius };
  const it = newItem("waypoints", C, p.drone) as WaypointsItem;
  it.points = [{ ...destination(C, bearing, dist) }];
  p.items.push(it);
  return p;
}

describe("review boundary", () => {
  it("99 ft is inside, 101 ft is outside a 100 ft boundary", () => {
    const inside = computeMission(onePoint(99 * FT), null, []);
    expect(inside.boundary!.outsideLegs).toHaveLength(0);
    expect(inside.warnings.some((w) => w.level === "danger" && /review boundary/.test(w.text))).toBe(false);
    const outside = computeMission(onePoint(101 * FT), null, []);
    expect(outside.boundary!.outsideLegs.length).toBeGreaterThan(0);
    expect(outside.boundary!.spotsOutside).toEqual([0]);
    expect(outside.warnings.some((w) => w.level === "danger" && /past the 30 m \(100 ft\) review boundary/.test(w.text))).toBe(true);
    expect(outside.boundary!.maxM).toBeCloseTo(101 * FT, 2);
  });

  it("the exact limit counts as inside; 2 cm past it as outside", () => {
    expect(isInside(30.48, 30.48)).toBe(true);
    expect(isInside(30.48 + BOUNDARY_TOLERANCE_M, 30.48)).toBe(true);
    expect(isInside(30.48 + 0.02, 30.48)).toBe(false);
    const exact = computeMission(onePoint(30.48), null, []);
    expect(exact.boundary!.outsideLegs).toHaveLength(0);
    const past = computeMission(onePoint(30.50), null, []);
    expect(past.boundary!.outsideLegs.length).toBeGreaterThan(0);
  });

  it("saving and reopening (coordinates rounded to 7 decimals) doesn't flip a spot at the exact limit", () => {
    for (const bearing of [0, 37, 90, 145, 222, 313]) {
      const p = onePoint(30.48, bearing);
      const c = computeMission(p, null, []);
      const back = parseMissionFile(serializeMission(buildMissionFile(p, c.route, c.est, "t", "now", null)));
      expect(back.plan.settings.reviewBoundary).toEqual({ center: C, radiusM: 30.48 });
      const c2 = computeMission(back.plan, null, []);
      expect(c2.boundary!.outsideLegs).toHaveLength(0);
      expect(Math.abs(c2.boundary!.maxM - 30.48)).toBeLessThan(BOUNDARY_TOLERANCE_M);
      expect(c2.route[0].lat).toBe(Math.round(c.route[0].lat * 1e7) / 1e7);
    }
  });

  it("samples each leg's interior: the furthest point of an orbit arc between two inside spots is flagged", () => {
    // An orbit of 25 m radius centred 10 m east of the review centre, 4 spots at 45/135/225/315 degrees: the spots
    // and the straight chords stay within 33 m, but the circle itself reaches 35 m due east.
    const p = defaultPlan();
    p.settings.safeStartM = null; // tested on its own in safe-start.test.ts
    p.takeoff = { ...C };
    p.settings.terrainFollow = false;
    const oc = destination(C, 90, 10);
    p.settings.reviewBoundary = { center: { ...C }, radiusM: 33 };
    const orb = newItem("orbit", oc, p.drone) as OrbitItem;
    Object.assign(orb, { radiusM: 25, points: 4, startAngleDeg: 45, clockwise: true, autoGimbal: false });
    p.items.push(orb);
    const c = computeMission(p, null, []);
    // every spot is inside...
    expect(c.boundary!.spotsOutside).toEqual([]);
    for (const w of c.route) expect(distanceM(w, C)).toBeLessThan(33);
    // ...and every straight chord too, but the orbit's own circle reaches 35 m due east
    const straightOut = c.boundary!.outsideLegs.filter((l) => l.kind === "straight");
    const arcOut = c.boundary!.outsideLegs.filter((l) => l.kind === "arc");
    expect(straightOut).toHaveLength(0);
    expect(arcOut.length).toBeGreaterThan(0);
    expect(c.boundary!.maxM).toBeCloseTo(35, 0);
    expect(c.warnings.some((w) => w.level === "danger" && /orbit's circle/.test(w.text))).toBe(true);
    expect(arcOut[0].outside[0].length).toBeGreaterThanOrEqual(2); // a red stretch to draw
  });

  it("includes split spots on long legs and the flight home when the plan returns home", () => {
    const p = defaultPlan();
    p.settings.safeStartM = null; // tested on its own in safe-start.test.ts
    p.takeoff = destination(C, 270, 20);
    p.settings.terrainFollow = false;
    p.settings.reviewBoundary = { center: { ...C }, radiusM: 30 };
    const it = newItem("waypoints", C, p.drone) as WaypointsItem;
    it.points = [destination(C, 0, 20), destination(C, 90, 25)];
    p.items.push(it);
    const hover = computeMission(p, null, []);
    expect(hover.boundary!.legs.some((l) => l.toIndex === hover.route.length)).toBe(false);
    p.settings.finishAction = "returnHome";
    const home = computeMission(p, null, []);
    expect(home.boundary!.legs.some((l) => l.toIndex === home.route.length)).toBe(true);
    expect(home.boundary!.outsideLegs).toHaveLength(0);
    // a takeoff outside the circle is flagged
    p.takeoff = destination(C, 270, 40);
    expect(computeMission(p, null, []).boundary!.takeoffOutside).toBe(true);
  });

  it("refuses nonsense from a file", () => {
    expect(parseBoundary({ center: C, radiusM: 30 })).toEqual({ center: C, radiusM: 30 });
    expect(parseBoundary({ center: C, radiusM: -1 })).toBeNull();
    expect(parseBoundary({ center: { lat: 99, lon: 0 }, radiusM: 30 })).toBeNull();
    expect(parseBoundary("x")).toBeNull();
    const bad = parseMissionFile(JSON.stringify({ format: "dronesurvey-mission", version: 1, takeoff: C, settings: { reviewBoundary: { center: C, radiusM: "big" } } }));
    expect(bad.plan.settings.reviewBoundary).toBeUndefined();
  });
});
