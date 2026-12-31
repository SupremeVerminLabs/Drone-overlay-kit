// Known obstacles from OpenStreetMap, fetched through the Overpass API: power lines and their towers, radio and cell
// towers, masts, chimneys, water towers, cranes, wind turbines, ski lifts and cable cars, and tall buildings.
// This file only builds the query text and reads the answer; the app does the actual download.
import type { LatLon } from "./types";
import type { BBox } from "./geo";
import type { Obstacle, ObstacleGeometry, ObstacleKind } from "./obstacleTypes";
import type { RoofTags } from "./roofs";

/** The public Overpass server. Free to use for small areas; it asks for no key. */
export const OVERPASS_URL = "https://overpass-api.de/api/interpreter";

/** Buildings lower than this are left out: a drone flying a mission is well above them anyway. */
export const MIN_BUILDING_HEIGHT_M = 15;

/** Height of one building floor, and of a roof when the map gives no roof height, metres. */
export const FLOOR_HEIGHT_M = 3;
export const ROOF_HEIGHT_M = 2;

/** Heights used when the map has none, metres. These lean high on purpose. */
export const OSM_DEFAULT_HEIGHTS_M = {
  powerLine: 25,
  /** Big transmission lines (220 kV and up) hang from taller towers. */
  powerLineHighVoltage: 40,
  /** 345 kV and up. */
  powerLineExtraHighVoltage: 50,
  minorLine: 12,
  powerTower: 30,
  mast: 60,
  communicationsTower: 60,
  chimney: 30,
  waterTower: 35,
  crane: 40,
  tower: 30,
  windTurbine: 120,
  aerialway: 15,
} as const;

const MAN_MADE = ["tower", "mast", "communications_tower", "chimney", "water_tower", "crane"];

/**
 * The Overpass QL text that asks for every obstacle inside the box. One query, answered as JSON, with each way's
 * shape included ("out tags geom"), so no second download is needed.
 */
export function overpassQuery(b: BBox): string {
  const f = (n: number) => n.toFixed(6);
  const box = `${f(b.south)},${f(b.west)},${f(b.north)},${f(b.east)}`;
  const mm = `"man_made"~"^(${MAN_MADE.join("|")})$"`;
  return [
    `[out:json][timeout:25][bbox:${box}];`,
    "(",
    '  way["power"~"^(line|minor_line)$"];',
    '  node["power"="tower"];',
    `  node[${mm}];`,
    `  way[${mm}];`,
    '  node["power"="generator"]["generator:source"="wind"];',
    '  way["aerialway"];',
    '  way["building"]["height"];',
    '  way["building"]["building:levels"];',
    '  way["building"]["min_height"];',
    '  relation["building"]["height"];',
    '  relation["building"]["building:levels"];',
    '  relation["building"]["min_height"];',
    ");",
    "out tags geom;",
  ].join("\n");
}

const FT = 0.3048;

