// KML and KMZ: the map-shape files Google Earth, DJI's own tools and most GIS programs read and write.
//
// Export: writes the planned route (what the drone flies) and the plan shapes (what it was built from) so the user can
// look at a mission in Google Earth or share it. Import: turns polygons into area grids and lines/points into waypoint
// paths, so a boundary drawn somewhere else becomes a starting plan here.
//
// This file never touches the DOM directly. The caller hands in a DOMParser-like object: the app passes
// window.DOMParser, the tests pass @xmldom/xmldom's. That keeps it testable in plain Node.
import JSZip from "jszip";
import { destination, centroid, distanceM } from "./geo";
import { cameraSpec } from "./camera";
import {
  child, children, findFirst, localName, newGridItem, newItemId, parseXmlDocument, text,
  type ImportResult, type XmlParser, type XNode,
} from "./importCommon";
import { importWpml, isWpmlEntry } from "./wpml";
import { itemFromJson } from "./missionFile";
import { parseShapeExtras } from "./shapeFile";
import type {
  Action,
  FacadeItem,
  GridItem,
  LatLon,
  OrbitItem,
  PathPoint,
  PatrolItem,
  Plan,
  PlanItem,
  RouteWaypoint,
  WaypointsItem,
} from "./types";

export type { ImportResult, XmlParser } from "./importCommon";
export { newItemId } from "./importCommon";

const M_TO_FT = 3.28084;
const ORBIT_SEGMENTS = 72;
/** Biggest KMZ we unpack, counting the size of the files once uncompressed. Stops "zip bombs". */
export const KMZ_MAX_UNCOMPRESSED = 50 * 1024 * 1024;
export const KMZ_MAX_ENTRIES = 500;
/** Marker the exporter puts on its own placemarks, so a re-import can rebuild the plan instead of copying the route. */
const DSP_KIND = "dsp:kind";
const DSP_ITEM = "dsp:item";

// ---------------------------------------------------------------------------------------------------------------
// Export
// ---------------------------------------------------------------------------------------------------------------

/** Makes text safe to put inside an XML element or attribute. */
export function escapeXml(s: string): string {
  return s
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&apos;")
    // Control characters other than tab/newline aren't allowed in XML 1.0 at all.
    // eslint-disable-next-line no-control-regex
    .replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F]/g, "");
}

const fmt = (n: number, digits = 7) => Number(n.toFixed(digits)).toString();
const coord = (p: LatLon, alt?: number) => (alt === undefined ? `${fmt(p.lon)},${fmt(p.lat)}` : `${fmt(p.lon)},${fmt(p.lat)},${fmt(alt, 2)}`);

function describeAction(a: Action): string {
  switch (a.type) {
    case "photo": return "photo";
    case "hover": return `hover ${a.seconds} s`;
    case "videoStart": return "start video";
    case "videoStop": return "stop video";
  }
}

function waypointDescription(w: RouteWaypoint): string {
  const lines = [
    `Height above ground: ${w.aglM.toFixed(1)} m (${Math.round(w.aglM * M_TO_FT)} ft)`,
    `Height above takeoff: ${w.altM.toFixed(1)} m (${Math.round(w.altM * M_TO_FT)} ft)`,
    `Speed: ${w.speedMps.toFixed(1)} m/s`,
    `Heading: ${w.headingDeg === null ? "direction of travel" : `${Math.round(w.headingDeg)}°`}`,
    `Gimbal: ${Math.round(w.gimbalPitchDeg)}°`,
    `Actions: ${w.actions.length ? w.actions.map(describeAction).join(", ") : "none"}`,
  ];
  if (w.groundM !== null) lines.splice(2, 0, `Ground: ${w.groundM.toFixed(1)} m above sea level`);
  return lines.join("\n");
}

function extData(kind: string, item?: unknown): string {
  let s = `<ExtendedData><Data name="${DSP_KIND}"><value>${kind}</value></Data>`;
  if (item !== undefined) s += `<Data name="${DSP_ITEM}"><value>${escapeXml(JSON.stringify(item))}</value></Data>`;
  return s + "</ExtendedData>";
}

/** The item's settings, without its id or geometry, saved so a re-import gets the same overlaps, heights and so on. */
function itemSettings(it: PlanItem): Record<string, unknown> {
  const { id: _id, ...rest } = it;
  void _id;
  return rest;
}

