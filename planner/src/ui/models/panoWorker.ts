// Stitches a 360 panorama off the page's thread (core/models/panorama.ts): decodes each photo at the size the output
// needs, lines them up, draws the equirectangular picture and encodes it as a photo-sphere JPEG.
import { focalPx, outputWidth, stitch, tagAs360, type PanoShot } from "../../core/models/panorama";

export interface PanoIn { bytes: Uint8Array; yaw: number; pitch: number; roll: number; f35: number; zoom: number | null }
export type PanoMsg =
  | { kind: "progress"; stage: string; f: number }
  | { kind: "done"; jpeg: Uint8Array; w: number; h: number; filled: number; turnsDeg: number[]; gains: number[]; pairsUsed: number; pairsTotal: number; missDeg: { median: number; worst: number }; unreadable: number }
  | { kind: "error"; message: string };

const post = (m: PanoMsg, t: Transferable[] = []) => self.postMessage(m, { transfer: t });

self.onmessage = async (e: MessageEvent<{ photos: PanoIn[] }>) => {
  try {
    const photos = e.data.photos;
    const shots: PanoShot[] = [];
    let W = 0, unreadable = 0;
    for (let k = 0; k < photos.length; k++) {
      post({ kind: "progress", stage: "Opening the photos", f: k / photos.length });
      const p = photos[k];
      let bmp: ImageBitmap;
      try { bmp = await createImageBitmap(new Blob([p.bytes as BlobPart], { type: "image/jpeg" })); } catch { unreadable++; continue; }
      const fFull = focalPx(p.f35, bmp.width, bmp.height, p.zoom)!;
      if (!W) W = outputWidth(fFull);
      // Decode just big enough for the output's detail (a little over), never bigger than the photo.
      const s = Math.min(1, (1.1 * W) / (2 * Math.PI) / fFull), w = Math.round(bmp.width * s), h = Math.round(bmp.height * s);
      bmp.close();
      const small = await createImageBitmap(new Blob([p.bytes as BlobPart], { type: "image/jpeg" }), { resizeWidth: w, resizeHeight: h, resizeQuality: "high" });
      const c = new OffscreenCanvas(w, h), g = c.getContext("2d")!;
      g.drawImage(small, 0, 0);
      small.close();
      shots.push({ img: { w, h, data: g.getImageData(0, 0, w, h).data }, yawDeg: p.yaw, pitchDeg: p.pitch, rollDeg: p.roll, fPx: fFull * s });
    }
    if (shots.length < 2) { post({ kind: "error", message: "Fewer than 2 of the photos could be opened." }); return; }
    const r = stitch(shots, W, (stage, f) => post({ kind: "progress", stage, f }));
    shots.length = 0;
    post({ kind: "progress", stage: "Saving the picture", f: 0 });
    const c = new OffscreenCanvas(r.out.w, r.out.h);
    c.getContext("2d")!.putImageData(new ImageData(r.out.data as Uint8ClampedArray<ArrayBuffer>, r.out.w, r.out.h), 0, 0);
    const jpeg = tagAs360(new Uint8Array(await (await c.convertToBlob({ type: "image/jpeg", quality: 0.92 })).arrayBuffer()), r.out.w, r.out.h);
    post({ kind: "done", jpeg, w: r.out.w, h: r.out.h, filled: r.filled, turnsDeg: r.turnsDeg, gains: r.gains, pairsUsed: r.pairs.filter((p) => p.used).length, pairsTotal: r.pairs.length, missDeg: r.missDeg, unreadable }, [jpeg.buffer]);
  } catch (err) {
    post({ kind: "error", message: (err as Error).message || "The panorama couldn't be stitched." });
  }
};
