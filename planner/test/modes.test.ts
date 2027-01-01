// "Start a mission" choices: each makes a valid route, the older ones make exactly what they made before, and a tower
// spiral needs the pilot's own numbers and gets every check an orbit gets. Made-up places only.
import { describe, expect, it } from "vitest";
import { buildMissionFile, defaultPlan, newItem, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { distanceM } from "../src/core/geo";
import type { Obstacle } from "../src/core/obstacleTypes";
import type { LatLon, OrbitItem, Plan, PlanItem } from "../src/core/types";
import { computeMission } from "../src/ui/compute";
import { MODE_STARTS, MODES, readSpiral, spiralPreset, type MissionMode, type SpiralSetup } from "../src/ui/modes";

const C: LatLon = { lat: 40, lon: -105 };
const flat = () => 1000;
const MADE: Record<Exclude<MissionMode, "test">, PlanItem["type"]> = {
  scan: "grid", double: "grid", corridor: "corridor", orbit: "orbit", spiral: "orbit", facade: "facade", patrol: "patrol", waypoints: "waypoints",
};
const SETUP: SpiralSetup = { radiusM: 25, lowM: 12, topM: 48 };

/** The plan as the map's drawing tool leaves it (Draw.addItem): a new shape, the mission speed, then the preset. */
function start(mode: Exclude<MissionMode, "test">, tweak: (p: Plan) => void = () => {}): Plan {
  const p = defaultPlan();
  p.takeoff = { lat: 40.001, lon: -105 };
  tweak(p);
  const item = newItem(MADE[mode], C, p.drone);
  item.speedMps = p.settings.speedMps;
  p.items.push(item);
  (mode === "spiral" ? spiralPreset(SETUP) : MODE_STARTS[mode].preset)?.(item, p);
  return p;
}
const shape = (p: Plan) => { const { id: _id, name: _name, ...rest } = p.items[0]; return rest as Record<string, unknown>; };

describe("the choices", () => {
  it("keeps the five older cards' ids and adds four", () => {
    const ids = MODES.map((m) => m.id);
    expect(ids).toEqual(expect.arrayContaining(["scan", "orbit", "patrol", "waypoints", "test"]));
    expect(ids).toHaveLength(9);
    expect(new Set(ids).size).toBe(9);
    expect(ids.filter((m) => m !== "test").sort()).toEqual(Object.keys(MODE_STARTS).sort());
  });

  it("starts the older choices with the same tool, settings and hint as before", () => {
    const off = (p: Plan) => { p.settings.terrainFollow = false; };
    expect(shape(start("scan"))).toMatchObject({ type: "grid", aglM: 60, frontOverlapPct: 75, sideOverlapPct: 65, crosshatch: false, angleDeg: 0, marginM: 5 });
    expect(shape(start("orbit"))).toEqual({
      type: "orbit", aglM: 40, speedMps: 3, gimbalPitchDeg: -90, radiusM: 30, points: 16, clockwise: true, targetHeightM: 0, startAngleDeg: 0, autoGimbal: true, center: C,
    });
    expect(shape(start("patrol"))).toMatchObject({ type: "patrol", aglM: 40, gimbalPitchDeg: -30, closed: true, laps: 1, photoEveryM: 0, video: true });
    expect(MODE_STARTS.waypoints.preset).toBeNull();
    // scan and orbit turn terrain follow on; patrol and waypoints leave it as it is
    expect((["scan", "orbit", "patrol", "waypoints"] as const).map((m) => start(m, off).settings.terrainFollow)).toEqual([true, true, false, false]);
    expect((["scan", "orbit", "patrol", "waypoints"] as const).map((m) => [MODE_STARTS[m].tool, MODE_STARTS[m].next])).toEqual([
      ["area", "click the corners of the area to map"], ["orbit", "click the pin to circle around"],
      ["patrol", "click the corners or points to patrol"], ["waypoints", "click the map to add the spots to fly to"],
    ]);
  });

  it.each(Object.keys(MODE_STARTS) as Array<keyof typeof MODE_STARTS>)("%s makes a route that saves and opens again unchanged", (mode) => {
    const p = start(mode);
    const c = computeMission(p, flat, []);
    expect(c.error).toBeNull();
    expect(c.raw.length).toBeGreaterThan(1);
    for (const w of c.raw) { expect(w.aglM).toBeGreaterThanOrEqual(5); expect(w.aglM).toBeLessThanOrEqual(120); }
    const back = parseMissionFile(serializeMission(buildMissionFile(p, c.route, c.est, "test", "2027-01-01T00:00:00Z", c.takeoffGroundM)));
    expect(back.plan.items[0].name).toBe(p.items[0].name);
    const again = computeMission(back.plan, flat, []);
    expect(again.raw).toHaveLength(c.raw.length);
    again.raw.forEach((w, i) => { expect(distanceM(w, c.raw[i])).toBeLessThan(0.1); expect(w.aglM).toBeCloseTo(c.raw[i].aglM, 1); });
  });

  it("double grid flies the area twice, the second time across the first", () => {
    const one = computeMission(start("scan"), flat, []).raw, two = computeMission(start("double"), flat, []).raw;
    expect(two.length).toBeGreaterThan(one.length * 1.5);
    const axes = (r: typeof one) => new Set(r.map((w) => Math.round(w.headingDeg ?? 0) % 180)).size;
    expect([axes(one), axes(two)]).toEqual([1, 2]);
  });
});

describe("tower spiral", () => {
  const ok = { radius: "80", low: "40", top: "160", wires: true }; // feet: the planner's default units

  it("can't start until the pilot sets every number and has looked for guy wires", () => {
    for (const k of ["radius", "low", "top"] as const) for (const bad of ["", " ", "x", "-5", "0", "5000"]) expect(readSpiral({ ...ok, [k]: bad })).toHaveProperty("problem");
    expect(readSpiral({ ...ok, wires: false })).toEqual({ problem: "Look for guy wires, then tick the box." });
    expect(readSpiral({ ...ok, top: "40" })).toHaveProperty("problem");
    const s = readSpiral(ok) as SpiralSetup;
    expect([s.radiusM, s.lowM, s.topM].map((v) => Math.round(v * 10) / 10)).toEqual([24.4, 12.2, 48.8]);
    expect(readSpiral({ ...ok, top: "394" })).toMatchObject({ topM: 120 }); // the limit as the box shows it
    expect(readSpiral({ ...ok, top: "400" })).toHaveProperty("problem");
  });

  it("uses the pilot's numbers, climbs evenly facing the tower, and stays named as unfinished", () => {
    const p = start("spiral"), r = computeMission(p, flat, []).raw;
    expect(r).toHaveLength(4 * 12 + 1);
    expect([r[0].aglM, r[r.length - 1].aglM]).toEqual([12, 48]);
    for (let i = 1; i < r.length; i++) expect(r[i].aglM - r[i - 1].aglM).toBeCloseTo(36 / 48, 6);
    for (const w of r) { expect(distanceM(w, C)).toBeCloseTo(25, 1); expect(w.gimbalPitchDeg).toBe(0); }
    // takeoff is due north of this tower: the climb starts and ends there, so no leg out or back crosses the tower
    for (const w of [r[0], r[r.length - 1]]) expect(distanceM(w, p.takeoff!)).toBeCloseTo(distanceM(C, p.takeoff!) - 25, 0);
    const south = { lat: 39.999, lon: -105 }, q = start("spiral", (x) => { x.takeoff = south; });
    expect((q.items[0] as OrbitItem).startAngleDeg).toBe(180);
    expect(p.items[0].name).toMatch(/^Tower spiral \d+: check guy wires, then rename$/);
  });

  it("gets the same obstacle and height checks as an orbit drawn by hand", () => {
    const spiral = start("spiral");
    const hand = start("orbit"); // takeoff due north, so both start at 0 degrees
    hand.items[0] = { ...(hand.items[0] as OrbitItem), radiusM: 25, aglM: 12, endAglM: 48, laps: 4, points: 12, autoGimbal: false, gimbalPitchDeg: 0 };
    const tower: Obstacle = { id: "osm:node/1", source: "osm", kind: "tower", name: "Tower", heightM: 45, heightKnown: true, geometry: { type: "point", p: C } };
    const a = computeMission(spiral, flat, [], [], [tower]), b = computeMission(hand, flat, [], [], [tower]);
    expect(a.conflicts).toHaveLength(1);
    expect(a.conflicts[0]).toMatchObject({ obstacleId: "osm:node/1", overridden: false });
    expect(a.conflicts).toEqual(b.conflicts);
    expect(a.warnings).toEqual(b.warnings);
    expect(a.warnings.some((w) => w.level === "danger" && /tower/i.test(w.text))).toBe(true);
    // missing ground heights block the save, and a climb over the limit is flagged
    expect(computeMission(spiral, () => null, [], [], [], { status: "offline", isFresh: () => true }).heights.blocked).toBe(true);
    (spiral.items[0] as OrbitItem).endAglM = 140;
    const high = computeMission(spiral, flat, []).warnings.filter((w) => w.level === "danger");
    expect(high.length).toBeGreaterThan(0);
  });
});
