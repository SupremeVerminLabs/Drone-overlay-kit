import { describe, expect, it } from "vitest";
import { cameraCheckRaises, type CameraCheckResult } from "../src/core/cameraCheck";
import { SURFACE_ZOOM, SurfaceModel, surfaceAround, type HagTile } from "../src/core/surface";
import { lonLatToTile, tileToLonLat } from "../src/core/elevation";
import { fromLocal, toLocal } from "../src/core/geo";
import type { PhotoPose } from "../src/core/photoPose";
import type { ElevationFn, LatLon } from "../src/core/types";
import { loadPineFork } from "./pinefork";

// The synthetic Pine Fork pair placed at a made-up spot: local metres (x east, y north) around O, heights as metres above
// sea level. Takeoff 30 m south of the left photo.
const O: LatLon = { lat: 38.9, lon: -120.8 };
const NOW = 2026;
const pf = loadPineFork();
const ground: ElevationFn = (q) => pf.ground(toLocal(O, q).x, toLocal(O, q).y);
const takeoff = fromLocal(O, { x: -5, y: -40 });
const tg = ground(takeoff)!;

function pose(c: [number, number, number], altBias = 0, over: Partial<PhotoPose> = {}): PhotoPose {
  return {
    ...fromLocal(O, { x: c[0], y: c[1] }), relAltM: c[2] - tg + altBias, absAltM: null, gimbalYawDeg: 0, gimbalPitchDeg: -90,
    flightYawDeg: 0, takenAt: "2026-12-27T10:00:00", widthPx: pf.meta.image.width, heightPx: pf.meta.image.height,
    fxPx: pf.meta.image.fx, model: "synthetic", ...over,
  };
}

/** Lidar tiles over the stereo footprint; height above ground per ~1 m pixel from fn (local x, y). */
function lidar(fn: (x: number, y: number) => number): SurfaceModel {
  const m = new SurfaceModel();
  m.addSource({ id: "lidar:T", kind: "lidar", label: "test lidar", year: NOW });
  const nw = lonLatToTile(fromLocal(O, { x: -100, y: 60 }).lat, fromLocal(O, { x: -100, y: 60 }).lon, SURFACE_ZOOM);
  const se = lonLatToTile(fromLocal(O, { x: 100, y: -80 }).lat, fromLocal(O, { x: 100, y: -80 }).lon, SURFACE_ZOOM);
  const W = 256;
  for (let x = Math.floor(nw.x); x <= Math.floor(se.x); x++) for (let y = Math.floor(nw.y); y <= Math.floor(se.y); y++) {
    m.markTried(x, y);
    const values = new Float32Array(W * W);
    for (let j = 0; j < W; j++) for (let i = 0; i < W; i++) {
      const q = toLocal(O, tileToLonLat(x + (i + 0.5) / W, y + (j + 0.5) / W, SURFACE_ZOOM));
      values[j * W + i] = fn(q.x, q.y);
    }
    const t: HagTile = { z: SURFACE_ZOOM, x, y, width: W, height: W, values, sourceId: "lidar:T" };
    m.addTile(t);
  }
  return m;
}

/** Truth height above ground: highest visible surface within r metres, minus the ground. */
function truthHag(x: number, y: number, r = 1): number {
  let top = -Infinity;
  for (let dy = -r; dy <= r; dy += 0.5) for (let dx = -r; dx <= r; dx += 0.5) top = Math.max(top, pf.truthTop(x + dx, y + dy) ?? -Infinity);
  return top - (pf.ground(x, y) ?? 0);
}

const photos = (altBias = 0) => [
  { name: "left.jpg", pose: pose(pf.meta.left_center_m, altBias), gray: pf.left },
  { name: "right.jpg", pose: pose(pf.meta.right_center_m, altBias, { takenAt: "2026-12-27T10:00:04" }), gray: pf.right },
];

let bareRun: CameraCheckResult | null = null;
const bare = () => (bareRun ??= cameraCheckRaises(photos(), lidar(() => 0), ground, takeoff, { nowYear: NOW }));

