// Waypoint path editing on several points at once: stable point ids, click/range selection, batch value edits and
// sequence operations (reverse, move, duplicate, midpoints, offsets, delete). Pure: nothing here touches the store or
// the DOM. Every function returns a new points array (deep copies) and never changes a point that isn't selected.
// The ideas (id-keyed selection, blank-means-unchanged batch fields) follow WayPoint (MIT); the code is our own.
import type { Action, LatLon, PathPoint, Plan, WaypointsItem } from "./types";
import { APP_MAX_ALT_M, APP_MIN_ALT_M, APP_SPEED_CAP_MPS } from "./types";
import { destination, normDeg } from "./geo";

// ---------------------------------------------------------------------------------------------------------------
// Ids
// ---------------------------------------------------------------------------------------------------------------

let counter = 0;
/** A new point id, unique within this run (and, with the random part, across runs). */
export function newPointId(): string {
  counter++;
  return `pt-${counter.toString(36)}-${Math.random().toString(36).slice(2, 7)}`;
}

/**
 * Gives every waypoint-path point an id, and a fresh one to any point whose id repeats an earlier one in the plan
 * (a copied or pasted point). Returns true when anything changed.
 */
export function ensurePointIds(plan: Plan): boolean {
  const seen = new Set<string>();
  let changed = false;
  for (const it of plan.items) {
    if (it.type !== "waypoints") continue;
    for (const p of it.points) {
      if (typeof p.id !== "string" || !p.id || seen.has(p.id)) { p.id = newPointId(); changed = true; }
      seen.add(p.id);
    }
  }
  return changed;
}

const copyPoint = (p: PathPoint): PathPoint => {
  const q: PathPoint = { ...p };
  if (p.actions) q.actions = p.actions.map((a) => ({ ...a }));
  return q;
};
const copyAll = (points: PathPoint[]) => points.map(copyPoint);

// ---------------------------------------------------------------------------------------------------------------
// Selection
// ---------------------------------------------------------------------------------------------------------------

export interface ClickMods { shift?: boolean; ctrl?: boolean }
export interface PointSelection { ids: string[]; anchor: string | null }

/**
 * What a click on a point does to the selection. Plain click: just that point. Ctrl: add or remove it.
 * Shift: every point from the anchor (the last plain or Ctrl click) to this one, in flying order; Ctrl+Shift adds that
 * range to the selection. order is the path's point ids in flying order. Returned ids are in flying order.
 */
export function clickSelect(cur: PointSelection, order: string[], clicked: string, mods: ClickMods = {}): PointSelection {
  const inOrder = (set: Set<string>) => order.filter((id) => set.has(id));
  if (mods.shift && cur.anchor && order.includes(cur.anchor)) {
    const a = order.indexOf(cur.anchor), b = order.indexOf(clicked);
    const [lo, hi] = a <= b ? [a, b] : [b, a];
    const range = new Set(order.slice(lo, hi + 1));
    if (mods.ctrl) for (const id of cur.ids) range.add(id);
    return { ids: inOrder(range), anchor: cur.anchor };
  }
  if (mods.ctrl) {
    const set = new Set(cur.ids);
    if (set.has(clicked)) set.delete(clicked); else set.add(clicked);
    return { ids: inOrder(set), anchor: clicked };
  }
  return { ids: [clicked], anchor: clicked };
}

// ---------------------------------------------------------------------------------------------------------------
// Batch value edits
// ---------------------------------------------------------------------------------------------------------------

/** A batch edit. Every field left out (undefined) means "leave as it is". */
export interface BatchEdit {
  /** Set the height above ground, metres. */
  setAglM?: number;
  /** Add this to each point's height above ground (negative lowers). Applied after setAglM. */
  offsetAglM?: number;
  /** A direction in degrees from north, or "follow" to face the direction of travel. */
  heading?: number | "follow";
  gimbalPitchDeg?: number;
  speedMps?: number;
  photo?: "add" | "remove";
  /** Hover seconds on arrival; 0 removes the hover. */
  hoverS?: number;
}

/** The values a point is flown with: its own, or the shape's when it has none. */
export interface Effective {
  aglM: number;
  headingDeg: number | null;
  gimbalPitchDeg: number;
  speedMps: number;
  photo: boolean;
  hoverS: number;
  video: string;
}

