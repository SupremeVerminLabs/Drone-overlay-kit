import { HeightsIncompleteError } from "../src/core/missionFile";
import { describe, it, expect } from "vitest";
import { exportLitchiCsv, importLitchiCsv, looksLikeLitchiCsv, parseCsv, LITCHI_HEADER, LITCHI_LABEL } from "../src/core/litchi";
import type { Plan, RouteWaypoint, WaypointsItem } from "../src/core/types";

// Synthetic points only (around 40.0, -105.0).
const plan = (over: Partial<Plan["settings"]> = {}, items: Plan["items"] = []): Plan => ({
  name: "Test", drone: "MAVIC_AIR_2", takeoff: { lat: 39.9995, lon: -105 },
  settings: { speedMps: 3, terrainFollow: true, elevationSource: "x", finishAction: "hover", maxLegM: 95, ...over },
  items,
});
const wp = (o: Partial<RouteWaypoint> & { index: number; lat: number; lon: number }): RouteWaypoint => ({
  aglM: 30, altM: 30, groundM: 1600, speedMps: 3, headingDeg: null, gimbalPitchDeg: -90, actions: [], item: 0, ...o,
});
const route: RouteWaypoint[] = [
  wp({ index: 0, lat: 40.0, lon: -105.0, altM: 30, speedMps: 2, actions: [{ type: "photo" }] }),
  wp({ index: 1, lat: 40.0005, lon: -105.0, altM: 35.25, speedMps: 2.5, headingDeg: 90, gimbalPitchDeg: -45.4, actions: [{ type: "photo" }, { type: "hover", seconds: 3 }] }),
  wp({ index: 2, lat: 40.0005, lon: -104.9995, altM: 40, speedMps: 3, headingDeg: 300, gimbalPitchDeg: -30 }),
];
const pad = (n: number) => Array.from({ length: n }, () => "-1,0").join(",");

