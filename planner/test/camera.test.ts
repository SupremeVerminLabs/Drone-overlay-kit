import { describe, it, expect } from "vitest";
import { cameraSpec, effectiveOverlap, footprintM, gsdCmPerPx, spacingM, halfFovTangents } from "../src/core/camera";

describe("camera", () => {
  it("has the right specs per drone", () => {
    expect(cameraSpec("MAVIC_AIR_2").diagonalFovDeg).toBe(84);
    expect(cameraSpec("MINI_2").diagonalFovDeg).toBe(83);
    expect(cameraSpec("MAVIC_AIR_2").photoWidthOptions).toEqual([4000, 8000]);
    expect(cameraSpec("MINI_2").photoWidthOptions).toEqual([4000]);
    expect(cameraSpec("MAVIC_AIR_2").ratedFlightMin).toBe(34);
    expect(cameraSpec("MINI_2").ratedFlightMin).toBe(31);
  });

  it("splits the diagonal FOV into 4:3 parts", () => {
    const { tanH, tanV } = halfFovTangents("MAVIC_AIR_2");
    // The diagonal of the half-FOV tangents gives back tan(42 deg).
    expect(Math.hypot(tanH, tanV)).toBeCloseTo(Math.tan((42 * Math.PI) / 180), 9);
    expect(tanH / tanV).toBeCloseTo(4 / 3, 9);
  });

  it("Mavic Air 2 at 60 m covers about 86 x 65 m at about 2.2 cm/px", () => {
    const fp = footprintM(60, "MAVIC_AIR_2");
    expect(fp.widthM).toBeCloseTo(86.4, 0);
    expect(fp.heightM).toBeCloseTo(64.8, 0);
    expect(gsdCmPerPx(60, "MAVIC_AIR_2", 4000)).toBeCloseTo(2.16, 2);
    expect(gsdCmPerPx(60, "MAVIC_AIR_2", 8000)).toBeCloseTo(1.08, 2);
  });

  it("Mini 2 has a slightly narrower view", () => {
    expect(footprintM(60, "MINI_2").widthM).toBeLessThan(footprintM(60, "MAVIC_AIR_2").widthM);
  });

  it("tree density raises overlap toward 90/85", () => {
    expect(effectiveOverlap(70, 60, 0)).toEqual({ front: 70, side: 60 });
    expect(effectiveOverlap(70, 60, 100)).toEqual({ front: 90, side: 85 });
    const half = effectiveOverlap(70, 60, 50);
    expect(half.front).toBeCloseTo(80);
    expect(half.side).toBeCloseTo(72.5);
  });

  it("tree density keeps a base already above the dense value, and clamps to 0..95", () => {
    expect(effectiveOverlap(93, 88, 100)).toEqual({ front: 93, side: 88 });
    expect(effectiveOverlap(99, -5, 0)).toEqual({ front: 95, side: 0 });
    expect(effectiveOverlap(70, 60, 500)).toEqual({ front: 90, side: 85 });
  });

  it("spacing uses footprint height along the line and width across", () => {
    const s = spacingM(60, "MAVIC_AIR_2", 75, 65, 0);
    const fp = footprintM(60, "MAVIC_AIR_2");
    expect(s.photoSpacingM).toBeCloseTo(fp.heightM * 0.25, 6);
    expect(s.lineSpacingM).toBeCloseTo(fp.widthM * 0.35, 6);
    const dense = spacingM(60, "MAVIC_AIR_2", 75, 65, 100);
    expect(dense.photoSpacingM).toBeLessThan(s.photoSpacingM);
    expect(dense.lineSpacingM).toBeLessThan(s.lineSpacingM);
  });
});
