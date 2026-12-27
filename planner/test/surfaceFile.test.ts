// Above-obstacles mode through the whole planner: compute (route heights, report, warnings), saving (blocked until the
// obstacle heights are complete) and reading the file back. Synthetic lidar; no network.
import { describe, expect, it } from "vitest";
import { SURFACE_LIMITS_TEXT, SURFACE_ZOOM, SurfaceModel, type HagTile } from "../src/core/surface";
import { lonLatToTile, tileToLonLat } from "../src/core/elevation";
import { destination, distanceM } from "../src/core/geo";
import { computeMission } from "../src/ui/compute";
import {
  SurfaceIncompleteError, HeightsIncompleteError, buildMissionFile, defaultPlan, newItem, normalizePlan, parseMissionFile, serializeMission,
  type SurfaceSaveInfo,
} from "../src/core/missionFile";
import { surfaceIndexMap, surfaceReport, surfaceSettings, surfaceStatusLine, type SurfaceLoaderInfo } from "../src/core/surfaceReport";
import type { ElevationFn, LatLon, Plan, WaypointsItem } from "../src/core/types";

const C: LatLon = { lat: 38.905, lon: -120.838 };
const NOW = 2026;
const elev: ElevationFn = () => 100;

function lidar(fn: (p: LatLon) => number, o: { year?: number; skip?: (p: LatLon) => boolean } = {}): SurfaceModel {
  const m = new SurfaceModel();
  m.addSource({ id: "lidar:A", kind: "lidar", label: "USGS 3DEP lidar, TEST_A", year: o.year ?? 2018 });
  const nw = lonLatToTile(destination(C, 0, 400).lat, destination(C, 270, 400).lon, SURFACE_ZOOM);
  const se = lonLatToTile(destination(C, 180, 400).lat, destination(C, 90, 400).lon, SURFACE_ZOOM);
  const W = 64;
  for (let x = Math.floor(nw.x); x <= Math.floor(se.x); x++) for (let y = Math.floor(nw.y); y <= Math.floor(se.y); y++) {
    m.markTried(x, y);
    const values = new Float32Array(W * W);
    for (let j = 0; j < W; j++) for (let i = 0; i < W; i++) {
      const p = tileToLonLat(x + (i + 0.5) / W, y + (j + 0.5) / W, SURFACE_ZOOM);
      values[j * W + i] = o.skip?.(p) ? NaN : fn(p);
    }
    const t: HagTile = { z: SURFACE_ZOOM, x, y, width: W, height: W, values, sourceId: "lidar:A" };
    m.addTile(t);
  }
  return m;
}

function plan(): Plan {
  const p = defaultPlan();
  p.takeoff = { ...C };
  p.settings.safeStartM = null;
  p.settings.heightMode = "obstacles";
  p.settings.terrainFollow = false; // the mode runs the ground part with terrain follow on regardless
  const it = newItem("waypoints", C, p.drone) as WaypointsItem;
  it.aglM = 40;
  it.points = [destination(C, 90, 30), destination(C, 90, 130)].map((q) => ({ lat: q.lat, lon: q.lon, actions: [{ type: "photo" }] }));
  p.items.push(it);
  return p;
}

const info = (model: SurfaceModel, status: SurfaceLoaderInfo["status"] = "ready"): SurfaceLoaderInfo => ({ model, status, isFresh: () => true, nowYear: NOW });
const saveInfo = (c: ReturnType<typeof computeMission>): SurfaceSaveInfo => ({ blocked: !!c.surfaceReport?.blocked, lines: c.surfaceReport?.blockLines ?? [], sources: c.surface?.sources ?? [] });

