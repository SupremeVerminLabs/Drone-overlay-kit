import { describe, it, expect } from "vitest";
import { parseDofCsv, dofHeaderReport, dofKind, dofColumns, splitCsvLine, DOF_CSV_URL } from "../src/core/dofObstacles";

const FT = 0.3048;
const box = { south: 38.5, west: -121.2, north: 39.2, east: -120.4 };

// Header spelled as the FAA README describes the CSV (DAT fields plus decimal lat/lon), with a byte-order mark and CRLF.
const csv = "\uFEFF" + [
  "OAS,VERIFIED STATUS,COUNTRY,STATE,CITY,LATDEG,LATMIN,LATSEC,LATHEMIS,LATDEC,LONDEG,LONMIN,LONSEC,LONHEMIS,LONDEC,TYPE,QUANTITY,AGL,AMSL,LIGHTING",
  '06-012345,O,US,CA,"PLACERVILLE, EAST",38,43,44.76,N,38.7291,120,47,54.60,W,-120.7985,TOWER,1,312,2210,R',
  '06-012346,U,US,CA,GEORGETOWN,38,54,0.00,N,38.9,120,50,24.00,W,-120.84,WINDMILL,3,400,3100,D',
  '06-012347,O,US,CA,"AUBURN ""OLD TOWN""",38,53,49.00,N,38.8969,121,4,37.00,W,-121.0769,BLDG,1,220,1480,N',
  '06-099999,O,US,CA,LOS ANGELES,34,3,0.00,N,34.05,118,15,0.00,W,-118.25,TOWER,1,500,900,R',
  "",
  "06-012348,O,US,CA,COOL,38,53,0.00,N,38.8833,121,1,0.00,W,-121.0167,T-L TWR,1,,1600,N",
].join("\r\n") + "\r\n";

describe("parseDofCsv", () => {
  it("reads rows inside the box, in metres, with FAA ids and tops above sea level", () => {
    expect(DOF_CSV_URL).toBe("https://aeronav.faa.gov/Obst_Data/DAILY_DOF_CSV.ZIP");
    const obs = parseDofCsv(csv, box);
    expect(obs.map((o) => o.id)).toEqual(["faa:06-012345", "faa:06-012346", "faa:06-012347"]);
    const [t, w, b] = obs;
    expect(t).toMatchObject({ source: "faa", kind: "tower", name: "Tower, 312 ft (FAA)", heightKnown: true, geometry: { type: "point", p: { lat: 38.7291, lon: -120.7985 } } });
    expect(t.heightM).toBeCloseTo(312 * FT, 5);
    expect(t.topMslM).toBeCloseTo(2210 * FT, 5);
    expect(w).toMatchObject({ kind: "wind", name: "Wind turbine (group of 3), 400 ft (FAA, unverified)" });
    expect(b).toMatchObject({ kind: "building", name: "Building, 220 ft (FAA)" });
  });

  it("reads every row without a box, and skips rows with no height", () => {
    const obs = parseDofCsv(csv);
    expect(obs).toHaveLength(4);
    expect(obs.find((o) => o.id === "faa:06-012348")).toBeUndefined();
  });

  it("finds columns by odd header spellings in any order", () => {
    const text = [
      '"Obstacle Type","AGL HT","Lat_Dec","Long Dec","AMSL HT","OAS Number","Qty","Verif Status"',
      '"POLE","210","38.95","-120.9","3010","06-000777","1","V"',
      '"STACK","250","38.96","-120.91","","06-000778","1","U"',
    ].join("\n");
    const obs = parseDofCsv(text, box);
    expect(obs).toHaveLength(2);
    expect(obs[0]).toMatchObject({ id: "faa:06-000777", kind: "tower", name: "Pole, 210 ft (FAA)" });
    expect(obs[0].topMslM).toBeCloseTo(3010 * FT, 5);
    expect(obs[1]).toMatchObject({ kind: "other", name: "Smokestack, 250 ft (FAA, unverified)" });
    expect(obs[1].topMslM).toBeUndefined();
  });

  it("joins a split obstacle number and applies hemisphere letters", () => {
    const text = [
      "OAS_CODE,OAS_NUM,LATITUDE,LAT_HEMI,LONGITUDE,LON_HEMI,TYPE,AGL,AMSL",
      "06,012345,38.9,N,120.84,W,TOWER,300,3000",
    ].join("\n");
    const obs = parseDofCsv(text, box);
    expect(obs).toHaveLength(1);
    expect(obs[0].id).toBe("faa:06-012345");
    expect(obs[0].geometry).toEqual({ type: "point", p: { lat: 38.9, lon: -120.84 } });
  });

  it("returns nothing for a file without position columns", () => {
    expect(parseDofCsv("A,B,C\n1,2,3\n")).toEqual([]);
    expect(parseDofCsv("")).toEqual([]);
  });

  it("searches 200,000 rows for a small box quickly", () => {
    const rows: string[] = ["OAS,VERIFIED STATUS,COUNTRY,STATE,CITY,LATDEC,LONDEC,TYPE,QUANTITY,AGL,AMSL"];
    let seed = 3;
    const rnd = () => ((seed = (seed * 16807) % 2147483647) / 2147483647);
    for (let i = 0; i < 200000; i++) {
      const lat = (25 + rnd() * 24).toFixed(6);
      const lon = (-124 + rnd() * 57).toFixed(6);
      rows.push(`06-${String(i).padStart(6, "0")},O,US,CA,"TOWN, ${i % 50}",${lat},${lon},TOWER,1,${200 + (i % 300)},${1000 + (i % 4000)}`);
    }
    const text = rows.join("\r\n");
    const t0 = performance.now();
    const obs = parseDofCsv(text, box);
    const ms = performance.now() - t0;
    expect(obs.length).toBeGreaterThan(0);
    expect(obs.length).toBeLessThan(500);
    expect(obs.every((o) => o.geometry.type === "point" && o.geometry.p.lat >= box.south && o.geometry.p.lat <= box.north)).toBe(true);
    expect(ms).toBeLessThan(1500);
  });
});

