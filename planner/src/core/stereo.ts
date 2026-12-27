// Two-view stereo for the camera check: two photos taken straight down (gimbal -90), facing the same way, a few metres
// apart. Because both optical axes point straight down, turning both photos so that the move between them runs along
// +x is a plain image rotation (no perspective warp), after which every point shows up in the second photo shifted only
// along x. The shift (disparity d, pixels) gives the depth below the camera: Z = f * B / d.
//
// Matching is block matching along x: zero-mean normalized cross-correlation on a small window, with a small penalty
// for a difference in brightness, over the disparities that the expected depth range allows, plus a +-2 px vertical
// search for photos that aren't quite parallel. Unsure matches are dropped: weak or flat-texture windows, a best match
// that barely beats another one, a best match at the edge of the search, matches that don't agree when searched the
// other way (right to left), and lone matches that disagree with their neighbours (then a local median of the similar
// ones is kept). What is left is turned into 3D points from the left photo's rays.
//
// Pure TypeScript, no DOM. Window sums use running (integral image) sums, so the cost per tried disparity is a pass
// over the image whatever the window size. Frames over 300,000 pixels are matched coarse to fine (full search at half
// size, then a short search around those answers at full size): about 2.5 s for a 1152 x 768 pair on one core.
// Both photos should be at the same height: a height difference between them isn't modelled (the camera check only
// pairs photos within 2 m of each other).

/** A grey image, 1 byte per pixel, rows from the top. */
export interface Gray {
  width: number;
  height: number;
  data: Uint8Array | Uint8ClampedArray;
}

/** Pinhole camera intrinsics in pixels; (0,0) is the centre of the upper left pixel. */
export interface Intrinsics {
  fx: number;
  fy: number;
  cx: number;
  cy: number;
}

/** Local metres: x east, y north, z up. */
export interface Vec3 {
  x: number;
  y: number;
  z: number;
}

/**
 * A photo taken straight down. headingDeg is the compass direction the top of the photo faces (for a nadir DJI photo,
 * the gimbal yaw): at 0 the photo's right is east and its top is north.
 */
export interface NadirView {
  center: Vec3;
  headingDeg: number;
  intr: Intrinsics;
}

export interface StereoOptions {
  /** Nearest and farthest depth (metres below the left camera) to search. */
  minDepthM: number;
  maxDepthM: number;
  /** Match every step-th pixel in x and y (default 2). */
  step?: number;
  /** Window half-size in pixels (default 3: a 7 x 7 window). */
  radius?: number;
  /** Vertical search, +- pixels (default 2). */
  vSearch?: number;
  /** Lowest accepted window score (correlation minus the penalties), default 0.85. */
  minScore?: number;
  /** The best score must beat the best score at any disparity 2 px or more away by this much (default 0.04). */
  uniqueness?: number;
  /** Left-right check tolerance in pixels (default 1). */
  lrTolPx?: number;
  /** Lowest window standard deviation (grey levels) worth matching (default 2.5). */
  minStd?: number;
  /** Weight of the brightness-difference penalty (default 0.1 per 64 grey levels, capped at 0.1). */
  brightnessWeight?: number;
  /** Passes of a light 3 x 3 blur before matching, to calm pixel noise (default 1). */
  smooth?: number;
  /** Score taken off per pixel of vertical offset, so a straight match wins a tie (default 0.01). */
  dyPenalty?: number;
  /** Neighbourhood (in samples, +-; default 3, a 7 x 7 block) and tolerance (px, default 0.75) of the local median, and
   *  how many similar neighbours it needs (default 30 of 49). Strict on purpose: crown edges and spiky conifer tops give
   *  scattered depths there, and dropping them keeps the points that are kept accurate. */
  medianRadius?: number;
  medianTolPx?: number;
  minSimilar?: number;
  /** Of the matched neighbours, this share must be similar (default 0.9), so matches among a jumble of depths are dropped. */
  minSimilarShare?: number;
  /** Coarse to fine (search the half-size photos first, then refine at full size). Default: on above 300,000 pixels. */
  pyramid?: boolean;
  /** Disparity search is capped at this many values (default 320); the near end of the depth range is cut first. */
  maxDisparities?: number;
}

