// Sets the flight's real link quality against the signal estimate, tunes the estimate's knobs to past flights, and marks
// stretches where the real link fell well below the estimate (possible interference). Everything here is arithmetic on
// what the phone recorded and what the estimate says; the estimate itself comes from the signal range model.
import type { LatLon } from "../types";
import { distanceM } from "../geo";
import type { FlightLog, FlightPoint } from "./log";
import { linkQuality, thin } from "./log";

export type Knobs = Record<string, number>;
export interface KnobInfo { name: string; label: string; unit: string; min: number; max: number }
/**
 * The estimate's link quality (0 to 100, DJI's scale) for the drone at [p] with the remote at [pilot]; null where it can't
 * say (for example no ground heights there).
 */
export type Estimator = (knobs: Knobs, pilot: LatLon, p: FlightPoint) => number | null;

export interface Sample { flight: string; p: FlightPoint; pilot: LatLon; measured: number; estimate: number | null }
export interface Fit { n: number; meanError: number; typicalError: number }
export interface Spot {
  flight: string;
  startMs: number; endMs: number;
  at: LatLon;
  /** How far the real link fell below the estimate: the worst and the average over the stretch, quality points. */
  worstDrop: number; meanDrop: number;
  distanceFromPilotM: number;
  /** What DJI itself reported in the stretch, when it did. */
  strongestInterferenceDbm: number | null;
  interferenceMhz: number | null;
  warnings: string[];
}
export interface Calibration {
  knobs: Knobs;
  before: Fit; after: Fit;
  /** Knobs that moved by more than 2% of their range, with old and new values. */
  moved: { name: string; label: string; unit: string; from: number; to: number }[];
  /** Samples left out of the tuning because they sat in a possible interference stretch. */
  leftOut: number;
}

/**
 * DJI shows link quality as 0 to 100, the signal model gives spare signal in dB. The link is taken as lost at 0 dB (the
 * model's own edge) and full from [fullDb] up, straight between. A rule of thumb: tuning fits [fullDb] to real flights.
 */
export const DEFAULT_FULL_DB = 15;
export function qualityFromMargin(marginDb: number, fullDb = DEFAULT_FULL_DB): number {
  return Math.min(100, Math.max(0, (100 * marginDb) / Math.max(1, fullDb)));
}

/** A stretch counts as possible interference when the real link stays this far below the estimate ... */
export const DROP_POINTS = 20;
/** ... for at least this long. */
export const MIN_STRETCH_MS = 3000;
/** Above this share of the samples in possible interference stretches, none are left out of tuning. */
export const MAX_LEFT_OUT = 0.3;
/** Fewer samples than this are too few to tune on. */
export const MIN_SAMPLES = 30;

/** One sample a second from each flight that has link quality, with the estimate beside it. */
export function samples(flights: FlightLog[], est: Estimator, knobs: Knobs, stepMs = 1000): Sample[] {
  const out: Sample[] = [];
  for (const f of flights) for (const p of thin(f.points, stepMs)) {
    const q = linkQuality(p);
    if (q == null) continue;
    const pilot = p.pilot ?? f.pilot;
    out.push({ flight: f.name, p, pilot, measured: q, estimate: clampQ(est(knobs, pilot, p)) });
  }
  return out;
}

/** Real minus estimate. DJI's scale tops out at 100, so a full-strength reading where the estimate is also full says nothing. */
export function residual(measured: number, estimate: number): number {
  if (measured >= 99 && estimate >= 99) return 0;
  return measured - estimate;
}

export function fit(ss: Sample[]): Fit {
  const r = ss.filter((s) => s.estimate != null).map((s) => residual(s.measured, s.estimate!));
  if (!r.length) return { n: 0, meanError: NaN, typicalError: NaN };
  const mean = r.reduce((a, b) => a + b, 0) / r.length;
  return { n: r.length, meanError: mean, typicalError: Math.sqrt(r.reduce((a, b) => a + b * b, 0) / r.length) };
}

