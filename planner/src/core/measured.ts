// Buildings, power lines and towers whose height the pilot set by hand in the 3D view. Saved in the plan file's
// top-level `measured` with their shape, and checked like any known obstacle: each replaces the loaded obstacle with
// the same id (so a measured power line wins over OpenStreetMap's assumed height) or is added when none is loaded,
// even with the obstacle check offline. They never change the route's heights by themselves.
import type { LatLon } from "./types";
import type { Obstacle, ObstacleGeometry, ObstacleKind } from "./obstacleTypes";

export interface Measured {
  /** The id of the obstacle or building it was set on, e.g. "osm:way/123". */
  id: string;
  kind: ObstacleKind;
  name: string;
  /** Height above its own ground, metres. */
  heightM: number;
  geometry: ObstacleGeometry;
}

export const MAX_MEASURED = 500;
const MAX_POINTS = 500;
export const MIN_MEASURED_M = 1, MAX_MEASURED_M = 600;
const KINDS: ObstacleKind[] = ["powerline", "tower", "building", "wind", "aerialway", "other"];

const isLatLon = (v: unknown): v is LatLon => {
  const o = v as LatLon;
  return !!o && Number.isFinite(o.lat) && Number.isFinite(o.lon) && Math.abs(o.lat) <= 90 && Math.abs(o.lon) <= 180;
};
const pts = (v: unknown, min: number): LatLon[] | null => {
  if (!Array.isArray(v)) return null;
  const out = v.filter(isLatLon).slice(0, MAX_POINTS).map((p) => ({ lat: p.lat, lon: p.lon }));
  return out.length >= min ? out : null;
};

function geometry(v: unknown): ObstacleGeometry | null {
  const g = v as Record<string, unknown> | null;
  if (!g || typeof g !== "object") return null;
  if (g.type === "point" && isLatLon(g.p)) return { type: "point", p: { lat: g.p.lat, lon: g.p.lon } };
  const line = g.type === "line" ? pts(g.pts, 2) : null;
  if (line) return { type: "line", pts: line };
  const ring = g.type === "polygon" ? pts(g.ring, 3) : null;
  return ring ? { type: "polygon", ring } : null;
}

/** One entry with its numbers kept inside the limits, or null when it can't be used. */
export function makeMeasured(id: string, kind: ObstacleKind, name: string, heightM: number, g: ObstacleGeometry): Measured | null {
  const geo = geometry(g);
  if (!geo || !id || !KINDS.includes(kind) || !Number.isFinite(heightM)) return null;
  const h = Math.min(MAX_MEASURED_M, Math.max(MIN_MEASURED_M, heightM));
  return { id: id.slice(0, 80), kind, name: (name.trim() || "Obstacle").slice(0, 80), heightM: Math.round(h * 10) / 10, geometry: geo };
}

/** Entries from saved JSON (the file's `measured`, or the autosave). A damaged entry is dropped, never the whole file. */
export function parseMeasured(v: unknown): Measured[] {
  if (!Array.isArray(v)) return [];
  const out: Measured[] = [];
  for (const m of v.slice(0, MAX_MEASURED)) {
    const o = (m ?? {}) as Record<string, unknown>;
    const e = typeof o.id === "string" && typeof o.kind === "string" && typeof o.heightM === "number"
      ? makeMeasured(o.id, o.kind as ObstacleKind, typeof o.name === "string" ? o.name : "", o.heightM, o.geometry as ObstacleGeometry)
      : null;
    if (e && !out.some((x) => x.id === e.id)) out.push(e);
  }
  return out;
}

/** The loaded obstacles with the pilot's heights in place, and any measured one that isn't loaded added. */
export function withMeasured(loaded: Obstacle[], measured: Measured[] | undefined): Obstacle[] {
  if (!measured?.length) return loaded;
  const mine = new Map(measured.map((m) => [m.id, m]));
  const as = (m: Measured): Obstacle => ({
    id: m.id, source: "you", kind: m.kind, name: `${m.name}, height set by you`, heightM: m.heightM, heightKnown: true, geometry: m.geometry,
  });
  const out = loaded.map((o) => (mine.has(o.id) ? as(mine.get(o.id)!) : o));
  for (const m of measured) if (!loaded.some((o) => o.id === m.id)) out.push(as(m));
  return out;
}
