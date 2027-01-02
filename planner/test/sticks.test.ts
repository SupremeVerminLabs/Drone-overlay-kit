import { describe, it, expect } from "vitest";
import { CEILING_MS, controllerFor, nextGimbalChange, sticksAt, sticksForMode, TURN_DEG_S } from "../src/core/sticks";
import type { SimSegment, Timeline } from "../src/core/simulate";
import { controllerSvg } from "../src/ui/sticksSvg";
import { stickWords } from "../src/ui/sticksView";
import type { DroneKind } from "../src/core/types";

// Synthetic place, not a real site. 0.0001° of latitude is about 11.1 m.
const LAT = 40, LON = -105;
const node = (dLatM: number, dLonM: number, altM: number, headingDeg: number, gimbalPitchDeg = -90) => ({
  p: { lat: LAT + dLatM / 111_320, lon: LON + dLonM / (111_320 * Math.cos((LAT * Math.PI) / 180)) },
  altM, headingDeg, gimbalPitchDeg,
});
function timeline(segments: SimSegment[]): Timeline {
  return { segments, totalS: segments.length ? segments[segments.length - 1].t1 : 0, budgetS: 1000, spots: 2, pace: "app" };
}
const move = (t0: number, t1: number, from: ReturnType<typeof node>, to: ReturnType<typeof node>, spot = 1): SimSegment =>
  ({ kind: "move", t0, t1, from, to, spot, hoverS: 0 });
const spot = (t0: number, t1: number, at: ReturnType<typeof node>, s = 1): SimSegment => ({ kind: "spot", t0, t1, from: at, to: at, spot: s, hoverS: 0 });