/**
 * Stretches where the real link stayed [DROP_POINTS] or more below the estimate for [MIN_STRETCH_MS] or longer. A gap in
 * the samples of more than 5 s ends a stretch. These are leads to look into, not proof: a wrong ground model or a body
 * blocking the remote looks the same.
 */
export function interferenceSpots(ss: Sample[], drop = DROP_POINTS, minMs = MIN_STRETCH_MS): Spot[] {
  const spots: Spot[] = [];
  let run: Sample[] = [];
  const close = () => {
    if (run.length && run[run.length - 1].p.t - run[0].p.t >= minMs) spots.push(spotOf(run));
    run = [];
  };
  for (const s of ss) {
    const low = s.estimate != null && residual(s.measured, s.estimate) <= -drop;
    const last = run[run.length - 1];
    if (last && (s.flight !== last.flight || s.p.t - last.p.t > 5000)) close();
    if (low) run.push(s); else close();
  }
  close();
  return spots.sort((a, b) => b.worstDrop - a.worstDrop);
}

function spotOf(run: Sample[]): Spot {
  const drops = run.map((s) => -residual(s.measured, s.estimate!));
  const worst = run[drops.indexOf(Math.max(...drops))];
  const ints = run.filter((s) => s.p.interferenceDbm != null);
  const top = ints.length ? ints.reduce((a, b) => (b.p.interferenceDbm! > a.p.interferenceDbm! ? b : a)) : null;
  const at = { lat: worst.p.lat, lon: worst.p.lon };
  return {
    flight: run[0].flight, startMs: run[0].p.t, endMs: run[run.length - 1].p.t, at,
    worstDrop: Math.max(...drops), meanDrop: drops.reduce((a, b) => a + b, 0) / drops.length,
    distanceFromPilotM: distanceM(worst.pilot, at),
    strongestInterferenceDbm: top?.p.interferenceDbm ?? null, interferenceMhz: top?.p.interferenceMhz ?? null,
    warnings: [...new Set(run.flatMap((s) => s.p.warnings))],
  };
}

/**
 * Tunes [tune] (a few of the estimate's knobs) so the estimate matches past flights: least squares with a soft limit on
 * big errors, a pull back toward the starting values so one odd flight can't run away with them, and each knob kept inside
 * its range. Two passes: a first fit on everything (so a model that's off everywhere isn't taken for interference), then
 * the possible interference stretches under that fit are left out and it is fitted again, so they aren't tuned away.
 */
export function calibrate(flights: FlightLog[], est: Estimator, start: Knobs, tune: KnobInfo[], stepMs = 1000): Calibration {
  const all = samples(flights, est, start, stepMs).filter((s) => s.estimate != null);
  const before = fit(all);
  if (all.length < MIN_SAMPLES || !tune.length) return { knobs: { ...start }, before, after: before, moved: [], leftOut: 0 };
  const first = fitKnobs(all, est, start, start, tune);
  const spots = interferenceSpots(rescore(all, est, first));
  const inSpot = (s: Sample) => spots.some((x) => x.flight === s.flight && s.p.t >= x.startMs && s.p.t <= x.endMs);
  // when most of the flight sits far below, the model is off there rather than the radio being jammed: keep it all
  const kept = all.filter((s) => !inSpot(s)), use = kept.length >= all.length * (1 - MAX_LEFT_OUT) ? kept : all;
  const knobs = use.length >= MIN_SAMPLES ? fitKnobs(use, est, first, start, tune) : first;
  const after = fit(rescore(use, est, knobs));
  const moved = tune.filter((t) => Math.abs(knobs[t.name] - (start[t.name] ?? t.min)) > 0.02 * (t.max - t.min))
    .map((t) => ({ name: t.name, label: t.label, unit: t.unit, from: start[t.name], to: knobs[t.name] }));
  return { knobs, before: fit(use), after, moved, leftOut: all.length - use.length };
}

function rescore(ss: Sample[], est: Estimator, k: Knobs): Sample[] {
  return ss.map((s) => ({ ...s, estimate: clampQ(est(k, s.pilot, s.p)) }));
}

