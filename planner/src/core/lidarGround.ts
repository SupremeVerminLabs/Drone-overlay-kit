// A lidar point cloud (LAS or LAZ, e.g. a USGS 3DEP tile) turned into a ground model for the Mission tab: the points the
// file classifies as ground (LAS class 2) are averaged into square cells, and small gaps (under trees and roofs) are
// filled from the cells round them. Only UTM files in metres are read; anything else gets a plain refusal.
import { GeoTiffError, type GeoTiffGrid } from "./geotiff";
import type { PointCloud } from "./models/pointCloud";
import { GRS80, WGS84 } from "./utm";

/** Most cells in one ground model (32 MB of heights plus counts). The cell size grows until the area fits. */
export const LIDAR_GROUND_MAX_CELLS = 8_000_000;
/** Most points read from one file for the ground (spread evenly through it). */
export const LIDAR_GROUND_MAX_POINTS = 6_000_000;
/** Gap filling passes: each fills cells with 3 or more filled neighbours, so gaps about 4 cells across close. */
const FILL_PASSES = 2;

/** The ground model grid from a point cloud's ground points. cellM is the smallest cell used. */
export function groundGridFromCloud(c: PointCloud, cellM = 1): GeoTiffGrid {
  const crs = c.crs;
  if (!crs || crs.kind !== "utm") {
    throw new GeoTiffError(`This point cloud is in ${crs?.label ?? "a map reference it doesn't name"}. The planner reads lidar ground only in a UTM zone (metres): use a USGS tile in UTM, or a GeoTIFF ground model.`);
  }
  if (!c.cls) throw new GeoTiffError("This point cloud has no classes, so its ground points can't be told apart from trees and roofs. Use a classified lidar file (USGS tiles are), or a GeoTIFF ground model.");
  let n = 0, minX = Infinity, minY = Infinity, maxX = -Infinity, maxY = -Infinity;
  const [ox, oy, oz] = c.origin;
  for (let i = 0; i < c.count; i++) {
    if (c.cls[i] !== 2) continue;
    const x = c.xyz[i * 3] + ox, y = c.xyz[i * 3 + 1] + oy;
    n++;
    if (x < minX) minX = x; if (x > maxX) maxX = x;
    if (y < minY) minY = y; if (y > maxY) maxY = y;
  }
  if (n < 10) throw new GeoTiffError("This point cloud has no ground points (LAS class 2), so it can't be used for ground heights. Use a classified lidar file, or a GeoTIFF ground model.");
  const spanX = Math.max(maxX - minX, 0.01), spanY = Math.max(maxY - minY, 0.01);
  // About one ground point per cell at least, then whatever fits the cap.
  let cell = Math.max(cellM, Math.ceil(Math.sqrt((spanX * spanY) / n) * 2) / 2);
  while ((Math.floor(spanX / cell) + 1) * (Math.floor(spanY / cell) + 1) > LIDAR_GROUND_MAX_CELLS) cell *= 2;
  const width = Math.floor(spanX / cell) + 1, height = Math.floor(spanY / cell) + 1;
  const sum = new Float32Array(width * height), cnt = new Uint16Array(width * height);
  for (let i = 0; i < c.count; i++) {
    if (c.cls[i] !== 2) continue;
    const col = Math.floor((c.xyz[i * 3] + ox - minX) / cell), row = Math.floor((maxY - (c.xyz[i * 3 + 1] + oy)) / cell);
    const k = row * width + col;
    if (cnt[k] === 65535) continue;
    // Heights relative to the file's origin keep float32 sums exact enough.
    sum[k] += c.xyz[i * 3 + 2]; cnt[k]++;
  }
  let data: Float32Array = new Float32Array(width * height);
  // the same sanity range as the GeoTIFF reader: anything outside it is no data, never a height
  for (let k = 0; k < data.length; k++) { const v = cnt[k] ? sum[k] / cnt[k] + oz : NaN; data[k] = v >= -1000 && v <= 10000 ? v : NaN; }
  for (let pass = 0; pass < FILL_PASSES; pass++) data = fillGaps(data, width, height);
  const nad = crs.datum === "NAD83";
  return {
    width, height, data,
    crs: { kind: "utm", epsg: crs.epsg ?? (nad ? 26900 : 32600) + crs.zone, zone: crs.zone, south: crs.south, ellipsoid: nad ? GRS80 : WGS84, label: crs.label },
    originX: minX + cell / 2, originY: maxY - cell / 2, dx: cell, dy: -cell,
  };
}

/** One pass: an empty cell with 3 or more filled neighbours (of 8) gets their average. */
export function fillGaps(d: Float32Array, w: number, h: number): Float32Array {
  const out = d.slice();
  for (let r = 0; r < h; r++) for (let col = 0; col < w; col++) {
    if (!Number.isNaN(d[r * w + col])) continue;
    let s = 0, k = 0;
    for (let dr = -1; dr <= 1; dr++) for (let dc = -1; dc <= 1; dc++) {
      const rr = r + dr, cc = col + dc;
      if ((dr || dc) && rr >= 0 && rr < h && cc >= 0 && cc < w) { const v = d[rr * w + cc]; if (!Number.isNaN(v)) { s += v; k++; } }
    }
    if (k >= 3) out[r * w + col] = s / k;
  }
  return out;
}