function orbitRing(o: Pick<OrbitItem, "center" | "radiusM">): LatLon[] {
  const ring: LatLon[] = [];
  for (let i = 0; i <= ORBIT_SEGMENTS; i++) ring.push(destination(o.center, (360 * i) / ORBIT_SEGMENTS, o.radiusM));
  return ring;
}

function planPlacemark(it: PlanItem): string {
  const name = `<name>${escapeXml(it.name)}</name>`;
  const data = extData(it.type, itemSettings(it));
  switch (it.type) {
    case "grid": {
      const ring = [...it.polygon, it.polygon[0]].map((p) => coord(p)).join(" ");
      return `<Placemark>${name}<styleUrl>#area</styleUrl>${data}<Polygon><tessellate>1</tessellate><altitudeMode>clampToGround</altitudeMode><outerBoundaryIs><LinearRing><coordinates>${ring}</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark>`;
    }
    case "orbit": {
      const ring = orbitRing(it).map((p) => coord(p, it.aglM)).join(" ");
      return `<Placemark>${name}<styleUrl>#shape</styleUrl>${data}<LineString><altitudeMode>relativeToGround</altitudeMode><coordinates>${ring}</coordinates></LineString></Placemark>`;
    }
    case "facade": {
      if (it.shape === "circle" && it.center) {
        const c = it.center, r = Math.max(0.5, it.radiusM ?? 10);
        const ring = orbitRing({ center: c, radiusM: r }).map((p) => coord(p, it.minAglM)).join(" ");
        return `<Placemark>${name}<styleUrl>#shape</styleUrl>${data}<LineString><altitudeMode>relativeToGround</altitudeMode><coordinates>${ring}</coordinates></LineString></Placemark>`;
      }
      const line = [it.start, it.end].map((p) => coord(p, it.minAglM)).join(" ");
      return `<Placemark>${name}<styleUrl>#shape</styleUrl>${data}<LineString><altitudeMode>relativeToGround</altitudeMode><coordinates>${line}</coordinates></LineString></Placemark>`;
    }
    case "patrol": {
      // A closed loop repeats its first corner at the end, as KML rings do.
      const pts = it.closed ? [...it.path, it.path[0]] : it.path;
      const line = pts.map((p) => coord(p, it.aglM)).join(" ");
      return `<Placemark>${name}<styleUrl>#shape</styleUrl>${data}<LineString><altitudeMode>relativeToGround</altitudeMode><coordinates>${line}</coordinates></LineString></Placemark>`;
    }
    case "waypoints": {
      const line = it.points.map((p) => coord(p, p.aglM ?? it.aglM)).join(" ");
      return `<Placemark>${name}<styleUrl>#shape</styleUrl>${data}<LineString><altitudeMode>relativeToGround</altitudeMode><coordinates>${line}</coordinates></LineString></Placemark>`;
    }
    case "corridor": {
      const line = it.path.map((p) => coord(p, it.aglM)).join(" ");
      return `<Placemark>${name}<styleUrl>#shape</styleUrl>${data}<LineString><altitudeMode>relativeToGround</altitudeMode><coordinates>${line}</coordinates></LineString></Placemark>`;
    }
    case "panorama":
      return `<Placemark>${name}<styleUrl>#shape</styleUrl>${data}<Point><altitudeMode>relativeToGround</altitudeMode><coordinates>${coord(it.center, it.aglM)}</coordinates></Point></Placemark>`;
    case "inspection": {
      if (it.points.length === 1) {
        return `<Placemark>${name}<styleUrl>#shape</styleUrl>${data}<Point><altitudeMode>relativeToGround</altitudeMode><coordinates>${coord(it.points[0], it.points[0].aglM)}</coordinates></Point></Placemark>`;
      }
      const line = it.points.map((p) => coord(p, p.aglM)).join(" ");
      return `<Placemark>${name}<styleUrl>#shape</styleUrl>${data}<LineString><altitudeMode>relativeToGround</altitudeMode><coordinates>${line}</coordinates></LineString></Placemark>`;
    }
  }
}

