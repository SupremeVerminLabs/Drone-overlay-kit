import { describe, expect, it } from "vitest";
import { align, basis, fillGaps, focalPx, outputWidth, stitch, stitchBlockers, tagAs360, type Basis, type PanoShot, type Rgba } from "../src/core/models/panorama";
import { readPhotoMeta } from "../src/core/models/photoMeta";

// A made-up world: smooth coloured noise with sharp-edged blobs, as an equirectangular picture (north in the middle).
function world(w: number, seed = 7): Rgba {
  const h = w >> 1, data = new Uint8ClampedArray(w * h * 4);
  let s = seed;
  const rnd = () => ((s = (s * 1103515245 + 12345) >>> 0) / 2 ** 32);
  const blobs = Array.from({ length: 160 }, () => ({ lon: rnd() * 2 * Math.PI, lat: Math.asin(rnd() * 2 - 1), r: 0.02 + rnd() * 0.08, c: [rnd() * 255, rnd() * 255, rnd() * 255] }));
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const lon = ((x + 0.5) / w) * 2 * Math.PI, lat = Math.PI / 2 - ((y + 0.5) / h) * Math.PI;
    const o = (y * w + x) * 4;
    let c = [90 + 60 * Math.sin(lon * 3 + lat * 5), 110 + 50 * Math.sin(lon * 5 - lat * 3), 100 + 40 * Math.cos(lat * 7)];
    for (const b of blobs) {
      if (Math.abs(lat - b.lat) > b.r) continue;
      const d = Math.acos(Math.min(1, Math.sin(lat) * Math.sin(b.lat) + Math.cos(lat) * Math.cos(b.lat) * Math.cos(lon - b.lon)));
      if (d < b.r) { c = b.c; }
    }
    data[o] = c[0]; data[o + 1] = c[1]; data[o + 2] = c[2]; data[o + 3] = 255;
  }
  return { w, h, data };
}

function sampleWorld(W: Rgba, v: number[]): number[] {
  const lon = Math.atan2(v[0], v[1]), lat = Math.asin(Math.max(-1, Math.min(1, v[2] / Math.hypot(v[0], v[1], v[2]))));
  const x = ((lon + Math.PI) / (2 * Math.PI)) * W.w - 0.5, y = ((Math.PI / 2 - lat) / Math.PI) * W.h - 0.5;
  const x0 = Math.floor(x), y0 = Math.max(0, Math.min(W.h - 2, Math.floor(y))), fx = x - x0, fy = Math.max(0, Math.min(1, y - y0));
  const px = (xx: number, yy: number, c: number) => W.data[(yy * W.w + (((xx % W.w) + W.w) % W.w)) * 4 + c];
  return [0, 1, 2].map((c) => (px(x0, y0, c) * (1 - fx) + px(x0 + 1, y0, c) * fx) * (1 - fy) + (px(x0, y0 + 1, c) * (1 - fx) + px(x0 + 1, y0 + 1, c) * fx) * fy);
}

/** A photo of the world from camera axes B, w x h pixels, brightness times gain. */
function shoot(W: Rgba, B: Basis, w: number, h: number, f: number, gain = 1): Rgba {
  const data = new Uint8ClampedArray(w * h * 4);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const sx = x - (w - 1) / 2, sy = (h - 1) / 2 - y;
    const v = [0, 1, 2].map((k) => B.d[k] * f + B.r[k] * sx + B.u[k] * sy);
    const c = sampleWorld(W, v), o = (y * w + x) * 4;
    data[o] = c[0] * gain; data[o + 1] = c[1] * gain; data[o + 2] = c[2] * gain; data[o + 3] = 255;
  }
  return { w, h, data };
}

/** The planner's 360 spot: rows at 0, -30 and -60 degrees with 8 photos each, plus one straight down. */
const SPOT = [...[0, -30, -60].flatMap((p) => Array.from({ length: 8 }, (_, k) => ({ yaw: k * 45, pitch: p }))), { yaw: 0, pitch: -90 }];

function angleBetween(a: Basis, b: Basis): number {
  // Angle of the rotation taking a to b: trace of a^T b.
  const tr = a.r[0] * b.r[0] + a.r[1] * b.r[1] + a.r[2] * b.r[2] + a.u[0] * b.u[0] + a.u[1] * b.u[1] + a.u[2] * b.u[2] + a.d[0] * b.d[0] + a.d[1] * b.d[1] + a.d[2] * b.d[2];
  return (Math.acos(Math.max(-1, Math.min(1, (tr - 1) / 2))) * 180) / Math.PI;
}

