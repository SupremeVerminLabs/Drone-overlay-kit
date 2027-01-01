// Missed photos: matching a flight's photos to the planned photo spots, and the repair mission for the ones with no file.
import { describe, expect, it } from "vitest";
import { buildJpeg } from "./modelsFixtures";
import { missedReport, plannedPhotos, repairPlan, runsOf, takenPhoto, type PlannedPhoto, type TakenPhoto } from "../src/core/missedPhotos";
import { readPhotoMeta } from "../src/core/models/photoMeta";
import { defaultPlan, newItem, normalizePlan } from "../src/core/missionFile";
import { destination, distanceM, fromLocal, lerp } from "../src/core/geo";
import { generateRoute } from "../src/core/generate";
import { computeMission } from "../src/ui/compute";
import type { Obstacle } from "../src/core/obstacleTypes";
import type { GridItem, LatLon, OrbitItem, Plan, PlanItem } from "../src/core/types";

const C: LatLon = { lat: 40, lon: -105 };
const flat = () => 1600;

function mission(item: PlanItem, set: Partial<Plan["settings"]> = {}): Plan {
  const p = defaultPlan();
  p.name = "Made-up field"; p.takeoff = destination(C, 225, 90); p.items = [item];
  Object.assign(p.settings, set);
  return p;
}
const grid = (o: Partial<GridItem> = {}) => ({ ...newItem("grid", C, "MAVIC_AIR_2"), aglM: 30, ...o }) as GridItem;
function planned(p: Plan) { const c = computeMission(p, flat, []); return plannedPhotos(p, c.raw, c.route); }

/** Repeatable "random" numbers. */
function dice(seed: number) { let s = seed; return () => (s = (s * 16807) % 2147483647) / 2147483647; }
const iso = (s: number) => new Date(Date.UTC(2026, 11, 27, 10) + Math.floor(s) * 1000).toISOString().slice(0, 19);

/** Photos taken at these spots in this order, 3 s apart, each up to offM from its spot. */
function fly(spots: PlannedPhoto[], order: number[], o: { offM?: number; seed?: number; start?: number; first?: number; every?: number } = {}): TakenPhoto[] {
  const r = dice(o.seed ?? 5);
  return order.map((i, k) => {
    const at = destination(spots[i], r() * 360, r() * (o.offM ?? 1.5));
    return { name: `DJI_${String((o.first ?? 1) + k).padStart(4, "0")}.JPG`, lat: at.lat, lon: at.lon, takenAt: iso((o.start ?? 0) + k * (o.every ?? 3)) };
  });
}
const but = (spots: PlannedPhoto[], ...gone: number[]) => spots.map((_, i) => i).filter((i) => !gone.includes(i));
const of = (spots: PlannedPhoto[], taken: TakenPhoto[], state: string) => missedReport(spots, taken).states.flatMap((s, i) => (s === state ? [i] : []));

describe("which planned photos have a file", () => {
  const { spots } = planned(mission(grid()));
  const cross = planned(mission(grid({ crosshatch: true }))).spots;

  it("counts only photo spots, numbered as on the map", () => {
    const c = computeMission(mission(grid()), flat, []);
    expect(spots.length).toBe(c.est.photos);
    expect(spots.length).toBeGreaterThan(50);
    expect(c.route[spots[10].index].actions).toEqual([{ type: "photo" }]);
  });

  it("finds two missing in a line, the first and last spot, and a gap in a crosshatch", () => {
    for (const s of [spots, cross]) for (const gone of [[40, 41], [0], [s.length - 1]]) {
      const taken = fly(s, but(s, ...gone));
      expect(of(s, taken, "missing")).toEqual(gone);
      expect(of(s, taken, "unsure")).toEqual([]);
    }
  });

  it("says every spot has a photo when it does", () => {
    const r = missedReport(spots, fly(spots, but(spots)));
    expect(r.problem).toBeNull();
    expect(new Set(r.states)).toEqual(new Set(["photo"]));
    expect(r.typicalOffM).toBeLessThan(1.5);
  });

  it("counts a photo copied twice once, so a copy can't fill a gap", () => {
    const taken = fly(spots, but(spots, 40));
    const r = missedReport(spots, [...taken, ...taken.map((p) => ({ ...p, name: p.name.replace(".JPG", " (1).JPG") }))]);
    expect(r.photos).toBe(taken.length);
    expect(r.states.indexOf("missing")).toBe(40);
  });

  it("follows battery swaps, a resume from a later spot, parts flown out of order and a second day", () => {
    const n = spots.length, all = but(spots, 40), day = 86_400;
    const a = all.filter((i) => i < 60), b = all.filter((i) => i >= 60);
    const flights: TakenPhoto[][] = [
      [...fly(spots, a), ...fly(spots, b, { start: 1500, first: 200 })], // battery swap
      [...fly(spots, a), ...fly(spots, all.filter((i) => i >= 55), { start: 1500, first: 200, seed: 9 })], // flies a few again
      [...fly(spots, b), ...fly(spots, a, { start: 1500, first: 200 })], // part 2 first
      [...fly(spots, a), ...fly(spots, b, { start: day, first: 1 })], // another day, names start again
    ];
    for (const taken of flights) for (const list of [taken, taken.slice().reverse()]) {
      expect(of(spots, list, "missing")).toEqual([40]);
      expect(of(spots, list, "unsure")).toEqual([]);
    }
    // Only the first half flown: the rest has no photos, and nothing is made up about it.
    expect(of(spots, fly(spots, a), "missing")).toEqual([40, ...Array.from({ length: n - 60 }, (_, k) => 60 + k)]);
  });

  it("ignores photos from somewhere else, and refuses photos that are mostly from somewhere else", () => {
    const other = fly(spots, but(spots)).map((p, i) => ({ ...p, name: `X${i}.JPG`, lat: p.lat! + 0.01, takenAt: iso(5000 + i) }));
    const taken = fly(spots, but(spots, 40));
    const r = missedReport(spots, [...taken, ...other.slice(0, 50)]);
    expect([r.fit, r.usable]).toEqual([taken.length, taken.length + 50]);
    expect(r.states.indexOf("missing")).toBe(40);
    const wrong = missedReport(spots, other);
    expect(wrong.problem).toMatch(/weren't taken on this mission's route/);
    expect(wrong.states).not.toContain("missing");
  });
});

