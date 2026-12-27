// Reads each picked photo once (by number) for the intake list: SHA-256, metadata, and a blur score from a small copy
// decoded by the browser. Pure orchestration; the sums live in core/models.
import { readPhotoMeta } from "../../core/models/photoMeta";
import { blurScore, BLUR_SIDE } from "../../core/models/blur";
import type { IntakePhoto } from "../../core/models/intake";

async function sha256Hex(b: Uint8Array): Promise<string> {
  const d = new Uint8Array(await crypto.subtle.digest("SHA-256", b as BufferSource));
  return [...d].map((x) => x.toString(16).padStart(2, "0")).join("");
}

/** Blur score of a JPEG, or null when the browser can't decode it. */
export async function photoBlur(bytes: Uint8Array): Promise<number | null> {
  try {
    const probe = await createImageBitmap(new Blob([bytes as BlobPart], { type: "image/jpeg" }));
    const scale = Math.min(1, BLUR_SIDE / Math.max(probe.width, probe.height));
    const w = Math.max(3, Math.round(probe.width * scale)), h = Math.max(3, Math.round(probe.height * scale));
    const canvas = new OffscreenCanvas(w, h), g = canvas.getContext("2d");
    if (!g) { probe.close(); return null; }
    g.drawImage(probe, 0, 0, w, h);
    probe.close();
    return blurScore(g.getImageData(0, 0, w, h).data, w, h);
  } catch { return null; }
}

/** Reads photos 0..names.length-1 through read(n). progress(done, total). */
export async function readIntake(names: string[], sizes: number[], read: (n: number) => Promise<Uint8Array | null>, progress: (done: number, total: number) => void): Promise<IntakePhoto[]> {
  const out: IntakePhoto[] = [];
  for (let i = 0; i < names.length; i++) {
    const bytes = await read(i);
    const meta = readPhotoMeta(bytes ?? new Uint8Array(0));
    out.push({ index: i, name: names[i], bytes: bytes?.length ?? sizes[i] ?? 0, sha256: bytes ? await sha256Hex(bytes) : `missing-${i}`, meta, blur: bytes && meta.widthPx ? await photoBlur(bytes) : null, auto: null, duplicateOf: null, manual: null });
    progress(i + 1, names.length);
  }
  return out;
}
