import { describe, it, expect } from "vitest";
import {
  Store, UndoStack, capSpeeds, edgeMidpoints, fitPhotoSizes, insertCorner, longestSideAngle, moveItem, planFromJson, removeCorner, removeItem,
} from "../src/ui/state";
import { computeMission, gridStats } from "../src/ui/compute";
import { defaultPlan, newItem } from "../src/core/missionFile";
import { destination } from "../src/core/geo";
import type { GridItem, LatLon, Plan } from "../src/core/types";

const T: LatLon = { lat: 38.906, lon: -120.838 };

function plan3(): Plan {
  const p = defaultPlan();
  p.takeoff = T;
  p.items = (["waypoints", "grid", "orbit"] as const).map((t) => newItem(t, destination(T, 0, 100), p.drone));
  return p;
}

describe("UndoStack", () => {
  it("undoes and redoes in order", () => {
    const u = new UndoStack();
    u.push("a");
    u.push("b");
    expect(u.undo("c")).toBe("b");
    expect(u.undo("b")).toBe("a");
    expect(u.undo("a")).toBeNull();
    expect(u.redo("a")).toBe("b");
    expect(u.redo("b")).toBe("c");
    expect(u.redo("c")).toBeNull();
  });
  it("keeps at most `limit` steps and a new change clears redo", () => {
    const u = new UndoStack(50);
    for (let i = 0; i < 80; i++) u.push(String(i));
    expect(u.depth).toBe(50);
    expect(u.undo("x")).toBe("79");
    u.push("new");
    expect(u.canRedo).toBe(false);
  });
  it("skips a snapshot equal to the last one", () => {
    const u = new UndoStack();
    u.push("a");
    u.push("a");
    expect(u.depth).toBe(1);
  });
});

describe("plan edits", () => {
  it("moves items up and down within bounds", () => {
    const p = plan3();
    const [a, b, c] = p.items.map((x) => x.id);
    expect(moveItem(p, a, -1)).toBe(false);
    expect(moveItem(p, a, 1)).toBe(true);
    expect(p.items.map((x) => x.id)).toEqual([b, a, c]);
    expect(moveItem(p, c, 1)).toBe(false);
  });
  it("removes items", () => {
    const p = plan3();
    expect(removeItem(p, p.items[1].id)).toBe(true);
    expect(p.items.length).toBe(2);
    expect(removeItem(p, "nope")).toBe(false);
  });
  it("inserts and removes corners, keeping 3", () => {
    const poly: LatLon[] = [{ lat: 0, lon: 0 }, { lat: 0, lon: 1 }, { lat: 1, lon: 1 }, { lat: 1, lon: 0 }];
    const mids = edgeMidpoints(poly);
    expect(mids[0]).toEqual({ lat: 0, lon: 0.5 });
    expect(mids[3]).toEqual({ lat: 0.5, lon: 0 });
    insertCorner(poly, 0, mids[0]);
    expect(poly.length).toBe(5);
    expect(poly[1]).toEqual({ lat: 0, lon: 0.5 });
    expect(removeCorner(poly, 1)).toBe(true);
    expect(removeCorner(poly, 0)).toBe(true);
    expect(poly.length).toBe(3);
    expect(removeCorner(poly, 0)).toBe(false);
  });
  it("finds the longest side's direction", () => {
    // 200 m east-west by 50 m north-south: lines should run east-west (90°).
    const sw = T, se = destination(T, 90, 200), ne = destination(se, 0, 50), nw = destination(T, 0, 50);
    expect(longestSideAngle([sw, se, ne, nw])).toBe(90);
    expect(longestSideAngle([sw, nw, destination(nw, 90, 20), destination(sw, 90, 20)])).toBe(0);
  });
  it("caps speeds at the chosen drone's own top speed", () => {
    const p = plan3();
    p.settings.speedMps = 9;
    p.items[0].speedMps = 40;
    p.items[1].speedMps = 0;
    capSpeeds(p);
    expect(p.settings.speedMps).toBe(9); // no 3 m/s cap any more
    expect(p.items[0].speedMps).toBe(15); // Mavic Air 2: DJI's 15 m/s stick limit
    expect(p.items[1].speedMps).toBe(0.5);
    p.drone = "MINI_SE";
    capSpeeds(p);
    expect(p.settings.speedMps).toBe(9);
    expect(p.items[0].speedMps).toBe(13); // Mini SE's Sport mode
  });
  it("fits photo sizes to the drone", () => {
    const p = plan3();
    (p.items[1] as GridItem).photoWidthPx = 8000;
    fitPhotoSizes(p, [4000]);
    expect((p.items[1] as GridItem).photoWidthPx).toBe(4000);
  });
  it("planFromJson refuses junk", () => {
    expect(planFromJson(null)).toBeNull();
    expect(planFromJson("{")).toBeNull();
    expect(planFromJson('{"a":1}')).toBeNull();
    expect(planFromJson(JSON.stringify(defaultPlan()))?.name).toBe("New mission");
  });
});