describe("cameraCheckRaises on the Pine Fork pair", () => {
  it("raises the surface over the tall trees and not over open ground when the lidar says bare ground", () => {
    const r = bare();
    const xy = r.raises.map((q) => toLocal(O, q));
    const hags = xy.map((q) => truthHag(q.x, q.y, 2));
    const overTrees = hags.filter((h) => h > 2).length;
    console.log(`  bare lidar: ${r.raises.length} raises from ${r.points} points, ${overTrees} over things taller than 2 m, offset ${r.offsetM} m`);
    expect(r.pairsUsed).toBe(1);
    expect(r.offsetM).not.toBeNull();
    expect(Math.abs(r.offsetM!)).toBeLessThan(0.5);
    expect(r.raises.length).toBeGreaterThan(50);
    expect(hags.filter((h) => h > 10).length).toBeGreaterThan(30);
    expect(overTrees / r.raises.length).toBeGreaterThan(0.95);
    // Open ground: nothing taller than 0.5 m within 6 m. No raise there.
    const open = xy.filter((q) => truthHag(q.x, q.y, 6) < 0.5);
    expect(open).toHaveLength(0);
    // Raise tops are near the true tops (80th percentile of each cell, so a little under the highest point).
    const topErr = r.raises.map((q, i) => q.topM - (truthHag(xy[i].x, xy[i].y, 1) + (pf.ground(xy[i].x, xy[i].y) ?? 0))).sort((a, b) => a - b);
    expect(Math.abs(topErr[Math.floor(topErr.length / 2)])).toBeLessThan(1.5);
    expect(r.source.kind).toBe("camera");
    expect(r.source.id).toBe("camera:2026-12-27T10:00:00");
    expect(r.source.label).toBe("Camera check, 2 photos");
    expect(r.source.year).toBe(2026);
    expect(r.raises.every((q) => q.sourceId === r.source.id && q.radiusM === 2)).toBe(true);
  }, 60_000);

  it("only raises: a model with the raises never reports a lower surface than the lidar alone", () => {
    const m = lidar(() => 0);
    const before = xyGrid().map((q) => surfaceAround(m, ground, q, 3, { nowYear: NOW }).topM!);
    m.addRaises(bare().raises);
    const after = xyGrid().map((q) => surfaceAround(m, ground, q, 3, { nowYear: NOW }).topM!);
    expect(after.every((v, i) => v >= before[i])).toBe(true);
    expect(after.some((v, i) => v > before[i] + 5)).toBe(true);
  }, 60_000);

  it("finds few or no raises when the lidar already has the trees", () => {
    const r = cameraCheckRaises(photos(), lidar((x, y) => Math.max(0, truthHag(x, y, 1))), ground, takeoff, { nowYear: NOW });
    console.log(`  lidar with trees: ${r.raises.length} raises, offset ${r.offsetM} m`);
    expect(r.raises.length).toBeLessThan(Math.max(5, bare().raises.length * 0.05));
  }, 60_000);

  it("fits out a barometer error in the drone's height", () => {
    const r = cameraCheckRaises(photos(3), lidar(() => 0), ground, takeoff, { nowYear: NOW });
    expect(r.offsetM!).toBeGreaterThan(2.5);
    expect(r.offsetM!).toBeLessThan(3.5);
    expect(Math.abs(r.raises.length - bare().raises.length)).toBeLessThan(bare().raises.length * 0.15);
  }, 60_000);

  it("says when heights couldn't be cross-checked, and explains rejected photos", () => {
    const empty = new SurfaceModel();
    const tilted = { name: "tilted.jpg", pose: pose(pf.meta.left_center_m, 0, { gimbalPitchDeg: -45 }), gray: pf.left };
    const far = { name: "far.jpg", pose: pose([300, 300, 155], 0, { takenAt: "2026-12-27T10:01:00" }), gray: pf.left };
    const r = cameraCheckRaises([...photos(), tilted, far], empty, ground, takeoff, { nowYear: NOW });
    expect(r.offsetM).toBeNull();
    expect(r.notes.join(" ")).toMatch(/cross-checked/);
    expect(r.rejected.find((x) => x.name === "tilted.jpg")!.why).toMatch(/straight down/);
    expect(r.rejected.find((x) => x.name === "far.jpg")!.why).toMatch(/No neighbour photo/);
    // No lidar anywhere: raises are compared with the bare ground and flagged as over places without lidar.
    expect(r.notes.join(" ")).toMatch(/no lidar/);
  });

  it("waits for the takeoff ground and adds nothing without it", () => {
    const r = cameraCheckRaises(photos(), lidar(() => 0), () => null, takeoff, { nowYear: NOW });
    expect(r.raises).toHaveLength(0);
    expect(r.notes[0]).toMatch(/takeoff/);
  }, 60_000);
});

function xyGrid(): LatLon[] {
  const out: LatLon[] = [];
  for (let y = -50; y <= 30; y += 5) for (let x = -70; x <= 60; x += 5) out.push(fromLocal(O, { x, y }));
  return out;
}