describe("can't tell", () => {
  it("never calls a spot missing or found wrongly when photos sit 3 to 8 m off tight spots, and says can't tell instead", () => {
    for (const aglM of [20, 30]) for (const crosshatch of [false, true]) {
      const { spots } = planned(mission(grid({ aglM, crosshatch })));
      for (const offM of [3, 5, 8]) for (let seed = 1; seed <= 6; seed++) {
        const a = (seed * 37) % (spots.length - 2), gone = [a, a + 1];
        const r = missedReport(spots, fly(spots, but(spots, ...gone), { offM, seed }));
        r.states.forEach((s, i) => { if (s !== "unsure") expect(s).toBe(gone.includes(i) ? "missing" : "photo"); });
        if (offM === 8 || (offM === 5 && aglM === 20)) expect(r.states.filter((s) => s === "unsure").length).toBeGreaterThan(spots.length / 3);
      }
    }
  });

  it("calls nothing missing when photos typically sit a large share of the spacing away, even in a long gap", () => {
    const { spots } = planned(mission(grid({ aglM: 20 })));
    const gone = Array.from({ length: 8 }, (_, k) => 60 + k);
    expect(of(spots, fly(spots, but(spots, ...gone)), "missing")).toEqual(gone);
    for (const seed of [1, 2, 3]) expect(new Set(missedReport(spots, fly(spots, but(spots, ...gone), { offM: 8, seed })).states)).toEqual(new Set(["unsure"]));
  });

  it("is unsure around photos halfway between spots (taken by distance, by hand)", () => {
    const { spots } = planned(mission(grid()));
    const taken = spots.slice(0, -1).map((p, i) => ({ name: `${i}.JPG`, ...lerp(p, spots[i + 1], 0.5), takenAt: iso(i * 3) }));
    expect(new Set(missedReport(spots, taken).states)).toEqual(new Set(["unsure"]));
  });

  it("is unsure where two photos share a second and the answer hangs on which came first, sure elsewhere", () => {
    const { spots } = planned(mission(grid()));
    const taken = fly(spots, but(spots, 70));
    taken[31].takenAt = taken[30].takenAt;
    expect(of(spots, taken, "missing")).toEqual([70]);
    const unsure = of(spots, taken, "unsure");
    expect(unsure.length).toBeGreaterThan(0);
    for (const i of unsure) expect(Math.abs(i - 30.5)).toBeLessThan(3);
  });

  it("doesn't call a spot missing on the strength of which of two same-second photos came first", () => {
    const { spots } = planned(mission(grid({ aglM: 20 })));
    let hung = 0;
    for (let seed = 1; seed <= 12; seed++) {
      const at = 30 + seed, all = fly(spots, but(spots, at), { offM: 2.5, seed });
      const tied = (swap: boolean) => all.map((p, i) => (i === at - 1 || i === at ? { ...p, takenAt: all[at].takenAt, name: swap === (i === at) ? "A.JPG" : "B.JPG" } : p));
      const [x, y] = [missedReport(spots, tied(false)).states, missedReport(spots, tied(true)).states];
      expect(x).toEqual(y); // names don't decide it
      if (x[at] === "unsure") hung++;
    }
    expect(hung).toBeGreaterThan(0);
  });

  it("is unsure, not missing, when a photo with no time or no position could be the missing one", () => {
    const { spots } = planned(mission(grid()));
    const all = fly(spots, but(spots));
    const noTime = all.map((p, i) => (i === 40 ? { ...p, takenAt: null } : p)).filter((_, i) => i !== 80);
    expect(of(spots, noTime, "missing")).toEqual([80]);
    expect(of(spots, noTime, "unsure")).toContain(40);
    const noPlace = all.map((p, i) => (i === 40 ? { ...p, lat: null, lon: null } : p)).filter((_, i) => i !== 80);
    expect(of(spots, noPlace, "missing")).toEqual([80]);
    expect(of(spots, noPlace, "unsure")).toContain(40);
    // Neither: it may be any spot's photo.
    const neither = [...all.filter((_, i) => i !== 80), { name: "broken.jpg", lat: null, lon: null, takenAt: null }];
    expect(of(spots, neither, "missing")).toEqual([]);
    expect(of(spots, neither, "unsure")).toEqual([80]);
    expect(missedReport(spots, all.map((p) => ({ ...p, takenAt: null }))).problem).toMatch(/position and a time/);
    expect(missedReport(spots, []).problem).not.toBeNull();
  });

  it("is unsure, not missing, about a spot taken again out of order", () => {
    const { spots } = planned(mission(grid()));
    const r = missedReport(spots, fly(spots, [...but(spots, 40), 40]));
    expect(r.states).not.toContain("missing");
  });

  it("is unsure which lap has no photos when laps share their spots", () => {
    const { spots } = planned(mission({ ...newItem("orbit", C, "MAVIC_AIR_2"), laps: 3 } as OrbitItem));
    const lap = spots.length / 3, flown = fly(spots, but(spots).filter((i) => i < lap || i >= 2 * lap));
    expect(missedReport(spots, flown).states).not.toContain("missing");
  });

  it("leaves out panoramas and facades, and counts them", () => {
    const pano = newItem("panorama", C, "MAVIC_AIR_2"), p = mission(grid());
    p.items.push(pano);
    const r = planned(p);
    expect(r.notChecked).toBe(generateRoute(mission(pano)).filter((w) => w.actions.some((a) => a.type === "photo")).length);
    expect(r.spots.every((s) => s.item === 0)).toBe(true);
  });
});

