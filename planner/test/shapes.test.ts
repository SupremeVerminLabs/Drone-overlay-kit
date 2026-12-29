// The Dronelink-style shape features: orbit laps/arc/spiral, corridor, panorama, oblique grid, inspection, POIs and the
// circular facade. Synthetic places only.
import { describe, it, expect } from "vitest";
import { generateItem, generateRoute, obliqueSpacing, orbitGimbalDeg, splitLongLegs } from "../src/core/generate";
import {
  corridorLayout, facePoi, isTurnSpot, offsetLine, orbitOutline, panoramaShots, panoramaStats, poiUses, removePoi, shapeExtentPoints,
} from "../src/core/shapes";
import { APP_SECONDS_PER_WAYPOINT } from "../src/core/estimate";
import { buildMissionFile, defaultPlan, newItem, parseMissionFile } from "../src/core/missionFile";
import { addTerrainSpots, applyHeights } from "../src/core/heights";
import { estimate } from "../src/core/estimate";
import { retargetAims } from "../src/core/targeting";
import { overlapAtPct, shutterForSharp, spacingM } from "../src/core/camera";
import { gridStats } from "../src/ui/compute";
import { bearingDeg, destination, distanceM, normDeg, toLocal } from "../src/core/geo";
import type {
  CorridorItem, ElevationFn, FacadeItem, GridItem, InspectionItem, LatLon, OrbitItem, PanoramaItem, Plan, Poi, RawWaypoint, WaypointsItem,
} from "../src/core/types";

const O: LatLon = { lat: 40.0, lon: -105.0 };
const angDiff = (a: number, b: number) => Math.abs(((a - b + 540) % 360) - 180);
const photos = (r: RawWaypoint[]) => r.reduce((n, w) => n + w.actions.filter((a) => a.type === "photo").length, 0);

function orbit(extra: Partial<OrbitItem> = {}): OrbitItem {
  return {
    id: "o", type: "orbit", name: "O", aglM: 40, speedMps: 3, gimbalPitchDeg: -20, center: O, radiusM: 30, points: 12,
    clockwise: true, targetHeightM: 0, startAngleDeg: 0, autoGimbal: true, ...extra,
  };
}