/** One height value: "12", "12 m", "12.5m", "40'", "40 ft", "40'6\"". Null for anything else. */
function oneHeight(s: string): number | null {
  const t = s.trim().replace(/^(~|ca\.?|approx\.?|about)\s*/, "");
  const ftIn = /^(\d+(?:\.\d+)?)\s*'\s*(\d+(?:\.\d+)?)\s*(?:"|'')?$/.exec(t);
  if (ftIn) return Number(ftIn[1]) * FT + Number(ftIn[2]) * 0.0254;
  const m = /^(\d+(?:\.\d+)?|\.\d+)\s*(m|meters?|metres?|ft|feet|foot|'|)$/.exec(t);
  if (!m) return null;
  const v = Number(m[1]);
  if (!Number.isFinite(v)) return null;
  const unit = m[2];
  return unit === "ft" || unit === "feet" || unit === "foot" || unit === "'" ? v * FT : v;
}

/**
 * Reads an OpenStreetMap height tag into metres. Takes "12", "12 m", "40'", "40 ft", "12.5", and ranges or lists such
 * as "10-12" or "10;12" (the largest wins). Returns null for junk, zero, or anything over 1000 m.
 */
export function parseOsmHeightM(raw: unknown): number | null {
  if (typeof raw === "number") return Number.isFinite(raw) && raw > 0 && raw <= 1000 ? raw : null;
  if (typeof raw !== "string") return null;
  const s = raw.trim().toLowerCase().replace(/(\d),(\d)/g, "$1.$2");
  if (s === "" || s.startsWith("-")) return null;
  const parts = s.split(/\s*(?:;|–|—|\bto\b|-(?=\s*\d))\s*/).filter((p) => p !== "");
  let best: number | null = null;
  for (const p of parts) {
    const v = oneHeight(p);
    if (v == null) return null;
    if (best == null || v > best) best = v;
  }
  return best != null && best > 0 && best <= 1000 ? best : null;
}

/** Highest voltage on a power line in kilovolts ("115000;69000" gives 115), or null. */
export function parseVoltageKv(raw: unknown): number | null {
  if (typeof raw !== "string" && typeof raw !== "number") return null;
  let best: number | null = null;
  for (const p of String(raw).split(/[;,]/)) {
    const m = /^\s*(\d+(?:\.\d+)?)\s*(kv)?\s*$/i.exec(p);
    if (!m) continue;
    let v = Number(m[1]);
    if (!m[2] && v >= 1000) v /= 1000;
    if (Number.isFinite(v) && v > 0 && (best == null || v > best)) best = v;
  }
  return best;
}

type Tags = Record<string, string>;

interface Classified {
  kind: ObstacleKind;
  label: string;
  /** Extra words in the brackets after the label, e.g. "115 kV". */
  detail?: string;
  heightM: number;
  heightKnown: boolean;
  /** Buildings and man-made areas are read as shapes when their way is closed. */
  area: boolean;
  /** Power lines: highest voltage in kV, and whether OSM calls it a minor line (keep-out bubble, core/powerLineBubble.ts). */
  voltageKv?: number;
  minorLine?: boolean;
}

function heightTag(t: Tags): number | null {
  return parseOsmHeightM(t["height"]) ?? parseOsmHeightM(t["est_height"]);
}

function classify(t: Tags, isNode: boolean): Classified | null {
  const D = OSM_DEFAULT_HEIGHTS_M;
  const h = heightTag(t);
  const withH = (kind: ObstacleKind, label: string, def: number, area: boolean, detail?: string): Classified =>
    h != null ? { kind, label, detail, heightM: h, heightKnown: true, area } : { kind, label, detail, heightM: def, heightKnown: false, area };

  if (t["power"] === "line" || t["power"] === "minor_line") {
    if (isNode) return null;
    const kv = parseVoltageKv(t["voltage"]);
    const minor = t["power"] === "minor_line";
    const def = minor ? D.minorLine : kv != null && kv >= 345 ? D.powerLineExtraHighVoltage : kv != null && kv >= 220 ? D.powerLineHighVoltage : D.powerLine;
    const detail = kv != null ? `${Math.round(kv * 10) / 10} kV` : undefined;
    return { ...withH("powerline", "Power line", def, false, detail), ...(kv != null ? { voltageKv: kv } : {}), ...(minor ? { minorLine: true } : {}) };
  }
  if (t["power"] === "tower") return withH("tower", "Power line tower", D.powerTower, false);
  if (t["power"] === "generator" && t["generator:source"] === "wind") {
    if (h != null) return { kind: "wind", label: "Wind turbine", heightM: h, heightKnown: true, area: false };
    const hub = parseOsmHeightM(t["height:hub"]);
    const rotor = parseOsmHeightM(t["rotor:diameter"]);
    if (hub != null && rotor != null) return { kind: "wind", label: "Wind turbine", heightM: hub + rotor / 2, heightKnown: true, area: false };
    // Only the hub height: blades reach well above it, so assume a generous rotor.
    const def = hub != null ? Math.max(D.windTurbine, hub + 40) : D.windTurbine;
    return { kind: "wind", label: "Wind turbine", heightM: def, heightKnown: false, area: false };
  }
  const mm = t["man_made"];
  if (mm && MAN_MADE.includes(mm)) {
    const tt = t["tower:type"];
    switch (mm) {
      case "tower":
        if (tt === "communication") return withH("tower", "Cell tower", D.communicationsTower, true);
        if (tt === "observation") return withH("tower", "Observation tower", D.tower, true);
        if (tt === "cooling") return withH("tower", "Cooling tower", D.tower, true);
        if (tt === "lighting") return withH("tower", "Light tower", D.tower, true);
        return withH("tower", "Tower", D.tower, true);
      case "mast":
        return withH("tower", tt === "communication" ? "Radio mast" : "Mast", D.mast, true);
      case "communications_tower":
        return withH("tower", "Communications tower", D.communicationsTower, true);
      case "chimney":
        return withH("other", "Chimney", D.chimney, true);
      case "water_tower":
        return withH("other", "Water tower", D.waterTower, true);
      case "crane":
        return withH("other", "Crane", D.crane, true);
    }
  }
  const aw = t["aerialway"];
  if (aw && !isNode && aw !== "station" && aw !== "pylon" && aw !== "no") {
    const labels: Record<string, string> = {
      cable_car: "Cable car", gondola: "Gondola", chair_lift: "Chair lift", mixed_lift: "Ski lift", drag_lift: "Drag lift",
      t_bar: "T-bar lift", j_bar: "J-bar lift", platter: "Platter lift", rope_tow: "Rope tow", zip_line: "Zip line",
      goods: "Cargo cable",
    };
    return withH("aerialway", labels[aw] ?? "Aerial lift", D.aerialway, false);
  }
  const b = t["building"];
  if (b && b !== "no") {
    const levels = parseOsmHeightM(t["building:levels"]);
    if (h != null) return { kind: "building", label: "Building", detail: `${Math.round(h)} m tall`, heightM: h, heightKnown: true, area: true };
    if (levels != null) {
      const floors = Math.round(levels);
      const roof = parseOsmHeightM(t["roof:height"]) ?? ROOF_HEIGHT_M;
      // Counted from floors, so it's an estimate, not a measured height.
      return { kind: "building", label: `Building, ${floors} floor${floors === 1 ? "" : "s"}`, heightM: levels * FLOOR_HEIGHT_M + roof, heightKnown: false, area: true };
    }
    const minH = parseOsmHeightM(t["min_height"]);
    if (minH != null) return { kind: "building", label: "Building part", heightM: minH + FLOOR_HEIGHT_M, heightKnown: false, area: true };
    return null;
  }
  return null;
}

function toPoint(v: unknown): LatLon | null {
  if (!v || typeof v !== "object") return null;
  const o = v as { lat?: unknown; lon?: unknown };
  const lat = Number(o.lat);
  const lon = Number(o.lon);
  if (typeof o.lat !== "number" && typeof o.lat !== "string") return null;
  if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) return null;
  return { lat, lon };
}

