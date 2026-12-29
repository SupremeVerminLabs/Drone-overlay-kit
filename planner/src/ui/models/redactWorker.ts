// Blur faces and number plates: runs the two detectors (onnxruntime-web, one thread, no network) on one photo or
// picture at a time, off the page's thread, and covers what they find. Model and runtime bytes come from the page,
// which reads them from the app's own files. The sums live in core/models/redact.ts.
import * as ort from "onnxruntime-web/wasm";
import { coverBoxes, decodeCenterFace, decodePlates, FACE_TILE, nms, PLATE_INPUT, PLATE_TILE, tiles, tileTensor, toPicture, type Box } from "../../core/models/redact";

export type RedactIn =
  | { kind: "init"; wasm: ArrayBuffer | null; face: Uint8Array; plates: Uint8Array }
  | { kind: "jpeg"; id: number; bytes: Uint8Array; quality: number; turn: boolean }
  | { kind: "rgba"; id: number; rgba: Uint8ClampedArray; w: number; h: number };
export type RedactOut =
  | { kind: "ready" }
  | { kind: "done"; id: number; boxes: Box[]; jpeg?: Uint8Array; rgba?: Uint8ClampedArray; w: number; h: number }
  | { kind: "error"; id: number | null; message: string };

let face: ort.InferenceSession | null = null, plates: ort.InferenceSession | null = null;

async function find(rgba: Uint8ClampedArray, w: number, h: number): Promise<Box[]> {
  const out: Box[] = [];
  for (const t of tiles(w, h, FACE_TILE, 128)) {
    const iw = Math.ceil(t.w / 32) * 32, ih = Math.ceil(t.h / 32) * 32;
    const r = await face!.run({ "input.1": new ort.Tensor("float32", tileTensor(rgba, w, t, iw, ih, 1, 1), [1, 3, ih, iw]) });
    const heat = r["537"];
    out.push(...toPicture(decodeCenterFace(heat.data as Float32Array, r["538"].data as Float32Array, r["539"].data as Float32Array, heat.dims[2], heat.dims[3], t.w, t.h), t, 1));
  }
  for (const t of tiles(w, h, PLATE_TILE, 96)) {
    const s = Math.min(PLATE_INPUT / t.w, PLATE_INPUT / t.h);
    const r = await plates!.run({ images: new ort.Tensor("float32", tileTensor(rgba, w, t, PLATE_INPUT, PLATE_INPUT, s, 255, 114), [1, 3, PLATE_INPUT, PLATE_INPUT]) });
    out.push(...toPicture(decodePlates(r.output0.data as Float32Array), t, s));
  }
  return nms(out, 0.3);
}

self.onmessage = async (e: MessageEvent<RedactIn>) => {
  const m = e.data;
  const post = (o: RedactOut, transfer: Transferable[] = []) => (self as unknown as Worker).postMessage(o, transfer);
  try {
    if (m.kind === "init") {
      ort.env.wasm.numThreads = 1; // no shared memory in the app's page
      if (m.wasm) ort.env.wasm.wasmBinary = m.wasm; // the app hands it over, since file:// pages can not fetch it
      ort.env.logLevel = "error";
      face = await ort.InferenceSession.create(m.face);
      plates = await ort.InferenceSession.create(m.plates);
      post({ kind: "ready" });
      return;
    }
    if (!face || !plates) throw new Error("The detectors aren't loaded.");
    if (m.kind === "rgba") {
      const boxes = await find(m.rgba, m.w, m.h);
      coverBoxes(m.rgba, m.w, m.h, boxes);
      post({ kind: "done", id: m.id, boxes, rgba: m.rgba, w: m.w, h: m.h }, [m.rgba.buffer]);
      return;
    }
    // A copy that keeps EXIF keeps its rotation tag, so it's read as stored; a copy without metadata is turned upright.
    const bmp = await createImageBitmap(new Blob([m.bytes as BlobPart], { type: "image/jpeg" }), { imageOrientation: m.turn ? "from-image" : "none" });
    const cv = new OffscreenCanvas(bmp.width, bmp.height), g = cv.getContext("2d")!;
    g.drawImage(bmp, 0, 0);
    const img = g.getImageData(0, 0, bmp.width, bmp.height);
    const boxes = await find(img.data, bmp.width, bmp.height);
    coverBoxes(img.data, bmp.width, bmp.height, boxes);
    g.putImageData(img, 0, 0);
    const jpeg = new Uint8Array(await (await cv.convertToBlob({ type: "image/jpeg", quality: m.quality })).arrayBuffer());
    post({ kind: "done", id: m.id, boxes, jpeg, w: bmp.width, h: bmp.height }, [jpeg.buffer]);
  } catch (err) {
    post({ kind: "error", id: "id" in m ? m.id : null, message: (err as Error).message });
  }
};
