import { describe, it, expect } from "vitest";
import { generateItem, generateRoute, splitLongLegs, orbitGimbalDeg } from "../src/core/generate";
import { footprintM, spacingM } from "../src/core/camera";
import { newItem, defaultPlan } from "../src/core/missionFile";
import { bearingDeg, destination, distanceM, fromLocal, pointInPolygon, toLocal, normDeg, type XY } from "../src/core/geo";
import type { FacadeItem, GridItem, LatLon, OrbitItem, RawWaypoint, WaypointsItem } from "../src/core/types";

const O: LatLon = { lat: 38.9, lon: -120.84 };

function grid(over: Partial<GridItem> = {}): GridItem {
  return { ...(newItem("grid", O, "MAVIC_AIR_2") as GridItem), ...over };
}

// L shape: 200 x 200 square with the north-east 100 x 100 quarter cut out.
const L_XY: XY[] = [{ x: 0, y: 0 }, { x: 200, y: 0 }, { x: 200, y: 100 }, { x: 100, y: 100 }, { x: 100, y: 200 }, { x: 0, y: 200 }];
const L = L_XY.map((q) => fromLocal(O, q));

function distToSeg(p: XY, a: XY, b: XY): number {
  const dx = b.x - a.x, dy = b.y - a.y;
  const t = Math.max(0, Math.min(1, ((p.x - a.x) * dx + (p.y - a.y) * dy) / (dx * dx + dy * dy)));
  return Math.hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy));
}
function distToPoly(p: XY, poly: XY[]): number {
  let m = Infinity;
  for (let i = 0; i < poly.length; i++) m = Math.min(m, distToSeg(p, poly[i], poly[(i + 1) % poly.length]));
  return m;
}
const photos = (w: RawWaypoint[]) => w.filter((x) => x.actions.some((a) => a.type === "photo")).length;

describe("waypoints item", () => {
  it("makes one spot per point with defaults", () => {
    const item: WaypointsItem = {
      id: "w", name: "P", type: "waypoints", aglM: 50, speedMps: 3, gimbalPitchDeg: -45,
      points: [{ lat: O.lat, lon: O.lon }, { lat: O.lat + 0.001, lon: O.lon, aglM: 70, headingDeg: 90, actions: [{ type: "hover", seconds: 5 }] }],
    };
    const w = generateItem(item, "MAVIC_AIR_2", 3);
    expect(w).toHaveLength(2);
    expect(w[0]).toMatchObject({ aglM: 50, headingDeg: null, gimbalPitchDeg: -45, actions: [], item: 3 });
    expect(w[1]).toMatchObject({ aglM: 70, headingDeg: 90, actions: [{ type: "hover", seconds: 5 }] });
  });
});