describe("orbit upgrades", () => {
  it("an older orbit is unchanged: one lap, points spots", () => {
    const r = generateItem(orbit(), "MAVIC_AIR_2", 0);
    expect(r).toHaveLength(12);
    r.forEach((w, i) => {
      expect(distanceM(w, O)).toBeCloseTo(30, 1);
      expect(angDiff(bearingDeg(O, w), i * 30)).toBeLessThan(0.1);
      expect(angDiff(w.headingDeg!, bearingDeg(w, O))).toBeLessThan(0.2);
      expect(w.gimbalPitchDeg).toBeCloseTo(orbitGimbalDeg(40, 0, 30), 6);
      expect(w.aim).toMatchObject({ heightM: 0 });
    });
  });
  it("laps repeat the circle", () => {
    const r = generateItem(orbit({ laps: 3 }), "MAVIC_AIR_2", 0);
    expect(r).toHaveLength(36);
    expect(distanceM(r[0], r[12])).toBeLessThan(0.01);
  });
  it("a partial arc keeps the spacing, includes both ends and flies back and forth with laps", () => {
    const one = generateItem(orbit({ arcDeg: 90 }), "MAVIC_AIR_2", 0);
    expect(one).toHaveLength(4); // 0, 30, 60, 90
    expect(angDiff(bearingDeg(O, one[3]), 90)).toBeLessThan(0.1);
    const two = generateItem(orbit({ arcDeg: 90, laps: 2 }), "MAVIC_AIR_2", 0);
    expect(two).toHaveLength(7); // out 0..90, back 60..0
    expect(angDiff(bearingDeg(O, two[6]), 0)).toBeLessThan(0.1);
    expect(angDiff(bearingDeg(O, two[4]), 60)).toBeLessThan(0.1);
  });
  it("counter-clockwise arcs go the other way", () => {
    const r = generateItem(orbit({ arcDeg: 60, clockwise: false }), "MAVIC_AIR_2", 0);
    expect(angDiff(bearingDeg(O, r[r.length - 1]), 300)).toBeLessThan(0.1);
  });
  it("a spiral changes radius and height evenly and reaches the end values", () => {
    const r = generateItem(orbit({ endRadiusM: 60, endAglM: 70, laps: 2 }), "MAVIC_AIR_2", 0);
    expect(r).toHaveLength(25); // 2 x 12 plus a closing spot
    expect(distanceM(r[0], O)).toBeCloseTo(30, 1);
    expect(r[0].aglM).toBeCloseTo(40, 6);
    expect(distanceM(r[24], O)).toBeCloseTo(60, 1);
    expect(r[24].aglM).toBeCloseTo(70, 6);
    expect(r[12].aglM).toBeCloseTo(55, 6);
    for (let i = 1; i < r.length; i++) expect(r[i].aglM).toBeGreaterThan(r[i - 1].aglM);
    // Auto-aim follows the changing radius and height.
    expect(r[24].gimbalPitchDeg).toBeCloseTo(orbitGimbalDeg(70, 0, 60), 6);
  });
  it("aims at a POI instead of the centre", () => {
    const poi: Poi = { id: "poi-1", name: "Adit", ...destination(O, 0, 10), groundM: null, heightM: 5 };
    const r = generateItem(orbit({ poiId: "poi-1" }), "MAVIC_AIR_2", 0, undefined, [poi]);
    for (const w of r) {
      expect(w.poiId).toBe("poi-1");
      expect(angDiff(w.headingDeg!, bearingDeg(w, poi))).toBeLessThan(0.05);
      const f = facePoi(w, w.aglM, poi);
      expect(w.gimbalPitchDeg).toBeCloseTo(f.pitchDeg, 6);
    }
    // A POI id that no longer exists falls back to the centre.
    expect(generateItem(orbit({ poiId: "gone" }), "MAVIC_AIR_2", 0, undefined, [poi])[0].poiId).toBeUndefined();
  });
});

function corridor(extra: Partial<CorridorItem> = {}): CorridorItem {
  return {
    id: "c", type: "corridor", name: "C", aglM: 60, speedMps: 3, gimbalPitchDeg: -90,
    path: [destination(O, 270, 60), destination(O, 90, 60)], widthM: 40, passes: null, frontOverlapPct: 75, sideOverlapPct: 65, ...extra,
  };
}

describe("corridor", () => {
  it("passes from the width and side overlap, centred on the line, alternating direction", () => {
    const c = corridor();
    const sp = spacingM(60, "MAVIC_AIR_2", 75, 65, 0);
    const lay = corridorLayout(c, "MAVIC_AIR_2");
    expect(lay.passes).toBe(Math.ceil(40 / sp.lineSpacingM));
    expect(lay.lineSpacingM).toBeCloseTo(sp.lineSpacingM, 6);
    const r = generateItem(c, "MAVIC_AIR_2", 0);
    // Split the route into passes by heading (east then west alternately).
    const passes: RawWaypoint[][] = [];
    for (const w of r) {
      const last = passes[passes.length - 1];
      const dir = angDiff(w.headingDeg!, 90) < 45 ? "e" : "w";
      if (!last || (angDiff(last[last.length - 1].headingDeg!, 90) < 45 ? "e" : "w") !== dir) passes.push([w]); else last.push(w);
    }
    expect(passes).toHaveLength(lay.passes);
    passes.forEach((p, k) => {
      const north = toLocal(O, p[0]).y;
      expect(north).toBeCloseTo(-((k - (lay.passes - 1) / 2) * lay.lineSpacingM), 1); // first pass on the left (north) side going east
      for (let i = 1; i < p.length; i++) expect(distanceM(p[i - 1], p[i])).toBeLessThanOrEqual(sp.photoSpacingM + 0.01);
      expect(angDiff(p[1].headingDeg!, k % 2 === 0 ? 90 : 270)).toBeLessThan(0.5);
    });
    expect(photos(r)).toBe(r.length);
  });
  it("passes overrides the width", () => {
    expect(corridorLayout(corridor({ passes: 3 }), "MAVIC_AIR_2").passes).toBe(3);
    expect(corridorLayout(corridor({ passes: 30 }), "MAVIC_AIR_2").passes).toBe(9);
    expect(corridorLayout(corridor({ widthM: 1 }), "MAVIC_AIR_2").passes).toBe(1);
  });
  it("follows a bend with mitred corners", () => {
    const line = offsetLine([{ x: 0, y: 0 }, { x: 100, y: 0 }, { x: 100, y: 100 }], 10);
    expect(line[0]).toMatchObject({ x: 0, y: -10 });
    expect(line[1].x).toBeCloseTo(110, 6);
    expect(line[1].y).toBeCloseTo(-10, 6);
    expect(line[2].x).toBeCloseTo(110, 6);
  });
});

