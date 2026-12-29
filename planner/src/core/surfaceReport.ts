// The above-obstacles mode around the route builder: options from the mission settings, the state of the obstacle
// heights (like the ground heights report), the exact lines that block saving, the one-line status, and the warnings.
// Pure (no DOM), so it is tested in Node. The heights themselves come from core/surface.ts.
import type { LatLon, MissionSettings, RouteWaypoint, SurfaceSourceInfo, Warning } from "./types";
import type { LidarWireHint } from "./powerLines";
import {
  DEFAULT_GROWTH_M_PER_YEAR, DEFAULT_SURFACE_BUFFER_M, DEFAULT_SURFACE_CLEARANCE_M, SURFACE_LIMITS_TEXT, sourceText,
  type SurfaceHeightsResult, type SurfaceModel, type SurfaceOptions,
} from "./surface";

/** What the lidar loader is doing (ui/surface.ts). */
export type SurfaceLoaderStatus = "idle" | "loading" | "ready" | "partial" | "none" | "offline" | "tooBig";

export interface SurfaceLoaderInfo {
  model: SurfaceModel;
  status: SurfaceLoaderStatus;
  /** Plain words about the last problem, if any. */
  message?: string;
  /** False when some of these points lie in lidar tiles the loader hasn't looked up yet. */
  isFresh?: (points: LatLon[]) => boolean;
  /** "Now", for lidar age (tests pass a fixed year). */
  nowYear?: number;
  /** The point-cloud fallback (core/ept.ts), which fills gaps the height-above-ground tiles leave. */
  fallback?: "idle" | "loading" | "ready" | "failed" | "none";
  /** One line about the fallback for the block reasons, or "". */
  fallbackText?: string;
  /** Lidar wire points near a power line crossing (ui/wireHints.ts), when the pilot looked for them. Display only. */
  wireHint?: (obstacleId: string, at: LatLon) => LidarWireHint | null | undefined;
}

export type SurfaceState = "none" | "loading" | "stale" | "unavailable" | "incomplete" | "ready";

export interface SurfaceReport {
  state: SurfaceState;
  /** One line for the status area, e.g. "Obstacle heights: USGS 3DEP lidar 2018 (8 years old) for 97% · 3% unknown". */
  text: string;
  /** True when a flight file can't be saved because the obstacle heights aren't complete. */
  blocked: boolean;
  /** Exactly what is missing or why it waits, one line each (lidar only; missing ground is in the heights report). */
  blockLines: string[];
  /** Share of looked-up points with no surface data and no assumed height, 0..1. */
  unknownShare: number;
}

/** Mission settings with the above-obstacles defaults filled in. */
export function surfaceSettings(s: MissionSettings): { clearanceM: number; bufferM: number; growthMPerYear: number; assumeUnknownM: number | null } {
  const pos = (v: number | undefined, d: number) => (v != null && Number.isFinite(v) && v >= 0 ? v : d);
  return {
    clearanceM: pos(s.surfaceClearanceM, DEFAULT_SURFACE_CLEARANCE_M),
    bufferM: pos(s.surfaceBufferM, DEFAULT_SURFACE_BUFFER_M),
    growthMPerYear: pos(s.surfaceGrowthMPerYear, DEFAULT_GROWTH_M_PER_YEAR),
    assumeUnknownM: s.surfaceAssumeUnknownM != null && Number.isFinite(s.surfaceAssumeUnknownM) && s.surfaceAssumeUnknownM >= 0 ? s.surfaceAssumeUnknownM : null,
  };
}

/** Options for applySurfaceHeights and friends from the mission settings. */
export function surfaceOptions(s: MissionSettings, nowYear?: number): SurfaceOptions {
  const v = surfaceSettings(s);
  return { clearanceM: v.clearanceM, bufferM: v.bufferM, growthMPerYear: v.growthMPerYear, assumeUnknownM: v.assumeUnknownM, ...(nowYear != null ? { nowYear } : {}) };
}

const ft = (m: number) => `${Math.round(m * 3.28084).toLocaleString("en-US")} ft`;
const ftm = (m: number) => `${ft(m)} (${Math.round(m * 10) / 10} m)`;
const pct = (share: number) => {
  const p = share * 100;
  return p > 0 && p < 1 ? "under 1%" : p > 99 && p < 100 ? "over 99%" : `${Math.round(p)}%`;
};
const spotName = (i: number, n: number) => (i < 0 ? "takeoff" : i >= n ? "takeoff (return home)" : `spot ${i + 1}`);

/**
 * For each spot of the route the surface step was given, its index in the route it returned (which has added spots).
 * Unknown stretches are reported against the route the step was given.
 */
