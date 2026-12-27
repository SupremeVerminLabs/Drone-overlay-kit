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

  it("explains the flight and what to do with the photos", () => {
    const lines = cameraCheckText(check, { minutes: 6.4, problems: [] });
    expect(lines[0]).toMatch(/photos straight down/);
    expect(lines.join(" ")).toMatch(/never lower a height/);
    expect(lines.join(" ")).toMatch(/separate mission file/);
    expect(cameraCheckText(check, { minutes: 1, problems: ["A.", "B."] }).join(" ")).toMatch(/found 2 problems with this flight: A\. B\./);
  });
});