export type ItemDefaults = Pick<WaypointsItem, "aglM" | "gimbalPitchDeg" | "speedMps">;

export function effective(p: PathPoint, d: ItemDefaults): Effective {
  const hover = p.actions?.find((a) => a.type === "hover");
  const v = (p.actions ?? []).filter((a) => a.type === "videoStart" || a.type === "videoStop").map((a) => (a.type === "videoStart" ? "start" : "stop"));
  return {
    aglM: p.aglM ?? d.aglM,
    headingDeg: p.headingDeg ?? null,
    gimbalPitchDeg: p.gimbalPitchDeg ?? d.gimbalPitchDeg,
    speedMps: p.speedMps ?? d.speedMps,
    photo: !!p.actions?.some((a) => a.type === "photo"),
    hoverS: hover && hover.type === "hover" ? hover.seconds : 0,
    video: v.join("+"),
  };
}

/** Actions in the planner's usual order: video start, hover, photo, video stop. */
function actionsOf(photo: boolean, hoverS: number, vStart: boolean, vStop: boolean): Action[] {
  const a: Action[] = [];
  if (vStart) a.push({ type: "videoStart" });
  if (hoverS > 0) a.push({ type: "hover", seconds: hoverS });
  if (photo) a.push({ type: "photo" });
  if (vStop) a.push({ type: "videoStop" });
  return a;
}

const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v));
export const BATCH_LIMITS = {
  aglM: [APP_MIN_ALT_M, APP_MAX_ALT_M] as const,
  gimbal: [-90, 0] as const,
  speed: [0.5, APP_SPEED_CAP_MPS] as const,
  hover: [0, 60] as const,
};

export interface BatchResult {
  points: PathPoint[];
  /** Selected points a value had to be held inside the drone app's limits for, by id. */
  clamped: string[];
}

/** Applies a batch edit to the selected points (by id). Unselected points come back as unchanged copies. */
export function applyBatch(points: PathPoint[], ids: Iterable<string>, edit: BatchEdit, d: ItemDefaults): BatchResult {
  const sel = new Set(ids);
  const clamped: string[] = [];
  const out = points.map((p0) => {
    const p = copyPoint(p0);
    if (!p.id || !sel.has(p.id)) return p;
    let wasClamped = false;
    const lim = (v: number, [lo, hi]: readonly [number, number]) => {
      const c = clamp(v, lo, hi);
      if (Math.abs(c - v) > 1e-9) wasClamped = true;
      return c;
    };
    if (edit.setAglM !== undefined || edit.offsetAglM !== undefined) {
      let agl = edit.setAglM ?? p.aglM ?? d.aglM;
      if (edit.offsetAglM !== undefined) agl += edit.offsetAglM;
      p.aglM = Math.round(lim(agl, BATCH_LIMITS.aglM) * 100) / 100;
    }
    if (edit.heading === "follow") delete p.headingDeg;
    else if (edit.heading !== undefined) p.headingDeg = normDeg(edit.heading);
    if (edit.gimbalPitchDeg !== undefined) p.gimbalPitchDeg = lim(edit.gimbalPitchDeg, BATCH_LIMITS.gimbal);
    if (edit.speedMps !== undefined) p.speedMps = lim(edit.speedMps, BATCH_LIMITS.speed);
    if (edit.photo !== undefined || edit.hoverS !== undefined) {
      const e = effective(p, d);
      const has = (t: Action["type"]) => !!p.actions?.some((a) => a.type === t);
      const photo = edit.photo === undefined ? e.photo : edit.photo === "add";
      const hover = edit.hoverS === undefined ? e.hoverS : lim(edit.hoverS, BATCH_LIMITS.hover);
      p.actions = actionsOf(photo, hover, has("videoStart"), has("videoStop"));
    }
    if (wasClamped) clamped.push(p.id);
    return p;
  });
  return { points: out, clamped };
}

/** True when the edit would change nothing at all (every field blank). */
export function isEmptyEdit(e: BatchEdit): boolean {
  return Object.values(e).every((v) => v === undefined);
}

export interface PointChange {
  id: string;
  /** 0-based position in the path after the edit. */
  index: number;
  /** Field label → [before, after] as short text. Only fields that changed. */
  fields: Record<string, [string, string]>;
}

