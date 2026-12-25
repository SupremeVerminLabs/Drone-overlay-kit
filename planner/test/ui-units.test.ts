import { describe, it, expect } from "vitest";
import {
  ftToM, fmtArea, fmtDistance, fmtDuration, fmtGsd, fmtHeight, fmtLength, fmtSpeed, m2ToAcres, mToFt, mpsToMph, parseLatLon, treeDensityLabel,
} from "../src/ui/units";

describe("conversions", () => {
  it("m and ft round trip", () => {
    expect(mToFt(120)).toBeCloseTo(393.7, 1);
    expect(ftToM(400)).toBeCloseTo(121.92, 2);
    expect(ftToM(mToFt(57.3))).toBeCloseTo(57.3, 9);
  });
  it("speed and area", () => {
    expect(mpsToMph(3)).toBeCloseTo(6.71, 2);
    expect(m2ToAcres(4046.8564224)).toBeCloseTo(1, 9);
  });
});

describe("display text", () => {
  it("heights show both units", () => {
    expect(fmtHeight(60)).toBe("60 m (197 ft)");
    expect(fmtHeight(NaN)).toBe("–");
  });
  it("speed", () => expect(fmtSpeed(3)).toBe("3.0 m/s (6.7 mph)"));
  it("distance switches to miles and km when long", () => {
    expect(fmtDistance(250)).toBe("820 ft · 250 m");
    expect(fmtDistance(1609.344)).toBe("1.00 mi · 1.61 km");
  });
  it("area in acres and m²", () => {
    expect(fmtArea(10000)).toBe("2.47 acres · 10,000 m²");
    expect(fmtArea(4046.86)).toBe("1.00 acre · 4,047 m²");
  });
  it("gsd and lengths", () => {
    expect(fmtGsd(2.54)).toBe("2.5 cm/px (1.00 in/px)");
    expect(fmtLength(4.25)).toBe("4.3 m (14 ft)");
    expect(fmtLength(30)).toBe("30 m (98 ft)");
  });
  it("durations", () => {
    expect(fmtDuration(45)).toBe("45 s");
    expect(fmtDuration(750)).toBe("12 min 30 s");
    expect(fmtDuration(3900)).toBe("1 h 05 min");
    expect(fmtDuration(-1)).toBe("–");
  });
  it("tree density labels", () => {
    expect([0, 20, 50, 80, 100].map(treeDensityLabel)).toEqual(["Open", "Light", "Medium", "Dense", "Very dense"]);
    expect(treeDensityLabel(-5)).toBe("Open");
    expect(treeDensityLabel(500)).toBe("Very dense");
  });
});

describe("parseLatLon", () => {
  it("accepts comma or space separated pairs", () => {
    expect(parseLatLon("38.906, -120.838")).toEqual({ lat: 38.906, lon: -120.838 });
    expect(parseLatLon("  38.906   -120.838 ")).toEqual({ lat: 38.906, lon: -120.838 });
  });
  it("refuses junk and out-of-range values", () => {
    expect(parseLatLon("Georgetown")).toBeNull();
    expect(parseLatLon("95, 10")).toBeNull();
    expect(parseLatLon("38, -190")).toBeNull();
    expect(parseLatLon("1, 2, 3")).toBeNull();
  });
});
