// US airspace from the FAA's free public map services (ArcGIS, no key), shown for awareness only.
//
// Two layers:
// - UAS Facility Map: a grid of cells around controlled airports. Each cell's CEILING is the highest height above
//   ground (feet) that automatic LAANC approval can grant there; 0 means no automatic approval.
// - National Security UAS Flight Restrictions: places (military bases and the like) where drones may not fly.
//
// This is not a substitute for B4UFLY or a LAANC provider, and it doesn't cover TFRs. DJI's own fly zones are checked
// by the drone app.
import { pointInPolygon } from "./geo";
import type { BBox } from "./geo";
import type { LatLon, RouteWaypoint, Warning } from "./types";

export const FAA_FACILITY_MAP_URL =
  "https://services6.arcgis.com/ssFJjBXIUyZDrSYZ/arcgis/rest/services/FAA_UAS_FacilityMap_Data/FeatureServer/0/query";
export const FAA_SECURITY_URL =
  "https://services6.arcgis.com/ssFJjBXIUyZDrSYZ/arcgis/rest/services/DoD_Mar_13/FeatureServer/0/query";

export const DISCLAIMER =
  "Airspace shown from FAA public data for awareness only. Check B4UFLY or a LAANC provider before every flight. DJI's own fly zones are checked by the drone app.";

const M_TO_FT = 3.28084;

/** One airspace area to draw and check against. */
export interface Zone {
  kind: "laanc" | "security";
  name: string;
  /** Feet above ground: for LAANC the most automatic approval can grant; for security the restriction's top. */
  ceilingFt: number | null;
  /** Outer edges only. A spot inside any ring is inside the zone. */
  rings: LatLon[][];
  /** A short plain-English line for a map popup. */
  detail: string;
}

/** The query web address for features touching a bounding box, returned as GeoJSON in lat/lon. */
export function airspaceQueryUrl(base: string, bb: BBox): string {
  const f = (n: number) => Number(n.toFixed(6)).toString();
  const geometry = [bb.west, bb.south, bb.east, bb.north].map(f).join(",");
  return (
    `${base}?where=1%3D1&geometry=${geometry}&geometryType=esriGeometryEnvelope&inSR=4326` +
    `&spatialRel=esriSpatialRelIntersects&outFields=*&outSR=4326&f=geojson&resultRecordCount=2000`
  );
}

type Rec = Record<string, unknown>;
const isRec = (v: unknown): v is Rec => typeof v === "object" && v !== null && !Array.isArray(v);

/** A number from a field that may be a number, a numeric string, or missing. */
function toNum(v: unknown): number | null {
  if (typeof v === "number" && Number.isFinite(v)) return v;
  if (typeof v === "string" && v.trim() !== "" && Number.isFinite(Number(v))) return Number(v);
  return null;
}
const toStr = (v: unknown) => (typeof v === "string" ? v.trim() : typeof v === "number" ? String(v) : "");

/** GeoJSON [lon, lat] pairs to LatLon, dropping anything that isn't a valid coordinate. */
function ring(coords: unknown): LatLon[] {
  if (!Array.isArray(coords)) return [];
  const out: LatLon[] = [];
  for (const c of coords) {
    if (!Array.isArray(c)) continue;
    const lon = toNum(c[0]), lat = toNum(c[1]);
    if (lon === null || lat === null || Math.abs(lat) > 90 || Math.abs(lon) > 180) continue;
    out.push({ lat, lon });
  }
  return out;
}

/** Outer rings of a Polygon or MultiPolygon geometry. */
function outerRings(geom: unknown): LatLon[][] {
  if (!isRec(geom) || !Array.isArray(geom.coordinates)) return [];
  const polys = geom.type === "Polygon" ? [geom.coordinates] : geom.type === "MultiPolygon" ? geom.coordinates : [];
  const out: LatLon[][] = [];
  for (const poly of polys) {
    if (!Array.isArray(poly)) continue;
    const r = ring(poly[0]);
    if (r.length >= 3) out.push(r);
  }
  return out;
}

