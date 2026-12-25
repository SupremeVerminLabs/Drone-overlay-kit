import { describe, it, expect } from "vitest";
import { overpassQuery, parseOverpass, parseOsmHeightM, parseVoltageKv, OVERPASS_URL, MIN_BUILDING_HEIGHT_M } from "../src/core/osmObstacles";

const sq = (lat: number, lon: number, d = 0.0002) => [
  { lat, lon }, { lat, lon: lon + d }, { lat: lat + d, lon: lon + d }, { lat: lat + d, lon }, { lat, lon },
];

describe("overpassQuery", () => {
  const q = overpassQuery({ south: 38.89, west: -120.85, north: 38.91, east: -120.83 });
  it("asks for JSON within the box as south,west,north,east, in one query", () => {
    expect(OVERPASS_URL).toBe("https://overpass-api.de/api/interpreter");
    expect(q.startsWith("[out:json][timeout:25][bbox:38.890000,-120.850000,38.910000,-120.830000];")).toBe(true);
    expect(q.match(/\[out:json\]/g)).toHaveLength(1);
    expect(q.trim().endsWith("out tags geom;")).toBe(true);
  });
  it("covers power lines, towers, masts, wind turbines, aerialways and tall buildings", () => {
    expect(q).toContain('way["power"~"^(line|minor_line)$"]');
    expect(q).toContain('node["power"="tower"]');
    expect(q).toContain("communications_tower");
    expect(q).toContain("water_tower");
    expect(q).toContain('node["power"="generator"]["generator:source"="wind"]');
    expect(q).toContain('way["aerialway"]');
    expect(q).toContain('way["building"]["building:levels"]');
    expect(q).toContain('relation["building"]["height"]');
    expect(q).toContain('way["building"]["min_height"]');
  });
});

describe("parseOsmHeightM", () => {
  it.each([
    ["12", 12], ["12 m", 12], ["12.5m", 12.5], ["12.5", 12.5], ["40'", 12.192], ["40 ft", 12.192], ["40 feet", 12.192],
    ["10-12", 12], ["10 - 12 m", 12], ["10;14", 14], ["12,5", 12.5], ["~30", 30], ["40'6\"", 12.3444],
  ])("%s -> %d m", (s, m) => {
    expect(parseOsmHeightM(s)).toBeCloseTo(m, 3);
  });
  it.each(["", "tall", "unknown", "0", "-5", "12 storeys", "5000", "abc m"])("ignores %j", (s) => {
    expect(parseOsmHeightM(s)).toBeNull();
  });
  it("takes numbers and rejects other types", () => {
    expect(parseOsmHeightM(30)).toBe(30);
    expect(parseOsmHeightM(undefined)).toBeNull();
    expect(parseOsmHeightM({})).toBeNull();
  });
  it("reads voltages", () => {
    expect(parseVoltageKv("115000;69000")).toBe(115);
    expect(parseVoltageKv("12470")).toBeCloseTo(12.47, 5);
    expect(parseVoltageKv("230 kV")).toBe(230);
    expect(parseVoltageKv("medium")).toBeNull();
  });
});