function pano(extra: Partial<PanoramaItem> = {}): PanoramaItem {
  return { id: "pano-x", type: "panorama", name: "P", aglM: 50, speedMps: 3, gimbalPitchDeg: 0, center: O, kind: "360", headingDeg: 0, hoverS: 1, ...extra };
}

describe("panorama", () => {
  it("360: 3 rows of 8 plus straight down, all turn-and-shoot over the centre", () => {
    const r = generateItem(pano(), "MAVIC_AIR_2", 2);
    expect(r).toHaveLength(25);
    expect(panoramaShots(pano()).filter((s) => s.pitchDeg === -30)).toHaveLength(8);
    expect(r[24].gimbalPitchDeg).toBe(-90);
    r.forEach((w, i) => {
      expect(distanceM(w, O)).toBeLessThan(0.001);
      expect(w.pano).toEqual({ group: "pano-x", shot: i + 1, of: 25 });
      expect(w.actions).toEqual([{ type: "hover", seconds: 1 }, { type: "photo" }]);
      expect(w.item).toBe(2);
      if (i > 0) expect(isTurnSpot(r[i - 1], w)).toBe(true);
    });
    expect(r.slice(0, 8).map((w) => w.headingDeg)).toEqual([0, 45, 90, 135, 180, 225, 270, 315]);
  });
  it("180: five headings 45 degrees apart centred on the heading", () => {
    const s = panoramaShots(pano({ kind: "180", headingDeg: 10 }));
    expect(s.map((x) => x.headingDeg)).toEqual([280, 325, 10, 55, 100]);
    expect(s.every((x) => x.pitchDeg === 0)).toBe(true);
  });
  it("custom rows and photos per row; a straight-down row is one photo", () => {
    expect(panoramaShots(pano({ kind: "custom", rows: [0, -45], perRow: 6 }))).toHaveLength(12);
    expect(panoramaShots(pano({ kind: "custom", rows: [-20, -90], perRow: 10 }))).toHaveLength(11);
  });
  it("photo count and time in the estimate; no hover = photo only", () => {
    const raw = generateItem(pano({ hoverS: 2 }), "MAVIC_AIR_2", 0);
    const route = applyHeights(raw, null, null, false);
    const est = estimate(route, null, "MAVIC_AIR_2", 3);
    expect(est.photos).toBe(25);
    expect(est.flightTimeS).toBeGreaterThanOrEqual(25 * 2);
    expect(generateItem(pano({ hoverS: 0 }), "MAVIC_AIR_2", 0)[0].actions).toEqual([{ type: "photo" }]);
  });
  it("never split as long legs and no terrain spots between its shots", () => {
    const raw = generateItem(pano(), "MAVIC_AIR_2", 0);
    expect(splitLongLegs(raw, 20)).toHaveLength(25);
    const bumpy: ElevationFn = (p) => 1000 + 30 * Math.sin(p.lat * 1e5) + 30 * Math.cos(p.lon * 1e5);
    const takeoff = destination(O, 180, 300);
    const t = addTerrainSpots(raw, takeoff, bumpy, { toleranceM: 1 });
    expect(t.added).toBe(0);
  });
});

