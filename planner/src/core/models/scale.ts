// Models, scale and outputs (W03). Three ways to scale a model:
//  - local: no real-world size. Feet, acres, distances and map placement are hidden (the viewer is dimensionless).
//  - approximate: from the photos' own GPS. Shown as approximate, never as survey accuracy.
//  - surveyed: a ground control file (OpenDroneMap gcp_list.txt format, marked in another tool) with its horizontal
//    reference, axis order, linear units and height reference checked separately. Points the pilot marks as checkpoints
//    are taken out of the file the processor gets, so they stay an independent check of the result.
// Also the outputs the pilot asks for and the processing options they map to. Pure.
import type { LatLon } from "../types";
import { distanceM } from "../geo";
import { fromUtm, GRS80, WGS84, type Ellipsoid } from "../utm";
import { shutterOptions, shutterPlan } from "./rollingShutter";

export type ScaleMode = "local" | "approximate" | "surveyed";
export type HeightRef = "ellipsoid" | "navd88" | "unknown";
/** "preview" is a quick look: an overhead picture straight from the sparse model, to check coverage in minutes. */
export type Quality = "preview" | "low" | "medium" | "high";

export interface Outputs {
  /** Textured 3D mesh. */
  mesh: boolean;
  /** Overhead picture stitched from the photos. */
  orthophoto: boolean;
  /** Top-surface height grid (treetops, roofs). */
  surface: boolean;
  /** Photo-derived ground estimate. Not bare earth under trees: only ground the cameras saw. */
  groundEstimate: boolean;
}

export const DEFAULT_OUTPUTS: Outputs = { mesh: true, orthophoto: true, surface: true, groundEstimate: false };

export const SCALE_TEXT: Record<ScaleMode, string> = {
  local: "Local only: shape without real size. No feet, acres, distances or map position.",
  approximate: "Approximate, from the photos' GPS: size and position are roughly right (often off by several feet). Not a survey.",
  surveyed: "Surveyed ground control: size and position come from your control points; checkpoints you keep out test the result.",
};

export const HEIGHT_REF_TEXT: Record<HeightRef, string> = {
  ellipsoid: "Ellipsoid heights (WGS 84, from GNSS)",
  navd88: "NAVD88 elevations (US mapping heights)",
  unknown: "Not known",
};

// ------------------------------------------------------------------------------------------------- ground control

export type ControlCrs =
  | { kind: "geographic"; epsg: 4326; label: string }
  | { kind: "utm"; zone: number; south: boolean; ellipsoid: Ellipsoid; epsg: number | null; label: string };

export interface ControlMark { x: number; y: number; z: number; imX: number; imY: number; image: string; name: string; line: string }

export interface ControlFile {
  header: string;
  crs: ControlCrs | null;
  /** "m", "ft" (international or US survey foot), or null when the header says nothing (metres assumed by the processor). */
  units: "m" | "ft" | null;
  marks: ControlMark[];
  /** Point names in file order. */
  names: string[];
  problems: string[];
}

