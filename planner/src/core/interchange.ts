// Interchange check before overwriting: compares the mission file that was opened with the one a save would write,
// so nothing the drone app flies (the route) changes without the pilot seeing it. Pure, so it is tested in Node.
import type { Action } from "./types";
import { distanceM } from "./geo";
import { KNOWN_SETTINGS_FIELDS } from "./missionFile";

/** A spot moved more than this counts as moved, metres. */
export const POS_TOL_M = 0.5;
/** Heights: metres. */
export const ALT_TOL_M = 0.1;
/** Headings and tilts: degrees. */
export const ANGLE_TOL_DEG = 0.5;
export const SPEED_TOL_MPS = 0.05;

export interface Difference {
  /** What it's about: "route", "spot", "settings", "takeoff", "drone", "estimate", "name". */
  area: string;
  text: string;
}

type Obj = Record<string, unknown>;
const isObj = (v: unknown): v is Obj => !!v && typeof v === "object" && !Array.isArray(v);
const numOr = (v: unknown): number | null => (typeof v === "number" && Number.isFinite(v) ? v : null);

/** Smallest turn between two headings, 0..180 (359 and 1 are 2 degrees apart). */
export function angleDiff(a: number, b: number): number {
  const d = Math.abs((((a - b) % 360) + 540) % 360 - 180);
  return d;
}

const fmt = (v: unknown): string => {
  if (v === null) return "none";
  if (v === undefined) return "missing";
  if (typeof v === "number") return String(Math.round(v * 100) / 100);
  if (typeof v === "string") return `"${v}"`;
  return JSON.stringify(v);
};

function actionText(a: unknown): string {
  if (!isObj(a)) return "?";
  return a.type === "hover" ? `hover ${fmt(a.seconds)} s` : String(a.type);
}
function actionsText(v: unknown): string {
  return Array.isArray(v) && v.length ? v.map(actionText).join(", ") : "none";
}
function sameActions(a: unknown, b: unknown): boolean {
  const x = Array.isArray(a) ? a : [], y = Array.isArray(b) ? b : [];
  if (x.length !== y.length) return false;
  return x.every((p, i) => {
    const q = y[i];
    if (!isObj(p) || !isObj(q) || p.type !== q.type) return false;
    if (p.type === "hover") return Math.abs((numOr(p.seconds) ?? 0) - (numOr(q.seconds) ?? 0)) < 0.01;
    return true;
  });
}

const MAX_SPOT_LINES = 12;

/** Planner-only settings (the drone app ignores them) and the value a save writes when a file had none. */
const PLANNER_DEFAULTS: Record<string, unknown> = { ignoredObstacles: [], obstacleBufferM: 30, obstacleClearanceM: 15 };

