// Models, 360 panorama: stitches a ring of photos taken from one spot (the planner's panorama spot, or DJI Fly's
// Sphere source photos) into one equirectangular picture. The drone writes where the camera pointed for each photo
// (gimbal yaw, pitch, roll in DJI's XMP), so each photo starts in roughly the right place; the compass is only good to
// a few degrees, so every overlapping pair is then lined up by comparing edges, and one small turn per photo is solved
// so all the pairs agree. Brightness is evened out, overlaps are feathered, and sky the camera never saw is filled
// in from the nearest photographed sky (and counted, so the page can say how much). Pure TypeScript, no DOM.
// shortcut: feathered blending, not multi-band, so a moving object or a big alignment miss shows as a soft ghost.

export interface Rgba { w: number; h: number; data: Uint8ClampedArray | Uint8Array }

export interface PanoShot {
  img: Rgba;
  yawDeg: number;
  pitchDeg: number;
  rollDeg: number;
  /** Focal length in pixels at img's size. */
  fPx: number;
}

export interface PairResult { i: number; j: number; score: number; used: boolean }

export interface PanoResult {
  out: Rgba;
  /** Share of the picture that no photo covered and was filled in (0..1). */
  filled: number;
  /** Turn each photo needed after lining up, degrees (how far off the drone's angles were). */
  turnsDeg: number[];
  /** Brightness factor applied to each photo. */
  gains: number[];
  pairs: PairResult[];
  /** After lining up: median and worst leftover miss over the pairs used, degrees. */
  missDeg: { median: number; worst: number };
}

type V3 = [number, number, number];
/** Camera axes in the world (x east, y north, z up): right, up, forward. */
export interface Basis { r: V3; u: V3; d: V3 }

const RAD = Math.PI / 180;
const dot = (a: V3, b: V3) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
const cross = (a: V3, b: V3): V3 => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
const norm = (a: V3): V3 => { const l = Math.hypot(a[0], a[1], a[2]) || 1; return [a[0] / l, a[1] / l, a[2] / l]; };
const add = (a: V3, b: V3, k = 1): V3 => [a[0] + k * b[0], a[1] + k * b[1], a[2] + k * b[2]];

/** Focal length in pixels from the 35 mm-equivalent focal (measured on the 43.27 mm diagonal, as DJI states it). */
export function focalPx(focal35Mm: number | null, w: number, h: number, digitalZoom: number | null = null): number | null {
  if (!focal35Mm || focal35Mm <= 0 || !w || !h) return null;
  return (Math.hypot(w, h) * focal35Mm) / 43.267 * (digitalZoom && digitalZoom > 1 ? digitalZoom : 1);
}

/** Camera axes for gimbal yaw (clockwise from north), pitch (up is positive) and roll (clockwise seen from behind). */
export function basis(yawDeg: number, pitchDeg: number, rollDeg: number): Basis {
  const y = yawDeg * RAD, p = pitchDeg * RAD, q = rollDeg * RAD;
  const d: V3 = [Math.sin(y) * Math.cos(p), Math.cos(y) * Math.cos(p), Math.sin(p)];
  const r0: V3 = [Math.cos(y), -Math.sin(y), 0];
  const u0 = cross(r0, d);
  return { d, r: add([r0[0] * Math.cos(q), r0[1] * Math.cos(q), r0[2] * Math.cos(q)], u0, -Math.sin(q)), u: add([u0[0] * Math.cos(q), u0[1] * Math.cos(q), u0[2] * Math.cos(q)], r0, Math.sin(q)) };
}

/** Rodrigues: v turned by the small world-frame rotation vector w (radians). */
function turn(v: V3, w: V3): V3 {
  const a = Math.hypot(w[0], w[1], w[2]);
  if (a < 1e-12) return v;
  const k: V3 = [w[0] / a, w[1] / a, w[2] / a], c = Math.cos(a), s = Math.sin(a), kv = cross(k, v), kd = dot(k, v);
  return [v[0] * c + kv[0] * s + k[0] * kd * (1 - c), v[1] * c + kv[1] * s + k[1] * kd * (1 - c), v[2] * c + kv[2] * s + k[2] * kd * (1 - c)];
}

