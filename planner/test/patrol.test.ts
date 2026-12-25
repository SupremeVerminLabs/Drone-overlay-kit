// Patrol plan item: route generation, mission file round trip and KML round trip (docs/MISSION_FORMAT.md).
import { describe, it, expect } from "vitest";
import { DOMParser } from "@xmldom/xmldom";
import { generateItem, generateRoute, patrolLapCorners, patrolLapM, patrolLaps } from "../src/core/generate";
import { buildMissionFile, defaultPlan, newItem, normalizePlan, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { applyHeights } from "../src/core/heights";
import { estimate } from "../src/core/estimate";
import { exportKml, importKml } from "../src/core/kml";
import { bearingDeg, destination, distanceM, fromLocal, normDeg } from "../src/core/geo";
import type { LatLon, PatrolItem, Plan, RawWaypoint } from "../src/core/types";

const O: LatLon = { lat: 38.9, lon: -120.84 };
const parser = new DOMParser();
// 100 m x 60 m rectangle, corners anticlockwise from the south-west.
const RECT = [{ x: 0, y: 0 }, { x: 100, y: 0 }, { x: 100, y: 60 }, { x: 0, y: 60 }].map((q) => fromLocal(O, q));
// Open path: 100 m east, then 50 m north.
const LINE = [{ x: 0, y: 0 }, { x: 100, y: 0 }, { x: 100, y: 50 }].map((q) => fromLocal(O, q));

function patrol(over: Partial<PatrolItem> = {}): PatrolItem {
  return { ...(newItem("patrol", O, "MAVIC_AIR_2") as PatrolItem), path: RECT, photoEveryM: 0, video: false, ...over };
}
const near = (a: LatLon, b: LatLon) => distanceM(a, b) < 0.01;
const photos = (w: RawWaypoint[]) => w.filter((x) => x.actions.some((a) => a.type === "photo")).length;
const length = (w: RawWaypoint[]) => w.reduce((d, p, i) => (i ? d + distanceM(w[i - 1], p) : 0), 0);

describe("newItem patrol", () => {
  it("is a closed one-lap loop with video on and photos off", () => {
    const it = newItem("patrol", O, "MAVIC_AIR_2") as PatrolItem;
    expect(it).toMatchObject({ type: "patrol", closed: true, laps: 1, photoEveryM: 0, video: true });
    expect(it.path).toHaveLength(4);
  });
});

describe("patrol lap", () => {
  it("closed laps return to the first corner; open laps go to the end and back", () => {
    expect(patrolLapCorners({ path: RECT, closed: true })).toEqual([...RECT, RECT[0]]);
    expect(patrolLapCorners({ path: LINE, closed: false })).toEqual([LINE[0], LINE[1], LINE[2], LINE[1], LINE[0]]);
    expect(patrolLapM({ path: RECT, closed: true })).toBeCloseTo(320, 0);
    expect(patrolLapM({ path: LINE, closed: false })).toBeCloseTo(300, 0);
  });
  it("laps are whole numbers from 1 to 20", () => {
    expect(patrolLaps(0)).toBe(1);
    expect(patrolLaps(2.6)).toBe(3);
    expect(patrolLaps(99)).toBe(20);
    expect(patrolLaps(NaN)).toBe(1);
  });
});

describe("genPatrol", () => {
  it("closed, no photos: one spot per corner, ending back at the first corner", () => {
    const w = generateItem(patrol(), "MAVIC_AIR_2", 2);
    expect(w).toHaveLength(5);
    expect(near(w[0], RECT[0])).toBe(true);
    expect(near(w[4], RECT[0])).toBe(true);
    expect(photos(w)).toBe(0);
    expect(w.every((x) => x.item === 2 && x.actions.length === 0)).toBe(true);
    expect(length(w)).toBeCloseTo(320, 0);
  });

  it("flies every lap without doubling the corner where laps meet", () => {
    const w = generateItem(patrol({ laps: 3 }), "MAVIC_AIR_2", 0);
    expect(w).toHaveLength(1 + 4 * 3);
    expect(length(w)).toBeCloseTo(960, 0);
    for (let i = 1; i < w.length; i++) expect(distanceM(w[i - 1], w[i])).toBeGreaterThan(1);
    expect(near(w[4], RECT[0]) && near(w[8], RECT[0]) && near(w[12], RECT[0])).toBe(true);
  });

  it("open path goes to the end and back each lap", () => {
    const w = generateItem(patrol({ path: LINE, closed: false, laps: 2 }), "MAVIC_AIR_2", 0);
    expect(w).toHaveLength(1 + 4 * 2);
    expect(near(w[2], LINE[2])).toBe(true);
    expect(near(w[4], LINE[0])).toBe(true);
    expect(near(w[8], LINE[0])).toBe(true);
    expect(length(w)).toBeCloseTo(600, 0);
  });

  it("a two-point open path is a simple out and back", () => {
    const w = generateItem(patrol({ path: LINE.slice(0, 2), closed: false }), "MAVIC_AIR_2", 0);
    expect(w).toHaveLength(3);
    expect(near(w[2], LINE[0])).toBe(true);
  });

  it("photo spots every N m along each side, plus every corner", () => {
    const w = generateItem(patrol({ photoEveryM: 25 }), "MAVIC_AIR_2", 0);
    // 100 m sides: 4 stretches; 60 m sides: 3 stretches. 4+3+4+3 = 14 stretches, plus the start.
    expect(w).toHaveLength(15);
    expect(photos(w)).toBe(15);
    for (let i = 1; i < w.length; i++) expect(distanceM(w[i - 1], w[i])).toBeLessThanOrEqual(25.01);
    for (const c of RECT) expect(w.some((x) => near(x, c))).toBe(true);
  });

  it("heading follows the path", () => {
    const w = generateItem(patrol({ photoEveryM: 50 }), "MAVIC_AIR_2", 0);
    expect(w[0].headingDeg).toBeCloseTo(90, 0); // leaving east along the first side
    for (let i = 1; i < w.length; i++) expect(w[i].headingDeg).toBeCloseTo(normDeg(bearingDeg(w[i - 1], w[i])), 3);
    expect(w[w.length - 1].headingDeg).toBeCloseTo(180, 0); // arriving back from the north
  });

  it("video starts at the first spot and stops at the last", () => {
    const w = generateItem(patrol({ video: true, photoEveryM: 50, laps: 2 }), "MAVIC_AIR_2", 0);
    expect(w[0].actions).toEqual([{ type: "videoStart" }, { type: "photo" }]);
    expect(w[w.length - 1].actions).toEqual([{ type: "photo" }, { type: "videoStop" }]);
    const vid = w.flatMap((x) => x.actions).filter((a) => a.type === "videoStart" || a.type === "videoStop");
    expect(vid).toHaveLength(2);
  });

  it("uses the item's height, speed and gimbal", () => {
    const w = generateItem(patrol({ aglM: 55, speedMps: 2, gimbalPitchDeg: -20 }), "MAVIC_AIR_2", 0);
    expect(w.every((x) => x.aglM === 55 && x.speedMps === 2 && x.gimbalPitchDeg === -20)).toBe(true);
  });

  it("long sides are split by the route's longest leg", () => {
    const big = [O, destination(O, 90, 400), destination(destination(O, 90, 400), 0, 300)];
    const p = defaultPlan();
    p.takeoff = O;
    p.items = [patrol({ path: big, closed: true })];
    const route = generateRoute(p);
    for (let i = 1; i < route.length; i++) expect(distanceM(route[i - 1], route[i])).toBeLessThanOrEqual(p.settings.maxLegM + 0.01);
    const vid = route.flatMap((x) => x.actions);
    expect(vid.filter((a) => a.type === "videoStart")).toHaveLength(0); // video off in this fixture
  });

  it("makes nothing for a path with under 2 points", () => {
    expect(generateItem(patrol({ path: [O] }), "MAVIC_AIR_2", 0)).toEqual([]);
  });
});

function planWithPatrol(): Plan {
  const p = defaultPlan();
  p.takeoff = O;
  p.items = [patrol({ name: "Fence line", path: LINE, closed: false, laps: 3, photoEveryM: 30, video: true, aglM: 45, gimbalPitchDeg: -25 })];
  return p;
}

describe("patrol in the mission file", () => {
  it("round-trips every patrol field", () => {
    const p = planWithPatrol();
    const route = applyHeights(generateRoute(p), p.takeoff, () => 800, true);
    const text = serializeMission(buildMissionFile(p, route, estimate(route, p.takeoff, p.drone, 3), "0.1.0", "now", 800));
    const back = parseMissionFile(text);
    const it = back.plan.items[0] as PatrolItem;
    expect(it).toMatchObject({ type: "patrol", name: "Fence line", closed: false, laps: 3, photoEveryM: 30, video: true, aglM: 45, gimbalPitchDeg: -25 });
    expect(it.path).toHaveLength(3);
    expect(back.route).toHaveLength(route.length);
  });

  it("clamps laps and photo spacing and fills missing fields", () => {
    const p = planWithPatrol();
    const raw = JSON.parse(JSON.stringify(p.items[0])) as Record<string, unknown>;
    raw.laps = 57.4; raw.photoEveryM = -3; delete raw.video; delete raw.closed;
    const n = normalizePlan({ items: [raw, { ...raw, laps: 0.2 }] });
    const [a, b] = n!.plan.items as PatrolItem[];
    expect(a).toMatchObject({ laps: 20, photoEveryM: 0, video: true, closed: true });
    expect(b.laps).toBe(1);
  });

  it("drops a patrol with under 2 points when loading an autosave, refuses it in a file", () => {
    const p = planWithPatrol();
    const raw = JSON.parse(JSON.stringify(p.items[0])) as Record<string, unknown>;
    raw.path = [O];
    expect(normalizePlan({ items: [raw] })).toMatchObject({ dropped: 1 });
    const file = JSON.parse(serializeMission(buildMissionFile(p, [], estimate([], p.takeoff, p.drone, 3), "0.1.0", "now", null)));
    file.plan.items[0].path = [O];
    expect(() => parseMissionFile(JSON.stringify(file))).toThrow(/at least 2 points/);
  });
});

describe("patrol in KML", () => {
  it("exports a closed patrol as a closed LineString and re-imports it as a patrol", () => {
    const p = defaultPlan();
    p.takeoff = O;
    p.items = [patrol({ name: "Loop", laps: 4, photoEveryM: 20, video: true })];
    const kml = exportKml(p, []);
    expect(kml).toContain("<value>patrol</value>");
    const res = importKml(kml, parser);
    const it = res.items[0] as PatrolItem;
    expect(it).toMatchObject({ type: "patrol", name: "Loop", closed: true, laps: 4, photoEveryM: 20, video: true });
    expect(it.path).toHaveLength(4);
    expect(near(it.path[0], RECT[0])).toBe(true);
  });

  it("re-imports an open patrol as open, and keeps values in range", () => {
    const p = planWithPatrol();
    const res = importKml(exportKml(p, []), parser);
    const it = res.items[0] as PatrolItem;
    expect(it).toMatchObject({ type: "patrol", closed: false, laps: 3, photoEveryM: 30 });
    expect(it.path).toHaveLength(3);
    const hostile = exportKml(p, []).replace("&quot;laps&quot;:3", "&quot;laps&quot;:500");
    expect((importKml(hostile, parser).items[0] as PatrolItem).laps).toBe(20);
  });

  it("plain lines from elsewhere still import as waypoint paths", () => {
    const kml = `<kml xmlns="http://www.opengis.net/kml/2.2"><Placemark><LineString><coordinates>${LINE.map((q) => `${q.lon},${q.lat}`).join(" ")}</coordinates></LineString></Placemark></kml>`;
    expect(importKml(kml, parser).items[0].type).toBe("waypoints");
  });
});

describe("patrol editing helpers", () => {
  it("midpoints: a loop gets its closing stretch, an open path doesn't", async () => {
    const { pathMidpoints, removePathPoint, minPatrolPoints } = await import("../src/ui/state");
    expect(pathMidpoints(RECT, true)).toHaveLength(4);
    expect(pathMidpoints(LINE, false)).toHaveLength(2);
    expect(pathMidpoints(RECT, true)[3].lat).toBeCloseTo((RECT[3].lat + RECT[0].lat) / 2, 9);
    const p = RECT.slice();
    expect(removePathPoint(p, 1, minPatrolPoints(true))).toBe(true);
    expect(removePathPoint(p, 1, minPatrolPoints(true))).toBe(false); // a loop keeps 3 corners
    const q = LINE.slice(0, 2);
    expect(removePathPoint(q, 0, minPatrolPoints(false))).toBe(false); // a path keeps 2 points
  });
});
