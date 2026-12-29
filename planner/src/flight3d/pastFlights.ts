// Past flights against the signal estimate, for the studio's Signal range tab: the estimator the flight import's
// calibration (src/core/flights/calibrate.ts) tunes, built on the studio's height grid and interference sources, and the
// model file a calibration saves (signal.ts's format plus the dB-to-bars knob). Pure, so tests can run it.
import type { LatLon } from "../core/types";
import { DEFAULT_FULL_DB, qualityFromMargin, type Calibration, type Estimator, type KnobInfo, type Knobs } from "../core/flights/calibrate";
import type { FlightLog, FlightPoint } from "../core/flights/log";
import { estimate, pilotNoiseOf, type Band, type SignalModel, type Sources } from "./signal";
import { groundAt, type SightGrid } from "./sight";

/** What a calibration may tune. Fit the offset first; the others only move as far as the flights show. */
export const TUNE: KnobInfo[] = [
  { name: "offsetDb", label: "Signal offset", unit: "dB", min: -25, max: 25 },
  { name: "foliageScale", label: "Loss through trees", unit: "×", min: 0.25, max: 3 },
  { name: "fullDb", label: "Spare signal that shows as full bars", unit: "dB", min: 5, max: 35 },
];

/** The model's knobs as the calibration sees them: offset is added to both bands' own offsets. */
export function knobsOf(m: SignalModel, fullDb = DEFAULT_FULL_DB): Knobs {
  return { offsetDb: 0, foliageScale: m.foliageScale, fullDb };
}

export function modelWith(m: SignalModel, k: Knobs): SignalModel {
  return { ...m, foliageScale: k.foliageScale, offsetDb: { "2.4": m.offsetDb["2.4"] + k.offsetDb, "5.8": m.offsetDb["5.8"] + k.offsetDb } };
}

/**
 * The estimate's link quality (DJI's 0 to 100) for a flight point, from the better band (both drones switch bands by
 * themselves). Null outside the height grid or where the ground under the pilot or drone isn't known. Heights in the
 * track are above take-off, taken as the home ground. Margins are kept per tree-loss value, so tuning the offset and the
 * bars knob doesn't redo the radio path.
 */
export function estimator(m: SignalModel, g: SightGrid, src: Sources, toLocal: (p: LatLon) => { x: number; y: number }): Estimator {
  const raw = new Map<string, WeakMap<FlightPoint, number | null>>();
  const noise = new Map<string, Record<Band, number>>();
  return (k, pilotLL, p) => {
    const key = k.foliageScale.toFixed(2);
    let byPoint = raw.get(key);
    if (!byPoint) raw.set(key, (byPoint = new WeakMap()));
    let margin = byPoint.get(p);
    if (margin === undefined) {
      margin = null;
      const q = toLocal(p), at = toLocal(pilotLL), pg = groundAt(g, at.x, at.y), dg = groundAt(g, q.x, q.y);
      if (pg != null && dg != null && p.heightM != null) {
        const mm = { ...m, foliageScale: k.foliageScale };
        const pilot = { ...at, h: pg + m.controllerM };
        const nk = `${at.x.toFixed(0)},${at.y.toFixed(0)}`;
        let pn = noise.get(nk);
        if (!pn) noise.set(nk, (pn = pilotNoiseOf(mm, src, pilot)));
        margin = estimate(mm, g, src, pilot, { x: q.x, y: q.y, h: Math.max(p.heightM, dg + 1) }, pn).marginDb;
      }
      byPoint.set(p, margin);
    }
    return margin == null ? null : qualityFromMargin(margin + k.offsetDb, k.fullDb);
  };
}

/** The model file a calibration saves: the studio's Open calibration reads it; qualityFullDb is the import's own. */
export function calibrationFile(m: SignalModel, c: Calibration, flights: FlightLog[], now = new Date()) {
  return {
    ...modelWith(m, c.knobs),
    qualityFullDb: Math.round(c.knobs.fullDb * 10) / 10,
    calibratedFrom: { made: now.toISOString(), flights: flights.map((f) => f.name), points: c.after.n, typicalErrorBefore: round1(c.before.typicalError), typicalErrorAfter: round1(c.after.typicalError) },
  };
}

/** The bars knob from a model file, when a calibration saved one. */
export function fullDbOf(text: string): number {
  const v = (JSON.parse(text) as { qualityFullDb?: unknown }).qualityFullDb;
  return typeof v === "number" && Number.isFinite(v) && v >= 1 ? v : DEFAULT_FULL_DB;
}

const round1 = (v: number) => Math.round(v * 10) / 10;