export interface StereoPoint extends Vec3 {
  /** Pixel in the left photo the point came from. */
  u: number;
  v: number;
  /** Disparity (px, after the local median) and window score. */
  d: number;
  score: number;
}

export interface StereoResult {
  points: StereoPoint[];
  /** Sampled pixels that lie inside the left photo, and how many of them got a point. */
  sampled: number;
  accepted: number;
  acceptedFraction: number;
  /** Horizontal distance between the cameras (metres) and the searched disparity range (px). */
  baselineM: number;
  dMin: number;
  dMax: number;
  /** Why nothing was matched, when nothing could be. */
  note: string | null;
  /** Sampled pixels dropped at each check: no usable window (flat texture or outside the overlap), weak best score, best
   *  at the edge of the search, ambiguous, failed the left-right check, too few similar neighbours. Coarse to fine counts
   *  samples the coarse search gave no clear range for as untested. */
  dropped: { untested: number; weak: number; edge: number; ambiguous: number; leftRight: number; lonely: number };
}

const DEFAULTS = {
  step: 2, radius: 3, vSearch: 2, minScore: 0.85, uniqueness: 0.04, lrTolPx: 1, minStd: 2.5, brightnessWeight: 0.1, dyPenalty: 0.01, smooth: 1,
  medianRadius: 3, medianTolPx: 0.75, minSimilar: 30, minSimilarShare: 0.9, maxDisparities: 320,
};

/** Frames bigger than this are matched coarse to fine. */
const PYRAMID_ABOVE_PX = 300_000;

/** The common frame both photos are turned into: right = along the baseline, square pixels of focal length f. */
interface RectFrame {
  f: number;
  ex: number;
  ey: number;
  cx: number;
  cy: number;
  width: number;
  height: number;
}

const rad = (d: number) => (d * Math.PI) / 180;

/** Photo-right and photo-down directions (east, north) of a nadir view. */
function axes(headingDeg: number) {
  const h = rad(headingDeg);
  return { rx: Math.cos(h), ry: -Math.sin(h), dx: -Math.sin(h), dy: -Math.cos(h) };
}

function makeFrame(img: Gray, view: NadirView, ex: number, ey: number): RectFrame {
  const f = view.intr.fx;
  const a = axes(view.headingDeg);
  const downX = ey, downY = -ex;
  let minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity;
  for (const [u, v] of [[0, 0], [img.width - 1, 0], [0, img.height - 1], [img.width - 1, img.height - 1]]) {
    const ou = (u - view.intr.cx) / view.intr.fx, ov = (v - view.intr.cy) / view.intr.fy;
    const ox = ou * a.rx + ov * a.dx, oy = ou * a.ry + ov * a.dy;
    const x = f * (ox * ex + oy * ey), y = f * (ox * downX + oy * downY);
    minX = Math.min(minX, x); maxX = Math.max(maxX, x); minY = Math.min(minY, y); maxY = Math.max(maxY, y);
  }
  // Keep the original pixel grid when no turn is needed (exact copy, no blur): the principal point keeps its fraction.
  const cx = view.intr.cx + Math.ceil(-minX - view.intr.cx - 1e-6);
  const cy = view.intr.cy + Math.ceil(-minY - view.intr.cy - 1e-6);
  return { f, ex, ey, cx, cy, width: Math.ceil(cx + maxX - 1e-6) + 1, height: Math.ceil(cy + maxY - 1e-6) + 1 };
}