/** Shapes too small to draw (a grid with under 3 corners, a path with under 2 spots) are left out of the export. */
function exportable(it: PlanItem): boolean {
  if (it.type === "grid") return it.polygon.length >= 3;
  if (it.type === "waypoints") return it.points.length >= 2;
  if (it.type === "patrol" || it.type === "corridor") return it.path.length >= 2;
  if (it.type === "inspection") return it.points.length >= 1;
  return true;
}

/**
 * Builds a KML 2.2 document for a plan: a "Route" folder with the flown line and one pin per waypoint, a "Plan" folder
 * with the shapes it came from, and the takeoff point. Heights use sea level ("absolute") when the ground height is
 * known at every waypoint, otherwise height above ground.
 */
export function exportKml(plan: Plan, route: RouteWaypoint[]): string {
  const absolute = route.length > 0 && route.every((w) => w.groundM !== null);
  const mode = absolute ? "absolute" : "relativeToGround";
  const alt = (w: RouteWaypoint) => (absolute ? (w.groundM as number) + w.aglM : w.aglM);

  const out: string[] = [];
  out.push('<?xml version="1.0" encoding="UTF-8"?>');
  out.push('<kml xmlns="http://www.opengis.net/kml/2.2">');
  out.push("<Document>");
  out.push(`<name>${escapeXml(plan.name)}</name>`);
  out.push(`<description>${escapeXml(`DroneSurvey Planner mission for ${cameraSpec(plan.drone).label.replace(/^DJI /, "")}. ${route.length} waypoints.`)}</description>`);
  // KML colours are aabbggrr.
  out.push('<Style id="route"><LineStyle><color>ff00ffff</color><width>3</width></LineStyle><PolyStyle><color>4000ffff</color></PolyStyle></Style>');
  out.push('<Style id="wp"><IconStyle><color>ff00ffff</color><scale>0.6</scale><Icon><href>http://maps.google.com/mapfiles/kml/shapes/placemark_circle.png</href></Icon></IconStyle><LabelStyle><scale>0.7</scale></LabelStyle></Style>');
  out.push('<Style id="area"><LineStyle><color>ffff9900</color><width>2</width></LineStyle><PolyStyle><color>55ff9900</color></PolyStyle></Style>');
  out.push('<Style id="shape"><LineStyle><color>ffff9900</color><width>2</width></LineStyle></Style>');
  out.push('<Style id="takeoff"><IconStyle><color>ff00ff00</color><Icon><href>http://maps.google.com/mapfiles/kml/shapes/heliport.png</href></Icon></IconStyle></Style>');

  out.push("<Folder><name>Route</name>");
  if (route.length >= 2) {
    out.push(`<Placemark><name>Route</name><styleUrl>#route</styleUrl>${extData("route")}<LineString><extrude>1</extrude><tessellate>0</tessellate><altitudeMode>${mode}</altitudeMode><coordinates>${route.map((w) => coord(w, alt(w))).join(" ")}</coordinates></LineString></Placemark>`);
  }
  for (const w of route) {
    out.push(`<Placemark><name>WP ${w.index + 1}</name><description>${escapeXml(waypointDescription(w))}</description><styleUrl>#wp</styleUrl>${extData("wp")}<Point><altitudeMode>${mode}</altitudeMode><coordinates>${coord(w, alt(w))}</coordinates></Point></Placemark>`);
  }
  out.push("</Folder>");

  out.push("<Folder><name>Plan</name>");
  for (const it of plan.items) if (exportable(it)) out.push(planPlacemark(it));
  out.push("</Folder>");

  if (plan.takeoff) {
    out.push(`<Placemark><name>Takeoff</name><styleUrl>#takeoff</styleUrl>${extData("takeoff")}<Point><altitudeMode>clampToGround</altitudeMode><coordinates>${coord(plan.takeoff)}</coordinates></Point></Placemark>`);
  }
  out.push("</Document>");
  out.push("</kml>");
  return out.join("\n");
}

/** The same KML zipped as doc.kml, which is what a .kmz file is. */
export async function exportKmz(plan: Plan, route: RouteWaypoint[]): Promise<Uint8Array> {
  const zip = new JSZip();
  zip.file("doc.kml", exportKml(plan, route));
  return zip.generateAsync({ type: "uint8array", compression: "DEFLATE" });
}

// ---------------------------------------------------------------------------------------------------------------
// Import
// ---------------------------------------------------------------------------------------------------------------

