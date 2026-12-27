// Camera check: turns the photos of a camera check flight (a circle of straight-down photos, all facing north) into
// "raises" for the above-obstacles surface: places where the photos saw something TALLER than the lidar says.
//
// Neighbouring photos facing the same way are matched in pairs (stereo.ts) into rough 3D points. Their heights hang on
// the takeoff ground plus the drone's barometric height, so one vertical offset is fitted against the lidar where both
// see the same thing. Then the points are binned into small cells, and a cell whose points stand clearly above the lidar
// surface there becomes a raise.
//
// Camera data only ever raises heights: nothing here lowers anything, and surfaceAround ignores a raise lower than the
// lidar. A photo pair can't see under crowns, thin wires or bare snags, so the limits warning still applies.
import type { ElevationFn, LatLon, SurfaceSourceInfo } from "./types";
import { DEFAULT_GROWTH_M_PER_YEAR, surfaceAround, type CameraRaise, type SurfaceModel } from "./surface";
import { fromLocal, normDeg, toLocal } from "./geo";
import { matchNadirPair, type Gray, type NadirView, type StereoPoint } from "./stereo";
import type { PhotoPose } from "./photoPose";

export interface CameraCheckResult {
  raises: CameraRaise[];
  source: SurfaceSourceInfo;
  pairsUsed: number;
  points: number;
  /** Fitted vertical offset of the camera heights against the lidar (subtracted from them), or null when the photos and
   *  the lidar didn't overlap enough to check. */
  offsetM: number | null;
  rejected: Array<{ name: string; why: string }>;
  notes: string[];
}

export interface CameraCheckOptions {
  /** A cell needs points this far above the lidar surface to count (metres, default 2). */
  minRiseM?: number;
  /** Cell size (metres, default 2). */
  cellM?: number;
  /** Points above the lidar needed in a cell (default 6). */
  minPoints?: number;
  /** The year "now" is, for the lidar growth allowance and when the photos have no date. */
  nowYear?: number;
}

export const CAMERA_CHECK_DEFAULTS = { minRiseM: 2, cellM: 2, minPoints: 6 };
/** A photo counts as straight down at this gimbal pitch or lower. */
export const NADIR_MAX_PITCH_DEG = -80;
/** Photos are paired when they face within this many degrees of each other... */
export const PAIR_MAX_HEADING_DIFF_DEG = 5;
/** ...and were taken this far apart (metres). */
export const PAIR_MIN_BASELINE_M = 3;
export const PAIR_MAX_BASELINE_M = 30;
/** Height difference between the two photos of a pair above which they aren't used (metres). */
const PAIR_MAX_HEIGHT_DIFF_M = 2;
/** Each photo is paired with at most this many following ones. */
const MAX_PAIRS_PER_PHOTO = 2;
/** Photos are matched at this width or less (halved until they fit), to keep each pair to a few seconds. */
const MAX_WORK_WIDTH_PX = 1024;
/** Field of view assumed when a photo doesn't say its focal length. */
const DEFAULT_HFOV_DEG = 84;
/** Points within this of the lidar surface are used for the offset fit (metres). */
const OFFSET_WINDOW_M = 8;
const OFFSET_MIN_POINTS = 20;

function quantileSorted(a: number[], q: number): number {
  const k = Math.min(a.length - 1, Math.max(0, Math.round(q * (a.length - 1))));
  return a[k];
}

/** Halves a grey image (2 x 2 box) until it is at most maxW wide. */
function fitWidth(g: Gray, maxW: number): Gray {
  let cur = g;
  while (cur.width > maxW && cur.width >= 4 && cur.height >= 4) {
    const w = Math.floor(cur.width / 2), h = Math.floor(cur.height / 2), W = cur.width, src = cur.data;
    const out = new Uint8Array(w * h);
    for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
      const i = 2 * y * W + 2 * x;
      out[y * w + x] = (src[i] + src[i + 1] + src[i + W] + src[i + W + 1] + 2) >> 2;
    }
    cur = { width: w, height: h, data: out };
  }
  return cur;
}

const headingDiff = (a: number, b: number) => { const d = normDeg(a - b); return Math.min(d, 360 - d); };

/** One pair to match: photo indexes into CameraPrep.views and the depth range to search (metres below the camera). */
export interface PairJob { i: number; j: number; minDepthM: number; maxDepthM: number }

