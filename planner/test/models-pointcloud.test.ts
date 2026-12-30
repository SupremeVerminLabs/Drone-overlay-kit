import { describe, expect, it } from "vitest";
import { buildLas, buildPly, type LasPoint } from "./modelsFixtures";
import { coverageGrid, readLas, readLasHeader, readPly, thinCloud, verticalScale, zNear, CloudError } from "../src/core/models/pointCloud";
import { writePointsGlb, readGlb } from "../src/core/models/glb";
import { readReviewPackage, writeReviewPackage, REVIEW_MAX_POINTS } from "../src/core/models/reviewPackage";
import { alignment, groundInFrame, groundPoints, groundSupport, type GroundSource, type ModelFrame } from "../src/core/models/ground";
import { GroundModel } from "../src/core/geotiff";
import { WGS84 } from "../src/core/utm";
import { productKind, provenanceJson } from "../src/core/models/provenance";
import { pickPointCloud, parseProject, newProject, nextRevision } from "../src/core/models/project";
import { writeGrayPng } from "../src/core/models/png";
import { crc32 } from "../src/core/models/zip";

const E0 = 680000, N0 = 4310000;

/** A 20 x 20 m patch of points every 0.5 m at height 800 + x/10, with a 4 x 4 m hole in the middle. */
function patch(): LasPoint[] {
  const pts: LasPoint[] = [];
  for (let x = 0; x < 20; x += 0.5) for (let y = 0; y < 20; y += 0.5) {
    if (x >= 8 && x < 12 && y >= 8 && y < 12) continue;
    pts.push({ x: E0 + x, y: N0 + y, z: 800 + x / 10, cls: x < 4 ? 2 : 1, r: 50000, g: 25600, b: 0 });
  }
  return pts;
}

describe("LAS and PLY reading", () => {
  it("reads LAS points, colours, classes and the UTM reference from the GeoKey directory", () => {
    const las = buildLas(patch(), { epsg: 32610, vertical: 5703, offset: [E0, N0, 0] });
    const h = readLasHeader(las);
    expect(h.crs).toMatchObject({ kind: "utm", zone: 10, south: false, epsg: 32610, vertical: "navd88" });
    const c = readLas(las);
    expect(c.count).toBe(patch().length);
    expect(c.origin).toEqual([E0 + 10, N0 + 10, 800]);
    expect(c.rgb![0]).toBe(195); // 50000 >> 8
    expect(c.cls!.filter((v) => v === 2).length).toBe(8 * 40);
    expect(c.bounds.minX).toBeCloseTo(E0, 2);
  });

  it("turns heights in US survey feet into metres (NAVD88 height (ftUS))", () => {
    const las = buildLas(patch(), { epsg: 26910, vertical: 6360, offset: [E0, N0, 0] });
    const h = readLasHeader(las);
    expect(h.crs).toMatchObject({ kind: "utm", zone: 10, vertical: "navd88" });
    const c = readLas(las);
    expect(c.bounds.minZ).toBeCloseTo(800 * 1200 / 3937, 2);
    expect(c.bounds.maxZ).toBeCloseTo((800 + 19.5 / 10) * 1200 / 3937, 2);
    expect(verticalScale([1, 1, 0, 2, 3072, 0, 1, 26910, 4099, 0, 1, 9002], null)).toBeCloseTo(0.3048, 6);
    expect(verticalScale(null, 'PROJCS["NAD83 / UTM zone 10N"],VERT_CS["NAVD88 height (ftUS)",UNIT["US survey foot",0.3048006]]')).toBeCloseTo(1200 / 3937, 9);
    expect(verticalScale(null, 'PROJCS["NAD83 / UTM zone 10N"],VERT_CS["NAVD88 height",UNIT["metre",1]]')).toBe(1);
    expect(verticalScale([1, 1, 0, 2, 3072, 0, 1, 26910, 4096, 0, 1, 5703], null)).toBe(1);
  });

  it("drops withheld and noise points and keeps a cap by striding", () => {
    const pts: LasPoint[] = [{ x: 0, y: 0, z: 0 }, { x: 1, y: 0, z: 0, withheld: true }, { x: 2, y: 0, z: 0, cls: 7 }, { x: 3, y: 0, z: 0 }];
    expect(readLas(buildLas(pts)).count).toBe(2);
    expect(readLas(buildLas(patch()), 100).count).toBeLessThanOrEqual(100);
  });

  it("refuses files that aren't LAS and cut-short files", () => {
    expect(() => readLas(new Uint8Array(300))).toThrow(CloudError);
    const las = buildLas(patch());
    expect(() => readLas(las.subarray(0, las.length - 10))).toThrow(/cut short/);
  });

  it("reads binary and ASCII PLY with colours and view counts", () => {
    const pts = [{ x: 1, y: 2, z: 3, r: 10, g: 20, b: 30, views: 2 }, { x: 4, y: 5, z: 6, r: 40, g: 50, b: 60, views: 1 }];
    const bin = readPly(buildPly(pts));
    expect(bin.count).toBe(2);
    expect(bin.views).toEqual(new Uint8Array([2, 1]));
    expect([...bin.rgb!]).toEqual([10, 20, 30, 40, 50, 60]);
    expect(bin.xyz[0] + bin.origin[0]).toBeCloseTo(1, 5);
    const asc = readPly(buildPly(pts.map(({ views: _v, ...p }) => p), true));
    expect(asc.count).toBe(2);
    expect(asc.views).toBeNull();
    expect(asc.xyz[5] + asc.origin[2]).toBeCloseTo(6, 5);
  });
});