interface Pt extends LatLon { alt: number | null }

/** Reads a KML coordinates string: "lon,lat[,alt]" tuples split by any whitespace. Bad tuples are dropped. */
function parseCoordinates(s: string): { pts: Pt[]; bad: number } {
  const pts: Pt[] = [];
  let bad = 0;
  for (const tuple of s.trim().split(/\s+/)) {
    if (!tuple) continue;
    const parts = tuple.split(",");
    const lon = Number(parts[0]);
    const lat = Number(parts[1]);
    const altRaw = parts.length > 2 && parts[2] !== "" ? Number(parts[2]) : null;
    if (parts.length < 2 || !Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
      bad++;
      continue;
    }
    pts.push({ lat, lon, alt: altRaw !== null && Number.isFinite(altRaw) ? altRaw : null });
  }
  return { pts, bad };
}

/** Drops repeated neighbours and the closing copy of the first point. */
function cleanRing(pts: Pt[]): Pt[] {
  const out = dedupe(pts);
  while (out.length > 1 && out[0].lat === out[out.length - 1].lat && out[0].lon === out[out.length - 1].lon) out.pop();
  return out;
}

/** altitudeMode, from the geometry itself (plain or Google's gx: version). Default in KML is clampToGround. */
function altitudeMode(geom: XNode): string {
  return text(child(geom, "altitudeMode")) || "clampToGround";
}

/** Height above ground for one spot: the KML altitude when it is relative to the ground and above 0, else null. */
const aglFrom = (p: Pt, mode: string) => (mode === "relativeToGround" && p.alt !== null && p.alt > 0 ? p.alt : null);

const DEFAULT_PATH_AGL = 50;

const gridItem = newGridItem;

function waypointsItem(name: string, pts: { p: LatLon; agl: number | null }[]): WaypointsItem {
  const itemAgl = pts.find((q) => q.agl !== null)?.agl ?? DEFAULT_PATH_AGL;
  const points: PathPoint[] = pts.map(({ p, agl }) => {
    const pp: PathPoint = { lat: p.lat, lon: p.lon };
    const h = agl ?? DEFAULT_PATH_AGL;
    if (h !== itemAgl) pp.aglM = h;
    return pp;
  });
  return { id: newItemId(), type: "waypoints", name, aglM: itemAgl, speedMps: 3, gimbalPitchDeg: -90, points };
}

// --- Restoring settings saved by our own export. Every value is checked, because a KML can say anything. ---

type Rec = Record<string, unknown>;
const isRec = (v: unknown): v is Rec => typeof v === "object" && v !== null && !Array.isArray(v);
function num(v: unknown, def: number, min: number, max: number): number {
  return typeof v === "number" && Number.isFinite(v) ? Math.min(max, Math.max(min, v)) : def;
}
const bool = (v: unknown, def: boolean) => (typeof v === "boolean" ? v : def);

function cleanActions(v: unknown): Action[] | undefined {
  if (!Array.isArray(v)) return undefined;
  const out: Action[] = [];
  for (const a of v.slice(0, 20)) {
    if (!isRec(a)) continue;
    if (a.type === "photo" || a.type === "videoStart" || a.type === "videoStop") out.push({ type: a.type });
    else if (a.type === "hover") out.push({ type: "hover", seconds: num(a.seconds, 2, 0, 600) });
  }
  return out;
}

function applyBase(it: PlanItem, s: Rec) {
  it.aglM = num(s.aglM, it.aglM, 1, 1000);
  it.speedMps = num(s.speedMps, it.speedMps, 0.1, 20);
  it.gimbalPitchDeg = num(s.gimbalPitchDeg, it.gimbalPitchDeg, -90, 0);
}

function restoreGrid(it: GridItem, s: Rec) {
  applyBase(it, s);
  it.frontOverlapPct = num(s.frontOverlapPct, it.frontOverlapPct, 0, 95);
  it.sideOverlapPct = num(s.sideOverlapPct, it.sideOverlapPct, 0, 95);
  it.angleDeg = num(s.angleDeg, it.angleDeg, 0, 360);
  it.marginM = num(s.marginM, it.marginM, 0, 500);
  it.crosshatch = bool(s.crosshatch, it.crosshatch);
  it.treeDensityPct = num(s.treeDensityPct, it.treeDensityPct, 0, 100);
  it.photoWidthPx = Math.round(num(s.photoWidthPx, it.photoWidthPx, 100, 20000));
}

