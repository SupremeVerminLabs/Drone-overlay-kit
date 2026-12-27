// Models, exports (W18): a rotatable point model as glTF binary (.glb), written here (no library). Points only (mode 0)
// with POSITION and COLOR_0, recentred on the model's middle, turned to glTF's Y-up axes. Nothing else goes in: no file
// names, no map position, no notes, no extras. A shape can still identify a place; the export window says so.
import type { PointCloud } from "./pointCloud";

const MAGIC = 0x46546c67, JSON_CHUNK = 0x4e4f534a, BIN_CHUNK = 0x004e4942;

/** Colour for a height between lo and hi (blue, green, yellow, brown, white), as r, g, b 0..255. */
export function elevationColor(z: number, lo: number, hi: number): [number, number, number] {
  const t = hi > lo ? Math.max(0, Math.min(1, (z - lo) / (hi - lo))) : 0.5;
  const stops: Array<[number, number, number, number]> = [[0, 40, 70, 160], [0.25, 40, 150, 90], [0.5, 220, 210, 80], [0.75, 150, 100, 50], [1, 245, 245, 245]];
  for (let i = 1; i < stops.length; i++) if (t <= stops[i][0]) {
    const [t0, r0, g0, b0] = stops[i - 1], [t1, r1, g1, b1] = stops[i], f = (t - t0) / (t1 - t0);
    return [Math.round(r0 + (r1 - r0) * f), Math.round(g0 + (g1 - g0) * f), Math.round(b0 + (b1 - b0) * f)];
  }
  return [245, 245, 245];
}

/** Writes the cloud as a .glb. Points without colour get height colours. */
export function writePointsGlb(c: PointCloud): Uint8Array {
  const n = c.count;
  let minX = Infinity, minY = Infinity, minZ = Infinity, maxX = -Infinity, maxY = -Infinity, maxZ = -Infinity;
  for (let i = 0; i < n; i++) {
    const x = c.xyz[i * 3], y = c.xyz[i * 3 + 1], z = c.xyz[i * 3 + 2];
    if (x < minX) minX = x; if (x > maxX) maxX = x; if (y < minY) minY = y; if (y > maxY) maxY = y; if (z < minZ) minZ = z; if (z > maxZ) maxZ = z;
  }
  if (!n) { minX = minY = minZ = maxX = maxY = maxZ = 0; }
  const cx = (minX + maxX) / 2, cy = (minY + maxY) / 2;
  const pos = new Float32Array(n * 3), col = new Uint8Array(n * 4);
  const pmin = [Infinity, Infinity, Infinity], pmax = [-Infinity, -Infinity, -Infinity];
  for (let i = 0; i < n; i++) {
    // East-north-up to glTF's right-up-toward-viewer: x = east, y = up, z = south.
    const gx = c.xyz[i * 3] - cx, gy = c.xyz[i * 3 + 2] - minZ, gz = -(c.xyz[i * 3 + 1] - cy);
    pos[i * 3] = gx; pos[i * 3 + 1] = gy; pos[i * 3 + 2] = gz;
    const v = [pos[i * 3], pos[i * 3 + 1], pos[i * 3 + 2]];
    for (let k = 0; k < 3; k++) { if (v[k] < pmin[k]) pmin[k] = v[k]; if (v[k] > pmax[k]) pmax[k] = v[k]; }
    const rgb = c.rgb ? [c.rgb[i * 3], c.rgb[i * 3 + 1], c.rgb[i * 3 + 2]] : elevationColor(c.xyz[i * 3 + 2], minZ, maxZ);
    col[i * 4] = rgb[0]; col[i * 4 + 1] = rgb[1]; col[i * 4 + 2] = rgb[2]; col[i * 4 + 3] = 255;
  }
  if (!n) { pmin.fill(0); pmax.fill(0); }
  const posBytes = pos.byteLength, colBytes = col.byteLength;
  const binLen = posBytes + colBytes; // both multiples of 4
  const gltf = {
    asset: { version: "2.0", generator: "DroneSurvey Planner" },
    scene: 0,
    scenes: [{ nodes: [0] }],
    nodes: [{ mesh: 0 }],
    meshes: [{ primitives: [{ attributes: { POSITION: 0, COLOR_0: 1 }, mode: 0 }] }],
    buffers: [{ byteLength: binLen }],
    bufferViews: [
      { buffer: 0, byteOffset: 0, byteLength: posBytes, target: 34962 },
      { buffer: 0, byteOffset: posBytes, byteLength: colBytes, target: 34962 },
    ],
    accessors: [
      { bufferView: 0, componentType: 5126, count: n, type: "VEC3", min: pmin, max: pmax },
      { bufferView: 1, componentType: 5121, normalized: true, count: n, type: "VEC4" },
    ],
  };
  let json = new TextEncoder().encode(JSON.stringify(gltf));
  const jsonPad = (4 - (json.length % 4)) % 4;
  if (jsonPad) { const j = new Uint8Array(json.length + jsonPad).fill(0x20); j.set(json); json = j; }
  const total = 12 + 8 + json.length + 8 + binLen;
  const out = new Uint8Array(total), dv = new DataView(out.buffer);
  dv.setUint32(0, MAGIC, true); dv.setUint32(4, 2, true); dv.setUint32(8, total, true);
  dv.setUint32(12, json.length, true); dv.setUint32(16, JSON_CHUNK, true); out.set(json, 20);
  let o = 20 + json.length;
  dv.setUint32(o, binLen, true); dv.setUint32(o + 4, BIN_CHUNK, true); o += 8;
  out.set(new Uint8Array(pos.buffer), o); out.set(col, o + posBytes);
  return out;
}

/** Reads a .glb's header and chunks (for checks after writing). Throws on a bad structure. */
export function readGlb(b: Uint8Array): { json: Record<string, unknown>; bin: Uint8Array } {
  const dv = new DataView(b.buffer, b.byteOffset, b.byteLength);
  if (b.length < 28 || dv.getUint32(0, true) !== MAGIC || dv.getUint32(4, true) !== 2) throw new Error("not a glTF 2.0 binary");
  if (dv.getUint32(8, true) !== b.length) throw new Error("length field doesn't match the file");
  const jl = dv.getUint32(12, true);
  if (dv.getUint32(16, true) !== JSON_CHUNK || jl % 4 || 20 + jl > b.length) throw new Error("bad JSON chunk");
  const json = JSON.parse(new TextDecoder().decode(b.subarray(20, 20 + jl))) as Record<string, unknown>;
  const o = 20 + jl;
  if (o === b.length) return { json, bin: new Uint8Array(0) };
  const bl = dv.getUint32(o, true);
  if (dv.getUint32(o + 4, true) !== BIN_CHUNK || bl % 4 || o + 8 + bl !== b.length) throw new Error("bad BIN chunk");
  return { json, bin: b.subarray(o + 8, o + 8 + bl) };
}