describe("computeMission in above-obstacles mode", () => {
  it("flies clearance above the trees, not the shape height, and reports the source and its age", () => {
    const tree = destination(C, 90, 80);
    const m = lidar((p) => (distanceM(p, tree) < 6 ? 25 : 0));
    const c = computeMission(plan(), elev, [], [], [], undefined, info(m));
    expect(c.surface).toBeTruthy();
    expect(c.surface?.complete).toBe(true);
    expect(c.surfaceReport?.state).toBe("ready");
    expect(c.surfaceReport?.blocked).toBe(false);
    expect(c.surfaceReport?.text).toBe("Obstacle heights: USGS 3DEP lidar 2018 (8 years old) for 100%");
    // The tree (25 m + 8 years x 0.5 m growth = 29 m) plus 10 m clearance somewhere along the leg.
    const top = Math.max(...c.route.map((w) => w.altM));
    expect(top).toBeCloseTo(39, 0);
    expect(c.route.every((w) => w.heightRef === "surface")).toBe(true);
    // Shape height (40 m) isn't used: open ground spots fly at the clearance (10 m).
    expect(c.route[0].altM).toBeCloseTo(10, 0);
    expect(c.warnings.some((w) => w.text === SURFACE_LIMITS_TEXT && w.level === "caution")).toBe(true);
    expect(c.warnings.some((w) => /from 2018 \(8 years old\)/.test(w.text))).toBe(true);
  });

  it("calls missing lidar unknown (never clear), lists the stretch and blocks saving", () => {
    const gap = destination(C, 90, 80);
    const m = lidar(() => 0, { skip: (p) => distanceM(p, gap) < 15 });
    const c = computeMission(plan(), elev, [], [], [], undefined, info(m));
    expect(c.surface?.complete).toBe(false);
    expect(c.surfaceReport?.state).toBe("incomplete");
    expect(c.surfaceReport?.blocked).toBe(true);
    expect(c.surfaceReport?.text).toMatch(/% unknown$/);
    expect(c.surfaceReport?.blockLines.some((l) => /^Leg from spot 1 to spot \d+: no lidar under \d+ of \d+ m \(near 38\.9/.test(l))).toBe(true);
    expect(c.warnings.some((w) => w.level === "caution" && /unknown, not clear/.test(w.text))).toBe(true);
    let err: unknown = null;
    try { buildMissionFile(plan(), c.route, c.est, "t", "2026-12-27T00:00:00Z", c.takeoffGroundM, undefined, saveInfo(c)); } catch (e) { err = e; }
    expect(err instanceof SurfaceIncompleteError).toBe(true);
    expect(err instanceof HeightsIncompleteError).toBe(true);
    expect((err as SurfaceIncompleteError).lines.some((l) => /no lidar under/.test(l))).toBe(true);
  });

  it("an assumed height fills the gap, is marked as assumed, and lets the file save", () => {
    const gap = destination(C, 90, 80);
    const m = lidar(() => 0, { skip: (p) => distanceM(p, gap) < 15 });
    const p = plan();
    p.settings.surfaceAssumeUnknownM = 20;
    const c = computeMission(p, elev, [], [], [], undefined, info(m));
    expect(c.surface?.complete).toBe(true);
    expect(c.surfaceReport?.state).toBe("ready");
    expect(c.surface?.sources.some((s) => s.kind === "assumed")).toBe(true);
    expect(c.warnings.some((w) => /obstacles 66 ft \(20 m\) tall are assumed/.test(w.text))).toBe(true);
    expect(Math.max(...c.route.map((w) => w.altM))).toBeCloseTo(30, 0);
  });

  it("waits while lidar loads, is out of date when stale, and unavailable offline", () => {
    const m = lidar(() => 0);
    const load = computeMission(plan(), elev, [], [], [], undefined, info(m, "loading"));
    expect(load.surfaceReport?.state).toBe("loading");
    expect(load.surfaceReport?.blockLines).toEqual(["Lidar obstacle heights are still loading."]);
    const stale = computeMission(plan(), elev, [], [], [], undefined, { ...info(m), isFresh: () => false });
    expect(stale.surfaceReport?.state).toBe("stale");
    const off = computeMission(plan(), elev, [], [], [], undefined, { ...info(new SurfaceModel(), "offline"), message: "the lidar server couldn't be reached (offline?)." });
    expect(off.surfaceReport?.state).toBe("unavailable");
    expect(off.surfaceReport?.blockLines[0]).toMatch(/couldn't be loaded \(the lidar server couldn't be reached \(offline\?\)\)/);
    const none = computeMission(plan(), elev, [], [], [], undefined, undefined);
    expect(none.surfaceReport?.blocked).toBe(true);
  });

  it("needs the ground heights like terrain follow", () => {
    const m = lidar(() => 0);
    const c = computeMission(plan(), () => null, [], [], [], undefined, info(m));
    expect(c.heights.terrainFollow).toBe(true);
    expect(c.heights.blocked).toBe(true);
    expect(c.surfaceReport?.blocked).toBe(true);
    let err: unknown = null;
    try { buildMissionFile(plan(), c.route, c.est, "t", "x", c.takeoffGroundM, undefined, saveInfo(c)); } catch (e) { err = e; }
    expect(err instanceof SurfaceIncompleteError).toBe(true);
    expect((err as SurfaceIncompleteError).lines[0]).toMatch(/No ground height at the takeoff point/);
  });

  it("ground mode is untouched", () => {
    const p = plan();
    p.settings.heightMode = "ground";
    p.settings.terrainFollow = true;
    const c = computeMission(p, elev, [], [], [], undefined, info(lidar(() => 30)));
    expect(c.surface).toBeNull();
    expect(c.surfaceReport).toBeNull();
    expect(c.route[0].altM).toBe(40);
    expect(c.warnings.some((w) => w.text === SURFACE_LIMITS_TEXT)).toBe(false);
  });
});