/** Turns a nadir photo into the common frame (bilinear). Pixels the photo doesn't cover are NaN. */
function rectify(img: Gray, view: NadirView, fr: RectFrame): Float32Array {
  const out = new Float32Array(fr.width * fr.height);
  const a = axes(view.headingDeg);
  const downX = fr.ey, downY = -fr.ex;
  const { fx, fy, cx, cy } = view.intr;
  const W = img.width, H = img.height, src = img.data;
  const eps = 1e-6;
  for (let y = 0; y < fr.height; y++) {
    const oy0 = (y - fr.cy) / fr.f;
    for (let x = 0; x < fr.width; x++) {
      const ox0 = (x - fr.cx) / fr.f;
      const ox = ox0 * fr.ex + oy0 * downX, oy = ox0 * fr.ey + oy0 * downY;
      let u = cx + fx * (ox * a.rx + oy * a.ry);
      let v = cy + fy * (ox * a.dx + oy * a.dy);
      if (u < -eps || v < -eps || u > W - 1 + eps || v > H - 1 + eps) { out[y * fr.width + x] = NaN; continue; }
      u = Math.min(W - 1, Math.max(0, u)); v = Math.min(H - 1, Math.max(0, v));
      const u0 = Math.min(W - 2, Math.floor(u)), v0 = Math.min(H - 2, Math.floor(v));
      const fu = u - u0, fv = v - v0;
      const k = v0 * W + u0;
      const top = src[k] + (src[k + 1] - src[k]) * fu;
      const bot = src[k + W] + (src[k + W + 1] - src[k + W]) * fu;
      out[y * fr.width + x] = top + (bot - top) * fv;
    }
  }
  return out;
}

/** In-place [1 2 1] x [1 2 1] blur; a pixel next to a NaN (outside the photo) keeps its value. */
function blur121(img: Float32Array, W: number, H: number): void {
  const tmp = new Float32Array(img.length);
  for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
    const i = y * W + x;
    tmp[i] = x > 0 && x < W - 1 ? (img[i - 1] + 2 * img[i] + img[i + 1]) / 4 : img[i];
    if (Number.isNaN(tmp[i])) tmp[i] = img[i];
  }
  for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
    const i = y * W + x;
    let v = y > 0 && y < H - 1 ? (tmp[i - W] + 2 * tmp[i] + tmp[i + W]) / 4 : tmp[i];
    if (Number.isNaN(v)) v = tmp[i];
    img[i] = v;
  }
}

/** Inclusive prefix sums with a zero first row and column: I[(y+1)*(W+1)+(x+1)] = sum over [0..x] x [0..y]. */
function integral(src: ArrayLike<number>, W: number, H: number, out: Float64Array): void {
  const W1 = W + 1;
  for (let x = 0; x <= W; x++) out[x] = 0;
  for (let y = 0; y < H; y++) {
    let row = 0;
    const o = (y + 1) * W1, p = y * W1;
    out[o] = 0;
    for (let x = 0; x < W; x++) {
      row += src[y * W + x];
      out[o + x + 1] = out[p + x + 1] + row;
    }
  }
}

/** Box mean and standard deviation for every pixel whose whole window is inside and valid; std = 0 elsewhere. */
function boxStats(img: Float32Array, W: number, H: number, r: number) {
  const vals = new Float64Array(W * H), sq = new Float64Array(W * H), bad = new Float64Array(W * H);
  for (let i = 0; i < W * H; i++) {
    const v = img[i];
    if (Number.isNaN(v)) bad[i] = 1; else { vals[i] = v; sq[i] = v * v; }
  }
  const I = new Float64Array((W + 1) * (H + 1)), I2 = new Float64Array((W + 1) * (H + 1)), IB = new Float64Array((W + 1) * (H + 1));
  integral(vals, W, H, I); integral(sq, W, H, I2); integral(bad, W, H, IB);
  const mean = new Float32Array(W * H), std = new Float32Array(W * H);
  const n = (2 * r + 1) ** 2, W1 = W + 1;
  for (let y = r; y < H - r; y++) for (let x = r; x < W - r; x++) {
    const a = (y + r + 1) * W1 + x + r + 1, b = (y - r) * W1 + x + r + 1, c = (y + r + 1) * W1 + x - r, d = (y - r) * W1 + x - r;
    if (IB[a] - IB[b] - IB[c] + IB[d] > 0) continue;
    const m = (I[a] - I[b] - I[c] + I[d]) / n;
    const v = (I2[a] - I2[b] - I2[c] + I2[d]) / n - m * m;
    mean[y * W + x] = m;
    std[y * W + x] = v > 0 ? Math.sqrt(v) : 0;
  }
  return { mean, std, zeroed: vals };
}