describe("Store", () => {
  it("change, undo and redo", () => {
    const s = new Store();
    const events: string[] = [];
    s.on((k, src) => events.push(`${k}:${src}`));
    s.change((p) => { p.name = "One"; }, "panel");
    s.change((p) => { p.name = "Two"; }, "panel");
    expect(s.dirty).toBe(true);
    expect(events).toContain("plan:panel");
    s.undo();
    expect(s.plan.name).toBe("One");
    s.undo();
    expect(s.plan.name).toBe("New mission");
    s.redo();
    expect(s.plan.name).toBe("One");
  });
  it("coalesces a slider drag into one undo step", () => {
    const s = new Store();
    for (let i = 0; i < 10; i++) s.change((p) => { p.settings.maxLegM = 50 + i; }, "panel", "maxleg");
    expect(s.undoStack.depth).toBe(1);
    s.undo();
    expect(s.plan.settings.maxLegM).toBe(95);
  });
  it("drops a selection whose item was removed", () => {
    const s = new Store();
    s.replace(plan3(), null, false);
    const id = s.plan.items[0].id;
    s.select(id, 1);
    s.change((p) => removeItem(p, id));
    expect(s.selection).toEqual({ itemId: null, point: null });
  });
  it("drops a selected point that no longer exists", () => {
    const s = new Store();
    s.replace(plan3(), null, false);
    const id = s.plan.items[0].id;
    s.select(id, 1);
    s.change((p) => { const w = p.items[0]; if (w.type === "waypoints") w.points.pop(); });
    expect(s.selection).toEqual({ itemId: id, point: null });
  });
});

describe("compute", () => {
  it("more trees means more photos, closer together", () => {
    const p = plan3();
    const g = p.items[1] as GridItem;
    const open = gridStats({ ...g, treeDensityPct: 0 }, p.drone);
    const dense = gridStats({ ...g, treeDensityPct: 100 }, p.drone);
    expect(open.photos).toBeGreaterThan(0);
    expect(dense.photos!).toBeGreaterThan(open.photos!);
    expect(dense.photoSpacingM).toBeLessThan(open.photoSpacingM);
    expect(dense.lineSpacingM).toBeLessThan(open.lineSpacingM);
    expect(dense.front).toBe(90);
    expect(dense.side).toBe(85);
    expect(open.areaM2).toBeGreaterThan(9000);
  });
  it("whole mission without ground heights", () => {
    const p = plan3();
    const c = computeMission(p, null, []);
    expect(c.error).toBeNull();
    expect(c.route.length).toBeGreaterThan(10);
    expect(c.est.photos).toBeGreaterThan(0);
    expect(c.elevKnown).toBe(false);
    // Terrain follow is on by default and no heights are known: a problem (red) says so.
    expect(c.warnings.some((w) => w.level === "danger" && /ground heights/.test(w.text))).toBe(true);
  });
  it("reports a route that can't be built instead of throwing", () => {
    const p = plan3();
    const g = p.items[1] as GridItem;
    g.polygon = g.polygon.map((q) => ({ lat: T.lat + (q.lat - T.lat) * 400, lon: T.lon + (q.lon - T.lon) * 400 }));
    g.aglM = 5;
    const c = computeMission(p, null, []);
    expect(c.error).toMatch(/more than/);
    expect(c.warnings[0].level).toBe("danger");
  });
});

describe("obstacles in the computed mission", () => {
  it("flags a power line across the route, and an override turns it into a note", async () => {
    const { computeMission } = await import("../src/ui/compute");
    const { defaultPlan, newItem } = await import("../src/core/missionFile");
    const { destination } = await import("../src/core/geo");
    const T = { lat: 38.906, lon: -120.838 };
    const p = defaultPlan();
    p.takeoff = T;
    const path = newItem("waypoints", T, p.drone);
    if (path.type !== "waypoints") throw new Error("waypoints expected");
    path.points = [destination(T, 0, 20), destination(T, 0, 80)];
    path.aglM = 20;
    p.items = [path];
    const mid = destination(T, 0, 50);
    const line = {
      id: "osm:way/9", source: "osm" as const, kind: "powerline" as const, name: "Power line", heightM: 25, heightKnown: false,
      geometry: { type: "line" as const, pts: [destination(mid, 90, 200), destination(mid, 270, 200)] },
    };
    const flat = () => 800;
    const c = computeMission(p, flat, [], [], [line]);
    expect(c.conflicts.length).toBe(1);
    expect(c.warnings.some((w) => w.level === "danger" && /power line/i.test(w.text))).toBe(true);
    p.settings.ignoredObstacles = ["osm:way/9"];
    const c2 = computeMission(p, flat, [], [], [line]);
    expect(c2.warnings.some((w) => w.level === "danger" && /power line/i.test(w.text))).toBe(false);
    expect(c2.warnings.some((w) => w.level === "info" && /override/i.test(w.text))).toBe(true);
  });
});
