import { describe, it, expect } from "vitest";
import {
  applyBatch, clickSelect, deleteSelected, diffPoints, duplicateSelected, effective, ensurePointIds, insertMidpoints, isEmptyEdit,
  moveSelected, movedIds, offsetSelected, reverseSelected,
} from "../src/core/batch";
import { Store, planFromJson } from "../src/ui/state";
import { defaultPlan } from "../src/core/missionFile";
import { destination, distanceM } from "../src/core/geo";
import type { LatLon, PathPoint, Plan, WaypointsItem } from "../src/core/types";

// Synthetic place, not a real site.
const O: LatLon = { lat: 40.0, lon: -105.0 };
const D = { aglM: 50, gimbalPitchDeg: -90, speedMps: 3 };

function path(n = 5): PathPoint[] {
  return Array.from({ length: n }, (_, i) => ({ id: `p${i}`, ...destination(O, 90, i * 20) }));
}
const ids = (pts: PathPoint[]) => pts.map((p) => p.id);

function planWith(points: PathPoint[]): Plan {
  const p = defaultPlan();
  p.takeoff = O;
  const it: WaypointsItem = { id: "w1", name: "Path", type: "waypoints", ...D, points };
  p.items = [it];
  return p;
}

describe("point ids", () => {
  it("gives every point an id and replaces repeated ones", () => {
    const p = planWith([{ ...O }, { ...O, id: "a" }, { ...O, id: "a" }]);
    expect(ensurePointIds(p)).toBe(true);
    const pts = (p.items[0] as WaypointsItem).points;
    expect(pts.every((q) => typeof q.id === "string" && q.id)).toBe(true);
    expect(new Set(ids(pts)).size).toBe(3);
    expect(pts[1].id).toBe("a");
    expect(ensurePointIds(p)).toBe(false);
  });
  it("survive undo, autosave text and a store replace", () => {
    const s = new Store();
    s.replace(planWith(path(3)), null, false);
    const before = ids((s.plan.items[0] as WaypointsItem).points);
    s.change((p) => { (p.items[0] as WaypointsItem).points.reverse(); });
    expect(ids((s.plan.items[0] as WaypointsItem).points)).toEqual([...before].reverse());
    s.undo();
    expect(ids((s.plan.items[0] as WaypointsItem).points)).toEqual(before);
    const again = planFromJson(JSON.stringify(s.plan));
    expect(ids((again!.items[0] as WaypointsItem).points)).toEqual(before);
  });
});

describe("clickSelect", () => {
  const order = ["a", "b", "c", "d", "e"];
  it("plain click selects one, Ctrl toggles, Shift selects a range in flying order", () => {
    let s = clickSelect({ ids: [], anchor: null }, order, "b");
    expect(s).toEqual({ ids: ["b"], anchor: "b" });
    s = clickSelect(s, order, "d", { shift: true });
    expect(s.ids).toEqual(["b", "c", "d"]);
    s = clickSelect(s, order, "c", { ctrl: true });
    expect(s.ids).toEqual(["b", "d"]);
    s = clickSelect(s, order, "a", { ctrl: true });
    expect(s.ids).toEqual(["a", "b", "d"]);
    // Shift from the new anchor (a) backwards to a, Ctrl+Shift adds
    s = clickSelect({ ids: ["e"], anchor: "e" }, order, "c", { shift: true, ctrl: true });
    expect(s.ids).toEqual(["c", "d", "e"]);
  });
});

describe("applyBatch", () => {
  it("changes only the selected points, keeps ids and order, blank fields unchanged", () => {
    const pts = path(5);
    pts[3].headingDeg = 45;
    pts[3].actions = [{ type: "photo" }];
    const r = applyBatch(pts, ["p1", "p2"], { offsetAglM: 10 }, D);
    expect(ids(r.points)).toEqual(ids(pts));
    expect(r.points[1].aglM).toBe(60);
    expect(r.points[2].aglM).toBe(60);
    for (const i of [0, 3, 4]) expect(r.points[i]).toEqual(pts[i]);
    expect(r.points[1].headingDeg).toBeUndefined(); // heading left blank: unchanged
    expect(pts[1].aglM).toBeUndefined(); // input not changed
  });
  it("set then offset, heading follow, gimbal, speed, photo and hover; clamps to the app's limits", () => {
    const pts = path(3);
    pts[0].headingDeg = 10;
    pts[0].actions = [{ type: "videoStart" }];
    const r = applyBatch(pts, ["p0", "p1"], { setAglM: 100, offsetAglM: 30, heading: "follow", gimbalPitchDeg: -45, speedMps: 20, photo: "add", hoverS: 5 }, D);
    expect(r.points[0].aglM).toBe(120); // held at the app's 120 m
    expect(r.clamped).toEqual(["p0", "p1"]);
    expect(r.points[0].headingDeg).toBeUndefined();
    expect(r.points[0].gimbalPitchDeg).toBe(-45);
    expect(r.points[0].speedMps).toBe(15);
    expect(r.points[0].actions).toEqual([{ type: "videoStart" }, { type: "hover", seconds: 5 }, { type: "photo" }]);
    const r2 = applyBatch(r.points, ["p0"], { photo: "remove", hoverS: 0, heading: 370 }, D);
    expect(r2.points[0].actions).toEqual([{ type: "videoStart" }]);
    expect(r2.points[0].headingDeg).toBe(10);
  });
  it("diff shows before → after for the changed points only", () => {
    const pts = path(3);
    const r = applyBatch(pts, ["p2"], { offsetAglM: -20 }, D);
    const d = diffPoints(pts, r.points, D);
    expect(d).toEqual([{ id: "p2", index: 2, fields: { Height: ["50 m", "30 m"] } }]);
    expect(isEmptyEdit({})).toBe(true);
    expect(effective(r.points[2], D).aglM).toBe(30);
  });
});