describe("Litchi CSV export", () => {
  it("writes the exact header Litchi Mission Hub uses (15 action pairs, metres)", () => {
    const { csv } = exportLitchiCsv(plan(), route);
    const header = csv.split("\r\n")[0];
    expect(header.startsWith("latitude,longitude,altitude(m),heading(deg),curvesize(m),rotationdir,gimbalmode,gimbalpitchangle,actiontype1,actionparam1,")).toBe(true);
    expect(header.endsWith(",actiontype15,actionparam15,altitudemode,speed(m/s),poi_latitude,poi_longitude,poi_altitude(m),poi_altitudemode,photo_timeinterval,photo_distinterval")).toBe(true);
    expect(header.split(",")).toHaveLength(46);
    expect(LITCHI_HEADER).toHaveLength(46);
  });

  it("writes exact rows: heights above takeoff, headings, turn direction, gimbal, actions, shifted speeds", () => {
    const { csv, rows } = exportLitchiCsv(plan(), route);
    const lines = csv.split("\r\n");
    expect(lines).toHaveLength(4); // CRLF between rows, no trailing newline
    expect(csv.endsWith("\r\n")).toBe(false);
    // Row 1: no heading of its own, so it faces the next spot (due north = 0). Speed is the NEXT spot's (2.5).
    expect(lines[1]).toBe(`40,-105,30,0,0,0,2,-90,1,0,${pad(14)},0,2.5,0,0,0,0,-1,-1`);
    // Row 2: heading 90 with actions, so "rotate aircraft 90" comes first; hover 3 s = stay 3000 ms; gimbal rounded.
    expect(lines[2]).toBe(`40.0005,-105,35.3,90,0,0,2,-45,4,90,1,0,0,3000,${pad(12)},0,3,0,0,0,0,-1,-1`);
    // Row 3: 90 -> 300 is shorter counter-clockwise (rotationdir 1). Last row: speed 0 (Litchi's cruise speed).
    expect(lines[3]).toBe(`40.0005,-104.9995,40,300,0,1,2,-30,${pad(15)},0,0,0,0,0,0,-1,-1`);
    expect(rows).toHaveLength(3);
  });

  it("moves each speed up one row (Litchi: leaving leg; planner: arriving leg)", () => {
    const r = [0, 1, 2, 3].map((i) => wp({ index: i, lat: 40 + i * 0.0003, lon: -105, speedMps: [1, 1.5, 2, 2.75][i] }));
    const speeds = exportLitchiCsv(plan(), r).rows.map((row) => row[LITCHI_HEADER.indexOf("speed(m/s)")]);
    expect(speeds).toEqual(["1.5", "2", "2.8", "0"]);
  });

  it("rounds positions to 7 decimals, heights to 0.1 and never writes exponent form or -0", () => {
    const r = [wp({ index: 0, lat: 40.123456789, lon: -105.000000049, altM: 0.04, gimbalPitchDeg: -0.2, headingDeg: 359.7 })];
    const row = exportLitchiCsv(plan(), r).rows[0];
    expect(row.slice(0, 4)).toEqual(["40.1234568", "-105", "0", "0"]);
    expect(row[7]).toBe("0");
  });

  it("splits hovers longer than 32 s and drops actions past 15, saying so", () => {
    const many = Array.from({ length: 16 }, () => ({ type: "photo" as const }));
    const r = [
      wp({ index: 0, lat: 40, lon: -105, actions: [{ type: "hover", seconds: 70 }] }),
      wp({ index: 1, lat: 40.0003, lon: -105, actions: many }),
    ];
    const out = exportLitchiCsv(plan(), r);
    expect(out.rows[0].slice(8, 14)).toEqual(["0", "32000", "0", "32000", "0", "6000"]);
    expect(out.rows[1].slice(8, 38).filter((_, i) => i % 2 === 0).every((t) => t === "1")).toBe(true);
    const text = out.report.map((n) => n.text).join("\n");
    expect(text).toMatch(/Waypoint 2 had more than 15 actions/);
    expect(text).toMatch(/split into several "stay for" actions/);
  });

  it("maps video start and stop and leaves POI columns at 0 and photo intervals off", () => {
    const r = [wp({ index: 0, lat: 40, lon: -105, actions: [{ type: "videoStart" }, { type: "videoStop" }] })];
    const row = exportLitchiCsv(plan(), r).rows[0];
    expect(row.slice(8, 12)).toEqual(["2", "0", "3", "0"]);
    expect(row.slice(-6)).toEqual(["0", "0", "0", "0", "-1", "-1"]);
  });

  it("reports what Litchi can't hold: label, terrain follow, flattened shapes, unconfirmed waypoint limit", () => {
    const grid: Plan["items"][number] = {
      id: "g", type: "grid", name: "A", aglM: 60, speedMps: 3, gimbalPitchDeg: -90, polygon: [], frontOverlapPct: 75,
      sideOverlapPct: 65, angleDeg: 0, marginM: 5, crosshatch: false, treeDensityPct: 0, photoWidthPx: 4000,
    };
    const big = Array.from({ length: 120 }, (_, i) => wp({ index: i, lat: 40 + i * 0.0001, lon: -105 }));
    const rep = exportLitchiCsv(plan({}, [grid]), big).report;
    const text = rep.map((n) => `${n.kind}: ${n.text}`).join("\n");
    expect(rep[0]).toEqual({ kind: "check", text: LITCHI_LABEL });
    expect(text).toMatch(/changed: Terrain follow is baked in/);
    expect(text).toMatch(/lost: 1 shape \(area grid\) was flattened/);
    expect(text).toMatch(/120 waypoints\. Litchi is often said to allow at most 99 per mission \(unconfirmed\)/);
    expect(text).toMatch(/Heading Mode to Custom/);
    // Terrain follow on with a ground height missing: no file at all, the same block as saving a flight file.
    expect(() => exportLitchiCsv(plan(), [wp({ index: 0, lat: 40, lon: -105, groundM: null })])).toThrow(HeightsIncompleteError);
  });

  it("an empty route gives just the header and says so", () => {
    const out = exportLitchiCsv(plan(), []);
    expect(out.csv).toBe(LITCHI_HEADER.join(","));
    expect(out.report[0].kind).toBe("lost");
  });
});