it("reads position and time from the photo itself", () => {
  const jpeg = buildJpeg({ make: "DJI", model: "FC3170", time: "2026:12:27 10:04:05", w: 4000, h: 3000, xmp: { GpsLatitude: 40, GpsLongitude: -105 } });
  expect(takenPhoto("DJI_0001.JPG", readPhotoMeta(jpeg))).toEqual({ name: "DJI_0001.JPG", lat: 40, lon: -105, takenAt: "2026-12-27T10:04:05" });
});

describe("the repair mission", () => {
  const photosOf = (p: Plan) => p.items.flatMap((it) => (it.type === "waypoints" ? it.points : []));

  it("flies only the gaps and the photo spot either side, as planned, and leaves the first mission alone", () => {
    const p = mission(grid()), before = JSON.stringify(p), { spots } = planned(p);
    const fix = repairPlan(p, spots, [40, 41, 90]);
    expect(JSON.stringify(p)).toBe(before);
    expect(fix.name).toBe("Made-up field repair");
    expect(fix.items.map((i) => (i.type === "waypoints" ? i.points.length : 0))).toEqual([4, 3]);
    photosOf(fix).forEach((pt, k) => {
      const s = spots[[39, 40, 41, 42, 89, 90, 91][k]];
      expect(distanceM(pt, s)).toBeLessThan(0.01);
      expect([pt.aglM, pt.gimbalPitchDeg, pt.headingDeg]).toEqual([30, -90, s.headingDeg]);
      expect(pt.actions).toEqual([{ type: "photo" }]);
    });
    expect(normalizePlan(JSON.parse(JSON.stringify(fix)))?.dropped).toBe(0);
  });

  it("holds the direction the drone faced on the first flight, so the new photos line up with the old ones", () => {
    const { spots } = planned(mission(grid()));
    // North-south lines: a spot in the middle of a line was flown facing north or south.
    const mid = spots.filter((s, i) => i > 0 && i < spots.length - 1 && Math.abs(spots[i - 1].lon - s.lon) < 1e-9);
    expect(mid.length).toBeGreaterThan(30);
    for (const s of mid) expect(Math.abs(Math.sin((s.headingDeg * Math.PI) / 180))).toBeLessThan(0.01);
  });

  it("keeps no override, no flying under a line and nothing treated as measured", () => {
    const p = mission(grid(), {
      ignoredObstacles: ["osm:way/1", "zone:z1"], obstacleOverrideNotes: { "osm:way/1": "leg 2-3" }, overrideReasons: { "osm:way/1": "owner said yes" },
      powerLineLidarMeasured: true, surfaceAssumeUnknownM: 12, batterySplit: { flightTimeS: 600, climbEachPart: true },
      powerLinePlans: {
        a: { mode: "under", bottomAglM: 20, bottomSource: "estimate", bypass: { confirmedAt: "2026-12-01T00:00:00Z" } },
        b: { mode: "under", bottomAglM: 20, bottomSource: "lidar", lidarPoints: 90, lidarMeasured: true },
        c: { mode: "over", topAglM: 25, bottomAglM: 12, bottomSource: "manual" },
      },
      obstacleBufferM: 40, obstacleClearanceM: 20, safeStartM: 60,
    });
    p.extras = { settings: { someOverride: true } };
    p.zones = [{ id: "z1", name: "Barn", kind: "noFly", shape: "circle", center: C, radiusM: 10, floorM: null, ceilingM: null }];
    const s = repairPlan(p, planned(p).spots, [40]), set = s.settings;
    expect(set.ignoredObstacles).toEqual([]);
    expect(set.powerLinePlans).toEqual({ a: { mode: "warn" }, b: { mode: "warn" }, c: { mode: "over", topAglM: 25 } });
    expect(JSON.stringify(s)).not.toMatch(/bypass|lidarMeasured|powerLineLidarMeasured|under|owner said yes|leg 2-3|someOverride|surfaceAssumeUnknownM/);
    expect(set.batterySplit).toBeNull();
    // What makes the flight safer stays.
    expect([set.obstacleBufferM, set.obstacleClearanceM, set.safeStartM, set.terrainFollow]).toEqual([40, 20, 60, true]);
    expect(s.zones).toEqual(p.zones);
  });

  it("splits the long new legs between gaps and checks obstacles on them, even one accepted before", () => {
    const at = (x: number, y: number) => fromLocal(C, { x, y });
    const big = grid({ polygon: [at(-200, -150), at(200, -150), at(200, 150), at(-200, 150)] });
    const p = mission(big, { ignoredObstacles: ["osm:node/5"] }), { spots } = planned(p);
    const fix = repairPlan(p, spots, [3, spots.length - 4]);
    const [a, b] = fix.items.map((i) => (i.type === "waypoints" ? i.points : []));
    const from = a[a.length - 1], to = b[0];
    expect(distanceM(from, to)).toBeGreaterThan(300);
    const tower: Obstacle = { id: "osm:node/5", source: "osm", kind: "tower", name: "Tower", heightM: 45, heightKnown: true, geometry: { type: "point", p: lerp(from, to, 0.5) } };
    const c = computeMission(fix, flat, [], [], [tower]);
    const legs = c.route.slice(1).map((w, i) => distanceM(c.route[i], w));
    expect(Math.max(...legs)).toBeLessThanOrEqual(95.01);
    expect(c.route.filter((w) => w.added === "split").length).toBeGreaterThan(2);
    expect(c.conflicts).toMatchObject([{ obstacleId: "osm:node/5", overridden: false }]);
    expect(c.warnings.some((w) => w.level === "danger" && /tower/i.test(w.text))).toBe(true);
    // A route whose own leg limit was switched off still gets split.
    expect(repairPlan({ ...p, settings: { ...p.settings, maxLegM: 0 } }, spots, [3]).settings.maxLegM).toBe(95);
  });

  it("uses the planned height, not one already moved for a power line", () => {
    const p = mission(grid({ aglM: 20 }), { powerLinePlans: { l: { mode: "over", topAglM: 25 } } });
    const wire: Obstacle = { id: "l", source: "osm", kind: "powerline", name: "Power line", heightM: 25, heightKnown: true, geometry: { type: "line", pts: [destination(C, 270, 300), destination(C, 90, 300)] } };
    const c = computeMission(p, flat, [], [], [wire]);
    expect(Math.max(...c.route.map((w) => w.aglM))).toBeGreaterThan(30);
    const { spots } = plannedPhotos(p, c.raw, c.route);
    expect(new Set(spots.map((s) => s.aglM))).toEqual(new Set([20]));
  });
});

it("lists neighbouring spots together, by state", () => {
  const { spots } = planned(mission(grid()));
  const r = missedReport(spots, fly(spots, but(spots, 40, 41, 60)));
  expect(runsOf(spots, r.states, "missing")).toEqual([[40, 41], [60, 60]]);
  expect(runsOf(spots, r.states, "unsure")).toEqual([]);
});