/** Every spot-by-spot difference in what the drone app would fly. */
function compareRoutes(a: unknown, b: unknown, out: Difference[]): void {
  const ra = Array.isArray(a) ? a : [], rb = Array.isArray(b) ? b : [];
  if (ra.length !== rb.length) out.push({ area: "route", text: `The route would go from ${ra.length} spots to ${rb.length}.` });
  const lines: string[] = [];
  let moved = 0;
  const n = Math.min(ra.length, rb.length);
  for (let i = 0; i < n; i++) {
    const p = ra[i], q = rb[i];
    if (!isObj(p) || !isObj(q)) continue;
    const what: string[] = [];
    const pl = numOr(p.lat), pn = numOr(p.lon), ql = numOr(q.lat), qn = numOr(q.lon);
    if (pl != null && pn != null && ql != null && qn != null) {
      const d = distanceM({ lat: pl, lon: pn }, { lat: ql, lon: qn });
      if (d > POS_TOL_M) { what.push(`moves ${d.toFixed(1)} m`); moved++; }
    }
    for (const [key, label] of [["altM", "height above takeoff"], ["aglM", "height above ground"]] as const) {
      const x = numOr(p[key]), y = numOr(q[key]);
      if (x != null && y != null && Math.abs(x - y) > ALT_TOL_M) what.push(`${label} ${fmt(x)} → ${fmt(y)} m`);
      else if ((x == null) !== (y == null)) what.push(`${label} ${fmt(p[key])} → ${fmt(q[key])}`);
    }
    const ga = numOr(p.groundM), gb = numOr(q.groundM);
    if ((ga == null) !== (gb == null)) what.push(`ground height ${ga == null ? "unknown" : `${fmt(ga)} m`} → ${gb == null ? "unknown" : `${fmt(gb)} m`}`);
    const ha = p.headingDeg, hb = q.headingDeg;
    const hna = numOr(ha), hnb = numOr(hb);
    if (hna == null && hnb == null) { /* both face the way of travel */ } else if (hna == null || hnb == null) {
      what.push(`facing ${hna == null ? "direction of travel" : `${fmt(hna)}°`} → ${hnb == null ? "direction of travel" : `${fmt(hnb)}°`}`);
    } else if (angleDiff(hna, hnb) > ANGLE_TOL_DEG) what.push(`facing ${fmt(hna)}° → ${fmt(hnb)}° (${fmt(angleDiff(hna, hnb))}° turn)`);
    const ta = numOr(p.gimbalPitchDeg), tb = numOr(q.gimbalPitchDeg);
    if (ta != null && tb != null && Math.abs(ta - tb) > ANGLE_TOL_DEG) what.push(`camera tilt ${fmt(ta)}° → ${fmt(tb)}°`);
    const sa = numOr(p.speedMps), sb = numOr(q.speedMps);
    if (sa != null && sb != null && Math.abs(sa - sb) > SPEED_TOL_MPS) what.push(`speed ${fmt(sa)} → ${fmt(sb)} m/s`);
    if (!sameActions(p.actions, q.actions)) what.push(`actions [${actionsText(p.actions)}] → [${actionsText(q.actions)}]`);
    if (what.length) lines.push(`Spot ${i + 1}: ${what.join("; ")}.`);
  }
  lines.slice(0, MAX_SPOT_LINES).forEach((text) => out.push({ area: "spot", text }));
  if (lines.length > MAX_SPOT_LINES) out.push({ area: "spot", text: `…and ${lines.length - MAX_SPOT_LINES} more spots change${moved ? ` (${moved} move in all)` : ""}.` });
}