type Reject = "untested" | "weak" | "edge" | "ambiguous";
type Dropped = StereoResult["dropped"];
type Params = typeof DEFAULTS;

/** Best integer disparity of one sample's score column, with a sub-pixel refinement, or why there is none. */
function pickBest(vol: Float32Array, nd: number, i: number, dMin: number, minScore: number, uniq: number): { d: number; s: number } | Reject {
  const o = i * nd;
  let b = -1, bs = -Infinity;
  for (let k = 0; k < nd; k++) if (vol[o + k] > bs) { bs = vol[o + k]; b = k; }
  if (bs <= -2) return "untested";
  if (!(bs >= minScore)) return "weak";
  if (b <= 0 || b >= nd - 1) return "edge";
  let second = -Infinity;
  for (let k = 0; k < nd; k++) if (Math.abs(k - b) >= 2 && vol[o + k] > second) second = vol[o + k];
  if (bs - second < uniq) return "ambiguous";
  const c0 = vol[o + b - 1], c2 = vol[o + b + 1];
  const den = c0 - 2 * bs + c2;
  const delta = den < 0 ? Math.max(-0.5, Math.min(0.5, (0.5 * (c0 - c2)) / den)) : 0;
  return { d: dMin + b + delta, s: bs };
}

interface Img {
  W: number;
  H: number;
  /** Values with NaN (outside the photo) set to 0. */
  z: Float64Array;
  mean: Float32Array;
  /** Window standard deviation; 0 where the window isn't wholly inside the photo. */
  std: Float32Array;
}

function prepare(img: Float32Array, W: number, H: number, r: number): Img {
  const st = boxStats(img, W, H, r);
  return { W, H, z: st.zeroed, mean: st.mean, std: st.std };
}

/** 2 x 2 box downsample; a block touching the outside of the photo is NaN. */
function half(img: Float32Array, W: number, H: number): { img: Float32Array; W: number; H: number } {
  const w = Math.floor(W / 2), h = Math.floor(H / 2);
  const out = new Float32Array(w * h);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const i = 2 * y * W + 2 * x;
    out[y * w + x] = (img[i] + img[i + 1] + img[i + W] + img[i + W + 1]) / 4;
  }
  return { img: out, W: w, H: h };
}

interface Grid {
  gw: number;
  gh: number;
  s: number;
  /** Disparity per sample (NaN = none), its score and vertical offset. */
  disp: Float32Array;
  score: Float32Array;
  dy: Int8Array;
}

/**
 * Full search: every disparity dMin..dMax and vertical offset at every s-th pixel, as left pixel and (for the left-right
 * check) as right pixel. One pass of running sums per tried disparity, so the window size costs nothing extra.
 */
