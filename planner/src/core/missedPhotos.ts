// Missed photos: which planned photo spots of a mission have a photo FILE, and a repair mission for the ones that don't.
// It says nothing about whether a photo is sharp or aimed right. Pure, no DOM.
//
// Photos are followed in the order they were taken, each to the spot it most likely belongs to. Going on to the next spot is
// free; skipping spots, going back, taking a second photo at a spot and not belonging to the mission each cost something, so
// battery swaps, parts flown in any order and a resume from a later spot all work. A spot has a photo, or has none, only when
// every other reading of the same photos is clearly worse; otherwise the answer is "unsure".
import { bearingDeg, centroid, distanceM, toLocal } from "./geo";
import { defaultSettings } from "./missionFile";
import { newPointId } from "./batch";
import type { PhotoMeta } from "./models/photoMeta";
import type { LatLon, MissionSettings, PathPoint, Plan, PlanItem, RawWaypoint, RouteWaypoint, WaypointsItem } from "./types";

export interface PlannedPhoto extends LatLon {
  /** 0-based spot in the route, as the map numbers it. */
  index: number;
  item: number;
  /** As the shape planned it, before treetops and power lines move it: the repair works those out again. */
  aglM: number;
  speedMps: number;
  /** The way the drone faced there: set by the plan, or the way it was flying. */
  headingDeg: number;
  gimbalPitchDeg: number;
  hoverS: number;
  stop: boolean;
}

export interface TakenPhoto { name: string; lat: number | null; lon: number | null; takenAt: string | null }
export const takenPhoto = (name: string, m: PhotoMeta): TakenPhoto => ({ name, lat: m.lat, lon: m.lon, takenAt: m.takenAt });

export type SpotState = "photo" | "missing" | "unsure";
export interface MissedReport {
  /** One per planned photo, in the same order. */
  states: SpotState[];
  /** Different photos looked at (copies of one photo count once). */
  photos: number;
  /** Photos that belong to this route, of those with a position and a time. */
  fit: number;
  usable: number;
  noPosition: number;
  noTime: number;
  /** Half the photos are nearer to their spot than this, metres; null when none fit. */
  typicalOffM: number | null;
  /** Why there's no answer at all. */
  problem: string | null;
}

/** Several photos from one place, or rows above each other: a position can't tell these apart. */
const NOT_CHECKED: ReadonlySet<PlanItem["type"]> = new Set(["panorama", "facade", "inspection"]);
const hasPhoto = (w: RawWaypoint) => w.actions.some((a) => a.type === "photo");

/** The planned photos that can be checked, and how many can't. route is raw with spots added and heights set. */
export function plannedPhotos(plan: Plan, raw: RawWaypoint[], route: RouteWaypoint[]): { spots: PlannedPhoto[]; notChecked: number } {
  const planned = raw.filter(hasPhoto), spots: PlannedPhoto[] = [];
  let n = 0, notChecked = 0;
  route.forEach((w, i) => {
    if (!hasPhoto(w)) return;
    const asPlanned = planned[n++];
    if (NOT_CHECKED.has(plan.items[w.item]?.type)) { notChecked++; return; }
    const from = [...route.slice(Math.max(0, i - 3), i)].reverse().find((q) => distanceM(q, w) > 0.5);
    const to = route.slice(i + 1, i + 4).find((q) => distanceM(q, w) > 0.5);
    const hover = w.actions.find((a) => a.type === "hover");
    spots.push({
      index: i, lat: w.lat, lon: w.lon, item: w.item, aglM: asPlanned?.aglM ?? w.aglM, speedMps: w.speedMps,
      headingDeg: w.headingDeg ?? (from ? bearingDeg(from, w) : to ? bearingDeg(w, to) : 0),
      gimbalPitchDeg: w.gimbalPitchDeg, hoverS: hover?.type === "hover" ? hover.seconds : 0, stop: w.stop === true,
    });
  });
  return { spots, notChecked };
}

// Costs of each reading, in the units of a position error (distance squared over twice the usual error squared).
const SKIP = 3, AGAIN = 2, JUMP = 8, NOT_OURS = 12;
/** A reading this much worse than the best one is ruled out. */
const SURE = 6;
// Known limit: if every photo sits a whole spacing or more off the same way, the answer shifts with them and can't show it.
/** Photos typically further off than this share of the way to the next spot could belong to either, whatever their order says. */
const MAX_OFF_SHARE = 0.4;
/** GPS and the app's arrival distance: photos are never taken to sit closer to their spots than this, metres. */
const MIN_ERROR_M = 1.5;
/** A photo with no position says only when it was taken. */
const NO_POSITION_COST = 1;
/** shortcut: two tables of spots x photos in memory, about 160 MB at this size; compare flight by flight if missions outgrow it. */
const MAX_CELLS = 20_000_000;

interface Shot { x: number; y: number; placed: boolean; t: string }
interface Reading { can: Uint8Array; sure: Uint8Array; offs: number[]; fit: number }