describe("grid", () => {
  it("covers a 100 m square with photos heading along the lines", () => {
    const w = generateItem(grid(), "MAVIC_AIR_2", 0);
    expect(w.length).toBeGreaterThan(4);
    for (const p of w) {
      expect([0, 180]).toContain(Math.round(p.headingDeg as number));
      expect(p.gimbalPitchDeg).toBe(-90);
      expect(p.actions).toEqual([{ type: "photo" }]);
    }
  });

  it("serpentine: consecutive lines run opposite ways", () => {
    const w = generateItem(grid({ marginM: 0 }), "MAVIC_AIR_2", 0);
    const headings = [...new Set(w.map((p) => Math.round(p.headingDeg as number)))];
    expect(headings.sort()).toEqual([0, 180]);
    expect(Math.round(w[0].headingDeg as number)).toBe(0);
    expect(Math.round(w[w.length - 1].headingDeg as number)).toBe(180);
  });

  it("more tree density means more photos", () => {
    const open = photos(generateItem(grid({ treeDensityPct: 0 }), "MAVIC_AIR_2", 0));
    const dense = photos(generateItem(grid({ treeDensityPct: 100 }), "MAVIC_AIR_2", 0));
    expect(dense).toBeGreaterThan(open * 1.5);
  });

  it("concave L-shaped polygon: stays inside (+margin) and every inside spot is in some photo", () => {
    const item = grid({ polygon: L, aglM: 40, marginM: 5, angleDeg: 0 });
    const w = generateItem(item, "MAVIC_AIR_2", 0);
    for (const p of w) {
      const q = toLocal(O, p);
      const inside = pointInPolygon(p, L);
      if (!inside) expect(distToPoly(q, L_XY)).toBeLessThanOrEqual(5 + 0.5);
    }
    // No photo lands in the cut-out corner beyond the margin.
    expect(w.some((p) => { const q = toLocal(O, p); return q.x > 106 && q.y > 106; })).toBe(false);
    const fp = footprintM(40, "MAVIC_AIR_2");
    const pts = w.map((p) => toLocal(O, p));
    for (let x = 2; x < 200; x += 7) {
      for (let y = 2; y < 200; y += 7) {
        const s = fromLocal(O, { x, y });
        if (!pointInPolygon(s, L)) continue;
        const covered = pts.some((q) => Math.abs(q.x - x) <= fp.widthM / 2 && Math.abs(q.y - y) <= fp.heightM / 2);
        expect(covered).toBe(true);
      }
    }
  });

  it("lines are lineSpacing apart", () => {
    const item = grid({ marginM: 0 });
    const w = generateItem(item, "MAVIC_AIR_2", 0);
    const xs = [...new Set(w.map((p) => Math.round(toLocal(O, p).x * 10) / 10))].sort((a, b) => a - b);
    const { lineSpacingM } = spacingM(60, "MAVIC_AIR_2", 75, 65, 0);
    for (let i = 1; i < xs.length; i++) expect(xs[i] - xs[i - 1]).toBeCloseTo(lineSpacingM, 0);
  });

  it("angled lines run at angleDeg", () => {
    const w = generateItem(grid({ angleDeg: 30, marginM: 0 }), "MAVIC_AIR_2", 0);
    expect([30, 210]).toContain(Math.round(w[0].headingDeg as number));
    expect(Math.round(bearingDeg(w[0], w[1]))).toBe(30);
  });

  it("crosshatch roughly doubles the photos and adds 90-degree lines", () => {
    const one = generateItem(grid(), "MAVIC_AIR_2", 0);
    const two = generateItem(grid({ crosshatch: true }), "MAVIC_AIR_2", 0);
    expect(two.length / one.length).toBeGreaterThan(1.6);
    expect(two.length / one.length).toBeLessThan(2.4);
    const hs = new Set(two.map((p) => Math.round(p.headingDeg as number)));
    expect(hs.has(90) || hs.has(270)).toBe(true);
  });

  // U shape opening north: 300 x 300 with a 100 m wide, 200 m deep notch cut from the top middle.
  const U_XY: XY[] = [
    { x: 0, y: 0 }, { x: 300, y: 0 }, { x: 300, y: 300 }, { x: 200, y: 300 },
    { x: 200, y: 100 }, { x: 100, y: 100 }, { x: 100, y: 300 }, { x: 0, y: 300 },
  ];
  const U = U_XY.map((q) => fromLocal(O, q));
  const legs = (w: RawWaypoint[]) => w.slice(1).map((p, i) => distanceM(w[i], p));

  /** Splits a one-pass grid route into its lines: a new line starts wherever the heading changes or a leg leaves the line. */
  function splitLines(w: RawWaypoint[]): RawWaypoint[][] {
    const out: RawWaypoint[][] = [[w[0]]];
    for (let i = 1; i < w.length; i++) {
      const h = w[i].headingDeg as number;
      const along = Math.abs(((bearingDeg(w[i - 1], w[i]) - h + 540) % 360) - 180) < 1;
      if (h === w[i - 1].headingDeg && along) out[out.length - 1].push(w[i]);
      else out.push([w[i]]);
    }
    return out;
  }

  it("U-shaped polygon: lines flown in the directions that keep the legs between them short", () => {
    const angleDeg = 75;
    const item = grid({ polygon: U, aglM: 40, marginM: 0, angleDeg });
    const w = generateItem(item, "MAVIC_AIR_2", 0);
    const { photoSpacingM, lineSpacingM } = spacingM(40, "MAVIC_AIR_2", item.frontOverlapPct, item.sideOverlapPct, 0);
    const lines = splitLines(w);
    // Every line's photos are still photo spacing apart, apart from hops across the notch.
    expect(lines.flatMap((l) => legs(l)).filter((d) => d <= photoSpacingM + 0.5).length).toBeGreaterThan(w.length * 0.8);
    // Between lines: never longer than a line spacing and a notch depth.
    const between = lines.slice(1).map((l, i) => distanceM(lines[i][lines[i].length - 1], l[0]));
    for (const d of between) expect(d).toBeLessThanOrEqual(1.5 * lineSpacingM + 200);
    // The old fixed order (even lines forward along angleDeg, odd lines back) flew the same lines with longer legs between them.
    const ends = lines.map((l) => (Math.round(l[0].headingDeg as number) === angleDeg ? [l[0], l[l.length - 1]] : [l[l.length - 1], l[0]]));
    const fixed = ends.map((e, i) => (i % 2 ? [e[1], e[0]] : e));
    const fixedBetween = fixed.slice(1).map((e, i) => distanceM(fixed[i][1], e[0]));
    const sum = (a: number[]) => a.reduce((x, y) => x + y, 0);
    expect(sum(between)).toBeLessThan(sum(fixedBetween) - 50);
    expect(Math.max(...between)).toBeLessThan(Math.max(...fixedBetween));
  });

  it("crosshatch: the second pass starts near where the first ended", () => {
    const item = grid({ crosshatch: true });
    const w = generateItem(item, "MAVIC_AIR_2", 0);
    const { photoSpacingM, lineSpacingM } = spacingM(item.aglM, "MAVIC_AIR_2", item.frontOverlapPct, item.sideOverlapPct, 0);
    const k = w.findIndex((p) => [90, 270].includes(Math.round(p.headingDeg as number)));
    expect(k).toBeGreaterThan(0);
    expect(distanceM(w[k - 1], w[k])).toBeLessThanOrEqual(1.5 * Math.max(lineSpacingM, photoSpacingM));
  });

  it("first line starts at the end nearest the takeoff", () => {
    const north = destination(O, 0, 500);
    const w = generateItem(grid({ marginM: 0 }), "MAVIC_AIR_2", 0, north);
    expect(Math.round(w[0].headingDeg as number)).toBe(180);
    const south = destination(O, 180, 500);
    const v = generateItem(grid({ marginM: 0 }), "MAVIC_AIR_2", 0, south);
    expect(Math.round(v[0].headingDeg as number)).toBe(0);
  });

  it("refuses absurd photo counts with a plain message", () => {
    const big = [{ x: -5000, y: -5000 }, { x: 5000, y: -5000 }, { x: 5000, y: 5000 }, { x: -5000, y: 5000 }].map((q) => fromLocal(O, q));
    expect(() => generateItem(grid({ polygon: big, aglM: 20 }), "MAVIC_AIR_2", 0)).toThrow(/more than 5000/);
  });
});

