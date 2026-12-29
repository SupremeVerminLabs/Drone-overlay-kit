import { describe, expect, it } from "vitest";
import { calibrate } from "../src/core/flights/calibrate";
import type { FlightLog, FlightPoint } from "../src/core/flights/log";
import { calibrationFile, estimator, fullDbOf, knobsOf, modelWith, TUNE } from "../src/flight3d/pastFlights";
import { DEFAULT_MODEL, parseModel, sourcesFrom } from "../src/flight3d/signal";
import { sightGrid } from "../src/flight3d/sight";
import { fromLocal, toLocal } from "../src/core/geo";

// Flat made-up ground round a made-up home; a hill 200 m east blocks part of the flight.
const home = { lat: 38.9, lon: -120.8 };
const hill = (x: number, y: number) => (Math.abs(x - 200) < 15 && Math.abs(y) < 300 ? 25 : 0);
const grid = sightGrid((x, y) => ({ ground: hill(x, y), top: null }), { x0: -50, y0: -400, x1: 1500, y1: 400 }, 4, [], []);
const src = sourcesFrom([]);
const loc = (p: { lat: number; lon: number }) => toLocal(home, p);

function flight(truthOffsetDb: number): FlightLog {
  const est = estimator(DEFAULT_MODEL, grid, src, loc);
  const points: FlightPoint[] = [];
  for (let s = 0; s <= 300; s++) {
    const ll = fromLocal(home, { x: s * 4.5, y: (s % 60) * 2 - 60 });
    const p: FlightPoint = { t: s * 1000, ...ll, heightM: 20, altMslM: null, up: null, down: null, videoMbps: null, interferenceDbm: null, interferenceMhz: null, noiseFloorDbm: null, warnings: [], pilot: null };
    const q = est({ offsetDb: truthOffsetDb, foliageScale: 1, fullDb: 15 }, home, p);
    points.push({ ...p, up: q == null ? null : Math.round(q), down: q == null ? null : Math.round(q) });
  }
  return { name: "f", drone: "Mini 2", startMs: 0, endMs: 300_000, points, pilot: home, pilotFrom: "phone", band: null, channel: null, notes: [] };
}

describe("past flights against the signal estimate", () => {
  it("gives lower bars behind the hill than in the open at the same distance", () => {
    const est = estimator(DEFAULT_MODEL, grid, src, loc);
    const at = (x: number, y: number) => ({ t: 0, ...fromLocal(home, { x, y }), heightM: 8, altMslM: null, up: null, down: null, videoMbps: null, interferenceDbm: null, interferenceMhz: null, noiseFloorDbm: null, warnings: [], pilot: null });
    const k = knobsOf(DEFAULT_MODEL);
    const open = est(k, home, at(0, 360)), behind = est(k, home, at(360, 0));
    expect(open).not.toBeNull();
    expect(behind!).toBeLessThan(open!);
    expect(est(k, home, at(5000, 0))).toBeNull(); // outside the grid
  });

  it("tunes the offset back to the one the made-up flight had", () => {
    const f = flight(-18);
    const c = calibrate([f], estimator(DEFAULT_MODEL, grid, src, loc), knobsOf(DEFAULT_MODEL), TUNE.filter((t) => t.name === "offsetDb"));
    expect(c.knobs.offsetDb).toBeGreaterThan(-20);
    expect(c.knobs.offsetDb).toBeLessThan(-16);
    expect(c.after.typicalError).toBeLessThan(c.before.typicalError / 3);
  });

  it("writes a model file the studio's Open calibration reads, with the bars knob kept", () => {
    const f = flight(-10);
    const c = calibrate([f], estimator(DEFAULT_MODEL, grid, src, loc), knobsOf(DEFAULT_MODEL), TUNE);
    const text = JSON.stringify(calibrationFile(DEFAULT_MODEL, c, [f]));
    const m = parseModel(text);
    expect(m).toEqual(modelWith(DEFAULT_MODEL, c.knobs));
    expect(fullDbOf(text)).toBeCloseTo(c.knobs.fullDb, 1);
    expect(fullDbOf(JSON.stringify(DEFAULT_MODEL))).toBe(15);
  });
});