/** Differences between an opened file and the file a save would write. Empty when nothing the pilot would notice changes. */
export function compareMissionFiles(before: unknown, after: unknown): Difference[] {
  const out: Difference[] = [];
  const a = isObj(before) ? before : {}, b = isObj(after) ? after : {};
  // A file without "drone" is read as a Mavic Air 2 (docs/MISSION_FORMAT.md).
  if ((a.drone ?? "MAVIC_AIR_2") !== (b.drone ?? "MAVIC_AIR_2")) out.push({ area: "drone", text: `Drone ${fmt(a.drone)} → ${fmt(b.drone)} (photo spacing is worked out for this camera).` });
  if (a.name !== b.name && a.name !== undefined) out.push({ area: "name", text: `Name ${fmt(a.name)} → ${fmt(b.name)}.` });
  const ta = isObj(a.takeoff) ? a.takeoff : {}, tb = isObj(b.takeoff) ? b.takeoff : {};
  const tla = numOr(ta.lat), tna = numOr(ta.lon), tlb = numOr(tb.lat), tnb = numOr(tb.lon);
  if (tla != null && tna != null && tlb != null && tnb != null) {
    const d = distanceM({ lat: tla, lon: tna }, { lat: tlb, lon: tnb });
    if (d > POS_TOL_M) out.push({ area: "takeoff", text: `Takeoff point moves ${d.toFixed(1)} m: every height is measured from it.` });
  }
  const tga = numOr(ta.groundM), tgb = numOr(tb.groundM);
  if ((tga == null) !== (tgb == null) || (tga != null && tgb != null && Math.abs(tga - tgb) > ALT_TOL_M)) {
    out.push({ area: "takeoff", text: `Ground height at takeoff ${tga == null ? "unknown" : `${fmt(tga)} m`} → ${tgb == null ? "unknown" : `${fmt(tgb)} m`}.` });
  }

  const sa = isObj(a.settings) ? a.settings : {}, sb = isObj(b.settings) ? b.settings : {};
  const keys = new Set([...Object.keys(sa), ...Object.keys(sb)]);
  for (const k of keys) {
    const x = sa[k], y = sb[k];
    if (JSON.stringify(x ?? null) === JSON.stringify(y ?? null)) continue;
    if (typeof x === "number" && typeof y === "number" && Math.abs(x - y) < 0.005) continue;
    // An older file without a planner-only setting, saved with that setting's default: nothing changes.
    if (x === undefined && k in PLANNER_DEFAULTS && JSON.stringify(PLANNER_DEFAULTS[k]) === JSON.stringify(y)) continue;
    // Planner-only bookkeeping that the drone app ignores: list it, but plainly.
    const label = KNOWN_SETTINGS_FIELDS.includes(k) ? k : `${k} (a field this planner doesn't use)`;
    if (k === "surfaceSources") {
      // Above-obstacles sources: list them by name and year; a change in shares alone is not worth a line.
      const names = (v: unknown) => (Array.isArray(v) ? v.map((q) => (isObj(q) ? `${String(q.label ?? q.id ?? "")}${typeof q.year === "number" ? ` (${q.year})` : ""}` : "")).filter(Boolean).join("; ") : "") || "none";
      if (names(x) !== names(y)) out.push({ area: "settings", text: `Obstacle height sources ${names(x)} → ${names(y)}.` });
    } else if (k === "heightMode") {
      const mode = (v: unknown) => (v === "obstacles" ? "above obstacles (lidar)" : "from the ground");
      if (mode(x) !== mode(y)) out.push({ area: "settings", text: `Heights measured ${mode(x)} → ${mode(y)}.` });
    } else if (k === "terrainFollow") {
      out.push({ area: "settings", text: `Terrain follow ${x ? "on" : "off"} → ${y ? "on" : "off"}: heights would be ${y ? "set against the ground" : "measured from the takeoff point only"}.` });
    } else if (y === undefined) {
      out.push({ area: "settings", text: `Setting ${label} would be dropped (was ${fmt(x)}).` });
    } else {
      out.push({ area: "settings", text: `Setting ${label} ${fmt(x)} → ${fmt(y)}.` });
    }
  }

  compareRoutes(a.route, b.route, out);

  const ea = isObj(a.estimate) ? a.estimate : {}, eb = isObj(b.estimate) ? b.estimate : {};
  const est: string[] = [];
  for (const [k, label, tol] of [["distanceM", "distance (m)", 1], ["flightTimeS", "flight time (s)", 1], ["photos", "photos", 0], ["batteries", "batteries", 0]] as const) {
    const x = numOr(ea[k]), y = numOr(eb[k]);
    if (x == null && y == null) continue;
    if (x == null || y == null || Math.abs(x - y) > tol) est.push(`${label} ${fmt(ea[k])} → ${fmt(eb[k])}`);
  }
  if (est.length) out.push({ area: "estimate", text: `Estimate: ${est.join("; ")}.` });
  return out;
}

/** Things in an opened file the planner can't keep when it saves the file again (beyond route changes). */
export function lostOnSave(file: unknown): string[] {
  const out: string[] = [];
  if (!isObj(file)) return out;
  const route = Array.isArray(file.route) ? file.route : [];
  const unknownActions = new Map<string, number>();
  const knownActions = new Set<Action["type"]>(["photo", "hover", "videoStart", "videoStop"]);
  const knownSpot = new Set(["index", "lat", "lon", "altM", "aglM", "groundM", "speedMps", "headingDeg", "gimbalPitchDeg", "actions", "item"]);
  const unknownSpotFields = new Set<string>();
  for (const w of route) {
    if (!isObj(w)) continue;
    for (const k of Object.keys(w)) if (!knownSpot.has(k)) unknownSpotFields.add(k);
    if (Array.isArray(w.actions)) for (const a of w.actions) {
      const t = isObj(a) ? String(a.type) : "?";
      if (!knownActions.has(t as Action["type"])) unknownActions.set(t, (unknownActions.get(t) ?? 0) + 1);
    }
  }
  for (const [t, n] of unknownActions) out.push(`${n} "${t}" action${n === 1 ? "" : "s"} this planner doesn't know would be dropped.`);
  if (unknownSpotFields.size) out.push(`Extra per-spot fields (${[...unknownSpotFields].slice(0, 6).join(", ")}) would be dropped: the route is rebuilt from the shapes.`);
  const plan = isObj(file.plan) ? file.plan : {};
  const items = Array.isArray(plan.items) ? plan.items : [];
  if (route.length > 0 && items.length === 0) out.push("This file has a route but no shapes, so the planner can't rebuild its route: saving would replace it with an empty or different route.");
  return out;
}