describe("orbit", () => {
  const orbit = (): OrbitItem => ({ ...(newItem("orbit", O, "MAVIC_AIR_2") as OrbitItem), radiusM: 30, points: 8, aglM: 40, targetHeightM: 10, startAngleDeg: 0 });

  it("spots sit on the circle, heading at the centre", () => {
    const w = generateItem(orbit(), "MAVIC_AIR_2", 0);
    expect(w).toHaveLength(8);
    for (const p of w) {
      expect(distanceM(O, p)).toBeCloseTo(30, 1);
      const toCentre = bearingDeg(p, O);
      const diff = Math.abs(((p.headingDeg as number) - toCentre + 540) % 360 - 180);
      expect(diff).toBeLessThan(0.5);
    }
    // starts due north of the centre, clockwise goes east next
    expect(Math.round(bearingDeg(O, w[0])) % 360).toBe(0);
    expect(Math.round(bearingDeg(O, w[1]))).toBe(45);
  });

  it("counter-clockwise goes west next", () => {
    const w = generateItem({ ...orbit(), clockwise: false }, "MAVIC_AIR_2", 0);
    expect(Math.round(bearingDeg(O, w[1]))).toBe(315);
  });

  it("auto gimbal aims at the target top", () => {
    const w = generateItem(orbit(), "MAVIC_AIR_2", 0);
    const expected = -(Math.atan2(30, 30) * 180) / Math.PI; // 40 m up, 10 m target, 30 m out = -45
    expect(w[0].gimbalPitchDeg).toBeCloseTo(expected, 6);
    expect(orbitGimbalDeg(5, 20, 30)).toBe(0); // below the target top: level, never up
    expect(orbitGimbalDeg(100, 0, 0)).toBe(-90);
    const manual = generateItem({ ...orbit(), autoGimbal: false, gimbalPitchDeg: -20 }, "MAVIC_AIR_2", 0);
    expect(manual[0].gimbalPitchDeg).toBe(-20);
  });
});

