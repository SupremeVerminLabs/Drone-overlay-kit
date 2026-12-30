import { describe, it, expect } from "vitest";
import {
  applyPowerLinePlans, crossingHeights, crossingReadouts, effectiveObstacles, findCrossings, lidarTreatedMeasured, parsePowerLinePlans, powerLinesForFile, underAllowed,
  type PowerLineOptions, type PowerLinePlan,
} from "../src/core/powerLines";
import { checkObstacles, DEFAULT_OBSTACLE_OPTIONS } from "../src/core/obstacles";
import { destination, distanceM, toLocal } from "../src/core/geo";
import type { ElevationFn, LatLon, RouteWaypoint } from "../src/core/types";
import type { Obstacle } from "../src/core/obstacleTypes";

const T: LatLon = { lat: 38.9, lon: -120.84 };
const flat: ElevationFn = () => 800;
// Ground rises 1 m for every 10 m east of the takeoff.
const eastSlope: ElevationFn = (p) => 800 + toLocal(T, p).x / 10;
const at = (north: number, east = 0) => destination(destination(T, 0, north), 90, east);
const opts: PowerLineOptions = { bufferM: 30, clearanceM: 15, underMarginM: 5, underFloorM: 5 };

function route(spots: Array<{ p: LatLon; alt: number; actions?: RouteWaypoint["actions"] }>): RouteWaypoint[] {
  return spots.map((s, index) => ({
    ...s.p, aglM: s.alt, speedMps: 3, headingDeg: null, gimbalPitchDeg: -90, actions: s.actions ?? [], item: 0, index, altM: s.alt, groundM: 800,
  }));
}

/** An east-west power line 150 m north of the takeoff (corners every 300 m). */
const line = (id = "osm:way/1", north = 150, heightM = 25, heightKnown = false): Obstacle => ({
  id, source: "osm", kind: "powerline", name: "Power line", heightM, heightKnown,
  geometry: { type: "line", pts: [at(north, -300), at(north, 0), at(north, 300)] },
});
const tower = (p: LatLon, heightM: number): Obstacle => ({ id: "osm:node/9", source: "osm", kind: "tower", name: "Power line tower", heightM, heightKnown: true, geometry: { type: "point", p } });

const straightNorth = () => route([{ p: at(300, 10), alt: 20, actions: [{ type: "photo" }] }]);

describe("findCrossings", () => {
  it("finds the takeoff leg crossing a line square on", () => {
    const cs = findCrossings(straightNorth(), T, [line()]);
    expect(cs).toHaveLength(1);
    expect(cs[0].fromIndex).toBe(-1);
    expect(cs[0].toIndex).toBe(0);
    expect(cs[0].t).toBeCloseTo(0.5, 2);
    expect(cs[0].angleDeg).toBeGreaterThan(85);
  });
  it("ignores towers and buildings, and legs that don't reach the line", () => {
    const r = route([{ p: at(100), alt: 20 }]);
    expect(findCrossings(r, T, [line(), tower(at(150), 30)])).toHaveLength(0);
  });
  it("counts a path through a shared corner point once", () => {
    const r = route([{ p: at(300, 0), alt: 20 }]);
    expect(findCrossings(r, T, [line()])).toHaveLength(1);
  });
});

describe("crossingHeights", () => {
  const c0 = () => findCrossings(straightNorth(), T, [line()])[0];
  it("uses the line's default when untagged, and never knows the lowest wire without a measurement", () => {
    const h = crossingHeights(line(), c0(), [line()], flat);
    expect(h.topAglM).toBe(25);
    expect(h.topSource).toBe("osm-default");
    expect(h.topKnown).toBe(false);
    expect(h.bottomAglM).toBeNull();
    expect(h.bottomMslM).toBeNull();
    expect(h.topMslM).toBe(825);
  });
  it("a taller tower at a corner next to the crossing raises the top", () => {
    const obs = [line(), tower(at(150, 2), 32)];
    const h = crossingHeights(obs[0], c0(), obs, flat);
    expect(h.topAglM).toBe(32);
    expect(h.topSource).toBe("tower");
    expect(h.topKnown).toBe(true);
  });
  it("lidar with gaps near the crossing can raise the top but never makes it known", () => {
    const holes = (p: LatLon) => (toLocal(T, p).x > 0 ? null : 28);
    const h = crossingHeights(line(), c0(), [line()], flat, undefined, holes);
    expect(h.topAglM).toBe(28);
    expect(h.topKnown).toBe(false);
    expect(crossingHeights(line(), c0(), [line()], flat, undefined, () => 28).topKnown).toBe(true);
  });
  it("lidar near the crossing raises the top", () => {
    const h = crossingHeights(line(), c0(), [line()], flat, undefined, () => 28);
    expect(h.topAglM).toBe(28);
    expect(h.topSource).toBe("lidar");
  });
  it("the pilot's measurements replace the data and give the lowest wire", () => {
    const h = crossingHeights(line(), c0(), [line()], flat, { mode: "under", topAglM: 18, bottomAglM: 11 });
    expect(h.topAglM).toBe(18);
    expect(h.topSource).toBe("manual");
    expect(h.dataTopAglM).toBe(25);
    expect(h.bottomMslM).toBe(811);
  });
  it("the top above sea level uses the highest ground at the crossing and its corners", () => {
    const h = crossingHeights(line(), c0(), [line()], eastSlope);
    // Corners at 0 m and 300 m east: the higher one is 830 m.
    expect(h.topMslM!).toBeCloseTo(855, 0);
  });
  it("unknown ground leaves the heights above sea level unknown", () => {
    const h = crossingHeights(line(), c0(), [line()], () => null, { mode: "under", bottomAglM: 10 });
    expect(h.topMslM).toBeNull();
    expect(h.bottomMslM).toBeNull();
  });
});