export function surfaceIndexMap(out: RouteWaypoint[]): number[] {
  const map: number[] = [];
  for (const w of out) if (w.added !== "obstacle") map.push(w.index);
  return map;
}

/** Short words for a source in the status line: "USGS 3DEP lidar 2018 (8 years old)". */
function shortSource(s: SurfaceSourceInfo, nowYear: number, assumeM: number | null): string {
  if (s.kind === "assumed") return `assumed obstacles ${ft(assumeM ?? 0)} tall`;
  if (s.kind === "camera") return "camera check";
  if (s.year == null) return "USGS 3DEP lidar (year unknown)";
  const age = Math.max(0, nowYear - s.year);
  return `USGS 3DEP lidar ${s.year} (${age === 0 ? "this year" : `${age} year${age === 1 ? "" : "s"} old`})`;
}

/** "Obstacle heights: USGS 3DEP lidar 2018 (8 years old) for 97% · 3% unknown". */
export function surfaceStatusLine(r: SurfaceHeightsResult, nowYear: number, assumeM: number | null = null): string {
  const parts = r.sources.slice(0, 2).map((s) => `${shortSource(s, nowYear, assumeM)} for ${pct(s.share ?? 0)}`);
  if (r.sources.length > 2) parts.push(`${r.sources.length - 2} more source${r.sources.length === 3 ? "" : "s"}`);
  const unknown = r.samples ? (r.unknown - r.assumed) / r.samples : 0;
  if (unknown > 0) parts.push(`${pct(unknown)} unknown`);
  if (!parts.length) return r.takeoffKnown ? "Obstacle heights: no lidar found for the route" : "Obstacle heights: waiting for the ground height at the takeoff point";
  return `Obstacle heights: ${parts.join(" · ")}`;
}

/**
 * The state of the obstacle heights for the plan and whether a flight file is blocked.
 * `ground` is the ground heights report's state: obstacle heights stand on the ground heights, so they wait with them.
 */
export function surfaceReport(
  hasTakeoff: boolean, route: RouteWaypoint[], r: SurfaceHeightsResult | null, info: SurfaceLoaderInfo | undefined, fresh: boolean,
  groundState: "none" | "loading" | "stale" | "unavailable" | "incomplete" | "ready", settings: MissionSettings,
): SurfaceReport {
  const now = info?.nowYear ?? new Date().getFullYear();
  const status = info?.status ?? "idle";
  const assume = surfaceSettings(settings).assumeUnknownM;
  const unknownShare = r && r.samples ? (r.unknown - r.assumed) / r.samples : 0;
  let state: SurfaceState;
  if (!hasTakeoff || route.length === 0) state = "none";
  else if (status === "loading" || status === "idle" || groundState === "loading" || info?.fallback === "loading") state = "loading";
  else if (status === "tooBig" || (status === "offline" && info?.fallback !== "ready")) state = "unavailable";
  else if (!fresh || groundState === "stale") state = "stale";
  else if (!r || !r.complete) state = "incomplete";
  else state = "ready";

  const lines: string[] = [];
  if (state === "loading" && (status === "loading" || status === "idle")) lines.push("Lidar obstacle heights are still loading.");
  if (state === "loading" && info?.fallback === "loading") lines.push("Gaps in the lidar are being filled from USGS lidar point clouds.");
  if ((state === "unavailable" || state === "incomplete") && info?.fallbackText && (info.fallback === "failed" || info.fallback === "none")) lines.push(info.fallbackText + ".");
  if (state === "stale") lines.push("The plan changed since the lidar was loaded; it is being loaded for the new area.");
  if (state === "unavailable") {
    lines.push(status === "tooBig"
      ? "The plan is too large to load lidar at once. Split it into smaller missions."
      : `The lidar obstacle heights couldn't be loaded${info?.message ? ` (${info.message.replace(/\.$/, "")})` : ""}. No height can be set above the obstacles without them.`);
  }
  if (state === "incomplete" && r && r.takeoffKnown) {
    const missing = r.unknown - r.assumed;
    if (missing > 0) {
      lines.push(`No lidar for ${missing.toLocaleString("en-US")} of ${r.samples.toLocaleString("en-US")} looked-up points, so the obstacle heights there are unknown, not clear.`);
      const map = surfaceIndexMap(r.route);
      const n = r.route.length;
      for (const u of r.unknownStretches.slice(0, 5)) {
        const a = map[u.fromIndex] ?? u.fromIndex, b = map[u.toIndex] ?? u.toIndex;
        lines.push(`Leg from ${spotName(a, n)} to ${spotName(b, n)}: no lidar under ${Math.round(u.unknownM)} of ${Math.round(u.lengthM)} m (near ${u.at.lat.toFixed(5)}, ${u.at.lon.toFixed(5)}).`);
      }
      if (r.unknownStretches.length > 5) lines.push(`${r.unknownStretches.length - 5} more legs have stretches with no lidar.`);
      if (assume == null) lines.push("Set an assumed obstacle height for places without lidar (Mission settings), wait for the lidar to load, or measure heights from the ground instead.");
    }
  }
  if (state === "incomplete" && status === "none" && !lines.length && r?.takeoffKnown) {
    lines.push("No USGS 3DEP lidar covers this area, so the obstacle heights are unknown.");
  }

  let text: string;
  switch (state) {
    case "none": text = "Obstacle heights: waiting for a takeoff point and a route"; break;
    case "loading": text = "Obstacle heights: loading USGS lidar…"; break;
    case "stale": text = "Obstacle heights: out of date (the plan changed; loading lidar for the new area)"; break;
    case "unavailable": text = status === "tooBig" ? "Obstacle heights: unavailable (the plan is too large to load lidar at once)" : "Obstacle heights: unavailable (couldn't load lidar; offline?)"; break;
    default: text = r ? surfaceStatusLine(r, now, assume) : "Obstacle heights: unknown";
  }
  const blocked = route.length > 0 && state !== "ready";
  return { state, text, blocked, blockLines: blocked ? lines : [], unknownShare };
}