/** Reads the header's horizontal reference. */
export function parseControlCrs(header: string): { crs: ControlCrs | null; units: "m" | "ft" | null } {
  const h = header.trim();
  const units: "m" | "ft" | null = /\+units=(us-ft|ft)\b|\bfeet\b|\bft\b/i.test(h) ? "ft" : /\+units=m\b/i.test(h) ? "m" : null;
  let m = /^EPSG:(\d{4,5})$/i.exec(h);
  if (m) {
    const code = Number(m[1]);
    if (code === 4326) return { crs: { kind: "geographic", epsg: 4326, label: "Latitude/longitude (WGS 84)" }, units };
    if (code >= 32601 && code <= 32660) return { crs: { kind: "utm", zone: code - 32600, south: false, ellipsoid: WGS84, epsg: code, label: `UTM zone ${code - 32600}N (WGS 84)` }, units: units ?? "m" };
    if (code >= 32701 && code <= 32760) return { crs: { kind: "utm", zone: code - 32700, south: true, ellipsoid: WGS84, epsg: code, label: `UTM zone ${code - 32700}S (WGS 84)` }, units: units ?? "m" };
    if (code >= 26901 && code <= 26923) return { crs: { kind: "utm", zone: code - 26900, south: false, ellipsoid: GRS80, epsg: code, label: `UTM zone ${code - 26900}N (NAD83)` }, units: units ?? "m" };
    return { crs: null, units };
  }
  m = /^WGS84 UTM (\d{1,2})([NS])$/i.exec(h);
  if (m) {
    const zone = Number(m[1]), south = m[2].toUpperCase() === "S";
    if (zone >= 1 && zone <= 60) return { crs: { kind: "utm", zone, south, ellipsoid: WGS84, epsg: (south ? 32700 : 32600) + zone, label: `UTM zone ${zone}${south ? "S" : "N"} (WGS 84)` }, units: units ?? "m" };
  }
  if (/\+proj=utm/.test(h)) {
    const zone = Number(/\+zone=(\d{1,2})/.exec(h)?.[1]);
    const south = /\+south\b/.test(h);
    const nad83 = /\+datum=NAD83|\+ellps=GRS80/.test(h);
    if (zone >= 1 && zone <= 60) return { crs: { kind: "utm", zone, south, ellipsoid: nad83 ? GRS80 : WGS84, epsg: null, label: `UTM zone ${zone}${south ? "S" : "N"} (${nad83 ? "NAD83" : "WGS 84"})` }, units };
  }
  if (/\+proj=longlat/.test(h) && /WGS84/i.test(h)) return { crs: { kind: "geographic", epsg: 4326, label: "Latitude/longitude (WGS 84)" }, units };
  return { crs: null, units };
}

/** Parses a gcp_list.txt. Never throws; problems come back in plain words. */
export function parseControlFile(text: string): ControlFile {
  const lines = text.replace(/^\uFEFF/, "").split(/\r?\n/).map((l) => l.trim()).filter((l) => l && !l.startsWith("#"));
  const header = lines[0] ?? "";
  const { crs, units } = parseControlCrs(header);
  const problems: string[] = [];
  if (!header) problems.push("The control file is empty.");
  else if (!crs) problems.push(`The control file's first line ("${header.slice(0, 60)}") isn't a map reference the planner knows. Use EPSG:4326, a UTM zone (EPSG:326xx, 327xx, 269xx or "WGS84 UTM 10N"), or a proj string with +proj=utm.`);
  const marks: ControlMark[] = [];
  const names: string[] = [];
  let bad = 0;
  for (const line of lines.slice(1)) {
    const f = line.split(/\s+/);
    const [x, y, z, imX, imY] = f.slice(0, 5).map(Number);
    if (f.length < 6 || ![x, y, z, imX, imY].every(Number.isFinite)) { bad++; continue; }
    const name = f[6] ?? `${x.toFixed(3)},${y.toFixed(3)}`;
    marks.push({ x, y, z, imX, imY, image: f[5], name, line });
    if (!names.includes(name)) names.push(name);
  }
  if (bad) problems.push(`${bad} line${bad === 1 ? "" : "s"} in the control file couldn't be read (each needs x y z pixel-x pixel-y image [name]).`);
  if (header && !marks.length) problems.push("The control file has no control point marks.");
  return { header, crs, units, marks, names, problems };
}

/** One position per point name (the first mark's), as latitude/longitude when the reference is known. */
export function controlPointPositions(f: ControlFile): Map<string, { x: number; y: number; z: number; ll: LatLon | null }> {
  const out = new Map<string, { x: number; y: number; z: number; ll: LatLon | null }>();
  for (const m of f.marks) {
    if (out.has(m.name)) continue;
    out.set(m.name, { x: m.x, y: m.y, z: m.z, ll: controlToLatLon(f, m.x, m.y) });
  }
  return out;
}