describe("parseOverpass", () => {
  const json = {
    version: 0.6,
    elements: [
      { type: "way", id: 101, bounds: {}, tags: { power: "line", voltage: "115000;69000", cables: "6" },
        geometry: [{ lat: 38.9, lon: -120.85 }, { lat: 38.901, lon: -120.84 }, { lat: 38.902, lon: -120.83 }] },
      { type: "way", id: 102, tags: { power: "line", voltage: "500000", name: "Path 15" },
        geometry: [{ lat: 38.9, lon: -120.85 }, { lat: 38.9, lon: -120.84 }] },
      { type: "way", id: 103, tags: { power: "minor_line" }, geometry: [{ lat: 38.9, lon: -120.85 }, { lat: 38.9005, lon: -120.849 }] },
      { type: "way", id: 104, tags: { power: "line", height: "18 m" }, geometry: [{ lat: 38.9, lon: -120.85 }, { lat: 38.9005, lon: -120.849 }] },
      { type: "node", id: 201, lat: 38.9, lon: -120.84, tags: { power: "tower", height: "32 m" } },
      { type: "node", id: 202, lat: 38.901, lon: -120.84, tags: { power: "tower" } },
      { type: "node", id: 203, lat: 38.902, lon: -120.84, tags: { man_made: "mast", "tower:type": "communication" } },
      { type: "node", id: 204, lat: 38.903, lon: -120.84, tags: { man_made: "tower", "tower:type": "communication", name: "Big Hill" } },
      { type: "node", id: 205, lat: 38.904, lon: -120.84, tags: { man_made: "chimney", height: "junk" } },
      { type: "node", id: 206, lat: 38.905, lon: -120.84, tags: { power: "generator", "generator:source": "wind", "height:hub": "80", "rotor:diameter": "100 m" } },
      { type: "node", id: 207, lat: 38.906, lon: -120.84, tags: { power: "generator", "generator:source": "wind" } },
      { type: "node", id: 208, lat: 38.907, lon: -120.84, tags: { man_made: "water_tower", height: "120'" } },
      { type: "way", id: 301, tags: { building: "yes", height: "40'" }, geometry: sq(38.91, -120.84) },
      { type: "way", id: 302, tags: { building: "apartments", "building:levels": "6" }, geometry: sq(38.911, -120.84) },
      { type: "way", id: 303, tags: { building: "yes", height: "45", name: "Hotel" }, geometry: sq(38.912, -120.84) },
      { type: "relation", id: 401, tags: { type: "multipolygon", building: "office", height: "60" },
        members: [
          { type: "way", ref: 9, role: "inner", geometry: sq(38.9131, -120.8399, 0.00005) },
          { type: "way", ref: 8, role: "outer", geometry: sq(38.913, -120.84) },
        ] },
      { type: "way", id: 501, tags: { aerialway: "chair_lift", name: "Lift 3" }, geometry: [{ lat: 38.92, lon: -120.84 }, { lat: 38.925, lon: -120.835 }] },
      { type: "way", id: 502, tags: { aerialway: "station" }, geometry: sq(38.93, -120.84) },
      // Junk the parser should step over.
      { type: "node", id: 601, lat: 38.9, lon: -120.84 },
      { type: "way", id: 602, tags: { power: "line" } },
      { type: "node", id: 603, tags: { power: "tower" } },
      { type: "area", id: 604, tags: { power: "line" } },
      null,
      "nonsense",
      { type: "way", id: 605, tags: { building: "yes" }, geometry: sq(38.94, -120.84) },
      { type: "way", id: 606, tags: { highway: "residential" }, geometry: sq(38.95, -120.84) },
      { type: "way", id: 607, tags: { power: "line" }, geometry: [null, { lat: 38.9, lon: -120.84 }, { lat: 38.901, lon: -120.84 }] },
    ],
  };
  const obs = parseOverpass(json);
  const byId = Object.fromEntries(obs.map((o) => [o.id, o]));

  it("reads power lines with voltage, assumed heights and line shapes", () => {
    expect(byId["osm:way/101"]).toMatchObject({ source: "osm", kind: "powerline", name: "Power line (115 kV)", heightM: 25, heightKnown: false });
    expect(byId["osm:way/101"].geometry).toEqual({ type: "line", pts: [{ lat: 38.9, lon: -120.85 }, { lat: 38.901, lon: -120.84 }, { lat: 38.902, lon: -120.83 }] });
    expect(byId["osm:way/102"]).toMatchObject({ name: "Power line (500 kV, Path 15)", heightM: 50, heightKnown: false });
    expect(byId["osm:way/103"]).toMatchObject({ heightM: 12, heightKnown: false });
    expect(byId["osm:way/104"]).toMatchObject({ heightM: 18, heightKnown: true });
    expect(byId["osm:way/607"].geometry).toMatchObject({ type: "line" });
    expect((byId["osm:way/607"].geometry as { pts: unknown[] }).pts).toHaveLength(2);
  });

  it("reads towers, masts and other tall things", () => {
    expect(byId["osm:node/201"]).toMatchObject({ kind: "tower", name: "Power line tower", heightM: 32, heightKnown: true, geometry: { type: "point", p: { lat: 38.9, lon: -120.84 } } });
    expect(byId["osm:node/202"]).toMatchObject({ heightM: 30, heightKnown: false });
    expect(byId["osm:node/203"]).toMatchObject({ kind: "tower", name: "Radio mast", heightM: 60, heightKnown: false });
    expect(byId["osm:node/204"]).toMatchObject({ name: "Cell tower (Big Hill)", heightM: 60 });
    expect(byId["osm:node/205"]).toMatchObject({ kind: "other", name: "Chimney", heightM: 30, heightKnown: false });
    expect(byId["osm:node/208"].heightM).toBeCloseTo(36.576, 3);
    expect(byId["osm:node/208"].heightKnown).toBe(true);
  });

  it("works out wind turbine heights from hub and rotor", () => {
    expect(byId["osm:node/206"]).toMatchObject({ kind: "wind", heightM: 130, heightKnown: true });
    expect(byId["osm:node/207"]).toMatchObject({ kind: "wind", heightM: 120, heightKnown: false });
  });

  it("keeps tall buildings as shapes and skips short ones", () => {
    expect(byId["osm:way/301"]).toBeUndefined(); // 40 ft is under 15 m
    expect(MIN_BUILDING_HEIGHT_M).toBe(15);
    expect(byId["osm:way/302"]).toMatchObject({ kind: "building", name: "Building, 6 floors", heightM: 20, heightKnown: false });
    expect(byId["osm:way/302"].geometry.type).toBe("polygon");
    expect((byId["osm:way/302"].geometry as { ring: unknown[] }).ring).toHaveLength(4);
    expect(byId["osm:way/303"]).toMatchObject({ name: "Building (45 m tall, Hotel)", heightM: 45, heightKnown: true });
    expect(byId["osm:relation/401"]).toMatchObject({ kind: "building", heightM: 60 });
    expect((byId["osm:relation/401"].geometry as { ring: Array<{ lat: number }> }).ring[0].lat).toBe(38.913);
  });

  it("reads aerialways and skips their stations", () => {
    expect(byId["osm:way/501"]).toMatchObject({ kind: "aerialway", name: "Chair lift (Lift 3)", heightM: 15, heightKnown: false });
    expect(byId["osm:way/502"]).toBeUndefined();
  });

  it("skips junk without failing", () => {
    for (const id of ["osm:node/601", "osm:way/602", "osm:node/603", "osm:area/604", "osm:way/605", "osm:way/606"]) expect(byId[id]).toBeUndefined();
    expect(parseOverpass(null)).toEqual([]);
    expect(parseOverpass({})).toEqual([]);
    expect(parseOverpass({ elements: "x" })).toEqual([]);
    expect(parseOverpass("text")).toEqual([]);
  });

  it("lists each element once", () => {
    const twice = parseOverpass({ elements: [json.elements[4], json.elements[4]] });
    expect(twice).toHaveLength(1);
  });
});
