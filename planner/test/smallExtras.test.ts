// The four small extras: lidar file ground import, the Wi-Fi match code, zone override reasons, the phone's progress record.
// Synthetic data only.
import { describe, it, expect } from "vitest";
import { fillGaps, groundGridFromCloud } from "../src/core/lidarGround";
import { GeoTiffError, GroundModel } from "../src/core/geotiff";
import type { PointCloud } from "../src/core/models/pointCloud";
import { matchCode } from "../src/core/transfer";
import { parsePhoneProgress, phoneDoneWords, phoneResumeIndex } from "../src/core/phoneProgress";
import { checkZones, polygonZone, zoneOverrideNote } from "../src/core/zones";
import { buildMissionFile, defaultPlan, newItem, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { computeMission } from "../src/ui/compute";
import { destination, toLocal } from "../src/core/geo";
import { fromUtm } from "../src/core/utm";
import type { ElevationFn, LatLon, RouteWaypoint, WaypointsItem } from "../src/core/types";

/** A 40 x 40 m cloud in UTM 13N on a 1-in-10 slope: ground points every 0.5 m (with a hole), plus tree points 15 m up. */
function cloud(opts: { cls?: boolean; crs?: PointCloud["crs"] } = {}): PointCloud {
  const pts: number[] = [], cls: number[] = [];
  const e0 = 480000, n0 = 4428000;
  for (let x = 0; x < 40; x += 0.5) for (let y = 0; y < 40; y += 0.5) {
    const hole = x >= 20 && x < 22 && y >= 20 && y < 22; // a 2 m gap, as under a roof
    if (!hole) { pts.push(e0 + x, n0 + y, 1500 + y * 0.1); cls.push(2); }
    if ((x * 2) % 8 === 0 && (y * 2) % 8 === 0) { pts.push(e0 + x, n0 + y, 1515 + y * 0.1); cls.push(5); }
  }
  const origin: [number, number, number] = [e0 + 20, n0 + 20, 1500];
  const xyz = new Float32Array(pts.length);
  for (let i = 0; i < pts.length; i += 3) { xyz[i] = pts[i] - origin[0]; xyz[i + 1] = pts[i + 1] - origin[1]; xyz[i + 2] = pts[i + 2] - origin[2]; }
  return {
    count: cls.length, xyz, rgb: null, cls: opts.cls === false ? null : Uint8Array.from(cls), views: null, origin,
    bounds: { minX: e0, minY: n0, minZ: 1500, maxX: e0 + 40, maxY: n0 + 40, maxZ: 1520 },
    crs: opts.crs !== undefined ? opts.crs : { kind: "utm", zone: 13, south: false, datum: "NAD83", epsg: 26913, vertical: "navd88", label: "UTM zone 13N (NAD83)" },
    format: "laz", inFile: cls.length,
  };
}

describe("lidar file ground import", () => {
  it("averages ground points into cells, leaves the trees out and fills a small gap", () => {
    const g = groundGridFromCloud(cloud());
    expect(g.dx).toBe(1);
    expect(g.crs).toMatchObject({ kind: "utm", zone: 13, epsg: 26913 });
    const m = new GroundModel("tile.laz", g);
    expect(m.filled).toBe(1); // the 2 m hole is filled from round it
    const at = (x: number, y: number): LatLon => fromUtm(480000 + x, 4428000 + y, 13, false, g.crs.kind === "utm" ? g.crs.ellipsoid : undefined);
    expect(m.sample(at(10.5, 10.5))!).toBeCloseTo(1501.05, 1); // the slope, never the 15 m treetops
    expect(m.sample(at(21, 21))!).toBeCloseTo(1502.1, 0);
    expect(m.maxM).toBeLessThan(1505);
    expect(m.sample(at(-50, 0))).toBeNull();
  });

  it("refuses a cloud with no classes, no ground or no UTM zone", () => {
    expect(() => groundGridFromCloud(cloud({ cls: false }))).toThrow(GeoTiffError);
    expect(() => groundGridFromCloud(cloud({ crs: { kind: "other", vertical: "unknown", label: "EPSG:2232 (not read by the planner)" } }))).toThrow(/EPSG:2232/);
    expect(() => groundGridFromCloud(cloud({ crs: null }))).toThrow(/UTM/);
    const c = cloud(); c.cls!.fill(5);
    expect(() => groundGridFromCloud(c)).toThrow(/no ground points/);
  });

  it("fills a cell only from 3 or more neighbours", () => {
    const d = Float32Array.from([1, 1, NaN, NaN, NaN, NaN, 1, NaN, NaN]);
    const out = fillGaps(d, 3, 3);
    expect(out[3]).toBe(1); // neighbours 0, 1, 6
    expect(Number.isNaN(out[8])).toBe(true); // no filled neighbour
  });
});

describe("match code", () => {
  it("is six digits from the file's SHA-256, the same vector as the phone's test", () => {
    expect(matchCode("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")).toBe("012 610");
    expect(matchCode("0000000100000000000000000000000000000000000000000000000000000000")).toBe("000 001");
    expect(matchCode("not a hash")).toBe("");
  });
});

describe("phone progress record", () => {
  const text = [
    "# DroneSurvey mission progress v1",
    `key,${"ab".repeat(32)}:Barn roof.dsmission`,
    "name,Barn roof",
    "total,10",
    "updated,1767100000000",
    "done,0,1767099000000", "done,1,1767099001000", "done,2,1767099002000", "done,6,1767099003000",
    "done,x,y", "done,40,1",
  ].join("\n");

  it("reads what the phone writes and resumes where the phone would", () => {
    const p = parsePhoneProgress(text)!;
    expect(p).toMatchObject({ sha256: "ab".repeat(32), name: "Barn roof", total: 10, done: [0, 1, 2, 6], updatedMs: 1767100000000 });
    expect(phoneResumeIndex(p)).toBe(7); // after the highest done spot, like the phone
    expect(phoneDoneWords(p)).toBe("Done: spots 1–3, 7 of 10");
    expect(phoneResumeIndex({ done: [7, 8, 9], total: 10 })).toBe(0);
    expect(phoneResumeIndex({ done: [], total: 10 })).toBeNull();
    expect(phoneDoneWords({ done: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9], total: 10 })).toBe("Done: all 10 spots");
  });

  it("refuses anything else", () => {
    expect(parsePhoneProgress("hello")).toBeNull();
    expect(parsePhoneProgress("# DroneSurvey mission progress v1\nname,x\ntotal,3")).toBeNull(); // no key
  });
});