/** can: a photo may belong to the spot. sure: one certainly does. */
function read(xs: number[], ys: number[], shots: Shot[], errM: number): Reading {
  const n = xs.length, m = shots.length, table = new Float32Array(n * m), before = new Float32Array(n * m);
  const cost = (s: Shot, i: number) => (s.placed ? ((s.x - xs[i]) ** 2 + (s.y - ys[i]) ** 2) / (2 * errM * errM) : NO_POSITION_COST);
  // Forward: table[j, i] = best cost of the photos up to j with photo j at spot i; at[i] = the same with i the last spot used
  // (before[j, i]: at, just before photo j); notYet = none of them belonging to the mission.
  let at = new Float64Array(n).fill(Infinity), notYet = 0;
  for (let j = 0; j < m; j++) {
    before.set(at, j * n);
    const next = new Float64Array(n), jump = Math.min(notYet, min(at) + JUMP);
    let on = Infinity;
    for (let i = 0; i < n; i++) {
      const c = cost(shots[j], i) + Math.min(jump, at[i] + AGAIN, on);
      table[j * n + i] = c;
      next[i] = Math.min(c, at[i] + NOT_OURS);
      on = Math.min(on + SKIP, at[i]);
    }
    at = next; notYet += NOT_OURS;
  }
  const best = Math.min(notYet, min(at));
  // Backward: rest[i] = best cost of the photos after j when i was the last spot used.
  const out: Reading = { can: new Uint8Array(n), sure: new Uint8Array(n), offs: [], fit: 0 };
  let rest = new Float64Array(n), restNotYet = 0;
  for (let j = m - 1; j >= 0; j--) {
    let first = -1, others = 0;
    for (let i = 0; i < n; i++) {
      if (table[j * n + i] + rest[i] - best > SURE) continue;
      out.can[i] = 1; others++;
      if (first < 0 || table[j * n + i] + rest[i] < table[j * n + first] + rest[first]) first = i;
    }
    // Leaving the photo out altogether has to be ruled out too.
    let without = j * NOT_OURS + restNotYet;
    for (let i = 0; i < n; i++) without = Math.min(without, before[j * n + i] + rest[i]);
    without += NOT_OURS - best;
    if (first >= 0 && shots[j].placed && without > 0) {
      out.fit++;
      out.offs.push(Math.hypot(shots[j].x - xs[first], shots[j].y - ys[first]));
      if (others === 1 && without > SURE) out.sure[first] = 1;
    }
    const v = new Float64Array(n);
    for (let i = 0; i < n; i++) v[i] = cost(shots[j], i) + rest[i];
    const prev = new Float64Array(n), jump = min(v) + JUMP;
    let on = Infinity;
    for (let i = n - 1; i >= 0; i--) {
      prev[i] = Math.min(rest[i] + NOT_OURS, v[i] + AGAIN, on, jump);
      on = Math.min(on + SKIP, v[i]);
    }
    restNotYet = Math.min(restNotYet + NOT_OURS, min(v));
    rest = prev;
  }
  return out;
}

const min = (a: Float64Array) => { let b = Infinity; for (const v of a) if (v < b) b = v; return b; };