describe("grid over treetops or roofs", () => {
  const poly = [{ x: -50, y: -50 }, { x: 50, y: -50 }, { x: 50, y: 50 }, { x: -50, y: 50 }].map((q) => destination(destination(O, 90, q.x), 0, q.y));
  const grid = (extra: Partial<GridItem> = {}): GridItem => ({
    id: "g", type: "grid", name: "G", aglM: 60, speedMps: 3, gimbalPitchDeg: -90, polygon: poly, frontOverlapPct: 75, sideOverlapPct: 65,
    angleDeg: 0, marginM: 0, crosshatch: false, treeDensityPct: 0, photoWidthPx: 4000, ...extra,
  });
  it("spaces photos for the set overlap on top, so there's more on the ground", () => {
    const top = spacingM(60, "MAVIC_AIR_2", 75, 65, 0, 20), open = spacingM(40, "MAVIC_AIR_2", 75, 65, 0);
    expect(top).toEqual(open); // spacing at 60 m over 20 m treetops = spacing at 40 m over open ground
    const g = gridStats(grid({ canopyM: 20 }), "MAVIC_AIR_2");
    expect([Math.round(g.front), Math.round(g.side)]).toEqual([75, 65]);
    expect(g.groundFront).toBeCloseTo(100 - 25 * (40 / 60), 6); // a third more ground under each photo
    expect(g.groundSide).toBeCloseTo(100 - 35 * (40 / 60), 6);
    expect(g.photos!).toBeGreaterThan(gridStats(grid(), "MAVIC_AIR_2").photos!);
    expect(() => generateItem(grid({ canopyM: 57 }), "MAVIC_AIR_2", 0)).toThrow(/less than 5 m/);
  });
  it("suggests a shutter that keeps the drone's movement under a pixel", () => {
    expect(shutterForSharp(2, 3)).toBe(160); // 3 m/s over 2 cm pixels needs 1/150 s
    expect(shutterForSharp(1, 10)).toBe(1000);
    expect(shutterForSharp(0.1, 10)).toBeNull();
    expect(overlapAtPct(25, 100)).toBe(75);
    expect(overlapAtPct(150, 100)).toBe(0);
  });
});

describe("oblique grid", () => {
  const poly = [{ x: -50, y: -50 }, { x: 50, y: -50 }, { x: 50, y: 50 }, { x: -50, y: 50 }].map((q) => destination(destination(O, 90, q.x), 0, q.y));
  const grid = (extra: Partial<GridItem> = {}): GridItem => ({
    id: "g", type: "grid", name: "G", aglM: 60, speedMps: 3, gimbalPitchDeg: -90, polygon: poly, frontOverlapPct: 75, sideOverlapPct: 65,
    angleDeg: 0, marginM: 0, crosshatch: false, treeDensityPct: 0, photoWidthPx: 4000, ...extra,
  });
  it("spacing grows 1/cos² along the line and 1/cos across", () => {
    const s = obliqueSpacing({ photoSpacingM: 10, lineSpacingM: 20 }, 30);
    expect(s.photoSpacingM).toBeCloseTo(10 / 0.75, 6);
    expect(s.lineSpacingM).toBeCloseTo(20 / Math.cos(Math.PI / 6), 6);
    expect(obliqueSpacing({ photoSpacingM: 10, lineSpacingM: 20 }, 0)).toEqual({ photoSpacingM: 10, lineSpacingM: 20 });
  });
  it("a tilt alone tilts the one pass and needs fewer photos", () => {
    const flat = generateItem(grid(), "MAVIC_AIR_2", 0);
    const tilt = generateItem(grid({ obliqueDeg: 30 }), "MAVIC_AIR_2", 0);
    expect(tilt.every((w) => w.gimbalPitchDeg === -60)).toBe(true);
    expect(tilt.length).toBeLessThan(flat.length);
  });
  it("four passes: straight down first, then facing north, east, south and west, each moved back", () => {
    const flat = generateItem(grid(), "MAVIC_AIR_2", 0);
    const r = generateItem(grid({ obliqueDeg: 30, obliquePasses: "four" }), "MAVIC_AIR_2", 0);
    expect(r.slice(0, flat.length).every((w) => w.gimbalPitchDeg === -90)).toBe(true);
    const rest = r.slice(flat.length);
    expect(rest.every((w) => w.gimbalPitchDeg === -60)).toBe(true);
    const order: number[] = [];
    for (const w of rest) if (order[order.length - 1] !== w.headingDeg) order.push(w.headingDeg!);
    expect(order).toEqual([0, 90, 180, 270]);
    // The north-facing pass flies south of the area's middle by about height x tan(tilt).
    const north = rest.filter((w) => w.headingDeg === 0);
    const meanY = north.reduce((s, w) => s + toLocal(O, w).y, 0) / north.length;
    expect(meanY).toBeCloseTo(-60 * Math.tan(Math.PI / 6), -1);
  });
  it("four passes with no tilt add nothing", () => {
    expect(generateItem(grid({ obliquePasses: "four" }), "MAVIC_AIR_2", 0)).toHaveLength(generateItem(grid(), "MAVIC_AIR_2", 0).length);
  });
});

