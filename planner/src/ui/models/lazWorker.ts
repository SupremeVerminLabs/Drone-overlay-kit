/// <reference types="vite/client" />
// Models viewer: decodes a whole LAZ point cloud with laz-perf (WebAssembly bundled into this worker, no network) and
// parses each record with core/models/pointCloud.ts, keeping at most maxPoints spread through the file. Withheld and
// noise points are dropped; nothing is invented.
import { create } from "laz-perf/lib/worker";
import wasm from "laz-perf/lib/worker/laz-perf.wasm?url&inline";
import { CloudBuilder, decodeLasRecord, originOf, readLasHeader } from "../../core/models/pointCloud";

const lazReady = (async () => create({
  wasmBinary: wasm.startsWith("data:")
    ? Uint8Array.from(atob(wasm.split(",")[1]), (c) => c.charCodeAt(0)).buffer
    : await (await fetch(wasm)).arrayBuffer(),
}))();

self.onmessage = async (e: MessageEvent<{ bytes: Uint8Array; maxPoints: number }>) => {
  const { bytes, maxPoints } = e.data;
  try {
    const h = readLasHeader(bytes);
    const laz = await lazReady;
    const input = laz._malloc(bytes.length), decoder = new laz.LASZip();
    let ptr = 0;
    try {
      laz.HEAPU8.set(bytes, input);
      decoder.open(input, bytes.length);
      const count = decoder.getCount(), stride = decoder.getPointLength(), format = decoder.getPointFormat() & 63;
      if (stride < 20 || stride > 4096 || format > 10 || count <= 0) throw new Error("This LAZ file's points can't be read.");
      ptr = laz._malloc(stride);
      const keepEvery = Math.max(1, Math.ceil(count / maxPoints));
      const cb = new CloudBuilder(Math.ceil(count / keepEvery), originOf(h.bounds));
      let rec = new DataView(laz.HEAPU8.buffer, ptr, stride);
      for (let i = 0; i < count; i++) {
        decoder.getPoint(ptr);
        if (i % keepEvery) continue;
        if (rec.buffer !== laz.HEAPU8.buffer) rec = new DataView(laz.HEAPU8.buffer, ptr, stride);
        const p = decodeLasRecord(rec, 0, format, h);
        if (p.withheld || p.cls === 7 || p.cls === 18) continue;
        cb.add(p.x, p.y, p.z, p.cls, p.r, p.g, p.b, p.hasRgb);
        if (i % 500000 === 0) self.postMessage({ progress: i / count });
      }
      const c = cb.finish({ crs: h.crs, format: "laz", inFile: count });
      const transfer = [c.xyz.buffer, ...(c.rgb ? [c.rgb.buffer] : []), ...(c.cls ? [c.cls.buffer] : [])];
      (self as unknown as Worker).postMessage({ cloud: c }, transfer as Transferable[]);
    } finally {
      decoder.delete();
      if (ptr) laz._free(ptr);
      laz._free(input);
    }
  } catch (err) {
    self.postMessage({ failed: String((err as Error)?.message ?? err) });
  }
};