export function turnBasis(b: Basis, w: V3): Basis { return { r: turn(b.r, w), u: turn(b.u, w), d: turn(b.d, w) }; }

/** Grey copy shrunk so the longest side is at most side; returns the scale used. */
function greyCopy(img: Rgba, side: number): { g: Float32Array; w: number; h: number; s: number } {
  const s = Math.min(1, side / Math.max(img.w, img.h)), w = Math.max(2, Math.round(img.w * s)), h = Math.max(2, Math.round(img.h * s));
  const g = new Float32Array(w * h), fx = img.w / w, fy = img.h / h;
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    let sum = 0, n = 0;
    const x0 = Math.floor(x * fx), x1 = Math.max(x0 + 1, Math.floor((x + 1) * fx)), y0 = Math.floor(y * fy), y1 = Math.max(y0 + 1, Math.floor((y + 1) * fy));
    for (let yy = y0; yy < y1; yy++) for (let xx = x0; xx < x1; xx++) { const o = (yy * img.w + xx) * 4; sum += 0.299 * img.data[o] + 0.587 * img.data[o + 1] + 0.114 * img.data[o + 2]; n++; }
    g[y * w + x] = sum / n;
  }
  return { g, w, h, s: w / img.w };
}

interface Small { g: Float32Array; w: number; h: number; f: number }

/** Bilinear sample of a grey image; NaN outside. */
function sampleGrey(im: Small, x: number, y: number): number {
  if (x < 0 || y < 0 || x > im.w - 1 || y > im.h - 1) return NaN;
  const x0 = Math.min(im.w - 2, Math.floor(x)), y0 = Math.min(im.h - 2, Math.floor(y)), fx = x - x0, fy = y - y0, o = y0 * im.w + x0;
  return (im.g[o] * (1 - fx) + im.g[o + 1] * fx) * (1 - fy) + (im.g[o + im.w] * (1 - fx) + im.g[o + im.w + 1] * fx) * fy;
}

/** A photo drawn onto a flat plane facing m (axes a, b), size x size pixels over +-halfTan. NaN where it doesn't reach. */
function planeView(im: Small, B: Basis, m: V3, a: V3, b: V3, size: number, halfTan: number): Float32Array {
  const out = new Float32Array(size * size), step = (2 * halfTan) / size, cx = (im.w - 1) / 2, cy = (im.h - 1) / 2;
  for (let y = 0; y < size; y++) {
    const t = halfTan - (y + 0.5) * step;
    for (let x = 0; x < size; x++) {
      const s = -halfTan + (x + 0.5) * step;
      const v: V3 = [m[0] + s * a[0] + t * b[0], m[1] + s * a[1] + t * b[1], m[2] + s * a[2] + t * b[2]];
      const z = dot(B.d, v);
      out[y * size + x] = z <= 1e-6 ? NaN : sampleGrey(im, cx + (im.f * dot(B.r, v)) / z, cy - (im.f * dot(B.u, v)) / z);
    }
  }
  return out;
}

/** Edge strength (gradient length), so a brightness difference between the two photos doesn't matter. NaN stays NaN. */
function edges(p: Float32Array, size: number): Float32Array {
  const out = new Float32Array(size * size).fill(NaN);
  for (let y = 1; y < size - 1; y++) for (let x = 1; x < size - 1; x++) {
    const i = y * size + x, gx = p[i + 1] - p[i - 1], gy = p[i + size] - p[i - size];
    if (Number.isFinite(gx) && Number.isFinite(gy)) out[i] = Math.hypot(gx, gy);
  }
  return out;
}

/** Normalised correlation of A(p) with B(p + (dx, dy)) where both exist; also how many pixels took part. */
function ncc(A: Float32Array, B: Float32Array, size: number, dx: number, dy: number): { c: number; n: number } {
  let n = 0, sa = 0, sb = 0, saa = 0, sbb = 0, sab = 0;
  const x0 = Math.max(0, -dx), x1 = Math.min(size, size - dx), y0 = Math.max(0, -dy), y1 = Math.min(size, size - dy);
  for (let y = y0; y < y1; y += 1) for (let x = x0; x < x1; x++) {
    const a = A[y * size + x], b = B[(y + dy) * size + x + dx];
    if (!(a === a && b === b)) continue; // NaN check
    n++; sa += a; sb += b; saa += a * a; sbb += b * b; sab += a * b;
  }
  if (n < 50) return { c: -1, n };
  const va = saa - (sa * sa) / n, vb = sbb - (sb * sb) / n;
  return { c: va > 1e-9 && vb > 1e-9 ? (sab - (sa * sb) / n) / Math.sqrt(va * vb) : -1, n };
}

