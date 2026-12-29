import { describe, it, expect } from "vitest";
import { checkObstacles, obstacleWarnings, summarizeObstacles, describeObstacle, distanceToObstacleM, DEFAULT_OBSTACLE_OPTIONS } from "../src/core/obstacles";
import { destination, toLocal } from "../src/core/geo";
import type { ElevationFn, LatLon, RouteWaypoint } from "../src/core/types";
import type { Obstacle, ObstacleCheckOptions } from "../src/core/obstacleTypes";

const T: LatLon = { lat: 38.9, lon: -120.84 };
const flat: ElevationFn = () => 800;
// Ground rises 1 m for every 10 m north of the takeoff, from 800 m at the takeoff.
const slope: ElevationFn = (p) => 800 + toLocal(T, p).y / 10;
const north = (m: number, east = 0) => destination(destination(T, 0, m), 90, east);
const opts = (o: Partial<ObstacleCheckOptions> = {}): ObstacleCheckOptions => ({ ...DEFAULT_OBSTACLE_OPTIONS, ...o });

function route(spots: Array<{ p: LatLon; alt: number; item?: number }>): RouteWaypoint[] {
  return spots.map((s, index) => ({
    ...s.p, aglM: s.alt, speedMps: 3, headingDeg: null, gimbalPitchDeg: -90, actions: [], item: s.item ?? 0, index, altM: s.alt, groundM: null,
  }));
}

/** An east-west power line 150 m north of the takeoff, 600 m long. */
const line = (heightM = 25, heightKnown = false): Obstacle => ({
  id: "osm:way/1", source: "osm", kind: "powerline", name: "Power line", heightM, heightKnown,
  geometry: { type: "line", pts: [north(150, -300), north(150, 0), north(150, 300)] },
});
const tower = (id: string, p: LatLon, heightM: number, extra: Partial<Obstacle> = {}): Obstacle => ({
  id, source: "osm", kind: "tower", name: "Tower", heightM, heightKnown: true, geometry: { type: "point", p }, ...extra,
});