export function controlToLatLon(f: ControlFile, x: number, y: number): LatLon | null {
  const c = f.crs;
  if (!c) return null;
  const k = f.units === "ft" ? 0.3048 : 1;
  if (c.kind === "geographic") return Math.abs(y) <= 90 && Math.abs(x) <= 180 ? { lat: y, lon: x } : null;
  return fromUtm(x * k, y * k, c.zone, c.south, c.ellipsoid);
}

export interface ControlCheck {
  /** Points used to fit the model (not checkpoints). */
  control: string[];
  checks: string[];
  problems: string[];
  warnings: string[];
}

/**
 * Validates a control file for a build: reference, axis order, units (against the photos' GPS when there is some),
 * the height reference (asked separately), and enough marks. Checkpoints are named by the pilot.
 */
export function checkControl(f: ControlFile, checkNames: ReadonlySet<string>, heightRef: HeightRef, photoCenter: LatLon | null): ControlCheck {
  const problems = [...f.problems], warnings: string[] = [];
  const control = f.names.filter((n) => !checkNames.has(n));
  const checks = f.names.filter((n) => checkNames.has(n));
  const c = f.crs;
  if (c?.kind === "utm" && f.marks.length) {
    const swapped = f.marks.filter((m) => m.x > 1_000_000 && m.y < 1_000_000).length;
    const badE = f.marks.filter((m) => !(m.x > 100_000 && m.x < 900_000)).length;
    if (swapped > f.marks.length / 2) problems.push("The control points' east and north look swapped (the first number should be the easting, around 100,000 to 900,000).");
    else if (badE > 0 && f.units !== "ft") problems.push(`${badE} control mark${badE === 1 ? " has" : "s have"} an easting outside the normal UTM range. Check the reference and the axis order.`);
  }
  if (c?.kind === "geographic" && f.marks.length) {
    const swapped = f.marks.filter((m) => Math.abs(m.x) <= 90 && Math.abs(m.y) > 90).length;
    if (swapped) problems.push("The control points' longitude and latitude look swapped (the first number should be the longitude).");
    else if (photoCenter && f.marks.every((m) => Math.abs(m.x - photoCenter.lat) < 1 && Math.abs(m.y - photoCenter.lon) < 1)) problems.push("The control points' longitude and latitude look swapped (the first number should be the longitude).");
  }
  if (c && photoCenter && !problems.length) {
    const pos = [...controlPointPositions(f).values()].map((p) => p.ll).filter((p): p is LatLon => !!p);
    const far = pos.filter((p) => distanceM(p, photoCenter) > 5000).length;
    if (far === pos.length && pos.length) {
      const asFeet = c.kind === "utm" && f.units !== "ft" ? fromUtm(f.marks[0].x * 0.3048, f.marks[0].y * 0.3048, c.zone, c.south, c.ellipsoid) : null;
      problems.push(asFeet && distanceM(asFeet, photoCenter) < 5000
        ? "The control points are miles from the photos, but would fit if they were in feet. Say the units in the first line (+units=us-ft) or convert them to metres."
        : "The control points are more than 3 miles from the photos. Check the reference, the units and the axis order.");
    } else if (far) warnings.push(`${far} control point${far === 1 ? " is" : "s are"} more than 3 miles from the photos.`);
  }
  if (heightRef === "unknown") problems.push("Say which height reference the control points use (ellipsoid or NAVD88). It's checked separately from the map reference.");
  const marksPer = (n: string) => f.marks.filter((m) => m.name === n).length;
  if (control.length < 3) problems.push(`At least 3 control points are needed to fit the model (there ${control.length === 1 ? "is" : "are"} ${control.length} besides the checkpoints).`);
  else if (control.length < 5) warnings.push("5 or more control points spread around the area give a much better fit.");
  const thin = control.filter((n) => marksPer(n) < 3);
  if (thin.length) warnings.push(`${thin.join(", ")} ${thin.length === 1 ? "is" : "are"} marked in fewer than 3 photos.`);
  if (!checks.length) warnings.push("No checkpoints are kept out, so the result's accuracy stays unknown.");
  return { control, checks, problems, warnings };
}