function denseMatch(A: Img, Bi: Img, s: number, dMin: number, dMax: number, vS: number, p: Params, inside: Uint8Array | null, dropped: Dropped | null): Grid {
  const { W, H } = A, r = p.radius, nd = dMax - dMin + 1;
  const gw = Math.floor((W - 1) / s) + 1, gh = Math.floor((H - 1) / s) + 1;
  const volL = new Float32Array(gw * gh * nd).fill(-2), dyL = new Int8Array(gw * gh * nd);
  const volR = new Float32Array(gw * gh * nd).fill(-2);
  const n = (2 * r + 1) ** 2, W1 = W + 1;
  const I = new Float64Array(W1 * (H + 1));
  const zl = A.z, zr = Bi.z, meanL = A.mean, meanR = Bi.mean, stl = A.std, str = Bi.std;
  const bw = p.brightnessWeight, minStd = p.minStd;
  const yLo = r + vS, yHi = H - 1 - r - vS;

  for (let dy = -vS; dy <= vS; dy++) {
    const pen = p.dyPenalty * Math.abs(dy);
    for (let d = dMin; d <= dMax; d++) {
      // Running sums of L(x,y) * R(x-d, y+dy) (outside pixels are zero; windows touching them have std 0 and are skipped).
      for (let y = 0; y < H; y++) {
        const o1 = (y + 1) * W1, p1 = y * W1, yr = y + dy;
        if (yr < 0 || yr >= H) { for (let x = 1; x <= W; x++) I[o1 + x] = I[p1 + x]; continue; }
        const lo = y * W, ro = yr * W - d;
        for (let x = 0; x < d; x++) I[o1 + x + 1] = I[p1 + x + 1];
        let row = 0;
        for (let x = d; x < W; x++) { row += zl[lo + x] * zr[ro + x]; I[o1 + x + 1] = I[p1 + x + 1] + row; }
      }
      const k = d - dMin;
      // Window score of left pixel (xl, yl) against right pixel (xl-d, yl+dy).
      const score = (xl: number, yl: number, il: number, ir: number): number => {
        const a = (yl + r + 1) * W1 + xl + r + 1, b = (yl - r) * W1 + xl + r + 1, c = (yl + r + 1) * W1 + xl - r, e = (yl - r) * W1 + xl - r;
        const m1 = meanL[il], m2 = meanR[ir];
        const ncc = ((I[a] - I[b] - I[c] + I[e]) / n - m1 * m2) / (stl[il] * str[ir]);
        return ncc - bw * Math.min(1, Math.abs(m1 - m2) / 64) - pen;
      };
      for (let gy = 0; gy < gh; gy++) {
        const y = gy * s;
        if (y < yLo || y > yHi) continue;
        for (let gx = 0; gx < gw; gx++) {
          const x = gx * s;
          const gi = gy * gw + gx;
          // As the left pixel: the right one is at (x-d, y+dy).
          if ((!inside || inside[gi]) && x - d >= r && x <= W - 1 - r) {
            const il = y * W + x, ir = (y + dy) * W + x - d;
            if (stl[il] >= minStd && str[ir] >= minStd) {
              const sc = score(x, y, il, ir);
              const vi = gi * nd + k;
              if (sc > volL[vi]) { volL[vi] = sc; dyL[vi] = dy; }
            }
          }
          // As the right pixel: the left one is at (x+d, y-dy).
          const xl = x + d, yl = y - dy;
          if (xl <= W - 1 - r && x >= r) {
            const il = yl * W + xl, ir = y * W + x;
            if (stl[il] >= minStd && str[ir] >= minStd) {
              const sc = score(xl, yl, il, ir);
              const vi = gi * nd + k;
              if (sc > volR[vi]) volR[vi] = sc;
            }
          }
        }
      }
    }
  }

  const disp = new Float32Array(gw * gh).fill(NaN), sc = new Float32Array(gw * gh), dyB = new Int8Array(gw * gh);
  const dispR = new Float32Array(gw * gh).fill(NaN);
  for (let gi = 0; gi < gw * gh; gi++) {
    const bl = pickBest(volL, nd, gi, dMin, p.minScore, p.uniqueness);
    if (typeof bl === "object") { disp[gi] = bl.d; sc[gi] = bl.s; dyB[gi] = dyL[gi * nd + Math.round(bl.d) - dMin]; }
    else if (dropped && (!inside || inside[gi])) dropped[bl]++;
    const br = pickBest(volR, nd, gi, dMin, p.minScore, p.uniqueness);
    if (typeof br === "object") dispR[gi] = br.d;
  }
  // Left-right check: the right pixel the match lands on must match back to about the same disparity.
  for (let gy = 0; gy < gh; gy++) for (let gx = 0; gx < gw; gx++) {
    const gi = gy * gw + gx, d = disp[gi];
    if (Number.isNaN(d)) continue;
    const xr = (gx * s - d) / s, gyr = Math.round((gy * s + dyB[gi]) / s);
    let ok = false;
    if (gyr >= 0 && gyr < gh) for (const gxr of [Math.floor(xr), Math.ceil(xr)]) {
      if (gxr >= 0 && gxr < gw && Math.abs(dispR[gyr * gw + gxr] - d) <= p.lrTolPx) ok = true;
    }
    if (!ok) { disp[gi] = NaN; if (dropped) dropped.leftRight++; }
  }
  return { gw, gh, s, disp, score: sc, dy: dyB };
}

