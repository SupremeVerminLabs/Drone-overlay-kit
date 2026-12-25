import { describe, it, expect } from "vitest";
import { DOMParser } from "@xmldom/xmldom";
import JSZip from "jszip";
import { exportKml, exportKmz, importKml, importKmz, escapeXml } from "../src/core/kml";
import type { GridItem, OrbitItem, FacadeItem, Plan, RouteWaypoint, WaypointsItem } from "../src/core/types";

// xmldom prints fatal errors to the console before throwing; quiet it for the tests that feed it broken XML.
const parser = new DOMParser({ onError: () => {} });

const grid: GridItem = {
  id: "g1", type: "grid", name: "North field & <slope>", aglM: 70, speedMps: 2.5, gimbalPitchDeg: -80,
  polygon: [{ lat: 38.9, lon: -120.84 }, { lat: 38.9, lon: -120.838 }, { lat: 38.902, lon: -120.838 }, { lat: 38.902, lon: -120.84 }],
  frontOverlapPct: 80, sideOverlapPct: 70, angleDeg: 35, marginM: 8, crosshatch: true, treeDensityPct: 60, photoWidthPx: 8000,
};
const path: WaypointsItem = {
  id: "w1", type: "waypoints", name: "Creek path", aglM: 45, speedMps: 3, gimbalPitchDeg: -45,
  points: [
    { lat: 38.903, lon: -120.84 },
    { lat: 38.904, lon: -120.839, aglM: 55, headingDeg: 90, actions: [{ type: "photo" }, { type: "hover", seconds: 3 }] },
    { lat: 38.905, lon: -120.838, headingDeg: null },
  ],
};
const orbit: OrbitItem = {
  id: "o1", type: "orbit", name: "Headframe", aglM: 35, speedMps: 2, gimbalPitchDeg: -30, center: { lat: 38.906, lon: -120.84 },
  radiusM: 40, points: 16, clockwise: false, targetHeightM: 12, startAngleDeg: 90, autoGimbal: true,
};
const facade: FacadeItem = {
  id: "f1", type: "facade", name: "Mill wall", aglM: 10, speedMps: 1.5, gimbalPitchDeg: 0,
  start: { lat: 38.907, lon: -120.84 }, end: { lat: 38.907, lon: -120.8395 }, distanceM: 12, minAglM: 4, maxAglM: 20,
  frontOverlapPct: 70, sideOverlapPct: 60,
};
const plan: Plan = {
  name: "Bottle Hill <test>", drone: "MAVIC_AIR_2", takeoff: { lat: 38.8995, lon: -120.8405 },
  settings: { speedMps: 3, terrainFollow: true, elevationSource: "x", finishAction: "hover", maxLegM: 95 },
  items: [grid, path, orbit, facade],
};
const wp = (index: number, lat: number, lon: number, groundM: number | null): RouteWaypoint => ({
  index, lat, lon, aglM: 60, altM: 60, groundM, speedMps: 3, headingDeg: index === 0 ? null : 90, gimbalPitchDeg: -90,
  actions: [{ type: "photo" }], item: 0,
});
const route = [wp(0, 38.9, -120.84, 800), wp(1, 38.901, -120.84, 805), wp(2, 38.902, -120.84, 810)];

