// The pilot's own planning zones: no-fly zones the route must stay out of and keep-in zones it must stay inside, each
// a circle or a polygon with an optional floor and ceiling above the ground. The route is checked against them the way
// known obstacles are (core/obstacles.ts): one finding per zone, every leg it touches, a "raise shape" height where
// flying higher clears it, and a per-zone override kept in settings.ignoredObstacles as "zone:<id>".
// These are planning checks only. Nothing here, or in the file, makes the drone obey a zone.
import type { ElevationFn, LatLon, PlanZone, RouteWaypoint, Warning } from "./types";
import { EARTH_R, centroid, rad } from "./geo";
import { fmtHeight, LEGAL_MAX_AGL_M } from "./warnings";

/** Each leg is checked every this many metres, plus where it crosses a zone's edge. */
export const ZONE_SAMPLE_STEP_M = 5;
/** "Raise shape" aims this far above a no-fly zone's ceiling (or a keep-in zone's floor). */
export const ZONE_MARGIN_M = 5;
export const MAX_ZONES = 200;
export const MAX_ZONE_CORNERS = 500;
export const MIN_ZONE_RADIUS_M = 1;
export const MAX_ZONE_RADIUS_M = 20000;
/** Floors and ceilings above the ground, metres. */
export const MAX_ZONE_HEIGHT_M = 1000;
/** Override ids in settings.ignoredObstacles. */
export const zoneOverrideId = (id: string) => `zone:${id}`;

export const ZONE_DISCLAIMER = "Your zones are planning checks only: the drone doesn't know about them and won't stop at their edge.";

const KX_PER_DEG = rad(1) * EARTH_R;

// ---------------------------------------------------------------------------------------------------------- file

type Obj = Record<string, unknown>;
const isObj = (v: unknown): v is Obj => !!v && typeof v === "object" && !Array.isArray(v);
const isLatLon = (v: unknown): v is LatLon =>
  isObj(v) && typeof v.lat === "number" && typeof v.lon === "number" && Number.isFinite(v.lat) && Number.isFinite(v.lon)
  && Math.abs(v.lat) <= 90 && Math.abs(v.lon) <= 180;
const height = (v: unknown): number | null =>
  typeof v === "number" && Number.isFinite(v) ? Math.min(MAX_ZONE_HEIGHT_M, Math.max(0, v)) : null;

let zoneCounter = 0;
export function newZoneId(): string {
  zoneCounter++;
  return `zone-${zoneCounter}-${Math.random().toString(36).slice(2, 7)}`;
}

/**
 * Zones from saved JSON (the file's top-level `zones`, or the autosave). A damaged zone is dropped, never the whole
 * file. A ceiling at or under the floor is dropped (kept as "no ceiling") rather than guessed.
 */
export function parseZones(v: unknown): PlanZone[] {
  if (!Array.isArray(v)) return [];
  const out: PlanZone[] = [];
  const ids = new Set<string>();
  for (const z of v.slice(0, MAX_ZONES)) {
    if (!isObj(z)) continue;
    const kind = z.kind === "keepIn" ? "keepIn" : z.kind === "noFly" ? "noFly" : null;
    if (!kind) continue;
    let id = typeof z.id === "string" && z.id ? z.id.slice(0, 64) : newZoneId();
    if (ids.has(id)) id = newZoneId();
    const name = (typeof z.name === "string" && z.name.trim() ? z.name.trim() : kind === "noFly" ? "No-fly zone" : "Keep-in zone").slice(0, 80);
    const floorM = height(z.floorM);
    let ceilingM = height(z.ceilingM);
    if (floorM != null && ceilingM != null && ceilingM <= floorM) ceilingM = null;
    if (z.shape === "circle") {
      if (!isLatLon(z.center) || typeof z.radiusM !== "number" || !Number.isFinite(z.radiusM)) continue;
      const radiusM = Math.min(MAX_ZONE_RADIUS_M, Math.max(MIN_ZONE_RADIUS_M, z.radiusM));
      out.push({ id, name, kind, shape: "circle", center: { lat: z.center.lat, lon: z.center.lon }, radiusM, floorM, ceilingM });
    } else if (z.shape === "polygon") {
      if (!Array.isArray(z.polygon)) continue;
      const ring = z.polygon.filter(isLatLon).slice(0, MAX_ZONE_CORNERS).map((p) => ({ lat: p.lat, lon: p.lon }));
      // A closing corner repeating the first one is dropped.
      if (ring.length > 3 && ring[0].lat === ring[ring.length - 1].lat && ring[0].lon === ring[ring.length - 1].lon) ring.pop();
      if (ring.length < 3) continue;
      out.push({ id, name, kind, shape: "polygon", polygon: ring, floorM, ceilingM });
    } else continue;
    ids.add(id);
  }
  return out;
}

