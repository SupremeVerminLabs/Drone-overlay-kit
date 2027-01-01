import { describe, it, expect } from "vitest";
import { estimate } from "../src/core/estimate";
import { destination } from "../src/core/geo";
import type { Action, LatLon, RouteWaypoint } from "../src/core/types";

const T: LatLon = { lat: 38.9, lon: -120.84 };
function rw(p: LatLon, altM: number, index: number, actions: Action[] = [{ type: "photo" }]): RouteWaypoint {
  return { ...p, aglM: altM, altM, groundM: null, speedMps: 3, headingDeg: null, gimbalPitchDeg: -90, actions, item: 0, index };
}

describe("estimate", () => {
  const a = destination(T, 90, 80);
  const b = destination(a, 90, 40);
  const route = [rw(a, 60, 0), rw(b, 70, 1, [{ type: "photo" }, { type: "hover", seconds: 10 }])];

  it("app time: climbing on the way across per leg + 8 s per stop + hovers", () => {
    const e = estimate(route, T, "MAVIC_AIR_2", 3);
    // at the spots' planned 3 m/s: leg 1: 80 m = 26.7 s (the 60 m climb at 3 m/s fits in it). leg 2: 40 m = 13.3 s.
    expect(e.appTimeS).toBeCloseTo(80 / 3 + 40 / 3 + 8 * 2 + 10, 3);
    expect(e.flightTimeS).toBe(e.appTimeS);
    expect(e.distanceM).toBeCloseTo(120, 1);
    expect(e.photos).toBe(2);
  });

  it("continuous time: climb, legs at speed, photos, hovers, return and descent", () => {
    const e = estimate(route, T, "MAVIC_AIR_2", 4);
    const expected = 60 / 3 + 80 / 4 + Math.max(40 / 4, 10 / 3) + 2 * 2 + 10 + 120 / 4 + 70 / 3;
    expect(e.continuousTimeS).toBeCloseTo(expected, 2);
  });

  it("batteries from 70% of rated flight time", () => {
    const e = estimate(route, T, "MAVIC_AIR_2", 3);
    expect(e.batteryFraction).toBeCloseTo(e.appTimeS / (0.7 * 34 * 60), 9);
    expect(e.batteries).toBe(1);
    // 200 photo spots in place: 200 * 8 s = 1600 s > 1428 s budget on a Mavic Air 2 -> 2 batteries
    const many = Array.from({ length: 200 }, (_, i) => rw(a, 60, i));
    expect(estimate(many, a, "MAVIC_AIR_2", 3).batteries).toBe(2);
    expect(estimate(many, a, "MINI_2", 3).batteryFraction).toBeCloseTo((20 + 1600) / (0.7 * 31 * 60), 6);
  });

  it("empty route", () => {
    expect(estimate([], T, "MINI_2", 3)).toMatchObject({ distanceM: 0, flightTimeS: 0, photos: 0, batteries: 1 });
  });

  it("no takeoff: starts at the first spot", () => {
    const e = estimate(route, null, "MAVIC_AIR_2", 3);
    expect(e.appTimeS).toBeCloseTo(40 / 3 + 16 + 10, 3); // 40 m across at 3 m/s (10 m up on the way), two stops, the hover
    expect(e.distanceM).toBeCloseTo(40, 1);
  });
});
