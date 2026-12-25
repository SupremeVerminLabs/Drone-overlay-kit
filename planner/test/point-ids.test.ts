// Point ids and per-point speeds survive save and reopen, and per-point speed reaches the route.
import { describe, expect, it } from "vitest";
import { buildMissionFile, defaultPlan, newItem, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { generateRoute } from "../src/core/generate";
import { applyHeights } from "../src/core/heights";
import { estimate } from "../src/core/estimate";
import { destination } from "../src/core/geo";

describe("waypoint point ids and speeds", () => {
  it("round trip through a saved file and drive the route", () => {
    const T = { lat: 40, lon: -105 };
    const p = defaultPlan();
    p.takeoff = T;
    const it0 = newItem("waypoints", T, p.drone);
    if (it0.type !== "waypoints") throw new Error("waypoints expected");
    it0.points = [
      { ...destination(T, 0, 20), id: "pt-a", speedMps: 1.5 },
      { ...destination(T, 90, 20), id: "pt-b" },
    ];
    p.items = [it0];
    const flat = () => 1000;
    const route = applyHeights(generateRoute(p), p.takeoff, flat, true);
    expect(route[0].speedMps).toBe(1.5);
    expect(route[route.length - 1].speedMps).toBe(it0.speedMps);
    const text = serializeMission(buildMissionFile(p, route, estimate(route, p.takeoff, p.drone, 3), "0.3.0", "now", 1000));
    const back = parseMissionFile(text).plan.items[0];
    if (back.type !== "waypoints") throw new Error("waypoints expected");
    expect(back.points.map((q) => q.id)).toEqual(["pt-a", "pt-b"]);
    expect(back.points[0].speedMps).toBe(1.5);
    expect(back.points[1].speedMps).toBeUndefined();
  });
});