const r7 = (v: number) => Math.round(v * 1e7) / 1e7;
const r2 = (v: number) => Math.round(v * 100) / 100;

/** Zones as the file writes them: circles with centre and radius, polygons with their corners, rounded. */
export function writeZones(zones: PlanZone[]): object[] {
  return zones.map((z) => {
    const base = { id: z.id, name: z.name, kind: z.kind, shape: z.shape };
    const hts = { floorM: z.floorM == null ? null : r2(z.floorM), ceilingM: z.ceilingM == null ? null : r2(z.ceilingM) };
    if (z.shape === "circle" && z.center) {
      return { ...base, center: { lat: r7(z.center.lat), lon: r7(z.center.lon) }, radiusM: r2(z.radiusM ?? MIN_ZONE_RADIUS_M), ...hts };
    }
    return { ...base, polygon: (z.polygon ?? []).map((p) => ({ lat: r7(p.lat), lon: r7(p.lon) })), ...hts };
  });
}

/** A new zone made from an outline (KML import or drawing). */
export function polygonZone(name: string, kind: PlanZone["kind"], polygon: LatLon[]): PlanZone {
  return { id: newZoneId(), name: name.slice(0, 80), kind, shape: "polygon", polygon: polygon.map((p) => ({ lat: p.lat, lon: p.lon })), floorM: null, ceilingM: null };
}

export function circleZone(name: string, kind: PlanZone["kind"], center: LatLon, radiusM: number): PlanZone {
  const r = Math.min(MAX_ZONE_RADIUS_M, Math.max(MIN_ZONE_RADIUS_M, radiusM));
  return { id: newZoneId(), name: name.slice(0, 80), kind, shape: "circle", center: { lat: center.lat, lon: center.lon }, radiusM: r, floorM: null, ceilingM: null };
}

// ---------------------------------------------------------------------------------------------------------- shape

/** The zone's outline as lat/lon corners (a circle as `segments` corners), for drawing and fitting the map. */
export function zoneRing(z: PlanZone, segments = 64): LatLon[] {
  if (z.shape === "polygon") return (z.polygon ?? []).slice();
  const c = z.center ?? { lat: 0, lon: 0 };
  const r = z.radiusM ?? MIN_ZONE_RADIUS_M;
  const kx = KX_PER_DEG * Math.cos(rad(c.lat));
  const out: LatLon[] = [];
  for (let i = 0; i < segments; i++) {
    const a = (i * 2 * Math.PI) / segments;
    out.push({ lat: c.lat + (r * Math.cos(a)) / KX_PER_DEG, lon: c.lon + (r * Math.sin(a)) / Math.max(kx, 1e-6) });
  }
  return out;
}

/** Where a zone's name label sits. */
export function zoneLabelPoint(z: PlanZone): LatLon {
  return z.shape === "circle" && z.center ? z.center : centroid(z.polygon ?? []);
}

/** True when p is inside the zone's outline (ignoring floor and ceiling). */
export function insideZone(p: LatLon, z: PlanZone): boolean {
  if (z.shape === "circle") {
    if (!z.center) return false;
    const kx = KX_PER_DEG * Math.cos(rad(z.center.lat));
    return Math.hypot((p.lon - z.center.lon) * kx, (p.lat - z.center.lat) * KX_PER_DEG) <= (z.radiusM ?? 0);
  }
  const ring = z.polygon ?? [];
  let inside = false;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const a = ring[i], b = ring[j];
    if (a.lat > p.lat !== b.lat > p.lat && p.lon < ((b.lon - a.lon) * (p.lat - a.lat)) / (b.lat - a.lat) + a.lon) inside = !inside;
  }
  return inside;
}

