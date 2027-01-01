// Leg times from the across and up/down parts with room to speed up and brake (core/legTiming.ts). Synthetic places only.
import { describe, expect, it } from "vitest";
import { legTimesS, legTimeS, slowLegs, verticalMps, APP_ACCEL_MPS2 as A } from "../src/core/legTiming";
import { defaultPlan, newItem } from "../src/core/missionFile";
import { destination } from "../src/core/geo";
import { computeMission } from "../src/ui/compute";
import type { DroneKind, LatLon, RouteWaypoint, WaypointsItem } from "../src/core/types";

const T: LatLon = { lat: 40, lon: -105 };
const MPH25 = 25 / 2.2369363;
const UNKNOWN = "MAVIC_9" as DroneKind;
const wp = (east: number, altM: number, speedMps: number): RouteWaypoint =>
  ({ ...destination(T, 90, east), index: 0, item: 0, altM, aglM: altM, groundM: null, speedMps, headingDeg: null, gimbalPitchDeg: -90, actions: [] });

describe("leg times", () => {
  it("speed-limited: a level leg takes its distance at speed plus one speed-up and one brake", () => {
    expect(legTimeS(100, 0, 4, "MAVIC_AIR_2")).toBeCloseTo(100 / 4 + 4 / A, 9);
    // never over the app's 5 m/s default Top speed, whatever the plan says
    expect(legTimeS(100, 0, MPH25, "MAVIC_AIR_2")).toBeCloseTo(100 / 5 + 5 / A, 9);
  });

  it("climb-limited: a steep leg takes its climb, at the drone's own rate or the app's 3 m/s, whichever is slower", () => {
    expect(legTimeS(20, 60, 5, "MAVIC_AIR_2")).toBeCloseTo(60 / 3 + 3 / A, 9);
    expect(legTimeS(20, 60, 5, "MINI_SE")).toBeCloseTo(60 / 2 + 2 / A, 9); // 2 m/s up in P mode
    expect(legTimeS(20, -60, 5, "MINI_SE")).toBeCloseTo(60 / 1.8 + 1.8 / A, 9); // 1.8 m/s down
    expect(verticalMps("MINI_SE", true, 10)).toBe(3); // over its 8 m/s P-mode top: Sport mode's 4 m/s, held to the app's 3
  });

  it("a short leg never reaches its speed", () => {
    expect(legTimeS(6, 0, 5, "MAVIC_AIR_2")).toBeCloseTo(2 * Math.sqrt(6 / A), 9); // peaks at 3 m/s halfway
    expect(legTimeS(0, 0, 5, "MAVIC_AIR_2")).toBe(0);
  });

  it("an unknown drone gets the app's 3 m/s and the slowest published climb and descent, not the Air 2's", () => {
    expect(legTimeS(90, 0, 5, UNKNOWN)).toBeCloseTo(90 / 3 + 3 / A, 9);
    expect(verticalMps(UNKNOWN, true, 12)).toBe(2);
    expect(verticalMps(UNKNOWN, false, 12)).toBe(1.8);
  });

  it("spots flown through keep their speed: a run costs one speed-up and one brake, however many spots are in it", () => {
    const r = [20, 40, 60, 80, 100].map((e) => wp(e, 0, 5));
    const sum = (stops: boolean[]) => legTimesS(r, T, "MAVIC_AIR_2", stops).reduce((a, b) => a + b, 0);
    expect(sum([false, false, false, false, true])).toBeCloseTo(100 / 5 + 5 / A, 3);
    expect(sum([true, true, true, true, true])).toBeCloseTo(5 * (20 / 5 + 5 / A), 3);
    // a steady climb along a run is one climb, not five
    const up = [10, 20, 30, 40, 50].map((e) => wp(e, e * 2, 5));
    expect(legTimesS(up, T, "MAVIC_AIR_2", [false, false, false, false, true]).reduce((a, b) => a + b, 0)).toBeCloseTo(100 / 3 + 3 / A, 3);
  });
});

describe("legs that can't hold their speed", () => {
  const all = (r: RouteWaypoint[]) => r.map(() => true);
  it("names the climb, the descent, the drone's top speed and the short leg", () => {
    const steep = [wp(50, 40, MPH25), wp(150, 110, MPH25), wp(250, 20, MPH25)];
    expect(slowLegs(steep, null, "MINI_2", all(steep)).map((l) => [l.toIndex, l.why])).toEqual([[1, "climb"], [2, "descent"]]);
    expect(slowLegs(steep, null, "MINI_2", all(steep))[0].realMps).toBeCloseTo((3 * 100) / 70, 1);
    const fast = [wp(0, 40, 15), wp(400, 40, 15)];
    expect(slowLegs(fast, null, "MINI_SE", all(fast))).toMatchObject([{ toIndex: 1, why: "speed", realMps: 13 }]);
    const short = [wp(0, 40, 10), wp(15, 40, 10)];
    expect(slowLegs(short, null, "MAVIC_AIR_2", all(short))).toMatchObject([{ toIndex: 1, why: "short" }]);
  });
  it("an easy route, a climb in place and the climb at a part's start are quiet", () => {
    const r = [wp(0, 50, 3), wp(60, 50, 3), { ...wp(0, 110, 3), added: "climb" as const }];
    expect(slowLegs(r, T, "MAVIC_AIR_2", all(r))).toEqual([]);
  });

  it("the checks say so, with the spot to jump to: 25 mph up a steep leg", () => {
    const p = defaultPlan();
    p.takeoff = { ...T };
    p.drone = "MINI_2";
    p.settings.terrainFollow = false;
    const it = newItem("waypoints", destination(T, 90, 20), p.drone) as WaypointsItem;
    it.speedMps = MPH25;
    it.points = [{ ...destination(T, 90, 20), aglM: 50 }, { ...destination(T, 90, 80), aglM: 110 }];
    p.items.push(it);
    const c = computeMission(p, null, []);
    const row = c.otherChecks.find((k) => /can't hold its set 25 mph/.test(k.warning?.text ?? ""));
    expect(row?.warning?.text).toMatch(/climbing 197 ft over 197 ft at that speed needs 25 mph up, and plans for the Mini 2 count on 6\.7 mph\. Expect about 6\.7 mph across\.$/);
    expect(row?.warning?.waypoint).toBe(c.route.length - 1);
    expect(row?.location).not.toBeNull();
    it.speedMps = 2.5;
    expect(computeMission(p, null, []).warnings.some((w) => /can't hold/.test(w.text))).toBe(false);
  });
});