const PLANE_HALF_DEG = 24;
const LEVELS: Array<{ size: number; range: number }> = [{ size: 64, range: 12 }, { size: 128, range: 2 }, { size: 256, range: 1 }];

/**
 * How far photo j is off from photo i, as a world-frame turn to give j (radians, the part across the line between
 * them), with the match score. null when they barely overlap or the edges don't agree well enough to trust.
 */
export function measurePair(I: Small, Bi: Basis, J: Small, Bj: Basis, coarse = true): { a: V3; b: V3; ma: number; mb: number; score: number } | null {
  const m = norm(add(Bi.d, Bj.d));
  const ref: V3 = Math.abs(m[2]) > 0.9 ? norm(add(Bi.r, Bj.r)) : [0, 0, 1];
  const a = norm(cross(ref, m)), b = cross(m, a);
  const halfTan = Math.tan(PLANE_HALF_DEG * RAD);
  let sx = 0, sy = 0, best = { c: -1, n: 0 };
  // Once lined up roughly, the coarse search is skipped and the middle level looks a little wider instead.
  for (const [k, lv0] of LEVELS.entries()) {
    if (!coarse && k === 0) continue;
    const lv = !coarse && k === 1 ? { size: lv0.size, range: 4 } : lv0;
    if (k > 0) { sx *= 2; sy *= 2; }
    const A = edges(planeView(I, Bi, m, a, b, lv.size, halfTan), lv.size), B = edges(planeView(J, Bj, m, a, b, lv.size, halfTan), lv.size);
    if (k === (coarse ? 0 : 1)) { const o = ncc(A, B, lv.size, 0, 0); if (o.n < lv.size * lv.size * 0.06) return null; }
    let bx = sx, by = sy; best = { c: -2, n: 0 };
    const grid: number[][] = [];
    for (let dy = -lv.range; dy <= lv.range; dy++) {
      const row: number[] = [];
      for (let dx = -lv.range; dx <= lv.range; dx++) {
        const r = ncc(A, B, lv.size, sx + dx, sy + dy);
        row.push(r.c);
        if (r.c > best.c) { best = r; bx = sx + dx; by = sy + dy; }
      }
      grid.push(row);
    }
    // Sub-pixel on the finest level: a parabola through the best score and its neighbours.
    if (k === LEVELS.length - 1) {
      const gx = bx - sx + lv.range, gy = by - sy + lv.range, at = (yy: number, xx: number) => grid[yy]?.[xx] ?? NaN;
      const fit = (l: number, c: number, r: number) => (Number.isFinite(l) && Number.isFinite(r) && l + r - 2 * c < 0 ? (0.5 * (l - r)) / (l + r - 2 * c) : 0);
      sx = bx + Math.max(-0.5, Math.min(0.5, fit(at(gy, gx - 1), at(gy, gx), at(gy, gx + 1))));
      sy = by + Math.max(-0.5, Math.min(0.5, fit(at(gy - 1, gx), at(gy, gx), at(gy + 1, gx))));
    } else { sx = bx; sy = by; }
  }
  if (best.c < 0.25) return null;
  const px = (2 * halfTan) / LEVELS[LEVELS.length - 1].size;
  // J matches I when sampled at p + (sx, -sy) on the plane (image y runs down): turn J so that content moves back.
  return { a, b, ma: -sy * px, mb: -sx * px, score: best.c };
}

