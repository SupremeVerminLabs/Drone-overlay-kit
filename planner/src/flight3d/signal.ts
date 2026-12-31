// Radio link estimate for the 3D studio: how much spare signal the drone's link (DJI OcuSync, O3 or Enhanced Wi-Fi,
// 2.4 and 5.8 GHz) should have at a point, and what eats into it. Pure (no three.js), so tests can run it.
// Local metres as in sight.ts: x east, y north, heights above home. Docs: planner/docs/SIGNAL_MODEL.md.
//
// Model, per band, in dB:
//   margin = 20·log10(DJI range / distance)   free space, scaled so DJI's published range is 0 dB
//          − diffraction                      Deygout three-edge knife-edge over ground, buildings and towers (ITU-R P.526)
//          − foliage                          the smaller of going over the crowns and going through them (Weissberger)
//          − noise rise                       interference at the busier end (wifi from building count, radio towers, power lines)
//          + offsetDb                         the calibration's correction
// It is an estimate: the knobs below are rules of thumb until flights calibrate them.
import type { SightGrid, P } from "./sight";
import type { Structure } from "./structures";
import type { DroneKind } from "../core/types";

export type Band = "2.4" | "5.8";
export const BANDS: Band[] = ["2.4", "5.8"];
export type Region = "FCC" | "CE";

/** Every knob of the estimate, in one place. Saved and loaded as JSON (format "dronesurvey-signal-model"). */
export interface SignalModel {
  format: "dronesurvey-signal-model";
  version: 1;
  region: Region;
  /** DJI's one-way range, unobstructed and free of interference, by region (the drone's spec sheet, DRONE_RANGE_M), metres. */
  rangeM: Record<Region, number>;
  /** Frequency the losses are worked out at, GHz. */
  freqGHz: Record<Band, number>;
  /** Added to every margin; the first thing a calibration fits (+ means the link did better than estimated). */
  offsetDb: Record<Band, number>;
  /** Below this margin the link counts as "may drop", dB. */
  spareDb: number;
  /** Controller held this high above the ground, metres. */
  controllerM: number;
  /** Effective earth radius factor for the bulge (4/3 is the usual radio value). */
  earthK: number;
  /** Multiplies the Weissberger foliage loss. */
  foliageScale: number;
  /** Each building within wifiRadiusM of a receiver adds this much noise, as a share of the receiver's own noise. */
  wifiPerBuilding: Record<Band, number>;
  wifiRadiusM: number;
  /** A radio or cell tower this far from a receiver doubles its noise (+3 dB); nearer adds more (inverse square). */
  towerRefM: Record<Band, number>;
  /** The same for a power line or its towers. */
  lineRefM: Record<Band, number>;
  /** Interference producers further than this from the path aren't listed, metres. */
  listWithinM: number;
}

export const DEFAULT_MODEL: SignalModel = {
  format: "dronesurvey-signal-model",
  version: 1,
  region: "FCC",
  rangeM: { FCC: 10000, CE: 6000 },
  freqGHz: { "2.4": 2.44, "5.8": 5.79 },
  offsetDb: { "2.4": 0, "5.8": 0 },
  spareDb: 10,
  controllerM: 1.2,
  earthK: 4 / 3,
  foliageScale: 1,
  wifiPerBuilding: { "2.4": 0.05, "5.8": 0.01 },
  wifiRadiusM: 250,
  towerRefM: { "2.4": 150, "5.8": 50 },
  lineRefM: { "2.4": 15, "5.8": 5 },
  listWithinM: 300,
};

/** DJI's published range per drone and region, metres (Mini SE's is its Enhanced Wi-Fi link). */
export const DRONE_RANGE_M: Record<DroneKind, Record<Region, number>> = {
  MAVIC_AIR_2: { FCC: 10000, CE: 6000 },
  MINI_2: { FCC: 10000, CE: 6000 },
  AIR_2S: { FCC: 12000, CE: 8000 },
  MINI_SE: { FCC: 4000, CE: 2000 },
  MAVIC_2_PRO: { FCC: 8000, CE: 5000 },
  MAVIC_2_ZOOM: { FCC: 8000, CE: 5000 },
  PHANTOM_4_PRO_V2: { FCC: 8000, CE: 5000 },
};

/** The built-in model for a drone: DEFAULT_MODEL with that drone's published range. */
export function modelFor(drone: DroneKind): SignalModel {
  return { ...DEFAULT_MODEL, rangeM: { ...(DRONE_RANGE_M[drone] ?? DEFAULT_MODEL.rangeM) } };
}