describe("checkObstacles", () => {
  it("a leg crossing a power line at 20 m above the ground with a 25 m assumed line needs 40 m", () => {
    const r = route([{ p: north(100), alt: 20 }, { p: north(200), alt: 20 }]);
    const c = checkObstacles(r, T, flat, 800, [line()], opts());
    expect(c).toHaveLength(1);
    expect(c[0]).toMatchObject({ obstacleId: "osm:way/1", fromIndex: 0, toIndex: 1, overridden: false });
    expect(c[0].distanceM).toBeLessThan(3);
    expect(c[0].marginM).toBeCloseTo(-5, 5);
    expect(c[0].droneAglM).toBeCloseTo(20, 5);
    expect(c[0].neededAglM).toBeCloseTo(40, 5);
    const w = obstacleWarnings(c, [line()], r);
    expect(w).toHaveLength(1);
    expect(w[0].level).toBe("danger");
    expect(w[0].waypoint).toBe(1);
    expect(w[0].neededAglM).toBeCloseTo(40, 5);
    expect(w[0].text).toContain("Spot 1 to 2");
    expect(w[0].text).toContain("a power line (OSM; height not in the map data, assumed 25 m / 82 ft)");
    expect(w[0].text).toContain("at 20 m (66 ft) above the ground");
    expect(w[0].text).toContain("Fly at least 40 m (131 ft) there, move the path, or override if you've checked it.");
  });

  it("the same leg at 60 m clears it", () => {
    const r = route([{ p: north(100), alt: 60 }, { p: north(200), alt: 60 }]);
    expect(checkObstacles(r, T, flat, 800, [line()], opts())).toEqual([]);
  });

  it("a tall tower 50 m beside the leg is outside the 30 m buffer", () => {
    const r = route([{ p: north(100), alt: 50 }, { p: north(200), alt: 50 }]);
    expect(checkObstacles(r, T, flat, 800, [tower("t", north(150, 50), 80)], opts())).toEqual([]);
  });

  it("an 80 m tower 20 m beside a leg flown at 50 m is a conflict", () => {
    const r = route([{ p: north(100), alt: 50 }, { p: north(200), alt: 50 }]);
    const c = checkObstacles(r, T, flat, 800, [tower("t", north(150, 20), 80)], opts());
    expect(c).toHaveLength(1);
    expect(c[0].distanceM).toBeCloseTo(20, 0);
    expect(c[0].marginM).toBeCloseTo(-30, 5);
    expect(c[0].neededAglM).toBeCloseTo(95, 5);
    const w = obstacleWarnings(c, [tower("t", north(150, 20), 80)], r);
    expect(w[0].text).toContain("passes 20 m (66 ft) from a tower (OSM)");
  });

  it("a 30 m tower 20 m beside a leg at 50 m is fine (20 m over its top)", () => {
    const r = route([{ p: north(100), alt: 50 }, { p: north(200), alt: 50 }]);
    expect(checkObstacles(r, T, flat, 800, [tower("t", north(150, 20), 30)], opts())).toEqual([]);
  });

  it("a building under the path counts as distance 0", () => {
    const b: Obstacle = {
      id: "osm:way/9", source: "osm", kind: "building", name: "Building (40 m tall)", heightM: 40, heightKnown: true,
      geometry: { type: "polygon", ring: [north(140, -10), north(140, 10), north(160, 10), north(160, -10)] },
    };
    const r = route([{ p: north(100), alt: 50 }, { p: north(200), alt: 50 }]);
    const c = checkObstacles(r, T, flat, 800, [b], opts());
    expect(c).toHaveLength(1);
    expect(c[0].distanceM).toBe(0);
    expect(c[0].marginM).toBeCloseTo(10, 5);
    expect(c[0].neededAglM).toBeCloseTo(55, 5);
    expect(obstacleWarnings(c, [b], r)[0].text).toContain("passes right over a building (40 m tall; OSM)");
    // Flown at 60 m it's 20 m over the roof: fine.
    expect(checkObstacles(route([{ p: north(100), alt: 60 }, { p: north(200), alt: 60 }]), T, flat, 800, [b], opts())).toEqual([]);
  });

  it("uses the FAA's top above sea level over ground + height", () => {
    const r = route([{ p: north(100), alt: 70 }, { p: north(200), alt: 70 }]);
    const faa: Obstacle = { ...tower("faa:06-000001", north(150, 10), 50), source: "faa", name: "Tower, 164 ft (FAA)", topMslM: 900 };
    const c = checkObstacles(r, T, flat, 800, [faa], opts());
    expect(c).toHaveLength(1);
    expect(c[0].marginM).toBeCloseTo(-30, 5);
    expect(c[0].neededAglM).toBeCloseTo(115, 5);
    // Ground + height alone (850 m) would be fine at 870 m.
    const { topMslM: _drop, ...noTop } = faa;
    void _drop;
    expect(checkObstacles(r, T, flat, 800, [noTop], opts())).toEqual([]);
    const w = obstacleWarnings(c, [faa], r);
    expect(w[0].text).toContain("a tower, 164 ft (FAA)");
    expect(w[0].text).not.toContain("(FAA) (FAA");
    expect(w[0].text).toContain("Fly at least 115 m (377 ft) there");
    // A top that would need more than 120 m above the ground: say to move the path instead.
    const taller = { ...faa, topMslM: 910 };
    const w2 = obstacleWarnings(checkObstacles(r, T, flat, 800, [taller], opts()), [taller], r);
    expect(w2[0].text).toContain("Clearing it would take 125 m (410 ft), over the 120 m (394 ft) legal limit");
  });

  it("rising ground under a tower brings its top up to the drone", () => {
    // Terrain follow off: 60 m above takeoff all the way. At 250 m north the ground is 25 m higher.
    const r = route([{ p: north(100), alt: 60 }, { p: north(300), alt: 60 }]);
    const t = tower("t", north(250, 10), 30);
    expect(checkObstacles(r, T, flat, 800, [t], opts())).toEqual([]);
    const c = checkObstacles(r, T, slope, 800, [t], opts());
    expect(c).toHaveLength(1);
    expect(c[0].marginM).toBeCloseTo(5, 0);
    expect(c[0].droneAglM).toBeCloseTo(35, 0);
    expect(c[0].neededAglM).toBeCloseTo(45, 0);
  });

  it("overrides turn the warning into info", () => {
    const r = route([{ p: north(100), alt: 20, item: 3 }, { p: north(200), alt: 20, item: 3 }]);
    const c = checkObstacles(r, T, flat, 800, [line()], opts({ overrides: ["osm:way/1"] }));
    expect(c[0].overridden).toBe(true);
    const w = obstacleWarnings(c, [line()], r);
    expect(w[0]).toMatchObject({ level: "info", obstacleId: "osm:way/1", itemIndex: 3, waypoint: 1 });
    expect(w[0].text).toBe("You chose to fly near a power line (override).");
  });

  it("reports one conflict per obstacle, at its worst spot, listing every leg", () => {
    const r = route([
      { p: north(100), alt: 30 },
      { p: north(200), alt: 30 },
      { p: north(100, 50), alt: 22 },
      { p: north(200, 50), alt: 40 },
    ]);
    const c = checkObstacles(r, T, flat, 800, [line()], opts());
    expect(c).toHaveLength(1);
    expect(c[0].legs).toEqual([[0, 1], [1, 2], [2, 3]]);
    expect(c[0].fromIndex).toBe(1);
    expect(c[0].toIndex).toBe(2);
    expect(obstacleWarnings(c, [line()], r)[0].text).toContain("also close on 2 other legs");
  });

  it("the takeoff leg uses spot 1's height (climb straight up first)", () => {
    const t = tower("t", north(100, 10), 40);
    // Blending from the ground to 60 m would put the drone at 30 m beside the tower; climbing first keeps it at 60 m.
    expect(checkObstacles(route([{ p: north(200), alt: 60 }]), T, flat, 800, [t], opts())).toEqual([]);
    const c = checkObstacles(route([{ p: north(200), alt: 50 }]), T, flat, 800, [t], opts());
    expect(c).toHaveLength(1);
    expect(c[0]).toMatchObject({ fromIndex: -1, toIndex: 0 });
    expect(c[0].droneAglM).toBeCloseTo(50, 5);
    const w = obstacleWarnings(c, [t], route([{ p: north(200), alt: 50 }]));
    expect(w[0].text.startsWith("Takeoff to spot 1 passes")).toBe(true);
  });

  it("warns about an obstacle right beside the takeoff point", () => {
    const t = tower("t", north(0, 15), 30);
    const r = route([{ p: north(200), alt: 60 }]);
    const c = checkObstacles(r, T, flat, 800, [t], opts());
    expect(c).toHaveLength(1);
    expect(c[0]).toMatchObject({ fromIndex: -1, toIndex: -1, legs: [[-1, -1]] });
    expect(c[0].marginM).toBeLessThan(0);
    const w = obstacleWarnings(c, [t], r);
    expect(w[0].level).toBe("caution");
    expect(w[0].waypoint).toBeUndefined();
    expect(w[0].text).toBe("There's a tower (OSM) within 15 m (49 ft) of the takeoff point: climb straight up clear of it before the first leg.");
    // Climbing only to 30 m beside a 30 m tower is a leg conflict instead, reported once.
    const low = checkObstacles(route([{ p: north(200), alt: 30 }]), T, flat, 800, [t], opts());
    expect(low).toHaveLength(1);
    expect(low[0].fromIndex).toBe(-1);
    expect(low[0].toIndex).toBe(0);
  });

  it("without ground heights it compares heights above takeoff, as if flat", () => {
    const r = route([{ p: north(100), alt: 20 }, { p: north(200), alt: 20 }]);
    const c = checkObstacles(r, T, null, null, [line()], opts());
    expect(c).toHaveLength(1);
    expect(c[0].droneAglM).toBeCloseTo(20, 5);
    expect(c[0].neededAglM).toBeCloseTo(40, 5);
    expect(obstacleWarnings(c, [line()], r, false)[0].text).toContain("assumes flat ground");
  });

  it("follows the buffer and clearance options", () => {
    const r = route([{ p: north(100), alt: 50 }, { p: north(200), alt: 50 }]);
    const t = tower("t", north(150, 40), 45);
    expect(checkObstacles(r, T, flat, 800, [t], opts())).toEqual([]);
    expect(checkObstacles(r, T, flat, 800, [t], opts({ horizontalBufferM: 50 }))).toHaveLength(1);
    expect(checkObstacles(r, T, flat, 800, [t], opts({ horizontalBufferM: 50, verticalClearanceM: 4 }))).toEqual([]);
  });

  it("handles empty input and no takeoff", () => {
    expect(checkObstacles([], null, flat, 800, [line()], opts())).toEqual([]);
    expect(checkObstacles(route([{ p: north(100), alt: 20 }]), T, flat, 800, [], opts())).toEqual([]);
    const r = route([{ p: north(100), alt: 20 }, { p: north(200), alt: 20 }]);
    expect(checkObstacles(r, null, flat, 800, [line()], opts())).toHaveLength(1);
  });

  it("checks 5000 spots against 2000 obstacles quickly", () => {
    let seed = 7;
    const rnd = () => ((seed = (seed * 16807) % 2147483647) / 2147483647);
    const spots: Array<{ p: LatLon; alt: number }> = [];
    for (let row = 0; row < 50; row++) {
      for (let k = 0; k < 100; k++) {
        const along = row % 2 === 0 ? k * 20 : (99 - k) * 20;
        spots.push({ p: north(along, row * 20), alt: 50 });
      }
    }
    const r = route(spots);
    const obs: Obstacle[] = [];
    for (let i = 0; i < 2000; i++) {
      const p = north(rnd() * 2200 - 100, rnd() * 1200 - 100);
      const h = 10 + rnd() * 60;
      if (i % 5 === 0) {
        obs.push({ id: `l${i}`, source: "osm", kind: "powerline", name: "Power line", heightM: h, heightKnown: false,
          geometry: { type: "line", pts: [0, 1, 2, 3, 4].map((s) => destination(p, 60, s * 50)) } });
      } else if (i % 7 === 0) {
        obs.push({ id: `b${i}`, source: "osm", kind: "building", name: "Building", heightM: h, heightKnown: true,
          geometry: { type: "polygon", ring: [p, destination(p, 90, 20), destination(destination(p, 90, 20), 0, 20), destination(p, 0, 20)] } });
      } else obs.push(tower(`t${i}`, p, h));
    }
    const t0 = performance.now();
    const c = checkObstacles(r, T, slope, 800, obs, opts());
    const ms = performance.now() - t0;
    expect(c.length).toBeGreaterThan(0);
    expect(new Set(c.map((x) => x.obstacleId)).size).toBe(c.length);
    expect(ms).toBeLessThan(1500);
  });
});