/** Which planned photos have a photo file among these. */
export function missedReport(spots: PlannedPhoto[], taken: TakenPhoto[]): MissedReport {
  // A photo copied twice has the same time and place.
  const seen = new Set<string>();
  const photos = taken.filter((p) => {
    if (p.takenAt == null || p.lat == null) return true;
    const k = `${p.takenAt}|${p.lat}|${p.lon}`;
    return seen.has(k) ? false : !!seen.add(k);
  });
  const placed = photos.filter((p) => p.lat != null && p.lon != null);
  const timed = photos.filter((p) => p.takenAt != null);
  const usable = placed.filter((p) => p.takenAt != null).length;
  const out: MissedReport = {
    states: spots.map(() => "unsure"), photos: photos.length, fit: 0, usable,
    noPosition: photos.length - placed.length, noTime: photos.length - timed.length, typicalOffM: null, problem: null,
  };
  const no = (problem: string) => ({ ...out, problem });
  if (!spots.length) return no("The open mission has no photo spots that can be checked.");
  if (!usable) return no("None of these photos has both a position and a time, so they can't be matched to the mission.");
  if (spots.length * timed.length > MAX_CELLS) return no("That's too many photos to check at once. Check one flight at a time.");

  const mid = centroid(spots), at = spots.map((s) => toLocal(mid, s)), xs = at.map((p) => p.x), ys = at.map((p) => p.y);
  const shot = (p: TakenPhoto): Shot => { const q = p.lat != null && p.lon != null ? toLocal(mid, { lat: p.lat, lon: p.lon }) : null; return { x: q?.x ?? 0, y: q?.y ?? 0, placed: !!q, t: p.takenAt ?? "" }; };
  const byTime = (sign: 1 | -1) => timed.slice().sort((a, b) => a.takenAt!.localeCompare(b.takenAt!) || sign * a.name.localeCompare(b.name, "en", { numeric: true })).map(shot);
  // How far photos sit from their spots is taken from the photos themselves.
  const shots = byTime(1);
  let errM = 2, offM: number | null = null, r = read(xs, ys, shots, errM);
  for (let k = 0; k < 2 && r.offs.length; k++) {
    const offs = r.offs.slice().sort((a, b) => a - b);
    offM = offs[Math.floor(offs.length / 2)];
    errM = Math.max(MIN_ERROR_M, offM);
    r = read(xs, ys, shots, errM);
  }
  out.fit = r.fit; out.typicalOffM = offM;
  if (r.fit * 2 < usable) return no("Most of these photos weren't taken on this mission's route. Open the mission that was flown, and pick only its photos.");

  // Photo times are whole seconds. Where two share one, the answer has to hold whichever came first.
  const other = shots.some((s, i) => i > 0 && s.t === shots[i - 1].t) ? read(xs, ys, byTime(-1), errM) : r;
  // A photo with no time can't be put in order: it may belong to any spot near it, or to any at all with no position either.
  const loose = photos.filter((p) => p.takenAt == null).map(shot);
  const reach = errM * Math.sqrt(2 * NOT_OURS);
  out.states = spots.map((p, i) => {
    const next = Math.min(...[spots[i - 1], spots[i + 1]].map((q) => (q ? distanceM(p, q) : Infinity)).filter((d) => d > 0.5));
    if (offM == null || offM > MAX_OFF_SHARE * next) return "unsure";
    if (r.sure[i] && other.sure[i]) return "photo";
    if (r.can[i] || other.can[i] || loose.some((s) => !s.placed || Math.hypot(s.x - xs[i], s.y - ys[i]) <= reach)) return "unsure";
    return "missing";
  });
  return out;
}

/** Neighbouring spots in one state, as [first, last] positions in the list, for showing and ticking together. */
export function runsOf(spots: PlannedPhoto[], states: SpotState[], state: SpotState): Array<[number, number]> {
  const out: Array<[number, number]> = [];
  states.forEach((s, i) => {
    if (s !== state) return;
    const last = out[out.length - 1];
    if (last && last[1] === i - 1 && spots[i - 1].item === spots[i].item) last[1] = i; else out.push([i, i]);
  });
  return out;
}

/**
 * A new mission that flies only the chosen photos again (positions in spots), each run with the photo spot before and after
 * it. Everything the pilot accepted for the first route is left behind, because the legs between the runs are new: obstacle and
 * zone overrides, flying under a power line, lidar wires treated as measured and an assumed height where there's no data.
 */
export function repairPlan(plan: Plan, spots: PlannedPhoto[], chosen: number[]): Plan {
  const want = new Set<number>();
  for (const i of chosen) for (const k of [i - 1, i, i + 1]) if (spots[k]?.item === spots[i].item) want.add(k);
  const items: WaypointsItem[] = [];
  let last = -2;
  for (const k of [...want].sort((a, b) => a - b)) {
    const s = spots[k];
    const point: PathPoint = {
      id: newPointId(), lat: s.lat, lon: s.lon, aglM: s.aglM, headingDeg: s.headingDeg, gimbalPitchDeg: s.gimbalPitchDeg, speedMps: s.speedMps,
      actions: [...(s.hoverS > 0 ? [{ type: "hover" as const, seconds: s.hoverS }] : []), { type: "photo" }], ...(s.stop ? { stop: true } : {}),
    };
    if (k === last + 1 && s.item === spots[last].item) items[items.length - 1].points.push(point);
    else items.push({ id: `repair-${s.index + 1}`, name: "", type: "waypoints", aglM: s.aglM, speedMps: s.speedMps, gimbalPitchDeg: s.gimbalPitchDeg, points: [point] });
    items[items.length - 1].name ||= `Repair from spot ${s.index + 1}`;
    last = k;
  }
  const s = structuredClone(plan.settings), base = defaultSettings();
  const settings: MissionSettings = { ...s, ignoredObstacles: [], batterySplit: null, maxLegM: s.maxLegM > 0 ? s.maxLegM : base.maxLegM };
  for (const k of ["obstacleOverrideNotes", "overrideReasons", "powerLineLidarMeasured", "surfaceAssumeUnknownM", "surfaceSources"] as const) delete settings[k];
  if (s.powerLinePlans) settings.powerLinePlans = Object.fromEntries(Object.entries(s.powerLinePlans).map(([id, p]) =>
    [id, { mode: p.mode === "over" ? "over" : "warn", ...(p.topAglM != null ? { topAglM: p.topAglM } : {}) }]));
  const copy = structuredClone({ zones: plan.zones, trees: plan.trees, measured: plan.measured });
  return { name: `${plan.name.trim() || "Mission"} repair`, drone: plan.drone, takeoff: plan.takeoff ? { ...plan.takeoff } : null, settings, items, ...copy };
}