/** A model from JSON: missing knobs take base's values (the defaults); a wrong format or a non-number knob throws. */
export function parseModel(text: string, base: SignalModel = DEFAULT_MODEL): SignalModel {
  const j = JSON.parse(text);
  if (!j || j.format !== "dronesurvey-signal-model") throw new Error("Not a signal model file.");
  if (j.version !== 1) throw new Error(`Signal model version ${j.version} isn't known to this planner.`);
  const m = structuredClone(base);
  if (j.region !== undefined) {
    if (j.region !== "FCC" && j.region !== "CE") throw new Error("region must be FCC or CE.");
    m.region = j.region;
  }
  const num = (v: unknown, name: string, min = -Infinity) => {
    if (typeof v !== "number" || !Number.isFinite(v) || v < min) throw new Error(`${name} must be a number${min > -Infinity ? ` of at least ${min}` : ""}.`);
    return v;
  };
  for (const k of ["spareDb", "controllerM", "earthK", "foliageScale", "wifiRadiusM", "listWithinM"] as const)
    if (j[k] !== undefined) m[k] = num(j[k], k, k === "spareDb" ? -Infinity : 0);
  for (const k of ["freqGHz", "offsetDb", "wifiPerBuilding", "towerRefM", "lineRefM"] as const)
    for (const b of BANDS) if (j[k]?.[b] !== undefined) m[k][b] = num(j[k][b], `${k}.${b}`, k === "offsetDb" ? -Infinity : 0);
  for (const r of ["FCC", "CE"] as const) if (j.rangeM?.[r] !== undefined) m.rangeM[r] = num(j.rangeM[r], `rangeM.${r}`, 1);
  if (m.freqGHz["2.4"] <= 0 || m.freqGHz["5.8"] <= 0) throw new Error("freqGHz must be above 0.");
  return m;
}

/** ITU-R P.526 single knife-edge loss for Fresnel parameter v, dB (0 below v = −0.78). */
export function knifeEdgeDb(v: number): number {
  return v > -0.78 ? 6.9 + 20 * Math.log10(Math.sqrt((v - 0.1) ** 2 + 1) + v - 0.1) : 0;
}

/** Weissberger loss through `depthM` of foliage at `fGHz`, dB (its fit stops at 400 m, so deeper counts as 400). */
export function foliageDb(fGHz: number, depthM: number): number {
  if (depthM <= 0) return 0;
  return depthM <= 14 ? 0.45 * fGHz ** 0.284 * depthM : 1.33 * fGHz ** 0.284 * Math.min(depthM, 400) ** 0.588;
}

export type Cause = "distance" | "hill" | "building" | "tower" | "tree" | "interference";
export type Quality = "good" | "weak" | "lost";

export interface BandEstimate {
  /** Free space against DJI's range: 0 at the published range, more when closer. */
  freeDb: number;
  diffractionDb: number;
  foliageDb: number;
  noiseDb: number;
  marginDb: number;
  /** What takes most from the margin. */
  cause: Cause;
}
export interface Estimate {
  /** Straight-line distance from the controller, metres. */
  distM: number;
  bands: Record<Band, BandEstimate>;
  /** The better band (OcuSync 2.0 switches between them by itself). */
  best: Band;
  marginDb: number;
  quality: Quality;
}

/** Interference producers in the area, local metres: building middles (wifi stand-in), radio towers, power lines. */
export interface Sources {
  buildings: Array<{ x: number; y: number }>;
  towers: Array<{ x: number; y: number; name: string }>;
  lines: Array<{ pts: Array<{ x: number; y: number }>; name: string }>;
}

const RADIO = /cell|radio|communication|antenna|mast/i;
/** Which drawn structures may make radio noise near the drone. */
export function sourcesFrom(structures: Structure[]): Sources {
  const s: Sources = { buildings: [], towers: [], lines: [] };
  for (const st of structures) {
    if (st.kind === "building" && st.shape === "polygon" && st.pts.length) {
      const n = st.pts.length;
      s.buildings.push({ x: st.pts.reduce((a, p) => a + p.x, 0) / n, y: st.pts.reduce((a, p) => a + p.y, 0) / n });
    } else if (st.kind === "powerline" || (st.kind === "tower" && /power/i.test(st.name)))
      s.lines.push({ pts: st.pts, name: st.name });
    else if (st.kind === "tower" && RADIO.test(st.name)) for (const p of st.pts) s.towers.push({ x: p.x, y: p.y, name: st.name });
  }
  return s;
}