function restoreWaypoints(it: WaypointsItem, s: Rec) {
  applyBase(it, s);
  // Per-spot heights, headings and actions only line up if the user didn't add or remove spots elsewhere.
  const saved = s.points;
  if (Array.isArray(saved) && saved.length === it.points.length) {
    it.points = it.points.map((p, i) => {
      const src: unknown = saved[i];
      const pp: PathPoint = { lat: p.lat, lon: p.lon };
      if (!isRec(src)) return pp;
      if (typeof src.aglM === "number") pp.aglM = num(src.aglM, it.aglM, 1, 1000);
      if (src.headingDeg === null) pp.headingDeg = null;
      else if (typeof src.headingDeg === "number") pp.headingDeg = num(src.headingDeg, 0, 0, 360);
      if (typeof src.gimbalPitchDeg === "number") pp.gimbalPitchDeg = num(src.gimbalPitchDeg, -90, -90, 0);
      if (typeof src.speedMps === "number") pp.speedMps = num(src.speedMps, it.speedMps, 0.1, 20);
      const acts = cleanActions(src.actions);
      if (acts) pp.actions = acts;
      return pp;
    });
  }
}

function orbitFrom(name: string, ring: LatLon[], s: Rec): OrbitItem {
  // Centre and radius come from the drawn circle, so moving it in Google Earth carries over.
  const c = centroid(ring);
  const r = ring.reduce((acc, p) => acc + distanceM(c, p), 0) / ring.length;
  const it: OrbitItem = {
    id: newItemId(), type: "orbit", name, center: c, radiusM: Math.max(1, Math.round(r * 10) / 10),
    aglM: 40, speedMps: 3, gimbalPitchDeg: -30, points: 12, clockwise: true, targetHeightM: 0, startAngleDeg: 0, autoGimbal: true,
  };
  applyBase(it, s);
  it.points = Math.round(num(s.points, it.points, 3, 360));
  it.clockwise = bool(s.clockwise, it.clockwise);
  it.targetHeightM = num(s.targetHeightM, it.targetHeightM, 0, 1000);
  it.startAngleDeg = num(s.startAngleDeg, it.startAngleDeg, 0, 360);
  it.autoGimbal = bool(s.autoGimbal, it.autoGimbal);
  return it;
}

function patrolFrom(name: string, pts: LatLon[], closed: boolean, s: Rec): PatrolItem {
  const it: PatrolItem = {
    id: newItemId(), type: "patrol", name, path: pts, closed,
    aglM: 40, speedMps: 3, gimbalPitchDeg: -30, laps: 1, photoEveryM: 0, video: true,
  };
  applyBase(it, s);
  it.laps = Math.round(num(s.laps, it.laps, 1, 20));
  it.photoEveryM = num(s.photoEveryM, it.photoEveryM, 0, 1000);
  it.video = bool(s.video, it.video);
  return it;
}

function facadeFrom(name: string, start: LatLon, end: LatLon, s: Rec): FacadeItem {
  const it: FacadeItem = {
    id: newItemId(), type: "facade", name, start, end,
    aglM: 10, speedMps: 2, gimbalPitchDeg: 0, distanceM: 10, minAglM: 5, maxAglM: 30, frontOverlapPct: 75, sideOverlapPct: 65,
  };
  applyBase(it, s);
  it.distanceM = num(s.distanceM, it.distanceM, 1, 500);
  it.minAglM = num(s.minAglM, it.minAglM, 1, 1000);
  it.maxAglM = num(s.maxAglM, it.maxAglM, it.minAglM, 1000);
  it.frontOverlapPct = num(s.frontOverlapPct, it.frontOverlapPct, 0, 95);
  it.sideOverlapPct = num(s.sideOverlapPct, it.sideOverlapPct, 0, 95);
  return it;
}