/** Window score at one left pixel and one disparity / vertical offset, summed directly (for the fine level). */
function directScore(A: Img, Bi: Img, x: number, y: number, d: number, dy: number, p: Params): number {
  const { W, H } = A, r = p.radius;
  const xr = x - d, yr = y + dy;
  if (x < r || x > W - 1 - r || y < r || y > H - 1 - r || xr < r || xr > W - 1 - r || yr < r || yr > H - 1 - r) return -2;
  const il = y * W + x, ir = yr * W + xr;
  if (A.std[il] < p.minStd || Bi.std[ir] < p.minStd) return -2;
  let sum = 0;
  for (let j = -r; j <= r; j++) {
    const a = (y + j) * W + x, b = (yr + j) * W + xr;
    for (let i = -r; i <= r; i++) sum += A.z[a + i] * Bi.z[b + i];
  }
  const n = (2 * r + 1) ** 2, m1 = A.mean[il], m2 = Bi.mean[ir];
  return (sum / n - m1 * m2) / (A.std[il] * Bi.std[ir]) - p.brightnessWeight * Math.min(1, Math.abs(m1 - m2) / 64) - p.dyPenalty * Math.abs(dy);
}

/** Best disparity within [lo, hi] and vertical offset within [dyLo, dyHi], with a sub-pixel refinement. */
function localBest(A: Img, Bi: Img, x: number, y: number, lo: number, hi: number, dyLo: number, dyHi: number, p: Params): { d: number; dy: number; s: number } | Reject {
  let bs = -Infinity, bd = 0, bdy = 0;
  for (let dy = dyLo; dy <= dyHi; dy++) for (let d = lo; d <= hi; d++) {
    const sc = directScore(A, Bi, x, y, d, dy, p);
    if (sc > bs) { bs = sc; bd = d; bdy = dy; }
  }
  if (bs <= -2) return "untested";
  if (bs < p.minScore) return "weak";
  if (bd <= lo || bd >= hi) return "edge";
  const c0 = directScore(A, Bi, x, y, bd - 1, bdy, p), c2 = directScore(A, Bi, x, y, bd + 1, bdy, p);
  const den = c0 - 2 * bs + c2;
  const delta = den < 0 && c0 > -2 && c2 > -2 ? Math.max(-0.5, Math.min(0.5, (0.5 * (c0 - c2)) / den)) : 0;
  return { d: bd + delta, dy: bdy, s: bs };
}

/**
 * Coarse to fine: a full search on the photos at half size gives each sample a short list of likely disparities; the
 * full-size photos are then searched only around those (and checked right to left the same way).
 */
