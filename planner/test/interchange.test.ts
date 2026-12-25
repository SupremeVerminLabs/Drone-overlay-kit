// Interchange check before overwrite, round trips of unknown fields, and the save review. Synthetic places only.
import { describe, it, expect } from "vitest";
import { angleDiff, compareMissionFiles, lostOnSave } from "../src/core/interchange";
import { buildMissionFile, defaultPlan, newItem, normalizePlan, parseMissionFile, serializeMission, type MissionFileJson } from "../src/core/missionFile";
import { destination, toLocal } from "../src/core/geo";
import { computeMission, overrideNote } from "../src/ui/compute";
import { reviewModel } from "../src/ui/saveReview";
import { testPatternPlan } from "../src/core/testPattern";
import type { ElevationFn, LatLon, Plan, WaypointsItem } from "../src/core/types";
import type { Obstacle } from "../src/core/obstacleTypes";

const C: LatLon = { lat: 40.0, lon: -105.0 };
const slope: ElevationFn = (q) => 1500 + toLocal(C, q).y * 0.1;

function plan(): Plan {
  const p = defaultPlan();
  p.settings.safeStartM = null; // tested on its own in safe-start.test.ts
  p.name = "Round trip";
  p.takeoff = { ...C };
  const it = newItem("waypoints", C, p.drone) as WaypointsItem;
  it.points = [
    { ...destination(C, 0, 30), headingDeg: 359 },
    { ...destination(C, 60, 50), headingDeg: null, actions: [{ type: "hover", seconds: 3 }, { type: "photo" }] },
    { ...destination(C, 120, 40) },
  ];
  p.items.push(it);
  return p;
}
const save = (p: Plan, elev: ElevationFn | null = slope): MissionFileJson => {
  const c = computeMission(p, elev, []);
  return JSON.parse(serializeMission(buildMissionFile(p, c.route, c.est, "test", "2026-12-25T00:00:00Z", c.takeoffGroundM)));
};

describe("compare before overwrite", () => {
  it("import → edit → undo → save → reopen: no differences", () => {
    const original = save(plan());
    const opened = parseMissionFile(serializeMission(original));
    const snapshot = JSON.stringify(opened.plan); // what the undo stack keeps
    const edited = opened.plan;
    (edited.items[0] as WaypointsItem).points[0].aglM = 80; // edit
    expect(compareMissionFiles(original, save(edited)).some((d) => /Spot 1/.test(d.text))).toBe(true);
    const undone = normalizePlan(JSON.parse(snapshot))!.plan; // undo
    const resaved = save(undone);
    expect(compareMissionFiles(original, resaved)).toEqual([]);
    // reopen the resaved file: same again
    const reopened = parseMissionFile(serializeMission(resaved));
    expect(compareMissionFiles(resaved, save(reopened.plan))).toEqual([]);
  });

  it("headings: 359° to 1° is a 2° turn, not 358°; null is 'direction of travel'", () => {
    expect(angleDiff(359, 1)).toBe(2);
    expect(angleDiff(1, 359)).toBe(2);
    expect(angleDiff(0, 180)).toBe(180);
    const a = save(plan());
    const b = JSON.parse(JSON.stringify(a)) as MissionFileJson;
    b.route[0].headingDeg = 1;
    const d = compareMissionFiles(a, b);
    expect(d).toHaveLength(1);
    expect(d[0].text).toMatch(/facing 359° → 1° \(2° turn\)/);
    b.route[0].headingDeg = 359.3; // under half a degree
    expect(compareMissionFiles(a, b)).toEqual([]);
    b.route[1].headingDeg = 90; // was null
    expect(compareMissionFiles(a, b)[0].text).toMatch(/direction of travel → 90°/);
  });

  it("lists moves, heights, actions in order, speeds, settings, drone and estimate", () => {
    const a = save(plan());
    const b = JSON.parse(JSON.stringify(a)) as MissionFileJson;
    b.route[2].lat += 0.00001; // ~1.1 m
    b.route[1].altM += 0.5;
    b.route[1].actions = [{ type: "photo" }, { type: "hover", seconds: 3 }];
    b.route[0].speedMps = 1;
    b.settings.finishAction = "returnHome";
    b.drone = "MINI_2";
    b.estimate.photos = 9;
    const text = compareMissionFiles(a, b).map((d) => d.text).join("\n");
    expect(text).toMatch(/Spot 3: moves 1\.1 m/);
    expect(text).toMatch(/Spot 2: height above takeoff/);
    expect(text).toMatch(/actions \[hover 3 s, photo\] → \[photo, hover 3 s\]/);
    expect(text).toMatch(/speed 3 → 1 m\/s/);
    expect(text).toMatch(/finishAction "hover" → "returnHome"/);
    expect(text).toMatch(/Drone "MAVIC_AIR_2" → "MINI_2"/);
    expect(text).toMatch(/photos 1 → 9/);
    b.route.pop();
    expect(compareMissionFiles(a, b).some((d) => /from 3 spots to 2/.test(d.text))).toBe(true);
  });

  it("missing metadata opens with defaults and an older file's planner-only defaults aren't a difference", () => {
    const a = save(plan());
    const bare = JSON.parse(JSON.stringify(a)) as Record<string, unknown>;
    delete bare.name; delete bare.createdBy; delete bare.createdAt; delete bare.estimate; delete bare.drone;
    const s = bare.settings as Record<string, unknown>;
    delete s.ignoredObstacles; delete s.obstacleBufferM; delete s.obstacleClearanceM;
    const opened = parseMissionFile(JSON.stringify(bare));
    expect(opened.plan.name).toBe("Opened mission");
    expect(opened.plan.drone).toBe("MAVIC_AIR_2");
    const d = compareMissionFiles(bare, save(opened.plan));
    expect(d.every((x) => x.area === "estimate")).toBe(true); // only "estimate missing → value"
  });

  it("an unsupported version is refused with a plain reason", () => {
    const a = save(plan()) as unknown as Record<string, unknown>;
    expect(() => parseMissionFile(JSON.stringify({ ...a, version: 2 }))).toThrow(/version 2, made by a newer planner/);
    expect(() => parseMissionFile(JSON.stringify({ ...a, version: "1" }))).toThrow(/no valid version/);
    expect(() => parseMissionFile(JSON.stringify({ ...a, format: "other" }))).toThrow(/wrong format/);
  });
});

