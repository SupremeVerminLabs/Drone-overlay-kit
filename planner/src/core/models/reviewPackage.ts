// Models, phone review copy (W19): writes the .dsreview zip described in docs/REVIEW_PACKAGE.md (the phone reads it,
// app/ ReviewPackage.kt). Points thinned to the 2,000,000 cap, optional ground grid, coverage mask. Findings are always
// empty in phase 1. The pilot can leave the location out: then origin and crs are null and only shapes travel.
import JSZip from "jszip";
import { elevationColor } from "./glb";
import { writeGrayPng } from "./png";
import { thinCloud, type Coverage, type PointCloud } from "./pointCloud";
import { frameToLatLon, type GroundGrid, type ModelFrame } from "./ground";
import type { ScaleMode } from "./scale";

export const REVIEW_MAX_POINTS = 2_000_000;
export const REVIEW_MAX_BYTES = 200 * 1024 * 1024;

export interface ReviewInput {
  name: string;
  createdBy: string;
  createdAt: string;
  scale: ScaleMode;
  frame: ModelFrame;
  /** In the frame (its origin is the frame's origin). */
  points: PointCloud;
  pointsSource: string;
  pointsDate: string | null;
  coverage: Coverage | null;
  ground: { grid: GroundGrid; name: string; source: string; date: string | null; aligned: boolean } | null;
  includeLocation: boolean;
  maxPoints?: number;
}

export interface ReviewJson {
  format: "dronesurvey-review"; version: 1; name: string; createdBy: string; createdAt: string; scale: ScaleMode;
  crs: string | null; origin: { lat: number; lon: number; altM: number } | null;
  bounds: { minX: number; minY: number; minZ: number; maxX: number; maxY: number; maxZ: number };
  layers: Array<{ id: string; kind: "points" | "ground" | "coverage" | "image"; name: string; file: string; source: string; date: string | null; aligned: boolean; notes: string }>;
  findings: never[];
}

export function pointsBytes(c: PointCloud): Uint8Array {
  const out = new Uint8Array(8 + c.count * 16), dv = new DataView(out.buffer);
  out.set([0x44, 0x53, 0x50, 0x54]); dv.setUint32(4, c.count, true);
  let lo = Infinity, hi = -Infinity;
  if (!c.rgb) for (let i = 0; i < c.count; i++) { const z = c.xyz[i * 3 + 2]; if (z < lo) lo = z; if (z > hi) hi = z; }
  for (let i = 0; i < c.count; i++) {
    const o = 8 + i * 16;
    dv.setFloat32(o, c.xyz[i * 3], true); dv.setFloat32(o + 4, c.xyz[i * 3 + 1], true); dv.setFloat32(o + 8, c.xyz[i * 3 + 2], true);
    const rgb = c.rgb ? [c.rgb[i * 3], c.rgb[i * 3 + 1], c.rgb[i * 3 + 2]] : elevationColor(c.xyz[i * 3 + 2], lo, hi);
    out[o + 12] = rgb[0]; out[o + 13] = rgb[1]; out[o + 14] = rgb[2]; out[o + 15] = 0;
  }
  return out;
}

export function groundBytes(g: GroundGrid): Uint8Array {
  const out = new Uint8Array(24 + g.heights.length * 4), dv = new DataView(out.buffer);
  out.set([0x44, 0x53, 0x47, 0x52]);
  dv.setUint32(4, g.cols, true); dv.setUint32(8, g.rows, true);
  dv.setFloat32(12, g.cellM, true); dv.setFloat32(16, g.originX, true); dv.setFloat32(20, g.originY, true);
  for (let k = 0; k < g.heights.length; k++) dv.setFloat32(24 + k * 4, g.heights[k], true);
  return out;
}

/** Coverage as a PNG, north at the top: white = supported, black = not. */
export function coveragePng(cov: Coverage): Uint8Array {
  const px = new Uint8Array(cov.cols * cov.rows);
  for (let r = 0; r < cov.rows; r++) for (let c = 0; c < cov.cols; c++) px[r * cov.cols + c] = cov.supported[(cov.rows - 1 - r) * cov.cols + c] ? 255 : 0;
  return writeGrayPng(px, cov.cols, cov.rows);
}

