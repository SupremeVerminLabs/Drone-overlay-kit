// Split by battery (core/split.ts): parts that each fit one battery, never cut inside a turn-in-place or panorama group,
// the climb at each part's start with a way out under the drone app's leg limit, and the file's `parts`. Synthetic only.
import { describe, it, expect } from "vitest";
import {
  breakRanks, canStartPartAt, defaultPartTimeS, isTurnInPlace, parseParts, partOfIndex, partsOfRoute,
  splitByBattery, startIndex, MIN_PART_S,
} from "../src/core/split";
import { destination, distanceM } from "../src/core/geo";
import { APP_SECONDS_PER_WAYPOINT, estimate } from "../src/core/estimate";
import { legTimeS, returnTimeS } from "../src/core/legTiming";
import { buildMissionFile, defaultPlan, newItem, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { computeMission } from "../src/ui/compute";
import { oneBatteryNote } from "../src/ui/missionExtras";
import { surfaceSaveInfo } from "../src/ui/files";
import { SurfaceModel, SURFACE_ZOOM, type HagTile } from "../src/core/surface";
import { lonLatToTile, tileToLonLat } from "../src/core/elevation";
import type { Obstacle } from "../src/core/obstacleTypes";
import type { ElevationFn, LatLon, Plan, RouteWaypoint, WaypointsItem } from "../src/core/types";

const C: LatLon = { lat: 40.0, lon: -105.0 };
const flat: ElevationFn = () => 1600;

function wp(p: LatLon, i: number, altM = 40, extra: Partial<RouteWaypoint> = {}): RouteWaypoint {
  return {
    lat: p.lat, lon: p.lon, index: i, item: 0, altM, aglM: altM, groundM: 1600, heightRef: "terrain",
    speedMps: 5, headingDeg: null, gimbalPitchDeg: -90, actions: [{ type: "photo" }], ...extra,
  };
}

/** n spots in a line going east from 30 m north of C, `step` metres apart. */
function line(n: number, step = 20): RouteWaypoint[] {
  const start = destination(C, 0, 30);
  return Array.from({ length: n }, (_, i) => wp(destination(start, 90, i * step), i));
}

const D = "MAVIC_AIR_2";
/** The round trip for spots a..b of a split route: out from the takeoff, through them, and back to it. */
const partTime = (r: RouteWaypoint[], a: number, b: number, takeoff: LatLon): number => estimate(r.slice(a, b + 1), takeoff, D, 3).roundTripS;

/** A photo grid: `lines` lines of `per` spots going north, 20 m apart along a line and 30 m between lines (zigzag). */
function grid(lines: number, per: number, start: LatLon = destination(C, 90, 40)): RouteWaypoint[] {
  const out: RouteWaypoint[] = [];
  for (let l = 0; l < lines; l++) {
    const base = destination(start, 90, l * 30);
    for (let k = 0; k < per; k++) out.push(wp(destination(base, 0, (l % 2 ? per - 1 - k : k) * 20), out.length));
  }
  return out;
}

describe("split by battery", () => {
  it("leaves a route that fits one battery as one part (no parts listed, nothing added)", () => {
    const r = line(5);
    const s = splitByBattery(r, C, { budgetS: 600, climbEachPart: true });
    expect(s.parts).toEqual([]);
    expect(s.route).toHaveLength(5);
    expect(s.climbs).toBe(0);
    expect(s.route.every((w) => w.part === 0)).toBe(true);
  });

  it("cuts a long route into parts that each fit the battery and cover it all, in order", () => {
    const r = line(40, 8);
    const s = splitByBattery(r, C, { budgetS: 300, climbEachPart: false });
    expect(s.parts.length).toBeGreaterThan(1);
    expect(s.route).toHaveLength(40);
    expect(s.parts[0].from).toBe(0);
    expect(s.parts[s.parts.length - 1].to).toBe(39);
    for (let k = 1; k < s.parts.length; k++) expect(s.parts[k].from).toBe(s.parts[k - 1].to + 1);
    for (const p of s.parts) {
      expect(partTime(s.route, p.from, p.to, C)).toBeLessThanOrEqual(300 + 1e-6);
      expect(p.name).toBe(`Part ${p.index + 1}`);
      for (let k = p.from; k <= p.to; k++) expect(s.route[k].part).toBe(p.index);
      expect(p.estimate.photos).toBe(p.to - p.from + 1);
    }
    expect(s.overBudget).toEqual([]);
    expect(s.tooFar).toEqual([]);
  });

  it("flags parts so far out that reaching them takes a whole battery, and sizes them by their own flying", () => {
    const s = splitByBattery(line(60), C, { budgetS: 300, climbEachPart: false });
    expect(s.tooFar.length).toBeGreaterThan(0);
    const firstFar = s.parts[s.tooFar[0] - 1];
    expect(partTime(s.route, firstFar.from, firstFar.from, C)).toBeGreaterThan(300);
    expect(firstFar.to).toBeGreaterThan(firstFar.from); // not one spot per part
    expect(s.parts.length).toBeLessThan(20);
  });

  it("never starts a part inside a turn-in-place or panorama group", () => {
    const r = line(40);
    // Spots 10-14 are one place (turn and shoot); 20-23 a panorama group.
    for (let k = 11; k <= 14; k++) { r[k] = { ...r[10], index: k, headingDeg: (k - 10) * 45 }; }
    for (let k = 20; k <= 23; k++) (r[k] as RouteWaypoint & { pano?: object }).pano = { group: "pano-1", shot: k - 20, of: 4 };
    expect(isTurnInPlace(r, 12)).toBe(true);
    expect(canStartPartAt(r, 12)).toBe(false);
    expect(canStartPartAt(r, 21)).toBe(false);
    expect(canStartPartAt(r, 20)).toBe(true);
    for (const budget of [MIN_PART_S, 150, 200, 250, 320]) {
      const s = splitByBattery(r, C, { budgetS: budget, climbEachPart: false });
      for (const p of s.parts.slice(1)) {
        expect(p.from === 11 || p.from === 12 || p.from === 13 || p.from === 14, `budget ${budget}`).toBe(false);
        expect(p.from >= 21 && p.from <= 23, `budget ${budget}`).toBe(false);
      }
    }
  });

  it("keeps a group longer than one battery whole and says which part is over", () => {
    const r = line(12);
    for (let k = 3; k <= 11; k++) r[k] = { ...r[2], index: k, actions: [{ type: "photo" }, { type: "hover", seconds: 30 }] };
    const s = splitByBattery(r, C, { budgetS: MIN_PART_S, climbEachPart: false });
    expect(s.overBudget.length).toBeGreaterThan(0);
    expect(s.parts.some((p) => p.from <= 2 && p.to >= 11)).toBe(true);
  });

  it("with the climb at each part: a climb over the takeoff, then a way out with no leg over the limit", () => {
    const r = line(60, 25);
    const s = splitByBattery(r, C, { budgetS: 300, climbEachPart: true, safeStartM: 50, takeoffGroundM: 1600, maxLegM: 95, elev: flat });
    expect(s.climbs).toBe(s.parts.length - 1);
    for (const p of s.parts.slice(1)) {
      const first = s.route[p.from];
      expect(first.added).toBe("climb");
      expect(distanceM(first, C)).toBeLessThan(0.01);
      expect(first.altM).toBe(50);
      expect(first.actions).toEqual([]);
      // The way out: every leg up to the first real spot is at most 95 m, at the climb height.
      let k = p.from + 1;
      while (s.route[k].added === "split") { expect(s.route[k].altM).toBe(50); expect(s.route[k].groundM).toBe(1600); k++; }
      for (let j = p.from + 1; j <= k; j++) expect(distanceM(s.route[j - 1], s.route[j])).toBeLessThanOrEqual(95.01);
    }
    expect(s.route.map((w) => w.index)).toEqual(s.route.map((_, i) => i));
    // The original spots are all still there, in order.
    expect(s.route.filter((w) => !w.added)).toHaveLength(60);
  });

  it("uses 70% of the drone's rated flight time by default", () => {
    expect(defaultPartTimeS("MAVIC_AIR_2")).toBeCloseTo(0.7 * 34 * 60, 5);
    expect(defaultPartTimeS("MINI_2")).toBeCloseTo(0.7 * 31 * 60, 5);
  });
});

describe("split by battery: the way home and where the cut falls (Astra 11)", () => {
  it("counts the flight back home in each part: far spots that fit one way don't fit out and back", () => {
    // 6 spots 600 m out: out + spots alone fit 300 s, out and back don't.
    const far = destination(C, 0, 600);
    const r = Array.from({ length: 6 }, (_, i) => wp(destination(far, 90, i * 20), i));
    const oneWay = legTimeS(distanceM(C, r[0]), 40, 5, D) + 5 * legTimeS(20, 0, 5, D) + 6 * APP_SECONDS_PER_WAYPOINT;
    expect(oneWay).toBeLessThan(300);
    expect(oneWay + returnTimeS(r[5], C, D)).toBeGreaterThan(300);
    const s = splitByBattery(r, C, { budgetS: 300, climbEachPart: false });
    expect(s.parts.length).toBeGreaterThan(1);
    expect(s.tooFar).toEqual([]);
    for (const p of s.parts) {
      expect(partTime(s.route, p.from, p.to, C)).toBeLessThanOrEqual(300 + 1e-6);
      // The file's estimate includes the way back.
      expect(p.estimate.flightTimeS).toBe(Math.round(partTime(s.route, p.from, p.to, C)));
    }
  });

  it("the way back is across at the app's speed, then down at the drone's, each from rest to rest at 1.5 m/s²", () => {
    const w = wp(destination(C, 0, 200), 0, 60);
    expect(returnTimeS(w, C, D)).toBeCloseTo(200 / 5 + 5 / 1.5 + 60 / 3 + 3 / 1.5, 1);
    expect(returnTimeS(w, null, D)).toBe(0);
  });

  it("marks where shapes start, laps end and photo lines end", () => {
    const g = grid(3, 5);
    const ranks = breakRanks(g);
    // Lines are spots 0-4, 5-9, 10-14; each line's first and last spot is a corner.
    expect(ranks[5]).toBe(1); // spot 4 ended line 1
    expect(ranks[6]).toBe(1); // spot 5 is the turn onto line 2
    expect(ranks[2]).toBe(0);
    expect(ranks[12]).toBe(0);
    // A second shape starting at 15.
    const two = [...g, ...line(4).map((w, i) => ({ ...w, index: 15 + i, item: 1 }))];
    expect(breakRanks(two)[15]).toBe(3);
    // An orbit: 24 spots per lap, two laps; the second lap starts around spot 24.
    const orbit = Array.from({ length: 50 }, (_, i) => wp(destination(C, (i * 15) % 360, 80), i));
    const or = breakRanks(orbit);
    const lapEnds = [...or.keys()].filter((k) => or[k] === 2);
    expect(lapEnds.length).toBe(2);
    expect(Math.abs(lapEnds[0] - 24)).toBeLessThanOrEqual(1);
  });

  it("moves a cut back to the end of a photo line rather than landing halfway along one", () => {
    const g = grid(10, 4);
    const ranks = breakRanks(g);
    for (const budget of [240, 280, 320, 360]) {
      const s = splitByBattery(g, C, { budgetS: budget, climbEachPart: false });
      expect(s.parts.length, `budget ${budget}`).toBeGreaterThan(1);
      for (const p of s.parts.slice(1)) expect(ranks[p.from], `budget ${budget}, part ${p.index + 1}`).toBeGreaterThanOrEqual(1);
      for (const p of s.parts) expect(partTime(s.route, p.from, p.to, C)).toBeLessThanOrEqual(budget + 1e-6);
    }
  });

  it("prefers the end of a shape over the end of a line when both are near the cut", () => {
    // Shape 1: a 2-line grid; shape 2: another grid next to it. The budget fits shape 1 and a bit of shape 2.
    const a = grid(2, 10);
    const b = grid(4, 10, destination(C, 90, 120)).map((w, i) => ({ ...w, item: 1, index: a.length + i }));
    const r = [...a, ...b];
    const s1 = splitByBattery(a, C, { budgetS: 3600, climbEachPart: false });
    expect(s1.parts).toEqual([]);
    const fitA = partTime(r, 0, a.length - 1, C);
    const s = splitByBattery(r, C, { budgetS: fitA * 1.25, climbEachPart: false });
    expect(s.parts.length).toBeGreaterThan(1);
    expect(s.parts[1].from).toBe(a.length);
  });

  it("never gives up more than 30% of a part to find a nicer cut", () => {
    // One straight line: no line ends at all, so the cut stays at the last spot that fits.
    const s = splitByBattery(line(80), C, { budgetS: 600, climbEachPart: false });
    const first = s.parts[0];
    expect(partTime(s.route, first.from, first.to + 1, C)).toBeGreaterThan(600);
  });
});

describe("start from spot (planner display only)", () => {
  const parts = [
    { index: 0, name: "Part 1", from: 0, to: 36, estimate: { distanceM: 0, flightTimeS: 0, photos: 0 } },
    { index: 1, name: "Part 2", from: 37, to: 78, estimate: { distanceM: 0, flightTimeS: 0, photos: 0 } },
    { index: 2, name: "Part 3", from: 79, to: 119, estimate: { distanceM: 0, flightTimeS: 0, photos: 0 } },
  ];
  it("turns a spot or part number into a route index", () => {
    expect(startIndex(null, 120, parts)).toBeNull();
    expect(startIndex({ kind: "spot", spot: 38 }, 120, parts)).toBe(37);
    expect(startIndex({ kind: "spot", spot: 1 }, 120, parts)).toBe(0);
    expect(startIndex({ kind: "spot", spot: 121 }, 120, parts)).toBeNull();
    expect(startIndex({ kind: "spot", spot: 0 }, 120, parts)).toBeNull();
    expect(startIndex({ kind: "part", part: 3 }, 120, parts)).toBe(79);
    expect(startIndex({ kind: "part", part: 4 }, 120, parts)).toBeNull();
    expect(startIndex({ kind: "part", part: 1 }, 120, [])).toBeNull();
  });
  it("finds the part a spot is in", () => {
    expect(partOfIndex(parts, 40)).toBe(1);
    expect(partOfIndex(parts, 0)).toBe(0);
    expect(partOfIndex([], 40)).toBe(0);
  });
});

describe("parts in the file", () => {
  it("parts from the route's marks, and back from the file; a gap or one part reads as none", () => {
    const s = splitByBattery(line(60), C, { budgetS: 300, climbEachPart: false });
    const parts = partsOfRoute(s.route, C, "MAVIC_AIR_2", 3);
    expect(parts).toEqual(s.parts);
    expect(parseParts(JSON.parse(JSON.stringify(parts)), s.route.length)).toEqual(parts);
    expect(parseParts(parts, s.route.length + 1)).toBeUndefined();
    const gappy = JSON.parse(JSON.stringify(parts));
    gappy[1].from += 1;
    expect(parseParts(gappy, s.route.length)).toBeUndefined();
    expect(parseParts([parts![0]], s.route.length)).toBeUndefined();
    expect(partsOfRoute(line(5), C, "MAVIC_AIR_2", 3)).toBeUndefined();
  });

  it("computeMission splits the route, and the saved file carries parts, part marks and the setting", () => {
    const p = defaultPlan();
    p.takeoff = { ...C };
    const it = newItem("waypoints", destination(C, 0, 30), p.drone) as WaypointsItem;
    it.points = Array.from({ length: 50 }, (_, i) => destination(destination(C, 0, 30), 90, i * 20));
    it.aglM = 40;
    p.items.push(it);
    p.settings.batterySplit = { flightTimeS: 300, climbEachPart: true };
    const c = computeMission(p, flat, []);
    expect(c.parts.length).toBeGreaterThan(1);
    expect(c.warnings.some((w) => w.level === "info" && /^Split into \d+ parts of up to 5 min each/.test(w.text))).toBe(true);
    // The way back to the next part's climb isn't flagged as a long leg.
    expect(c.warnings.some((w) => /refuses legs over/.test(w.text))).toBe(false);
    const json = JSON.parse(serializeMission(buildMissionFile(p, c.route, c.est, "t", "now", 1600)));
    expect(json.parts).toHaveLength(c.parts.length);
    expect(json.parts[0].from).toBe(0);
    expect(json.parts[json.parts.length - 1].to).toBe(json.route.length - 1);
    expect(json.route.every((w: { part?: number }) => Number.isInteger(w.part))).toBe(true);
    expect(json.settings.batterySplit).toEqual({ flightTimeS: 300, climbEachPart: true });
    const back = parseMissionFile(JSON.stringify(json));
    expect(back.plan.settings.batterySplit).toEqual({ flightTimeS: 300, climbEachPart: true });
    expect(back.route.map((w) => w.part)).toEqual(json.route.map((w: { part: number }) => w.part));
    expect(parseParts(json.parts, json.route.length)).toHaveLength(c.parts.length);
  });

  /** A mission whose later parts start on an arc r metres from the takeoff, without the climb at each part. */
  function arcMission(r: number): ReturnType<typeof computeMission> {
    const p = defaultPlan();
    p.takeoff = { ...C };
    p.settings.safeStartM = null;
    const it = newItem("waypoints", destination(C, 0, 30), p.drone) as WaypointsItem;
    it.points = Array.from({ length: 60 }, (_, i) => destination(C, i, r));
    p.items.push(it);
    p.settings.batterySplit = { flightTimeS: 300, climbEachPart: false };
    const c = computeMission(p, flat, []);
    expect(c.parts.slice(1).some((pt) => Math.abs(distanceM(C, c.route[pt.from]) - r) < 1)).toBe(true);
    return c;
  }

  it("without the climb, says when a part starts more than one leg from the takeoff: the app's 1,000 m, not less", () => {
    expect(arcMission(995).warnings.some((w) => /leg from the takeoff/.test(w.text))).toBe(false);
    const c = arcMission(1005);
    expect(c.warnings.some((w) => w.level === "caution" && /^Parts? [\d, ]+(and \d+ more )?starts? more than one 1000 m \(3281 ft\) leg from the takeoff \(Part \d+: \d+ m/.test(w.text))).toBe(true);
    // A long split gives one row per kind of problem, not one per part.
    expect(c.warnings.filter((w) => /so far from the takeoff/.test(w.text)).length).toBeLessThanOrEqual(1);
    expect(c.warnings.filter((w) => /leg from the takeoff/.test(w.text))).toHaveLength(1);
  });
});

describe("an overrun is never called one battery (Q-P2)", () => {
  /** n spots from 30 m north of C going east, 20 m apart, split at budgetS. */
  function plan(n: number, budgetS: number, edit: (it: WaypointsItem, p: Plan) => void = () => {}): Plan {
    const p = defaultPlan();
    p.takeoff = { ...C };
    const it = newItem("waypoints", destination(C, 0, 30), p.drone) as WaypointsItem;
    it.points = Array.from({ length: n }, (_, i) => destination(destination(C, 0, 30), 90, i * 20));
    it.aglM = 40;
    p.items.push(it);
    p.settings.batterySplit = { flightTimeS: budgetS, climbEachPart: true };
    edit(it, p);
    return p;
  }

  it("one long hover that can't be split: flagged, shown with its round trip, and not said to fit", () => {
    const r = [wp(destination(C, 0, 30), 0, 40, { actions: [{ type: "hover", seconds: 400 }] })];
    const s = splitByBattery(r, C, { budgetS: 300, climbEachPart: true });
    expect(s.parts).toEqual([]);
    expect(s.overBudget).toEqual([1]);
    expect(s.tooFar).toEqual([]); // it's the hover, not the way out
    expect(s.whole.estimate.flightTimeS).toBe(Math.round(legTimeS(30, 40, 5, D) + APP_SECONDS_PER_WAYPOINT + 400 + returnTimeS(r[0], C, D)));
    expect(oneBatteryNote(s, C)).not.toMatch(/fits one battery/);
    const c = computeMission(plan(1, 300, (it) => { it.points[0].actions = [{ type: "hover", seconds: 400 }]; }), flat, []);
    expect(c.split!.overBudget).toEqual([1]);
    expect(c.warnings.some((w) => w.level === "caution" && /The whole route takes longer than one battery/.test(w.text))).toBe(true);
  });

  it("one turn-and-shoot group too long for a battery keeps its flag", () => {
    const r = Array.from({ length: 30 }, (_, i) => wp(destination(C, 0, 30), i, 40, { headingDeg: i * 12 }));
    const s = splitByBattery(r, C, { budgetS: 200, climbEachPart: false });
    expect(s.parts).toEqual([]);
    expect(s.overBudget).toEqual([1]);
  });

  it("a route out of one battery's reach keeps its flag when it stays one part", () => {
    const s = splitByBattery([wp(destination(C, 0, 900), 0)], C, { budgetS: 300, climbEachPart: false });
    expect(s.parts).toEqual([]);
    expect(s.tooFar).toEqual([1]);
  });

  it("says it fits only when out, route and back are within the budget, and not without a takeoff", () => {
    const s = splitByBattery(line(3), C, { budgetS: 300, climbEachPart: true });
    expect([...s.overBudget, ...s.tooFar]).toEqual([]);
    expect(s.whole.estimate.flightTimeS).toBe(Math.round(partTime(s.route, 0, 2, C)));
    expect(oneBatteryNote(s, C)).toMatch(/^The whole route fits one battery/);
    expect(oneBatteryNote(splitByBattery(line(3), null, { budgetS: 300, climbEachPart: true }), null)).toMatch(/^Set a takeoff point/);
  });

  it("a part that ends at a spot flown through counts the stop it makes there", () => {
    // Back and forth between 40 and 240 m east, nothing to do on the way: every spot is within reach.
    const r = Array.from({ length: 101 }, (_, i) => wp(destination(destination(C, 0, 30), 90, 40 + 20 * Math.abs((i % 20) - 10)), i, 40, i === 100 ? {} : { actions: [] }));
    for (const climbEachPart of [false, true]) for (const budgetS of [180, 200, 250, 300]) {
      const s = splitByBattery(r, C, { budgetS, climbEachPart });
      expect(s.parts.length).toBeGreaterThan(1);
      for (const p of s.parts) expect(partTime(s.route, p.from, p.to, C), `${p.name} of ${budgetS}`).toBeLessThanOrEqual(budgetS + 1e-6);
      expect([...s.overBudget, ...s.tooFar]).toEqual([]);
    }
  });

  /** Lidar heights above ground from fn, in a box around C. */
  function surface(fn: (p: LatLon) => number): SurfaceModel {
    const m = new SurfaceModel();
    m.addSource({ id: "lidar:A", kind: "lidar", label: "TEST_A", year: 2026 });
    const nw = lonLatToTile(destination(C, 0, 300).lat, destination(C, 270, 300).lon, SURFACE_ZOOM);
    const se = lonLatToTile(destination(C, 180, 300).lat, destination(C, 90, 1300).lon, SURFACE_ZOOM);
    const W = 64;
    for (let x = Math.floor(nw.x); x <= Math.floor(se.x); x++) for (let y = Math.floor(nw.y); y <= Math.floor(se.y); y++) {
      m.markTried(x, y);
      const values = new Float32Array(W * W);
      for (let j = 0; j < W; j++) for (let i = 0; i < W; i++) values[j * W + i] = fn(tileToLonLat(x + (i + 0.5) / W, y + (j + 0.5) / W, SURFACE_ZOOM));
      m.addTile({ z: SURFACE_ZOOM, x, y, width: W, height: W, values, sourceId: "lidar:A" } as HagTile);
    }
    return m;
  }

  /** What the panel lists is what the file holds, and every part after the first starts with its climb. */
  function matchesFile(p: Plan, c: ReturnType<typeof computeMission>): void {
    const json = JSON.parse(serializeMission(buildMissionFile(p, c.route, c.est, "t", "now", 1600, undefined, surfaceSaveInfo(c))));
    expect(c.parts.length).toBeGreaterThan(1);
    expect(c.parts).toEqual(json.parts);
    expect(c.parts.at(-1)!.to).toBe(c.route.length - 1);
    for (const part of c.parts.slice(1)) expect(c.route[part.from].added, part.name).toBe("climb");
    for (const part of c.parts) if (part.estimate.flightTimeS > c.split!.budgetS + 1) expect([...c.split!.overBudget, ...c.split!.tooFar], part.name).toContain(part.index + 1);
  }

  it("spots added over treetops after the split are in the parts shown, as in the file", () => {
    // Trees south of the line of spots, under the way back to the takeoff, and one between spots 60 m apart.
    const at = (east: number, north: number) => destination(destination(C, 90, east), 0, north);
    const tops = [at(90, 30), at(200, 10), at(300, 12)];
    const trees = (q: LatLon) => (tops.some((t) => distanceM(t, q) < 4) ? 30 : 0);
    const p = plan(16, 300, (it, q) => { q.settings.heightMode = "obstacles"; it.points.forEach((pt, i) => Object.assign(pt, at(i * 60, 30))); });
    const c = computeMission(p, flat, [], [], [], undefined, { model: surface(trees), status: "ready", nowYear: 2026 });
    expect(c.route.some((w) => w.added === "obstacle")).toBe(true);
    matchesFile(p, c);
  });

  it("spots added either side of a power line after the split are in the parts shown, as in the file", () => {
    const at = (east: number, north: number) => destination(destination(C, 90, east), 0, north);
    const wire: Obstacle = { id: "osm:way/1", source: "osm", kind: "powerline", name: "Power line", heightM: 25, heightKnown: true, geometry: { type: "line", pts: [at(110, -300), at(110, 300)] } };
    const p = plan(40, 300, (_it, q) => { q.settings.powerLinePlans = { "osm:way/1": { mode: "over" } }; });
    const c = computeMission(p, flat, [], [], [wire]);
    expect(c.powerLineSpots).toBeGreaterThan(0);
    matchesFile(p, c);
  });
});