describe("unknown fields survive a round trip", () => {
  it("keeps unknown top-level, settings and plan fields, and through undo/autosave", () => {
    const a = save(plan()) as unknown as Record<string, unknown>;
    a.futureTopLevel = { keep: [1, 2, 3] };
    (a.settings as Record<string, unknown>).takeoffToleranceM = 3;
    (a.plan as Record<string, unknown>).pois = [{ id: "p1", lat: 40, lon: -105 }];
    const opened = parseMissionFile(JSON.stringify(a));
    expect(opened.plan.extras).toEqual({ top: { futureTopLevel: { keep: [1, 2, 3] } }, settings: { takeoffToleranceM: 3 }, plan: { pois: [{ id: "p1", lat: 40, lon: -105 }] } });
    const viaUndo = normalizePlan(JSON.parse(JSON.stringify(opened.plan)))!.plan;
    const b = save(viaUndo) as unknown as Record<string, unknown>;
    expect(b.futureTopLevel).toEqual({ keep: [1, 2, 3] });
    expect((b.settings as Record<string, unknown>).takeoffToleranceM).toBe(3);
    expect((b.plan as Record<string, unknown>).pois).toEqual([{ id: "p1", lat: 40, lon: -105 }]);
    expect(compareMissionFiles(a, b)).toEqual([]);
    // a known field always wins over an unknown one of the same name
    expect(b.format).toBe("dronesurvey-mission");
  });

  it("saved obstacle overrides and their notes survive", () => {
    const p = plan();
    p.settings.ignoredObstacles = ["osm:way/1"];
    p.settings.obstacleOverrideNotes = { "osm:way/1": "leg 1-2, -4 m" };
    const back = parseMissionFile(serializeMission(save(p)));
    expect(back.plan.settings.ignoredObstacles).toEqual(["osm:way/1"]);
    expect(back.plan.settings.obstacleOverrideNotes).toEqual({ "osm:way/1": "leg 1-2, -4 m" });
  });

  it("says what can't be kept: unknown actions, extra per-spot fields, a route without shapes", () => {
    const a = save(plan()) as unknown as { route: Record<string, unknown>[]; plan: { items: unknown[] } };
    (a.route[0].actions as unknown[]).push({ type: "zoom", level: 2 });
    a.route[1].yawMode = "smooth";
    expect(lostOnSave(a).join(" ")).toMatch(/1 "zoom" action/);
    expect(lostOnSave(a).join(" ")).toMatch(/yawMode/);
    a.plan.items = [];
    expect(lostOnSave(a).join(" ")).toMatch(/route but no shapes/);
  });
});