describe("inspection", () => {
  const poi: Poi = { id: "poi-h", name: "Headframe", ...destination(O, 45, 20), groundM: 1500, heightM: 15 };
  const insp = (extra: Partial<InspectionItem> = {}): InspectionItem => ({
    id: "i", type: "inspection", name: "I", aglM: 20, speedMps: 2, gimbalPitchDeg: -30,
    points: [
      { ...O, aglM: 25, shots: [{ headingDeg: 0, gimbalPitchDeg: -10 }, { headingDeg: 90, gimbalPitchDeg: -20 }, { headingDeg: 180, gimbalPitchDeg: -45 }] },
      { ...destination(O, 90, 40), aglM: 30, shots: [{ headingDeg: 270, gimbalPitchDeg: 0 }] },
    ],
    ...extra,
  });
  it("one spot per point plus a turn-and-shoot spot per extra shot, each with a photo", () => {
    const r = generateItem(insp(), "MAVIC_AIR_2", 0);
    expect(r).toHaveLength(4);
    expect(r.map((w) => [w.headingDeg, w.gimbalPitchDeg, w.aglM])).toEqual([[0, -10, 25], [90, -20, 25], [180, -45, 25], [270, 0, 30]]);
    expect(isTurnSpot(r[0], r[1])).toBe(true);
    expect(isTurnSpot(r[2], r[3])).toBe(false);
    expect(photos(r)).toBe(4);
  });
  it("facing a POI works out the first shot only", () => {
    const it0 = insp();
    it0.points[0].poiId = "poi-h";
    const r = generateItem(it0, "MAVIC_AIR_2", 0, undefined, [poi]);
    expect(r[0].poiId).toBe("poi-h");
    expect(angDiff(r[0].headingDeg!, 45)).toBeLessThan(0.2);
    expect(r[0].gimbalPitchDeg).toBeCloseTo(-Math.atan2(25 - 15, 20) * 180 / Math.PI, 1);
    expect(r[1]).toMatchObject({ headingDeg: 90, gimbalPitchDeg: -20 });
    expect(r[1].poiId).toBeUndefined();
  });
});

describe("POIs on path spots and terrain-correct aim", () => {
  const poi: Poi = { id: "poi-a", name: "Adit", ...destination(O, 0, 100), groundM: null, heightM: 2 };
  const path: WaypointsItem = {
    id: "w", type: "waypoints", name: "W", aglM: 50, speedMps: 3, gimbalPitchDeg: -90,
    points: [{ ...O, id: "a", poiId: "poi-a" }, { ...destination(O, 90, 50), id: "b" }],
  };
  it("a spot facing a POI gets heading and tilt toward it; others keep theirs", () => {
    const r = generateItem(path, "MAVIC_AIR_2", 0, undefined, [poi]);
    expect(r[0].headingDeg).toBeCloseTo(0, 1);
    expect(r[0].gimbalPitchDeg).toBeCloseTo(-Math.atan2(48, 100) * 180 / Math.PI, 1);
    expect(r[0].poiId).toBe("poi-a");
    expect(r[1].poiId).toBeUndefined();
    expect(r[1].gimbalPitchDeg).toBe(-90);
  });
  it("retargetAims uses the real ground at the spot and the POI", () => {
    const plan: Plan = { ...defaultPlan(), takeoff: destination(O, 180, 10), items: [path], pois: [poi] };
    // The POI sits on ground 40 m lower than the spot.
    const elev: ElevationFn = (p) => (distanceM(p, poi) < 5 ? 960 : 1000);
    const route = retargetAims(applyHeights(generateRoute(plan), plan.takeoff, elev, true), plan, elev);
    const w = route.find((x) => x.poiId === "poi-a")!;
    expect(w.gimbalPitchDeg).toBeCloseTo(-Math.atan2(50 + 40 - 2, 100) * 180 / Math.PI, 1);
  });
});