function toPolyline(p: { x: number; y: number }, pts: Array<{ x: number; y: number }>): number {
  if (pts.length === 1) return Math.hypot(p.x - pts[0].x, p.y - pts[0].y);
  let best = Infinity;
  for (let i = 1; i < pts.length; i++) {
    const a = pts[i - 1], b = pts[i], dx = b.x - a.x, dy = b.y - a.y, l2 = dx * dx + dy * dy;
    const u = l2 ? Math.max(0, Math.min(1, ((p.x - a.x) * dx + (p.y - a.y) * dy) / l2)) : 0;
    best = Math.min(best, Math.hypot(p.x - a.x - u * dx, p.y - a.y - u * dy));
  }
  return best;
}

/** Noise rise at a receiver here, dB, and how many buildings stood in for wifi. */
export function noiseAt(m: SignalModel, band: Band, s: Sources, x: number, y: number): { db: number; buildings: number } {
  let buildings = 0;
  const r2 = m.wifiRadiusM ** 2;
  for (const b of s.buildings) if ((b.x - x) ** 2 + (b.y - y) ** 2 <= r2) buildings++;
  let n = buildings * m.wifiPerBuilding[band];
  for (const t of s.towers) n += (m.towerRefM[band] / Math.max(1, Math.hypot(t.x - x, t.y - y))) ** 2;
  for (const l of s.lines) n += (m.lineRefM[band] / Math.max(1, toPolyline({ x, y }, l.pts))) ** 2;
  return { db: 10 * Math.log10(1 + n), buildings };
}

interface Profile {
  /** Distance from the controller of each sample, metres. */
  d: Float64Array;
  /** Height of ground, buildings and towers (earth bulge added); -Infinity where unknown. */
  solid: Float64Array;
  /** Solid with tree crowns on top. */
  canopy: Float64Array;
  /** What sets `solid` (index into sight.ts KINDS: hill, tree, building, tower). */
  kind: Uint8Array;
  /** Metres of the straight line inside tree crowns. */
  inCrownM: number;
  n: number;
}

const KIND_CAUSE: Cause[] = ["hill", "tree", "building", "tower"];

function profile(g: SightGrid, m: SignalModel, a: P, b: P): Profile {
  const len = Math.hypot(b.x - a.x, b.y - a.y), D = Math.hypot(len, b.h - a.h);
  const n = Math.max(0, Math.ceil(len / g.step) - 1);
  const d = new Float64Array(n), solid = new Float64Array(n), canopy = new Float64Array(n), kind = new Uint8Array(n);
  const R = 6371000 * m.earthK, stepM = len / (n + 1);
  let inCrownM = 0;
  for (let k = 0; k < n; k++) {
    const u = (k + 1) / (n + 1), dd = u * D;
    d[k] = dd;
    const c = Math.round((a.x + (b.x - a.x) * u - g.x0) / g.step), r = Math.round((a.y + (b.y - a.y) * u - g.y0) / g.step);
    // Skip the first 3 m (the pilot steps out from under a branch) and the last 1 m, as line of sight does.
    const i = c < 0 || r < 0 || c >= g.cols || r >= g.rows || u * len < 3 || (1 - u) * len < 1 ? -1 : r * g.cols + c;
    if (i < 0 || Number.isNaN(g.ground[i])) {
      solid[k] = canopy[k] = -Infinity;
      continue;
    }
    const bulge = (dd * (D - dd)) / (2 * R), tree = g.kind[i] === 1;
    solid[k] = (tree ? g.ground[i] : g.top[i]) + bulge;
    canopy[k] = g.top[i] + bulge;
    kind[k] = tree ? 0 : g.kind[i];
    const lineH = a.h + (b.h - a.h) * u;
    if (tree && lineH < g.top[i] && lineH > g.ground[i]) inCrownM += stepM;
  }
  return { d, solid, canopy, kind, inCrownM, n };
}

/** Deygout: the worst edge, then the worst edge on each side of it (three edges at most). Loss in dB and the main edge. */
function deygout(h: Float64Array, d: Float64Array, lo: number, hi: number, da: number, ha: number, db: number, hb: number, lambda: number, deep: boolean): { db: number; at: number } {
  let best = -Infinity, at = -1;
  for (let k = lo; k < hi; k++) {
    if (h[k] === -Infinity) continue;
    const d1 = d[k] - da, d2 = db - d[k];
    if (d1 <= 0 || d2 <= 0) continue;
    const v = (h[k] - (ha + ((hb - ha) * d1) / (db - da))) * Math.sqrt((2 * (db - da)) / (lambda * d1 * d2));
    if (v > best) { best = v; at = k; }
  }
  if (at < 0 || best <= -0.78) return { db: 0, at: -1 };
  let loss = knifeEdgeDb(best);
  if (deep) loss += deygout(h, d, lo, at, da, ha, d[at], h[at], lambda, false).db + deygout(h, d, at + 1, hi, d[at], h[at], db, hb, lambda, false).db;
  return { db: loss, at };
}

