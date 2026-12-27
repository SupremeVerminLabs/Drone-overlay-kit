import { describe, expect, it } from "vitest";
import { matchNadirPair, type Gray, type NadirView } from "../src/core/stereo";
import { loadPineFork, quantile } from "./pinefork";

describe("matchNadirPair on the synthetic Pine Fork pair (half size)", () => {
  it("matches a good share of the frame with sub-metre median height error", () => {
    const pf = loadPineFork();
    const { fx, fy, cx, cy } = pf.meta.image;
    const view = (c: [number, number, number]): NadirView => ({ center: { x: c[0], y: c[1], z: c[2] }, headingDeg: 0, intr: { fx, fy, cx, cy } });
    const t0 = Date.now();
    const res = matchNadirPair(pf.left, pf.right, view(pf.meta.left_center_m), view(pf.meta.right_center_m), { minDepthM: 60, maxDepthM: 170 });
    const ms = Date.now() - t0;
    const errs: number[] = [];
    let big = 0;
    for (const p of res.points) {
      const t = pf.truthTop(p.x, p.y);
      if (t == null) continue;
      const e = Math.abs(p.z - t);
      errs.push(e);
      if (e > 3) big++;
    }
    errs.sort((a, b) => a - b);
    const med = quantile(errs, 0.5), p90 = quantile(errs, 0.9);
    console.log(`  pine fork half size: accepted ${(res.acceptedFraction * 100).toFixed(1)}% of ${res.sampled} samples, ` +
      `median |dz| ${med.toFixed(2)} m, p90 ${p90.toFixed(2)} m, over 3 m ${((big / errs.length) * 100).toFixed(2)}%, ` +
      `d ${res.dMin}-${res.dMax}, ${ms} ms`);
    expect(res.acceptedFraction).toBeGreaterThanOrEqual(0.2);
    expect(errs.length).toBeGreaterThan(res.points.length * 0.95);
    expect(med).toBeLessThanOrEqual(0.6);
    expect(p90).toBeLessThanOrEqual(2);
  }, 60_000);

  it("coarse to fine (used for bigger photos) gives the same quality", () => {
    const pf = loadPineFork();
    const { fx, fy, cx, cy } = pf.meta.image;
    const view = (c: [number, number, number]): NadirView => ({ center: { x: c[0], y: c[1], z: c[2] }, headingDeg: 0, intr: { fx, fy, cx, cy } });
    const res = matchNadirPair(pf.left, pf.right, view(pf.meta.left_center_m), view(pf.meta.right_center_m), { minDepthM: 60, maxDepthM: 170, pyramid: true });
    const errs = res.points.map((p) => Math.abs(p.z - (pf.truthTop(p.x, p.y) ?? Infinity))).sort((a, b) => a - b);
    console.log(`  pine fork half size, coarse to fine: accepted ${(res.acceptedFraction * 100).toFixed(1)}%, median |dz| ${quantile(errs, 0.5).toFixed(2)} m, p90 ${quantile(errs, 0.9).toFixed(2)} m`);
    expect(res.acceptedFraction).toBeGreaterThanOrEqual(0.2);
    expect(quantile(errs, 0.5)).toBeLessThanOrEqual(0.6);
    expect(quantile(errs, 0.9)).toBeLessThanOrEqual(2);
  }, 60_000);

  it("gives the same surface when the photos are turned and the move runs another way", () => {
    // Turn the pair 90 degrees (photo top facing east): the matcher must turn them back itself.
    const pf = loadPineFork();
    const { fx, fy, cx, cy, width: W, height: H } = pf.meta.image;
    const turn = (g: Gray): Gray => {
      // Photo top facing east: old pixel (u, v) lands at column v, row W-1-u of the turned photo (H wide, W tall).
      const out = new Uint8Array(W * H);
      for (let v = 0; v < H; v++) for (let u = 0; u < W; u++) out[(W - 1 - u) * H + v] = g.data[v * W + u];
      return { width: H, height: W, data: out };
    };
    const L = turn(pf.left), R = turn(pf.right);
    const intr = { fx: fy, fy: fx, cx: cy, cy: W - 1 - cx };
    const view = (c: [number, number, number]): NadirView => ({ center: { x: c[0], y: c[1], z: c[2] }, headingDeg: 90, intr });
    const res = matchNadirPair(L, R, view(pf.meta.left_center_m), view(pf.meta.right_center_m), { minDepthM: 60, maxDepthM: 170 });
    const errs = res.points.map((p) => Math.abs(p.z - (pf.truthTop(p.x, p.y) ?? Infinity))).sort((a, b) => a - b);
    expect(res.acceptedFraction).toBeGreaterThanOrEqual(0.2);
    expect(quantile(errs, 0.5)).toBeLessThanOrEqual(0.6);
  }, 60_000);

  it("refuses photos taken from the same spot", () => {
    const g: Gray = { width: 40, height: 30, data: new Uint8Array(1200) };
    const v: NadirView = { center: { x: 0, y: 0, z: 100 }, headingDeg: 0, intr: { fx: 30, fy: 30, cx: 19.5, cy: 14.5 } };
    const res = matchNadirPair(g, g, v, v, { minDepthM: 50, maxDepthM: 150 });
    expect(res.points).toHaveLength(0);
    expect(res.note).toMatch(/same spot/);
  });
});