describe("circular facade", () => {
  const f = (extra: Partial<FacadeItem> = {}): FacadeItem => ({
    id: "f", type: "facade", name: "Tower", aglM: 5, speedMps: 2, gimbalPitchDeg: 0, start: O, end: O, distanceM: 10, minAglM: 5, maxAglM: 25,
    frontOverlapPct: 70, sideOverlapPct: 60, shape: "circle", center: O, radiusM: 5, ...extra,
  });
  it("rows all the way round, out from the surface, level camera facing the centre, alternating direction", () => {
    const r = generateItem(f(), "MAVIC_AIR_2", 0);
    const per = r.filter((w) => w.aglM === 5).length;
    expect(per).toBeGreaterThanOrEqual(8);
    expect(r.length % per).toBe(0);
    for (const w of r) {
      expect(distanceM(w, O)).toBeCloseTo(15, 1);
      expect(w.gimbalPitchDeg).toBe(0);
      expect(angDiff(w.headingDeg!, bearingDeg(w, O))).toBeLessThan(0.2);
    }
    // The next row starts straight above where the last one ended.
    expect(distanceM(r[per - 1], r[per])).toBeLessThan(0.01);
    expect(r[per].aglM).toBeGreaterThan(r[per - 1].aglM);
    // A bigger tower needs more photos per row.
    const big = generateItem(f({ radiusM: 40 }), "MAVIC_AIR_2", 0);
    expect(big.filter((w) => w.aglM === 5).length).toBeGreaterThan(per);
  });
  it("a line facade is unchanged", () => {
    const line = newItem("facade", O, "MAVIC_AIR_2") as FacadeItem;
    const r = generateItem(line, "MAVIC_AIR_2", 0);
    expect(r.every((w) => normDeg(w.headingDeg! - bearingDeg(line.start, line.end)) === 90 || angDiff(w.headingDeg!, bearingDeg(line.start, line.end) + 90) < 0.01)).toBe(true);
  });
});

