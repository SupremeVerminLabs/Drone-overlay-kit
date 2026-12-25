// Fixes from the Dec 25 review: the drone app's 2000-spot limit, missing ground heights, values the app refuses,
// and damaged autosaves.
import { describe, expect, it } from "vitest";
import { buildMissionFile, HeightsIncompleteError, defaultPlan, newItem, normalizePlan, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { generateRoute } from "../src/core/generate";
import { applyHeights, legClearances } from "../src/core/heights";
import { estimate } from "../src/core/estimate";
import { checkMission } from "../src/core/warnings";
import { planFromJson } from "../src/ui/state";
import type { LatLon, Plan, RouteWaypoint } from "../src/core/types";
import { APP_MAX_WAYPOINTS } from "../src/core/types";

const T: LatLon = { lat: 38.906, lon: -120.838 };
const flat = () => 800;

function plan(): Plan {
  const p = defaultPlan();
  p.takeoff = T;
  p.items = [newItem("grid", T, p.drone)];
  return p;
}

describe("drone app limits", () => {
  it("flags a route over the app's 2000 spots as a problem", () => {
    const p = plan();
    const g = p.items[0];
    if (g.type !== "grid") throw new Error("grid expected");
    g.polygon = [T, { lat: T.lat + 0.0033, lon: T.lon }, { lat: T.lat + 0.0033, lon: T.lon + 0.0042 }, { lat: T.lat, lon: T.lon + 0.0042 }];
    g.aglM = 40; g.treeDensityPct = 100;
    const route = applyHeights(generateRoute(p), p.takeoff, flat, true);
    expect(route.length).toBeGreaterThan(APP_MAX_WAYPOINTS);
    const w = checkMission(p, route, legClearances(route, p.takeoff, flat), true);
    expect(w.some((x) => x.level === "danger" && /at most 2,000/.test(x.text))).toBe(true);
  });
});

describe("missing ground heights", () => {
  it("is a problem, and saving is refused instead of quietly switching to heights above takeoff", () => {
    const p = plan();
    // ground known near takeoff only: far spots are missing
    const partial = (q: LatLon) => (Math.abs(q.lat - T.lat) < 0.0002 ? 800 : null);
    const route = applyHeights(generateRoute(p), p.takeoff, partial, true);
    expect(route.some((w) => w.groundM == null)).toBe(true);
    // never a mix: every spot is a launch-relative draft until all ground heights are in
    expect(route.every((w) => w.heightRef === "launch" && w.altM === w.aglM)).toBe(true);
    const w = checkMission(p, route, legClearances(route, p.takeoff, partial), false);
    expect(w.some((x) => x.level === "danger" && /ground heights are missing/.test(x.text))).toBe(true);
    const est = estimate(route, p.takeoff, p.drone, 3);
    expect(() => buildMissionFile(p, route, est, "0.1.0", "now", 800)).toThrow(HeightsIncompleteError);
    // the explicit choice: terrain follow off, whole route recomputed, then the file says so
    p.settings.terrainFollow = false;
    const r2 = applyHeights(generateRoute(p), p.takeoff, partial, false);
    const file = buildMissionFile(p, r2, estimate(r2, p.takeoff, p.drone, 3), "0.1.0", "now", 800);
    expect(file.settings.terrainFollow).toBe(false);
    expect(file.route.every((x) => x.altM === x.aglM)).toBe(true);
  });
  it("claims terrain follow when every spot was set against the ground", () => {
    const p = plan();
    const route = applyHeights(generateRoute(p), p.takeoff, flat, true);
    const file = buildMissionFile(p, route, estimate(route, p.takeoff, p.drone, 3), "0.1.0", "now", 800);
    expect(file.settings.terrainFollow).toBe(true);
  });
});

describe("opening files with values the app refuses", () => {
  function fileWith(mutate: (o: { plan: { items: Record<string, unknown>[] }; route: RouteWaypoint[]; version: number }) => void): string {
    const p = defaultPlan();
    p.takeoff = T;
    p.items = [newItem("waypoints", T, p.drone)];
    const route = applyHeights(generateRoute(p), p.takeoff, flat, true);
    const o = JSON.parse(serializeMission(buildMissionFile(p, route, estimate(route, p.takeoff, p.drone, 3), "0.1.0", "now", 800)));
    mutate(o);
    return JSON.stringify(o);
  }
  it("clamps gimbal and wraps headings", () => {
    const text = fileWith((o) => {
      o.plan.items[0].gimbalPitchDeg = 20;
      (o.plan.items[0].points as Record<string, unknown>[])[0].headingDeg = 400;
      o.route[0].gimbalPitchDeg = -120;
      o.route[0].headingDeg = -30;
    });
    const { plan: p, route } = parseMissionFile(text);
    expect(p.items[0].gimbalPitchDeg).toBe(0);
    const it0 = p.items[0];
    if (it0.type !== "waypoints") throw new Error("waypoints expected");
    expect(it0.points[0].headingDeg).toBeCloseTo(40);
    expect(route[0].gimbalPitchDeg).toBe(-90);
    expect(route[0].headingDeg).toBeCloseTo(330);
  });
  it("refuses a version that isn't a whole number from 1", () => {
    for (const v of [0, 1.5, -1]) expect(() => parseMissionFile(fileWith((o) => { o.version = v; }))).toThrow(/version/);
  });
});

describe("damaged autosave", () => {
  it("drops damaged shapes and keeps the rest", () => {
    const p = plan();
    const raw = JSON.parse(JSON.stringify(p));
    raw.items.push({ type: "grid", name: "broken" }, { type: "mystery" });
    raw.settings = { maxLegM: "x" };
    const n = normalizePlan(raw);
    expect(n?.plan.items.length).toBe(1);
    expect(n?.dropped).toBe(2);
    expect(n?.plan.settings.maxLegM).toBe(95);
  });
  it("gives null for something that isn't a plan", () => {
    expect(planFromJson("not json")).toBeNull();
    expect(planFromJson("42")).toBeNull();
  });
});