/**
 * The link from the controller at `pilot` (its height already includes controllerM) to the drone at `p`.
 * `pilotNoise` is the noise rise at the controller per band (it changes nowhere else, so worked out once).
 */
export function estimate(m: SignalModel, g: SightGrid, s: Sources, pilot: P, p: P, pilotNoise: Record<Band, number>): Estimate {
  const distM = Math.max(1, Math.hypot(p.x - pilot.x, p.y - pilot.y, p.h - pilot.h));
  const prof = profile(g, m, pilot, p);
  const bands = {} as Record<Band, BandEstimate>;
  for (const band of BANDS) {
    const f = m.freqGHz[band], lambda = 0.299792458 / f;
    const freeDb = 20 * Math.log10(m.rangeM[m.region] / distM);
    const over = deygout(prof.canopy, prof.d, 0, prof.n, 0, pilot.h, distM, p.h, lambda, true);
    const under = deygout(prof.solid, prof.d, 0, prof.n, 0, pilot.h, distM, p.h, lambda, true);
    const through = foliageDb(f, prof.inCrownM) * m.foliageScale;
    // Over the crowns or through them, whichever loses less (ITU-R P.833 takes the same minimum).
    const viaOver = over.db <= under.db + through;
    const diffractionDb = viaOver ? over.db : under.db, fol = viaOver ? 0 : through;
    const noiseDb = Math.max(noiseAt(m, band, s, p.x, p.y).db, pilotNoise[band]);
    const marginDb = freeDb - diffractionDb - fol - noiseDb + m.offsetDb[band];
    const edge = viaOver ? over.at : under.at;
    const edgeCause: Cause = edge < 0 ? "hill" : viaOver && prof.canopy[edge] > prof.solid[edge] + 0.01 ? "tree" : KIND_CAUSE[prof.kind[edge]];
    const losses: Array<[Cause, number]> = [[edgeCause, diffractionDb], ["tree", fol], ["interference", noiseDb]];
    const top = losses.sort((a, b) => b[1] - a[1])[0];
    bands[band] = { freeDb, diffractionDb, foliageDb: fol, noiseDb, marginDb, cause: top[1] >= 3 ? top[0] : "distance" };
  }
  const best: Band = bands["5.8"].marginDb > bands["2.4"].marginDb ? "5.8" : "2.4";
  const marginDb = bands[best].marginDb;
  return { distM, bands, best, marginDb, quality: qualityOf(m, marginDb) };
}

/** One band's margin, or the better band's. */
export function marginOf(e: Estimate, band?: Band): number {
  return band ? e.bands[band].marginDb : e.marginDb;
}

export function qualityOf(m: SignalModel, marginDb: number): Quality {
  return marginDb >= m.spareDb ? "good" : marginDb >= 0 ? "weak" : "lost";
}

export function pilotNoiseOf(m: SignalModel, s: Sources, pilot: { x: number; y: number }): Record<Band, number> {
  return { "2.4": noiseAt(m, "2.4", s, pilot.x, pilot.y).db, "5.8": noiseAt(m, "5.8", s, pilot.x, pilot.y).db };
}

export interface Sheet {
  x0: number;
  y0: number;
  step: number;
  cols: number;
  rows: number;
  /** Height the sheet is at, above home. */
  h: number;
  /** Best-band margin, dB; NaN where the height is below the ground or the ground is unknown. */
  margin: Float32Array;
}

/** Margins on a level sheet `h` above home over a box: "flying here keeps the link". No band: the better of the two. */
export function sheet(m: SignalModel, g: SightGrid, s: Sources, pilot: P, h: number, box: { x0: number; y0: number; x1: number; y1: number }, cells: number, band?: Band): Sheet {
  const step = Math.max(g.step, (box.x1 - box.x0) / cells),
    cols = Math.max(2, Math.floor((box.x1 - box.x0) / step) + 1),
    rows = Math.max(2, Math.floor((box.y1 - box.y0) / step) + 1),
    margin = new Float32Array(cols * rows),
    noise = pilotNoiseOf(m, s, pilot);
  for (let r = 0; r < rows; r++)
    for (let c = 0; c < cols; c++) {
      const x = box.x0 + c * step, y = box.y0 + r * step;
      const gc = Math.round((x - g.x0) / g.step), gr = Math.round((y - g.y0) / g.step);
      const gi = gc < 0 || gr < 0 || gc >= g.cols || gr >= g.rows ? -1 : gr * g.cols + gc;
      margin[r * cols + c] = gi < 0 || !(g.top[gi] < h) ? NaN : marginOf(estimate(m, g, s, pilot, { x, y, h }, noise), band);
    }
  return { x0: box.x0, y0: box.y0, step, cols, rows, h, margin };
}