describe("exportKml", () => {
  it("writes valid, escaped KML with route, pins, plan shapes and takeoff", () => {
    const kml = exportKml(plan, route);
    const doc = parser.parseFromString(kml, "text/xml");
    expect(doc.documentElement!.localName).toBe("kml");
    expect(kml).toContain("<name>Bottle Hill &lt;test&gt;</name>");
    expect(kml).toContain("North field &amp; &lt;slope&gt;");
    const placemarks = doc.getElementsByTagName("Placemark");
    // route line + 3 pins + 4 plan shapes + takeoff
    expect(placemarks.length).toBe(9);
    expect(kml).toContain("<name>WP 1</name>");
    expect(kml).toContain("<name>WP 3</name>");
    expect(kml).toContain("<name>Takeoff</name>");
    expect(kml).toContain("Height above ground: 60.0 m (197 ft)");
    expect(kml).toContain("Heading: direction of travel");
    expect(kml).toContain("<extrude>1</extrude>");
  });

  it("uses sea-level heights when every ground height is known", () => {
    const kml = exportKml(plan, route);
    expect(kml).toMatch(/<altitudeMode>absolute<\/altitudeMode><coordinates>-120\.84,38\.9,860/);
  });

  it("falls back to height above ground when any ground height is missing", () => {
    const kml = exportKml(plan, [route[0], { ...route[1], groundM: null }, route[2]]);
    expect(kml).not.toContain("<altitudeMode>absolute</altitudeMode>");
    expect(kml).toMatch(/<altitudeMode>relativeToGround<\/altitudeMode><coordinates>-120\.84,38\.9,60 /);
  });

  it("draws the orbit as a closed 72-segment circle", () => {
    const doc = parser.parseFromString(exportKml(plan, route), "text/xml");
    const pms = Array.from(doc.getElementsByTagName("Placemark"));
    const pm = pms.find((p) => p.getElementsByTagName("name")[0]?.textContent === "Headframe")!;
    const coords = pm.getElementsByTagName("coordinates")[0].textContent!.trim().split(/\s+/);
    expect(coords.length).toBe(73);
    expect(coords[0]).toBe(coords[72]);
  });

  it("escapes every XML special character and strips control characters", () => {
    expect(escapeXml(`a&b<c>d"e'f\u0001`)).toBe("a&amp;b&lt;c&gt;d&quot;e&apos;f");
  });

  it("zips into a KMZ with doc.kml inside", async () => {
    const bytes = await exportKmz(plan, route);
    const zip = await JSZip.loadAsync(bytes);
    expect(Object.keys(zip.files)).toEqual(["doc.kml"]);
    expect(await zip.file("doc.kml")!.async("string")).toBe(exportKml(plan, route));
  });
});

describe("round trip", () => {
  it("gives back the grid polygon, settings, paths, orbit, facade and takeoff; skips the route", () => {
    const res = importKml(exportKml(plan, route), parser);
    expect(res.items.map((i) => i.type)).toEqual(["grid", "waypoints", "orbit", "facade"]);
    expect(res.notes.some((n) => n.includes("came from DroneSurvey Planner"))).toBe(true);
    expect(res.takeoff).toEqual({ lat: 38.8995, lon: -120.8405 });

    const g = res.items[0] as GridItem;
    expect(g.name).toBe(grid.name);
    expect(g.polygon).toEqual(grid.polygon);
    expect({ ...g, id: "g1" }).toEqual(grid);
    expect(g.id).not.toBe("g1");

    const w = res.items[1] as WaypointsItem;
    expect({ ...w, id: "w1" }).toEqual(path);

    const o = res.items[2] as OrbitItem;
    expect(o.center.lat).toBeCloseTo(orbit.center.lat, 5);
    expect(o.center.lon).toBeCloseTo(orbit.center.lon, 5);
    expect(o.radiusM).toBeCloseTo(40, 0);
    expect(o.points).toBe(16);
    expect(o.clockwise).toBe(false);
    expect(o.targetHeightM).toBe(12);

    const f = res.items[3] as FacadeItem;
    expect({ ...f, id: "f1" }).toEqual(facade);
  });

  it("keeps a path point's own arriving speed through a round trip", () => {
    const fast: WaypointsItem = { ...path, points: [path.points[0], { ...path.points[1], speedMps: 1.5 }, path.points[2]] };
    const res = importKml(exportKml({ ...plan, items: [fast] }, route), parser);
    expect((res.items[0] as WaypointsItem).points[1].speedMps).toBe(1.5);
  });

  it("round-trips a KMZ too", async () => {
    const res = await importKmz(await exportKmz(plan, route), parser);
    expect(res.items.map((i) => i.type)).toEqual(["grid", "waypoints", "orbit", "facade"]);
  });

  it("ignores hostile saved settings and keeps values in range", () => {
    const kml = exportKml({ ...plan, items: [grid] }, []).replace(
      /<Data name="dsp:item"><value>.*?<\/value>/,
      `<Data name="dsp:item"><value>{"frontOverlapPct":500,"aglM":"high","crosshatch":"yes","treeDensityPct":-4}</value>`,
    );
    const g = importKml(kml, parser).items[0] as GridItem;
    expect(g.frontOverlapPct).toBe(95);
    expect(g.aglM).toBe(60);
    expect(g.crosshatch).toBe(false);
    expect(g.treeDensityPct).toBe(0);
  });
});

const wrap = (body: string, ns = ' xmlns="http://www.opengis.net/kml/2.2"') => `<?xml version="1.0"?><kml${ns}><Document>${body}</Document></kml>`;