describe("thinning and coverage", () => {
  it("thins to the cap without filling the hole", () => {
    const c = readLas(buildLas(patch(), { epsg: 32610, offset: [E0, N0, 0] }));
    const t = thinCloud(c, 300);
    expect(t.count).toBeLessThanOrEqual(300);
    expect(t.count).toBeGreaterThan(100);
    for (let i = 0; i < t.count; i++) {
      const x = t.xyz[i * 3] + t.origin[0] - E0, y = t.xyz[i * 3 + 1] + t.origin[1] - N0;
      expect(x >= 8 && x < 12 && y >= 8 && y < 12).toBe(false);
    }
    expect(thinCloud(c, 1e9)).toBe(c);
  });

  it("marks the hole unsupported and finds heights near a spot", () => {
    const c = readLas(buildLas(patch(), { epsg: 32610, offset: [E0, N0, 0] }));
    const cov = coverageGrid(c, 1);
    const at = (x: number, y: number) => cov.supported[Math.floor(y - (c.bounds.minY - N0)) * cov.cols + Math.floor(x - (c.bounds.minX - E0))];
    expect(at(10, 10)).toBe(0);
    expect(at(2, 2)).toBe(1);
    expect(cov.share).toBeGreaterThan(0.9);
    expect(zNear(c, E0 + 15, N0 + 15, 0.8)).toBeCloseTo(801.5, 1);
    expect(zNear(c, E0 + 10, N0 + 10, 0.8)).toBeNull();
  });
});

describe("GLB writer", () => {
  it("writes a valid glTF 2.0 binary of points, recentred, with no names or map data", () => {
    const c = readLas(buildLas(patch(), { epsg: 32610, offset: [E0, N0, 0] }));
    const glb = writePointsGlb(c);
    const { json, bin } = readGlb(glb);
    const j = json as { asset: { version: string }; meshes: Array<{ primitives: Array<{ mode: number; attributes: Record<string, number> }> }>; accessors: Array<{ count: number; min?: number[]; max?: number[]; componentType: number; type: string; normalized?: boolean }>; bufferViews: Array<{ byteLength: number; byteOffset: number }>; buffers: Array<{ byteLength: number }> };
    expect(j.asset.version).toBe("2.0");
    expect(j.meshes[0].primitives[0].mode).toBe(0);
    expect(j.accessors[0]).toMatchObject({ count: c.count, componentType: 5126, type: "VEC3" });
    expect(j.accessors[1]).toMatchObject({ count: c.count, componentType: 5121, type: "VEC4", normalized: true });
    expect(j.buffers[0].byteLength).toBe(bin.length);
    expect(j.bufferViews[1].byteOffset + j.bufferViews[1].byteLength).toBe(bin.length);
    // Recentred: x and z centred on 0, y (up) starts at 0.
    expect(Math.abs(j.accessors[0].min![0] + j.accessors[0].max![0])).toBeLessThan(0.01);
    expect(j.accessors[0].min![1]).toBeCloseTo(0, 5);
    const text = new TextDecoder().decode(glb.subarray(20, 20 + new DataView(glb.buffer).getUint32(12, true)));
    expect(text).not.toMatch(/name|extras|EPSG|680\d{3}/);
  });
});

