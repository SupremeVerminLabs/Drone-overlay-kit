import { describe, it, expect } from "vitest";
import { aimAt, aimPoints, altAboveTakeoff, pitchFor, retargetOrbitGimbals } from "../src/core/targeting";
import { applyHeights } from "../src/core/heights";
import { generateRoute, orbitGimbalDeg } from "../src/core/generate";
import { defaultPlan, newItem } from "../src/core/missionFile";
import { bearingDeg, destination } from "../src/core/geo";
import type { ElevationFn, LatLon, OrbitItem } from "../src/core/types";

// Synthetic place, not a real site.
const O: LatLon = { lat: 40.0, lon: -105.0 };

describe("pitchFor", () => {
  it("flat geometry", () => {
    expect(pitchFor(50, 50).pitchDeg).toBeCloseTo(-45, 6);
    expect(pitchFor(0, 50)).toEqual({ pitchDeg: 0, clamped: false });
  });
  it("within 1 cm horizontally is straight down", () => {
    expect(pitchFor(30, 0.005)).toEqual({ pitchDeg: -90, clamped: false });
    expect(pitchFor(30, 0)).toEqual({ pitchDeg: -90, clamped: false });
  });
  it("a target above the drone is held level and marked clamped", () => {
    expect(pitchFor(-10, 40)).toEqual({ pitchDeg: 0, clamped: true });
  });
});

describe("aimAt", () => {
  const T = destination(O, 0, 100); // target 100 m north
  it("flat ground: heading toward the target, pitch from height and distance", () => {
    const a = aimAt(O, 100, 200, { at: T, heightM: 0 }, 200);
    expect(a.headingDeg).toBeCloseTo(0, 1);
    expect(a.pitchDeg).toBeCloseTo(-45, 1);
    expect(a.approximate).toBe(false);
    expect(a.clamped).toBe(false);
  });
  it("target below on lower ground looks further down", () => {
    const a = aimAt(O, 50, 200, { at: T, heightM: 0 }, 150); // drone 250 MSL, target 150 MSL
    expect(a.pitchDeg).toBeCloseTo(-45, 1);
  });
  it("target on a hill above the drone is clamped level", () => {
    const a = aimAt(O, 30, 200, { at: T, heightM: 10 }, 260);
    expect(a.pitchDeg).toBe(0);
    expect(a.clamped).toBe(true);
  });
  it("target height lifts the aim point", () => {
    const a = aimAt(O, 60, 200, { at: T, heightM: 10 }, 210); // drone 260, target 220 → drop 40
    expect(a.pitchDeg).toBeCloseTo(-21.8, 1);
  });
  it("unknown ground falls back to heights above takeoff and says so", () => {
    const a = aimAt(O, 100, null, { at: T, heightM: 0 }, 300);
    expect(a.approximate).toBe(true);
    expect(a.pitchDeg).toBeCloseTo(-45, 1);
  });
  it("directly above (within 1 cm): -90 and no new facing", () => {
    const a = aimAt(O, 40, 100, { at: { ...O }, heightM: 0 }, 100);
    expect(a.pitchDeg).toBe(-90);
    expect(a.headingDeg).toBeNull();
  });
});

describe("aimPoints on sloped ground", () => {
  // Ground rises 1 m per 10 m going north; takeoff at the origin, 1000 m.
  const elev: ElevationFn = (p) => 1000 + ((p.lat - O.lat) * 111195) / 10;
  const T = destination(O, 0, 200); // ground 1020
  const pts = [{ id: "a", ...destination(O, 0, 100), aglM: 40 }, { id: "b", ...destination(O, 90, 100) }];
  it("uses the ground under each point with terrain follow", () => {
    const r = aimPoints(pts, null, 50, { at: T, heightM: 0 }, elev, O, true);
    // a: ground 1010, drone 1050, target 1020: drop 30 over 100 m
    expect(r[0].pitchDeg).toBeCloseTo(-16.7, 1);
    expect(r[0].headingDeg).toBeCloseTo(0, 1);
    expect(r[0].approximate).toBe(false);
    expect(r[1].headingDeg).toBeCloseTo(bearingDeg(pts[1], T), 1);
  });
  it("without terrain follow the drone holds its height above takeoff", () => {
    const r = aimPoints(pts, new Set(["a"]), 50, { at: T, heightM: 0 }, elev, O, false);
    expect(r.length).toBe(1);
    // drone 1000 + 40 = 1040, target 1020: drop 20 over 100 m
    expect(r[0].pitchDeg).toBeCloseTo(-11.3, 1);
  });
  it("altAboveTakeoff matches applyHeights", () => {
    expect(altAboveTakeoff(40, 1010, 1000, true)).toBe(50);
    expect(altAboveTakeoff(40, 1010, 1000, false)).toBe(40);
    expect(altAboveTakeoff(40, null, 1000, true)).toBe(40);
  });
});

describe("retargetOrbitGimbals", () => {
  it("flat ground gives the same tilt as orbitGimbalDeg; a hill in the middle changes it", () => {
    const p = defaultPlan();
    p.takeoff = destination(O, 180, 60);
    const orb = newItem("orbit", O, p.drone) as OrbitItem;
    orb.radiusM = 40; orb.aglM = 40; orb.targetHeightM = 0; orb.autoGimbal = true;
    p.items = [orb];
    const flat: ElevationFn = () => 500;
    const route = applyHeights(generateRoute(p), p.takeoff, flat, true);
    const r1 = retargetOrbitGimbals(route, p, flat);
    for (const w of r1.filter((x) => x.actions.length)) expect(w.gimbalPitchDeg).toBeCloseTo(orbitGimbalDeg(40, 0, 40), 1);
    // Centre on a 20 m mound: less tilt needed.
    const mound: ElevationFn = (q) => (Math.abs(q.lat - O.lat) < 1e-6 && Math.abs(q.lon - O.lon) < 1e-6 ? 520 : 500);
    const r2 = retargetOrbitGimbals(applyHeights(generateRoute(p), p.takeoff, mound, true), p, mound);
    for (const w of r2.filter((x) => x.actions.length)) expect(w.gimbalPitchDeg).toBeCloseTo(-26.57, 1);
    // No ground known: untouched.
    expect(retargetOrbitGimbals(route, p, null)).toBe(route);
  });
});
