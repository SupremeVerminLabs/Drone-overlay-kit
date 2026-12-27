// KML export and re-import of the Dronelink-style shapes: the newer shapes come back whole, the extra orbit, grid and
// facade settings come back on their older shapes. Synthetic places only.
import { describe, it, expect } from "vitest";
import { DOMParser } from "@xmldom/xmldom";
import { exportKml, importKml } from "../src/core/kml";
import { defaultPlan, newItem } from "../src/core/missionFile";
import { generateRoute } from "../src/core/generate";
import { applyHeights } from "../src/core/heights";
import { destination, distanceM } from "../src/core/geo";
import type { CorridorItem, FacadeItem, GridItem, InspectionItem, OrbitItem, PanoramaItem, Plan } from "../src/core/types";

const parser = new DOMParser({ onError: () => {} });
const O = { lat: 38.9, lon: -120.84 };

function plan(): Plan {
  const p = defaultPlan();
  p.takeoff = destination(O, 180, 60);
  const c = newItem("corridor", O, p.drone) as CorridorItem;
  c.passes = 3;
  const pa = newItem("panorama", destination(O, 90, 90), p.drone) as PanoramaItem;
  pa.kind = "180";
  const ins = newItem("inspection", destination(O, 0, 70), p.drone) as InspectionItem;
  ins.points[0].shots.push({ headingDeg: 200, gimbalPitchDeg: -40 });
  const o = newItem("orbit", destination(O, 270, 120), p.drone) as OrbitItem;
  Object.assign(o, { laps: 3, arcDeg: 120, endAglM: 60 });
  const g = newItem("grid", destination(O, 0, 200), p.drone) as GridItem;
  Object.assign(g, { obliqueDeg: 30, obliquePasses: "four" });
  const f = newItem("facade", destination(O, 180, 150), p.drone) as FacadeItem;
  const fc = destination(O, 180, 150);
  Object.assign(f, { shape: "circle", center: fc, radiusM: 7, start: destination(fc, 270, 7), end: destination(fc, 90, 7) });
  p.items = [c, pa, ins, o, g, f];
  return p;
}

describe("KML round trip of the new shapes", () => {
  it("comes back with the same shapes and settings", () => {
    const p = plan();
    const route = applyHeights(generateRoute(p), p.takeoff, null, false);
    const back = importKml(exportKml(p, route), parser);
    expect(back.items.map((x) => x.type)).toEqual(["corridor", "panorama", "inspection", "orbit", "grid", "facade"]);
    expect(back.items[0]).toMatchObject({ passes: 3, widthM: 40 });
    expect((back.items[0] as CorridorItem).path).toHaveLength(2);
    expect(back.items[1]).toMatchObject({ kind: "180" });
    expect((back.items[2] as InspectionItem).points[0].shots).toHaveLength(2);
    expect(back.items[3]).toMatchObject({ laps: 3, arcDeg: 120, endAglM: 60 });
    expect(back.items[4]).toMatchObject({ obliqueDeg: 30, obliquePasses: "four" });
    const f = back.items[5] as FacadeItem;
    expect(f.shape).toBe("circle");
    expect(f.radiusM!).toBeCloseTo(7, 0);
    expect(distanceM(f.center!, destination(O, 180, 150))).toBeLessThan(1);
    // The same route either way.
    const again = generateRoute({ ...p, items: back.items });
    expect(again).toHaveLength(generateRoute(p).length);
  });
});
