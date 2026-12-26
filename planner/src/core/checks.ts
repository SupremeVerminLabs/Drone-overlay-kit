// Checks a pilot can act on, each tied to a place on the map: where the ground data has gaps, where the planned
// heights pass close to (or into) the sampled ground, and where every other warning points. Pure (no DOM), so the
// Checks tab, the save review and the map's "take me there" all read the same list, and it is tested in Node.
// Nothing here sets a safety margin: the clearance threshold is the planner's existing MIN_CLEARANCE_M.
import type { LatLon, RouteWaypoint, Warning } from "./types";
import type { LegClearance, TerrainGaps } from "./heights";
import { MIN_CLEARANCE_M } from "./warnings";

export type CheckLevel = "danger" | "caution" | "info";

/** A place on the map a check points to. */
export interface CheckLocation {
  /** "takeoff", one route spot, a leg between two route spots (from -1 = the takeoff), or nowhere in particular. */
  kind: "takeoff" | "spot" | "leg";
  /** 0-based route index of the spot, or the leg's ends (-1 = takeoff). */
  from: number;
  to: number;
  /** The points to show: one for a spot, the two ends of a leg. */
  points: LatLon[];
}

export interface Check {
  /** Stable for a given route: kind and indexes ("gap:-1:0"). */
  id: string;
  level: CheckLevel;
  /** Short place name: "Launch to spot 1", "Spots 2–3", "Spot 4". */
  where: string;
  /** What kind of check: "terrain gap", "only 24 ft estimated". */
  title: string;
  /** One sentence on what was found. */
  detail: string;
  /** One sentence on what it means for the flight. */
  consequence: string;
  location: CheckLocation | null;
  /** The warning this row came from (other checks), for its own buttons. */
  warning?: Warning;
}

const FT = 3.28084;
const ft = (m: number) => `${Math.round(m * FT)} ft`;

/** "Launch", "Spot 3", "Return home" (index >= n). */
export function spotLabel(i: number, n: number): string {
  if (i < 0) return "Launch";
  if (i >= n) return "Return home";
  return `Spot ${i + 1}`;
}

/** "Launch to spot 1", "Spots 2–3", "Spot 5 to return home". */
export function legLabel(from: number, to: number, n: number): string {
  if (from < 0) return `Launch to spot ${to + 1}`;
  if (to >= n) return `Spot ${from + 1} to return home`;
  if (to === from + 1) return `Spots ${from + 1}–${to + 1}`;
  return `Spot ${from + 1} to spot ${to + 1}`;
}

function pointOf(i: number, route: RouteWaypoint[], takeoff: LatLon | null): LatLon | null {
  if (i < 0) return takeoff;
  const w = route[i] ?? null;
  return w ? { lat: w.lat, lon: w.lon } : null;
}

/** Where a leg is on the map, or null when one of its ends is unknown. */
export function legLocation(from: number, to: number, route: RouteWaypoint[], takeoff: LatLon | null): CheckLocation | null {
  const a = pointOf(from, route, takeoff), b = pointOf(to, route, takeoff);
  if (!a || !b) return null;
  return { kind: "leg", from, to, points: [a, b] };
}

/** Where a spot is on the map (-1 = the takeoff). */
export function spotLocation(i: number, route: RouteWaypoint[], takeoff: LatLon | null): CheckLocation | null {
  const p = pointOf(i, route, takeoff);
  if (!p) return null;
  return i < 0 ? { kind: "takeoff", from: -1, to: -1, points: [p] } : { kind: "spot", from: i, to: i, points: [p] };
}

/**
 * The map place a warning points to. A warning names a spot (waypoint); it is about the leg flown into that spot only
 * when it says so ("The leg from …").
 */
export function warningLocation(w: Warning, route: RouteWaypoint[], takeoff: LatLon | null): CheckLocation | null {
  if (w.waypoint === undefined || !route[w.waypoint]) return null;
  const i = w.waypoint;
  // "The leg from spot 2 to spot 3 …", "The orbit's circle from …": the leg flown into that spot. A spot's own warning
  // ("Spot 2 is … The app will refuse that leg.") stays on the spot.
  const leg = /^the leg\b|\bleg from\b|^the orbit's circle\b/i.test(w.text.trim());
  if (leg && (i > 0 || takeoff)) return legLocation(i - 1, i, route, takeoff);
  return spotLocation(i, route, takeoff);
}

/** Centre and bounding box of a location, for panning and zooming the map. */
export function locationBounds(loc: CheckLocation): { center: LatLon; west: number; south: number; east: number; north: number } {
  const lats = loc.points.map((p) => p.lat), lons = loc.points.map((p) => p.lon);
  const south = Math.min(...lats), north = Math.max(...lats), west = Math.min(...lons), east = Math.max(...lons);
  return { center: { lat: (south + north) / 2, lon: (west + east) / 2 }, west, south, east, north };
}

/**
 * Height checks along the route, in flying order: legs with stretches of no ground data, spots with no ground height,
 * and legs whose lowest sampled point passes under MIN_CLEARANCE_M above the ground (or into it). The takeoff leg
 * starts on the ground, so it only gets the gap and "into the ground" checks.
 */
