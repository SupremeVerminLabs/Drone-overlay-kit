// Fixes from the second review of planner 0.3. Synthetic centre only.
import { describe, it, expect } from "vitest";
import { buildMissionFile, defaultPlan, HeightsIncompleteError, newItem, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { checkBoundary } from "../src/core/boundary";
import { applyTestPatternSettings } from "../src/core/testPattern";
import { exportWpmlKmz } from "../src/core/wpml";
import { exportLitchiCsv } from "../src/core/litchi";
import { estimate } from "../src/core/estimate";
import { destination } from "../src/core/geo";
import { computeMission, overrideNote, sameOverrideNote } from "../src/ui/compute";
import { reviewModel } from "../src/ui/saveReview";
import { obstacleWarnings } from "../src/core/obstacles";
import type { Obstacle } from "../src/core/obstacleTypes";
import type { ElevationFn, LatLon, OrbitItem, RouteWaypoint, WaypointsItem } from "../src/core/types";

const C: LatLon = { lat: 40.0, lon: -105.0 };
const flat: ElevationFn = () => 1600;

function pathPlan() {
  const p = defaultPlan();
  p.takeoff = { ...C };
  const it = newItem("waypoints", C, p.drone) as WaypointsItem;
  it.points = [destination(C, 0, 20), destination(C, 90, 20)];
  p.items.push(it);
  return p;
}

describe("second review fixes", () => {
  it("keeps shape and path point fields this planner doesn't know when a file is opened and saved again", () => {
    const p = pathPlan();
    const c = computeMission(p, flat, []);
    const file = JSON.parse(serializeMission(buildMissionFile(p, c.route, c.est, "t", "now", 1600)));
    file.plan.items[0].futureShapeField = { keep: true };
    file.plan.items[0].points[1].futurePointField = 7;
    file.plan.items[0].__proto__ = { polluted: true };
    const opened = parseMissionFile(JSON.stringify(file));
    const again = JSON.parse(serializeMission(buildMissionFile(opened.plan, c.route, c.est, "t", "now", 1600)));
    expect(again.plan.items[0].futureShapeField).toEqual({ keep: true });
    expect(again.plan.items[0].points[1].futurePointField).toBe(7);
    expect(({} as Record<string, unknown>).polluted).toBeUndefined();
    expect(again.plan.items[0].type).toBe("waypoints"); // known fields win
  });

  it("refuses Litchi and WPML exports while terrain follow is on and a ground height is missing", async () => {
    const p = pathPlan();
    const c = computeMission(p, null, []);
    expect(p.settings.terrainFollow).toBe(true);
    expect(() => exportLitchiCsv(p, c.route)).toThrow(HeightsIncompleteError);
    await expect(exportWpmlKmz(p, c.route)).rejects.toThrow(HeightsIncompleteError);
    p.settings.terrainFollow = false;
    expect(() => exportLitchiCsv(p, computeMission(p, null, []).route)).not.toThrow();
  });

  it("refuses to save more spots than the drone app opens, and the review says why", () => {
    const p = pathPlan();
    const c = computeMission(p, flat, []);
    const many: RouteWaypoint[] = Array.from({ length: 2001 }, (_, i) => ({ ...c.route[0], index: i }));
    expect(() => buildMissionFile(p, many, estimate(many, C, p.drone, 3), "t", "now", 1600)).toThrow(/at most 2,000/);
    const m = reviewModel(p, { ...c, route: many }, null, "x", () => { throw new Error("must not build"); });
    expect(m.refused).toMatch(/2,001 spots/);
    expect(m.file).toBeNull();
  });

  it("makes a hover longer than the drone app allows a problem, not a caution", () => {
    const p = pathPlan();
    (p.items[0] as WaypointsItem).points[0].actions = [{ type: "hover", seconds: 700 }];
    const c = computeMission(p, flat, []);
    expect(c.warnings.find((w) => /hover longer than 10 minutes/.test(w.text))?.level).toBe("danger");
  });

  it("checks an orbit's arc even when plain spots were added on the chord between its circle spots", () => {
    const p = defaultPlan();
    const o = newItem("orbit", C, p.drone) as OrbitItem;
    o.radiusM = 30; o.clockwise = true;
    p.items.push(o);
    const a = destination(C, 0, 30), b = destination(C, 60, 30);
    const mid = { lat: (a.lat + b.lat) / 2, lon: (a.lon + b.lon) / 2 };
    const w = (q: LatLon, index: number, added?: "terrain"): RouteWaypoint => ({
      lat: q.lat, lon: q.lon, index, item: 0, altM: 40, aglM: 40, groundM: 1600, speedMps: 3, headingDeg: null,
      gimbalPitchDeg: -45, actions: [], ...(added ? { added } : {}),
    } as RouteWaypoint);
    // Boundary centred so both circle spots are just inside but the arc between them bulges out.
    const centre = destination(C, 210, 2);
    const r = checkBoundary([w(a, 0), w(mid, 1, "terrain"), w(b, 2)], null, p, { center: centre, radiusM: 31.2 });
    const arc = r.legs.find((l) => l.kind === "arc");
    expect(arc).toBeDefined();
    expect(arc!.fromIndex).toBe(0);
    expect(arc!.toIndex).toBe(2);
  });

  it("keeps the chosen drone when the test pattern's settings are applied", () => {
    const p = defaultPlan();
    p.drone = "MINI_2";
    applyTestPatternSettings(p, C);
    expect(p.drone).toBe("MINI_2");
  });

  it("raises a shape by the height above takeoff when its heights are measured from takeoff", () => {
    const ob: Obstacle = { id: "o1", source: "osm", kind: "tower", name: "Tower", heightM: 30, heightKnown: true, shape: { type: "point", at: C } } as unknown as Obstacle;
    const route = [{ lat: C.lat, lon: C.lon, index: 0, item: 0, altM: 20, aglM: 20, groundM: 1610, heightRef: "launch" } as unknown as RouteWaypoint];
    const conflict = { obstacleId: "o1", fromIndex: -1, toIndex: 0, legs: [[-1, 0]] as Array<[number, number]>, at: C, distanceM: 0, marginM: -15,
      droneAglM: 10, neededAglM: 35, neededAboveTakeoffM: 45, overridden: false };
    const [wt] = obstacleWarnings([conflict], [ob], route);
    expect(wt.raiseRef).toBe("takeoff");
    expect(wt.raiseToM).toBe(45);
    expect(wt.text).toMatch(/above the takeoff point/);
    const [wg] = obstacleWarnings([conflict], [ob], [{ ...route[0], heightRef: "terrain" } as RouteWaypoint]);
    expect(wg.raiseRef).toBe("ground");
    expect(wg.raiseToM).toBe(35);
  });

  it("override notes name the shape, not spot numbers, and small shifts don't ask for another look", () => {
    const p = pathPlan();
    const c = computeMission(p, flat, []);
    const note = overrideNote({ toIndex: 1, distanceM: 12.4, marginM: -3.2 }, c.route, p);
    expect(note).toBe(`${p.items[0].name}, 12 m away, -3 m`);
    expect(sameOverrideNote(note, `${p.items[0].name}, 13 m away, -2 m`)).toBe(true);
    expect(sameOverrideNote(note, `${p.items[0].name}, 18 m away, -3 m`)).toBe(false);
    expect(sameOverrideNote(note, `Other, 12 m away, -3 m`)).toBe(false);
    expect(sameOverrideNote(undefined, note)).toBe(false);
  });
});