describe("saving and reading an above-obstacles file", () => {
  it("writes the mode, settings, sources and per-spot surface, and reads them back", () => {
    const tree = destination(C, 90, 80);
    const m = lidar((p) => (distanceM(p, tree) < 6 ? 25 : 0));
    const p = plan();
    p.settings.surfaceClearanceM = 12;
    p.settings.surfaceGrowthMPerYear = 0.3;
    const c = computeMission(p, elev, [], [], [], undefined, info(m));
    const f = buildMissionFile(p, c.route, c.est, "0.4.0", "2026-12-27T00:00:00Z", c.takeoffGroundM, undefined, saveInfo(c));
    expect(f.settings.terrainFollow).toBe(true);
    expect(f.settings.heightMode).toBe("obstacles");
    expect(f.settings.surfaceClearanceM).toBe(12);
    expect(f.settings.surfaceBufferM).toBe(10);
    expect(f.settings.surfaceGrowthMPerYear).toBe(0.3);
    expect(f.settings.surfaceAssumeUnknownM).toBeNull();
    expect(f.settings.surfaceSources?.[0].id).toBe("lidar:A");
    expect(f.settings.surfaceSources?.[0].year).toBe(2018);
    expect(f.settings.surfaceSources?.[0].share).toBe(1);
    expect(f.route.every((w) => typeof w.surfaceM === "number" && w.surfaceSource === "lidar:A")).toBe(true);
    const back = parseMissionFile(serializeMission(f));
    expect(back.plan.settings.heightMode).toBe("obstacles");
    expect(back.plan.settings.surfaceClearanceM).toBe(12);
    expect(back.plan.settings.surfaceGrowthMPerYear).toBe(0.3);
    expect(back.plan.settings.surfaceAssumeUnknownM).toBeNull();
    expect(back.plan.settings.surfaceSources?.[0].label).toBe("USGS 3DEP lidar, TEST_A");
    expect(back.route[2].surfaceSource).toBe("lidar:A");
    expect(back.route[0].surfaceM).toBe(f.route[0].surfaceM);
    expect(back.plan.extras).toBeUndefined(); // the new fields are known, not kept as unknown extras
  });

  it("fills defaults for a file that only says heightMode obstacles, and keeps older files unchanged", () => {
    const p = normalizePlan({ items: [], settings: { heightMode: "obstacles" } })!.plan;
    const v = surfaceSettings(p.settings);
    expect(p.settings.surfaceClearanceM).toBe(10);
    expect(p.settings.surfaceBufferM).toBe(10);
    expect(p.settings.surfaceGrowthMPerYear).toBe(0.5);
    expect(p.settings.surfaceAssumeUnknownM).toBeNull();
    expect(v.clearanceM).toBe(10);
    const old = normalizePlan({ items: [], settings: { terrainFollow: true } })!.plan;
    expect(old.settings.heightMode).toBeUndefined();
    expect(old.settings.surfaceClearanceM).toBeUndefined();
    // Out-of-range values fall back to the defaults.
    const bad = normalizePlan({ items: [], settings: { heightMode: "obstacles", surfaceClearanceM: -5, surfaceBufferM: 1e6, surfaceAssumeUnknownM: "x" } })!.plan;
    expect(bad.settings.surfaceClearanceM).toBe(10);
    expect(bad.settings.surfaceBufferM).toBe(10);
    expect(bad.settings.surfaceAssumeUnknownM).toBeNull();
  });

  it("a ground-mode file writes no surface fields unless the pilot set some", () => {
    const p = plan();
    p.settings.heightMode = undefined;
    p.settings.terrainFollow = true;
    const c = computeMission(p, elev, [], [], [], undefined);
    const f = buildMissionFile(p, c.route, c.est, "t", "x", c.takeoffGroundM);
    expect("heightMode" in f.settings).toBe(false);
    expect("surfaceSources" in f.settings).toBe(false);
    expect("surfaceM" in f.route[0]).toBe(false);
  });

  it("refuses an above-obstacles save with no surface information at all", () => {
    const m = lidar(() => 0);
    const c = computeMission(plan(), elev, [], [], [], undefined, info(m));
    expect(() => buildMissionFile(plan(), c.route, c.est, "t", "x", c.takeoffGroundM)).toThrow(/haven't been worked out/);
  });
});

describe("report pieces", () => {
  it("maps surface-step indexes to the route with added spots", () => {
    const route = [0, 1, 2, 3].map((i) => ({ index: i, added: i === 1 ? "obstacle" as const : undefined })) as unknown as Parameters<typeof surfaceIndexMap>[0];
    expect(surfaceIndexMap(route).join(",")).toBe("0,2,3");
  });

  it("writes the status line with shares, several sources and the unknown part", () => {
    const r = {
      sources: [
        { id: "a", kind: "lidar" as const, label: "x", year: 2018, share: 0.8 },
        { id: "b", kind: "lidar" as const, label: "y", year: 2026, share: 0.17 },
        { id: "assumed", kind: "assumed" as const, label: "z", year: null, share: 0.02 },
      ],
      samples: 1000, unknown: 33, assumed: 20, takeoffKnown: true,
    } as unknown as Parameters<typeof surfaceStatusLine>[0];
    expect(surfaceStatusLine(r, 2026, 6)).toBe("Obstacle heights: USGS 3DEP lidar 2018 (8 years old) for 80% · USGS 3DEP lidar 2026 (this year) for 17% · 1 more source · 1% unknown");
  });

  it("is 'none' with no takeoff or route and never blocks then", () => {
    const r = surfaceReport(false, [], null, undefined, true, "none", defaultPlan().settings);
    expect(r.state).toBe("none");
    expect(r.blocked).toBe(false);
  });
});