function toPoints(arr: unknown): LatLon[] {
  if (!Array.isArray(arr)) return [];
  const out: LatLon[] = [];
  for (const v of arr) {
    const p = toPoint(v);
    if (p) out.push(p);
  }
  return out;
}

function isClosed(pts: LatLon[]): boolean {
  if (pts.length < 4) return false;
  const a = pts[0];
  const b = pts[pts.length - 1];
  return Math.abs(a.lat - b.lat) < 1e-9 && Math.abs(a.lon - b.lon) < 1e-9;
}

export function geometryOf(el: Record<string, unknown>, area: boolean): ObstacleGeometry | null {
  if (el.type === "node") {
    const p = toPoint(el);
    return p ? { type: "point", p } : null;
  }
  let pts: LatLon[] = [];
  if (el.type === "way") pts = toPoints(el.geometry);
  else if (el.type === "relation" && Array.isArray(el.members)) {
    const members = el.members as Array<Record<string, unknown>>;
    const outer = members.find((m) => m && m.type === "way" && m.role === "outer" && toPoints(m.geometry).length >= 3)
      ?? members.find((m) => m && m.type === "way" && toPoints(m.geometry).length >= 3);
    if (outer) pts = toPoints(outer.geometry);
    if (pts.length >= 3) return { type: "polygon", ring: dropClosing(pts) };
    return null;
  }
  if (pts.length === 0) return null;
  if (pts.length === 1) return { type: "point", p: pts[0] };
  if (area && isClosed(pts)) return { type: "polygon", ring: dropClosing(pts) };
  if (area && pts.length >= 3 && el.type === "way" && "building" in ((el.tags as Tags) ?? {})) return { type: "polygon", ring: dropClosing(pts) };
  return { type: "line", pts };
}

function dropClosing(pts: LatLon[]): LatLon[] {
  return isClosed(pts) ? pts.slice(0, -1) : pts;
}

/**
 * Turns an Overpass JSON answer into obstacles. Ids look like "osm:node/123", "osm:way/123" or "osm:relation/123".
 * Anything it can't read (no position, no tags, a short building) is skipped rather than failing the whole answer.
 */
