import { describe, it, expect } from "vitest";
import { buildTimeline, cameraFootprint, stateAt } from "../src/core/simulate";
import { estimate } from "../src/core/estimate";
import { applyHeights } from "../src/core/heights";
import { generateRoute } from "../src/core/generate";
import { footprintM } from "../src/core/camera";
import { defaultPlan, newItem } from "../src/core/missionFile";
import { destination, distanceM } from "../src/core/geo";
import type { LatLon, RouteWaypoint, WaypointsItem } from "../src/core/types";

// Synthetic place, not a real site.
const O: LatLon = { lat: 40.0, lon: -105.0 };

function wp(p: LatLon, altM: number, extra: Partial<RouteWaypoint> = {}): RouteWaypoint {
  return { ...p, index: 0, altM, aglM: altM, groundM: null, speedMps: 2, headingDeg: null, gimbalPitchDeg: -90, actions: [], item: 0, ...extra };
}

describe("buildTimeline", () => {
  it("app pace total equals the estimate's appTimeS for generated missions", () => {
    for (const type of ["waypoints", "grid", "orbit", "patrol", "facade"] as const) {
      const p = defaultPlan();
      p.takeoff = destination(O, 200, 80);
      const it = newItem(type, O, p.drone);
      if (it.type === "waypoints") it.points[0].actions = [{ type: "hover", seconds: 12 }, { type: "photo" }];
      p.items = [it];
      const route = applyHeights(generateRoute(p), p.takeoff, null, false);
      const tl = buildTimeline(route, p.takeoff, p.drone, "app");
      const est = estimate(route, p.takeoff, p.drone, p.settings.speedMps);
      expect(Math.abs(tl.totalS - est.appTimeS)).toBeLessThan(1);
    }
  });
  it("climbs straight up first, then flies across, interpolating each part", () => {
    const a = destination(O, 90, 100);
    const route = [wp(a, 40, { index: 0 })];
    const tl = buildTimeline(route, O, "MAVIC_AIR_2", "app");
    // 40 m climb at 1 m/s = 40 s, then 100 m at 2 m/s = 50 s
    expect(tl.segments[0].t1).toBeCloseTo(40, 6);
    expect(tl.segments[1].t1).toBeCloseTo(90, 6);
    const up = stateAt(tl, 20);
    expect(up.phase).toBe("move");
    expect(distanceM(up.pos, O)).toBeLessThan(0.01); // still over the takeoff
    expect(up.altM).toBeCloseTo(20, 6);
    const s = stateAt(tl, 65);
    expect(distanceM(s.pos, O)).toBeCloseTo(50, 0);
    expect(s.altM).toBeCloseTo(40, 6);
    expect(s.headingDeg).toBeCloseTo(90, 0); // follows the path
    expect(s.spot).toBe(0);
  });

  it("flies across first, then comes down, on a descending leg", () => {
    const route = [wp(O, 60, { index: 0 }), wp(destination(O, 0, 40), 30, { index: 1 })];
    const tl = buildTimeline(route, null, "MAVIC_AIR_2", "app");
    const mid = stateAt(tl, 10); // spot 1 asks for nothing, so no stop there: 10 s of the 20 s across
    expect(mid.altM).toBeCloseTo(60, 6);
    expect(distanceM(mid.pos, O)).toBeCloseTo(20, 0);
  });
  it("stops only where the plan asks for something", () => {
    const route = [wp(O, 30, { index: 0 }), wp(destination(O, 0, 20), 30, { index: 1, stop: true }), wp(destination(O, 0, 40), 30, { index: 2, actions: [{ type: "photo" }] }), wp(destination(O, 0, 60), 30, { index: 3 })];
    const tl = buildTimeline(route, null, "MAVIC_AIR_2", "app");
    expect(tl.segments.filter((s) => s.kind === "spot").map((s) => Math.round(s.t1 - s.t0))).toEqual([0, 15, 15, 15]);
    expect(Math.abs(tl.totalS - estimate(route, null, "MAVIC_AIR_2", 2).appTimeS)).toBeLessThan(1e-9);
  });
  it("waits at a spot for 15 s plus hover, and reports the hover left", () => {
    const route = [wp(O, 30, { actions: [{ type: "hover", seconds: 10 }] }), wp(destination(O, 0, 20), 30, { index: 1, headingDeg: 45 })];
    const tl = buildTimeline(route, null, "MAVIC_AIR_2", "app");
    expect(tl.segments.map((s) => s.kind)).toEqual(["spot", "move", "spot"]);
    expect(tl.segments[0].t1).toBe(25);
    const s = stateAt(tl, 20);
    expect(s.phase).toBe("spot");
    expect(s.hoverLeftS).toBeCloseTo(5, 6);
    expect(stateAt(tl, 30).headingDeg).toBe(45);
    const end = stateAt(tl, 1e9);
    expect(end.phase).toBe("done");
    expect(end.remainingS).toBe(0);
    expect(end.batteryUsed).toBeCloseTo(tl.totalS / tl.budgetS, 9);
  });
  it("planned pace uses each leg's speed and photo time", () => {
    const p = defaultPlan();
    p.takeoff = O;
    const it = newItem("waypoints", destination(O, 0, 30), p.drone) as WaypointsItem;
    it.speedMps = 1;
    p.items = [it];
    const route = applyHeights(generateRoute(p), p.takeoff, null, false);
    const tl = buildTimeline(route, p.takeoff, p.drone, "planned");
    const app = buildTimeline(route, p.takeoff, p.drone, "app");
    expect(tl.totalS).not.toBeCloseTo(app.totalS, 0);
    expect(tl.segments[2].t1 - tl.segments[2].t0).toBeCloseTo(50, 1); // 50 m leg at 1 m/s
  });
  it("an empty route is an empty timeline", () => {
    const tl = buildTimeline([], O, "MINI_2", "app");
    expect(tl.totalS).toBe(0);
    expect(stateAt(tl, 5).phase).toBe("empty");
  });
});

describe("cameraFootprint", () => {
  it("straight down matches footprintM, turned to the heading", () => {
    const f = cameraFootprint(50, -90, 0, "MAVIC_AIR_2");
    const fp = footprintM(50, "MAVIC_AIR_2");
    const xs = f.corners.map((c) => c.x), ys = f.corners.map((c) => c.y);
    expect(Math.max(...xs) - Math.min(...xs)).toBeCloseTo(fp.widthM, 6);
    expect(Math.max(...ys) - Math.min(...ys)).toBeCloseTo(fp.heightM, 6);
    expect(f.clipped).toBe(false);
    const g = cameraFootprint(50, -90, 90, "MAVIC_AIR_2");
    const gx = g.corners.map((c) => c.x);
    expect(Math.max(...gx) - Math.min(...gx)).toBeCloseTo(fp.heightM, 6);
  });
  it("tilted is a trapezoid ahead of the drone, wider at the far edge", () => {
    const f = cameraFootprint(50, -45, 0, "MAVIC_AIR_2");
    const [nl, nr, fr, fl] = f.corners;
    expect(nl.y).toBeGreaterThan(0);
    expect(fr.y).toBeGreaterThan(nr.y);
    expect(fr.x - fl.x).toBeGreaterThan(nr.x - nl.x);
  });
  it("level camera reaches the horizon: far edge cut and marked", () => {
    const f = cameraFootprint(50, 0, 0, "MINI_2", 300);
    expect(f.clipped).toBe(true);
    expect(Math.max(...f.corners.map((c) => Math.hypot(c.x, c.y)))).toBeLessThanOrEqual(300.001);
  });
});