function pyramidMatch(A: Img, Bi: Img, coarse: { A: Img; B: Img }, s: number, dMin: number, dMax: number, vS: number, p: Params, inside: Uint8Array, dropped: Dropped): Grid {
  const cp: Params = { ...p, minScore: p.minScore - 0.1 };
  const cs = 2;
  const c = denseMatch(coarse.A, coarse.B, cs, Math.max(1, Math.floor(dMin / 2)), Math.ceil(dMax / 2), Math.ceil(vS / 2), cp, null, null);
  const { W, H } = A;
  const gw = Math.floor((W - 1) / s) + 1, gh = Math.floor((H - 1) / s) + 1;
  const disp = new Float32Array(gw * gh).fill(NaN), sc = new Float32Array(gw * gh), dyB = new Int8Array(gw * gh);
  for (let gy = 0; gy < gh; gy++) for (let gx = 0; gx < gw; gx++) {
    const gi = gy * gw + gx;
    if (!inside[gi]) continue;
    const x = gx * s, y = gy * s;
    // Likely range: coarse disparities (and vertical offsets) around this pixel, doubled, +-2 px (+-1 px vertically).
    const cx = x / 2 / cs, cy = y / 2 / cs;
    let lo = Infinity, hi = -Infinity, dyLo = Infinity, dyHi = -Infinity, found = 0;
    for (let j = Math.floor(cy) - 1; j <= Math.ceil(cy) + 1; j++) for (let i = Math.floor(cx) - 1; i <= Math.ceil(cx) + 1; i++) {
      if (i < 0 || j < 0 || i >= c.gw || j >= c.gh) continue;
      const dc = c.disp[j * c.gw + i];
      if (Number.isNaN(dc)) continue;
      found++;
      lo = Math.min(lo, 2 * dc); hi = Math.max(hi, 2 * dc);
      dyLo = Math.min(dyLo, 2 * c.dy[j * c.gw + i]); dyHi = Math.max(dyHi, 2 * c.dy[j * c.gw + i]);
    }
    if (found < 2 || hi - lo > 8) { dropped.untested++; continue; }
    const best = localBest(A, Bi, x, y, Math.max(dMin, Math.floor(lo) - 2), Math.min(dMax, Math.ceil(hi) + 2), Math.max(-vS, dyLo - 1), Math.min(vS, dyHi + 1), p);
    if (typeof best !== "object") { dropped[best]++; continue; }
    // Right to left: the right pixel the match lands on, searched near the same disparity, must come back to it.
    const xr = Math.round(x - best.d), yr = y + best.dy, d0 = Math.round(best.d);
    let bs = -Infinity, bd = NaN;
    for (let d = d0 - 2; d <= d0 + 2; d++) {
      const v = directScore(A, Bi, xr + d, yr - best.dy, d, best.dy, p);
      if (v > bs) { bs = v; bd = d; }
    }
    if (!(Math.abs(bd - (best.d + (xr - (x - best.d)))) <= p.lrTolPx + 0.5)) { dropped.leftRight++; continue; }
    disp[gi] = best.d; sc[gi] = best.s; dyB[gi] = best.dy;
  }
  return { gw, gh, s, disp, score: sc, dy: dyB };
}

/**
 * Matches two nadir photos facing (nearly) the same way and returns 3D points (local metres, from the left photo's rays)
 * of the surface both saw. The left photo is the one points are reported for; the baseline may run any way.
 */
