import { describe, it, expect } from "vitest";
import { ElevationCache, decodeTerrarium, lonLatToTile, tileToLonLat, terrariumUrl, type TilePixels } from "../src/core/elevation";
import type { LatLon } from "../src/core/types";

const Z = 14;
const W = 256;
// A spot near Georgetown, CA, and its tile.
const HOME = lonLatToTile(38.9, -120.84, Z);
const TX = Math.floor(HOME.x), TY = Math.floor(HOME.y);

/** Synthetic ground: a plane rising 0.5 m per pixel going east, plus 0.25 m per pixel going south. */
const heightAt = (gx: number, gy: number) => 500 + (gx - TX * W) * 0.5 + (gy - TY * W) * 0.25;

function encode(h: number): [number, number, number] {
  const v = h + 32768;
  const r = Math.floor(v / 256);
  const g = Math.floor(v - r * 256);
  const b = Math.round((v - r * 256 - g) * 256);
  return [r, g, b];
}

function makeTile(x: number, y: number): TilePixels {
  const data = new Uint8ClampedArray(W * W * 4);
  for (let j = 0; j < W; j++) for (let i = 0; i < W; i++) {
    const [r, g, b] = encode(heightAt(x * W + i, y * W + j));
    const o = (j * W + i) * 4;
    data[o] = r; data[o + 1] = g; data[o + 2] = b; data[o + 3] = 255;
  }
  return { width: W, height: W, data };
}

/** The spot at global pixel position (px, py), where whole numbers + 0.5 are pixel centres. */
const at = (px: number, py: number): LatLon => tileToLonLat(px / W, py / W, Z);

function fakeFetch(opts: { fail?: Set<string>; throwOn?: Set<string> } = {}) {
  const calls: string[] = [];
  let active = 0, maxActive = 0;
  const fn = async (z: number, x: number, y: number) => {
    const k = `${x}/${y}`;
    calls.push(k);
    active++; maxActive = Math.max(maxActive, active);
    await new Promise((r) => setTimeout(r, 1));
    active--;
    expect(z).toBe(Z);
    if (opts.throwOn?.has(k)) throw new Error("network down");
    if (opts.fail?.has(k)) return null;
    return makeTile(x, y);
  };
  return { fn, calls, maxActive: () => maxActive };
}

describe("terrarium decoding and tile maths", () => {
  it("decodes heights", () => {
    expect(decodeTerrarium(128, 0, 0)).toBe(0);
    expect(decodeTerrarium(128, 100, 128)).toBe(100.5);
    expect(decodeTerrarium(0, 0, 0)).toBe(-32768);
    const [r, g, b] = encode(1234.75);
    expect(decodeTerrarium(r, g, b)).toBeCloseTo(1234.75, 2);
  });

  it("converts between lat/lon and tiles", () => {
    expect(lonLatToTile(0, 0, 1)).toEqual({ x: 1, y: 1 });
    const back = tileToLonLat(HOME.x, HOME.y, Z);
    expect(back.lat).toBeCloseTo(38.9, 9);
    expect(back.lon).toBeCloseTo(-120.84, 9);
    expect(terrariumUrl(14, 2693, 6250)).toBe("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/14/2693/6250.png");
  });
});

describe("ElevationCache", () => {
  it("returns null until the tile is loaded", async () => {
    const f = fakeFetch();
    const c = new ElevationCache(f.fn, Z);
    const p = at(TX * W + 10.5, TY * W + 10.5);
    expect(c.lookup(p)).toBeNull();
    expect(c.has(p)).toBe(false);
    const res = await c.prefetch([p], 0);
    expect(res).toEqual({ loaded: 1, failed: 0 });
    expect(c.has(p)).toBe(true);
    expect(c.lookupFn()(p)).not.toBeNull();
  });

  it("gives exact values at pixel centres and blends between them", async () => {
    const c = new ElevationCache(fakeFetch().fn, Z);
    await c.prefetch([at(TX * W + 128, TY * W + 128)], 0);
    const gx = TX * W + 20, gy = TY * W + 30;
    expect(c.lookup(at(gx + 0.5, gy + 0.5))).toBeCloseTo(heightAt(gx, gy), 2);
    // Halfway between four pixel centres: the plane's value there.
    expect(c.lookup(at(gx + 1, gy + 1))).toBeCloseTo(heightAt(gx + 0.5, gy + 0.5), 2);
    expect(c.lookup(at(gx + 0.75, gy + 0.5))).toBeCloseTo(heightAt(gx + 0.25, gy), 2);
  });

  it("borrows the neighbouring tile at an edge when it is loaded, else uses the edge pixel", async () => {
    const edge = at(TX * W + W - 0.1, TY * W + 100.5); // inside tile TX, just west of tile TX+1
    const lone = new ElevationCache(fakeFetch().fn, Z);
    await lone.prefetch([edge], 0);
    expect(lone.lookup(edge)).toBeCloseTo(heightAt(TX * W + W - 1, TY * W + 100), 2);

    const both = new ElevationCache(fakeFetch().fn, Z);
    await both.prefetch([edge, at(TX * W + W + 5, TY * W + 100.5)], 0);
    expect(both.lookup(edge)).toBeCloseTo(heightAt(TX * W + W - 0.6, TY * W + 100), 2);
  });

  it("refuses areas needing more than 64 tiles without fetching anything", async () => {
    const f = fakeFetch();
    const c = new ElevationCache(f.fn, Z);
    const big = [{ lat: 38.9, lon: -120.84 }, { lat: 38.6, lon: -120.4 }];
    await expect(c.prefetch(big)).rejects.toThrow(/too big to load ground heights/);
    expect(f.calls).toHaveLength(0);
  });

  it("counts failed tiles instead of throwing, keeps six at a time, and retries failures later", async () => {
    const a = `${TX}/${TY}`, b = `${TX + 1}/${TY}`;
    const f = fakeFetch({ fail: new Set([a]), throwOn: new Set([b]) });
    const c = new ElevationCache(f.fn, Z);
    // 4 x 4 tiles
    const pts = [at(TX * W + 1, TY * W + 1), at((TX + 3) * W + 200, (TY + 3) * W + 200)];
    expect(await c.prefetch(pts, 0)).toEqual({ loaded: 14, failed: 2 });
    expect(f.maxActive()).toBeLessThanOrEqual(6);
    expect(c.lookup(at(TX * W + 5, TY * W + 5))).toBeNull();
    // Second call only asks again for the two that failed.
    f.calls.length = 0;
    expect(await c.prefetch(pts, 0)).toEqual({ loaded: 0, failed: 2 });
    expect(f.calls.sort()).toEqual([a, b].sort());
  });

  it("shares tiles between prefetches running at the same time", async () => {
    const f = fakeFetch();
    const c = new ElevationCache(f.fn, Z);
    const pts = [at(TX * W + 1, TY * W + 1), at((TX + 1) * W + 1, TY * W + 1)];
    await Promise.all([c.prefetch(pts, 0), c.prefetch(pts, 0)]);
    expect(f.calls.sort()).toEqual([`${TX}/${TY}`, `${TX + 1}/${TY}`].sort());
  });

  it("treats a malformed tile as a failure", async () => {
    const c = new ElevationCache(async () => ({ width: 256, height: 256, data: new Uint8Array(10) }), Z);
    expect(await c.prefetch([at(TX * W + 1, TY * W + 1)], 0)).toEqual({ loaded: 0, failed: 1 });
  });
});