/** Solves a small dense system in place (Gaussian elimination with partial pivoting). */
export function solve(A: Float64Array, rhs: Float64Array, n: number): Float64Array {
  for (let c = 0; c < n; c++) {
    let p = c;
    for (let r = c + 1; r < n; r++) if (Math.abs(A[r * n + c]) > Math.abs(A[p * n + c])) p = r;
    if (p !== c) { for (let k = 0; k < n; k++) [A[c * n + k], A[p * n + k]] = [A[p * n + k], A[c * n + k]]; [rhs[c], rhs[p]] = [rhs[p], rhs[c]]; }
    const d = A[c * n + c] || 1e-12;
    for (let r = c + 1; r < n; r++) {
      const f = A[r * n + c] / d;
      if (!f) continue;
      for (let k = c; k < n; k++) A[r * n + k] -= f * A[c * n + k];
      rhs[r] -= f * rhs[c];
    }
  }
  const x = new Float64Array(n);
  for (let r = n - 1; r >= 0; r--) { let s = rhs[r]; for (let k = r + 1; k < n; k++) s -= A[r * n + k] * x[k]; x[r] = s / (A[r * n + r] || 1e-12); }
  return x;
}

export interface AlignResult { bases: Basis[]; turns: V3[]; pairs: PairResult[]; missDeg: { median: number; worst: number } }

/** Lines the photos up: measure every overlapping pair, solve one small turn per photo, repeat. */
export function align(shots: PanoShot[], rounds = 2, progress?: (f: number) => void): AlignResult {
  const n = shots.length;
  const small: Small[] = shots.map((s) => { const g = greyCopy(s.img, 640); return { g: g.g, w: g.w, h: g.h, f: s.fPx * g.s }; });
  const start = shots.map((s) => basis(s.yawDeg, s.pitchDeg, s.rollDeg));
  let bases = start.slice();
  const total: V3[] = shots.map(() => [0, 0, 0]);
  const cand: Array<[number, number]> = [];
  for (let i = 0; i < n; i++) for (let j = i + 1; j < n; j++) if (dot(start[i].d, start[j].d) > Math.cos(62 * RAD)) cand.push([i, j]);
  let pairs: PairResult[] = [];
  let misses: number[] = [];
  for (let round = 0; round <= rounds; round++) {
    const meas: Array<{ i: number; j: number; r: NonNullable<ReturnType<typeof measurePair>> }> = [];
    pairs = []; misses = [];
    cand.forEach(([i, j], k) => {
      const r = measurePair(small[i], bases[i], small[j], bases[j], round === 0);
      pairs.push({ i, j, score: r?.score ?? 0, used: !!r });
      if (r) { meas.push({ i, j, r }); misses.push(Math.hypot(r.ma, r.mb) / RAD); }
      progress?.((round + (k + 1) / cand.length) / (rounds + 1));
    });
    if (round === rounds || !meas.length) break;
    // Least squares: for each pair, a.(w_j - w_i) = ma and b.(w_j - w_i) = mb, plus a light pull of every turn to 0.
    const N = 3 * n, A = new Float64Array(N * N), rhs = new Float64Array(N);
    for (const { i, j, r } of meas) {
      const wgt = r.score;
      for (const [ax, val] of [[r.a, r.ma], [r.b, r.mb]] as Array<[V3, number]>) {
        const idx = [3 * i, 3 * i + 1, 3 * i + 2, 3 * j, 3 * j + 1, 3 * j + 2], co = [-ax[0], -ax[1], -ax[2], ax[0], ax[1], ax[2]];
        for (let p = 0; p < 6; p++) { rhs[idx[p]] += wgt * co[p] * val; for (let q = 0; q < 6; q++) A[idx[p] * N + idx[q]] += wgt * co[p] * co[q]; }
      }
    }
    for (let k = 0; k < N; k++) A[k * N + k] += 0.02;
    const w = solve(A, rhs, N);
    bases = bases.map((b, k) => turnBasis(b, [w[3 * k], w[3 * k + 1], w[3 * k + 2]]));
    for (let k = 0; k < n; k++) total[k] = add(total[k], [w[3 * k], w[3 * k + 1], w[3 * k + 2]]);
  }
  misses.sort((x, y) => x - y);
  return { bases, turns: total, pairs, missDeg: { median: misses.length ? misses[misses.length >> 1] : NaN, worst: misses.length ? misses[misses.length - 1] : NaN } };
}