/** The control file the processor gets: the header and the control marks only (checkpoints left out). */
export function controlFileForProcessor(f: ControlFile, checkNames: ReadonlySet<string>): string {
  return [f.header, ...f.marks.filter((m) => !checkNames.has(m.name)).map((m) => m.line)].join("\n") + "\n";
}

export interface CheckResidual { name: string; dzM: number | null; note: string }

/**
 * Vertical residuals at the checkpoints: the result's height near each checkpoint (sampleZ, in the control file's
 * reference and units) minus the surveyed height. Horizontal error isn't measured here and is reported as unknown.
 */
export function checkpointResiduals(f: ControlFile, checkNames: ReadonlySet<string>, sampleZ: (x: number, y: number) => number | null):
  { rows: CheckResidual[]; rmseM: number | null; text: string } {
  const pos = controlPointPositions(f);
  const k = f.units === "ft" ? 0.3048 : 1;
  const rows: CheckResidual[] = [];
  for (const name of f.names) {
    if (!checkNames.has(name)) continue;
    const p = pos.get(name)!;
    const z = sampleZ(p.x, p.y);
    rows.push(z == null ? { name, dzM: null, note: "no model points nearby" } : { name, dzM: (z - p.z) * k, note: "" });
  }
  const got = rows.filter((r) => r.dzM != null).map((r) => r.dzM!);
  const rmseM = got.length ? Math.sqrt(got.reduce((s, v) => s + v * v, 0) / got.length) : null;
  const text = !rows.length ? "Accuracy unknown: no checkpoints were kept out."
    : rmseM == null ? "Accuracy unknown: the model has no points near the checkpoints."
    : `Height error at ${got.length} checkpoint${got.length === 1 ? "" : "s"}: ${rmseM.toFixed(2)} m RMS. Sideways error isn't measured here.`;
  return { rows, rmseM, text };
}

// ------------------------------------------------------------------------------------------------- processor options

export interface BuildSettings {
  scale: ScaleMode;
  heightRef: HeightRef;
  outputs: Outputs;
  quality: Quality;
  /** Point names kept out as checkpoints (surveyed only). */
  checks: string[];
  /** Undo the skew of photos taken while moving (OpenDroneMap's rolling-shutter). */
  rollingShutter: boolean;
  /** A measured sensor readout (ms) for every photo, or null to use OpenDroneMap's list. */
  readoutMs: number | null;
}

export const DEFAULT_BUILD: BuildSettings = { scale: "approximate", heightRef: "unknown", outputs: { ...DEFAULT_OUTPUTS }, quality: "medium", checks: [], rollingShutter: true, readoutMs: null };

/** The scale a build can actually claim: photos without GPS force local, surveyed needs a control file. */
export function effectiveScale(s: BuildSettings, withGps: number, hasControl: boolean): ScaleMode {
  if (s.scale === "surveyed" && hasControl) return "surveyed";
  if (s.scale === "local" || withGps === 0) return "local";
  return "approximate";
}

/** OpenDroneMap processing options ([{ name, value }], as NodeODM's /task/new/init takes them). */
export function processorOptions(s: BuildSettings, cameras: string[] = []): Array<{ name: string; value: string | boolean }> {
  // OpenDroneMap's fast-orthophoto skips the dense cloud and mesh and drapes the photos over the sparse model.
  if (s.quality === "preview") return [
    { name: "fast-orthophoto", value: true },
    { name: "feature-quality", value: "low" },
    { name: "skip-3dmodel", value: true },
    { name: "skip-orthophoto", value: false },
    { name: "dsm", value: false },
    { name: "dtm", value: false },
  ];
  const q = s.quality === "low" ? "low" : s.quality === "high" ? "high" : "medium";
  return [
    { name: "pc-quality", value: q },
    { name: "feature-quality", value: q },
    { name: "skip-3dmodel", value: !s.outputs.mesh },
    { name: "skip-orthophoto", value: !s.outputs.orthophoto },
    { name: "dsm", value: s.outputs.surface },
    { name: "dtm", value: s.outputs.groundEstimate },
    ...shutterOptions(shutterPlan(s, cameras)),
  ];
}