function utmGround(): GroundModel {
  // 30 x 30 m terrain grid, 1 m pixels, height 798, UTM 10N, with one no-data column at x = 15.
  const w = 30, h = 30, data = new Float32Array(w * h).fill(798);
  for (let r = 0; r < h; r++) data[r * w + 15] = NaN;
  return new GroundModel("ground.tif", { width: w, height: h, data, crs: { kind: "utm", epsg: 32610, zone: 10, south: false, ellipsoid: WGS84, label: "UTM 10N" }, originX: E0 - 5 + 0.5, originY: N0 + 25 - 0.5, dx: 1, dy: -1 });
}

describe("ground under the model", () => {
  const c = readLas(buildLas(patch(), { epsg: 32610, vertical: 5703, offset: [E0, N0, 0] }));
  const local = { minX: c.bounds.minX - c.origin[0], minY: c.bounds.minY - c.origin[1], minZ: 0, maxX: c.bounds.maxX - c.origin[0], maxY: c.bounds.maxY - c.origin[1], maxZ: 3 };
  const frame: ModelFrame = { scale: "approximate", crs: c.crs, origin: c.origin, vertical: "unknown" };

  it("resamples a terrain grid into the model frame, keeping the no-data column empty", () => {
    const src: GroundSource = { kind: "grid", name: "ground.tif", model: utmGround(), vertical: "navd88", date: null };
    const g = groundInFrame(src, frame, local, 1);
    if ("error" in g) throw new Error(g.error);
    expect(g.heights[0]).toBeCloseTo(-2, 4);
    const nanCols = new Set<number>();
    for (let k = 0; k < g.heights.length; k++) if (Number.isNaN(g.heights[k])) nanCols.add(k % g.cols);
    expect(nanCols.size).toBeGreaterThan(0);
    expect(groundPoints(g).count).toBeLessThan(g.cols * g.rows);
  });

  it("uses only ground-classified lidar returns, and refuses unclassified files", () => {
    const g = groundInFrame({ kind: "points", name: "l.las", cloud: c, groundCount: 320, vertical: "navd88", date: null }, frame, local, 1);
    if ("error" in g) throw new Error(g.error);
    let have = 0;
    for (let k = 0; k < g.heights.length; k++) if (!Number.isNaN(g.heights[k])) { have++; expect(g.support[k]).toBe(1); expect(k % g.cols).toBeLessThan(4); }
    expect(have).toBeGreaterThan(0);
    const raw = groundInFrame({ kind: "points", name: "raw.las", cloud: c, groundCount: 0, vertical: "navd88", date: null }, frame, local, 1);
    expect("error" in raw && raw.error).toMatch(/no ground-classified points/);
  });

  it("blocks overlays until the pilot confirms, and keeps heights apart without a shared reference", () => {
    const src: GroundSource = { kind: "grid", name: "ground.tif", model: utmGround(), vertical: "navd88", date: null };
    const grid = groundInFrame(src, frame, local, 1);
    if ("error" in grid) throw new Error(grid.error);
    const stats = groundSupport(grid, coverageGrid(c, 1));
    expect(stats.noGround).toBeGreaterThan(0);
    expect(stats.unknown).toBeGreaterThan(0);
    const before = alignment(frame, { source: src, grid, stats }, false);
    expect(before).toMatchObject({ horizontal: "check", swipe: false, linked3d: false });
    const after = alignment(frame, { source: src, grid, stats }, true);
    expect(after).toMatchObject({ horizontal: "confirmed", vertical: "locked", swipe: true, linked3d: false });
    expect(after.reasons.join(" ")).toMatch(/photo GPS heights/);
    const tied = alignment({ ...frame, scale: "surveyed", vertical: "navd88" }, { source: src, grid, stats }, true);
    expect(tied.linked3d).toBe(true);
    const localFrame = alignment({ ...frame, scale: "local" }, { source: src, grid: groundInFrame(src, { ...frame, scale: "local" }, local, 1), stats: null }, true);
    expect(localFrame.horizontal).toBe("blocked");
    expect(alignment(frame, null, true).horizontal).toBe("none");
  });

  it("writes a phone review copy that reads back, thinned to the cap", async () => {
    const src: GroundSource = { kind: "grid", name: "ground.tif", model: utmGround(), vertical: "navd88", date: "2021-05-01" };
    const grid = groundInFrame(src, frame, local, 1);
    if ("error" in grid) throw new Error(grid.error);
    const out = await writeReviewPackage({ name: "Pine Fork", createdBy: "DroneSurvey Planner 0.6.0", createdAt: "2026-12-27T00:00:00Z", scale: "approximate", frame, points: c, pointsSource: "photogrammetry", pointsDate: "2026-12-27", coverage: coverageGrid(c, 1), ground: { grid, name: "Ground", source: "terrain grid", date: "2021-05-01", aligned: false }, includeLocation: true, maxPoints: 500 });
    expect(out.points).toBeLessThanOrEqual(500);
    const back = await readReviewPackage(out.bytes);
    expect(back.json).toMatchObject({ format: "dronesurvey-review", version: 1, scale: "approximate", crs: "EPSG:32610", findings: [] });
    expect(back.json.origin!.lat).toBeGreaterThan(38);
    expect(back.json.layers.map((l) => l.kind)).toEqual(["points", "coverage", "ground"]);
    expect(back.json.layers[2].aligned).toBe(false);
    expect(back.points).toBe(out.points);
    expect(back.ground).toEqual({ cols: grid.cols, rows: grid.rows });
    const noLoc = await writeReviewPackage({ name: "x", createdBy: "p", createdAt: "t", scale: "approximate", frame, points: c, pointsSource: "p", pointsDate: null, coverage: null, ground: null, includeLocation: false });
    const nb = await readReviewPackage(noLoc.bytes);
    expect(nb.json.origin).toBeNull();
    expect(nb.json.crs).toBeNull();
    expect(REVIEW_MAX_POINTS).toBe(2_000_000);
  });
});