const fmtNum = (v: number, unit: string) => `${Math.round(v * 10) / 10}${unit}`;
function describe(e: Effective): Record<string, string> {
  return {
    "Height": fmtNum(e.aglM, " m"),
    "Facing": e.headingDeg === null ? "follow path" : fmtNum(e.headingDeg, "°"),
    "Tilt": fmtNum(e.gimbalPitchDeg, "°"),
    "Speed": fmtNum(e.speedMps, " m/s"),
    "Photo": e.photo ? "yes" : "no",
    "Hover": e.hoverS > 0 ? fmtNum(e.hoverS, " s") : "none",
  };
}

/**
 * Before → after for every point whose flown values differ (matched by id), for the preview.
 * Points only in `after` (added) or moved positions are reported by sequence functions, not here.
 */
export function diffPoints(before: PathPoint[], after: PathPoint[], d: ItemDefaults): PointChange[] {
  const old = new Map(before.filter((p) => p.id).map((p) => [p.id as string, p]));
  const out: PointChange[] = [];
  after.forEach((p, index) => {
    const o = p.id ? old.get(p.id) : undefined;
    if (!o || !p.id) return;
    const a = describe(effective(o, d)), b = describe(effective(p, d));
    const fields: Record<string, [string, string]> = {};
    for (const k of Object.keys(a)) if (a[k] !== b[k]) fields[k] = [a[k], b[k]];
    if (Object.keys(fields).length) out.push({ id: p.id, index, fields });
  });
  return out;
}

/** One row of the batch "Change preview": a selected point's flown values before and after, as numbers. */
export interface BatchPreviewRow {
  id: string;
  /** 0-based position in the path. */
  index: number;
  before: Effective;
  after: Effective;
  /** Which values change: aglM, headingDeg, gimbalPitchDeg, speedMps, photo, hoverS. */
  changed: (keyof Effective)[];
  /** True when a value was held inside the drone app's limits. */
  clamped: boolean;
}

/**
 * Old → new for every selected point (in path order), whether or not it changes, so the preview can say
 * "2 of 3 change". Blank fields (undefined in the edit) keep each point's own value. Nothing is applied.
 */
export function batchPreview(points: PathPoint[], ids: Iterable<string>, edit: BatchEdit, d: ItemDefaults): { rows: BatchPreviewRow[]; changedCount: number } {
  const sel = new Set(ids);
  const r = applyBatch(points, sel, edit, d);
  const clamped = new Set(r.clamped);
  const keys: (keyof Effective)[] = ["aglM", "headingDeg", "gimbalPitchDeg", "speedMps", "photo", "hoverS"];
  const rows: BatchPreviewRow[] = [];
  points.forEach((p, index) => {
    if (!p.id || !sel.has(p.id)) return;
    const before = effective(p, d), after = effective(r.points[index], d);
    const changed = keys.filter((k) => {
      const a = before[k], b = after[k];
      return typeof a === "number" && typeof b === "number" ? Math.abs(a - b) > 1e-6 : a !== b;
    });
    rows.push({ id: p.id, index, before, after, changed, clamped: clamped.has(p.id) });
  });
  return { rows, changedCount: rows.filter((x) => x.changed.length > 0).length };
}

// ---------------------------------------------------------------------------------------------------------------
// Sequence and position operations
// ---------------------------------------------------------------------------------------------------------------

/**
 * Reverses the order of the selected points among their own places: unselected points keep their places.
 * Selecting the whole path reverses the whole path.
 */
export function reverseSelected(points: PathPoint[], ids: Iterable<string>): PathPoint[] {
  const sel = new Set(ids);
  const out = copyAll(points);
  const slots = out.map((p, i) => (p.id && sel.has(p.id) ? i : -1)).filter((i) => i >= 0);
  const picked = slots.map((i) => out[i]).reverse();
  slots.forEach((slot, k) => { out[slot] = picked[k]; });
  return out;
}