/** Reads our own ExtendedData markers (dsp:kind and dsp:item) from a Placemark, if present. */
function readDsp(pm: XNode): { kind: string | null; settings: Rec } {
  const ed = child(pm, "ExtendedData");
  let kind: string | null = null;
  let settings: Rec = {};
  if (!ed) return { kind, settings };
  for (const d of children(ed, "Data")) {
    const nameAttr = (d as unknown as { getAttribute?: (n: string) => string | null }).getAttribute?.("name");
    if (nameAttr === DSP_KIND) kind = text(child(d, "value"));
    else if (nameAttr === DSP_ITEM) {
      try {
        const v: unknown = JSON.parse(text(child(d, "value")));
        if (isRec(v)) settings = v;
      } catch {
        // Not our JSON after all: ignore and use defaults.
      }
    }
  }
  return { kind, settings };
}

interface Geom { kind: "Point" | "LineString" | "Polygon" | "LinearRing"; node: XNode }

/** All the plain geometries of a Placemark, looking inside MultiGeometry (nested too). */
function geometries(n: XNode, out: Geom[], unsupported: Set<string>): Geom[] {
  for (const c of children(n)) {
    const ln = localName(c);
    if (ln === "Point" || ln === "LineString" || ln === "Polygon" || ln === "LinearRing") out.push({ kind: ln, node: c });
    else if (ln === "MultiGeometry") geometries(c, out, unsupported);
    else if (ln === "Model" || ln === "Track" || ln === "MultiTrack") unsupported.add(ln);
  }
  return out;
}

/** Throws a plain-English error if the text can't be a safe KML file. */
function parseKmlDocument(textIn: string, parser: XmlParser): XNode {
  return parseXmlDocument(textIn, parser, "KML");
}

/**
 * Turns KML text into plan items. Each polygon becomes an area grid, each line a waypoint path, and all single
 * points (in file order) one path called "Imported points". A file this planner exported comes back as its plan
 * shapes and settings; its flown route and waypoint pins are skipped so they aren't doubled.
 */