/** Brightness factor per photo so overlaps match (geometric, pulled lightly towards 1). */
export function gainsFor(shots: PanoShot[], bases: Basis[]): number[] {
  const n = shots.length, small: Small[] = shots.map((s) => { const g = greyCopy(s.img, 320); return { g: g.g, w: g.w, h: g.h, f: s.fPx * g.s }; });
  const A = new Float64Array(n * n), rhs = new Float64Array(n), halfTan = Math.tan(PLANE_HALF_DEG * RAD);
  for (let i = 0; i < n; i++) for (let j = i + 1; j < n; j++) {
    if (dot(bases[i].d, bases[j].d) < Math.cos(62 * RAD)) continue;
    const m = norm(add(bases[i].d, bases[j].d)), ref: V3 = Math.abs(m[2]) > 0.9 ? norm(add(bases[i].r, bases[j].r)) : [0, 0, 1];
    const a = norm(cross(ref, m)), b = cross(m, a);
    const P = planeView(small[i], bases[i], m, a, b, 48, halfTan), Q = planeView(small[j], bases[j], m, a, b, 48, halfTan);
    let si = 0, sj = 0, c = 0;
    for (let k = 0; k < P.length; k++) if (P[k] === P[k] && Q[k] === Q[k]) { si += P[k]; sj += Q[k]; c++; }
    if (c < 100 || si < c || sj < c) continue;
    const d = Math.log(sj / si), wgt = c / 100;
    A[i * n + i] += wgt; A[j * n + j] += wgt; A[i * n + j] -= wgt; A[j * n + i] -= wgt;
    rhs[i] += wgt * d; rhs[j] -= wgt * d;
  }
  for (let k = 0; k < n; k++) A[k * n + k] += 1;
  return [...solve(A, rhs, n)].map((g) => Math.min(2, Math.max(0.5, Math.exp(g))));
}

/**
 * Draws the equirectangular picture (width w, height w/2; north in the middle, east to the right). Each pixel is the
 * feathered mix of every photo that sees it. Pixels nobody saw are filled from the nearest photographed pixel above or
 * below in their column, then smoothed sideways, and counted in filled.
 */
export function render(shots: PanoShot[], bases: Basis[], gains: number[], w: number, progress?: (f: number) => void): { out: Rgba; filled: number } {
  const h = w >> 1, data = new Uint8ClampedArray(w * h * 4), seen = new Uint8Array(w * h);
  const cams = shots.map((s, k) => ({ ...bases[k], f: s.fPx, cx: (s.img.w - 1) / 2, cy: (s.img.h - 1) / 2, iw: s.img.w, ih: s.img.h, px: s.img.data, g: gains[k], cosMax: Math.cos(Math.atan(Math.hypot(s.img.w, s.img.h) / 2 / s.fPx)) }));
  for (let y = 0; y < h; y++) {
    const lat = Math.PI / 2 - ((y + 0.5) / h) * Math.PI, cl = Math.cos(lat), sl = Math.sin(lat);
    for (let x = 0; x < w; x++) {
      const lon = ((x + 0.5) / w) * 2 * Math.PI - Math.PI;
      const vx = Math.sin(lon) * cl, vy = Math.cos(lon) * cl;
      let R = 0, G = 0, Bc = 0, W = 0;
      for (const c of cams) {
        const z = c.d[0] * vx + c.d[1] * vy + c.d[2] * sl;
        if (z < c.cosMax) continue;
        const ix = c.cx + (c.f * (c.r[0] * vx + c.r[1] * vy + c.r[2] * sl)) / z, iy = c.cy - (c.f * (c.u[0] * vx + c.u[1] * vy + c.u[2] * sl)) / z;
        if (ix < 0 || iy < 0 || ix > c.iw - 1 || iy > c.ih - 1) continue;
        const tx = 1 - Math.abs((2 * ix) / (c.iw - 1) - 1), ty = 1 - Math.abs((2 * iy) / (c.ih - 1) - 1), wt = (tx * ty) ** 4 + 1e-9;
        const x0 = Math.min(c.iw - 2, ix | 0), y0 = Math.min(c.ih - 2, iy | 0), fx = ix - x0, fy = iy - y0, o = (y0 * c.iw + x0) * 4, o2 = o + c.iw * 4;
        const k00 = (1 - fx) * (1 - fy), k10 = fx * (1 - fy), k01 = (1 - fx) * fy, k11 = fx * fy, gw = wt * c.g, p = c.px;
        R += gw * (p[o] * k00 + p[o + 4] * k10 + p[o2] * k01 + p[o2 + 4] * k11);
        G += gw * (p[o + 1] * k00 + p[o + 5] * k10 + p[o2 + 1] * k01 + p[o2 + 5] * k11);
        Bc += gw * (p[o + 2] * k00 + p[o + 6] * k10 + p[o2 + 2] * k01 + p[o2 + 6] * k11);
        W += wt;
      }
      const o = (y * w + x) * 4;
      if (W > 0) { data[o] = R / W; data[o + 1] = G / W; data[o + 2] = Bc / W; seen[y * w + x] = 1; }
      data[o + 3] = 255;
    }
    if (progress && (y & 63) === 0) progress(y / h);
  }
  return { out: { w, h, data }, filled: fillGaps(data, seen, w, h) };
}