describe("sticks", () => {
  it("flying north while facing north is all right-stick forward in mode 2", () => {
    const a = node(0, 0, 30, 0), b = node(30, 0, 30, 0);               // 30 m north in 10 s = 3 m/s
    const s = sticksAt(timeline([spot(0, 2, a, 0), move(2, 12, a, b)]), 7);
    expect(s.phase).toBe("move");
    expect(s.forwardMs).toBeCloseTo(3, 1);
    expect(s.rightMs).toBeCloseTo(0, 1);
    expect(s.pitch).toBeCloseTo(0.2, 2);                               // full throw is 15 m/s in the app's preview
    expect(s.right.y).toBeCloseTo(0.2, 2);
    expect(s.left.x).toBe(0); expect(s.left.y).toBe(0);
  });

  it("a fast leg isn't pinned at full throw until the app's 15 m/s, as in its own preview", () => {
    const throwAt = (ms: number) => sticksAt(timeline([move(0, 10, node(0, 0, 30, 0), node(ms * 10, 0, 30, 0))]), 5).right.y;
    expect(throwAt(5)).toBeCloseTo(1 / 3, 3);
    expect(throwAt(15)).toBeCloseTo(1, 3);
    expect(throwAt(20)).toBe(1);
  });

  it("flying east while facing north is a push to the right; climbing raises the left stick", () => {
    const a = node(0, 0, 20, 0), b = node(0, 15, 40, 0);               // 1.5 m/s east, 2 m/s up
    const s = sticksAt(timeline([move(0, 10, a, b)]), 5);
    expect(s.rightMs).toBeCloseTo(1.5, 1);
    expect(s.forwardMs).toBeCloseTo(0, 1);
    expect(s.roll).toBeCloseTo(1.5 / CEILING_MS, 2);
    expect(s.upMs).toBeCloseTo(2, 5);
    expect(s.left.y).toBeCloseTo(0.5, 2);                              // 2 of 4 m/s
  });

  it("turns first at the app's turn rate, then flies", () => {
    const a = node(0, 0, 30, 0), b = node(0, 30, 30, 90);              // face east, then go east
    const tl = timeline([move(0, 20, a, b)]);
    const turning = sticksAt(tl, 1);
    expect(turning.yawDegS).toBeCloseTo(TURN_DEG_S, 5);
    expect(turning.left.x).toBeCloseTo(TURN_DEG_S / 100, 5);
    const flying = sticksAt(tl, 10);                                   // 90° at 20°/s is done after 4.5 s
    expect(flying.yawDegS).toBe(0);
    expect(flying.headingDeg).toBeCloseTo(90, 5);
    expect(flying.forwardMs).toBeGreaterThan(1.4);
    expect(Math.abs(flying.rightMs)).toBeLessThan(0.01);
  });

  it("turns the short way round", () => {
    const a = node(0, 0, 30, 350), b = node(10, 0, 30, 10);
    expect(sticksAt(timeline([move(0, 10, a, b)]), 0.1).yawDegS).toBeGreaterThan(0);
  });

  it("centres the sticks while hovering and when finished, and copes with an empty plan", () => {
    const a = node(0, 0, 30, 0, -45), b = node(30, 0, 30, 0, -45);
    const tl = timeline([move(0, 10, a, b), spot(10, 18, b)]);
    for (const t of [12, 18, 99]) {
      const s = sticksAt(tl, t);
      expect([s.left.x, s.left.y, s.right.x, s.right.y]).toEqual([0, 0, 0, 0]);
      expect(s.gimbalDeg).toBe(-45);
    }
    expect(sticksAt(tl, 99).phase).toBe("done");
    expect(sticksAt(timeline([]), 3).phase).toBe("empty");
  });

  it("tilts the gimbal at the start of the leg and says when it next changes", () => {
    const a = node(0, 0, 30, 0, -90), b = node(30, 0, 30, 0, -30), c = node(60, 0, 30, 0, -30);
    const tl = timeline([move(0, 10, a, b), spot(10, 12, b), move(12, 22, b, c, 2)]);
    const s = sticksAt(tl, 1);
    expect(s.gimbalDegS).toBeGreaterThan(0);                           // -90 to -30 is tilting up
    expect(s.gimbalDeg).toBeGreaterThan(-90);
    expect(s.gimbalDeg).toBeLessThan(-30);
    expect(sticksAt(tl, 5).gimbalDegS).toBe(0);                        // 60° at 30°/s is done after 2 s
    expect(sticksAt(tl, 5).gimbalDeg).toBeCloseTo(-30, 5);
    expect(nextGimbalChange(tl, 0)).toEqual({ atS: 0, toDeg: -30 });
    expect(nextGimbalChange(tl, 1)).toBeNull();
  });

  it("puts each control on the right stick for modes 1, 2 and 3", () => {
    expect(sticksForMode(0.1, 0.2, 0.3, 0.4, 2)).toEqual({ left: { x: 0.4, y: 0.3 }, right: { x: 0.2, y: 0.1 } });
    expect(sticksForMode(0.1, 0.2, 0.3, 0.4, 1)).toEqual({ left: { x: 0.4, y: 0.1 }, right: { x: 0.2, y: 0.3 } });
    expect(sticksForMode(0.1, 0.2, 0.3, 0.4, 3)).toEqual({ left: { x: 0.2, y: 0.1 }, right: { x: 0.4, y: 0.3 } });
  });

  it("names a remote for every drone and draws it", () => {
    const drones: DroneKind[] = ["MAVIC_AIR_2", "MINI_2", "AIR_2S", "MINI_SE", "MAVIC_2_PRO", "MAVIC_2_ZOOM", "PHANTOM_4_PRO_V2"];
    const s = sticksAt(timeline([]), 0);
    for (const d of drones) {
      const ctrl = controllerFor(d);
      expect(ctrl.name.length).toBeGreaterThan(3);
      const svg = controllerSvg(ctrl, s, 2);
      expect(svg.startsWith("<svg")).toBe(true);
      expect(svg).toContain(`${ctrl.name} · Mode 2`);
      expect(svg).not.toMatch(/DJI|logo/i);
    }
    expect(controllerFor("MAVIC_AIR_2").style).toBe("rcn1");
    expect(controllerFor("PHANTOM_4_PRO_V2").style).toBe("p4");
  });

  it("draws an arrow for every small push, the same ones the words name, and none when centred", () => {
    const arrows = (to: ReturnType<typeof node>, mode: 1 | 2 | 3 = 2) => {
      const svg = controllerSvg(controllerFor("MAVIC_AIR_2"), sticksAt(timeline([move(0, 10, node(0, 0, 30, 0), to)]), 5), mode);
      return [...svg.matchAll(/class="push"[^>]*rotate\((\d+) (\d+)/g)].map((m) => `${m[2] === "98" ? "left" : "right"} ${{ 0: "up", 90: "right", 180: "down", 270: "left" }[m[1]]}`);
    };
    expect(arrows(node(0, 0, 31, 0))).toEqual(["left up"]);                  // 0.1 m/s climb: the knob moves half a pixel
    expect(arrows(node(0, 0, 29, 0))).toEqual(["left down"]);
    expect(arrows(node(1, -1, 30, 0))).toEqual(["right left", "right up"]);
    expect(arrows(node(1, 0, 30, 0), 1)).toEqual(["left up"]);               // mode 1: forward is on the left stick
    expect(arrows(node(0, 0, 30.3, 0))).toEqual([]);                         // 0.03 m/s: the words say centred too
    expect(arrows(node(100, 0, 30, 0))).toEqual([]);                         // 10 m/s: the knob itself is out at the rim
  });

  it("says what the sticks are doing in words", () => {
    const a = node(0, 0, 30, 0), b = node(30, 0, 40, 0);
    expect(stickWords(sticksAt(timeline([move(0, 10, a, b)]), 5))[0]).toBe("forward 3.0 m/s · up 1.0 m/s");
    expect(stickWords(sticksAt(timeline([spot(0, 5, a)]), 2))[0]).toMatch(/hovering/);
  });
});