export function importKml(textIn: string, parser: XmlParser): ImportResult {
  const root = parseKmlDocument(textIn, parser);
  const items: PlanItem[] = [];
  const notes: string[] = [];
  const pointList: { p: LatLon; agl: number | null }[] = [];
  const unsupported = new Set<string>();
  let holes = 0, skipped = 0, badCoords = 0, routeSkipped = false, tall = false;
  let takeoff: LatLon | undefined;
  let unnamed = 0;

  const handlePlacemark = (pm: XNode) => {
    const rawName = text(child(pm, "name"));
    const baseName = rawName || `Shape ${++unnamed}`;
    const { kind, settings } = readDsp(pm);
    if (kind === "route" || kind === "wp") { routeSkipped = true; return; }
    const geoms = geometries(pm, [], unsupported);
    if (kind === "takeoff") {
      const g = geoms.find((x) => x.kind === "Point");
      const pts = g ? parseCoordinates(text(findFirst(g.node, "coordinates"))).pts : [];
      if (pts.length) takeoff = { lat: pts[0].lat, lon: pts[0].lon };
      return;
    }
    // The newer shapes this planner exported carry their whole shape in the data: read it back as it was.
    if ((kind === "corridor" || kind === "panorama" || kind === "inspection") && Object.keys(settings).length) {
      try {
        items.push(itemFromJson({ ...settings, type: kind, id: newItemId(), name: rawName || String(settings.name ?? baseName) }));
        return;
      } catch {
        // Damaged data: fall back to the plain geometry below.
      }
    }
    geoms.forEach((g, gi) => {
      const name = geoms.length > 1 && g.kind !== "Point" ? `${baseName} ${gi + 1}` : baseName;
      if (g.kind === "Point") {
        const { pts, bad } = parseCoordinates(text(findFirst(g.node, "coordinates")));
        badCoords += bad;
        if (!pts.length) { skipped++; return; }
        const agl = aglFrom(pts[0], altitudeMode(g.node));
        if (agl !== null && agl > 120) tall = true;
        pointList.push({ p: { lat: pts[0].lat, lon: pts[0].lon }, agl });
        return;
      }
      if (g.kind === "Polygon" || g.kind === "LinearRing") {
        const ringNode = g.kind === "Polygon" ? findFirst(child(g.node, "outerBoundaryIs") ?? g.node, "coordinates") : findFirst(g.node, "coordinates");
        if (g.kind === "Polygon") holes += children(g.node, "innerBoundaryIs").length;
        const { pts, bad } = parseCoordinates(text(ringNode));
        badCoords += bad;
        const ring = cleanRing(pts).map((p) => ({ lat: p.lat, lon: p.lon }));
        if (ring.length < 3) { skipped++; return; }
        const it = gridItem(name, ring);
        if (kind === "grid") { restoreGrid(it, settings); parseShapeExtras(it, settings); }
        items.push(it);
        return;
      }
      // LineString
      const mode = altitudeMode(g.node);
      const { pts, bad } = parseCoordinates(text(findFirst(g.node, "coordinates")));
      badCoords += bad;
      if (kind === "orbit") {
        const ring = cleanRing(pts);
        if (ring.length >= 3) { const o = orbitFrom(name, ring, settings); parseShapeExtras(o, settings); items.push(o); return; }
      }
      const line = dedupe(pts);
      if (kind === "patrol") {
        const ends = line.length > 2 && line[0].lat === line[line.length - 1].lat && line[0].lon === line[line.length - 1].lon;
        const closed = bool(settings.closed, ends);
        const path = (closed ? cleanRing(pts) : line).map((p) => ({ lat: p.lat, lon: p.lon }));
        if (path.length >= 2) { items.push(patrolFrom(name, path, closed, settings)); return; }
      }
      if (kind === "facade" && settings.shape === "circle") {
        // A round facade was exported as its tower's outline: centre and radius come from the drawn circle.
        const ring = cleanRing(pts);
        if (ring.length >= 3) {
          const c = centroid(ring);
          const r = Math.max(0.5, Math.round((ring.reduce((acc, p) => acc + distanceM(c, p), 0) / ring.length) * 10) / 10);
          const f = facadeFrom(name, destination(c, 270, r), destination(c, 90, r), settings);
          parseShapeExtras(f, { ...settings, center: { lat: c.lat, lon: c.lon }, radiusM: r });
          items.push(f);
          return;
        }
      }
      if (kind === "facade" && line.length >= 2) {
        const a = line[0], b = line[line.length - 1];
        items.push(facadeFrom(name, { lat: a.lat, lon: a.lon }, { lat: b.lat, lon: b.lon }, settings));
        return;
      }
      if (line.length < 2) { skipped++; return; }
      const spots = line.map((p) => ({ p: { lat: p.lat, lon: p.lon }, agl: aglFrom(p, mode) }));
      if (spots.some((s) => s.agl !== null && s.agl > 120)) tall = true;
      const it = waypointsItem(name, spots);
      if (kind === "waypoints") restoreWaypoints(it, settings);
      items.push(it);
    });
  };

  const walk = (n: XNode) => {
    for (const c of children(n)) {
      if (localName(c) === "Placemark") handlePlacemark(c);
      else walk(c); // Document, Folder, and anything else that might hold placemarks.
    }
  };
  if (localName(root) === "Placemark") handlePlacemark(root);
  else walk(root);

  if (pointList.length) items.push(waypointsItem("Imported points", pointList));

  if (routeSkipped) notes.push("This file came from DroneSurvey Planner. Its flown route and waypoint pins were skipped; the plan shapes were imported and the route will be rebuilt from them.");
  if (holes) notes.push(`${holes} hole${holes === 1 ? "" : "s"} inside polygons ${holes === 1 ? "was" : "were"} ignored; only the outer edge of each area is used.`);
  if (skipped) notes.push(`${skipped} shape${skipped === 1 ? " was" : "s were"} skipped because ${skipped === 1 ? "it had" : "they had"} too few points (an area needs 3 corners, a path 2 spots).`);
  if (badCoords) notes.push(`${badCoords} unreadable coordinate${badCoords === 1 ? " was" : "s were"} skipped.`);
  if (unsupported.size) notes.push(`Skipped shape types this planner can't use: ${[...unsupported].join(", ")}.`);
  if (tall) notes.push("Some heights in the file are above 120 m (400 ft). Check them before flying.");
  if (!items.length && !takeoff) notes.push("No polygons, lines or points were found in this file.");
  return takeoff ? { items, notes, takeoff } : { items, notes };
}

/** Removes repeated neighbouring points from a path (keeps a path that ends where it started). */
function dedupe(pts: Pt[]): Pt[] {
  const out: Pt[] = [];
  for (const p of pts) {
    const last = out[out.length - 1];
    if (!last || last.lat !== p.lat || last.lon !== p.lon) out.push(p);
  }
  return out;
}