export interface Producer {
  kind: "radio" | "power" | "wifi";
  name: string;
  x: number;
  y: number;
  /** Nearest the path comes, metres, and how far along the path that is. */
  nearestM: number;
  atM: number;
}

/**
 * Interference producers near the path: radio and cell towers, power lines, and busy stretches where many buildings
 * (a stand-in for wifi) add at least 3 dB of noise at 2.4 GHz. Nearest first.
 */
export function producersNear(m: SignalModel, s: Sources, pts: Array<P & { d: number }>): Producer[] {
  const out: Producer[] = [];
  const nearest = (dist: (p: P) => number) => {
    let best = { m: Infinity, p: pts[0] };
    for (const p of pts) {
      const v = dist(p);
      if (v < best.m) best = { m: v, p };
    }
    return best;
  };
  if (!pts.length) return out;
  for (const t of s.towers) {
    const n = nearest((p) => Math.hypot(p.x - t.x, p.y - t.y));
    if (n.m <= m.listWithinM) out.push({ kind: "radio", name: t.name, x: t.x, y: t.y, nearestM: n.m, atM: n.p.d });
  }
  for (const l of s.lines) {
    const n = nearest((p) => toPolyline(p, l.pts));
    if (n.m <= m.listWithinM) out.push({ kind: "power", name: l.name, x: n.p.x, y: n.p.y, nearestM: n.m, atM: n.p.d });
  }
  // One entry per busy stretch, at its busiest point.
  let run: { p: P & { d: number }; count: number } | null = null;
  const close = () => {
    if (run) out.push({ kind: "wifi", name: `Busy area (${run.count} buildings within ${m.wifiRadiusM} m)`, x: run.p.x, y: run.p.y, nearestM: 0, atM: run.p.d });
    run = null;
  };
  for (const p of pts) {
    const n = noiseAt({ ...m, towerRefM: { "2.4": 0, "5.8": 0 }, lineRefM: { "2.4": 0, "5.8": 0 } }, "2.4", s, p.x, p.y);
    if (n.db < 3) { close(); continue; }
    if (!run || n.buildings > run.count) run = { p, count: n.buildings };
  }
  close();
  return out.sort((a, b) => a.nearestM - b.nearestM || a.atM - b.atM);
}

export interface EstimateFile {
  format: "dronesurvey-signal-estimate";
  version: 1;
  /** When it was worked out (ISO time). */
  made: string;
  drone: string;
  model: SignalModel;
  pilot: { lat: number; lon: number; heightAboveHomeM: number };
  points: Array<{ distAlongM: number; lat: number; lon: number; heightAboveHomeM: number; distM: number; best: Band; marginDb: number; bands: Record<Band, BandEstimate> }>;
}

/** The path estimate as JSON for comparing with real flights (format in planner/docs/SIGNAL_MODEL.md). */
export function estimateFile(
  m: SignalModel, drone: string, pilot: P, pilotLL: { lat: number; lon: number },
  rows: Array<{ p: P & { d: number }; e: Estimate }>, at: (x: number, y: number) => { lat: number; lon: number }, made = new Date(),
): EstimateFile {
  const r1 = (v: number) => Math.round(v * 10) / 10, r6 = (v: number) => Math.round(v * 1e6) / 1e6;
  return {
    format: "dronesurvey-signal-estimate",
    version: 1,
    made: made.toISOString(),
    drone,
    model: m,
    pilot: { lat: r6(pilotLL.lat), lon: r6(pilotLL.lon), heightAboveHomeM: r1(pilot.h) },
    points: rows.map(({ p, e }) => {
      const ll = at(p.x, p.y);
      const bands = Object.fromEntries(BANDS.map((b) => {
        const v = e.bands[b];
        return [b, { freeDb: r1(v.freeDb), diffractionDb: r1(v.diffractionDb), foliageDb: r1(v.foliageDb), noiseDb: r1(v.noiseDb), marginDb: r1(v.marginDb), cause: v.cause }];
      })) as Record<Band, BandEstimate>;
      return { distAlongM: r1(p.d), lat: r6(ll.lat), lon: r6(ll.lon), heightAboveHomeM: r1(p.h), distM: r1(e.distM), best: e.best, marginDb: r1(e.marginDb), bands };
    }),
  };
}
