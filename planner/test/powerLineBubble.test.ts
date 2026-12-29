import { describe, expect, it } from "vitest";
import { bubbleAt, bubbleText, bubbleWhyText, bubbleWidth, bufferForObstacle, voltageOf } from "../src/core/powerLineBubble";
import type { Obstacle } from "../src/core/obstacleTypes";

const line = (extra: Partial<Obstacle> = {}): Obstacle => ({
  id: "osm:way/1", source: "osm", kind: "powerline", name: "Power line", heightM: 25, heightKnown: false,
  geometry: { type: "line", pts: [{ lat: 38.9, lon: -120.8 }, { lat: 38.91, lon: -120.8 }] }, ...extra,
});

describe("power line keep-out bubble", () => {
  it("reads the voltage from the tag, else the name", () => {
    expect(voltageOf(line({ voltageKv: 115 }))).toBe(115);
    expect(voltageOf(line({ name: "Power line (230 kV, Big Line)" }))).toBe(230);
    expect(voltageOf(line())).toBeNull();
  });
  it("sizes the half-width by voltage, exactly as docs/POWER_LINES.md says", () => {
    const w = (kv: number | undefined, extra: Partial<Obstacle> = {}) => bubbleWidth(line({ ...(kv != null ? { voltageKv: kv } : {}), ...extra })).halfWidthM;
    expect(w(12)).toBe(12.5);
    expect(w(69)).toBe(21);
    expect(w(115)).toBe(25);
    expect(w(230)).toBe(32);
    expect(w(345)).toBe(38);
    expect(w(500)).toBe(42);
    expect(w(undefined)).toBe(32); // unknown: the 200-299 kV class
    expect(bubbleWidth(line()).kvKnown).toBe(false);
    expect(w(undefined, { minorLine: true })).toBe(12.5);
    expect(bubbleWidth(line({ kind: "aerialway", name: "Chair lift" })).halfWidthM).toBe(12);
  });
  it("widens the check buffer for wires only, never narrows it", () => {
    expect(bufferForObstacle(line({ voltageKv: 500 }), 30)).toBe(42);
    expect(bufferForObstacle(line({ voltageKv: 12 }), 30)).toBe(30);
    expect(bufferForObstacle({ ...line(), kind: "tower", geometry: { type: "point", p: { lat: 1, lon: 1 } } }, 30)).toBe(30);
  });
  it("reaches the ground unless planned under a measured wire, and says so", () => {
    const b = bubbleAt(line({ voltageKv: 115 }), 840, 815, 15, null);
    expect(b).toMatchObject({ topMslM: 855, bottomMslM: 815, bottomIsGround: true });
    expect(bubbleText(b, 815)).toBe("Keep out: 82 ft either side, from the ground up to 131 ft above it.");
    const u = bubbleAt(line({ voltageKv: 115 }), 840, 815, 15, { bottomWireMslM: 826, marginM: 5 });
    expect(u).toMatchObject({ bottomMslM: 821, bottomIsGround: false });
    expect(bubbleText(u, 815)).toMatch(/from 20 ft/);
    expect(bubbleText(bubbleAt(line(), null, null, 15, null), null)).toMatch(/isn't known/);
    expect(bubbleWhyText(bubbleWidth(line()))).toMatch(/treated as 230 kV/);
  });
});
