import { describe, it, expect } from "vitest";
import { applyHeights, legClearances, profile } from "../src/core/heights";
import { destination, toLocal } from "../src/core/geo";
import type { ElevationFn, LatLon, RawWaypoint } from "../src/core/types";

const T: LatLon = { lat: 38.9, lon: -120.84 };
const wp = (p: LatLon, aglM: number): RawWaypoint => ({ ...p, aglM, speedMps: 3, headingDeg: null, gimbalPitchDeg: -90, actions: [{ type: "photo" }], item: 0 });
// Ground rises 1 m for every 10 m north of the takeoff, from 800 m at the takeoff.
const slope: ElevationFn = (p) => 800 + toLocal(T, p).y / 10;

describe("applyHeights", () => {
  const a = destination(T, 0, 50); // ground 805
  const b = destination(T, 0, 150); // ground 815

  it("terrain follow adds the ground rise from takeoff", () => {
    const r = applyHeights([wp(a, 60), wp(b, 60)], T, slope, true);
    expect(r.map((w) => w.index)).toEqual([0, 1]);
    expect(r[0].groundM).toBeCloseTo(805, 3);
    expect(r[0].altM).toBeCloseTo(65, 3);
    expect(r[1].altM).toBeCloseTo(75, 3);
  });

  it("terrain follow off keeps altM = aglM but still fills groundM", () => {
    const r = applyHeights([wp(b, 60)], T, slope, false);
    expect(r[0].altM).toBe(60);
    expect(r[0].groundM).toBeCloseTo(815, 3);
  });

  it("unknown ground or no takeoff: altM = aglM", () => {
    expect(applyHeights([wp(b, 60)], T, null, true)[0]).toMatchObject({ altM: 60, groundM: null });
    expect(applyHeights([wp(b, 60)], null, slope, true)[0].altM).toBe(60);
    expect(applyHeights([wp(b, 60)], T, () => null, true)[0]).toMatchObject({ altM: 60, groundM: null });
  });
});

describe("legClearances", () => {
  const a = destination(T, 0, 50);
  const b = destination(T, 0, 250);
  const flat: ElevationFn = () => 800;
  // An 80 m tall ridge 150 m north of the takeoff, 20 m wide.
  const ridge: ElevationFn = (p) => { const y = toLocal(T, p).y; return Math.abs(y - 150) < 10 ? 880 : 800; };

  it("flat ground: clearance is the flown height", () => {
    const route = applyHeights([wp(a, 60), wp(b, 60)], T, flat, true);
    const c = legClearances(route, T, flat);
    expect(c).toHaveLength(2);
    expect(c[0]).toMatchObject({ leg: 0, fromIndex: -1, toIndex: 0 });
    expect(c[0].minClearanceM).toBeGreaterThan(0); // takeoff spot itself skipped
    expect(c[1]).toMatchObject({ leg: 1, fromIndex: 0, toIndex: 1 });
    expect(c[1].minClearanceM).toBeCloseTo(60, 6);
  });

  it("finds a ridge between two waypoints", () => {
    const route = applyHeights([wp(a, 60), wp(b, 60)], T, ridge, true);
    const c = legClearances(route, T, ridge, 5);
    expect(c[1].minClearanceM).toBeCloseTo(-20, 6);
    expect(Math.abs(toLocal(T, c[1].at).y - 150)).toBeLessThan(10);
  });

  it("is null when the ground is unknown", () => {
    const route = applyHeights([wp(a, 60), wp(b, 60)], T, null, true);
    expect(legClearances(route, T, null).every((c) => c.minClearanceM === null)).toBe(true);
    expect(legClearances(route, null, flat).every((c) => c.minClearanceM === null)).toBe(true);
    expect(legClearances(route, null, flat)).toHaveLength(1);
  });
});

describe("profile", () => {
  it("samples the whole route with growing distance", () => {
    const a = destination(T, 0, 50);
    const b = destination(T, 0, 150);
    const route = applyHeights([wp(a, 60), wp(b, 60)], T, slope, true);
    const s = profile(route, T, slope, 10);
    expect(s[0]).toMatchObject({ distM: 0, droneM: 800 });
    expect(s[0].groundM).toBeCloseTo(800, 6);
    expect(s[s.length - 1].distM).toBeCloseTo(150, 0);
    expect(s[s.length - 1].droneM).toBeCloseTo(875, 3); // 815 ground + 60
    for (let i = 1; i < s.length; i++) expect(s[i].distM).toBeGreaterThan(s[i - 1].distM);
    expect(s.length).toBe(1 + 5 + 10);
  });

  it("without ground data heights are above takeoff", () => {
    const route = applyHeights([wp(destination(T, 0, 50), 60)], T, null, true);
    const s = profile(route, T, null, 10);
    expect(s[s.length - 1]).toMatchObject({ groundM: null, droneM: 60 });
    expect(profile([], null, null, 10)).toEqual([]);
  });
});
