// Models, photo intake (W02): a likely-blur score. The variance of the Laplacian of a small grey copy of the photo:
// sharp edges give a high variance, a soft or shaken photo a low one. Scores only mean something next to photos of the
// same scene and camera, so a photo is flagged when it is well below its group's middle score, never by a fixed number
// alone (except in tiny groups). Pure; the page makes the small copy with the browser's image decoder.

/** Longest side of the grey copy, pixels. */
export const BLUR_SIDE = 512;
/** Flag when the score is under this share of the group's median. */
export const BLUR_RELATIVE = 0.35;
/** Groups smaller than this use the fixed floor instead. */
export const BLUR_MIN_GROUP = 5;
/** Fixed floor for tiny groups (grey levels squared, at BLUR_SIDE). */
export const BLUR_FLOOR = 12;

/** RGBA (canvas ImageData layout) to grey levels 0..255. */
export function toGray(rgba: Uint8Array | Uint8ClampedArray, w: number, h: number): Float32Array {
  const g = new Float32Array(w * h);
  for (let i = 0, j = 0; i < g.length; i++, j += 4) g[i] = 0.299 * rgba[j] + 0.587 * rgba[j + 1] + 0.114 * rgba[j + 2];
  return g;
}

/** Box-filter shrink so the longest side is at most maxSide. Returns the input when it's already small. */
export function shrinkGray(g: Float32Array, w: number, h: number, maxSide = BLUR_SIDE): { g: Float32Array; w: number; h: number } {
  const f = Math.ceil(Math.max(w, h) / maxSide);
  if (f <= 1) return { g, w, h };
  const W = Math.floor(w / f), H = Math.floor(h / f), out = new Float32Array(W * H);
  for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
    let s = 0;
    for (let dy = 0; dy < f; dy++) for (let dx = 0; dx < f; dx++) s += g[(y * f + dy) * w + x * f + dx];
    out[y * W + x] = s / (f * f);
  }
  return { g: out, w: W, h: H };
}

/** Variance of the 4-neighbour Laplacian over the inner pixels. 0 for images under 3 x 3. */
export function laplacianVariance(g: Float32Array, w: number, h: number): number {
  if (w < 3 || h < 3) return 0;
  let n = 0, sum = 0, sum2 = 0;
  for (let y = 1; y < h - 1; y++) for (let x = 1; x < w - 1; x++) {
    const i = y * w + x;
    const v = g[i - 1] + g[i + 1] + g[i - w] + g[i + w] - 4 * g[i];
    n++; sum += v; sum2 += v * v;
  }
  const mean = sum / n;
  return Math.max(0, sum2 / n - mean * mean);
}

/** The score of an RGBA picture (any size; shrunk to BLUR_SIDE first). */
export function blurScore(rgba: Uint8Array | Uint8ClampedArray, w: number, h: number): number {
  const s = shrinkGray(toGray(rgba, w, h), w, h);
  return laplacianVariance(s.g, s.w, s.h);
}

const median = (v: number[]) => {
  const s = [...v].sort((a, b) => a - b);
  return s.length ? (s.length % 2 ? s[(s.length - 1) / 2] : (s[s.length / 2 - 1] + s[s.length / 2]) / 2) : NaN;
};

/** Which scores look blurry next to their group. null scores (not measured) are never flagged. */
export function flagBlurry(scores: Array<number | null>): boolean[] {
  const known = scores.filter((s): s is number => s != null && Number.isFinite(s));
  const limit = known.length >= BLUR_MIN_GROUP ? median(known) * BLUR_RELATIVE : BLUR_FLOOR;
  return scores.map((s) => s != null && Number.isFinite(s) && s < limit);
}
