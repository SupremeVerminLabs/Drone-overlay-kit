// Ground markers, start to finish: where to lay them, the surveyed points file the marker finder (tools/gcp) reads,
// and the accuracy report at the checkpoints the build never saw. Pure.
//
// The report compares the model with the surveyed points, so it is only as good as those points: an RTK or total
// station survey (about 1-3 cm) gives a real accuracy figure; points averaged from a phone's GPS are metres off and
// only show whether the model is grossly wrong.
import type { LatLon } from "../types";
import { distanceM, type BBox } from "../geo";
import { escapeXml } from "../kml";
import { fromUtm, toUtm, zoneMeridian, GRS80, WGS84 } from "../utm";
import { parseControlCrs, type ControlFile, type HeightRef } from "./scale";

// ------------------------------------------------------------------------------------------------- layout

export interface MarkerSpot { id: number; name: string; lat: number; lon: number; check: boolean }

/**
 * Suggested marker spots for an area. Rule of thumb (OpenDroneMap's and ASPRS's guidance): control points at the
 * corners and the middle, plus the edge middles on a big site; checkpoints in between, away from any control point,
 * so they test the part of the model the control doesn't pin down. Control are named gcpN, checkpoints chkN, so the
 * planner can tick the checkpoints by itself when the control file comes back.
 */
export function suggestMarkerSpots(area: BBox): MarkerSpot[] {
  const sw = { lat: area.south, lon: area.west };
  const w = distanceM(sw, { lat: area.south, lon: area.east });
  const ht = distanceM(sw, { lat: area.north, lon: area.west });
  // 15 m in from the edge (photos overlap least there), or a tenth of a small side
  const ix = Math.min(15, w / 10) / Math.max(w, 1), iy = Math.min(15, ht / 10) / Math.max(ht, 1);
  const at = (fx: number, fy: number) => ({
    lat: area.south + (area.north - area.south) * (iy + (1 - 2 * iy) * fy),
    lon: area.west + (area.east - area.west) * (ix + (1 - 2 * ix) * fx),
  });
  const control: Array<[number, number]> = [[0, 0], [1, 0], [1, 1], [0, 1], [0.5, 0.5]];
  if (Math.max(w, ht) > 400) control.push([0.5, 0], [1, 0.5], [0.5, 1], [0, 0.5]);
  const checks: Array<[number, number]> = [[0.25, 0.75], [0.75, 0.25]];
  if (w * ht > 50_000) checks.push([0.25, 0.25], [0.75, 0.75]);
  return [...control.map((f) => [f, false] as const), ...checks.map((f) => [f, true] as const)].map(([[fx, fy], check], id) => {
    const p = at(fx, fy);
    return { id, name: `${check ? "chk" : "gcp"}${id}`, lat: p.lat, lon: p.lon, check };
  });
}

/** The spots as KML, for the phone app's KML / KMZ files layer or any map. */
export function spotsKml(spots: MarkerSpot[], title: string): string {
  const pm = spots.map((s) => `    <Placemark><name>${escapeXml(`Marker ${s.id} · ${s.name}${s.check ? " (checkpoint)" : ""}`)}</name>`
    + `<description>${s.check ? "Checkpoint: kept out of the build to test it." : "Control point: used to fit the build."} Survey the marker's centre.</description>`
    + `<Point><coordinates>${s.lon.toFixed(7)},${s.lat.toFixed(7)},0</coordinates></Point></Placemark>`);
  return `<?xml version="1.0" encoding="UTF-8"?>\n<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>${escapeXml(title)}</name>\n${pm.join("\n")}\n</Document></kml>\n`;
}

// ------------------------------------------------------------------------------------------------- surveyed points

export interface SurveyedPoint { id: number; name: string; x: number; y: number; z: number }

export interface PointsFile {
  /** The map reference line (the first line of points.txt and of the control file). */
  header: string;
  points: SurveyedPoint[];
  problems: string[];
  notes: string[];
}