describe("save review", () => {
  it("defaults to a new name when anything differs from the opened file, and names the drone", () => {
    const original = save(plan());
    const opened = parseMissionFile(serializeMission(original));
    const p = opened.plan;
    const same = computeMission(p, slope, []);
    const build = (q: Plan) => () => buildMissionFile(q, computeMission(q, slope, []).route, computeMission(q, slope, []).est, "test", "now", computeMission(q, slope, []).takeoffGroundM);
    const o = { fileName: "Round trip.dsmission", json: original, route: opened.route };
    const m1 = reviewModel(p, same, o, "Round trip", build(p));
    expect(m1.differences).toEqual([]);
    expect(m1.saveAsNew).toBe(false);
    expect(m1.defaultName).toBe("Round trip");
    expect(m1.lines[0].text).toMatch(/DJI Mavic Air 2.*Mini 2/);
    (p.items[0] as WaypointsItem).points[2].aglM = 70;
    const m2 = reviewModel(p, computeMission(p, slope, []), o, "Round trip", build(p));
    expect(m2.differences.length).toBeGreaterThan(0);
    expect(m2.saveAsNew).toBe(true);
    expect(m2.defaultName).toBe("Round trip (edited)");
    expect(m2.originalName).toBe("Round trip");
  });

  it("is blocked, with exactly what's missing, when terrain follow can't be applied", () => {
    const p = testPatternPlan(C);
    const c = computeMission(p, null, [], [], [], { status: "offline", isFresh: () => true });
    let built = false;
    const m = reviewModel(p, c, null, "Basic test pattern", () => { built = true; return {} as MissionFileJson; });
    expect(m.blocked).toBe(true);
    expect(built).toBe(false);
    expect(m.file).toBeNull();
    expect(m.blockLines.join(" ")).toMatch(/takeoff point/);
    expect(m.blockLines.join(" ")).toMatch(/5 of 5 spots/);
    expect(m.lines.some((l) => /Review boundary 30\.48 m \(100 ft\): furthest planned point 12\.19 m/.test(l.text))).toBe(true);
    expect(m.lines.some((l) => /not a guarantee of clearance and not an airspace approval/.test(l.text))).toBe(true);
    // after the explicit choice it saves, relative to launch
    p.settings.terrainFollow = false;
    const c2 = computeMission(p, null, []);
    const m2 = reviewModel(p, c2, null, "Basic test pattern", () => buildMissionFile(p, c2.route, c2.est, "t", "now", null));
    expect(m2.blocked).toBe(false);
    expect(m2.file!.settings.terrainFollow).toBe(false);
    expect(m2.lines.some((l) => /measured from the takeoff point only/.test(l.text))).toBe(true);
  });
});

describe("obstacle override review", () => {
  const line: Obstacle = {
    id: "osm:way/7", source: "osm", kind: "powerline", name: "Power line", heightM: 30, heightKnown: true,
    geometry: { type: "line", pts: [destination(C, 270, 100), destination(C, 90, 100)].map((q) => destination(q, 0, 40)) },
  };
  const flat: ElevationFn = () => 1500;
  function p0(): Plan {
    const p = defaultPlan();
    p.settings.safeStartM = null; // tested on its own in safe-start.test.ts
    p.takeoff = { ...C };
    const it = newItem("waypoints", C, p.drone) as WaypointsItem;
    it.aglM = 25;
    it.points = [destination(C, 0, 10), destination(C, 0, 80)];
    p.items.push(it);
    return p;
  }

  it("an override with a matching note asks nothing; a changed route asks for another look but still applies", () => {
    const p = p0();
    const c = computeMission(p, flat, [], [], [line]);
    const conflict = c.conflicts.find((x) => x.obstacleId === line.id)!;
    expect(conflict).toBeDefined();
    p.settings.ignoredObstacles = [line.id];
    p.settings.obstacleOverrideNotes = { [line.id]: overrideNote(conflict, c.route, p) };
    const ok = computeMission(p, flat, [], [], [line]);
    expect(ok.overridesToReview).toEqual([]);
    expect(ok.warnings.some((w) => /needs review/.test(w.text))).toBe(false);
    expect(ok.conflicts.find((x) => x.obstacleId === line.id)!.overridden).toBe(true);
    (p.items[0] as WaypointsItem).aglM = 20; // route changed: margin changes
    const changed = computeMission(p, flat, [], [], [line]);
    expect(changed.overridesToReview).toEqual([line.id]);
    const w = changed.warnings.find((x) => /needs review/.test(x.text))!;
    expect(w.level).toBe("caution");
    expect(w.text).toMatch(/still applies/);
    expect(changed.conflicts.find((x) => x.obstacleId === line.id)!.overridden).toBe(true); // never auto-removed
    expect((p.items[0] as WaypointsItem).aglM).toBe(20); // never auto-raised
    // an override from before notes existed asks too
    delete p.settings.obstacleOverrideNotes;
    expect(computeMission(p, flat, [], [], [line]).warnings.some((x) => /before the planner kept a note/.test(x.text))).toBe(true);
  });
});