describe("project, provenance and PNG", () => {
  it("picks the georeferenced point cloud and numbers revisions", () => {
    expect(pickPointCloud(["odm_report/report.pdf", "odm_filterpoints/point_cloud.ply", "odm_georeferencing/odm_georeferenced_model.laz"])).toBe("odm_georeferencing/odm_georeferenced_model.laz");
    const p = newProject("Pine Fork");
    expect(nextRevision(p)).toBe(1);
    p.revisions.push({ n: 2, createdAt: "", uuid: "u", files: [], pointCloud: null, points: 0 });
    expect(nextRevision(parseProject(JSON.stringify(p)))).toBe(3);
    expect(() => parseProject(JSON.stringify({ ...p, version: 2 }))).toThrow(/newer planner/);
  });

  it("records where each product came from", () => {
    expect(productKind("odm_dem/dtm.tif")?.kind).toMatch(/not bare earth/);
    const j = JSON.parse(provenanceJson({ project: "p", revision: 1, createdAt: "t", scale: "approximate", products: [], sources: [], checkpoints: { status: "unknown", note: "none kept out" }, alignment: "not aligned", operations: [] }));
    expect(j.schema).toBe("dronesurvey-provenance");
    expect(j.checkpoints.status).toBe("unknown");
    expect(j.credits[0]).toMatch(/OpenDroneMap/);
  });

  it("writes a well-formed grey PNG", () => {
    const png = writeGrayPng(new Uint8Array([0, 255, 255, 0]), 2, 2);
    expect([...png.subarray(0, 8)]).toEqual([137, 80, 78, 71, 13, 10, 26, 10]);
    const dv = new DataView(png.buffer);
    expect(dv.getUint32(8)).toBe(13);
    expect(dv.getUint32(16)).toBe(2);
    expect(dv.getUint32(8 + 8 + 13)).toBe(crc32(png.subarray(12, 12 + 4 + 13)));
  });
});