function features(geojson: unknown): { props: Rec; rings: LatLon[][] }[] {
  if (!isRec(geojson) || !Array.isArray(geojson.features)) return [];
  const out: { props: Rec; rings: LatLon[][] }[] = [];
  for (const f of geojson.features) {
    if (!isRec(f)) continue;
    const rings = outerRings(f.geometry);
    if (rings.length) out.push({ props: isRec(f.properties) ? f.properties : {}, rings });
  }
  return out;
}

/** Reads the FAA UAS Facility Map query result (LAANC grid cells). */
export function parseFacilityMap(geojson: unknown): Zone[] {
  return features(geojson).map(({ props, rings }) => {
    const airport = toStr(props.APT1_NAME);
    const id = toStr(props.APT1_FAAID);
    const name = airport ? (id ? `${airport} (${id})` : airport) : id || "a controlled airport";
    const ceilingFt = toNum(props.CEILING);
    const cls = toStr(props.AIRSPACE_1);
    const laanc = toStr(props.APT1_LAANC);
    const parts = [
      cls ? `Class ${cls.replace(/^class\s*/i, "")} airspace near ${name}.` : `Controlled airspace near ${name}.`,
      ceilingFt === null ? "LAANC ceiling unknown." : ceilingFt === 0 ? "No automatic LAANC approval here (0 ft)." : `LAANC can approve up to ${ceilingFt} ft here.`,
    ];
    if (laanc && /^(0|no|false|n)$/i.test(laanc)) parts.push("This airport is not on LAANC.");
    return { kind: "laanc" as const, name, ceilingFt, rings, detail: parts.join(" ") };
  });
}

/** Reads the National Security UAS Flight Restrictions query result. */
export function parseSecurity(geojson: unknown): Zone[] {
  return features(geojson).map(({ props, rings }) => {
    const facility = toStr(props.Facility);
    const base = toStr(props.Base);
    const name = facility && base && base !== facility ? `${facility} (${base})` : facility || base || "a restricted site";
    const ceilingFt = toNum(props.Ceiling);
    const floor = toStr(props.Floor);
    const parts = [`National security flight restriction: ${name}.`];
    const reason = toStr(props.Reason);
    if (reason) parts.push(reason.endsWith(".") ? reason : `${reason}.`);
    if (floor || ceilingFt !== null) parts.push(`From ${floor || "the ground"} up to ${ceilingFt !== null ? `${ceilingFt} ft` : "an unknown height"}.`);
    const state = toStr(props.State);
    if (state) parts.push(`State: ${state}.`);
    return { kind: "security" as const, name, ceilingFt, rings, detail: parts.join(" ") };
  });
}

interface Prepared { zone: Zone; boxes: { w: number; s: number; e: number; n: number }[] }

function prepare(z: Zone): Prepared {
  return {
    zone: z,
    boxes: z.rings.map((r) => {
      let w = Infinity, s = Infinity, e = -Infinity, n = -Infinity;
      for (const p of r) { w = Math.min(w, p.lon); e = Math.max(e, p.lon); s = Math.min(s, p.lat); n = Math.max(n, p.lat); }
      return { w, s, e, n };
    }),
  };
}

function inside(p: LatLon, z: Prepared): boolean {
  return z.zone.rings.some((r, i) => {
    const b = z.boxes[i];
    return p.lat >= b.s && p.lat <= b.n && p.lon >= b.w && p.lon <= b.e && pointInPolygon(p, r);
  });
}

/** "Waypoint 3", "Waypoints 3, 5 and 8", "12 waypoints (3 to 40)", with "The takeoff point" in front when it applies. */
function describeSpots(takeoff: boolean, wps: number[]): { text: string; plural: boolean } {
  const nums = wps.map((i) => i + 1);
  let wpText = "";
  if (nums.length === 1) wpText = `waypoint ${nums[0]}`;
  else if (nums.length > 1 && nums.length <= 4) wpText = `waypoints ${nums.slice(0, -1).join(", ")} and ${nums[nums.length - 1]}`;
  else if (nums.length > 4) wpText = `${nums.length} waypoints (${nums[0]} to ${nums[nums.length - 1]})`;
  const phrase = takeoff ? (wpText ? `The takeoff point and ${wpText}` : "The takeoff point") : wpText;
  return { text: phrase.charAt(0).toUpperCase() + phrase.slice(1), plural: (takeoff ? 1 : 0) + nums.length > 1 };
}