/**
 * Fills unseen pixels and returns the share filled. Above the highest photo (and below the lowest, when nothing looked
 * straight down) each row is a sideways blur of the row next to it, so the photographed sky fades smoothly into one
 * colour at the top instead of streaking. A rare hole between photos takes the nearest seen pixel in its column.
 */
export function fillGaps(data: Uint8ClampedArray, seen: Uint8Array, w: number, h: number): number {
  let filled = 0;
  const first = new Int32Array(w).fill(-1), last = new Int32Array(w).fill(-1);
  for (let x = 0; x < w; x++) for (let y = 0; y < h; y++) if (seen[y * w + x]) { if (first[x] < 0) first[x] = y; last[x] = y; }
  for (let i = 0; i < w * h; i++) if (!seen[i]) filled++;
  if (!filled) return 0;
  if (first.every((f) => f < 0)) { for (let i = 0; i < w * h; i++) data[4 * i] = data[4 * i + 1] = data[4 * i + 2] = 128; return 1; }
  for (let x = 0; x < w; x++) for (let y = first[x] + 1; y < last[x]; y++) {
    if (seen[y * w + x]) continue;
    const s = (nearestSeen(seen, w, x, y, h) * w + x) * 4, o = (y * w + x) * 4;
    data[o] = data[s]; data[o + 1] = data[s + 1]; data[o + 2] = data[s + 2];
  }
  // The smear runs in floats: rounding each row back to whole levels would freeze faint stripes in place.
  const rad = Math.max(2, Math.round(w / 256)), row = new Float32Array(w * 3), next = new Float32Array(w * 3);
  const load = (y: number) => { for (let x = 0; x < w; x++) for (let c = 0; c < 3; c++) row[x * 3 + c] = data[(y * w + x) * 4 + c]; };
  const smear = (y: number, gap: (x: number) => boolean) => {
    const acc = [0, 0, 0];
    for (let k = -rad; k <= rad; k++) for (let c = 0; c < 3; c++) acc[c] += row[(((k % w) + w) % w) * 3 + c];
    for (let x = 0; x < w; x++) {
      const o = (y * w + x) * 4;
      for (let c = 0; c < 3; c++) {
        next[x * 3 + c] = gap(x) ? acc[c] / (2 * rad + 1) : data[o + c];
        if (gap(x)) data[o + c] = next[x * 3 + c];
      }
      const out = (((x - rad) % w) + w) % w, inn = (x + rad + 1) % w;
      for (let c = 0; c < 3; c++) acc[c] += row[inn * 3 + c] - row[out * 3 + c];
    }
    row.set(next);
  };
  // Columns no photo reached at all count as gap from top to bottom; they borrow from their neighbours through the blur.
  const top = (x: number) => (first[x] < 0 ? h : first[x]), bottom = (x: number) => (last[x] < 0 ? -1 : last[x]);
  let maxFirst = 0, minLast = h - 1;
  for (let x = 0; x < w; x++) { maxFirst = Math.max(maxFirst, Math.min(h - 1, top(x))); if (first[x] >= 0) minLast = Math.min(minLast, bottom(x)); }
  load(maxFirst);
  for (let y = maxFirst - 1; y >= 0; y--) smear(y, (x) => y < top(x));
  load(minLast);
  for (let y = minLast + 1; y < h; y++) smear(y, (x) => y > bottom(x) && first[x] >= 0);
  return filled / (w * h);
}

