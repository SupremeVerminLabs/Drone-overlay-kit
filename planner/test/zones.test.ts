// The pilot's own no-fly and keep-in zones (core/zones.ts): reading and writing them, inside tests, the route check
// with floors and ceilings, overrides, and the warnings. Synthetic places only.
import { describe, it, expect } from "vitest";
import {
  checkZones, circleZone, insideZone, parseZones, polygonZone, writeZones, zoneHeightText, zoneRing, zoneWarnings, ZONE_MARGIN_M,
} from "../src/core/zones";
import { destination, distanceM } from "../src/core/geo";
import { buildMissionFile, defaultPlan, newItem, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { computeMission } from "../src/ui/compute";
import type { ElevationFn, LatLon, PlanZone, RouteWaypoint, WaypointsItem } from "../src/core/types";

const C: LatLon = { lat: 40.0, lon: -105.0 };
const flat: ElevationFn = () => 1600;

/** A simple route: spots at the given places, all at altM above the takeoff (flat ground). */
function route(pts: LatLon[], altM: number): RouteWaypoint[] {
  return pts.map((p, i) => ({
    lat: p.lat, lon: p.lon, index: i, item: 0, altM, aglM: altM, groundM: 1600, heightRef: "terrain",
    speedMps: 3, headingDeg: null, gimbalPitchDeg: -90, actions: [],
  }));
}

/** A square no-fly or keep-in zone of side 2*h metres around c. */
function square(c: LatLon, h: number, kind: PlanZone["kind"] = "noFly"): PlanZone {
  const pts = [destination(destination(c, 0, h), 270, h), destination(destination(c, 0, h), 90, h), destination(destination(c, 180, h), 90, h), destination(destination(c, 180, h), 270, h)];
  return polygonZone("Square", kind, pts);
}

describe("zones in the file", () => {
  it("reads circles and polygons, drops damaged zones, never a whole list", () => {
    const zs = parseZones([
      { id: "a", name: "Adit", kind: "noFly", shape: "circle", center: { lat: 40, lon: -105 }, radiusM: 30, floorM: null, ceilingM: 60 },
      { id: "b", kind: "keepIn", shape: "polygon", polygon: [{ lat: 40, lon: -105 }, { lat: 40.001, lon: -105 }, { lat: 40.001, lon: -104.999 }, { lat: 40, lon: -105 }] },
      { id: "c", kind: "noFly", shape: "polygon", polygon: [{ lat: 40, lon: -105 }, { lat: 40.001, lon: -105 }] }, // 2 corners
      { id: "d", kind: "maybe", shape: "circle", center: { lat: 40, lon: -105 }, radiusM: 5 },
      { id: "e", kind: "noFly", shape: "circle", center: { lat: 95, lon: -105 }, radiusM: 5 },
      { id: "a", kind: "noFly", shape: "circle", center: { lat: 40, lon: -105 }, radiusM: 0.1, floorM: 50, ceilingM: 20 },
      "junk",
    ]);
    expect(zs.map((z) => z.kind)).toEqual(["noFly", "keepIn", "noFly"]);
    expect(zs[0]).toMatchObject({ id: "a", name: "Adit", radiusM: 30, floorM: null, ceilingM: 60 });
    expect(zs[1].name).toBe("Keep-in zone");
    expect(zs[1].polygon).toHaveLength(3); // the repeated closing corner is dropped
    expect(zs[2].id).not.toBe("a"); // a repeated id gets a new one
    expect(zs[2].radiusM).toBe(1); // clamped to the smallest radius
    expect(zs[2].floorM).toBe(50);
    expect(zs[2].ceilingM).toBeNull(); // a ceiling under the floor is dropped, not guessed
    expect(parseZones("nope")).toEqual([]);
  });

  it("round-trips through the mission file, with spots' part marks left out when there's one part", () => {
    const p = defaultPlan();
    p.takeoff = { ...C };
    const it = newItem("waypoints", destination(C, 0, 40), p.drone) as WaypointsItem;
    p.items.push(it);
    p.zones = [square(destination(C, 90, 300), 20), circleZone("Tank", "keepIn", C, 500)];
    p.zones[0].ceilingM = 40;
    const c = computeMission(p, flat, []);
    const json = JSON.parse(serializeMission(buildMissionFile(p, c.route, c.est, "t", "now", 1600)));
    expect(json.zones).toHaveLength(2);
    expect(json.zones[1]).toMatchObject({ kind: "keepIn", shape: "circle", radiusM: 500, floorM: null, ceilingM: null });
    expect(json.zones[1].polygon).toBeUndefined();
    expect(json.zones[0].center).toBeUndefined();
    expect(json.parts).toBeUndefined();
    expect(json.route.every((w: { part?: number }) => w.part === undefined)).toBe(true);
    const back = parseMissionFile(JSON.stringify(json)).plan;
    expect(writeZones(back.zones ?? [])).toEqual(json.zones);
    // A file with no zones writes none.
    p.zones = [];
    const none = JSON.parse(serializeMission(buildMissionFile(p, c.route, c.est, "t", "now", 1600)));
    expect(none.zones).toBeUndefined();
  });
});

describe("zone shapes", () => {
  it("tells inside from outside for circles and polygons", () => {
    const circle = circleZone("c", "noFly", C, 50);
    expect(insideZone(destination(C, 45, 49), circle)).toBe(true);
    expect(insideZone(destination(C, 45, 51), circle)).toBe(false);
    const sq = square(C, 50);
    expect(insideZone(destination(C, 10, 40), sq)).toBe(true);
    expect(insideZone(destination(C, 0, 60), sq)).toBe(false);
    const ring = zoneRing(circle, 32);
    expect(ring).toHaveLength(32);
    for (const p of ring) expect(Math.abs(distanceM(C, p) - 50)).toBeLessThan(0.5);
  });

  it("describes floors and ceilings in plain words", () => {
    const f = (m: number) => `${m} m`;
    expect(zoneHeightText({ floorM: null, ceilingM: null }, f)).toBe("from the ground up");
    expect(zoneHeightText({ floorM: null, ceilingM: 60 }, f)).toBe("from the ground to 60 m");
    expect(zoneHeightText({ floorM: 30, ceilingM: null }, f)).toBe("above 30 m");
    expect(zoneHeightText({ floorM: 30, ceilingM: 60 }, f)).toBe("30 m to 60 m");
  });
});

describe("checking the route against zones", () => {
  const a = destination(C, 270, 200), b = destination(C, 90, 200);

  it("finds a leg through a full-column no-fly zone, with no raise offered", () => {
    const r = route([a, b], 40);
    const out = checkZones(r, null, flat, 1600, [square(C, 30)]);
    expect(out).toHaveLength(1);
    expect(out[0]).toMatchObject({ reason: "inside", fromIndex: 0, toIndex: 1, neededAglM: null, overridden: false });
    expect(out[0].legs).toEqual([[0, 1]]);
    expect(insideZone(out[0].at, square(C, 30))).toBe(true);
  });

  it("skips legs that miss the zone, and legs over its ceiling", () => {
    const z = square(C, 30);
    expect(checkZones(route([destination(C, 0, 100), destination(destination(C, 0, 100), 90, 100)], 40), null, flat, 1600, [z])).toEqual([]);
    z.ceilingM = 30;
    expect(checkZones(route([a, b], 40), null, flat, 1600, [z])).toEqual([]);
    z.floorM = 50; z.ceilingM = null;
    expect(checkZones(route([a, b], 40), null, flat, 1600, [z])).toEqual([]); // under the floor of a no-fly band
  });

  it("offers a raise over a no-fly ceiling, measured above the ground", () => {
    const z = square(C, 30);
    z.ceilingM = 50;
    const out = checkZones(route([a, b], 40), null, flat, 1600, [z]);
    expect(out[0].neededAglM).toBe(50 + ZONE_MARGIN_M);
    expect(out[0].neededAboveTakeoffM).toBe(50 + ZONE_MARGIN_M);
    // On ground 20 m higher than the takeoff, the same height above the ground needs 20 m more above the takeoff.
    const hill: ElevationFn = (p) => (insideZone(p, z) ? 1620 : 1600);
    const out2 = checkZones(route([a, b], 70), null, hill, 1600, [z]);
    expect(out2[0].droneAglM).toBeCloseTo(50, 5);
    expect(out2[0].neededAboveTakeoffM).toBe(20 + 50 + ZONE_MARGIN_M);
  });

  it("flags a takeoff inside a no-fly zone (the climb passes through it)", () => {
    const out = checkZones(route([destination(C, 0, 200)], 40), C, flat, 1600, [square(C, 20)]);
    expect(out[0].reason).toBe("takeoffInside");
  });

  it("keep-in zones: every spot and leg inside, and between its floor and ceiling", () => {
    const k = square(C, 100, "keepIn");
    const inside = route([destination(C, 0, 50), destination(C, 90, 50)], 40);
    expect(checkZones(inside, C, flat, 1600, [k])).toEqual([]);
    const leaving = route([destination(C, 0, 50), destination(C, 90, 150), destination(C, 180, 50)], 40);
    const out = checkZones(leaving, C, flat, 1600, [k]);
    expect(out[0].reason).toBe("outside");
    expect(out[0].legs).toEqual([[0, 1], [1, 2]]);
    expect(checkZones(inside, destination(C, 0, 300), flat, 1600, [k])[0].reason).toBe("takeoffOutside");
    k.ceilingM = 30;
    expect(checkZones(inside, C, flat, 1600, [k])[0].reason).toBe("aboveCeiling");
    k.ceilingM = null; k.floorM = 60;
    const low = checkZones(inside, C, flat, 1600, [k]);
    expect(low[0].reason).toBe("belowFloor");
    expect(low[0].fromIndex).toBe(0); // the climb from the takeoff isn't held to the floor
    expect(low[0].neededAglM).toBe(60 + ZONE_MARGIN_M);
  });

  it("an override keeps the finding but marks it, and the warning says so", () => {
    const z = square(C, 30);
    const r = route([a, b], 40);
    const out = checkZones(r, null, flat, 1600, [z], [z.id]);
    expect(out[0].overridden).toBe(true);
    const w = zoneWarnings(out, [z], r);
    expect(w).toHaveLength(1);
    expect(w[0]).toMatchObject({ level: "info", obstacleId: `zone:${z.id}`, zoneId: z.id });
    expect(w[0].text).toMatch(/accept/);
  });

  it("warnings are plain English with the leg, and a raise when it helps", () => {
    const z = square(C, 30);
    z.name = "Shaft";
    z.ceilingM = 50;
    const r = route([a, b], 40);
    const w = zoneWarnings(checkZones(r, null, flat, 1600, [z]), [z], r);
    expect(w[0].level).toBe("danger");
    expect(w[0].text).toMatch(/^The leg from spot 1 to spot 2 enters your no-fly zone "Shaft"/);
    expect(w[0]).toMatchObject({ waypoint: 1, itemIndex: 0, raiseToM: 55, raiseRef: "ground" });
  });
});

describe("zones in the planner's checks", () => {
  it("computeMission lists zone warnings with an override id, and honours zone overrides", () => {
    const p = defaultPlan();
    p.takeoff = destination(C, 270, 250);
    p.settings.safeStartM = null;
    const it = newItem("waypoints", destination(C, 270, 150), p.drone) as WaypointsItem;
    it.points = [destination(C, 270, 150), destination(C, 90, 150)];
    it.aglM = 40;
    p.items.push(it);
    const z = square(C, 30);
    p.zones = [z];
    const c = computeMission(p, flat, []);
    expect(c.zoneConflicts).toHaveLength(1);
    const w = c.warnings.find((x) => (x as { obstacleId?: string }).obstacleId === `zone:${z.id}`);
    expect(w?.level).toBe("danger");
    expect(c.warnings.some((x) => x.level === "info" && /Checked against your 1 zone\. .*planning checks only/.test(x.text))).toBe(true);
    p.settings.ignoredObstacles = [`zone:${z.id}`];
    const c2 = computeMission(p, flat, []);
    expect(c2.zoneConflicts[0].overridden).toBe(true);
    expect(c2.warnings.some((x) => x.level === "danger" && /no-fly zone/.test(x.text))).toBe(false);
  });
});