describe("mission file round trip", () => {
  function plan(): Plan {
    const p = defaultPlan();
    p.takeoff = destination(O, 180, 50);
    const poi: Poi = { id: "poi-1", name: "Adit", ...destination(O, 0, 30), groundM: null, heightM: 3 };
    p.pois = [poi];
    const c = newItem("corridor", O, p.drone) as CorridorItem;
    const pa = newItem("panorama", destination(O, 90, 80), p.drone) as PanoramaItem;
    const ins = newItem("inspection", destination(O, 0, 60), p.drone) as InspectionItem;
    ins.points[0].shots.push({ headingDeg: 120, gimbalPitchDeg: -60 });
    ins.points[0].poiId = "poi-1";
    const o = newItem("orbit", O, p.drone) as OrbitItem;
    Object.assign(o, { laps: 2, arcDeg: 180, endRadiusM: 45, endAglM: 55, poiId: "poi-1" });
    const g = newItem("grid", destination(O, 270, 150), p.drone) as GridItem;
    Object.assign(g, { obliqueDeg: 25, obliquePasses: "four", canopyM: 18 });
    const f = newItem("facade", destination(O, 180, 120), p.drone) as FacadeItem;
    Object.assign(f, { shape: "circle", center: destination(O, 180, 120), radiusM: 6 });
    const w = newItem("waypoints", destination(O, 45, 90), p.drone) as WaypointsItem;
    w.points[0].poiId = "poi-1";
    p.items = [c, pa, ins, o, g, f, w];
    return p;
  }
  it("every new field, the POIs and the route tags come back", () => {
    const p = plan();
    const route = applyHeights(generateRoute(p), p.takeoff, null, false);
    p.settings.terrainFollow = false;
    const est = estimate(route, p.takeoff, p.drone, 3);
    const file = buildMissionFile(p, route, est, "0.5.0", "2026-12-26T00:00:00Z", null, () => 900);
    expect(file.pois).toEqual([{ id: "poi-1", name: "Adit", lat: expect_round(p.pois![0].lat), lon: expect_round(p.pois![0].lon), groundM: 900, heightM: 3 }]);
    const text = JSON.stringify(file);
    const back = parseMissionFile(text);
    expect(back.plan.pois?.[0]).toMatchObject({ id: "poi-1", name: "Adit", groundM: 900, heightM: 3 });
    expect(back.plan.items.map((x) => x.type)).toEqual(["corridor", "panorama", "inspection", "orbit", "grid", "facade", "waypoints"]);
    expect(back.plan.items[3]).toMatchObject({ laps: 2, arcDeg: 180, endRadiusM: 45, endAglM: 55, poiId: "poi-1" });
    expect(back.plan.items[4]).toMatchObject({ obliqueDeg: 25, obliquePasses: "four", canopyM: 18 });
    expect(back.plan.items[5]).toMatchObject({ shape: "circle", radiusM: 6 });
    expect((back.plan.items[2] as InspectionItem).points[0]).toMatchObject({ poiId: "poi-1", shots: [{ headingDeg: 0 }, { headingDeg: 120, gimbalPitchDeg: -60 }] });
    expect((back.plan.items[6] as WaypointsItem).points[0].poiId).toBe("poi-1");
    expect(back.plan.items[0]).toMatchObject({ widthM: 40, passes: null, frontOverlapPct: 75 });
    expect(back.plan.items[1]).toMatchObject({ kind: "360", hoverS: 1 });
    // Route tags survive and the route regenerates to the same spots.
    const panoSpots = back.route.filter((x) => x.pano);
    expect(panoSpots).toHaveLength(25);
    expect(panoSpots[3].pano).toMatchObject({ shot: 4, of: 25 });
    expect(back.route.filter((x) => x.poiId === "poi-1").length).toBe(route.filter((x) => x.poiId === "poi-1").length);
    const again = generateRoute(back.plan);
    expect(again).toHaveLength(route.length);
    // Spots without tags keep the older keys exactly.
    const plain = file.route.find((x) => !x.poiId && !x.pano)!;
    expect(Object.keys(plain)).toEqual(["index", "lat", "lon", "altM", "aglM", "groundM", "speedMps", "headingDeg", "gimbalPitchDeg", "actions", "item"]);
  });
  it("a file with no POIs has no pois field", () => {
    const p = defaultPlan();
    p.takeoff = O;
    p.settings.terrainFollow = false;
    p.items = [newItem("orbit", O, p.drone)];
    const route = applyHeights(generateRoute(p), p.takeoff, null, false);
    const file = buildMissionFile(p, route, estimate(route, p.takeoff, p.drone, 3), "0.5.0", "2026-12-26T00:00:00Z", null);
    expect("pois" in file).toBe(false);
  });
  it("a circular facade without start and end still opens", () => {
    const text = JSON.stringify({
      format: "dronesurvey-mission", version: 1, takeoff: O, route: [],
      plan: { items: [{ id: "f", type: "facade", name: "T", shape: "circle", center: O, radiusM: 4, distanceM: 8, minAglM: 5, maxAglM: 20 }] },
    });
    const f = parseMissionFile(text).plan.items[0] as FacadeItem;
    expect(f).toMatchObject({ shape: "circle", radiusM: 4 });
    expect(distanceM(f.start, O)).toBeCloseTo(4, 1);
  });
});

