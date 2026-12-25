// Safe start: climb straight up over the takeoff before the first leg. Synthetic centre only.
import { describe, it, expect } from "vitest";
import { buildMissionFile, defaultPlan, newItem, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { addSafeStart, DEFAULT_SAFE_START_M, parseSafeStart } from "../src/core/safeStart";
import { testPatternPlan } from "../src/core/testPattern";
import { destination, distanceM } from "../src/core/geo";
import { computeMission } from "../src/ui/compute";
import type { ElevationFn, LatLon, WaypointsItem } from "../src/core/types";

const C: LatLon = { lat: 40.0, lon: -105.0 };
const flat: ElevationFn = () => 1600;

function plan(first: LatLon, aglM: number) {
  const p = defaultPlan();
  p.takeoff = { ...C };
  const it = newItem("waypoints", first, p.drone) as WaypointsItem;
  it.aglM = aglM;
  it.points = [first, destination(first, 90, 30)];
  p.items.push(it);
  return p;
}

describe("safe start", () => {
  it("is on by default for new plans and older files, and null in a file turns it off", () => {
    expect(defaultPlan().settings.safeStartM).toBe(DEFAULT_SAFE_START_M);
    expect(parseSafeStart(undefined)).toBeUndefined();
    expect(parseSafeStart(null)).toBeNull();
    expect(parseSafeStart(500)).toBe(120);
    expect(parseSafeStart(1)).toBe(5);
    const p = plan(destination(C, 0, 60), 20);
    const c = computeMission(p, flat, []);
    const file = JSON.parse(serializeMission(buildMissionFile(p, c.route, c.est, "t", "now", 1600)));
    delete file.settings.safeStartM;
    expect(parseMissionFile(JSON.stringify(file)).plan.settings.safeStartM).toBe(DEFAULT_SAFE_START_M);
    file.settings.safeStartM = null;
    expect(parseMissionFile(JSON.stringify(file)).plan.settings.safeStartM).toBeNull();
  });

  it("adds spot 1 straight above the takeoff at the safe start height, then flies out at that height", () => {
    const p = plan(destination(C, 0, 60), 20);
    const c = computeMission(p, flat, []);
    expect(c.route[0].added).toBe("climb");
    expect(distanceM(c.route[0], C)).toBeLessThan(0.01);
    expect(c.route[0].altM).toBe(50);
    expect(c.route[0].actions).toEqual([]);
    expect(c.route[1].altM).toBe(20); // the first real spot keeps its height
    expect(c.route.map((w) => w.index)).toEqual(c.route.map((_, i) => i));
    expect(c.safeStart.climbM).toBe(50);
  });

  it("climbs to the first spot's height when that is higher than the safe start", () => {
    const c = computeMission(plan(destination(C, 0, 60), 80), flat, []);
    expect(c.route[0].altM).toBe(80);
  });

  it("keeps plain long-leg spots on the way out at the climb height", () => {
    const c = computeMission(plan(destination(C, 0, 250), 20), flat, []);
    expect(c.route[0].added).toBe("climb");
    const out = c.route.slice(1).filter((w) => w.added === "split");
    expect(out.length).toBeGreaterThan(0);
    for (const w of out) expect(w.altM).toBe(50);
    const firstReal = c.route.find((w) => w.index > 0 && !w.added)!;
    expect(firstReal.altM).toBe(20);
    for (let i = 1; i < c.route.length; i++) expect(distanceM(c.route[i - 1], c.route[i])).toBeLessThanOrEqual(95.01);
  });

  it("adds nothing when the first spot is already straight above the takeoff, or when it's off", () => {
    const t = testPatternPlan(C);
    expect(computeMission(t, flat, []).route).toHaveLength(5);
    const p = plan(destination(C, 0, 60), 20);
    p.settings.safeStartM = null;
    const c = computeMission(p, flat, []);
    expect(c.route[0].added).toBeUndefined();
    expect(c.safeStart.climbM).toBeNull();
  });

  it("is written in the saved route as spot 1 with no actions", () => {
    const p = plan(destination(C, 0, 60), 20);
    const c = computeMission(p, flat, []);
    const file = buildMissionFile(p, c.route, c.est, "t", "now", 1600);
    expect(file.route[0]).toMatchObject({ index: 0, lat: C.lat, lon: C.lon, altM: 50, actions: [] });
    expect(file.settings.safeStartM).toBe(50);
  });

  it("addSafeStart on its own: no takeoff or an empty route changes nothing", () => {
    expect(addSafeStart([], C, 1600, 50).climbM).toBeNull();
    const c = computeMission(plan(destination(C, 0, 60), 20), flat, []);
    expect(addSafeStart(c.route.slice(1), null, 1600, 50).climbM).toBeNull();
  });
});
