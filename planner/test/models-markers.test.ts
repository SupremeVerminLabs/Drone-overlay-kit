import { describe, expect, it } from "vitest";
import { checkpointReport, controlInFrame, parsePoints, pointsTxt, spotsKml, suggestMarkerSpots, utmHeaderFor } from "../src/core/models/markers";
import { parseControlFile } from "../src/core/models/scale";
import { fromUtm, toUtm } from "../src/core/utm";

describe("ground marker layout", () => {
  it("puts control at the corners and middle and checkpoints in between, more on a big site", () => {
    const small = suggestMarkerSpots({ west: -120.801, south: 38.9, east: -120.799, north: 38.9015 }); // ~170 x 170 m
    expect(small.filter((s) => !s.check).map((s) => s.name)).toEqual(["gcp0", "gcp1", "gcp2", "gcp3", "gcp4"]);
    expect(small.filter((s) => s.check).map((s) => s.name)).toEqual(["chk5", "chk6"]);
    // inside the area, 15 m in from the edge
    for (const s of small) expect(s.lat > 38.9 && s.lat < 38.9015 && s.lon > -120.801 && s.lon < -120.799).toBe(true);
    expect((small[0].lat - 38.9) * 111_000).toBeCloseTo(15, 0);
    const big = suggestMarkerSpots({ west: -120.81, south: 38.9, east: -120.8, north: 38.906 }); // ~870 x 670 m
    expect(big.filter((s) => !s.check)).toHaveLength(9);
    expect(big.filter((s) => s.check)).toHaveLength(4);
    expect(spotsKml(small, "Site & spots")).toMatch(/<name>Marker 5 · chk5 \(checkpoint\)<\/name>.*-120\.\d{7},38\.\d{7},0/s);
    expect(spotsKml(small, "Site & spots")).toMatch(/Site &amp; spots/);
  });
});

describe("surveyed points", () => {
  it("reads the marker finder's points.txt, which the phone app also shares", () => {
    const f = parsePoints("EPSG:4326\n0 -120.800012 38.900013 512.31 north_gate\n# a comment\n1 -120.801050 38.900520 515.02\n", { heightRef: "ellipsoid", utmHeader: null });
    expect(f.problems).toEqual([]);
    expect(f.points.map((p) => [p.id, p.name])).toEqual([[0, "north_gate"], [1, "gcp1"]]);
    expect(pointsTxt(f).split("\n")[1]).toBe("0 -120.80001200 38.90001300 512.310 north_gate");
  });

  it("reads a GNSS receiver's CSV, picks the height column that matches, and takes marker numbers from names", () => {
    const csv = "Name,Code,Easting,Northing,Elevation,Longitude,Latitude,Ellipsoidal height\nGCP 3,,680000,4310000,790.1,-120.9,38.9,812.4\nchk7,,680050,4310050,791.2,-120.8994,38.9004,813.5\n";
    const e = parsePoints(csv, { heightRef: "ellipsoid", utmHeader: null });
    expect(e.problems).toEqual([]);
    expect(e.header).toBe("EPSG:4326");
    expect(e.points.map((p) => [p.id, p.name, p.x, p.z])).toEqual([[3, "GCP_3", -120.9, 812.4], [7, "chk7", -120.8994, 813.5]]);
    expect(parsePoints(csv, { heightRef: "navd88", utmHeader: null }).points[0].z).toBe(790.1);
    // easting/northing only: needs a zone
    const grid = "point;e;n;z\n4;680000;4310000;800\n";
    expect(parsePoints(grid, { heightRef: "navd88", utmHeader: null }).problems.join(" ")).toMatch(/UTM zone/);
    const g = parsePoints(grid, { heightRef: "navd88", utmHeader: "EPSG:32610" });
    expect(g.problems).toEqual([]);
    expect(pointsTxt(g)).toBe("EPSG:32610\n4 680000.000 4310000.000 800.000 4\n");
  });

  it("says what's wrong in plain words", () => {
    expect(parsePoints("", { heightRef: "unknown", utmHeader: null }).problems[0]).toMatch(/empty/);
    expect(parsePoints("Name,Foo\na,1\n", { heightRef: "unknown", utmHeader: null }).problems[0]).toMatch(/longitude and latitude/);
    expect(parsePoints("name,lat,lon,height\nnorth,38.9,-120.9,800\n", { heightRef: "unknown", utmHeader: null }).problems.join(" ")).toMatch(/marker number/);
    expect(parsePoints("EPSG:4326\n1 1 1 1\n1 2 2 2\n", { heightRef: "unknown", utmHeader: null }).problems.join(" ")).toMatch(/twice/);
    expect(parsePoints("name,lat,lon,elevation\ngcp1,38.9,-120.9,800\n", { heightRef: "ellipsoid", utmHeader: null }).problems.join(" ")).toMatch(/ellipsoid/);
    expect(utmHeaderFor({ lat: 38.9, lon: -120.9 })).toBe("EPSG:32610");
    expect(utmHeaderFor({ lat: -33.9, lon: 151.2 })).toBe("EPSG:32756");
  });
});

describe("checkpoint accuracy", () => {
  const grid = { zone: 10, south: false, datum: "WGS 84" as const };

  it("puts latitude/longitude control into the model's UTM grid", () => {
    const ll = fromUtm(680000, 4310000, 10, false);
    const f = parseControlFile(`EPSG:4326\n${ll.lon.toFixed(9)} ${ll.lat.toFixed(9)} 800 10 10 a.jpg chk1\n`);
    const p = controlInFrame(f, grid)!.get("chk1")!;
    expect(p.e).toBeCloseTo(680000, 2);
    expect(p.n).toBeCloseTo(4310000, 2);
    const ft = parseControlFile("+proj=utm +zone=10 +datum=WGS84 +units=ft\n2230971.13 14140419.95 2624.67 10 10 a.jpg gcp1\n");
    expect(controlInFrame(ft, grid)!.get("gcp1")!.z).toBeCloseTo(800, 2);
    // another zone is projected into this one
    const z11 = toUtm(ll, 11, false);
    const f11 = parseControlFile(`EPSG:32611\n${z11.e} ${z11.n} 800 10 10 a.jpg p\n`);
    expect(controlInFrame(f11, grid)!.get("p")!.e).toBeCloseTo(680000, 1);
  });

  it("reports sideways and height RMS, 95% figures and what's still unmeasured", () => {
    const pos = new Map([["chk1", { e: 100, n: 200, z: 10 }], ["chk2", { e: 300, n: 400, z: 20 }]]);
    const r = checkpointReport(pos, ["chk1", "chk2"], (e) => (e === 100 ? 10.03 : 19.96), { chk1: [100.03, 200.04, 10] });
    expect(r.rows[0].dH).toBeCloseTo(0.05, 9);
    expect(r.rows[1].dH).toBeNull();
    expect(r.rows[1].note).toMatch(/not marked/);
    expect(r.rmseH).toBeCloseTo(0.05, 9);
    expect(r.rmseZ).toBeCloseTo(Math.sqrt((0.03 ** 2 + 0.04 ** 2) / 2), 9);
    expect(r.h95).toBeCloseTo(0.05 * 1.7308, 9);
    expect(r.headline).toMatch(/^Sideways 5\.0 cm RMS \(8\.7 cm at 95%\) from 1, height 3\.5 cm RMS \(6\.9 cm at 95%\) from 2 of 2 checkpoints\.$/);
    expect(checkpointReport(pos, [], () => 1, {}).headline).toMatch(/no checkpoints/);
    expect(checkpointReport(pos, ["chk1"], () => null, {}).headline).toMatch(/unknown/);
  });
});