const plans = (p: Record<string, PowerLinePlan>) => p;

describe("applyPowerLinePlans", () => {
  it("over: two plain spots either side at the top + clearance, the photo spot unchanged", () => {
    const r = applyPowerLinePlans(straightNorth(), T, flat, 800, [line()], plans({ "osm:way/1": { mode: "over" } }), opts);
    expect(r.failures).toHaveLength(0);
    expect(r.added).toBe(2);
    expect(r.route).toHaveLength(3);
    expect(r.route[0].added).toBe("powerline");
    expect(r.route[0].altM).toBeCloseTo(40, 5);
    expect(r.route[1].altM).toBeCloseTo(40, 5);
    expect(r.route[0].actions).toHaveLength(0);
    expect(r.route[2].altM).toBe(20);
    expect(r.route[2].actions).toHaveLength(1);
    expect(r.route.map((w) => w.index)).toEqual([0, 1, 2]);
    // The ends are the buffer + 2 m from the line.
    expect(distanceM(r.route[0], at(150, 5))).toBeGreaterThan(31);
    const ro = crossingReadouts(r.route, T, flat, 800, [line()], { "osm:way/1": { mode: "over" } }, opts);
    expect(ro).toHaveLength(1);
    expect(ro[0].clearanceM!).toBeCloseTo(15, 5);
    expect(ro[0].ok).toBe(true);
    expect(checkObstacles(r.route, T, flat, 800, [line()], DEFAULT_OBSTACLE_OPTIONS)).toHaveLength(0);
  });

  it("over: a route already high enough gets its ends but no lower height", () => {
    const high = route([{ p: at(300, 10), alt: 60 }]);
    const r = applyPowerLinePlans(high, T, flat, 800, [line()], plans({ "osm:way/1": { mode: "over" } }), opts);
    expect(r.route.every((w) => w.altM >= 60 - 1e-9)).toBe(true);
  });

  it("under: needs the measured lowest wire", () => {
    const r = applyPowerLinePlans(straightNorth(), T, flat, 800, [line()], plans({ "osm:way/1": { mode: "under" } }), opts);
    expect(r.added).toBe(0);
    expect(r.failures[0].reason).toMatch(/lowest wire/);
  });

  it("under: flies at the lowest wire less the margin, and the route check agrees", () => {
    const p = plans({ "osm:way/1": { mode: "under", bottomAglM: 14 } });
    const r = applyPowerLinePlans(straightNorth(), T, flat, 800, [line()], p, opts);
    expect(r.failures).toHaveLength(0);
    expect(r.route[0].altM).toBeCloseTo(9, 5);
    expect(r.route[1].altM).toBeCloseTo(9, 5);
    const ro = crossingReadouts(r.route, T, flat, 800, [line()], p, opts);
    expect(ro[0].clearanceM!).toBeCloseTo(5, 5);
    expect(ro[0].droneAglM!).toBeCloseTo(9, 5);
    expect(ro[0].ok).toBe(true);
    const underLines = { "osm:way/1": { bottomAglM: 14, marginM: 5 } };
    expect(checkObstacles(r.route, T, flat, 800, [line()], { ...DEFAULT_OBSTACLE_OPTIONS, underLines })).toHaveLength(0);
    // Without the plan the same route is a conflict (under the line's top).
    expect(checkObstacles(r.route, T, flat, 800, [line()], DEFAULT_OBSTACLE_OPTIONS)).toHaveLength(1);
  });

  it("under: no room between the floor and the ceiling is refused with the numbers", () => {
    const r = applyPowerLinePlans(straightNorth(), T, flat, 800, [line()], plans({ "osm:way/1": { mode: "under", bottomAglM: 8 } }), opts);
    expect(r.added).toBe(0);
    expect(r.failures[0].reason).toMatch(/isn't room/);
  });

  it("under: unknown ground anywhere along the stretch blocks the plan", () => {
    const holey: ElevationFn = (p) => (toLocal(T, p).y > 170 && toLocal(T, p).y < 175 ? null : 800);
    const r = applyPowerLinePlans(straightNorth(), T, holey, 800, [line()], plans({ "osm:way/1": { mode: "under", bottomAglM: 14 } }), opts);
    expect(r.added).toBe(0);
    expect(r.failures[0].reason).toMatch(/isn't known/);
  });

  it("over: unknown ground anywhere along the stretch blocks the plan (the 400 ft check can't be made)", () => {
    const holey: ElevationFn = (p) => (toLocal(T, p).y > 170 && toLocal(T, p).y < 175 ? null : 800);
    const r = applyPowerLinePlans(straightNorth(), T, holey, 800, [line()], plans({ "osm:way/1": { mode: "over" } }), opts);
    expect(r.added).toBe(0);
    expect(r.failures[0].reason).toMatch(/400 ft legal limit can't be checked/);
  });

  it("refuses a crossing at a shallow angle", () => {
    // A leg nearly along the line: from 140 m north, 200 m west to 160 m north, 200 m east (about 6°).
    const r0 = route([{ p: at(140, -200), alt: 20 }, { p: at(160, 200), alt: 20 }]);
    const r = applyPowerLinePlans(r0, null, flat, 800, [line()], plans({ "osm:way/1": { mode: "over" } }), opts);
    expect(r.added).toBe(0);
    expect(r.failures[0].reason).toMatch(/almost along it/);
  });

  it("refuses when the takeoff is too close to the line", () => {
    const r0 = route([{ p: at(200, 10), alt: 20 }]);
    const near = line("osm:way/1", 20);
    const r = applyPowerLinePlans(r0, T, flat, 800, [near], plans({ "osm:way/1": { mode: "over" } }), opts);
    expect(r.failures[0].reason).toMatch(/too close/);
  });

  it("merges two lines close together into one stretch", () => {
    const a = line("osm:way/1", 150), b = line("osm:way/2", 170, 30);
    const r = applyPowerLinePlans(straightNorth(), T, flat, 800, [a, b], plans({ "osm:way/1": { mode: "over" }, "osm:way/2": { mode: "over" } }), opts);
    expect(r.failures).toHaveLength(0);
    expect(r.added).toBe(2);
    expect(r.route[0].altM).toBeCloseTo(45, 5);
    expect(r.route[1].altM).toBeCloseTo(45, 5);
  });

  it("refuses over one and under the other on the same stretch", () => {
    const a = line("osm:way/1", 150), b = line("osm:way/2", 170);
    const r = applyPowerLinePlans(straightNorth(), T, flat, 800, [a, b], plans({ "osm:way/1": { mode: "over" }, "osm:way/2": { mode: "under", bottomAglM: 14 } }), opts);
    expect(r.added).toBe(0);
    expect(r.failures).toHaveLength(2);
  });

  it("over a line taller than the drone app allows is refused", () => {
    const r = applyPowerLinePlans(straightNorth(), T, flat, 800, [line("osm:way/1", 150, 110)], plans({ "osm:way/1": { mode: "over" } }), opts);
    expect(r.failures[0].reason).toMatch(/400 ft/);
  });

  it("does nothing without plans or without ground at the takeoff", () => {
    expect(applyPowerLinePlans(straightNorth(), T, flat, 800, [line()], undefined, opts).added).toBe(0);
    const r = applyPowerLinePlans(straightNorth(), T, flat, null, [line()], plans({ "osm:way/1": { mode: "over" } }), opts);
    expect(r.added).toBe(0);
    expect(r.failures).toHaveLength(1);
  });

  it("a spot inside the stretch gets the stretch's height", () => {
    const r0 = route([{ p: at(140, 5), alt: 20 }, { p: at(300, 10), alt: 20 }]);
    const r = applyPowerLinePlans(r0, T, flat, 800, [line()], plans({ "osm:way/1": { mode: "over" } }), opts);
    expect(r.failures).toHaveLength(0);
    const inside = r.route.find((w) => distanceM(w, at(140, 5)) < 1)!;
    expect(inside.altM).toBeCloseTo(40, 5);
    expect(inside.aglM).toBeCloseTo(40, 5);
  });
});

describe("readouts, checks and the file", () => {
  it("warn: shows the clearance as it is and is not ok when too low", () => {
    const ro = crossingReadouts(straightNorth(), T, flat, 800, [line()], undefined, opts);
    expect(ro[0].plan).toBe("warn");
    expect(ro[0].clearanceM!).toBeCloseTo(-5, 5);
    expect(ro[0].ok).toBe(false);
  });

  it("unknown takeoff ground is never ok", () => {
    const ro = crossingReadouts(straightNorth(), T, flat, null, [line()], { "osm:way/1": { mode: "over" } }, opts);
    expect(ro[0].ok).toBe(false);
    expect(ro[0].clearanceM).toBeNull();
  });

  it("a planned-under line with unknown ground under it stays a conflict", () => {
    const r0 = route([{ p: at(300, 10), alt: 9 }]);
    const noGround: ElevationFn = (p) => (Math.abs(toLocal(T, p).y - 150) < 3 ? null : 800);
    const cs = checkObstacles(r0, T, noGround, 800, [line()], { ...DEFAULT_OBSTACLE_OPTIONS, underLines: { "osm:way/1": { bottomAglM: 14, marginM: 5 } } });
    expect(cs).toHaveLength(1);
    expect(cs[0].plannedUnder).toBe(true);
  });

  it("a measured top is what the route check uses for that line", () => {
    const p = { "osm:way/1": { mode: "warn" as const, topAglM: 10 } };
    const ro = crossingReadouts(straightNorth(), T, flat, 800, [line()], p, opts);
    const eff = effectiveObstacles([line()], ro);
    expect(eff[0].heightM).toBe(10);
    expect(eff[0].heightKnown).toBe(true);
  });

  it("writes one file entry per line with its crossings", () => {
    const p = { "osm:way/1": { mode: "under" as const, bottomAglM: 14 } };
    const r = applyPowerLinePlans(straightNorth(), T, flat, 800, [line()], p, opts);
    const ro = crossingReadouts(r.route, T, flat, 800, [line()], p, opts);
    const f = powerLinesForFile(ro, [line()]);
    expect(f).toHaveLength(1);
    expect(f[0].id).toBe("osm:way/1");
    expect(f[0].bottomAglM).toBe(14);
    expect(f[0].bottomSource).toBe("manual");
    expect(f[0].topSource).toBe("osm-default");
    expect(f[0].pts.length).toBeGreaterThanOrEqual(2);
    expect(f[0].crossings[0]).toMatchObject({ plan: "under", ok: true, bottomMslM: 814 });
  });

  it("reads plans from a file, dropping damaged entries", () => {
    const p = parsePowerLinePlans({ a: { mode: "over" }, b: { mode: "sideways" }, c: { mode: "under", bottomAglM: -3, topAglM: 20 }, d: 5 });
    expect(p).toEqual({ a: { mode: "over" }, c: { mode: "under", topAglM: 20 } });
    expect(parsePowerLinePlans(null)).toBeUndefined();
  });
});

import { computeMission } from "../src/ui/compute";
import { defaultPlan, newItem } from "../src/core/missionFile";
import type { WaypointsItem } from "../src/core/types";

describe("computeMission with power line plans", () => {
  function plan(mode?: PowerLinePlan) {
    const p = defaultPlan();
    p.settings.safeStartM = null;
    p.takeoff = { ...T };
    const it = newItem("waypoints", T, p.drone) as WaypointsItem;
    it.aglM = 20;
    it.points = [at(300, 10)];
    p.items.push(it);
    if (mode) p.settings.powerLinePlans = { "osm:way/1": mode };
    return p;
  }
  it("no plan: the crossing is a danger warning and shows on the readout as not ok", () => {
    const c = computeMission(plan(), flat, [], [], [line()]);
    expect(c.conflicts).toHaveLength(1);
    expect(c.powerLines).toHaveLength(1);
    expect(c.powerLines![0].ok).toBe(false);
    expect(c.powerLineFile).toHaveLength(1);
  });
  it("over: no conflict, the plain spots are added and an info line gives the clearance", () => {
    const c = computeMission(plan({ mode: "over" }), flat, [], [], [line()]);
    expect(c.conflicts).toHaveLength(0);
    expect(c.powerLineSpots).toBe(2);
    expect(c.warnings.some((w) => w.level === "info" && /Crosses over the power line 49 ft/.test(w.text))).toBe(true);
  });
  it("under with a measured lowest wire: no conflict; without one: a danger saying why", () => {
    const ok = computeMission(plan({ mode: "under", bottomAglM: 14 }), flat, [], [], [line()]);
    expect(ok.conflicts).toHaveLength(0);
    expect(ok.warnings.some((w) => /Crosses under the power line/.test(w.text))).toBe(true);
    const bad = computeMission(plan({ mode: "under" }), flat, [], [], [line()]);
    expect(bad.warnings.some((w) => w.level === "danger" && /lowest wire/.test(w.text))).toBe(true);
    expect(bad.conflicts).toHaveLength(1);
  });
  it("a measured top lower than the data gets a caution", () => {
    const c = computeMission(plan({ mode: "over", topAglM: 10 }), flat, [], [], [line()]);
    expect(c.warnings.some((w) => w.level === "caution" && /lower than the 82 ft/.test(w.text))).toBe(true);
    expect(c.conflicts).toHaveLength(0);
  });
});

describe("keep-out bubble on crossings", () => {
  it("puts the spots just outside a wide bubble and writes the bubble to the file", () => {
    const big: Obstacle = { ...line(), voltageKv: 500, name: "Power line (500 kV)" };
    const r = applyPowerLinePlans(straightNorth(), T, flat, 800, [big], { "osm:way/1": { mode: "over" } }, opts);
    const added = r.route.filter((w) => w.added === "powerline");
    expect(added).toHaveLength(2);
    // 42 m bubble + 2 m, either side of the line at 150 m north
    for (const w of added) expect(Math.abs(toLocal(T, w).y - 150)).toBeCloseTo(44, 0);
    const ro = crossingReadouts(r.route, T, flat, 800, [big], { "osm:way/1": { mode: "over" } }, opts);
    expect(ro[0].bubble).toMatchObject({ halfWidthM: 42, bottomIsGround: true, topMslM: 800 + 25 + 15 });
    const f = powerLinesForFile(ro, [big]);
    expect(f[0]).toMatchObject({ bubbleHalfWidthM: 42, voltageKv: 500 });
    expect(f[0].crossings[0]).toMatchObject({ bubbleTopMslM: 840, bubbleBottomMslM: 800 });
    expect(f[0].crossings[0].lidarWire).toBeUndefined();
  });
  it("adds a lidar wire hint to the readout and file only when one was found", () => {
    const hint = { lowestAglM: 11.2, highestAglM: 19.8, points: 40, source: "USGS 3DEP lidar point cloud, CA_X", year: 2018 };
    const ro = crossingReadouts(straightNorth(), T, flat, 800, [line()], undefined, { ...opts, wireHint: () => hint });
    expect(ro[0].lidarWire).toEqual(hint);
    expect(powerLinesForFile(ro, [line()])[0].crossings[0].lidarWire).toMatchObject({ lowestAglM: 11.2, year: 2018 });
    // a hint never changes the plan, the heights or what counts as ok
    expect(ro[0].heights.bottomAglM).toBeNull();
  });
  it("the route check holds a 500 kV line's whole bubble, not just the buffer", () => {
    const big: Obstacle = { ...line(), voltageKv: 500 };
    // a leg running east-west 36 m south of the line, low
    const r = route([{ p: at(114, -100), alt: 20 }, { p: at(114, 100), alt: 20 }]);
    const base = { ...DEFAULT_OBSTACLE_OPTIONS, overrides: [] };
    expect(checkObstacles(r, null, flat, 800, [big], base)).toHaveLength(0);
    expect(checkObstacles(r, null, flat, 800, [big], { ...base, bufferFor: () => 42 })).toHaveLength(1);
    // never narrower than the global buffer
    expect(checkObstacles(r, null, flat, 800, [big], { ...base, horizontalBufferM: 40, bufferFor: () => 5 })).toHaveLength(1);
  });
});

describe("flying under: measured, or a deliberate bypass", () => {
  function plan(mode?: PowerLinePlan) {
    const p = defaultPlan();
    p.settings.safeStartM = null;
    p.takeoff = { ...T };
    const it = newItem("waypoints", T, p.drone) as WaypointsItem;
    it.aglM = 20;
    it.points = [at(300, 10)];
    p.items.push(it);
    if (mode) p.settings.powerLinePlans = { "osm:way/1": mode };
    return p;
  }
  it("an estimate without a bypass is refused and the route check stays strict", () => {
    const p = plans({ "osm:way/1": { mode: "under", bottomAglM: 14, bottomSource: "estimate" } });
    const r = applyPowerLinePlans(straightNorth(), T, flat, 800, [line()], p, opts);
    expect(r.failures).toHaveLength(1);
    expect(r.failures[0].reason).toMatch(/needs a measured lowest wire/);
    expect(r.added).toBe(0);
    const c = computeMission(plan({ mode: "under", bottomAglM: 14, bottomSource: "estimate" }), flat, [], [], [line()]);
    expect(c.conflicts).toHaveLength(1);
    expect(c.powerLines![0].ok).toBe(false);
    expect(c.powerLines![0].bypass).toBe(false);
    expect(c.powerLines![0].heights.bottomSource).toBe("estimate");
  });
  it("an estimate with a bypass plans like a measurement, is marked, and gets a caution", () => {
    const mode: PowerLinePlan = { mode: "under", bottomAglM: 14, bottomSource: "estimate", bypass: { confirmedAt: "2026-12-29T20:00:00.000Z" } };
    const c = computeMission(plan(mode), flat, [], [], [line()]);
    expect(c.conflicts).toHaveLength(0);
    const r = c.powerLines![0];
    expect(r.ok).toBe(true);
    expect(r.bypass).toBe(true);
    expect(r.underFromIndex).not.toBeNull();
    expect(r.underToIndex! - r.underFromIndex!).toBeGreaterThanOrEqual(1);
    expect(c.route[r.underFromIndex!].altM).toBeCloseTo(9, 5);
    expect(c.route[r.underToIndex!].altM).toBeCloseTo(9, 5);
    expect(c.warnings.some((w) => w.level === "caution" && /on an estimated wire height \(bypass you confirmed\)/.test(w.text))).toBe(true);
    const f = c.powerLineFile![0];
    expect(f.bottomSource).toBe("estimate");
    expect(f.crossings[0]).toMatchObject({ plan: "under", bypass: true, underFromIndex: r.underFromIndex, underToIndex: r.underToIndex });
  });
  it("only a measured lowest wire needs no bypass", () => {
    const m = computeMission(plan({ mode: "under", bottomAglM: 14, bottomSource: "manual" }), flat, [], [], [line()]);
    expect(m.powerLines![0].ok).toBe(true);
    expect(m.powerLines![0].bypass).toBe(false);
    expect(m.powerLineFile![0].crossings[0].bypass).toBeUndefined();
    expect(m.warnings.some((w) => /below your measured lowest wire/.test(w.text))).toBe(true);
    expect(underAllowed({ mode: "under", bottomAglM: 14, bottomSource: "manual" })).toBe(true);
    expect(underAllowed({ mode: "under", bottomAglM: 14 })).toBe(true);
  });
  it("a lidar lowest wire is an estimate: refused without a bypass, the bubble stays on the ground", () => {
    const lidar: PowerLinePlan = { mode: "under", bottomAglM: 14, bottomSource: "lidar", lidarSurvey: "USGS 3DEP lidar point cloud, CA_X_2018", lidarYear: 2018 };
    expect(underAllowed(lidar)).toBe(false);
    const r = applyPowerLinePlans(straightNorth(), T, flat, 800, [line()], plans({ "osm:way/1": lidar }), opts);
    expect(r.failures).toHaveLength(1);
    expect(r.failures[0].reason).toMatch(/needs a measured lowest wire.*from lidar wire points/);
    expect(r.added).toBe(0);
    const c = computeMission(plan(lidar), flat, [], [], [line()]);
    expect(c.conflicts).toHaveLength(1);
    expect(c.powerLines![0]).toMatchObject({ ok: false, bypass: false });
    expect(c.powerLines![0].bubble.bottomIsGround).toBe(true);
  });
  it("a lidar lowest wire with a bypass plans under, is marked, and old lidar gets a caution", () => {
    const lidar: PowerLinePlan = { mode: "under", bottomAglM: 14, bottomSource: "lidar", lidarSurvey: "USGS 3DEP lidar point cloud, CA_X_2018", lidarYear: 2018, bypass: { confirmedAt: "2026-12-29T20:00:00.000Z" } };
    const l = computeMission(plan(lidar), flat, [], [], [line()]);
    expect(l.conflicts).toHaveLength(0);
    expect(l.powerLines![0]).toMatchObject({ ok: true, bypass: true });
    expect(l.powerLines![0].bubble.bottomIsGround).toBe(false);
    expect(l.powerLineFile![0]).toMatchObject({ bottomSource: "lidar", lidarSurvey: "USGS 3DEP lidar point cloud, CA_X_2018", lidarYear: 2018 });
    expect(l.powerLineFile![0].crossings[0].bypass).toBe(true);
    expect(l.warnings.some((w) => /below the lidar estimate of the lowest wire \(bypassed\)/.test(w.text))).toBe(true);
    expect(l.warnings.some((w) => w.level === "caution" && /bypass you confirmed/.test(w.text))).toBe(true);
    expect(l.warnings.some((w) => w.level === "caution" && /comes from lidar flown in 2018/.test(w.text))).toBe(true);
  });
  it("lidar treated as measured (mission default or the line's own choice) plans under with no bypass; a typed estimate still needs one", () => {
    const lidar: PowerLinePlan = { mode: "under", bottomAglM: 14, bottomSource: "lidar", lidarSurvey: "USGS 3DEP lidar point cloud, CA_X_2018", lidarYear: 2018, lidarPoints: 40 };
    // Off by default: refused.
    expect(underAllowed(lidar)).toBe(false);
    expect(underAllowed(lidar, false)).toBe(false);
    // The mission default on, or the line's own choice on: allowed. The line's own "off" wins over the default.
    expect(underAllowed(lidar, true)).toBe(true);
    expect(underAllowed({ ...lidar, lidarMeasured: true })).toBe(true);
    expect(underAllowed({ ...lidar, lidarMeasured: false }, true)).toBe(false);
    // Never for a typed estimate, even with the flag set; the pilot's measurement never needs it.
    const est: PowerLinePlan = { mode: "under", bottomAglM: 14, bottomSource: "estimate", lidarMeasured: true };
    expect(underAllowed(est, true)).toBe(false);
    expect(lidarTreatedMeasured(est, true)).toBe(false);
    expect(lidarTreatedMeasured({ mode: "under", bottomAglM: 14, bottomSource: "manual" }, true)).toBe(false);
    const on = { ...opts, lidarMeasured: true };
    expect(applyPowerLinePlans(straightNorth(), T, flat, 800, [line()], plans({ "osm:way/1": lidar }), on).failures).toHaveLength(0);
    const refused = applyPowerLinePlans(straightNorth(), T, flat, 800, [line()], plans({ "osm:way/1": est }), on);
    expect(refused.failures).toHaveLength(1);
    expect(refused.failures[0].reason).toMatch(/needs a measured lowest wire/);
    expect(applyPowerLinePlans(straightNorth(), T, flat, 800, [line()], plans({ "osm:way/1": { ...lidar, lidarMeasured: false } }), on).failures).toHaveLength(1);
    expect(applyPowerLinePlans(straightNorth(), T, flat, 800, [line()], plans({ "osm:way/1": { ...lidar, lidarMeasured: true } }), opts).failures).toHaveLength(0);
  });
  it("lidar treated as measured still reads as lidar in the warnings and the file, with its survey, year and points", () => {
    const lidar: PowerLinePlan = { mode: "under", bottomAglM: 14, bottomSource: "lidar", lidarSurvey: "USGS 3DEP lidar point cloud, CA_X_2018", lidarYear: 2018, lidarPoints: 40 };
    const p = plan(lidar);
    p.settings.powerLineLidarMeasured = true;
    const c = computeMission(p, flat, [], [], [line()]);
    expect(c.conflicts).toHaveLength(0);
    const r = c.powerLines![0];
    expect(r).toMatchObject({ ok: true, bypass: false, lidarMeasured: true, lidarPoints: 40, lidarYear: 2018 });
    expect(r.bubble.bottomIsGround).toBe(false);
    expect(c.warnings.some((w) => /below the lidar lowest wire \(treated as measured, 40 points, 2018\)/.test(w.text))).toBe(true);
    expect(c.warnings.some((w) => w.level === "caution" && /lidar wire points you chose to treat as measured .*not from your own measurement/.test(w.text))).toBe(true);
    // The old-lidar caution stays; no bypass wording; never called the pilot's measurement.
    expect(c.warnings.some((w) => w.level === "caution" && /comes from lidar flown in 2018/.test(w.text))).toBe(true);
    expect(c.warnings.some((w) => /bypass/.test(w.text))).toBe(false);
    expect(c.warnings.some((w) => /your measured lowest wire/.test(w.text))).toBe(false);
    // Plenty of points: no few-points caution.
    expect(c.warnings.some((w) => /only \d+ wire point/.test(w.text))).toBe(false);
    const f = c.powerLineFile![0];
    expect(f).toMatchObject({ bottomSource: "lidar", lidarMeasured: true, lidarPoints: 40, lidarYear: 2018 });
    expect(f.crossings[0]).toMatchObject({ plan: "under", lidarMeasured: true });
    expect(f.crossings[0].bypass).toBeUndefined();
    // Few points: a caution, never a block.
    const few = plan({ ...lidar, lidarPoints: 3, lidarMeasured: true });
    const cf = computeMission(few, flat, [], [], [line()]);
    expect(cf.powerLines![0].ok).toBe(true);
    expect(cf.warnings.some((w) => w.level === "caution" && /stands on only 3 wire points/.test(w.text))).toBe(true);
    // No point count on the plan: the hint's count is used; none at all gets its own caution.
    const none = computeMission(plan({ ...lidar, lidarPoints: undefined, lidarMeasured: true }), flat, [], [], [line()]);
    expect(none.powerLines![0].lidarPoints).toBeNull();
    expect(none.warnings.some((w) => w.level === "caution" && /number of lidar wire points .* isn't known/.test(w.text))).toBe(true);
    const hint = { lowestAglM: 14, highestAglM: 20, points: 12, source: "S", year: 2018 };
    const ro = crossingReadouts(straightNorth(), T, flat, 800, [line()], plans({ "osm:way/1": { ...lidar, lidarPoints: undefined } }), { ...opts, lidarMeasured: true, wireHint: () => hint });
    expect(ro[0].lidarPoints).toBe(12);
    // Setting off: not treated as measured, so the same plan is refused and the file carries no flag.
    const off = computeMission(plan(lidar), flat, [], [], [line()]);
    expect(off.powerLines![0]).toMatchObject({ ok: false, lidarMeasured: false });
    expect(off.powerLineFile![0].lidarMeasured).toBeUndefined();
    expect(off.powerLineFile![0].crossings[0].lidarMeasured).toBeUndefined();
  });
  it("an opened file never brings a line's lidar choice; the planner's own autosave keeps it, and the point count is kept", () => {
    const raw = { lid: { mode: "under", bottomAglM: 12, bottomSource: "lidar", lidarPoints: 25, lidarMeasured: true }, est: { mode: "under", bottomAglM: 12, bottomSource: "estimate", lidarMeasured: true } };
    expect(parsePowerLinePlans(raw)!.lid).toEqual({ mode: "under", bottomAglM: 12, bottomSource: "lidar", lidarPoints: 25 });
    expect(parsePowerLinePlans(raw, { keepBypass: true })!.lid.lidarMeasured).toBe(true);
    expect(parsePowerLinePlans(raw, { keepBypass: true })!.est.lidarMeasured).toBeUndefined();
  });
  it("reads old plans as measured and keeps the new fields, but never a bypass from an opened file", () => {
    const raw = {
      old: { mode: "under", bottomAglM: 12 },
      est: { mode: "under", bottomAglM: 12, bottomSource: "estimate", bypass: { confirmedAt: "2026-12-29T20:00:00.000Z" } },
      bad: { mode: "under", bottomAglM: 12, bottomSource: "estimate", bypass: { confirmedAt: "not a time" } },
      lid: { mode: "under", bottomAglM: 12, bottomSource: "lidar", lidarSurvey: "S", lidarYear: 2019, bypass: { confirmedAt: "2026-12-29T20:00:00.000Z" } },
      man: { mode: "under", bottomAglM: 12, bottomSource: "manual", bypass: { confirmedAt: "2026-12-29T20:00:00.000Z" } },
    };
    const p = parsePowerLinePlans(raw)!;
    expect(p.old).toEqual({ mode: "under", bottomAglM: 12, bottomSource: "manual" });
    expect(p.est).toEqual({ mode: "under", bottomAglM: 12, bottomSource: "estimate" });
    expect(p.bad.bypass).toBeUndefined();
    expect(p.lid).toEqual({ mode: "under", bottomAglM: 12, bottomSource: "lidar", lidarSurvey: "S", lidarYear: 2019 });
    expect(p.man).toEqual({ mode: "under", bottomAglM: 12, bottomSource: "manual" });
    // The planner's own autosave and undo keep a bypass on an estimate (typed or lidar), and only there.
    const own = parsePowerLinePlans(raw, { keepBypass: true })!;
    expect(own.est.bypass).toEqual({ confirmedAt: "2026-12-29T20:00:00.000Z" });
    expect(own.lid.bypass).toEqual({ confirmedAt: "2026-12-29T20:00:00.000Z" });
    expect(own.bad.bypass).toBeUndefined();
    expect(own.man.bypass).toBeUndefined();
  });
});
