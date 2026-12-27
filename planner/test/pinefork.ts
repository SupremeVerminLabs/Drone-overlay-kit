// Loads the small Pine Fork stereo fixtures (test/fixtures/pinefork, made by tools/fixtures/make_pinefork_fixtures.py from
// Astra's synthetic demo scene: a fictional wooded property, no real place). Test helper only.
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { gunzipSync } from "node:zlib";
import type { Gray } from "../src/core/stereo";

const DIR = fileURLToPath(new URL("./fixtures/pinefork/", import.meta.url));

export interface PineFork {
  meta: {
    image: { width: number; height: number; fx: number; fy: number; cx: number; cy: number };
    left_center_m: [number, number, number];
    right_center_m: [number, number, number];
    dsm: { west: number; north: number; cellM: number; cols: number; rows: number; nodata: number };
    ground: { west: number; north: number; stepM: number; cols: number; rows: number };
  };
  left: Gray;
  right: Gray;
  /** Highest visible surface near (x east, y north), metres; null outside the grid. Empty cells use their neighbours. */
  truthTop(x: number, y: number): number | null;
  /** Bare ground at (x, y), metres, bilinear; null outside the grid. */
  ground(x: number, y: number): number | null;
}

function i16(name: string): Int16Array {
  const b = gunzipSync(readFileSync(resolve(DIR, name)));
  const out = new Int16Array(b.length / 2);
  for (let i = 0; i < out.length; i++) out[i] = b.readInt16LE(2 * i);
  return out;
}

let cached: PineFork | null = null;

export function loadPineFork(): PineFork {
  if (cached) return cached;
  const meta = JSON.parse(readFileSync(resolve(DIR, "meta.json"), "utf8")) as PineFork["meta"];
  const gray = (name: string): Gray => {
    const data = new Uint8Array(gunzipSync(readFileSync(resolve(DIR, name))));
    return { width: meta.image.width, height: meta.image.height, data };
  };
  const dsm = i16("truth-dsm.i16.gz"), grd = i16("ground.i16.gz");
  const D = meta.dsm, G = meta.ground;
  const cell = (i: number, j: number) => (i < 0 || j < 0 || i >= D.cols || j >= D.rows ? D.nodata : dsm[j * D.cols + i]);
  cached = {
    meta,
    left: gray("left.gray.gz"),
    right: gray("right.gray.gz"),
    truthTop(x, y) {
      const i = Math.floor((x - D.west) / D.cellM), j = Math.floor((D.north - y) / D.cellM);
      if (i < 0 || j < 0 || i >= D.cols || j >= D.rows) return null;
      let v = cell(i, j);
      if (v === D.nodata) for (let dj = -1; dj <= 1; dj++) for (let di = -1; di <= 1; di++) v = Math.max(v, cell(i + di, j + dj));
      return v === D.nodata ? null : v / 100;
    },
    ground(x, y) {
      const fx = (x - G.west) / G.stepM, fy = (G.north - y) / G.stepM;
      if (fx < 0 || fy < 0 || fx > G.cols - 1 || fy > G.rows - 1) return null;
      const i = Math.min(G.cols - 2, Math.floor(fx)), j = Math.min(G.rows - 2, Math.floor(fy));
      const u = fx - i, v = fy - j, g = (a: number, b: number) => grd[b * G.cols + a] / 100;
      return (g(i, j) * (1 - u) + g(i + 1, j) * u) * (1 - v) + (g(i, j + 1) * (1 - u) + g(i + 1, j + 1) * u) * v;
    },
  };
  return cached;
}

export function quantile(sorted: number[], q: number): number {
  if (!sorted.length) return NaN;
  const k = Math.min(sorted.length - 1, Math.max(0, Math.round(q * (sorted.length - 1))));
  return sorted[k];
}
