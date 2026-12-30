// "Treat lidar wire points as measured" (docs/POWER_LINES.md): a mission default plus a choice per line, off by default.
import { describe, it, expect } from "vitest";
import {
  bottomTrustOf, lidarRefusedText, parsePowerLinePlans, underAllowed, MIN_LIDAR_MEASURED_POINTS, type PowerLinePlan,
} from "../src/core/powerLines";
import { computeMission } from "../src/ui/compute";
import { buildMissionFile, defaultPlan, newItem, normalizePlan, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { destination } from "../src/core/geo";
import type { ElevationFn, LatLon, WaypointsItem } from "../src/core/types";
import type { Obstacle } from "../src/core/obstacleTypes";

const T: LatLon = { lat: 38.9, lon: -120.84 };
const flat: ElevationFn = () => 800;
const at = (north: number, east = 0) => destination(destination(T, 0, north), 90, east);
const line = (): Obstacle => ({
  id: "osm:way/1", source: "osm", kind: "powerline", name: "Power line", heightM: 25, heightKnown: false,
  geometry: { type: "line", pts: [at(150, -300), at(150, 0), at(150, 300)] },
});
const SURVEY = "USGS 3DEP lidar point cloud, CA_X_2021";
const lidar = (extra: Partial<PowerLinePlan> = {}): PowerLinePlan =>
  ({ mode: "under", bottomAglM: 14, bottomSource: "lidar", lidarSurvey: SURVEY, lidarYear: 2021, lidarPoints: 40, ...extra });

function plan(pl: PowerLinePlan, lidarDefault?: boolean) {
  const p = defaultPlan();
  p.settings.safeStartM = null;
  p.takeoff = { ...T };
  const it = newItem("waypoints", T, p.drone) as WaypointsItem;
  it.aglM = 20;
  it.points = [at(300, 10)];
  p.items.push(it);
  p.settings.powerLinePlans = { "osm:way/1": pl };
  if (lidarDefault) p.settings.powerLineLidarMeasured = true;
  return p;
}
const run = (pl: PowerLinePlan, lidarDefault?: boolean) => computeMission(plan(pl, lidarDefault), flat, [], [], [line()]);

describe("treat lidar wire points as measured", () => {
  it("is off by default: a lidar lowest wire still needs the bypass", () => {
    expect(underAllowed(lidar())).toBe(false);
    expect(bottomTrustOf(lidar())).toBe("estimate");
    const c = run(lidar());
    expect(c.powerLines![0]).toMatchObject({ ok: false, bypass: false, lidarMeasured: false, bottomTrust: "estimate" });
    expect(c.conflicts).toHaveLength(1);
    expect(c.powerLineFile![0].bottomTrust).toBe("estimate");
  });

  it("on for the mission: plans under with no bypass and marks the leg and the file lidar-measured", () => {
    const c = run(lidar(), true);
    expect(c.conflicts).toHaveLength(0);
    const r = c.powerLines![0];
    expect(r).toMatchObject({ ok: true, bypass: false, lidarMeasured: true, bottomTrust: "lidar-measured", lidarSurvey: SURVEY, lidarYear: 2021, lidarPoints: 40 });
    const f = c.powerLineFile![0];
    expect(f).toMatchObject({ bottomSource: "lidar", bottomTrust: "lidar-measured", lidarSurvey: SURVEY, lidarYear: 2021, lidarPoints: 40 });
    expect(f.crossings[0]).toMatchObject({ plan: "under", lidarMeasured: true });
    expect(f.crossings[0].bypass).toBeUndefined();
    // The leg still says where the wire height came from: the survey, its year and the point count.
    expect(c.warnings.some((w) => /on lidar wire points you treat as measured: USGS 3DEP lidar point cloud, CA_X_2021 \(2021\), 40 points/.test(w.text))).toBe(true);
    expect(c.warnings.some((w) => /bypass you confirmed/.test(w.text))).toBe(false);
  });

  it("leaves the keep-out bubble as a bypassed under-pass has it", () => {
    const measured = run(lidar(), true).powerLines![0].bubble;
    const bypassed = run(lidar({ bypass: { confirmedAt: "2026-12-29T20:00:00.000Z" } })).powerLines![0].bubble;
    expect(measured).toEqual(bypassed);
  });

  it("a line's own choice wins over the mission default either way", () => {
    expect(run(lidar({ lidarMeasured: false }), true).powerLines![0]).toMatchObject({ ok: false, lidarMeasured: false });
    expect(run(lidar({ lidarMeasured: true })).powerLines![0]).toMatchObject({ ok: true, lidarMeasured: true });
    expect(underAllowed(lidar({ lidarMeasured: false }), true)).toBe(false);
    expect(underAllowed(lidar({ lidarMeasured: true }), false)).toBe(true);
  });

  it("needs enough wire points: too few, or no count, still needs a bypass", () => {
    const few = lidar({ lidarPoints: MIN_LIDAR_MEASURED_POINTS - 1 });
    expect(underAllowed(few, true)).toBe(false);
    expect(lidarRefusedText(few, true)).toMatch(/this find has 2/);
    const c = run(few, true);
    expect(c.powerLines![0]).toMatchObject({ ok: false, lidarMeasured: false, bottomTrust: "estimate" });
    expect(c.powerLines![0].reason).toMatch(/at least 3 points/);
    const none = lidar({ lidarPoints: undefined });
    expect(underAllowed(none, true)).toBe(false);
    expect(lidarRefusedText(none, true)).toMatch(/no point count/);
    expect(underAllowed(lidar({ lidarPoints: MIN_LIDAR_MEASURED_POINTS }), true)).toBe(true);
  });

  it("never touches the pilot's own measurement or a typed estimate", () => {
    const manual: PowerLinePlan = { mode: "under", bottomAglM: 14, bottomSource: "manual" };
    const estimate: PowerLinePlan = { mode: "under", bottomAglM: 14, bottomSource: "estimate", lidarMeasured: true };
    expect(bottomTrustOf(manual)).toBe("measured");
    expect(bottomTrustOf(manual, true)).toBe("measured");
    expect(bottomTrustOf(estimate, true)).toBe("estimate");
    expect(underAllowed(estimate, true)).toBe(false);
    const m = run(manual, true);
    expect(m.powerLines![0]).toMatchObject({ ok: true, lidarMeasured: false, bottomTrust: "measured" });
    expect(m.powerLineFile![0].bottomTrust).toBe("measured");
    expect(run(estimate, true).powerLines![0]).toMatchObject({ ok: false, bottomTrust: "estimate" });
  });

  it("an unknown lowest-wire source in a file reads as an estimate, a missing one as an older measurement", () => {
    const p = parsePowerLinePlans({ a: { mode: "under", bottomAglM: 12, bottomSource: "radar" }, b: { mode: "under", bottomAglM: 12 } })!;
    expect(p.a.bottomSource).toBe("estimate");
    expect(underAllowed(p.a, true)).toBe(false);
    expect(p.b.bottomSource).toBe("manual");
  });

  it("an opened mission file never brings the setting or a line's choice; the planner's own save keeps both", () => {
    const pl = plan(lidar({ lidarMeasured: true }), true);
    const c = computeMission(pl, flat, [], [], [line()]);
    const file = buildMissionFile(pl, c.route, c.est, "0.1.0", "2026-12-30T04:00:00Z", c.takeoffGroundM, undefined, null, c.powerLineFile);
    const opened = parseMissionFile(serializeMission(file)).plan;
    expect(opened.settings.powerLineLidarMeasured).toBeUndefined();
    expect(opened.settings.powerLinePlans!["osm:way/1"].lidarMeasured).toBeUndefined();
    expect(opened.settings.powerLinePlans!["osm:way/1"].lidarPoints).toBe(40);
    expect(computeMission(opened, flat, [], [], [line()]).powerLines![0].ok).toBe(false);
    const own = normalizePlan(JSON.parse(JSON.stringify(pl)))!.plan;
    expect(own.settings.powerLineLidarMeasured).toBe(true);
    expect(own.settings.powerLinePlans!["osm:way/1"].lidarMeasured).toBe(true);
  });
});