describe("helpers", () => {
  it("distanceToObstacleM measures to points, lines and shapes", () => {
    expect(distanceToObstacleM(north(100), tower("t", north(100, 20), 10))).toBeCloseTo(20, 1);
    expect(distanceToObstacleM(north(140), line())).toBeCloseTo(10, 1);
    const b: Obstacle = { id: "b", source: "osm", kind: "building", name: "B", heightM: 20, heightKnown: true,
      geometry: { type: "polygon", ring: [north(0, -10), north(0, 10), north(20, 10), north(20, -10)] } };
    expect(distanceToObstacleM(north(10), b)).toBe(0);
    expect(distanceToObstacleM(north(30), b)).toBeCloseTo(10, 1);
  });

  it("describeObstacle adds the source and an assumed height", () => {
    expect(describeObstacle({ ...line(), name: "Power line (115 kV)" })).toBe("a power line (115 kV; OSM; height not in the map data, assumed 25 m / 82 ft)");
    expect(describeObstacle({ ...tower("a", T, 10), name: "Antenna, 312 ft (FAA)", source: "faa" })).toBe("an antenna, 312 ft (FAA)");
  });

  it("summarizeObstacles counts by kind and source", () => {
    const s = summarizeObstacles([line(), tower("a", T, 10), { ...tower("b", T, 10), source: "faa" }]);
    expect(s.total).toBe(3);
    expect(s.byKind.tower).toBe(2);
    expect(s.byKind.powerline).toBe(1);
    expect(s.bySource).toEqual({ osm: 2, faa: 1, you: 0 });
    expect(s.assumedHeights).toBe(1);
    expect(s.text).toBe("3 known obstacles: 1 power line, 2 towers (OSM 2, FAA 1)");
    expect(summarizeObstacles([]).text).toBe("No known obstacles in this area.");
  });
});

describe("unknown ground under an obstacle", () => {
  it("is reported even when the leg would clear it on the takeoff's ground", () => {
    // ground known everywhere except right under the line
    const holey: ElevationFn = (p) => (Math.abs(toLocal(T, p).y - 150) < 40 ? null : 800);
    const r = route([{ p: north(100), alt: 60 }, { p: north(200), alt: 60 }]);
    const c = checkObstacles(r, T, holey, 800, [line()], opts());
    expect(c).toHaveLength(1);
    expect(c[0].groundUnknown).toBe(true);
    const w = obstacleWarnings(c, [line()], r);
    expect(w[0].level).toBe("danger");
    expect(w[0].text).toContain("can't be shown to be clear");
  });

  it("known ground still clears as before", () => {
    const r = route([{ p: north(100), alt: 60 }, { p: north(200), alt: 60 }]);
    expect(checkObstacles(r, T, flat, 800, [line()], opts())).toEqual([]);
  });
});