describe("Litchi CSV import", () => {
  it("round-trips an export: positions, heights, headings, gimbal and actions", () => {
    const { csv } = exportLitchiCsv(plan(), route);
    const res = importLitchiCsv(csv, "Back again");
    expect(res.items).toHaveLength(1);
    const it0 = res.items[0] as WaypointsItem;
    expect(it0.name).toBe("Back again");
    expect(it0.points.map((p) => [p.lat, p.lon])).toEqual([[40, -105], [40.0005, -105], [40.0005, -104.9995]]);
    expect(it0.points.map((p) => p.aglM ?? it0.aglM)).toEqual([30, 35.3, 40]);
    expect(it0.points[1].headingDeg).toBe(90);
    expect(it0.points[1].gimbalPitchDeg ?? it0.gimbalPitchDeg).toBe(-45);
    expect(it0.points[1].actions).toEqual([{ type: "photo" }, { type: "hover", seconds: 3 }]);
    expect(it0.points[2].actions).toBeUndefined();
    expect(res.heightRef).toBe("aboveTakeoff");
    expect(res.notes.join("\n")).toMatch(/above the takeoff point \(altitudemode 0\)/);
    expect(it0.speedMps).toBeLessThanOrEqual(3);
  });

  it("altitudemode 1 means above ground", () => {
    const csv = "latitude,longitude,altitude(m),altitudemode\n40,-105,25,1\n40.001,-105,25,1\n";
    const res = importLitchiCsv(csv);
    expect(res.heightRef).toBe("aboveGround");
    expect((res.items[0] as WaypointsItem).aglM).toBe(25);
    expect(res.notes.join("\n")).toMatch(/keep terrain follow on/);
  });

  it("reads feet headers, semicolons, quotes and a BOM, and reports mixed modes", () => {
    const csv = '\uFEFFlatitude;longitude;altitude(ft);altitudemode\r\n"40";-105;100;0\r\n40.001;-105;200;1\r\n';
    const res = importLitchiCsv(csv);
    const pts = (res.items[0] as WaypointsItem).points;
    const it0 = res.items[0] as WaypointsItem;
    expect(pts.map((p) => p.aglM ?? it0.aglM)).toEqual([30.48, 60.96]);
    expect(res.heightRef).toBe("mixed");
  });

  it("drops what it can't use and says so: curves, intervals, extra turns, unknown codes, bad rows", () => {
    const h = "latitude,longitude,altitude(m),heading(deg),curvesize(m),gimbalmode,gimbalpitchangle,actiontype1,actionparam1,actiontype2,actionparam2,actiontype3,actionparam3,actiontype4,actionparam4,altitudemode,speed(m/s),photo_timeinterval,photo_distinterval";
    const rows = [
      "40,-105,30,45,5,2,-60,4,10,1,0,4,100,9,0,0,20,2,-1",
      "abc,-105,30,0,0,2,-60,-1,0,-1,0,-1,0,-1,0,0,0,-1,-1",
      "40.001,-105,30,0,0,0,0,5,30,-1,0,-1,0,-1,0,0,2,-1,-1",
    ];
    const res = importLitchiCsv([h, ...rows].join("\n"));
    const it0 = res.items[0] as WaypointsItem;
    expect(it0.points).toHaveLength(2);
    expect(it0.points[0].headingDeg).toBe(10); // the first rotate action wins over the heading column
    expect(it0.points[0].actions).toEqual([{ type: "photo" }]);
    expect(it0.points[1].gimbalPitchDeg ?? it0.gimbalPitchDeg).toBe(0); // tilt action, limited to level
    expect(it0.speedMps).toBe(15); // 20 m/s capped to the app's limit
    expect(it0.points[1].speedMps).toBeUndefined(); // row 1 left at 20 -> capped 15 = the path's speed
    const n = res.notes.join("\n");
    expect(n).toMatch(/1 extra "rotate aircraft" action was dropped/);
    expect(n).toMatch(/codes this planner doesn't know \(9\)/);
    expect(n).toMatch(/1 waypoint had a curve/);
    expect(n).toMatch(/photos on a timer or by distance/);
    expect(n).toMatch(/1 row was skipped/);
    expect(n).toMatch(/different speeds/);
    expect(n).toMatch(/above the DroneSurvey app's 15 m\/s limit/);
    expect(n).toMatch(/last row's speed/);
  });

  it("keeps per-leg speeds, moved down one spot (Litchi: leaving; planner: arriving)", () => {
    const csv = "latitude,longitude,altitude(m),speed(m/s)\n40,-105,30,2\n40.001,-105,30,1.5\n40.002,-105,30,2\n40.003,-105,30,0\n";
    const it0 = importLitchiCsv(csv).items[0] as WaypointsItem;
    expect(it0.speedMps).toBe(2);
    expect(it0.points.map((p) => p.speedMps ?? it0.speedMps)).toEqual([2, 2, 1.5, 2]);
  });

  it("works out a fixed gimbal angle toward a point of interest", () => {
    const csv = "latitude,longitude,altitude(m),gimbalmode,gimbalpitchangle,altitudemode,poi_latitude,poi_longitude,poi_altitude(m),poi_altitudemode\n40,-105,50,1,0,0,40.0004496,-105,0,0\n";
    const it0 = importLitchiCsv(csv).items[0] as WaypointsItem;
    const pitch = it0.points[0].gimbalPitchDeg ?? it0.gimbalPitchDeg;
    expect(pitch).toBeCloseTo(-45, 0); // 50 m up, 50 m away
  });

  it("all-zero headings with no turn actions mean 'face the way of travel'", () => {
    const res = importLitchiCsv("latitude,longitude,altitude(m),heading(deg)\n40,-105,30,0\n40.001,-105,30,0\n");
    expect((res.items[0] as WaypointsItem).points.every((p) => p.headingDeg === undefined)).toBe(true);
  });

  it("refuses files without positions and recognises Litchi headers", () => {
    expect(() => importLitchiCsv("a,b\n1,2\n")).toThrow(/latitude and longitude/);
    expect(looksLikeLitchiCsv(LITCHI_HEADER.join(","))).toBe(true);
    expect(looksLikeLitchiCsv("lat;lng;alt")).toBe(true);
    expect(looksLikeLitchiCsv("name,value")).toBe(false);
    expect(parseCsv('a,"b,""c"""\r\n\r\n1,2')).toEqual([["a", 'b,"c"'], ["1", "2"]]);
  });
});
