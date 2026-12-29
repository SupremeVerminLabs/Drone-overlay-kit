/// <reference types="vite/client" />
// Worker for the point-cloud lidar fallback (core/ept.ts): downloads the USGS 3DEP EPT nodes along the corridor and decodes
// each LAZ file with laz-perf (Apache-2.0, by Hobu; WebAssembly bundled into this worker, no CDN). Adapted from Astra's
// pack 10 worker. Only index.nationalmap.gov and usgs-lidar-public.s3.amazonaws.com are fetched.
import { create } from "laz-perf/lib/worker";
import wasm from "laz-perf/lib/worker/laz-perf.wasm?url&inline";
import { EPT_HOSTS, eptToJson, readEptCorridor, type EptPoint, type ReadNode } from "../core/ept";
import type { LatLon } from "../core/types";
import { canopyFrom } from "../flight3d/trees";

const MAX_NODE_BYTES = 32_000_000;

async function get(url: string): Promise<Response> {
  const u = new URL(url);
  if (u.protocol !== "https:" || !EPT_HOSTS.has(u.hostname)) throw new Error("blocked address");
  const r = await fetch(url, { signal: AbortSignal.timeout(30_000), credentials: "omit", redirect: "error" });
  if (!r.ok) throw new Error(`3DEP request failed (${r.status})`);
  return r;
}

const lazReady = (async () => create({
  wasmBinary: wasm.startsWith("data:")
    ? Uint8Array.from(atob(wasm.split(",")[1]), (c) => c.charCodeAt(0)).buffer
    : await (await fetch(wasm)).arrayBuffer(),
}))();

const readNode: ReadNode = async (url, emit: (p: EptPoint) => void) => {
  const laz = await lazReady;
  const bytes = new Uint8Array(await (await get(url)).arrayBuffer());
  const h = new DataView(bytes.buffer);
  if (bytes.length < 227 || bytes.length > MAX_NODE_BYTES || h.getUint32(0) !== 0x4c415346) throw new Error("not a LAZ file");
  const scale = [131, 139, 147].map((i) => h.getFloat64(i, true));
  const offset = [155, 163, 171].map((i) => h.getFloat64(i, true));
  const input = laz._malloc(bytes.length), decoder = new laz.LASZip();
  let ptr = 0;
  try {
    laz.HEAPU8.set(bytes, input);
    decoder.open(input, bytes.length);
    const count = decoder.getCount(), stride = decoder.getPointLength(), format = decoder.getPointFormat() & 63;
    if (stride < 20 || stride > 4096 || format > 10 || count <= 0 || count > 2_000_000) throw new Error("unsupported LAZ");
    ptr = laz._malloc(stride);
    let rec = new DataView(laz.HEAPU8.buffer, ptr, stride);
    const coord = (i: number) => rec.getInt32(i * 4, true) * scale[i] + offset[i];
    for (let i = 0; i < count; i++) {
      decoder.getPoint(ptr);
      // laz-perf may grow its memory while decoding; re-point the view when it does.
      if (rec.buffer !== laz.HEAPU8.buffer) rec = new DataView(laz.HEAPU8.buffer, ptr, stride);
      const flags = rec.getUint8(15);
      const classification = format < 6 ? flags & 31 : rec.getUint8(16);
      const withheld = !!(flags & (format < 6 ? 128 : 4));
      emit({ x: coord(0), y: coord(1), z: coord(2), classification, withheld });
    }
  } finally {
    decoder.delete();
    if (ptr) laz._free(ptr);
    laz._free(input);
  }
};

self.onmessage = async (e: MessageEvent<{ route: LatLon[]; marginM: number; wires?: boolean; separate?: boolean; canopy?: boolean }>) => {
  try {
    await lazReady;
    const grid = await readEptCorridor(e.data.route, e.data.marginM, async (url) => (await get(url)).json(), readNode,
      (nodes) => self.postMessage({ nodes }), { wires: !!e.data.wires, separate: !!e.data.separate, canopy: !!e.data.canopy });
    // The canopy model is worked out here, off the page; only it (not the raw returns) goes back.
    const canopy = grid.canopy && !grid.incomplete ? canopyFrom(grid.canopy, grid.size) : undefined;
    delete grid.canopy;
    self.postMessage({ grid: eptToJson(grid), canopy });
  } catch (err) {
    self.postMessage({ failed: String((err as Error)?.message ?? err) });
  }
};