/** Everything the heavy matching step needs, as plain data (it can run in a Web Worker). */
export interface CameraPrep {
  names: string[];
  poses: PhotoPose[];
  views: Array<{ view: NadirView; gray: Gray }>;
  pairs: PairJob[];
  rejected: Array<{ name: string; why: string }>;
  notes: string[];
  /** Ground at the takeoff, or null (then nothing can be matched). */
  takeoffGroundM: number | null;
  earliest: string | null;
}

/** Matches one pair (the heavy step). */
export function matchPairJob(prep: Pick<CameraPrep, "views">, job: PairJob): StereoPoint[] {
  const a = prep.views[job.i], b = prep.views[job.j];
  return matchNadirPair(a.gray, b.gray, a.view, b.view, { minDepthM: job.minDepthM, maxDepthM: job.maxDepthM }).points;
}

/**
 * Finds raises (places taller than the lidar) from camera check photos. Photos must carry their pose (photoPose.ts) and
 * a grey copy of the image, which may be smaller than the original (intrinsics are scaled to it).
 */
export function cameraCheckRaises(
  photos: Array<{ name: string; pose: PhotoPose; gray: Gray }>, model: SurfaceModel, elev: ElevationFn | null, takeoff: LatLon,
  opts: CameraCheckOptions = {},
): CameraCheckResult {
  const prep = prepareCameraCheck(photos, elev, takeoff);
  return finishCameraCheck(prep, prep.pairs.map((job) => matchPairJob(prep, job)), model, elev, takeoff, opts);
}

/** Step 1 (cheap): picks usable photos and the pairs to match. */
export function prepareCameraCheck(
  photos: Array<{ name: string; pose: PhotoPose; gray: Gray }>, elev: ElevationFn | null, takeoff: LatLon,
): CameraPrep {
  const rejected: Array<{ name: string; why: string }> = [];
  const notes: string[] = [];

  // Usable photos: straight down, angles and size known.
  const ok: Array<{ name: string; pose: PhotoPose; gray: Gray }> = [];
  for (const ph of photos) {
    const p = ph.pose, g = ph.gray;
    if (!Number.isFinite(p.gimbalPitchDeg)) rejected.push({ name: ph.name, why: "The photo doesn't say which way the camera pointed." });
    else if (p.gimbalPitchDeg > NADIR_MAX_PITCH_DEG) rejected.push({ name: ph.name, why: `The camera wasn't pointing straight down (tilted to ${Math.round(p.gimbalPitchDeg)}°; a camera check needs -90°).` });
    else if (!Number.isFinite(p.gimbalYawDeg)) rejected.push({ name: ph.name, why: "The photo doesn't say which way the camera faced." });
    else if (!(p.widthPx > 0 && p.heightPx > 0) || !(g.width > 0 && g.height > 0) || g.data.length < g.width * g.height) rejected.push({ name: ph.name, why: "The photo's size couldn't be read." });
    else if (Math.abs(g.width / g.height - p.widthPx / p.heightPx) > 0.02 * (p.widthPx / p.heightPx)) rejected.push({ name: ph.name, why: "The image doesn't have the shape the photo's details give (cropped or turned?)." });
    else ok.push(ph);
  }
  if (ok.length && ok.every((p) => p.pose.takenAt)) ok.sort((a, b) => (a.pose.takenAt! < b.pose.takenAt! ? -1 : a.pose.takenAt! > b.pose.takenAt! ? 1 : 0));

  const groundRaw = elev ? elev(takeoff) : null;
  const tg = groundRaw != null && Number.isFinite(groundRaw) ? groundRaw : null;
  const earliest = ok.map((p) => p.pose.takenAt).filter((t): t is string => !!t).sort()[0] ?? null;
  const base = { names: ok.map((p) => p.name), poses: ok.map((p) => p.pose), rejected, notes, takeoffGroundM: tg, earliest };
  if (tg == null) {
    for (const p of ok) rejected.push({ name: p.name, why: "Not used: the ground height at the takeoff point isn't known yet." });
    notes.push("The camera check waits for the ground height at the takeoff point.");
    return { ...base, views: [], pairs: [] };
  }

  // Pairs: each photo with up to two following ones facing the same way, 3-30 m away, at about the same height.
  const at = ok.map((p) => ({ ...toLocal(takeoff, p.pose), z: tg + p.pose.relAltM }));
  const views = ok.map((ph, i): { view: NadirView; gray: Gray } => {
    const gray = fitWidth(ph.gray, MAX_WORK_WIDTH_PX);
    const scale = gray.width / ph.pose.widthPx;
    let fx0 = ph.pose.fxPx;
    if (fx0 == null || !(fx0 > 0)) fx0 = ph.pose.widthPx / 2 / Math.tan((DEFAULT_HFOV_DEG * Math.PI) / 360);
    const fx = fx0 * scale;
    return { view: { center: at[i], headingDeg: ph.pose.gimbalYawDeg, intr: { fx, fy: fx, cx: (gray.width - 1) / 2, cy: (gray.height - 1) / 2 } }, gray };
  });
  const pairs: PairJob[] = [];
  for (let i = 0; i < ok.length; i++) {
    let n = 0;
    for (let j = i + 1; j < ok.length && n < MAX_PAIRS_PER_PHOTO; j++) {
      const b = Math.hypot(at[j].x - at[i].x, at[j].y - at[i].y);
      if (headingDiff(ok[i].pose.gimbalYawDeg, ok[j].pose.gimbalYawDeg) > PAIR_MAX_HEADING_DIFF_DEG) continue;
      if (b < PAIR_MIN_BASELINE_M || b > PAIR_MAX_BASELINE_M || Math.abs(at[j].z - at[i].z) > PAIR_MAX_HEIGHT_DIFF_M) continue;
      // Depth range: from well below the ground under the photo to well above it (tall trees).
      const gc = elev ? elev(ok[i].pose) : null;
      const g0 = gc != null && Number.isFinite(gc) ? gc : tg;
      const D0 = at[i].z - g0;
      n++;
      if (!(D0 > 5)) continue;
      pairs.push({ i, j, minDepthM: Math.max(5, D0 * 0.3, D0 - 90), maxDepthM: D0 + 40 });
    }
  }
  return { ...base, views, pairs };
}

