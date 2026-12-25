import { describe, it, expect } from "vitest";
import {
  airspaceQueryUrl, checkRoute, parseFacilityMap, parseSecurity, DISCLAIMER, FAA_FACILITY_MAP_URL, FAA_SECURITY_URL, type Zone,
} from "../src/core/airspace";
import type { RouteWaypoint } from "../src/core/types";

/** A square GeoJSON polygon ring, [lon, lat] pairs, closed. */
const square = (w: number, s: number, e: number, n: number) => [[w, s], [e, s], [e, n], [w, n], [w, s]];

const facilityGeo = {
  type: "FeatureCollection",
  features: [
    { type: "Feature", properties: { CEILING: 200, UNIT: "Feet", APT1_NAME: "Placerville", APT1_FAAID: "PVF", APT1_LAANC: 1, AIRSPACE_1: "E" },
      geometry: { type: "Polygon", coordinates: [square(-120.75, 38.72, -120.74, 38.73)] } },
    { type: "Feature", properties: { CEILING: "100", APT1_NAME: "Placerville", APT1_FAAID: "PVF", AIRSPACE_1: "E" },
      geometry: { type: "Polygon", coordinates: [square(-120.74, 38.72, -120.73, 38.73)] } },
    { type: "Feature", properties: { CEILING: 0, APT1_NAME: "Sacramento Mather", APT1_FAAID: "MHR", AIRSPACE_1: "D" },
      geometry: { type: "MultiPolygon", coordinates: [[square(-121.3, 38.55, -121.29, 38.56)], [square(-121.28, 38.55, -121.27, 38.56)]] } },
    { type: "Feature", properties: { CEILING: 50 }, geometry: null },
    { type: "Feature", properties: {}, geometry: { type: "Point", coordinates: [0, 0] } },
  ],
};

const securityGeo = {
  type: "FeatureCollection",
  features: [
    { type: "Feature", properties: { Facility: "Beale AFB", Base: "Beale", Reason: "Military installation", Floor: "SFC", Ceiling: 400, State: "CA" },
      geometry: { type: "Polygon", coordinates: [square(-121.45, 39.1, -121.4, 39.15), square(-121.43, 39.12, -121.42, 39.13)] } },
  ],
};

const wp = (index: number, lat: number, lon: number, aglM = 30): RouteWaypoint => ({
  index, lat, lon, aglM, altM: aglM, groundM: null, speedMps: 3, headingDeg: null, gimbalPitchDeg: -90, actions: [], item: 0,
});

describe("query URL", () => {
  it("builds an envelope GeoJSON query", () => {
    const url = airspaceQueryUrl(FAA_FACILITY_MAP_URL, { west: -120.85, south: 38.89, east: -120.83, north: 38.91 });
    expect(url).toBe(
      `${FAA_FACILITY_MAP_URL}?where=1%3D1&geometry=-120.85,38.89,-120.83,38.91&geometryType=esriGeometryEnvelope&inSR=4326` +
        "&spatialRel=esriSpatialRelIntersects&outFields=*&outSR=4326&f=geojson&resultRecordCount=2000",
    );
    expect(FAA_SECURITY_URL).toContain("DoD_Mar_13/FeatureServer/0/query");
    expect(DISCLAIMER).toMatch(/awareness only/);
  });
});

describe("parsing", () => {
  it("reads facility map cells, including MultiPolygon and string ceilings, skipping bad geometry", () => {
    const zones = parseFacilityMap(facilityGeo);
    expect(zones).toHaveLength(3);
    expect(zones[0]).toMatchObject({ kind: "laanc", name: "Placerville (PVF)", ceilingFt: 200 });
    expect(zones[0].rings[0]).toHaveLength(5);
    expect(zones[0].rings[0][0]).toEqual({ lat: 38.72, lon: -120.75 });
    expect(zones[0].detail).toMatch(/Class E airspace near Placerville \(PVF\)\. LAANC can approve up to 200 ft/);
    expect(zones[1].ceilingFt).toBe(100);
    expect(zones[2].rings).toHaveLength(2);
    expect(zones[2].detail).toMatch(/No automatic LAANC approval/);
  });

  it("reads security zones, outer ring only", () => {
    const zones = parseSecurity(securityGeo);
    expect(zones).toHaveLength(1);
    expect(zones[0]).toMatchObject({ kind: "security", name: "Beale AFB (Beale)", ceilingFt: 400 });
    expect(zones[0].rings).toHaveLength(1);
    expect(zones[0].detail).toMatch(/Military installation\. From SFC up to 400 ft\. State: CA\./);
  });

  it("returns nothing for junk", () => {
    expect(parseFacilityMap(null)).toEqual([]);
    expect(parseSecurity({ features: "nope" })).toEqual([]);
    expect(parseSecurity({ features: [{ geometry: { type: "Polygon", coordinates: [[["a", "b"]]] } }] })).toEqual([]);
  });
});