describe("zone override reasons", () => {
  const C: LatLon = { lat: 40.0, lon: -105.0 };
  const flat: ElevationFn = () => 1600;
  const square = polygonZone("Neighbour's yard", "noFly", [0, 90, 180, 270].map((b) => destination(C, b + 45, 30 * Math.SQRT2)));
  const route = (pts: LatLon[]): RouteWaypoint[] => pts.map((p, i) => ({ ...p, altM: 40, aglM: 40, item: 0, index: i } as unknown as RouteWaypoint));

  it("names the zone and what the route did there", () => {
    const [c] = checkZones(route([destination(C, 270, 200), destination(C, 90, 200)]), null, flat, 1600, [square]);
    expect(zoneOverrideNote(c, square)).toBe(`No-fly zone "Neighbour's yard": the leg from spot 1 to spot 2 goes inside it`);
  });

  it("the pilot's reasons go in the mission file and come back", () => {
    const p = defaultPlan();
    p.settings.safeStartM = null;
    p.takeoff = { ...C };
    const it = newItem("waypoints", C, p.drone) as WaypointsItem;
    it.points = [{ ...destination(C, 0, 50) }, { ...destination(C, 90, 50) }];
    p.items = [it];
    p.settings.ignoredObstacles = ["zone:z1"];
    p.settings.obstacleOverrideNotes = { "zone:z1": `No-fly zone "Yard": the takeoff point is inside it` };
    p.settings.overrideReasons = { "zone:z1": "Owner said yes on Dec 30" };
    const slope: ElevationFn = (q) => 1500 + toLocal(C, q).y * 0.1;
    const c = computeMission(p, slope, []);
    const file = JSON.parse(serializeMission(buildMissionFile(p, c.route, c.est, "test", "2026-12-30T00:00:00Z", c.takeoffGroundM)));
    expect(file.settings.overrideReasons).toEqual({ "zone:z1": "Owner said yes on Dec 30" });
    const back = parseMissionFile(JSON.stringify(file));
    expect(back.plan.settings.overrideReasons).toEqual({ "zone:z1": "Owner said yes on Dec 30" });
  });
});