/** Moves each selected point one place earlier (-1) or later (+1), past an unselected neighbour. */
export function moveSelected(points: PathPoint[], ids: Iterable<string>, dir: -1 | 1): PathPoint[] {
  const sel = new Set(ids);
  const out = copyAll(points);
  const isSel = (i: number) => !!out[i].id && sel.has(out[i].id as string);
  if (dir < 0) {
    for (let i = 1; i < out.length; i++) if (isSel(i) && !isSel(i - 1)) [out[i - 1], out[i]] = [out[i], out[i - 1]];
  } else {
    for (let i = out.length - 2; i >= 0; i--) if (isSel(i) && !isSel(i + 1)) [out[i], out[i + 1]] = [out[i + 1], out[i]];
  }
  return out;
}

/** Removes the selected points. */
export function deleteSelected(points: PathPoint[], ids: Iterable<string>): PathPoint[] {
  const sel = new Set(ids);
  return copyAll(points.filter((p) => !p.id || !sel.has(p.id)));
}

/**
 * Copies of the selected points (settings and actions too, new ids), placed as a block right after the last selected
 * point and shifted northM / eastM metres so they don't sit on top of the originals.
 */
export function duplicateSelected(points: PathPoint[], ids: Iterable<string>, northM = 5, eastM = 5): { points: PathPoint[]; newIds: string[] } {
  const sel = new Set(ids);
  const out = copyAll(points);
  let last = -1;
  const copies: PathPoint[] = [];
  out.forEach((p, i) => {
    if (!p.id || !sel.has(p.id)) return;
    last = i;
    const q = copyPoint(p);
    q.id = newPointId();
    const moved = shift(q, northM, eastM);
    q.lat = moved.lat; q.lon = moved.lon;
    copies.push(q);
  });
  if (last < 0) return { points: out, newIds: [] };
  out.splice(last + 1, 0, ...copies);
  return { points: out, newIds: copies.map((c) => c.id as string) };
}

function shift(p: LatLon, northM: number, eastM: number): LatLon {
  let q: LatLon = { lat: p.lat, lon: p.lon };
  if (northM) q = destination(q, northM >= 0 ? 0 : 180, Math.abs(northM));
  if (eastM) q = destination(q, eastM >= 0 ? 90 : 270, Math.abs(eastM));
  return q;
}

/** Moves the selected points northM / eastM metres (negative = south / west). */
export function offsetSelected(points: PathPoint[], ids: Iterable<string>, northM: number, eastM: number): PathPoint[] {
  const sel = new Set(ids);
  return points.map((p0) => {
    const p = copyPoint(p0);
    if (!p.id || !sel.has(p.id)) return p;
    const q = shift(p, northM, eastM);
    p.lat = q.lat; p.lon = q.lon;
    return p;
  });
}

/**
 * A new point half way to the next point after each selected point (the last point has no next, so it's skipped).
 * The new point has no actions and faces the path; its height is the average of its neighbours' when either has its
 * own height, else it uses the shape's.
 */
export function insertMidpoints(points: PathPoint[], ids: Iterable<string>, d: ItemDefaults): { points: PathPoint[]; newIds: string[] } {
  const sel = new Set(ids);
  const src = copyAll(points);
  const out: PathPoint[] = [];
  const newIds: string[] = [];
  src.forEach((p, i) => {
    out.push(p);
    const next = src[i + 1];
    if (!next || !p.id || !sel.has(p.id)) return;
    const m: PathPoint = { id: newPointId(), lat: (p.lat + next.lat) / 2, lon: (p.lon + next.lon) / 2 };
    if (p.aglM !== undefined || next.aglM !== undefined) m.aglM = Math.round((((p.aglM ?? d.aglM) + (next.aglM ?? d.aglM)) / 2) * 100) / 100;
    newIds.push(m.id as string);
    out.push(m);
  });
  return { points: out, newIds };
}

/** Ids of the points that changed place or position between two versions of a path (for highlighting). */
export function movedIds(before: PathPoint[], after: PathPoint[]): string[] {
  const old = new Map(before.map((p, i) => [p.id, { p, i }]));
  const out: string[] = [];
  after.forEach((p, i) => {
    const o = p.id ? old.get(p.id) : undefined;
    if (!o || !p.id) { if (p.id) out.push(p.id); return; }
    if (o.i !== i || Math.abs(o.p.lat - p.lat) > 1e-9 || Math.abs(o.p.lon - p.lon) > 1e-9) out.push(p.id);
  });
  return out;
}
