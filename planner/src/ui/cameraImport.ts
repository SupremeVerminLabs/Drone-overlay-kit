/// <reference types="vite/client" />
// "Add camera check photos": reads the photos of a camera check flight, matches neighbouring pairs in a worker, and adds
// the places where they saw something taller than the lidar to the obstacle heights (core/cameraCheck.ts). Raises only:
// nothing here can lower a height. The raises stay for this session; the saved mission records the camera source.
import type { ElevationFn, LatLon } from "../core/types";
import type { SurfaceModel } from "../core/surface";
import { finishCameraCheck, prepareCameraCheck, type CameraCheckResult } from "../core/cameraCheck";
import { photoPoseFromJpeg, type PhotoPose } from "../core/photoPose";
import type { Gray, StereoPoint } from "../core/stereo";

/** Photos are decoded at this width at most (the matcher works at 1024 px or less). */
const DECODE_WIDTH = 1024;

async function toGray(bytes: Uint8Array, pose: PhotoPose): Promise<Gray> {
  const w = Math.min(DECODE_WIDTH, pose.widthPx), h = Math.round((w * pose.heightPx) / pose.widthPx);
  const bmp = await createImageBitmap(new Blob([bytes as BlobPart], { type: "image/jpeg" }), { resizeWidth: w, resizeHeight: h, resizeQuality: "high" });
  const canvas = new OffscreenCanvas(bmp.width, bmp.height);
  const ctx = canvas.getContext("2d", { willReadFrequently: true });
  if (!ctx) throw new Error("no canvas");
  ctx.drawImage(bmp, 0, 0);
  bmp.close();
  const img = ctx.getImageData(0, 0, canvas.width, canvas.height).data;
  const out = new Uint8Array(canvas.width * canvas.height);
  for (let i = 0, j = 0; j < out.length; i += 4, j++) out[j] = (img[i] * 77 + img[i + 1] * 150 + img[i + 2] * 29) >> 8;
  return { width: canvas.width, height: canvas.height, data: out };
}

export interface CameraImportOutcome { result: CameraCheckResult | null; cancelled: boolean; error?: string; unreadable: string[]; dropped: number }

/**
 * Picks and processes the photos. progress(text) reports each stage. On success the model gains the camera source and
 * its raises (earlier raises from the same flight are replaced).
 */
export async function importCameraPhotos(model: SurfaceModel, elev: ElevationFn | null, takeoff: LatLon, progress: (t: string) => void): Promise<CameraImportOutcome> {
  const api = window.planner;
  if (!api?.openPhotos || !api.readPhoto) return { result: null, cancelled: false, error: "Photos can be added only in the Windows app.", unreadable: [], dropped: 0 };
  const picked = await api.openPhotos();
  if (!picked) return { result: null, cancelled: true, unreadable: [], dropped: 0 };
  const photos: Array<{ name: string; pose: PhotoPose; gray: Gray }> = [];
  const unreadable: string[] = [];
  for (let n = 0; n < picked.names.length; n++) {
    progress(`Reading photo ${n + 1} of ${picked.names.length}…`);
    const name = picked.names[n];
    try {
      const bytes = await api.readPhoto(n);
      const pose = bytes ? photoPoseFromJpeg(bytes) : null;
      if (!bytes || !pose) { unreadable.push(name); continue; }
      photos.push({ name, pose, gray: await toGray(bytes, pose) });
    } catch { unreadable.push(name); }
  }
  const prep = prepareCameraCheck(photos, elev, takeoff);
  const results: StereoPoint[][] = prep.pairs.map(() => []);
  if (prep.pairs.length) {
    const { default: CameraWorker } = await import("./cameraWorker?worker&inline");
    const w: Worker = new CameraWorker();
    try {
      await new Promise<void>((resolve, reject) => {
        let got = 0;
        w.onmessage = (e: MessageEvent<{ k?: number; xyz?: Float32Array; done?: boolean }>) => {
          if (e.data.done) { resolve(); return; }
          const { k, xyz } = e.data;
          if (k == null || !xyz) return;
          const pts: StereoPoint[] = [];
          for (let i = 0; i + 2 < xyz.length; i += 3) pts.push({ x: xyz[i], y: xyz[i + 1], z: xyz[i + 2], u: 0, v: 0, d: 0, score: 0 });
          results[k] = pts;
          progress(`Matching photo pairs: ${++got} of ${prep.pairs.length}…`);
        };
        w.onerror = () => reject(new Error("the photo matcher stopped"));
        w.postMessage({ views: prep.views, pairs: prep.pairs });
      });
    } catch (e) {
      return { result: null, cancelled: false, error: (e as Error).message, unreadable, dropped: picked.dropped };
    } finally { w.terminate(); }
  }
  const result = finishCameraCheck(prep, results, model, elev, takeoff);
  model.clearRaises(result.source.id);
  if (result.raises.length || result.pairsUsed) {
    model.addSource(result.source);
    model.addRaises(result.raises);
  }
  return { result, cancelled: false, unreadable, dropped: picked.dropped };
}

/** What happened, in plain words, for a dialog. */
export function cameraImportText(o: CameraImportOutcome): string[] {
  if (o.error) return [`The camera check photos couldn't be used: ${o.error}`];
  const r = o.result;
  if (!r) return [];
  const lines = [
    `${r.pairsUsed} photo pair${r.pairsUsed === 1 ? "" : "s"} matched into ${r.points.toLocaleString("en-US")} points.`,
    r.raises.length
      ? `${r.raises.length} place${r.raises.length === 1 ? "" : "s"} stood taller than the lidar, so the heights there were raised. Nothing was lowered.`
      : "Nothing stood taller than the lidar, so no height changed.",
    ...r.notes,
  ];
  if (o.unreadable.length) lines.push(`${o.unreadable.length} file${o.unreadable.length === 1 ? "" : "s"} had no drone position in their details and were skipped: ${o.unreadable.slice(0, 5).join(", ")}${o.unreadable.length > 5 ? "…" : ""}.`);
  if (r.rejected.length) lines.push(`${r.rejected.length} photo${r.rejected.length === 1 ? " wasn't" : "s weren't"} used. First reason: ${r.rejected[0].name}: ${r.rejected[0].why}`);
  if (o.dropped) lines.push(`Only the first 400 photos were read (${o.dropped} more were picked).`);
  lines.push("The raised heights stay while the planner is open. Thin wires and bare snags still can't be seen in photos.");
  return lines;
}