describe("checkRoute", () => {
  const zones: Zone[] = [...parseFacilityMap(facilityGeo), ...parseSecurity(securityGeo)];

  it("says nothing for a route outside every zone", () => {
    expect(checkRoute([wp(0, 38.9, -120.84), wp(1, 38.91, -120.84)], { lat: 38.9, lon: -120.84 }, zones)).toEqual([]);
  });

  it("gives one danger line per security zone, naming takeoff and waypoints", () => {
    const route = [wp(0, 39.11, -121.44), wp(1, 39.12, -121.44), wp(2, 39.2, -121.44)];
    const w = checkRoute(route, { lat: 39.105, lon: -121.445 }, zones);
    expect(w).toEqual([
      { level: "danger", waypoint: 0,
        text: "The takeoff point and waypoints 1 and 2 are inside a national security flight restriction (Beale AFB (Beale)). Drones are not allowed there." },
    ]);
    // Inside the second (inner) ring too, which is ignored, but the outer ring still catches it.
    expect(checkRoute([wp(0, 39.125, -121.425)], null, zones)[0].text).toBe(
      "Waypoint 1 is inside a national security flight restriction (Beale AFB (Beale)). Drones are not allowed there.",
    );
  });

  it("groups LAANC cells by airport with the lowest ceiling, and flags the highest waypoint over its cell's ceiling", () => {
    const route = [
      wp(0, 38.725, -120.745, 50), // 200 ft cell, 164 ft: fine
      wp(1, 38.725, -120.735, 40), // 100 ft cell, 131 ft: over
      wp(2, 38.726, -120.735, 60), // 100 ft cell, 197 ft: over
      wp(3, 38.725, -120.746, 70), // 200 ft cell, 230 ft: over, and the highest waypoint overall
    ];
    const w = checkRoute(route, null, zones);
    expect(w).toHaveLength(2);
    expect(w[0]).toEqual({
      level: "caution", waypoint: 0,
      text: "Waypoints 1, 2, 3 and 4 are in controlled airspace near Placerville (PVF). You need LAANC authorization; the most it can approve here is 100 ft.",
    });
    expect(w[1]).toEqual({
      level: "danger", waypoint: 3,
      text: "Waypoint 4 is planned at 230 ft above the ground near Placerville (PVF), higher than the 200 ft LAANC can approve there. Lower it.",
    });
  });

  it("doesn't flag heights under the ceiling and treats a 0 ft grid as needing FAA authorization", () => {
    expect(checkRoute([wp(0, 38.725, -120.745, 60)], null, zones).map((x) => x.level)).toEqual(["caution"]);
    const w = checkRoute([wp(0, 38.555, -121.295), wp(1, 38.555, -121.275)], { lat: 38.555, lon: -121.295 }, zones);
    expect(w).toHaveLength(1);
    expect(w[0].level).toBe("danger");
    expect(w[0].text).toBe(
      "The takeoff point and waypoints 1 and 2 are in controlled airspace near Sacramento Mather (MHR) where LAANC can't approve flights automatically (0 ft on the FAA map). You need FAA authorization before flying there.",
    );
  });

  it("summarises long waypoint lists", () => {
    const route = Array.from({ length: 8 }, (_, i) => wp(i, 39.11 + i * 0.001, -121.44));
    expect(checkRoute(route, null, zones)[0].text).toMatch(/^8 waypoints \(1 to 8\) are inside/);
  });
});
