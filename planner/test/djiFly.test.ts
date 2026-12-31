import { describe, it, expect } from "vitest";
import { DOMParser } from "@xmldom/xmldom";
import JSZip from "jszip";
import { importKmz } from "../src/core/kml";
import { buildWpml } from "../src/core/wpml";
import { DJI_FLY_DRONES, DJI_FLY_MAX_POINTS, djiFlyDrone, djiFlyLossReport, djiFlyParts, exportDjiFly, tooQuickPhotos } from "../src/core/djiFly";
import type { Plan, RouteWaypoint, WaypointsItem } from "../src/core/types";

const parser = new DOMParser({ onError: () => {} });
const plan: Plan = {
  name: "Field", drone: "MAVIC_AIR_2", takeoff: { lat: 39.9995, lon: -105 },
  settings: { speedMps: 5, terrainFollow: true, elevationSource: "x", finishAction: "returnHome", maxLegM: 95 },
  items: [],
};
const w = (index: number, o: Partial<RouteWaypoint> = {}): RouteWaypoint => ({
  index, lat: 40 + index * 0.0001, lon: -105, aglM: 40, altM: 40, groundM: 1600, speedMps: 5, headingDeg: null, gimbalPitchDeg: -90,
  actions: [{ type: "photo" }], item: 0, ...o,
});
const route = (n: number) => Array.from({ length: n }, (_, i) => w(i));
const unzip = async (bytes: Uint8Array) => {
  const z = await JSZip.loadAsync(bytes);
  return { names: Object.keys(z.files).sort(), wl: await z.file("wpmz/waylines.wpml")?.async("string"), tpl: await z.file("wpmz/template.kml")?.async("string") };
};

describe("DJI Fly waypoint export", () => {
  it("writes DJI Fly's namespace, author, drone code 68, action ids from 1 and no takeoff safety height", async () => {
    const out = await exportDjiFly(plan, route(3), "MINI_4_PRO", 1700000000000);
    expect(out.zipped).toBe(false);
    const f = await unzip(out.bytes);
    expect(f.names).toEqual(expect.arrayContaining(["wpmz/template.kml", "wpmz/waylines.wpml"]));
    for (const x of [f.wl!, f.tpl!]) {
      expect(x).toContain('xmlns:wpml="http://www.uav.com/wpmz/1.0.2"');
      expect(x).toContain("<wpml:author>fly</wpml:author>");
      expect(x).toContain("<wpml:droneEnumValue>68</wpml:droneEnumValue><wpml:droneSubEnumValue>0</wpml:droneSubEnumValue>");
      expect(x).not.toContain("takeOffSecurityHeight");
      expect(x).not.toContain("www.dji.com");
    }
    expect(f.wl).toContain("<wpml:actionId>1</wpml:actionId><wpml:actionActuatorFunc>gimbalRotate");
    expect(f.wl).not.toContain("<wpml:actionId>0</wpml:actionId>");
    expect(f.wl).toContain("<wpml:executeHeightMode>relativeToStartPoint</wpml:executeHeightMode>");
    expect(f.wl).toContain("<wpml:waypointSpeed>5</wpml:waypointSpeed>"); // not held to the phone app's 3 m/s
  });

  it("reads back through the planner's own importer with the same spots and heights", async () => {
    const r = [w(0, { altM: 31.5 }), w(1, { altM: 42, headingDeg: 270, gimbalPitchDeg: -45 })];
    const res = await importKmz((await exportDjiFly(plan, r, "AIR_3S")).bytes, parser);
    const it0 = res.items[0] as WaypointsItem;
    expect(it0.points.map((p) => [p.lat, p.lon, p.aglM ?? it0.aglM])).toEqual([[40, -105, 31.5], [40.0001, -105, 42]]);
    expect(it0.points[1].headingDeg).toBe(270);
    expect(res.heightRef).toBe("aboveTakeoff");
  });

  it("leaves the interchange export as it was", () => {
    const { waylines } = buildWpml(plan, route(2), 1700000000000);
    expect(waylines).toContain('xmlns:wpml="http://www.dji.com/wpmz/1.0.2"');
    expect(waylines).toContain("<wpml:takeOffSecurityHeight>20</wpml:takeOffSecurityHeight>");
    expect(waylines).toContain("<wpml:actionId>0</wpml:actionId>");
    expect(waylines).toContain("<wpml:waypointSpeed>5</wpml:waypointSpeed>");
    expect(waylines).not.toContain("droneEnumValue");
  });

  it("splits over 200 spots into joined parts with no photo taken twice", async () => {
    const r = route(450);
    const parts = djiFlyParts(r);
    expect(parts.map((p) => p.length)).toEqual([200, 200, 52]);
    for (const p of parts) expect(p.map((x) => x.index)).toEqual(p.map((_, i) => i));
    expect(parts[1][0].lat).toBe(parts[0][199].lat);
    expect(parts[1][0].actions).toEqual([]);
    expect(parts.flat().filter((x) => x.actions.length).length).toBe(450);
    expect(djiFlyParts(route(DJI_FLY_MAX_POINTS))).toHaveLength(1);
    const out = await exportDjiFly(plan, r, "MAVIC_3");
    expect(out).toMatchObject({ zipped: true, parts: 3 });
    const z = await JSZip.loadAsync(out.bytes);
    expect(Object.keys(z.files).sort()).toEqual(["part 1 of 3.kmz", "part 2 of 3.kmz", "part 3 of 3.kmz"]);
    const inner = await unzip(await z.file("part 3 of 3.kmz")!.async("uint8array"));
    expect((inner.wl!.match(/<Placemark>/g) ?? []).length).toBe(52);
  });

  it("refuses the Mini 4K and Mini 2 SE, which have no waypoints in DJI Fly", async () => {
    expect(djiFlyDrone("MINI_4K").waypoints).toBe(false);
    await expect(exportDjiFly(plan, route(3), "MINI_4K")).rejects.toThrow(/no waypoint flights/);
    expect(DJI_FLY_DRONES.filter((d) => d.waypoints).map((d) => d.id)).toEqual(["MINI_4_PRO", "MINI_5_PRO", "AIR_3", "AIR_3S", "MAVIC_3", "MAVIC_4_PRO"]);
  });

  it("says what the file can't carry", () => {
    const r = [w(0), w(1, { altM: 130 }), w(2, { speedMps: 3 })];
    const text = djiFlyLossReport(plan, r, djiFlyDrone("AIR_3")).map((n) => n.text).join("\n");
    expect(text).toMatch(/above the takeoff point/);
    expect(text).toMatch(/doesn't follow the ground/);
    expect(text).toMatch(/1 spot is higher than 120 m/);
    expect(text).toMatch(/2 different speeds/);
    expect(text).toMatch(/power line bypass/);
    expect(text).toMatch(/Nobody has reported it for the Air 3/);
    expect(djiFlyLossReport(plan, r, djiFlyDrone("MINI_4_PRO")).map((n) => n.text).join("\n")).not.toMatch(/Nobody has reported/);
  });

  it("counts photos that come sooner than the drone's shortest gap", () => {
    // spots 11 m apart at 5 m/s = 2.2 s; at 20 m/s = 0.55 s
    expect(tooQuickPhotos(route(4), 5, 1)).toBe(0);
    expect(tooQuickPhotos(route(4), 20, 1)).toBe(3);
    expect(tooQuickPhotos([w(0, { actions: [{ type: "photo" }, { type: "hover", seconds: 2 }] }), w(1)], 20, 1)).toBe(0);
  });
});