export function matchNadirPair(left: Gray, right: Gray, viewL: NadirView, viewR: NadirView, opts: StereoOptions): StereoResult {
  const o = { ...DEFAULTS, ...Object.fromEntries(Object.entries(opts).filter(([, v]) => v != null)) } as Params & StereoOptions;
  const bx = viewR.center.x - viewL.center.x, by = viewR.center.y - viewL.center.y;
  const B = Math.hypot(bx, by);
  const dropped: Dropped = { untested: 0, weak: 0, edge: 0, ambiguous: 0, leftRight: 0, lonely: 0 };
  const empty = (note: string, dMin = 0, dMax = 0): StereoResult => ({ points: [], sampled: 0, accepted: 0, acceptedFraction: 0, baselineM: B, dMin, dMax, note, dropped });
  if (!(B > 0.01)) return empty("The two photos were taken from the same spot, so no depth can be measured.");
  if (left.data.length < left.width * left.height || right.data.length < right.width * right.height) return empty("Image data is shorter than its size.");
  const ex = bx / B, ey = by / B;
  const fr = makeFrame(left, viewL, ex, ey);
  const f = fr.f;
  const minZ = Math.max(0.1, Math.min(o.minDepthM, o.maxDepthM)), maxZ = Math.max(o.minDepthM, o.maxDepthM);
  const dMin = Math.max(1, Math.floor((f * B) / maxZ));
  let dMax = Math.ceil((f * B) / minZ);
  if (dMax - dMin + 1 > o.maxDisparities) dMax = dMin + o.maxDisparities - 1;
  const W = fr.width, H = fr.height, r = o.radius, s = Math.max(1, Math.round(o.step)), vS = Math.max(0, Math.round(o.vSearch));
  if (W < 4 * r + 8 || H < 4 * r + 8) return empty("Photos are too small to match.", dMin, dMax);
  if (dMax >= W - 2 * r) return empty("The photos are too far apart for their size, so they barely overlap.", dMin, dMax);

  const L = rectify(left, viewL, fr), R = rectify(right, viewR, fr);
  const usePyramid = o.pyramid ?? W * H > PYRAMID_ABOVE_PX;
  const coarse = usePyramid ? { l: half(L, W, H), r: half(R, W, H) } : null;
  for (let i = 0; i < o.smooth; i++) {
    blur121(L, W, H); blur121(R, W, H);
    if (coarse) { blur121(coarse.l.img, coarse.l.W, coarse.l.H); blur121(coarse.r.img, coarse.r.W, coarse.r.H); }
  }
  const A = prepare(L, W, H, r), Bi = prepare(R, W, H, r);

  // Samples: every s-th pixel of the frame that lies inside the left photo.
  const gw = Math.floor((W - 1) / s) + 1, gh = Math.floor((H - 1) / s) + 1;
  let sampled = 0;
  const inside = new Uint8Array(gw * gh);
  for (let gy = 0; gy < gh; gy++) for (let gx = 0; gx < gw; gx++) {
    if (!Number.isNaN(L[gy * s * W + gx * s])) { inside[gy * gw + gx] = 1; sampled++; }
  }
  const g = coarse
    ? pyramidMatch(A, Bi, { A: prepare(coarse.l.img, coarse.l.W, coarse.l.H, r), B: prepare(coarse.r.img, coarse.r.W, coarse.r.H, r) }, s, dMin, dMax, vS, o, inside, dropped)
    : denseMatch(A, Bi, s, dMin, dMax, vS, o, inside, dropped);

  // Local median of similar disparities; lone matches and matches among a jumble of depths are dropped.
  const mRad = o.medianRadius, buf: number[] = [];
  const points: StereoPoint[] = [];
  const downX = ey, downY = -ex;
  const a = axes(viewL.headingDeg);
  for (let gy = 0; gy < gh; gy++) for (let gx = 0; gx < gw; gx++) {
    const d0 = g.disp[gy * gw + gx];
    if (Number.isNaN(d0)) continue;
    buf.length = 0;
    let near = 0;
    for (let j = Math.max(0, gy - mRad); j <= Math.min(gh - 1, gy + mRad); j++) for (let i = Math.max(0, gx - mRad); i <= Math.min(gw - 1, gx + mRad); i++) {
      const dd = g.disp[j * gw + i];
      if (Number.isNaN(dd)) continue;
      near++;
      if (Math.abs(dd - d0) <= o.medianTolPx) buf.push(dd);
    }
    if (buf.length < o.minSimilar || buf.length < o.minSimilarShare * near) { dropped.lonely++; continue; }
    buf.sort((p, q) => p - q);
    const d = buf.length % 2 ? buf[(buf.length - 1) >> 1] : (buf[buf.length / 2 - 1] + buf[buf.length / 2]) / 2;
    const Z = (f * B) / d;
    const x = gx * s, y = gy * s;
    const ox0 = (x - fr.cx) / f, oy0 = (y - fr.cy) / f;
    const ox = ox0 * ex + oy0 * downX, oy = ox0 * ey + oy0 * downY;
    points.push({
      x: viewL.center.x + Z * ox, y: viewL.center.y + Z * oy, z: viewL.center.z - Z,
      u: viewL.intr.cx + viewL.intr.fx * (ox * a.rx + oy * a.ry), v: viewL.intr.cy + viewL.intr.fy * (ox * a.dx + oy * a.dy),
      d, score: g.score[gy * gw + gx],
    });
  }
  return {
    points, sampled, accepted: points.length, acceptedFraction: sampled ? points.length / sampled : 0, baselineM: B, dMin, dMax,
    note: points.length ? null : "No reliable matches between the two photos.", dropped,
  };
}