/** "from the ground to 200 ft", "above 100 ft", "from the ground up" (above the ground). */
export function zoneHeightText(z: Pick<PlanZone, "floorM" | "ceilingM">, fmt: (m: number) => string = fmtHeight): string {
  if (z.floorM == null && z.ceilingM == null) return "from the ground up";
  if (z.floorM == null) return `from the ground to ${fmt(z.ceilingM as number)}`;
  if (z.ceilingM == null) return `above ${fmt(z.floorM)}`;
  return `${fmt(z.floorM)} to ${fmt(z.ceilingM)}`;
}

// ---------------------------------------------------------------------------------------------------------- check

export type ZoneReason =
  /** A no-fly zone: the route is inside its outline, between its floor and ceiling. */
  | "inside"
  /** A keep-in zone: the route leaves its outline. */
  | "outside"
  /** A keep-in zone: the route is under its floor / over its ceiling. */
  | "belowFloor"
  | "aboveCeiling"
  /** The takeoff point is inside a no-fly zone (the climb passes through it) / outside a keep-in zone. */
  | "takeoffInside"
  | "takeoffOutside";

/** Where the route breaks one zone. One per zone (its first place along the route). */
export interface ZoneConflict {
  zoneId: string;
  kind: PlanZone["kind"];
  reason: ZoneReason;
  /** Route leg: from spot index (-1 = takeoff) to spot index; both -1 for the takeoff point itself. */
  fromIndex: number;
  toIndex: number;
  /** Every leg that breaks this zone, as [from, to]. */
  legs: Array<[number, number]>;
  at: LatLon;
  /** Drone height above the ground there (null when the ground is unknown). */
  droneAglM: number | null;
  /**
   * When flying higher clears every place this zone is broken: the height above the ground (neededAglM) or above
   * the takeoff point (neededAboveTakeoffM) the route needs there. null when raising doesn't help.
   */
  neededAglM: number | null;
  neededAboveTakeoffM: number | null;
  overridden: boolean;
}

interface Local { xs: Float64Array; ys: Float64Array }

/** Fractions t (0..1) along the segment (0,0)-(bx,by) where it crosses the polygon's edges. */
function polygonCrossings(bx: number, by: number, l: Local): number[] {
  const out: number[] = [];
  const n = l.xs.length;
  for (let i = 0; i < n; i++) {
    const j = (i + 1) % n;
    const cx = l.xs[i], cy = l.ys[i], dx = l.xs[j] - cx, dy = l.ys[j] - cy;
    const den = bx * dy - by * dx;
    if (Math.abs(den) < 1e-12) continue;
    const t = (cx * dy - cy * dx) / den;
    const u = (cx * by - cy * bx) / den;
    if (t >= 0 && t <= 1 && u >= 0 && u <= 1) out.push(t);
  }
  return out;
}

/** Fractions t where the segment (0,0)-(bx,by) crosses the circle around (cx, cy). */
function circleCrossings(bx: number, by: number, cx: number, cy: number, r: number): number[] {
  const a = bx * bx + by * by;
  if (a < 1e-12) return [];
  const b = -2 * (bx * cx + by * cy);
  const c = cx * cx + cy * cy - r * r;
  const disc = b * b - 4 * a * c;
  if (disc < 0) return [];
  const s = Math.sqrt(disc);
  return [(-b - s) / (2 * a), (-b + s) / (2 * a)].filter((t) => t >= 0 && t <= 1);
}

function insideLocal(px: number, py: number, l: Local): boolean {
  let inside = false;
  for (let i = 0, j = l.xs.length - 1; i < l.xs.length; j = i++) {
    if (l.ys[i] > py !== l.ys[j] > py && px < ((l.xs[j] - l.xs[i]) * (py - l.ys[i])) / (l.ys[j] - l.ys[i]) + l.xs[i]) inside = !inside;
  }
  return inside;
}

const okNum = (v: number | null | undefined): v is number => v != null && Number.isFinite(v);