describe("helpers", () => {
  it("splits quoted CSV fields", () => {
    expect(splitCsvLine('a,"b, c","d ""e""",,f ')).toEqual(["a", "b, c", 'd "e"', "", "f"]);
  });

  it("maps FAA obstacle types to kinds", () => {
    expect(dofKind("TOWER").kind).toBe("tower");
    expect(dofKind("T-L TWR")).toEqual({ kind: "tower", label: "Power line tower" });
    expect(dofKind("ctrl twr").label).toBe("Control tower");
    expect(dofKind("BLDG-TWR").kind).toBe("building");
    expect(dofKind("WIND TURBINE").kind).toBe("wind");
    expect(dofKind("CATENARY").kind).toBe("powerline");
    expect(dofKind("TANK").kind).toBe("other");
    expect(dofKind("RIG")).toEqual({ kind: "other", label: "Rig" });
    expect(dofKind("").label).toBe("Obstacle");
  });

  it("picks the decimal columns, not degrees/minutes", () => {
    const c = dofColumns(["LATDEG", "LATMIN", "LATDEC", "LONDEG", "LONDEC", "AGL", "AMSL"]);
    expect(c).not.toBeNull();
    expect(c!.lat).toBe(2);
    expect(c!.lon).toBe(4);
    expect(c!.agl).toBe(5);
    expect(c!.amsl).toBe(6);
  });

  it("reports the header, two rows and the columns used", () => {
    const r = dofHeaderReport(csv);
    expect(r).toHaveLength(4);
    expect(r[0].startsWith("OAS,VERIFIED STATUS")).toBe(true);
    expect(r[1].startsWith("06-012345")).toBe(true);
    expect(r[2].startsWith("06-012346")).toBe(true);
    expect(r[3]).toContain("lat=LATDEC lon=LONDEC agl=AGL amsl=AMSL type=TYPE id=OAS");
    expect(dofHeaderReport("a,b\n1,2").at(-1)).toContain("No latitude/longitude columns");
  });
});