/** Nelder-Mead from [from], pulled toward [home] (the user's starting values). */
function fitKnobs(use: Sample[], est: Estimator, from: Knobs, home: Knobs, tune: KnobInfo[]): Knobs {
  const toKnobs = (u: number[]) => { const k = { ...home }; tune.forEach((t, i) => { k[t.name] = t.min + clamp01(u[i]) * (t.max - t.min); }); return k; };
  const unit = (k: Knobs) => tune.map((t) => clamp01(((k[t.name] ?? t.min) - t.min) / (t.max - t.min)));
  const u0 = unit(home);
  const cost = (u: number[]) => {
    const k = toKnobs(u);
    let c = 0, n = 0;
    for (const s of use) {
      const e = clampQ(est(k, s.pilot, s.p));
      if (e == null) continue;
      c += huber(residual(s.measured, e), 10); n++;
    }
    if (!n) return Infinity;
    // pull toward the start: moving one knob across its whole range costs as much as a 5-point error everywhere
    return c / n + 25 * u.reduce((a, x, i) => a + (clamp01(x) - u0[i]) ** 2, 0);
  };
  return toKnobs(nelderMead(cost, unit(from), 0.15, 200 * tune.length));
}

/** The file the signal range tab loads its starting values from. */
export interface TunedKnobsFile { kind: "signal-knobs"; version: 1; knobs: Knobs; fromFlights: string[]; savedAt: string; before: Fit; after: Fit }

export function tunedKnobsFile(c: Calibration, flights: FlightLog[], now = new Date()): TunedKnobsFile {
  return { kind: "signal-knobs", version: 1, knobs: c.knobs, fromFlights: flights.map((f) => f.name), savedAt: now.toISOString(), before: c.before, after: c.after };
}

export function readTunedKnobs(text: string): Knobs {
  const j = JSON.parse(text) as Partial<TunedKnobsFile>;
  if (j.kind !== "signal-knobs" || j.version !== 1 || !j.knobs || typeof j.knobs !== "object") throw new Error("Not a tuned signal settings file.");
  const out: Knobs = {};
  for (const [k, v] of Object.entries(j.knobs)) if (typeof v === "number" && Number.isFinite(v)) out[k] = v;
  return out;
}

const clamp01 = (x: number) => Math.min(1, Math.max(0, x));
const clampQ = (q: number | null) => (q == null || !Number.isFinite(q) ? null : Math.min(100, Math.max(0, q)));
const huber = (r: number, d: number) => (Math.abs(r) <= d ? r * r : d * (2 * Math.abs(r) - d));

/** Plain Nelder-Mead minimiser; [cost] sees the raw vector (the caller clamps). */
export function nelderMead(cost: (x: number[]) => number, x0: number[], step: number, maxIter: number): number[] {
  const n = x0.length;
  let pts = [x0, ...x0.map((_, i) => x0.map((v, j) => (j === i ? v + (v + step <= 1 ? step : -step) : v)))].map((x) => ({ x, f: cost(x) }));
  for (let it = 0; it < maxIter; it++) {
    pts.sort((a, b) => a.f - b.f);
    if (Math.abs(pts[n].f - pts[0].f) < 1e-6) break;
    const c = x0.map((_, j) => pts.slice(0, n).reduce((a, p) => a + p.x[j], 0) / n);
    const at = (t: number) => c.map((v, j) => v + t * (pts[n].x[j] - v));
    const r = at(-1), fr = cost(r);
    if (fr < pts[0].f) { const e = at(-2), fe = cost(e); pts[n] = fe < fr ? { x: e, f: fe } : { x: r, f: fr }; }
    else if (fr < pts[n - 1].f) pts[n] = { x: r, f: fr };
    else {
      const k = at(fr < pts[n].f ? -0.5 : 0.5), fk = cost(k);
      if (fk < Math.min(fr, pts[n].f)) pts[n] = { x: k, f: fk };
      else pts = pts.map((p, i) => (i === 0 ? p : (() => { const x = p.x.map((v, j) => pts[0].x[j] + 0.5 * (v - pts[0].x[j])); return { x, f: cost(x) }; })()));
    }
  }
  pts.sort((a, b) => a.f - b.f);
  return pts[0].x.map(clamp01);
}