/**
 * Checks the takeoff point and every waypoint against the airspace zones. Gives one line per zone (one per airport
 * for LAANC grid cells), not one per waypoint. Waypoints are numbered from 1 in the text, as on the map.
 */
export function checkRoute(route: RouteWaypoint[], takeoff: LatLon | null, zones: Zone[]): Warning[] {
  const warnings: Warning[] = [];
  const prepared = zones.map(prepare);

  // National security restrictions: one danger line per named restriction.
  const security = new Map<string, { takeoff: boolean; wps: number[] }>();
  // LAANC: grouped by airport; track the lowest ceiling hit and the worst waypoint over its own cell's ceiling.
  interface LaancHit { takeoff: boolean; wps: Set<number>; minCeil: number | null; worst: { wp: number; aglFt: number; ceil: number } | null }
  const laanc = new Map<string, LaancHit>();

  const visit = (p: LatLon, wpIndex: number | null, aglM: number) => {
    for (const z of prepared) {
      if (!inside(p, z)) continue;
      if (z.zone.kind === "security") {
        const g = security.get(z.zone.name) ?? { takeoff: false, wps: [] };
        if (wpIndex === null) g.takeoff = true;
        else if (!g.wps.includes(wpIndex)) g.wps.push(wpIndex);
        security.set(z.zone.name, g);
      } else {
        const g = laanc.get(z.zone.name) ?? { takeoff: false, wps: new Set<number>(), minCeil: null, worst: null };
        if (wpIndex === null) g.takeoff = true;
        else g.wps.add(wpIndex);
        const c = z.zone.ceilingFt;
        if (c !== null) {
          g.minCeil = g.minCeil === null ? c : Math.min(g.minCeil, c);
          const aglFt = aglM * M_TO_FT;
          if (wpIndex !== null && c > 0 && aglFt > c + 0.5) {
            if (!g.worst || aglFt > g.worst.aglFt) g.worst = { wp: wpIndex, aglFt, ceil: c };
          }
        }
        laanc.set(z.zone.name, g);
      }
    }
  };

  if (takeoff) visit(takeoff, null, 0);
  route.forEach((w, i) => visit(w, w.index ?? i, w.aglM));

  for (const [name, g] of security) {
    const s = describeSpots(g.takeoff, g.wps.sort((a, b) => a - b));
    warnings.push({
      level: "danger",
      text: `${s.text} ${s.plural ? "are" : "is"} inside a national security flight restriction (${name}). Drones are not allowed there.`,
      waypoint: g.wps[0],
    });
  }
  for (const [name, g] of laanc) {
    const wps = [...g.wps].sort((a, b) => a - b);
    const s = describeSpots(g.takeoff, wps);
    const verb = s.plural ? "are" : "is";
    if (g.minCeil === 0) {
      warnings.push({
        level: "danger",
        text: `${s.text} ${verb} in controlled airspace near ${name} where LAANC can't approve flights automatically (0 ft on the FAA map). You need FAA authorization before flying there.`,
        waypoint: wps[0],
      });
    } else {
      const limit = g.minCeil === null ? "" : ` the most it can approve here is ${g.minCeil} ft.`;
      warnings.push({
        level: "caution",
        text: `${s.text} ${verb} in controlled airspace near ${name}. You need LAANC authorization;${limit || " check the ceiling with a LAANC provider."}`,
        waypoint: wps[0],
      });
    }
    if (g.worst) {
      warnings.push({
        level: "danger",
        text: `Waypoint ${g.worst.wp + 1} is planned at ${Math.round(g.worst.aglFt)} ft above the ground near ${name}, higher than the ${g.worst.ceil} ft LAANC can approve there. Lower it.`,
        waypoint: g.worst.wp,
      });
    }
  }
  return warnings;
}