describe("importKml (files from elsewhere)", () => {
  it("turns a polygon into a grid with the default settings and ignores holes with a note", () => {
    const res = importKml(
      wrap(`<Placemark><name>Lot 7</name><Polygon><outerBoundaryIs><LinearRing><coordinates>
        -120.84,38.9,0
        -120.83,38.9,0   -120.83,38.91,0
        -120.84,38.91,0 -120.84,38.9,0
      </coordinates></LinearRing></outerBoundaryIs><innerBoundaryIs><LinearRing><coordinates>-120.836,38.903 -120.835,38.903 -120.835,38.904 -120.836,38.903</coordinates></LinearRing></innerBoundaryIs></Polygon></Placemark>`),
      parser,
    );
    expect(res.items).toHaveLength(1);
    const g = res.items[0] as GridItem;
    expect(g).toMatchObject({
      type: "grid", name: "Lot 7", aglM: 60, frontOverlapPct: 75, sideOverlapPct: 65, angleDeg: 0, marginM: 5,
      crosshatch: false, treeDensityPct: 0, photoWidthPx: 4000, speedMps: 3, gimbalPitchDeg: -90,
    });
    expect(g.polygon).toHaveLength(4);
    expect(res.notes.join(" ")).toMatch(/hole/);
  });

  it("reads lines with AGL from relativeToGround heights, else 50 m", () => {
    const res = importKml(
      wrap(`<Folder><Folder><Placemark><name>Rel</name><LineString><altitudeMode>relativeToGround</altitudeMode><coordinates>-120.84,38.9,30 -120.83,38.9,30 -120.82,38.9,40</coordinates></LineString></Placemark></Folder>
        <Placemark><name>Abs</name><LineString><altitudeMode>absolute</altitudeMode><coordinates>-120.84,38.9,900 -120.83,38.9,900</coordinates></LineString></Placemark>
        <Placemark><LineString><coordinates>-120.84,38.9 -120.83,38.9</coordinates></LineString></Placemark></Folder>`),
      parser,
    );
    const [rel, abs, plain] = res.items as WaypointsItem[];
    expect(rel.name).toBe("Rel");
    expect(rel.aglM).toBe(30);
    expect(rel.points.map((p) => p.aglM)).toEqual([undefined, undefined, 40]);
    expect(abs.aglM).toBe(50);
    expect(abs.points.every((p) => p.aglM === undefined)).toBe(true);
    expect(plain.aglM).toBe(50);
    expect(plain.name).toBe("Shape 1");
  });

  it("collects every point, in file order, into one 'Imported points' path", () => {
    const res = importKml(
      wrap(`<Placemark><name>A</name><Point><coordinates>-120.84,38.9</coordinates></Point></Placemark>
        <Placemark><name>Line</name><LineString><coordinates>-120.84,38.9 -120.83,38.9</coordinates></LineString></Placemark>
        <Folder><Placemark><name>B</name><Point><altitudeMode>relativeToGround</altitudeMode><coordinates>-120.83,38.91,25</coordinates></Point></Placemark></Folder>
        <Placemark><name>C</name><Point><coordinates>-120.82,38.92,0</coordinates></Point></Placemark>`),
      parser,
    );
    expect(res.items.map((i) => i.name)).toEqual(["Line", "Imported points"]);
    const pts = res.items[1] as WaypointsItem;
    expect(pts.points.map((p) => p.lat)).toEqual([38.9, 38.91, 38.92]);
    expect(pts.aglM).toBe(25);
    expect(pts.points.map((p) => p.aglM)).toEqual([50, undefined, 50]);
  });

  it("handles MultiGeometry, no namespace, and prefixed namespaces", () => {
    const multi = importKml(
      wrap(`<Placemark><name>Both</name><MultiGeometry>
        <Polygon><outerBoundaryIs><LinearRing><coordinates>0,0 1,0 1,1 0,0</coordinates></LinearRing></outerBoundaryIs></Polygon>
        <MultiGeometry><LineString><coordinates>0,0 1,1</coordinates></LineString></MultiGeometry>
      </MultiGeometry></Placemark>`, ""),
      parser,
    );
    expect(multi.items.map((i) => `${i.type}:${i.name}`)).toEqual(["grid:Both 1", "waypoints:Both 2"]);

    const prefixed = importKml(
      `<k:kml xmlns:k="http://www.opengis.net/kml/2.2"><k:Document><k:Placemark><k:name>P</k:name><k:LineString><k:coordinates>0,0 1,1</k:coordinates></k:LineString></k:Placemark></k:Document></k:kml>`,
      parser,
    );
    expect(prefixed.items).toHaveLength(1);
    expect(prefixed.items[0].name).toBe("P");
  });

  it("skips degenerate shapes and bad coordinates with notes", () => {
    const res = importKml(
      wrap(`<Placemark><Polygon><outerBoundaryIs><LinearRing><coordinates>0,0 1,1 0,0</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark>
        <Placemark><LineString><coordinates>5,5 5,5</coordinates></LineString></Placemark>
        <Placemark><LineString><coordinates>0,0 abc,1 1,1 200,5</coordinates></LineString></Placemark>`),
      parser,
    );
    expect(res.items).toHaveLength(1);
    expect((res.items[0] as WaypointsItem).points).toHaveLength(2);
    expect(res.notes.join(" ")).toMatch(/2 shapes were skipped/);
    expect(res.notes.join(" ")).toMatch(/2 unreadable coordinates/);
  });

  it("refuses a DOCTYPE", () => {
    const evil = `<?xml version="1.0"?><!DOCTYPE kml [<!ENTITY a "aaaa">]><kml><Document><name>&a;</name></Document></kml>`;
    expect(() => importKml(evil, parser)).toThrow("This KML file has a DOCTYPE, which isn't allowed");
  });

  it("gives a plain error for broken XML and a note for an empty file", () => {
    expect(() => importKml("<kml><Document></kml>", parser)).toThrow(/isn't valid KML/);
    expect(importKml(wrap(""), parser).notes.join(" ")).toMatch(/No polygons/);
  });

  it("gives every item a different id", () => {
    const res = importKml(wrap(`<Placemark><LineString><coordinates>0,0 1,1</coordinates></LineString></Placemark>`.repeat(3)), parser);
    expect(new Set(res.items.map((i) => i.id)).size).toBe(3);
  });
});

describe("importKmz", () => {
  const line = (name: string) => wrap(`<Placemark><name>${name}</name><LineString><coordinates>0,0 1,1</coordinates></LineString></Placemark>`);

  it("prefers doc.kml and notes other KMLs", async () => {
    const zip = new JSZip();
    zip.file("a.kml", line("A"));
    zip.file("files/b.kml", line("B"));
    zip.file("doc.kml", line("Doc"));
    const res = await importKmz(await zip.generateAsync({ type: "uint8array" }), parser);
    expect(res.items.map((i) => i.name)).toEqual(["Doc"]);
    expect(res.notes.join(" ")).toMatch(/2 other KML files/);
  });

  it("uses the first root KML, else any KML, and accepts an ArrayBuffer", async () => {
    const z1 = new JSZip();
    z1.file("sub/x.kml", line("Sub"));
    z1.file("root.kml", line("Root"));
    expect((await importKmz(await z1.generateAsync({ type: "uint8array" }), parser)).items[0].name).toBe("Root");
    const z2 = new JSZip();
    z2.file("sub/x.kml", line("Sub"));
    expect((await importKmz(await z2.generateAsync({ type: "arraybuffer" }), parser)).items[0].name).toBe("Sub");
  });

  it("refuses too many files, too much unpacked data, and no KML", async () => {
    const many = new JSZip();
    for (let i = 0; i < 501; i++) many.file(`f${i}.txt`, "x");
    await expect(importKmz(await many.generateAsync({ type: "uint8array" }), parser)).rejects.toThrow(/more than the 500/);

    const big = new JSZip();
    big.file("doc.kml", "a".repeat(51 * 1024 * 1024));
    const bigBytes = await big.generateAsync({ type: "uint8array", compression: "DEFLATE" });
    expect(bigBytes.length).toBeLessThan(1024 * 1024);
    await expect(importKmz(bigBytes, parser)).rejects.toThrow(/more than 50 MB/);

    const none = new JSZip();
    none.file("readme.txt", "hi");
    await expect(importKmz(await none.generateAsync({ type: "uint8array" }), parser)).rejects.toThrow(/no KML/);
    await expect(importKmz(new Uint8Array([1, 2, 3]), parser)).rejects.toThrow(/couldn't be opened/);
  });
});
