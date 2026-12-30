import { describe, it, expect } from "vitest";
import { buildMissionFile, defaultPlan, newItem, normalizePlan, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { generateRoute } from "../src/core/generate";
import { applyHeights } from "../src/core/heights";
import { estimate } from "../src/core/estimate";
import { areaM2, destination, distanceM } from "../src/core/geo";
import type { GridItem, LatLon, Plan } from "../src/core/types";

const T: LatLon = { lat: 38.9, lon: -120.84 };
const slope = (p: LatLon) => 800 + (p.lat - T.lat) * 1000;

function fullPlan(): Plan {
  const p = defaultPlan();
  p.name = "Bottle Hill test";
  p.takeoff = T;
  const at = destination(T, 0, 120);
  p.items = (["waypoints", "grid", "orbit", "facade"] as const).map((t) => newItem(t, at, p.drone));
  return p;
}
function build(p = fullPlan()) {
  const route = applyHeights(generateRoute(p), p.takeoff, slope, true);
  const est = estimate(route, p.takeoff, p.drone, p.settings.speedMps);
  return { p, route, est, file: buildMissionFile(p, route, est, "0.1.0", "2026-12-25T01:00:00Z", p.takeoff ? slope(p.takeoff) : null) };
}

describe("defaults", () => {
  it("defaultPlan", () => {
    const p = defaultPlan();
    expect(p).toMatchObject({ name: "New mission", drone: "MAVIC_AIR_2", takeoff: null, items: [] });
    expect(p.settings).toEqual({ speedMps: 3, terrainFollow: true, finishAction: "hover", maxLegM: 95, elevationSource: "AWS Terrain Tiles (USGS 3DEP in the US)", ignoredObstacles: [], obstacleBufferM: 30, obstacleClearanceM: 15, safeStartM: 50 });
  });

  it("newItem makes sensible shapes with unique ids", () => {
    const g = newItem("grid", T, "MAVIC_AIR_2") as GridItem;
    expect(areaM2(g.polygon)).toBeCloseTo(10000, -1);
    expect(g).toMatchObject({ aglM: 60, frontOverlapPct: 75, sideOverlapPct: 65, treeDensityPct: 0, photoWidthPx: 4000, gimbalPitchDeg: -90, speedMps: 3 });
    const f = newItem("facade", T, "MAVIC_AIR_2");
    expect(f.gimbalPitchDeg).toBe(0);
    if (f.type === "facade") expect(distanceM(f.start, f.end)).toBeCloseTo(40, 3);
    const w = newItem("waypoints", T, "MINI_2");
    if (w.type === "waypoints") expect(distanceM(w.points[0], w.points[1])).toBeCloseTo(50, 3);
    const o = newItem("orbit", T, "MINI_2");
    expect(o).toMatchObject({ radiusM: 30, points: 12, aglM: 40, targetHeightM: 0, autoGimbal: true });
    expect(new Set([g.id, f.id, w.id, o.id]).size).toBe(4);
  });
});

describe("buildMissionFile", () => {
  it("matches the contract's top level and rounds numbers", () => {
    const { file, route } = build();
    expect(file).toMatchObject({
      format: "dronesurvey-mission", version: 1, name: "Bottle Hill test", createdBy: "DroneSurvey Planner 0.1.0",
      createdAt: "2026-12-25T01:00:00Z", drone: "MAVIC_AIR_2",
    });
    expect(file.takeoff.groundM).toBeCloseTo(800, 2);
    expect(Object.keys(file.estimate)).toEqual(["distanceM", "flightTimeS", "photos", "batteries"]);
    expect(file.route).toHaveLength(route.length);
    expect(Object.keys(file.route[0])).toEqual(["index", "lat", "lon", "altM", "aglM", "groundM", "speedMps", "headingDeg", "gimbalPitchDeg", "actions", "item"]);
    for (const w of file.route) {
      expect(Math.round(w.lat * 1e7) / 1e7).toBe(w.lat);
      expect(Math.round(w.altM * 100) / 100).toBe(w.altM);
    }
    expect(file.plan.items).toHaveLength(4);
  });

  it("refuses to save without a takeoff", () => {
    const p = fullPlan();
    const { route, est } = build(p);
    p.takeoff = null;
    expect(() => buildMissionFile(p, route, est, "0.1.0", "x", null)).toThrow(/takeoff/);
  });
});

describe("parseMissionFile", () => {
  it("round trips", () => {
    const { file, p } = build();
    const back = parseMissionFile(serializeMission(file));
    expect(back.plan.name).toBe(p.name);
    expect(back.plan.drone).toBe(p.drone);
    expect(back.plan.settings).toEqual(p.settings);
    expect(back.plan.items.map((i) => i.type)).toEqual(["waypoints", "grid", "orbit", "facade"]);
    expect(back.plan.items.map((i) => i.id)).toEqual(p.items.map((i) => i.id));
    expect(back.route).toEqual(file.route);
    // Regenerating from the opened plan gives the same spots.
    const again = generateRoute(back.plan);
    expect(again.length).toBe(file.route.length);
  });

  it("serializes with 2-space indent", () => {
    expect(serializeMission({ a: 1 })).toBe('{\n  "a": 1\n}');
  });

  const minimal = (over: object = {}) => JSON.stringify({ format: "dronesurvey-mission", version: 1, takeoff: { lat: 1, lon: 2 }, ...over });

  it("fills defaults for missing settings and item fields", () => {
    const oldGrid = { type: "grid", polygon: [{ lat: 1, lon: 2 }, { lat: 1.001, lon: 2 }, { lat: 1.001, lon: 2.001 }] };
    const r = parseMissionFile(minimal({ plan: { items: [oldGrid] }, route: [{ lat: 1, lon: 2, altM: 30 }] }));
    expect(r.plan.settings).toEqual({ speedMps: 3, terrainFollow: true, finishAction: "hover", maxLegM: 95, elevationSource: "", ignoredObstacles: [], obstacleBufferM: 30, obstacleClearanceM: 15, safeStartM: 50 });
    expect(r.plan.items[0]).toMatchObject({ treeDensityPct: 0, frontOverlapPct: 75, sideOverlapPct: 65, aglM: 60, crosshatch: false, photoWidthPx: 4000 });
    expect(r.plan.items[0].id).toBeTruthy();
    expect(r.route[0]).toMatchObject({ index: 0, altM: 30, aglM: 30, groundM: null, headingDeg: null, actions: [] });
  });

  it("refuses not-JSON", () => {
    expect(() => parseMissionFile("hello")).toThrow(/valid JSON/);
  });
  it("refuses the wrong format", () => {
    expect(() => parseMissionFile(JSON.stringify({ format: "kml", version: 1 }))).toThrow(/wrong format/);
  });
  it("refuses a newer version", () => {
    expect(() => parseMissionFile(minimal({ version: 2 }))).toThrow(/newer planner/);
  });
  it("refuses a missing takeoff", () => {
    expect(() => parseMissionFile(JSON.stringify({ format: "dronesurvey-mission", version: 1 }))).toThrow(/takeoff/);
  });
  it("refuses malformed items", () => {
    expect(() => parseMissionFile(minimal({ plan: { items: [{ type: "grid", polygon: [] }] } }))).toThrow(/Shape 1.*damaged/);
    expect(() => parseMissionFile(minimal({ plan: { items: [{ type: "spiral" }] } }))).toThrow(/unknown type/);
    expect(() => parseMissionFile(minimal({ plan: { items: "x" } }))).toThrow(/shapes are damaged/);
    expect(() => parseMissionFile(minimal({ plan: { items: [{ type: "orbit" }] } }))).toThrow(/centre/);
  });
  it("refuses a route spot with no position and an unknown drone", () => {
    expect(() => parseMissionFile(minimal({ route: [{ altM: 3 }] }))).toThrow(/Spot 1.*no position/);
    expect(() => parseMissionFile(minimal({ drone: "PHANTOM_4" }))).toThrow(/doesn't know/);
  });
  it("drops unknown action types", () => {
    const r = parseMissionFile(minimal({ route: [{ lat: 1, lon: 2, actions: [{ type: "photo" }, { type: "zoom" }, { type: "hover", seconds: 4 }] }] }));
    expect(r.route[0].actions).toEqual([{ type: "photo" }, { type: "hover", seconds: 4 }]);
  });
});

describe("power line crossings in the file", () => {
  it("keeps the pilot's plans and margins, and writes powerLines only when there are any", () => {
    const p = fullPlan();
    p.settings.powerLinePlans = { "osm:way/1": { mode: "under", bottomAglM: 12.345 }, "osm:way/2": { mode: "warn", topAglM: 20 } };
    p.settings.powerLineUnderMarginM = 6;
    const { route, est } = build(p);
    const entry = {
      id: "osm:way/1", name: "Power line", pts: [T, destination(T, 90, 100)], topAglM: 25, topSource: "osm-default" as const,
      bottomAglM: 12.35, bottomSource: "manual" as const, bubbleHalfWidthM: 32, voltageKv: null, crossings: [],
    };
    const file = buildMissionFile(p, route, est, "0.1.0", "x", slope(T), undefined, null, [entry]) as unknown as Record<string, unknown>;
    expect((file.settings as Record<string, unknown>).powerLinePlans).toEqual(p.settings.powerLinePlans);
    expect((file.powerLines as unknown[]).length).toBe(1);
    const back = parseMissionFile(serializeMission(file));
    // An older plan's lowest wire (no source) reads back as the pilot's measurement.
    expect(back.plan.settings.powerLinePlans).toEqual({ ...p.settings.powerLinePlans, "osm:way/1": { mode: "under", bottomAglM: 12.345, bottomSource: "manual" } });
    expect(back.plan.settings.powerLineUnderMarginM).toBe(6);
    // The written list is made again on every save, so it isn't kept as an unknown field.
    expect(back.plan.extras?.top?.powerLines).toBeUndefined();
    const none = buildMissionFile(p, route, est, "0.1.0", "x", slope(T), undefined, null, []) as unknown as Record<string, unknown>;
    expect(none.powerLines).toBeUndefined();
  });
  it("keeps a lowest wire's source and the lidar survey through save and open, but an opened file brings no bypass", () => {
    const p = fullPlan();
    const bypass = { confirmedAt: "2026-12-29T20:00:00.000Z" };
    p.settings.powerLinePlans = {
      "osm:way/1": { mode: "under", bottomAglM: 9, bottomSource: "estimate", bypass },
      "osm:way/2": { mode: "under", bottomAglM: 11, bottomSource: "lidar", lidarSurvey: "USGS 3DEP lidar point cloud, CA_X_2018", lidarYear: 2018, bypass },
    };
    const { route, est } = build(p);
    const file = buildMissionFile(p, route, est, "0.1.0", "x", slope(T), undefined, null, []) as unknown as Record<string, unknown>;
    const back = parseMissionFile(serializeMission(file));
    expect(back.plan.settings.powerLinePlans).toEqual({
      "osm:way/1": { mode: "under", bottomAglM: 9, bottomSource: "estimate" },
      "osm:way/2": { mode: "under", bottomAglM: 11, bottomSource: "lidar", lidarSurvey: "USGS 3DEP lidar point cloud, CA_X_2018", lidarYear: 2018 },
    });
    // The planner's own autosave and undo keep the pilot's bypass.
    expect(normalizePlan(JSON.parse(JSON.stringify(p)))!.plan.settings.powerLinePlans).toEqual(p.settings.powerLinePlans);
  });
  it("never turns on treating lidar as measured from an opened file, but the planner's own autosave keeps it", () => {
    const p = fullPlan();
    p.settings.powerLineLidarMeasured = true;
    p.settings.powerLinePlans = {
      "osm:way/2": { mode: "under", bottomAglM: 11, bottomSource: "lidar", lidarSurvey: "S", lidarYear: 2018, lidarPoints: 30, lidarMeasured: true },
    };
    const { route, est } = build(p);
    const file = buildMissionFile(p, route, est, "0.1.0", "x", slope(T), undefined, null, []) as unknown as Record<string, unknown>;
    // Written, so the file says what the planner did...
    expect((file.settings as Record<string, unknown>).powerLineLidarMeasured).toBe(true);
    // ...but an opened file brings neither the mission default nor the line's own choice, and doesn't keep them as unknown fields.
    const back = parseMissionFile(serializeMission(file));
    expect(back.plan.settings.powerLineLidarMeasured).toBeUndefined();
    expect(back.plan.settings.powerLinePlans).toEqual({ "osm:way/2": { mode: "under", bottomAglM: 11, bottomSource: "lidar", lidarSurvey: "S", lidarYear: 2018, lidarPoints: 30 } });
    expect(back.plan.extras?.settings?.powerLineLidarMeasured).toBeUndefined();
    const own = normalizePlan(JSON.parse(JSON.stringify(p)))!.plan.settings;
    expect(own.powerLineLidarMeasured).toBe(true);
    expect(own.powerLinePlans).toEqual(p.settings.powerLinePlans);
    // Off is simply not written.
    delete p.settings.powerLineLidarMeasured;
    const offFile = buildMissionFile(p, route, est, "0.1.0", "x", slope(T), undefined, null, []) as unknown as Record<string, unknown>;
    expect((offFile.settings as Record<string, unknown>).powerLineLidarMeasured).toBeUndefined();
  });
});