export function heightChecks(route: RouteWaypoint[], takeoff: LatLon | null, clearances: LegClearance[], gaps: TerrainGaps, terrainFollow: boolean): Check[] {
  const n = route.length;
  const out: Check[] = [];
  if (n === 0) return out;
  // No ground data anywhere (offline, still loading, too big): one row for the whole route instead of one per leg.
  if (gaps.samples > 0 && gaps.missing >= gaps.samples) {
    const points = [...(takeoff ? [takeoff] : []), ...route.map((w) => ({ lat: w.lat, lon: w.lon }))];
    return [{
      id: "gap:all", level: terrainFollow ? "danger" : "caution", where: "Whole route", title: "no ground data",
      detail: "None of the ground heights could be looked up (offline, still loading, or the area is too big).",
      consequence: terrainFollow ? "Heights can't be set against the ground, so a flight file can't be saved yet." : "Clearance along the whole route is unknown.",
      location: { kind: "leg", from: takeoff ? -1 : 0, to: n - 1, points },
    }];
  }
  if (takeoff && !gaps.takeoffKnown) {
    out.push({
      id: "gap:takeoff", level: terrainFollow ? "danger" : "caution", where: "Launch", title: "no ground height",
      detail: "The takeoff point has no ground height.",
      consequence: terrainFollow ? "No height can be set against the ground, so a flight file can't be saved yet." : "Clearance along the route is unknown.",
      location: spotLocation(-1, route, takeoff),
    });
  }
  const missing = new Set(gaps.missingSpots);
  for (const c of clearances) {
    const loc = legLocation(c.fromIndex, c.toIndex, route, takeoff);
    const where = legLabel(c.fromIndex, c.toIndex, n);
    const unsampledM = c.unsampled.reduce((s, [a, b]) => s + (b - a), 0);
    if (c.interiorMissing > 0 && unsampledM >= 1) {
      const all = c.interiorMissing >= c.interiorSamples && c.interiorSamples > 0;
      out.push({
        id: `gap:${c.fromIndex}:${c.toIndex}`, level: "caution", where, title: "terrain gap",
        detail: c.fromIndex < 0 ? "Missing samples after launch." : all && c.endpointsKnown ? "No samples between the spots." : `No ground data under ${ft(unsampledM)} of ${ft(c.lengthM)}.`,
        consequence: all && c.endpointsKnown
          ? "Both ends have data. The ground between them is unknown."
          : "Part of this leg has no terrain data. Clearance there is unknown.",
        location: loc,
      });
    }
    if (c.minClearanceM != null && c.minClearanceM < 0) {
      out.push({
        id: `ground:${c.fromIndex}:${c.toIndex}`, level: "danger", where, title: "into the ground",
        detail: `Planned heights pass ${ft(-c.minClearanceM)} below the sampled ground.`,
        consequence: "The drone would fly into the hillside on this leg. Fly higher or add a spot to go over.",
        location: { kind: "leg", from: c.fromIndex, to: c.toIndex, points: loc ? loc.points : [c.at] },
      });
    } else if (c.fromIndex !== -1 && c.minClearanceM != null && c.minClearanceM < MIN_CLEARANCE_M) {
      out.push({
        id: `low:${c.fromIndex}:${c.toIndex}`, level: "caution", where, title: `only ${ft(c.minClearanceM)} estimated`,
        detail: `Below the ${ft(MIN_CLEARANCE_M)} review threshold at the lowest sampled point.`,
        consequence: `Estimated clearance is ${ft(c.minClearanceM)}, ${ft(MIN_CLEARANCE_M - c.minClearanceM)} under the threshold. Trees, wires and buildings are not in the ground data.`,
        location: { kind: "leg", from: c.fromIndex, to: c.toIndex, points: loc ? loc.points : [c.at] },
      });
    }
    if (missing.has(c.toIndex)) {
      missing.delete(c.toIndex);
      out.push({
        id: `spot:${c.toIndex}`, level: terrainFollow ? "danger" : "caution", where: spotLabel(c.toIndex, n), title: "no ground height",
        detail: "This spot has no ground height.",
        consequence: terrainFollow ? "Its height can't be set against the ground, so a flight file can't be saved yet." : "Clearance at this spot is unknown.",
        location: spotLocation(c.toIndex, route, takeoff),
      });
    }
  }
  for (const i of missing) {
    out.push({
      id: `spot:${i}`, level: terrainFollow ? "danger" : "caution", where: spotLabel(i, n), title: "no ground height",
      detail: "This spot has no ground height.",
      consequence: terrainFollow ? "Its height can't be set against the ground, so a flight file can't be saved yet." : "Clearance at this spot is unknown.",
      location: spotLocation(i, route, takeoff),
    });
  }
  return out;
}

/** The first sentence of a warning (its finding) and the rest (what it means), for a two-line row. */
export function splitWarning(text: string): { detail: string; consequence: string } {
  const m = /^(.+?[.!?])(\s+)(.+)$/s.exec(text.trim());
  if (!m) return { detail: text.trim(), consequence: "" };
  return { detail: m[1], consequence: m[3] };
}

/**
 * Every other warning as a check row (warnings already covered by heightChecks are tagged kind "height" and skipped).
 * Info lines are dropped unless includeInfo is set.
 */
export function warningChecks(warnings: Warning[], route: RouteWaypoint[], takeoff: LatLon | null, includeInfo = false): Check[] {
  const n = route.length;
  return warnings
    .filter((w) => w.kind !== "height" && (includeInfo || w.level !== "info"))
    .map((w, k) => {
      const location = warningLocation(w, route, takeoff);
      const where = !location ? "Mission" : location.kind === "leg" ? legLabel(location.from, location.to, n) : spotLabel(location.from, n);
      const { detail, consequence } = splitWarning(w.text);
      return { id: `w:${k}`, level: w.level, where, title: "", detail, consequence, location, warning: w };
    });
}

/** Counts that the summary badge and the Review button show. */
export function countIssues(checks: Check[]): { danger: number; caution: number; total: number } {
  const danger = checks.filter((c) => c.level === "danger").length;
  const caution = checks.filter((c) => c.level === "caution").length;
  return { danger, caution, total: danger + caution };
}