/**
 * Checks the route against the pilot's zones. Heights: the drone's height above the takeoff (altM) is blended in a
 * straight line along each leg, and its height above the ground is that plus the takeoff ground minus the ground under
 * it (with no ground heights loaded, the ground is taken as flat at the takeoff's level). The takeoff leg assumes a climb
 * straight up to spot 1's height first, as the obstacle check does; a keep-in floor isn't checked on it (the drone
 * starts on the ground). overrides are zone ids (without the "zone:" prefix) the pilot chose to accept.
 * Returns one conflict per zone, sorted along the route.
 */
export function checkZones(
  route: RouteWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null, takeoffGroundM: number | null,
  zones: PlanZone[], overrides: string[] = [],
): ZoneConflict[] {
  if (!zones.length || (route.length === 0 && !takeoff)) return [];
  const tg = okNum(takeoffGroundM) ? takeoffGroundM : null;
  const over = new Set(overrides);
  const ground = (p: LatLon): number | null => {
    if (tg == null || !elev) return null;
    const g = elev(p);
    return okNum(g) ? g : null;
  };
  const nodes: { p: LatLon; alt: number; index: number }[] = route.map((w, i) => ({ p: { lat: w.lat, lon: w.lon }, alt: w.altM, index: i }));
  if (takeoff) nodes.unshift({ p: takeoff, alt: 0, index: -1 });

  const out: ZoneConflict[] = [];
  for (const z of zones) {
    const ring = z.shape === "polygon" ? (z.polygon ?? []) : [];
    if (z.shape === "polygon" && ring.length < 3) continue;
    if (z.shape === "circle" && (!z.center || !okNum(z.radiusM))) continue;
    const floor = z.floorM ?? null, ceiling = z.ceilingM ?? null;
    let conflict: ZoneConflict | null = null;
    let raiseOk = true;
    let needAgl = -Infinity, needTk = -Infinity;
    const legKeys = new Set<string>();
    const hit = (reason: ZoneReason, from: number, to: number, at: LatLon, agl: number | null, raise: { agl: number; tk: number } | null) => {
      const key = `${from}:${to}`;
      if (!conflict) {
        conflict = { zoneId: z.id, kind: z.kind, reason, fromIndex: from, toIndex: to, legs: [], at, droneAglM: agl, neededAglM: null, neededAboveTakeoffM: null, overridden: over.has(z.id) };
      }
      if (!legKeys.has(key)) { legKeys.add(key); conflict.legs.push([from, to]); }
      if (raise) { needAgl = Math.max(needAgl, raise.agl); needTk = Math.max(needTk, raise.tk); } else raiseOk = false;
    };

    // The takeoff point itself.
    if (takeoff && route.length) {
      const inside = insideZone(takeoff, z);
      const climbTo = route[0].altM;
      if (z.kind === "noFly" && inside && (floor ?? 0) < Math.max(climbTo, 0.1) && (ceiling == null || ceiling > 0)) {
        hit("takeoffInside", -1, -1, { ...takeoff }, 0, null);
      } else if (z.kind === "keepIn" && !inside) {
        hit("takeoffOutside", -1, -1, { ...takeoff }, 0, null);
      }
    }

    for (let li = 1; li < nodes.length; li++) {
      const a = nodes[li - 1], b = nodes[li];
      const fromTakeoff = a.index === -1;
      const kx = KX_PER_DEG * Math.cos(rad(a.p.lat)), ky = KX_PER_DEG;
      const bx = (b.p.lon - a.p.lon) * kx, by = (b.p.lat - a.p.lat) * ky;
      let local: Local | null = null;
      let cx = 0, cy = 0, r = 0;
      let crossings: number[];
      if (z.shape === "polygon") {
        local = { xs: new Float64Array(ring.length), ys: new Float64Array(ring.length) };
        for (let k = 0; k < ring.length; k++) { local.xs[k] = (ring[k].lon - a.p.lon) * kx; local.ys[k] = (ring[k].lat - a.p.lat) * ky; }
        crossings = polygonCrossings(bx, by, local);
      } else {
        const c = z.center as LatLon;
        cx = (c.lon - a.p.lon) * kx; cy = (c.lat - a.p.lat) * ky; r = z.radiusM as number;
        crossings = circleCrossings(bx, by, cx, cy, r);
      }
      const inLocal = (x: number, y: number) => (local ? insideLocal(x, y, local) : Math.hypot(x - cx, y - cy) <= r);

      // A no-fly zone the leg never enters can be skipped without sampling.
      if (z.kind === "noFly" && crossings.length === 0 && !inLocal(0, 0) && !inLocal(bx, by)) continue;
      // A keep-in zone with no floor or ceiling only cares whether the leg leaves the outline.
      const len = Math.hypot(bx, by);
      const n = Math.max(1, Math.ceil(len / ZONE_SAMPLE_STEP_M));
      const ts: number[] = [];
      for (let j = 0; j <= n; j++) ts.push(j / n);
      for (const t of crossings) ts.push(Math.max(0, t - 1e-6), Math.min(1, t + 1e-6));
      ts.sort((x, y) => x - y);

      for (const t of ts) {
        const sx = bx * t, sy = by * t;
        const at = { lat: a.p.lat + sy / ky, lon: a.p.lon + sx / kx };
        const inside = inLocal(sx, sy);
        const alt = fromTakeoff ? b.alt : a.alt + (b.alt - a.alt) * t;
        const needsHeight = z.kind === "noFly" ? inside : inside && (floor != null || ceiling != null);
        let agl: number | null = null, gs: number | null = null;
        if (needsHeight) {
          gs = ground(at);
          agl = gs != null ? (tg as number) + alt - gs : alt;
        }
        const tkFor = (targetAgl: number) => targetAgl + (gs != null ? gs - (tg as number) : 0);
        if (z.kind === "noFly") {
          if (!inside) continue;
          const a2 = agl as number;
          if ((floor == null || a2 >= floor) && (ceiling == null || a2 <= ceiling)) {
            const raise = ceiling != null ? { agl: ceiling + ZONE_MARGIN_M, tk: tkFor(ceiling + ZONE_MARGIN_M) } : null;
            hit("inside", a.index, b.index, at, gs != null ? a2 : null, raise);
          }
        } else if (!inside) {
          hit("outside", a.index, b.index, at, null, null);
        } else if (agl != null) {
          if (ceiling != null && agl > ceiling) hit("aboveCeiling", a.index, b.index, at, gs != null ? agl : null, null);
          else if (floor != null && agl < floor && !fromTakeoff) {
            const target = floor + ZONE_MARGIN_M;
            const raise = ceiling == null || target <= ceiling - ZONE_MARGIN_M ? { agl: target, tk: tkFor(target) } : null;
            hit("belowFloor", a.index, b.index, at, gs != null ? agl : null, raise);
          }
        }
      }
    }
    const c = conflict as ZoneConflict | null;
    if (c) {
      if (raiseOk && Number.isFinite(needAgl)) {
        c.neededAglM = tg != null ? needAgl : null;
        c.neededAboveTakeoffM = needTk;
      }
      c.legs.sort((x, y) => x[0] - y[0] || x[1] - y[1]);
      out.push(c);
    }
  }
  out.sort((x, y) => x.legs[0][0] - y.legs[0][0] || x.fromIndex - y.fromIndex);
  return out;
}