/** Builds the review copy. Throws (plain words) when it would pass the size cap. */
export async function writeReviewPackage(r: ReviewInput): Promise<{ bytes: Uint8Array; json: ReviewJson; thinnedFrom: number; points: number }> {
  const pts = thinCloud(r.points, Math.min(REVIEW_MAX_POINTS, r.maxPoints ?? REVIEW_MAX_POINTS));
  const b = { minX: Infinity, minY: Infinity, minZ: Infinity, maxX: -Infinity, maxY: -Infinity, maxZ: -Infinity };
  const grow = (x: number, y: number, z: number) => {
    if (x < b.minX) b.minX = x; if (x > b.maxX) b.maxX = x; if (y < b.minY) b.minY = y; if (y > b.maxY) b.maxY = y; if (z < b.minZ) b.minZ = z; if (z > b.maxZ) b.maxZ = z;
  };
  for (let i = 0; i < pts.count; i++) grow(pts.xyz[i * 3], pts.xyz[i * 3 + 1], pts.xyz[i * 3 + 2]);
  if (r.ground) {
    const g = r.ground.grid;
    for (let k = 0; k < g.heights.length; k++) if (!Number.isNaN(g.heights[k])) grow(g.originX + ((k % g.cols) + 0.5) * g.cellM, g.originY - (Math.floor(k / g.cols) + 0.5) * g.cellM, g.heights[k]);
  }
  if (!Number.isFinite(b.minX)) Object.assign(b, { minX: 0, minY: 0, minZ: 0, maxX: 0, maxY: 0, maxZ: 0 });
  const ll = r.includeLocation && r.scale !== "local" ? frameToLatLon(r.frame, 0, 0) : null;
  const crs = ll && r.frame.crs?.kind === "utm" && r.frame.crs.epsg ? `EPSG:${r.frame.crs.epsg}` : null;
  const json: ReviewJson = {
    format: "dronesurvey-review", version: 1, name: r.name.slice(0, 120), createdBy: r.createdBy, createdAt: r.createdAt, scale: r.scale,
    crs, origin: ll ? { lat: ll.lat, lon: ll.lon, altM: r.frame.origin[2] } : null, bounds: b, layers: [], findings: [],
  };
  const zip = new JSZip();
  zip.file("points.bin", pointsBytes(pts));
  json.layers.push({ id: "model", kind: "points", name: "Model points", file: "points.bin", source: r.pointsSource, date: r.pointsDate, aligned: true,
    notes: pts.count < r.points.count ? `Thinned from ${r.points.count.toLocaleString("en-US")} points for the phone.` : "" });
  if (r.coverage) {
    zip.file("coverage.png", coveragePng(r.coverage));
    json.layers.push({ id: "coverage", kind: "coverage", name: "Where the model is supported", file: "coverage.png", source: r.coverage.rule, date: r.pointsDate, aligned: true, notes: "" });
  }
  if (r.ground) {
    zip.file("ground.bin", groundBytes(r.ground.grid));
    json.layers.push({ id: "ground", kind: "ground", name: r.ground.name, file: "ground.bin", source: r.ground.source, date: r.ground.date, aligned: r.ground.aligned,
      notes: r.ground.aligned ? "" : "Not aligned with the model: shown on its own only." });
  }
  zip.file("review.json", JSON.stringify(json, null, 2));
  const bytes = await zip.generateAsync({ type: "uint8array", compression: "DEFLATE", compressionOptions: { level: 6 } });
  if (bytes.length > REVIEW_MAX_BYTES) throw new Error(`The review copy would be ${(bytes.length / 2 ** 20).toFixed(0)} MB, over the phone's 200 MB limit. Leave the ground out or thin the points further.`);
  return { bytes, json, thinnedFrom: r.points.count, points: pts.count };
}

/** Reads a review copy back (used to confirm a written copy before saying it's done, and in tests). */
export async function readReviewPackage(bytes: Uint8Array): Promise<{ json: ReviewJson; points: number; ground: { cols: number; rows: number } | null }> {
  if (bytes.length > REVIEW_MAX_BYTES) throw new Error("over 200 MB");
  const zip = await JSZip.loadAsync(bytes);
  const j = JSON.parse(await zip.file("review.json")!.async("string")) as ReviewJson;
  if (j.format !== "dronesurvey-review" || j.version !== 1) throw new Error("not a version 1 review copy");
  const layer = (kind: string) => j.layers.find((l) => l.kind === kind);
  const pl = layer("points");
  const pb = pl ? await zip.file(pl.file)!.async("uint8array") : null;
  let points = 0;
  if (pb) {
    const dv = new DataView(pb.buffer, pb.byteOffset, pb.byteLength);
    if (String.fromCharCode(...pb.subarray(0, 4)) !== "DSPT") throw new Error("points file header");
    points = dv.getUint32(4, true);
    if (pb.length !== 8 + points * 16 || points > REVIEW_MAX_POINTS) throw new Error("points file length");
  }
  const gl = layer("ground");
  let ground: { cols: number; rows: number } | null = null;
  if (gl) {
    const gb = await zip.file(gl.file)!.async("uint8array");
    const dv = new DataView(gb.buffer, gb.byteOffset, gb.byteLength);
    if (String.fromCharCode(...gb.subarray(0, 4)) !== "DSGR") throw new Error("ground file header");
    ground = { cols: dv.getUint32(4, true), rows: dv.getUint32(8, true) };
    if (gb.length !== 24 + ground.cols * ground.rows * 4) throw new Error("ground file length");
  }
  return { json: j, points, ground };
}