interface ZipEntryWithSize { _data?: { uncompressedSize?: number } }
interface StreamHelper {
  on(ev: "data", cb: (chunk: Uint8Array) => void): StreamHelper;
  on(ev: "end", cb: () => void): StreamHelper;
  on(ev: "error", cb: (e: Error) => void): StreamHelper;
  resume(): StreamHelper;
  pause(): StreamHelper;
}

/** Unzips one file, stopping if it grows past the cap (a zip can lie about its sizes). */
function readCapped(file: JSZip.JSZipObject, cap: number): Promise<string> {
  return new Promise((resolve, reject) => {
    const chunks: Uint8Array[] = [];
    let total = 0;
    let done = false;
    const stream = (file as unknown as { internalStream(t: "uint8array"): StreamHelper }).internalStream("uint8array");
    stream
      .on("data", (chunk) => {
        if (done) return;
        total += chunk.length;
        if (total > cap) {
          done = true;
          stream.pause();
          reject(new Error("This KMZ file unpacks to more than 50 MB, which is too big to open."));
          return;
        }
        chunks.push(chunk);
      })
      .on("error", (e) => { if (!done) { done = true; reject(new Error(`This KMZ file couldn't be unpacked: ${e.message}`)); } })
      .on("end", () => {
        if (done) return;
        done = true;
        const all = new Uint8Array(total);
        let o = 0;
        for (const c of chunks) { all.set(c, o); o += c.length; }
        resolve(new TextDecoder("utf-8").decode(all));
      })
      .resume();
  });
}

/**
 * Opens a .kmz (a zip holding KML) and imports it. Uses doc.kml, else the first .kml at the top level, else any .kml.
 * Refuses archives that unpack to over 50 MB or hold over 500 files.
 */
export async function importKmz(bytes: Uint8Array | ArrayBuffer, parser: XmlParser): Promise<ImportResult> {
  let zip: JSZip;
  try {
    zip = await JSZip.loadAsync(bytes);
  } catch (e) {
    throw new Error(`This KMZ file couldn't be opened: ${(e as Error).message}`);
  }
  const entries = Object.values(zip.files);
  if (entries.length > KMZ_MAX_ENTRIES) throw new Error(`This KMZ file holds ${entries.length} files, more than the ${KMZ_MAX_ENTRIES} the planner will open.`);
  let declared = 0;
  for (const f of entries) declared += (f as unknown as ZipEntryWithSize)._data?.uncompressedSize ?? 0;
  if (declared > KMZ_MAX_UNCOMPRESSED) throw new Error("This KMZ file unpacks to more than 50 MB, which is too big to open.");

  // A DJI WPML mission (wpmz/template.kml + wpmz/waylines.wpml) has its own reader, so its heights, headings, gimbal
  // angles and actions come through instead of flat 50 m points.
  const wpml = entries.filter((f) => !f.dir && isWpmlEntry(f.name));
  if (wpml.length) {
    const pick = (re: RegExp) => wpml.find((f) => re.test(f.name) && /^(wpmz\/)?[^/]+$/i.test(f.name)) ?? wpml.find((f) => re.test(f.name));
    const t = pick(/template\.kml$/i), w = pick(/waylines\.wpml$/i);
    return importWpml(t ? await readCapped(t, KMZ_MAX_UNCOMPRESSED) : null, w ? await readCapped(w, KMZ_MAX_UNCOMPRESSED) : null, parser);
  }

  const kmls = entries.filter((f) => !f.dir && /\.kml$/i.test(f.name) && !/(^|\/)__MACOSX\//.test(f.name));
  const chosen = kmls.find((f) => f.name.toLowerCase() === "doc.kml") ?? kmls.find((f) => !f.name.includes("/")) ?? kmls[0];
  if (!chosen) throw new Error("This KMZ file has no KML inside it.");
  const kmlText = await readCapped(chosen, KMZ_MAX_UNCOMPRESSED);
  const result = importKml(kmlText, parser);
  const others = kmls.length - 1;
  if (others > 0) result.notes.push(`Only ${chosen.name} was read; ${others} other KML file${others === 1 ? " in the KMZ was" : "s in the KMZ were"} ignored.`);
  return result;
}