/** Warnings for an above-obstacles route. */
export function surfaceWarnings(r: SurfaceHeightsResult, settings: MissionSettings, nowYear: number): Warning[] {
  const out: Warning[] = [];
  const v = surfaceSettings(settings);
  out.push({ level: "caution", text: SURFACE_LIMITS_TEXT });
  const map = surfaceIndexMap(r.route);
  const n = r.route.length;
  for (const u of r.unknownStretches.slice(0, 5)) {
    const a = map[u.fromIndex] ?? u.fromIndex, b = map[u.toIndex] ?? u.toIndex;
    out.push({
      level: "caution", waypoint: b >= 0 && b < n ? b : undefined,
      text: `No lidar under ${Math.round(u.unknownM)} of ${Math.round(u.lengthM)} m of the leg from ${spotName(a, n)} to ${spotName(b, n)} (near ${u.at.lat.toFixed(5)}, ${u.at.lon.toFixed(5)}), so the obstacle heights there are unknown, not clear. The file can't be saved until the lidar loads or you set an assumed height.`,
    });
  }
  if (r.unknownStretches.length > 5) out.push({ level: "caution", text: `${r.unknownStretches.length - 5} more legs have stretches with no lidar.` });
  for (const s of r.sources) {
    if (s.kind !== "lidar" || s.year == null) continue;
    const age = nowYear - s.year;
    if (age > 5) {
      out.push({ level: "caution", text: `The lidar for ${pct(s.share ?? 0)} of the route is from ${s.year} (${age} years old): ${sourceText(s, nowYear)}. Trees have grown and things may have been built since. The growth allowance adds up to ${ftm(r.maxGrowthM)}; look at the site yourself.` });
    }
  }
  if (r.spikes.length) {
    out.push({ level: "caution", waypoint: undefined, text: `${r.spikes.length}${r.spikes.length >= 50 ? "+" : ""} possible lidar spike${r.spikes.length === 1 ? "" : "s"} near the route (a single spot far taller than everything around it, like a bird or noise, or a real mast). They're still used, so heights there may be higher than needed.` });
  }
  if (r.assumed > 0 && v.assumeUnknownM != null) {
    out.push({ level: "caution", text: `No lidar for ${r.assumed.toLocaleString("en-US")} of ${r.samples.toLocaleString("en-US")} looked-up points: obstacles ${ftm(v.assumeUnknownM)} tall are assumed there (your setting). Anything taller there isn't allowed for.` });
  }
  if (r.flatLegs) for (const note of r.notes.filter((x) => /level at its highest/.test(x))) out.push({ level: "caution", text: note });
  if (r.added) out.push({ level: "info", text: `Added ${r.added} spot${r.added === 1 ? "" : "s"} inside legs where the treetops or roofs rise above the straight line between two spots, so every looked-up point keeps the ${ft(v.clearanceM)} clearance.` });
  if (r.cameraRaisedSpots) out.push({ level: "info", text: `The camera check raised ${r.cameraRaisedSpots} spot${r.cameraRaisedSpots === 1 ? "" : "s"} above the lidar's heights.` });
  return out;
}