describe("sequence operations", () => {
  it("reverse keeps unselected points in place; whole selection reverses the path", () => {
    const pts = path(5);
    expect(ids(reverseSelected(pts, ["p1", "p3", "p4"]))).toEqual(["p0", "p4", "p2", "p3", "p1"]);
    expect(ids(reverseSelected(pts, ids(pts) as string[]))).toEqual(["p4", "p3", "p2", "p1", "p0"]);
  });
  it("actions follow their points through a reorder", () => {
    const pts = path(3);
    pts[0].actions = [{ type: "hover", seconds: 7 }];
    const r = reverseSelected(pts, ["p0", "p1", "p2"]);
    expect(r[2].id).toBe("p0");
    expect(r[2].actions).toEqual([{ type: "hover", seconds: 7 }]);
  });
  it("moves a block up and down", () => {
    const pts = path(5);
    expect(ids(moveSelected(pts, ["p2", "p3"], -1))).toEqual(["p0", "p2", "p3", "p1", "p4"]);
    expect(ids(moveSelected(pts, ["p2", "p3"], 1))).toEqual(["p0", "p1", "p4", "p2", "p3"]);
    expect(ids(moveSelected(pts, ["p0"], -1))).toEqual(ids(pts)); // already first
  });
  it("delete, duplicate, offset and midpoints", () => {
    const pts = path(4);
    expect(ids(deleteSelected(pts, ["p1", "p2"]))).toEqual(["p0", "p3"]);
    const dup = duplicateSelected(pts, ["p1", "p2"], 5, 5);
    expect(dup.points.length).toBe(6);
    expect(ids(dup.points).slice(0, 3)).toEqual(["p0", "p1", "p2"]);
    expect(dup.points[3].id).toBe(dup.newIds[0]);
    expect(dup.points[5].id).toBe("p3");
    expect(distanceM(dup.points[3], pts[1])).toBeCloseTo(Math.SQRT2 * 5, 1);
    const off = offsetSelected(pts, ["p0"], 10, 0);
    expect(distanceM(off[0], pts[0])).toBeCloseTo(10, 2);
    expect(off[0].lat).toBeGreaterThan(pts[0].lat);
    expect(off[1]).toEqual(pts[1]);
    expect(movedIds(pts, off)).toEqual(["p0"]);
    pts[0].aglM = 40;
    const mid = insertMidpoints(pts, ["p0", "p3"], D); // p3 is last: no next, skipped
    expect(mid.points.length).toBe(5);
    expect(mid.newIds.length).toBe(1);
    expect(mid.points[1].aglM).toBe(45);
    expect(distanceM(mid.points[1], pts[0])).toBeCloseTo(10, 1);
  });
});

describe("a batch apply through the store", () => {
  it("is one undo step and leaves unselected points alone", () => {
    const s = new Store();
    s.replace(planWith(path(4)), null, false);
    const before = JSON.stringify(s.plan);
    s.change((p) => {
      const it = p.items[0] as WaypointsItem;
      it.points = applyBatch(it.points, ["p1", "p2"], { offsetAglM: 10 }, it).points;
    }, "panel");
    const it = s.plan.items[0] as WaypointsItem;
    expect(it.points.map((q) => q.aglM)).toEqual([undefined, 60, 60, undefined]);
    s.undo();
    expect(s.plan).toEqual(JSON.parse(before));
    expect(s.undoStack.canUndo).toBe(false);
  });
});

describe("store point selection", () => {
  it("Ctrl/Shift clicks, keeps the same points selected through a reorder and an undo", () => {
    const s = new Store();
    s.replace(planWith(path(5)), null, false);
    s.select("w1");
    s.clickPoint("w1", "p1");
    s.clickPoint("w1", "p3", { shift: true });
    expect(s.pointIds).toEqual(["p1", "p2", "p3"]);
    s.clickPoint("w1", "p2", { ctrl: true });
    expect(s.pointIds).toEqual(["p1", "p3"]);
    expect(s.selection.point).toBe(3); // the clicked point (p2) was removed: the editor shows the last selected one
    s.change((p) => { const it = p.items[0] as WaypointsItem; it.points = reverseSelected(it.points, ["p0", "p1", "p2", "p3", "p4"]); });
    expect(s.pointIds).toEqual(["p3", "p1"]); // flying order after the reverse
    s.undo();
    expect(s.pointIds).toEqual(["p1", "p3"]);
    expect(s.selectAllPoints()).toBe(true);
    expect(s.pointIds.length).toBe(5);
    s.deleteSelectedPoints();
    expect((s.plan.items[0] as WaypointsItem).points.length).toBe(0);
    expect(s.pointIds).toEqual([]);
    s.undo();
    expect((s.plan.items[0] as WaypointsItem).points.length).toBe(5);
    expect(s.clearPoints()).toBe(false);
  });
  it("a plain select of a point by index selects that one id", () => {
    const s = new Store();
    s.replace(planWith(path(3)), null, false);
    s.select("w1", 2);
    expect(s.pointIds).toEqual(["p2"]);
    s.select("w1");
    expect(s.pointIds).toEqual([]);
  });
});