export function parseOverpass(json: unknown): Obstacle[] {
  const elements = json && typeof json === "object" ? (json as { elements?: unknown }).elements : null;
  if (!Array.isArray(elements)) return [];
  const out: Obstacle[] = [];
  const seen = new Set<string>();
  for (const raw of elements) {
    if (!raw || typeof raw !== "object") continue;
    const el = raw as Record<string, unknown>;
    const type = el.type;
    if (type !== "node" && type !== "way" && type !== "relation") continue;
    if (el.id == null) continue;
    const id = `osm:${type}/${String(el.id)}`;
    if (seen.has(id)) continue;
    const tagsRaw = el.tags;
    if (!tagsRaw || typeof tagsRaw !== "object") continue;
    const tags: Tags = {};
    for (const [k, v] of Object.entries(tagsRaw as Record<string, unknown>)) if (typeof v === "string" || typeof v === "number") tags[k] = String(v);
    const c = classify(tags, type === "node");
    if (!c) continue;
    if (c.kind === "building" && c.heightM < MIN_BUILDING_HEIGHT_M) continue;
    const geometry = geometryOf(el, c.area || c.kind === "building");
    if (!geometry) continue;
    const details = [c.detail, tags["name"]?.trim()].filter((d): d is string => !!d);
    const name = details.length ? `${c.label} (${details.join(", ")})` : c.label;
    seen.add(id);
    out.push({
      id, source: "osm", kind: c.kind, name, heightM: c.heightM, heightKnown: c.heightKnown, geometry,
      ...(c.voltageKv != null ? { voltageKv: c.voltageKv } : {}), ...(c.minorLine ? { minorLine: true } : {}),
    });
  }
  return out;
}

// ---------- every building footprint, for the 3D view (heights come from lidar there) ----------

/** The 3D view asks for building footprints over at most this much, degrees each way (about 5 km). */
export const MAX_BUILDINGS_SPAN_DEG = 0.05;
export const MAX_BUILDINGS = 3000;

export interface Footprint {
  id: string;
  ring: LatLon[];
  /** Height from the map's own tags (height, or floors), metres, or null. */
  mapHeightM: number | null;
  /** True when mapHeightM came from a height tag, false when counted from floors. */
  mapHeightKnown: boolean;
  name: string;
  /** The map's roof tags, for drawing the roof's shape in the 3D view (core/roofs.ts). */
  roof?: RoofTags;
}

/** Every building outline in the box (no heights needed). */
export function overpassBuildingsQuery(b: BBox): string {
  const f = (n: number) => n.toFixed(6);
  return [`[out:json][timeout:25][bbox:${f(b.south)},${f(b.west)},${f(b.north)},${f(b.east)}];`, '(way["building"];relation["building"];);', "out tags geom;"].join("\n");
}

/** Building outlines from an Overpass answer, at most MAX_BUILDINGS. Anything unreadable is skipped. */
export function parseBuildings(json: unknown): Footprint[] {
  const elements = json && typeof json === "object" ? (json as { elements?: unknown }).elements : null;
  if (!Array.isArray(elements)) return [];
  const out: Footprint[] = [];
  const seen = new Set<string>();
  for (const raw of elements) {
    if (out.length >= MAX_BUILDINGS) break;
    if (!raw || typeof raw !== "object") continue;
    const el = raw as Record<string, unknown>;
    if ((el.type !== "way" && el.type !== "relation") || el.id == null) continue;
    const id = `osm:${el.type}/${String(el.id)}`;
    const tags = (el.tags && typeof el.tags === "object" ? el.tags : {}) as Record<string, unknown>;
    if (seen.has(id) || !tags.building || tags.building === "no") continue;
    const g = geometryOf(el, true);
    if (!g || g.type !== "polygon" || g.ring.length < 3) continue;
    const h = parseOsmHeightM(tags.height);
    const levels = parseOsmHeightM(tags["building:levels"]);
    const mapHeightM = h ?? (levels != null ? levels * FLOOR_HEIGHT_M + (parseOsmHeightM(tags["roof:height"]) ?? ROOF_HEIGHT_M) : null);
    seen.add(id);
    const roof: RoofTags = { building: String(tags.building) };
    if (typeof tags["roof:shape"] === "string") roof.shape = tags["roof:shape"].trim().toLowerCase();
    const rh = parseOsmHeightM(tags["roof:height"]);
    if (rh != null) roof.heightM = rh;
    if (tags["roof:orientation"] === "across") roof.across = true;
    out.push({ id, ring: g.ring, mapHeightM, mapHeightKnown: h != null, roof, name: typeof tags.name === "string" && tags.name.trim() ? tags.name.trim().slice(0, 80) : "Building" });
  }
  return out;
}
