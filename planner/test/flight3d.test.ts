import { describe, it, expect } from "vitest";
import { advance, axis, moved, turn, smooth, compilePath, poseAt } from "../src/flight3d/path";
import { defaultPlan, buildMissionFile, parseMissionFile } from "../src/core/missionFile";
import { computeMission } from "../src/ui/compute";
import { fromLocal } from "../src/core/geo";
const home = { lat: 40, lon: -105 };
const a = { x: 0, y: 0, h: 50, yaw: 350, pitch: -40 };
const b = { ...a, x: 30, y: 40, h: 60, yaw: 10, pitch: -10, photo: true };
const c = { ...a, x: 90, y: 20, h: 48, yaw: 80 };
function plan() {
  const p = defaultPlan();
  p.takeoff = home;
  p.settings.terrainFollow = true;
  p.settings.safeStartM = null;
  p.settings.terrainSpots = false;
  return p;
}
describe("Flight studio", () => {
  it("filters small stick noise and clamps travel after a suspended frame", () => {
    expect(axis(0.13)).toBe(0);
    expect(axis(-1)).toBe(-1);
    const p = advance(
      { ...a, h: 120, yaw: 90, pitch: -90 },
      { forward: 1, right: 0, yaw: 0, pitch: -1, up: 1 },
      10,
      true,
    );
    expect(p.x).toBeCloseTo(2.25);
    expect(p.y).toBeCloseTo(0);
    expect(p.pitch).toBe(-90);
    expect(p.h).toBe(120);
  });
  it("samples independent angle and translation changes", () => {
    expect(moved(a, { ...a, yaw: 2 })).toBe(false);
    expect(moved(a, { ...a, pitch: -55 })).toBe(true);
    expect(moved(a, b)).toBe(true);
  });
  it("preserves exact pins, angles and only pinned photos", () => {
    const path = smooth([a, b, c], 0.85);
    expect(path[0]).toEqual(a);
    expect(path).toContainEqual(b);
    expect(path.at(-1)).toEqual(c);
    expect(path.filter((p) => p.photo)).toEqual([b]);
    expect(path.every((p) => p.h >= 48 && p.h <= 60 && p.pitch >= -40 && p.pitch <= -10)).toBe(true);
    expect(smooth([a, b, c], 0)).toEqual([a, b, c]);
    expect(path[1].x * 4).not.toBeCloseTo(path[1].y * 3);
  });
  it("turns through north in place without lateral movement", () => {
    const path = smooth([a, { ...a, yaw: 10 }], 1);
    expect(turn(350, 10)).toBe(20);
    expect(path.every((p) => p.x === 0 && p.y === 0 && (p.yaw >= 350 || p.yaw <= 10))).toBe(true);
    expect(path[2].yaw).toBeCloseTo(0);
  });
  it("rejects oversize, invalid and unsurveyed drafts", () => {
    expect(() => smooth([a, { ...a, x: 1000000 }], 0.5)).toThrow();
    expect(() => smooth([{ ...a, h: NaN }], 1)).toThrow();
    expect(() => compilePath(plan(), home, [a, b], 3, () => null, "p")).toThrow();
    expect(() => compilePath(plan(), home, [a, b], 16, () => 0, "p")).toThrow();
    expect(() => compilePath(plan(), home, [a, b], 3, (q) => (q.lat === home.lat ? 0 : 100), "p")).toThrow();
  });
  it("keeps local axes and relative heights with terrain follow off", () => {
    const p = plan();
    p.settings.terrainFollow = false;
    const spot = compilePath(p, home, [a, b], 2, () => null, "p").points[1];
    expect(spot.aglM).toBe(60);
    expect(spot).toMatchObject(fromLocal(home, b));
    expect(poseAt(home, spot, 60, 0, 0).y).toBeCloseTo(40);
    expect(p.items).toHaveLength(0);
  });
  it("round trips through the real planner and mission format on rising ground", () => {
    const p = plan(),
      path = smooth([a, b, c], 0.8);
    const ground = (q: typeof home) => 500 + (q.lat - home.lat) * 10000;
    p.items.push(compilePath(p, home, path, 2, ground, "p"));
    const r = computeMission(p, ground, []);
    expect(r.route).toHaveLength(path.length);
    r.route.forEach((spot, i) => expect(Math.abs(spot.altM - path[i].h)).toBeLessThan(0.011));
    const back = parseMissionFile(JSON.stringify(buildMissionFile(p, r.route, r.est, "test", "now", 500)));
    expect(back.route.find((q) => q.actions.some((v) => v.type === "photo"))).toMatchObject({
      headingDeg: 10,
      gimbalPitchDeg: -10,
      speedMps: 2,
    });
    expect(back.plan.items).toHaveLength(1);
  });
});