describe("facade", () => {
  // Wall runs west -> east, so walking start->end the wall is on the right (south); the drone stands north.
  const facade = (): FacadeItem => ({ ...(newItem("facade", O, "MAVIC_AIR_2") as FacadeItem), distanceM: 15, minAglM: 5, maxAglM: 30 });

  it("stands distanceM to the left of the wall and faces it", () => {
    const f = facade();
    const w = generateItem(f, "MAVIC_AIR_2", 0);
    const wallBearing = bearingDeg(f.start, f.end);
    for (const p of w) {
      expect(normDeg(p.headingDeg as number)).toBeCloseTo(normDeg(wallBearing + 90), 1);
      expect(p.gimbalPitchDeg).toBe(0);
      // Walking 15 m along the heading reaches the wall line (lat of the wall).
      const hit = destination(p, p.headingDeg as number, 15);
      const q = toLocal(f.start, hit);
      expect(Math.abs(q.y - toLocal(f.start, f.end).y * (q.x / toLocal(f.start, f.end).x))).toBeLessThan(0.5);
    }
    // west->east wall: the drone is north of it
    expect(toLocal(O, w[0]).y).toBeCloseTo(15, 0);
  });

  it("rows climb from min to max, serpentine", () => {
    const w = generateItem(facade(), "MAVIC_AIR_2", 0);
    for (let i = 1; i < w.length; i++) expect(w[i].aglM).toBeGreaterThanOrEqual(w[i - 1].aglM);
    expect(w[0].aglM).toBe(5);
    expect(w[w.length - 1].aglM).toBe(30);
    const rows = [...new Set(w.map((p) => p.aglM))];
    expect(rows.length).toBeGreaterThan(1);
    const perRow = w.length / rows.length;
    // second row starts where the first ended
    expect(distanceM(w[perRow - 1], w[perRow])).toBeLessThan(0.01);
    const vstep = footprintM(15, "MAVIC_AIR_2").heightM * 0.4;
    expect(rows[1] - rows[0]).toBeLessThanOrEqual(vstep + 1e-9);
  });
});

describe("splitLongLegs", () => {
  const wp = (p: LatLon, aglM: number): RawWaypoint => ({ ...p, aglM, speedMps: 3, headingDeg: 45, gimbalPitchDeg: -90, actions: [{ type: "photo" }], item: 2 });

  it("leaves no leg longer than the limit, including from takeoff", () => {
    const a = destination(O, 90, 250);
    const b = destination(a, 0, 330);
    const out = splitLongLegs([wp(a, 40), wp(b, 80)], 95, O);
    let prev: LatLon = O;
    for (const p of out) { expect(distanceM(prev, p)).toBeLessThanOrEqual(95); prev = p; }
    expect(out.length).toBe(2 + 1 + 3 + 1); // 250 m -> 3 legs, 330 m -> 4 legs
    const plain = out.filter((p) => p.actions.length === 0);
    expect(plain).toHaveLength(out.length - 2);
    // takeoff leg spots use the first spot's height; later ones blend
    expect(out[0].aglM).toBe(40);
    expect(out[1].aglM).toBe(40);
    const mids = out.slice(3, 6);
    expect(mids.map((m) => m.aglM)).toEqual([50, 60, 70]);
    expect(mids[1]).toMatchObject({ headingDeg: 45, speedMps: 3, item: 2, actions: [] });
  });

  it("does nothing to short legs", () => {
    const a = destination(O, 90, 50);
    expect(splitLongLegs([wp(a, 40)], 95, O)).toHaveLength(1);
  });
});

describe("generateRoute", () => {
  it("joins items, caps speed and splits from takeoff", () => {
    const plan = defaultPlan();
    plan.takeoff = destination(O, 180, 300);
    const g = grid({ speedMps: 40 });
    plan.items = [g, newItem("orbit", destination(O, 0, 200), "MAVIC_AIR_2")];
    const r = generateRoute(plan);
    expect(r.every((w) => w.speedMps <= 15)).toBe(true); // Mavic Air 2: DJI's 15 m/s stick limit
    expect(r.some((w) => w.speedMps === 15)).toBe(true);
    let prev: LatLon = plan.takeoff;
    for (const p of r) { expect(distanceM(prev, p)).toBeLessThanOrEqual(95); prev = p; }
    expect(r.some((w) => w.item === 1)).toBe(true);
    expect(r[r.length - 1].item).toBe(1);
  });
});