function nearestSeen(seen: Uint8Array, w: number, x: number, y: number, h: number): number {
  for (let k = 1; k < h; k++) {
    if (y - k >= 0 && seen[(y - k) * w + x]) return y - k;
    if (y + k < h && seen[(y + k) * w + x]) return y + k;
  }
  return -1;
}

/** Output width: about the photos' own detail, a power-of-two-friendly size between 2048 and 8192 pixels. */
export function outputWidth(fullFocalPx: number): number {
  return Math.min(8192, Math.max(2048, Math.round((2 * Math.PI * fullFocalPx) / 1024) * 1024));
}

/** Plain reasons the photos can't be stitched, or [] when they can. */
export function stitchBlockers(metas: Array<{ yaw: number | null; pitch: number | null; f35: number | null }>): string[] {
  const out: string[] = [];
  if (metas.length < 2) out.push("Pick at least 2 overlapping photos taken from the same spot.");
  const noAngles = metas.filter((m) => m.yaw == null || m.pitch == null).length;
  if (noAngles) out.push(`${noAngles} photo${noAngles === 1 ? " doesn't" : "s don't"} say which way the camera pointed (no DJI gimbal angles), so ${noAngles === 1 ? "it" : "they"} can't be placed. Use the original photos from the drone's card.`);
  const noLens = metas.filter((m) => !m.f35).length;
  if (noLens) out.push(`${noLens} photo${noLens === 1 ? " has" : "s have"} no lens focal length, so ${noLens === 1 ? "its" : "their"} field of view isn't known.`);
  return out;
}

/** The whole job: line up, even out brightness, draw. */
export function stitch(shots: PanoShot[], w: number, progress?: (stage: string, f: number) => void): PanoResult {
  const al = align(shots, 2, (f) => progress?.("Lining up the photos", f));
  progress?.("Evening out brightness", 0);
  const gains = gainsFor(shots, al.bases);
  const { out, filled } = render(shots, al.bases, gains, w, (f) => progress?.("Drawing the 360 picture", f));
  return { out, filled, gains, pairs: al.pairs, missDeg: al.missDeg, turnsDeg: al.turns.map((t) => Math.hypot(t[0], t[1], t[2]) / RAD) };
}

/** Puts Google's photo-sphere tags in a JPEG so phones, Google Photos and Facebook open it as a 360 picture. */
export function tagAs360(jpeg: Uint8Array, w: number, h: number): Uint8Array {
  if (jpeg[0] !== 0xff || jpeg[1] !== 0xd8) return jpeg;
  const xmp = `<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"><rdf:Description rdf:about="" xmlns:GPano="http://ns.google.com/photos/1.0/panorama/" GPano:ProjectionType="equirectangular" GPano:UsePanoramaViewer="True" GPano:FullPanoWidthPixels="${w}" GPano:FullPanoHeightPixels="${h}" GPano:CroppedAreaImageWidthPixels="${w}" GPano:CroppedAreaImageHeightPixels="${h}" GPano:CroppedAreaLeftPixels="0" GPano:CroppedAreaTopPixels="0" GPano:PoseHeadingDegrees="0"/></rdf:RDF></x:xmpmeta>`;
  const body = new TextEncoder().encode(`http://ns.adobe.com/xap/1.0/\0${xmp}`);
  const seg = new Uint8Array(4 + body.length);
  seg.set([0xff, 0xe1, (body.length + 2) >> 8, (body.length + 2) & 255]); seg.set(body, 4);
  // After SOI and a JFIF APP0 if there is one.
  let at = 2;
  if (jpeg[2] === 0xff && jpeg[3] === 0xe0) at = 4 + ((jpeg[4] << 8) | jpeg[5]);
  const out = new Uint8Array(jpeg.length + seg.length);
  out.set(jpeg.subarray(0, at)); out.set(seg, at); out.set(jpeg.subarray(at), at + seg.length);
  return out;
}