/** Step 3 (cheap): turns the matched points into raises against the lidar. results[k] belongs to prep.pairs[k]. */
export function finishCameraCheck(
  prep: CameraPrep, results: StereoPoint[][], model: SurfaceModel, elev: ElevationFn | null, takeoff: LatLon, opts: CameraCheckOptions = {},
): CameraCheckResult {
  const minRise = opts.minRiseM != null && opts.minRiseM >= 0 ? opts.minRiseM : CAMERA_CHECK_DEFAULTS.minRiseM;
  const cellM = opts.cellM != null && opts.cellM > 0 ? opts.cellM : CAMERA_CHECK_DEFAULTS.cellM;
  const minPoints = opts.minPoints != null && opts.minPoints >= 1 ? Math.round(opts.minPoints) : CAMERA_CHECK_DEFAULTS.minPoints;
  const nowYear = opts.nowYear ?? new Date().getFullYear();
  const rejected = prep.rejected.slice();
  const notes = prep.notes.slice();
  const earliest = prep.earliest;
  const makeSource = (n: number): SurfaceSourceInfo => ({
    id: `camera:${earliest ?? "photos"}`, kind: "camera", label: `Camera check, ${n} photo${n === 1 ? "" : "s"}`,
    year: earliest ? Number(earliest.slice(0, 4)) : nowYear, capturedAt: earliest,
  });
  if (prep.takeoffGroundM == null) return { raises: [], source: makeSource(0), pairsUsed: 0, points: 0, offsetM: null, rejected, notes };
  const used = new Set<number>();
  const pts: StereoPoint[] = [];
  let pairsUsed = 0;
  prep.pairs.forEach((job, k) => {
    const res = results[k] ?? [];
    if (res.length) { pairsUsed++; used.add(job.i); used.add(job.j); for (const p of res) pts.push(p); }
  });
  prep.names.forEach((name, i) => {
    if (used.has(i)) return;
    const paired = prep.pairs.some((pj) => pj.i === i || pj.j === i);
    rejected.push({ name, why: paired
      ? "No reliable matches with its neighbour photos (blurry, moving trees, or too little overlap)."
      : `No neighbour photo facing the same way (within ${PAIR_MAX_HEADING_DIFF_DEG}°) ${PAIR_MIN_BASELINE_M}-${PAIR_MAX_BASELINE_M} m away at the same height.` });
  });
  if ([...used].some((i) => !((prep.poses[i].fxPx ?? 0) > 0))) {
    notes.push(`Some photos don't say their focal length, so an ${DEFAULT_HFOV_DEG}° wide view was assumed for them; their heights are rougher.`);
  }
  const source = makeSource(used.size);
  if (!pts.length) {
    notes.push("The camera check found no usable photo pairs, so it adds nothing.");
    return { raises: [], source, pairsUsed, points: 0, offsetM: null, rejected, notes };
  }

  // Bin into cells (local metres from the takeoff point).
  const cells = new Map<string, { i: number; j: number; z: number[] }>();
  for (const p of pts) {
    const i = Math.floor(p.x / cellM), j = Math.floor(p.y / cellM), k = `${i},${j}`;
    let c = cells.get(k);
    if (!c) cells.set(k, (c = { i, j, z: [] }));
    c.z.push(p.z);
  }
  const centre = (c: { i: number; j: number }) => fromLocal(takeoff, { x: (c.i + 0.5) * cellM, y: (c.j + 0.5) * cellM });
  // Lidar surface (no growth) and ground at each cell centre.
  const ref = new Map<string, { lidar: number | null; ground: number | null }>();
  for (const [k, c] of cells) {
    const q = centre(c);
    const g = elev ? elev(q) : null;
    const ground = g != null && Number.isFinite(g) ? g : null;
    const h = ground == null ? null : model.topAt(q, ground, 0, nowYear);
    ref.set(k, { lidar: h ? h.topM : null, ground });
  }

  // One vertical offset: where most points agree with the lidar (peak of a 0.25 m histogram within +-8 m, smoothed over
  // 1 m), refined as the median of the differences within 1 m of that peak. Tall things the lidar lacks don't pull it.
  const diffs: number[] = [];
  for (const [k, c] of cells) {
    const l = ref.get(k)!.lidar;
    if (l == null) continue;
    for (const z of c.z) if (Math.abs(z - l) <= OFFSET_WINDOW_M) diffs.push(z - l);
  }
  let offsetM: number | null = null;
  if (diffs.length >= OFFSET_MIN_POINTS) {
    const bins = new Array(Math.round((2 * OFFSET_WINDOW_M) / 0.25) + 1).fill(0);
    for (const d of diffs) bins[Math.round((d + OFFSET_WINDOW_M) / 0.25)]++;
    let best = 0, bestSum = -1;
    for (let b = 0; b < bins.length; b++) {
      let sum = 0;
      for (let k = b - 2; k <= b + 2; k++) if (k >= 0 && k < bins.length) sum += bins[k];
      if (sum > bestSum) { bestSum = sum; best = b; }
    }
    const peak = best * 0.25 - OFFSET_WINDOW_M;
    const near = diffs.filter((d) => Math.abs(d - peak) <= 1).sort((a, b) => a - b);
    offsetM = Math.round(quantileSorted(near, 0.5) * 100) / 100;
    if (Math.abs(offsetM) > 3) notes.push(`The photo heights were ${Math.abs(offsetM).toFixed(1)} m ${offsetM > 0 ? "above" : "below"} the lidar and were shifted to match it.`);
  } else {
    notes.push("The camera heights couldn't be cross-checked against lidar (too little overlap), so they rest on the drone's height reading alone.");
  }
  const shift = offsetM ?? 0;

  // Cells clearly above the lidar become raises (topM: the cell's 80th percentile height).
  const raises: CameraRaise[] = [];
  let overUnknown = 0;
  for (const [k, c] of cells) {
    const r = ref.get(k)!;
    const base0 = r.lidar ?? r.ground;
    if (base0 == null) continue;
    const zs = c.z.map((z) => z - shift);
    if (zs.filter((z) => z > base0 + minRise).length < minPoints) continue;
    const q = centre(c);
    // The surface the heights would use there (lidar + growth allowance, highest in the cell, earlier raises included).
    const s = surfaceAround(model, elev, q, cellM * 0.75, { growthMPerYear: DEFAULT_GROWTH_M_PER_YEAR, nowYear });
    const base = s.topM ?? base0;
    if (zs.filter((z) => z > base + minRise).length < minPoints) continue;
    zs.sort((a, b) => a - b);
    const topM = Math.round(quantileSorted(zs, 0.8) * 10) / 10;
    if (!(topM > base)) continue;
    if (s.topM == null) overUnknown++;
    raises.push({ ...q, topM, radiusM: cellM, sourceId: source.id });
  }
  if (overUnknown) notes.push(`${overUnknown} raised spot${overUnknown === 1 ? " is" : "s are"} where there is no lidar; they only count where an assumed obstacle height is set.`);
  return { raises, source, pairsUsed, points: pts.length, offsetM, rejected, notes };
}