/** A warning about one zone, shaped like an obstacle warning so the same Override and Raise buttons work. */
export type ZoneWarning = Warning & {
  /** "zone:<id>", the override id. */
  obstacleId: string;
  zoneId: string;
  neededAglM: number | null;
  itemIndex?: number;
  raiseToM?: number;
  raiseRef?: "ground" | "takeoff";
};

const spotName = (i: number) => (i < 0 ? "takeoff" : `spot ${i + 1}`);

/** One plain-English warning per zone conflict: danger, or info once overridden. */
export function zoneWarnings(conflicts: ZoneConflict[], zones: PlanZone[], route: RouteWaypoint[] = []): ZoneWarning[] {
  const byId = new Map(zones.map((z) => [z.id, z]));
  const out: ZoneWarning[] = [];
  const overridden: ZoneWarning[] = [];
  for (const c of conflicts) {
    const z = byId.get(c.zoneId);
    if (!z) continue;
    const kindWord = z.kind === "noFly" ? "no-fly zone" : "keep-in zone";
    const label = `your ${kindWord} "${z.name}"`;
    const base: Pick<ZoneWarning, "obstacleId" | "zoneId" | "neededAglM" | "waypoint" | "itemIndex" | "raiseToM" | "raiseRef"> = {
      obstacleId: zoneOverrideId(z.id), zoneId: z.id, neededAglM: c.neededAglM,
    };
    let fromTakeoff = false;
    if (c.toIndex >= 0) {
      base.waypoint = c.toIndex;
      const w = route[c.toIndex];
      if (w) {
        base.itemIndex = w.item;
        fromTakeoff = w.heightRef === "launch" || c.neededAglM == null;
        const need = fromTakeoff ? c.neededAboveTakeoffM : c.neededAglM;
        if (need != null) { base.raiseToM = need; base.raiseRef = fromTakeoff ? "takeoff" : "ground"; }
      }
    }
    if (c.overridden) {
      overridden.push({ ...base, level: "info", text: `You chose to accept ${label} (override). It's still only a planning check.` });
      continue;
    }
    const leg = c.fromIndex >= -1 && c.toIndex >= 0 ? `The leg from ${spotName(c.fromIndex)} to ${spotName(c.toIndex)}` : "";
    const others = c.legs.length - 1;
    const also = others > 0 ? ` ${others} other leg${others === 1 ? " does" : "s do"} too.` : "";
    const hts = z.floorM != null || z.ceilingM != null ? ` (${zoneHeightText(z)} above the ground)` : "";
    let text: string;
    switch (c.reason) {
      case "takeoffInside":
        text = `The takeoff point is inside ${label}${hts}: the climb would pass through it. Move the takeoff point, or override if you've checked it.`;
        break;
      case "takeoffOutside":
        text = `The takeoff point is outside ${label}. Move the takeoff point inside it, or override if you've checked it.`;
        break;
      case "outside":
        text = `${leg} goes outside ${label}.${also} Move the shape or the zone, or override if you've checked it.`;
        break;
      case "aboveCeiling":
        text = `${leg} flies over the ${fmtHeight(z.ceilingM ?? 0)} ceiling of ${label}.${also} Fly lower, or override if you've checked it.`;
        break;
      case "belowFloor":
        text = `${leg} flies under the ${fmtHeight(z.floorM ?? 0)} floor of ${label}${c.droneAglM != null ? `, at ${fmtHeight(c.droneAglM)} above the ground` : ""}.${also} Fly higher, or override if you've checked it.`;
        break;
      default: {
        const at = c.droneAglM != null ? ` at ${fmtHeight(c.droneAglM)} above the ground` : "";
        const fix = z.ceilingM != null
          ? (c.neededAglM != null && c.neededAglM > LEGAL_MAX_AGL_M
            ? `Clearing its ceiling would take ${fmtHeight(Math.ceil(c.neededAglM))}, over the ${fmtHeight(LEGAL_MAX_AGL_M)} legal limit, so move the path or override if you've checked it.`
            : "Fly over its ceiling, move the path, or override if you've checked it.")
          : "Move the path around it, or override if you've checked it.";
        text = `${leg} enters ${label}${hts}${at}.${also} ${fix}`;
      }
    }
    out.push({ ...base, level: "danger", text });
  }
  return [...out, ...overridden];
}

/**
 * The note kept with a zone override (settings.obstacleOverrideNotes["zone:<id>"]): which zone and what the route did there
 * when the pilot accepted it. The phone's review shows it as the planning exception's reason.
 */
export function zoneOverrideNote(c: ZoneConflict, z: PlanZone): string {
  const kind = z.kind === "noFly" ? "No-fly zone" : "Keep-in zone";
  const leg = c.toIndex >= 0 ? `the leg from ${spotName(c.fromIndex)} to ${spotName(c.toIndex)}` : "the route";
  const what: Record<ZoneReason, string> = {
    inside: `${leg} goes inside it`,
    outside: `${leg} goes outside it`,
    belowFloor: `${leg} flies under its ${fmtHeight(z.floorM ?? 0)} floor`,
    aboveCeiling: `${leg} flies over its ${fmtHeight(z.ceilingM ?? 0)} ceiling`,
    takeoffInside: "the takeoff point is inside it",
    takeoffOutside: "the takeoff point is outside it",
  };
  const more = c.legs.length > 1 ? ` (and ${c.legs.length - 1} more leg${c.legs.length === 2 ? "" : "s"})` : "";
  return `${kind} "${z.name.slice(0, 60)}": ${what[c.reason]}${more}`;
}