/** A UTM reference line for a place (WGS 84 zone), for CSVs that give easting and northing without one. */
export function utmHeaderFor(p: LatLon): string {
  const zone = Math.min(60, Math.max(1, Math.floor((p.lon + 180) / 6) + 1));
  return `EPSG:${(p.lat < 0 ? 32700 : 32600) + zone}`;
}

const COLS: Record<string, RegExp> = {
  id: /^(id|marker|marker ?id|marker ?no\.?|number|no\.?|#)$/,
  name: /^(name|point|point ?name|point ?id|label|pt)$/,
  lon: /^(lon|long|longitude|lng)\b/,
  lat: /^(lat|latitude)\b/,
  e: /^(e|x|east|easting)\b/,
  n: /^(n|y|north|northing)\b/,
  ell: /^(ellipsoidal ?height|ellipsoid ?height|h ?ell|hae)\b/,
  ortho: /^(elevation|elev|orthometric ?height|ortho ?height|navd ?88|z|height|h|alt|altitude)\b/,
};

/**
 * Reads the surveyed points: the marker finder's points.txt (first line the map reference, then `id x y z [name]`,
 * which is also what the phone app's ground control page shares), or a CSV with a header row from a GNSS receiver
 * (name or id, latitude and longitude or easting and northing, and a height). Never throws.
 */
export function parsePoints(text: string, opts: { heightRef: HeightRef; utmHeader: string | null }): PointsFile {
  const lines = text.replace(/^\uFEFF/, "").split(/\r?\n/).map((l) => l.trim()).filter((l) => l && !l.startsWith("#"));
  const problems: string[] = [], notes: string[] = [];
  if (!lines.length) return { header: "", points: [], problems: ["The points file is empty."], notes };
  if (parseControlCrs(lines[0]).crs) return readPointsTxt(lines);
  const delim = [",", ";", "\t"].sort((a, b) => lines[0].split(b).length - lines[0].split(a).length)[0];
  const head = lines[0].split(delim).map((c) => c.trim().replace(/^"|"$/g, "").toLowerCase());
  const col = (k: string) => head.findIndex((c) => COLS[k].test(c));
  const [cId, cName, cLon, cLat, cE, cN, cEll, cOrtho] = ["id", "name", "lon", "lat", "e", "n", "ell", "ortho"].map(col);
  const geo = cLon >= 0 && cLat >= 0, grid = cE >= 0 && cN >= 0;
  if (!geo && !grid) return { header: "", points: [], problems: ["The CSV needs a header row naming longitude and latitude, or easting and northing, columns."], notes };
  const header = geo ? "EPSG:4326" : opts.utmHeader ?? "";
  if (!geo && !header) problems.push("The CSV gives easting and northing but no map reference. Say which UTM zone they're in.");
  // the height the pilot says the control uses; otherwise whichever the file has
  const cZ = opts.heightRef === "ellipsoid" ? (cEll >= 0 ? cEll : cOrtho) : opts.heightRef === "navd88" ? (cOrtho >= 0 ? cOrtho : cEll) : (cOrtho >= 0 ? cOrtho : cEll);
  if (cZ < 0) problems.push("The CSV has no height column (for example Elevation or Ellipsoidal height).");
  else {
    notes.push(`Heights from the "${head[cZ]}" column.`);
    if (opts.heightRef === "ellipsoid" && cZ !== cEll) problems.push(`You said the control heights are ellipsoid heights, but the CSV only has "${head[cZ]}". Check which it is.`);
    if (opts.heightRef === "navd88" && cZ !== cOrtho) problems.push(`You said the control heights are NAVD88, but the CSV only has "${head[cZ]}". Check which it is.`);
  }
  if (!geo) notes.push(`Easting and northing in ${header || "an unknown reference"}, metres.`);
  const points: SurveyedPoint[] = [];
  let bad = 0;
  for (const line of lines.slice(1)) {
    const f = line.split(delim).map((c) => c.trim().replace(/^"|"$/g, ""));
    const num = (i: number) => (i >= 0 && f[i] ? Number(f[i]) : NaN);
    const x = num(geo ? cLon : cE), y = num(geo ? cLat : cN), z = num(cZ);
    if (![x, y, z].every(Number.isFinite)) { bad++; continue; }
    const name = (cName >= 0 ? f[cName] : "") || (cId >= 0 ? `gcp${f[cId]}` : "");
    const idText = cId >= 0 ? f[cId] : /(\d+)\D*$/.exec(name)?.[1];
    const id = idText != null && /^\d+$/.test(idText) ? Number(idText) : NaN;
    points.push({ id, name: name.replace(/\s+/g, "_") || `gcp${id}`, x, y, z });
  }
  if (bad) problems.push(`${bad} row${bad === 1 ? "" : "s"} of the CSV couldn't be read.`);
  return finish(header, points, problems, notes);
}

function readPointsTxt(lines: string[]): PointsFile {
  const problems: string[] = [];
  const points: SurveyedPoint[] = [];
  let bad = 0;
  for (const line of lines.slice(1)) {
    const f = line.split(/\s+/);
    const [x, y, z] = f.slice(1, 4).map(Number);
    if (!/^\d+$/.test(f[0] ?? "") || ![x, y, z].every(Number.isFinite)) { bad++; continue; }
    points.push({ id: Number(f[0]), name: f[4] ?? `gcp${f[0]}`, x, y, z });
  }
  if (bad) problems.push(`${bad} line${bad === 1 ? "" : "s"} of the points file aren't "id x y z [name]".`);
  return finish(lines[0], points, problems, []);
}

function finish(header: string, points: SurveyedPoint[], problems: string[], notes: string[]): PointsFile {
  const noId = points.filter((p) => !Number.isInteger(p.id)).map((p) => p.name);
  if (noId.length) problems.push(`The marker finder needs each point's marker number. ${noId.slice(0, 5).join(", ")}${noId.length > 5 ? "…" : ""} ${noId.length === 1 ? "has" : "have"} none: add an id column, or end each name with its marker number (gcp3).`);
  const seen = new Set<number>(), twice = new Set<number>();
  for (const p of points) if (Number.isInteger(p.id)) (seen.has(p.id) ? twice : seen).add(p.id);
  if (twice.size) problems.push(`Marker ${[...twice].join(", ")} ${twice.size === 1 ? "is" : "are"} in the file twice.`);
  if (header === "EPSG:4326" && points.some((p) => Math.abs(p.x) <= 90 && Math.abs(p.y) > 90)) problems.push("Longitude and latitude look swapped.");
  if (!points.length && !problems.length) problems.push("The points file has no points.");
  return { header, points, problems, notes };
}

/** The marker finder's points.txt. */
export function pointsTxt(f: PointsFile): string {
  const geo = parseControlCrs(f.header).crs?.kind === "geographic";
  return [f.header, ...f.points.map((p) => `${p.id} ${p.x.toFixed(geo ? 8 : 3)} ${p.y.toFixed(geo ? 8 : 3)} ${p.z.toFixed(3)} ${p.name}`)].join("\n") + "\n";
}

// ------------------------------------------------------------------------------------------------- accuracy report

/** The model's map grid: a UTM zone. */
export interface FrameGrid { zone: number; south: boolean; datum: "WGS 84" | "NAD83" }

export interface FramePoint { e: number; n: number; z: number }

/**
 * The control file's points in the model's grid, metres: the same zone is used as is (feet converted), anything else
 * (latitude/longitude, another zone) is projected. Null when the control file's reference isn't known.
 */
export function controlInFrame(f: ControlFile, g: FrameGrid): Map<string, FramePoint> | null {
  const c = f.crs;
  if (!c) return null;
  const k = f.units === "ft" ? 0.3048 : 1;
  const el = g.datum === "NAD83" ? GRS80 : WGS84;
  const out = new Map<string, FramePoint>();
  for (const m of f.marks) {
    if (out.has(m.name)) continue;
    if (c.kind === "utm" && c.zone === g.zone && c.south === g.south) { out.set(m.name, { e: m.x * k, n: m.y * k, z: m.z * k }); continue; }
    const ll = c.kind === "geographic" ? { lat: m.y, lon: m.x } : null;
    const p = ll ?? (c.kind === "utm" ? fromUtm(m.x * k, m.y * k, c.zone, c.south, c.ellipsoid) : null);
    if (!p || Math.abs(p.lon - zoneMeridian(g.zone)) > 9) continue; // too far from the model's zone to be the same site
    const q = toUtm(p, g.zone, g.south, el);
    out.set(m.name, { e: q.e, n: q.n, z: m.z * k });
  }
  return out;
}

export interface CheckRow {
  name: string;
  /** Model minus surveyed, metres. Null when not measured. */
  dE: number | null; dN: number | null; dH: number | null; dZ: number | null;
  note: string;
}

export interface CheckReport {
  rows: CheckRow[];
  /** Root mean square errors, metres. */
  rmseH: number | null; rmseZ: number | null;
  /** ASPRS / NSSDA accuracy at 95% confidence: 1.7308 x horizontal RMSE, 1.96 x vertical RMSE. */
  h95: number | null; z95: number | null;
  /** How many checkpoints were measured sideways and in height. */
  nH: number; nZ: number;
  headline: string;
}

const rms = (v: number[]) => (v.length ? Math.sqrt(v.reduce((s, x) => s + x * x, 0) / v.length) : null);

/**
 * Error at the checkpoints the build never saw. Height comes from the model's points round each checkpoint
 * (sampleZ); sideways error from where the pilot clicked the marker's centre on the model (picks, model grid metres).
 */
export function checkpointReport(pos: Map<string, FramePoint>, checks: string[], sampleZ: (e: number, n: number) => number | null, picks: Record<string, [number, number, number]>): CheckReport {
  const rows: CheckRow[] = checks.map((name) => {
    const p = pos.get(name);
    if (!p) return { name, dE: null, dN: null, dH: null, dZ: null, note: "not in the control file's reference" };
    const z = sampleZ(p.e, p.n);
    const pk = picks[name];
    const dE = pk ? pk[0] - p.e : null, dN = pk ? pk[1] - p.n : null;
    return { name, dE, dN, dH: dE == null || dN == null ? null : Math.hypot(dE, dN), dZ: z == null ? null : z - p.z,
      note: z == null ? "no model points within 0.75 m" : pk ? "" : "not marked on the model yet" };
  });
  const hs = rows.filter((r) => r.dH != null).map((r) => r.dH!), zs = rows.filter((r) => r.dZ != null).map((r) => r.dZ!);
  const rmseH = rms(hs), rmseZ = rms(zs);
  const h95 = rmseH == null ? null : 1.7308 * rmseH, z95 = rmseZ == null ? null : 1.96 * rmseZ;
  const cm = (m: number) => (m < 1 ? `${(m * 100).toFixed(1)} cm` : `${m.toFixed(2)} m`);
  const headline = !checks.length ? "Accuracy unknown: no checkpoints were kept out of the build."
    : rmseH == null && rmseZ == null ? "Accuracy unknown: the model has no points near the checkpoints yet."
    : [rmseH != null ? `Sideways ${cm(rmseH)} RMS (${cm(h95!)} at 95%) from ${hs.length}` : "Sideways not measured yet",
      rmseZ != null ? `height ${cm(rmseZ)} RMS (${cm(z95!)} at 95%) from ${zs.length}` : "height not measured",
    ].join(", ") + ` of ${checks.length} checkpoint${checks.length === 1 ? "" : "s"}.`;
  return { rows, rmseH, rmseZ, h95, z95, nH: hs.length, nZ: zs.length, headline };
}

export const REPORT_LIMITS = [
  "Only as good as the surveyed points: an RTK or total station survey (about 1 to 3 cm) gives a real figure; points averaged from a phone's GPS are metres off and only catch gross errors.",
  "Sideways error is where you clicked the marker's centre on the model, so it can't be better than the gap between the model's points.",
  "With fewer than 5 checkpoints the figure is a rough guide; ASPRS asks for 20 for a formal accuracy statement.",
];