describe("panorama stitching", { timeout: 60000 }, () => {
  const W = world(1024);
  const w = 160, h = 120, f = focalPx(24, w, h)!;
  let s = 3;
  const jitter = (k: number) => (((s = (s * 69069 + 1) >>> 0) / 2 ** 32) * 2 - 1) * k;
  const truth = SPOT.map((p) => ({ ...p, roll: 0, yawT: p.yaw + jitter(3), pitchT: p.pitch + jitter(1), rollT: jitter(0.5) }));
  const shots: PanoShot[] = truth.map((t, k) => ({ img: shoot(W, basis(t.yawT, t.pitchT, t.rollT), w, h, f, 0.85 + 0.3 * ((k * 7) % 5) / 4), yawDeg: t.yaw, pitchDeg: t.pitch, rollDeg: 0, fPx: f }));

  it("works out the focal length from the 35 mm figure (DJI Air 2: about 72 degrees across)", () => {
    const fp = focalPx(24, 4000, 3000)!;
    expect((2 * Math.atan(2000 / fp) * 180) / Math.PI).toBeCloseTo(71.6, 0);
    expect(outputWidth(fp)).toBe(8192);
    expect(focalPx(null, 4000, 3000)).toBeNull();
  });

  it("lines up photos whose recorded angles are a few degrees off", () => {
    const before = truth.map((t, k) => angleBetween(basis(t.yawT, t.pitchT, t.rollT), basis(shots[k].yawDeg, shots[k].pitchDeg, 0)));
    const t0 = Date.now();
    const al = align(shots);
    console.log("align ms", Date.now() - t0, "used pairs", al.pairs.filter((p) => p.used).length, "of", al.pairs.length, "miss", al.missDeg);
    // The whole ring may end up turned a little as one piece (nothing says where north really is); compare photo to photo.
    const rel = (B: Basis[], i: number, j: number) => angleBetween(B[i], B[j]);
    const tb = truth.map((t) => basis(t.yawT, t.pitchT, t.rollT));
    const errs: number[] = [];
    for (let i = 0; i < shots.length; i++) for (let j = i + 1; j < shots.length; j++) {
      if (tb[i].d[0] * tb[j].d[0] + tb[i].d[1] * tb[j].d[1] + tb[i].d[2] * tb[j].d[2] < Math.cos(Math.PI / 3)) continue;
      errs.push(Math.abs(rel(al.bases, i, j) - rel(tb, i, j)));
    }
    errs.sort((a, b) => a - b);
    expect(Math.max(...before)).toBeGreaterThan(2);
    expect(errs[errs.length >> 1]).toBeLessThan(0.3);
    expect(errs[errs.length - 1]).toBeLessThan(1);
    expect(al.pairs.filter((p) => p.used).length).toBeGreaterThan(40);
  });

  it("stitches a full 360 picture, evens out brightness, fills the unseen sky and says how much", () => {
    const r = stitch(shots, 512);
    expect(r.out.w).toBe(512);
    expect(r.out.h).toBe(256);
    // The top of the sky (above about +29 degrees) is never photographed by this spot.
    expect(r.filled).toBeGreaterThan(0.15);
    expect(r.filled).toBeLessThan(0.35);
    // Brighter photos get turned down, darker ones up.
    const g = r.gains, raw = shots.map((_, k) => 0.85 + 0.3 * ((k * 7) % 5) / 4);
    const corr = g.map((x, k) => x * raw[k]);
    expect(Math.max(...corr) / Math.min(...corr)).toBeLessThan(1.1);
    // Seen part looks like the world: compare the band from -80 to +20 degrees to the truth, after an overall brightness match.
    let se = 0, n = 0, sumO = 0, sumT = 0;
    const rows: Array<[number, number, number]> = [];
    for (let y = Math.round(256 * (70 / 180)); y < Math.round(256 * (170 / 180)); y++) for (let x = 0; x < 512; x++) {
      const lat = Math.PI / 2 - ((y + 0.5) / 256) * Math.PI, lon = ((x + 0.5) / 512) * 2 * Math.PI - Math.PI;
      const t = sampleWorld(W, [Math.sin(lon) * Math.cos(lat), Math.cos(lon) * Math.cos(lat), Math.sin(lat)]);
      const o = (y * 512 + x) * 4;
      rows.push([r.out.data[o + 1], t[1], 0]); sumO += r.out.data[o + 1]; sumT += t[1];
    }
    const k = sumT / sumO;
    for (const [o, t] of rows) { se += (o * k - t) ** 2; n++; }
    expect(Math.sqrt(se / n)).toBeLessThan(25);
  });

  it("explains photos it can't use", () => {
    expect(stitchBlockers([{ yaw: 0, pitch: 0, f35: 24 }])[0]).toMatch(/at least 2/);
    expect(stitchBlockers([{ yaw: 0, pitch: 0, f35: 24 }, { yaw: null, pitch: null, f35: 24 }]).join(" ")).toMatch(/1 photo doesn't say which way/);
    expect(stitchBlockers([{ yaw: 0, pitch: 0, f35: 24 }, { yaw: 45, pitch: 0, f35: 24 }])).toEqual([]);
  });

  it("fills unseen sky from the photographed sky below it", () => {
    const d = new Uint8ClampedArray(4 * 4 * 4).fill(0), seen = new Uint8Array(16);
    for (let x = 0; x < 4; x++) { seen[3 * 4 + x] = 1; d[(3 * 4 + x) * 4] = 200; }
    expect(fillGaps(d, seen, 4, 4)).toBeCloseTo(0.75);
    expect(d[0]).toBe(200);
  });

  it("tags the JPEG as a photo sphere without breaking it", () => {
    const jpeg = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0, 4, 1, 2, 0xff, 0xd9]);
    const t = tagAs360(jpeg, 8192, 4096);
    expect([...t.subarray(0, 8)]).toEqual([0xff, 0xd8, 0xff, 0xe0, 0, 4, 1, 2]);
    expect([t[8], t[9]]).toEqual([0xff, 0xe1]);
    expect(new TextDecoder().decode(t)).toContain('GPano:ProjectionType="equirectangular"');
    expect([...t.subarray(t.length - 2)]).toEqual([0xff, 0xd9]);
    expect(readPhotoMeta(t).widthPx).toBe(0);
  });
});