function expect_round(v: number): number { return Math.round(v * 1e7) / 1e7; }

describe("map and panel helpers", () => {
  it("panorama stats: photos and the drone app's time with hovers", () => {
    expect(panoramaStats(pano({ hoverS: 2 }))).toEqual({ photos: 25, timeS: 25 * (APP_SECONDS_PER_WAYPOINT + 2) });
    expect(panoramaStats(pano({ kind: "180", hoverS: 0 })).photos).toBe(5);
  });
  it("orbit outline: none for a plain circle, an arc for a partial orbit, a widening line for a spiral", () => {
    expect(orbitOutline(orbit())).toBeNull();
    const arc = orbitOutline(orbit({ arcDeg: 90 }))!;
    expect(angDiff(bearingDeg(O, arc[0]), 0)).toBeLessThan(0.1);
    expect(angDiff(bearingDeg(O, arc[arc.length - 1]), 90)).toBeLessThan(0.1);
    const sp = orbitOutline(orbit({ endRadiusM: 60, laps: 2 }))!;
    expect(distanceM(O, sp[0])).toBeCloseTo(30, 0);
    expect(distanceM(O, sp[sp.length - 1])).toBeCloseTo(60, 0);
    expect(sp.length).toBeGreaterThan(100); // two laps at 5 degrees
  });
  it("extent points cover each new shape", () => {
    const c = newItem("corridor", O, "MAVIC_AIR_2") as CorridorItem;
    const e = shapeExtentPoints(c, 10);
    expect(Math.max(...e.map((p) => Math.abs(toLocal(O, p).y)))).toBeCloseTo(c.widthM / 2 + 10, 0);
    const tower: FacadeItem = { ...(newItem("facade", O, "MAVIC_AIR_2") as FacadeItem), shape: "circle", center: O, radiusM: 5, distanceM: 10 };
    expect(Math.max(...shapeExtentPoints(tower).map((p) => distanceM(O, p)))).toBeCloseTo(15, 0);
    expect(shapeExtentPoints(pano())).toHaveLength(1);
    expect(shapeExtentPoints(orbit({ endRadiusM: 80 })).some((p) => Math.abs(distanceM(O, p) - 80) < 0.5)).toBe(true);
  });
  it("deleting a POI clears every reference and keeps the last facing on the spots", () => {
    const poi: Poi = { id: "poi-z", name: "Tree", ...destination(O, 90, 50), groundM: null, heightM: 0 };
    const w: WaypointsItem = { id: "w", type: "waypoints", name: "W", aglM: 50, speedMps: 3, gimbalPitchDeg: -90, points: [{ ...O, id: "a", poiId: "poi-z" }, { ...destination(O, 0, 10), id: "b" }] };
    const o = orbit({ poiId: "poi-z" });
    const ins: InspectionItem = { id: "i", type: "inspection", name: "I", aglM: 20, speedMps: 2, gimbalPitchDeg: -30, points: [{ ...O, aglM: 20, poiId: "poi-z", shots: [{ headingDeg: 0, gimbalPitchDeg: 0 }] }] };
    const plan = { items: [w, o, ins] as Plan["items"], pois: [poi] };
    expect(poiUses(plan, "poi-z")).toBe(3);
    expect(removePoi(plan, "poi-z")).toBe(true);
    expect(plan.pois).toBeUndefined();
    expect(poiUses(plan, "poi-z")).toBe(0);
    expect(w.points[0].poiId).toBeUndefined();
    expect(w.points[0].headingDeg).toBeCloseTo(90, 0);
    expect(w.points[0].gimbalPitchDeg).toBeCloseTo(-45, 0);
    expect(o.poiId).toBeUndefined();
    expect(ins.points[0].shots[0].headingDeg).toBeCloseTo(90, 0);
    expect(removePoi(plan, "nope")).toBe(false);
  });
  it("facePoi straight below keeps the heading and looks down", () => {
    const f = facePoi(O, 30, { id: "p", name: "P", ...O, groundM: null, heightM: 0 });
    expect(f.headingDeg).toBeNull();
    expect(f.pitchDeg).toBe(-90);
  });
});
