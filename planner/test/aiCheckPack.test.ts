import { describe, it, expect } from "vitest";
import { aiCheckPackFiles, crossingsCsv, AI_CHECK_INSTRUCTIONS } from "../src/core/aiCheckPack";
import { applyPowerLinePlans, crossingReadouts, powerLinesForFile, type PowerLineOptions } from "../src/core/powerLines";
import { defaultPlan } from "../src/core/missionFile";
import { destination } from "../src/core/geo";
import type { LatLon, RouteWaypoint } from "../src/core/types";
import type { Obstacle } from "../src/core/obstacleTypes";

const T: LatLon = { lat: 38.9, lon: -120.84 };
const at = (n: number, e = 0) => destination(destination(T, 0, n), 90, e);
const opts: PowerLineOptions = { bufferM: 30, clearanceM: 15, underMarginM: 5, underFloorM: 5 };
const line: Obstacle = { id: "osm:way/1", source: "osm", kind: "powerline", name: "Power line (12 kV, Main \"St\")", heightM: 25, heightKnown: false, geometry: { type: "line", pts: [at(150, -300), at(150, 300)] } };
const route: RouteWaypoint[] = [{ ...at(300, 10), aglM: 20, speedMps: 3, headingDeg: null, gimbalPitchDeg: -90, actions: [{ type: "photo" }], item: 0, index: 0, altM: 20, groundM: 800 }];

function pack() {
  const plans = { "osm:way/1": { mode: "under" as const, bottomAglM: 14 } };
  const r = applyPowerLinePlans(route, T, () => 800, 800, [line], plans, opts);
  const ro = crossingReadouts(r.route, T, () => 800, 800, [line], plans, opts);
  const plan = { ...defaultPlan(), name: "Pack test", takeoff: T };
  const lines = powerLinesForFile(ro, [line]).map((l) => ({ id: l.id, name: l.name, pts: l.pts }));
  return { ro, files: aiCheckPackFiles({ plan, route: r.route, takeoffGroundM: 800, readouts: ro, lines, missionText: "{}", kmlText: "<kml/>", nowIso: "2026-12-28T06:00:00Z", appVersion: "0.9.0" }) };
}

describe("AI check pack", () => {
  it("has every file", () => {
    expect(Object.keys(pack().files).sort()).toEqual(["PROMPT.md", "crossings.csv", "mission.dsmission", "powerlines.geojson", "route.geojson", "route.kml"]);
  });
  it("the prompt names each crossing, the plan and the fixed instructions, and says it's advice", () => {
    const p = pack().files["PROMPT.md"];
    expect(p).toContain("fly under");
    expect(p).toContain("osm:way/1");
    expect(p).toContain("pilot's measurement");
    expect(p).toContain(AI_CHECK_INSTRUCTIONS);
    expect(p).toMatch(/isn't a clearance or a safety guarantee/);
  });
  it("the CSV quotes names with commas and quotes, one row per crossing", () => {
    const csv = crossingsCsv(pack().ro);
    const rows = csv.trim().split("\r\n");
    expect(rows).toHaveLength(2);
    expect(rows[1]).toContain('"Power line (12 kV, Main ""St"")"');
    expect(rows[1]).toContain(",under,");
  });
  it("the GeoJSON files parse and hold the path, spots, line and crossing", () => {
    const f = pack().files;
    const r = JSON.parse(f["route.geojson"]);
    expect(r.features.some((x: { properties: { kind: string } }) => x.properties.kind === "path")).toBe(true);
    const l = JSON.parse(f["powerlines.geojson"]);
    expect(l.features.map((x: { properties: { kind: string } }) => x.properties.kind).sort()).toEqual(["crossing", "line"]);
  });
});
