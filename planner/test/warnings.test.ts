import { describe, it, expect } from "vitest";
import { checkMission, fmtHeight } from "../src/core/warnings";
import { defaultPlan, newItem } from "../src/core/missionFile";
import { applyHeights, legClearances } from "../src/core/heights";
import { generateRoute } from "../src/core/generate";
import { destination } from "../src/core/geo";
import type { GridItem, LatLon, Plan, RouteWaypoint } from "../src/core/types";
import type { LegClearance } from "../src/core/heights";

const T: LatLon = { lat: 38.9, lon: -120.84 };
function rw(p: LatLon, altM: number, index: number, aglM = altM): RouteWaypoint {
  return { ...p, aglM, altM, groundM: null, speedMps: 3, headingDeg: null, gimbalPitchDeg: -90, actions: [{ type: "photo" }], item: 0, index };
}
function plan(over: Partial<Plan> = {}): Plan {
  return { ...defaultPlan(), takeoff: T, ...over };
}
const texts = (w: { text: string }[]) => w.map((x) => x.text).join("\n");

describe("checkMission", () => {
  it("formats heights with feet", () => {
    expect(fmtHeight(60)).toBe("60 m (197 ft)");
    expect(fmtHeight(120)).toBe("120 m (394 ft)");
  });

  it("a normal mission has no danger or caution", () => {
    const p = plan({ items: [newItem("grid", destination(T, 0, 100), "MAVIC_AIR_2")] });
    const flat = () => 800;
    const route = applyHeights(generateRoute(p), p.takeoff, flat, true);
    const w = checkMission(p, route, legClearances(route, p.takeoff, flat), true);
    expect(w.filter((x) => x.level !== "info")).toEqual([]);
  });

  it("no takeoff and empty route are dangers", () => {
    const w = checkMission(plan({ takeoff: null }), [], [], true);
    expect(w.filter((x) => x.level === "danger")).toHaveLength(2);
    expect(texts(w)).toMatch(/takeoff/i);
    expect(texts(w)).toMatch(/empty/i);
  });

  it("heights outside the app's limits and over the legal limit", () => {
    const a = destination(T, 0, 50);
    const route = [rw(a, 3, 0), rw(destination(a, 0, 50), 130, 1, 125)];
    const w = checkMission(plan(), route, [], true);
    const d = w.filter((x) => x.level === "danger");
    expect(d.find((x) => x.waypoint === 0)?.text).toMatch(/below.*5 m \(16 ft\)/);
    expect(d.find((x) => x.waypoint === 1 && /upper limit/.test(x.text))?.text).toMatch(/130 m \(427 ft\)/);
    expect(texts(d)).toMatch(/legal limit/);
  });

  it("many low spots are summed up", () => {
    const route = Array.from({ length: 9 }, (_, i) => rw(destination(T, 0, 10 + i * 10), 2, i));
    const w = checkMission(plan(), route, [], true).filter((x) => /below/.test(x.text));
    expect(w).toHaveLength(6);
    expect(w[5].text).toMatch(/^4 more spots/);
  });

  it("leg clearance: caution under 10 m, danger under 0, takeoff leg only for danger", () => {
    const route = [rw(destination(T, 0, 50), 60, 0), rw(destination(T, 0, 120), 60, 1), rw(destination(T, 0, 190), 60, 2)];
    const full = { lengthM: 70, endpointsKnown: true, interiorSamples: 6, interiorMissing: 0, unsampled: [] as Array<[number, number]> };
    const c: LegClearance[] = [
      { leg: 0, fromIndex: -1, toIndex: 0, minClearanceM: 4, at: T, ...full },
      { leg: 1, fromIndex: 0, toIndex: 1, minClearanceM: 6, at: T, ...full },
      { leg: 2, fromIndex: 1, toIndex: 2, minClearanceM: -12, at: T, ...full },
    ];
    const w = checkMission(plan(), route, c, true);
    expect(w.filter((x) => x.level === "caution")).toHaveLength(1);
    expect(w.find((x) => x.level === "caution")?.text).toMatch(/spot 1 to spot 2.*6 m \(20 ft\)/);
    expect(w.find((x) => /into the ground/.test(x.text))?.text).toMatch(/spot 2 to spot 3/);
  });

  it("long legs, missing elevation and battery count", () => {
    const far = destination(T, 0, 150);
    const w = checkMission(plan(), [rw(far, 60, 0)], [], false);
    expect(w.filter((x) => x.level === "danger").map((x) => x.text).join("\n")).toMatch(/takeoff to spot 1 is 150 m long/);
    expect(w.filter((x) => x.level === "danger").map((x) => x.text).join("\n")).toMatch(/Terrain follow is on/);
    const many = Array.from({ length: 200 }, (_, i) => rw(T, 60, i));
    expect(texts(checkMission(plan(), many, [], true))).toMatch(/about 3 batteries/);
  });

  it("coarse grid GSD is info", () => {
    const g = { ...(newItem("grid", T, "MAVIC_AIR_2") as GridItem), aglM: 150, name: "Big field" };
    const w = checkMission(plan({ items: [g] }), [rw(destination(T, 0, 10), 60, 0)], [], true);
    expect(w.find((x) => x.level === "info" && /Big field/.test(x.text))?.text).toMatch(/cm per pixel/);
  });
});
