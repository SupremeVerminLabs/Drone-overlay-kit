import { describe, expect, it } from "vitest";
import { SurfaceModel, planCameraCheck } from "../src/core/surface";
import { CAMERA_CHECK_SPEED_MPS, cameraCheckMission, cameraCheckText } from "../src/core/cameraCheckFlight";
import { buildMissionFile, defaultPlan } from "../src/core/missionFile";
import { computeMission } from "../src/ui/compute";
import { destination } from "../src/core/geo";
import type { LatLon } from "../src/core/types";

const C: LatLon = { lat: 38.905, lon: -120.838 };

describe("camera check mission", () => {
  const base = defaultPlan();
  base.name = "North Bench";
  base.takeoff = { ...C };
  base.settings.heightMode = "obstacles";
  const pts = [C, destination(C, 90, 200), destination(C, 0, 200)];
  const check = planCameraCheck(pts, C, () => 100, new SurfaceModel())!;

  it("is one spots shape: fixed height above takeoff, camera down, facing north, a photo at every spot, 2 m/s, safe start on", () => {
    const m = cameraCheckMission(base, check);
    expect(m.name).toBe("North Bench camera check");
    expect(m.settings.terrainFollow).toBe(false);
    expect(m.settings.heightMode).toBe("ground");
    expect(m.settings.safeStartM).toBe(50);
    expect(m.items).toHaveLength(1);
    const it0 = m.items[0];
    expect(it0.type).toBe("waypoints");
    if (it0.type !== "waypoints") return;
    expect(it0.points).toHaveLength(check.spots.length);
    expect(it0.points.every((p) => p.headingDeg === 0 && p.gimbalPitchDeg === -90 && p.aglM === check.altM && p.speedMps === CAMERA_CHECK_SPEED_MPS && p.actions?.[0]?.type === "photo")).toBe(true);
    // The original plan isn't changed.
    expect(base.items).toHaveLength(0);
    expect(base.settings.heightMode).toBe("obstacles");
  });

  it("computes and saves as a normal ground-mode file with every photo spot at the same height", () => {
    const m = cameraCheckMission(base, check);
    const c = computeMission(m, () => 100, []);
    const photos = c.route.filter((w) => w.actions.some((a) => a.type === "photo"));
    expect(photos).toHaveLength(check.spots.length);
    expect(photos.every((w) => Math.abs(w.altM - check.altM) < 1e-9 && w.headingDeg === 0 && w.gimbalPitchDeg === -90)).toBe(true);
    expect(c.route[0].added).toBe("climb");
    const f = buildMissionFile(m, c.route, c.est, "t", "x", c.takeoffGroundM);
    expect(f.settings.terrainFollow).toBe(false);
    expect(f.settings.heightMode).toBe("ground");
    expect(f.route.every((w) => w.speedMps <= 2)).toBe(true);
  });

  it("keeps the pilot's own zones, trees and measured heights, as copies, so its checks see them", () => {
    const b = defaultPlan();
    b.takeoff = { ...C };
    b.zones = [{ id: "z", name: "Neighbour", kind: "noFly", shape: "circle", center: check.spots[3], radiusM: 20, floorM: null, ceilingM: null }];
    b.trees = [{ id: "t", lat: C.lat, lon: C.lon, heightM: 30 }] as typeof b.trees;
    b.measured = [{ id: "m" }] as unknown as typeof b.measured;
    const m = cameraCheckMission(b, check);
    expect([m.zones, m.trees, m.measured]).toEqual([b.zones, b.trees, b.measured]);
    expect(m.zones![0]).not.toBe(b.zones[0]);
    expect(computeMission(m, () => 100, []).warnings.some((w) => w.level === "danger" && w.text.includes("Neighbour"))).toBe(true);
  });

  it("says when the height limit eats the margin, and when heights around the circle are missing", () => {
    const flat = new SurfaceModel();
    const hill = (h: number) => planCameraCheck(pts, C, (q) => (q.lat === C.lat && q.lon === C.lon ? 0 : h), flat, { assumeUnknownM: 0 })!;
    expect(hill(20).roomM).toBe(hill(20).altM - 20);
    expect(hill(20).short).toBe(false);
    expect(hill(95).altM).toBe(120);
    expect(hill(95).short).toBe(true);
    expect(hill(200).roomM).toBe(-80);
    expect(cameraCheckText(hill(95), { minutes: 1, problems: [] }).join(" ")).toMatch(/only 82 ft above the highest thing/);
    expect(check.gaps).toBe(true);
    expect(cameraCheckText(check, { minutes: 1, problems: [] }).join(" ")).toMatch(/heights are missing for part of the circle/i);
  });

  it("explains the flight and what to do with the photos", () => {
    const lines = cameraCheckText(check, { minutes: 6.4, problems: [] });
    expect(lines[0]).toMatch(/photos straight down/);
    expect(lines.join(" ")).toMatch(/never lower a height/);
    expect(lines.join(" ")).toMatch(/separate mission file/);
    expect(cameraCheckText(check, { minutes: 1, problems: ["A.", "B."] }).join(" ")).toMatch(/found 2 problems with this flight: A\. B\./);
  });
});
