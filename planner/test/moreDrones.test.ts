import { describe, it, expect } from "vitest";
import { DRONE_KINDS, cameraSpec, footprintM, gsdCmPerPx, halfFovTangents, isDroneKind } from "../src/core/camera";
import { buildMissionFile, defaultPlan, newItem, normalizePlan, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { generateRoute } from "../src/core/generate";
import { applyHeights } from "../src/core/heights";
import { estimate } from "../src/core/estimate";
import { destination } from "../src/core/geo";
import { DRONE_RANGE_M, modelFor, parseModel } from "../src/flight3d/signal";
import type { DroneKind, GridItem, LatLon } from "../src/core/types";

// DJI spec sheets: diagonal FOV, photo size; footprint and GSD straight down from 100 m.
const CASES: Array<[DroneKind, number, number, number, number, number, number]> = [
  // drone, FOV, aspect, width px, footprint width m, height m, GSD cm/px
  ["AIR_2S", 88, 3 / 2, 5472, 160.7, 107.1, 2.94],
  ["MINI_SE", 83, 4 / 3, 4000, 141.6, 106.2, 3.54],
  ["MAVIC_2_PRO", 77, 3 / 2, 5472, 132.4, 88.2, 2.42],
  ["MAVIC_2_ZOOM", 83, 4 / 3, 4000, 141.6, 106.2, 3.54],
  ["PHANTOM_4_PRO_V2", 84, 3 / 2, 5472, 149.8, 99.9, 2.74],
];

describe("more DJI drones", () => {
  it("are listed and known by their mission file names", () => {
    expect(DRONE_KINDS).toEqual(["MAVIC_AIR_2", "MINI_2", "AIR_2S", "MINI_SE", "MAVIC_2_PRO", "MAVIC_2_ZOOM", "PHANTOM_4_PRO_V2"]);
    expect(isDroneKind("PHANTOM_4")).toBe(false);
    expect(isDroneKind("toString")).toBe(false);
  });

  for (const [d, fov, aspect, px, w, h, gsd] of CASES) {
    it(`${d}: camera, footprint and GSD at 100 m`, () => {
      const s = cameraSpec(d);
      expect(s.diagonalFovDeg).toBe(fov);
      expect(s.photoAspect).toBeCloseTo(aspect, 9);
      expect(s.defaultPhotoWidthPx).toBe(px);
      expect(s.photoWidthOptions).toEqual([px]);
      expect(s.minPhotoIntervalS).toBe(2);
      const { tanH, tanV } = halfFovTangents(d);
      expect(tanH / tanV).toBeCloseTo(aspect, 9);
      expect(Math.hypot(tanH, tanV)).toBeCloseTo(Math.tan((fov / 2) * (Math.PI / 180)), 9);
      const fp = footprintM(100, d);
      expect(fp.widthM).toBeCloseTo(w, 0);
      expect(fp.heightM).toBeCloseTo(h, 0);
      expect(fp.widthM / fp.heightM).toBeCloseTo(aspect, 9);
      expect(gsdCmPerPx(100, d, px)).toBeCloseTo(gsd, 2);
    });
  }

  it("rated flight times from DJI", () => {
    expect(DRONE_KINDS.filter((d) => d !== "MAVIC_AIR_2" && d !== "MINI_2").map((d) => cameraSpec(d).ratedFlightMin)).toEqual([31, 30, 31, 31, 30]);
  });

  it("a new grid takes the drone's photo width", () => {
    const g = newItem("grid", { lat: 38.9, lon: -120.84 }, "AIR_2S") as GridItem;
    expect(g.photoWidthPx).toBe(5472);
  });

  it("a mission for the Air 2S saves and opens again as the Air 2S", () => {
    const T: LatLon = { lat: 38.9, lon: -120.84 };
    const p = defaultPlan();
    p.drone = "AIR_2S";
    p.takeoff = T;
    const g = newItem("grid", destination(T, 90, 60), p.drone);
    p.items = [g];
    const route = applyHeights(generateRoute(p), T, () => 800, true);
    const est = estimate(route, T, p.drone, p.settings.speedMps);
    const file = buildMissionFile(p, route, est, "test", "now", 800);
    expect(file.drone).toBe("AIR_2S");
    const back = parseMissionFile(serializeMission(file));
    expect(back.plan.drone).toBe("AIR_2S");
    expect((back.plan.items[0] as GridItem).photoWidthPx).toBe(5472);
    expect(back.route).toEqual(file.route);
    for (const d of ["MINI_SE", "MAVIC_2_PRO", "MAVIC_2_ZOOM", "PHANTOM_4_PRO_V2"] as const) {
      expect(parseMissionFile(serializeMission({ ...file, drone: d })).plan.drone).toBe(d);
      expect(normalizePlan({ ...p, drone: d })?.plan.drone).toBe(d);
    }
  });

  it("signal range starts from each drone's published range", () => {
    expect(modelFor("AIR_2S").rangeM).toEqual({ FCC: 12000, CE: 8000 });
    expect(modelFor("MINI_SE").rangeM).toEqual({ FCC: 4000, CE: 2000 });
    expect(modelFor("MAVIC_2_PRO").rangeM).toEqual({ FCC: 8000, CE: 5000 });
    expect(modelFor("MAVIC_2_ZOOM").rangeM).toEqual(DRONE_RANGE_M.MAVIC_2_PRO);
    expect(modelFor("PHANTOM_4_PRO_V2").rangeM).toEqual({ FCC: 8000, CE: 5000 });
    expect(modelFor("MINI_2").rangeM).toEqual({ FCC: 10000, CE: 6000 });
    // a calibration without a range keeps the drone's own
    expect(parseModel(JSON.stringify({ format: "dronesurvey-signal-model", version: 1 }), modelFor("MINI_SE")).rangeM.FCC).toBe(4000);
  });
});
