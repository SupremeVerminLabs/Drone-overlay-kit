import { describe, it, expect } from "vitest";
import { DOMParser } from "@xmldom/xmldom";
import JSZip from "jszip";
import { importKmz } from "../src/core/kml";
import { buildWpml, exportWpmlKmz, importWpml, isWpmlEntry, WPML_EXPORT_WARNING } from "../src/core/wpml";
import type { GridItem, Plan, RouteWaypoint, WaypointsItem } from "../src/core/types";

const parser = new DOMParser({ onError: () => {} });

// Small synthetic WPML files in the layout DJI Fly / Pilot 2 write (namespace version 1.0.6 on purpose: any 1.0.x reads).
const NS = 'xmlns="http://www.opengis.net/kml/2.2" xmlns:wpml="http://www.dji.com/wpmz/1.0.6"';
const group = (id: number, idx: number, actions: string, trigger = "reachPoint", end = idx) =>
  `<wpml:actionGroup><wpml:actionGroupId>${id}</wpml:actionGroupId><wpml:actionGroupStartIndex>${idx}</wpml:actionGroupStartIndex><wpml:actionGroupEndIndex>${end}</wpml:actionGroupEndIndex><wpml:actionGroupMode>sequence</wpml:actionGroupMode><wpml:actionTrigger><wpml:actionTriggerType>${trigger}</wpml:actionTriggerType></wpml:actionTrigger>${actions}</wpml:actionGroup>`;
const act = (func: string, params = "") => `<wpml:action><wpml:actionId>0</wpml:actionId><wpml:actionActuatorFunc>${func}</wpml:actionActuatorFunc><wpml:actionActuatorFuncParam>${params}</wpml:actionActuatorFuncParam></wpml:action>`;
const heading = (mode: string, angle?: number, poi?: string) =>
  `<wpml:waypointHeadingParam><wpml:waypointHeadingMode>${mode}</wpml:waypointHeadingMode>${angle === undefined ? "" : `<wpml:waypointHeadingAngle>${angle}</wpml:waypointHeadingAngle>`}${poi ? `<wpml:waypointPoiPoint>${poi}</wpml:waypointPoiPoint>` : ""}</wpml:waypointHeadingParam>`;
const config = `<wpml:missionConfig><wpml:flyToWaylineMode>safely</wpml:flyToWaylineMode><wpml:finishAction>goHome</wpml:finishAction><wpml:takeOffRefPoint>39.9995,-105.0005,1600</wpml:takeOffRefPoint><wpml:droneInfo><wpml:droneEnumValue>68</wpml:droneEnumValue></wpml:droneInfo></wpml:missionConfig>`;

const waylines = `<?xml version="1.0" encoding="UTF-8"?>
<kml ${NS}><Document>${config}
<Folder><wpml:templateId>0</wpml:templateId><wpml:executeHeightMode>relativeToStartPoint</wpml:executeHeightMode><wpml:waylineId>0</wpml:waylineId><wpml:autoFlightSpeed>20</wpml:autoFlightSpeed>
<Placemark><Point><coordinates>-105.0,40.0</coordinates></Point><wpml:index>0</wpml:index><wpml:executeHeight>40</wpml:executeHeight><wpml:waypointSpeed>20</wpml:waypointSpeed>${heading("followWayline", 0)}<wpml:waypointTurnParam><wpml:waypointTurnMode>toPointAndPassWithContinuityCurvature</wpml:waypointTurnMode></wpml:waypointTurnParam>
${group(0, 0, act("gimbalRotate", "<wpml:gimbalPitchRotateEnable>1</wpml:gimbalPitchRotateEnable><wpml:gimbalPitchRotateAngle>-60</wpml:gimbalPitchRotateAngle>") + act("takePhoto") + act("zoom", "<wpml:focalLength>48</wpml:focalLength>"))}</Placemark>
<Placemark><Point><coordinates>-105.0,40.0005</coordinates></Point><wpml:index>2</wpml:index><wpml:executeHeight>55.5</wpml:executeHeight><wpml:waypointSpeed>20</wpml:waypointSpeed>${heading("smoothTransition", -90)}
${group(2, 2, act("hover", "<wpml:hoverTime>4</wpml:hoverTime>") + act("stopRecord"))}</Placemark>
<Placemark><Point><coordinates>-105.0005,40.00025</coordinates></Point><wpml:index>1</wpml:index><wpml:executeHeight>40</wpml:executeHeight><wpml:waypointSpeed>20</wpml:waypointSpeed>${heading("followWayline")}
${group(1, 1, act("rotateYaw", "<wpml:aircraftHeading>-170</wpml:aircraftHeading><wpml:aircraftPathMode>clockwise</wpml:aircraftPathMode>") + act("startRecord"))}${group(5, 1, act("takePhoto"), "multipleDistance", 2)}</Placemark>
</Folder></Document></kml>`;

describe("DJI WPML import", () => {
  it("reads spots in wpml:index order with heights above takeoff, headings, gimbal and actions", () => {
    const res = importWpml(null, waylines, parser);
    expect(res.items).toHaveLength(1);
    const it0 = res.items[0] as WaypointsItem;
    expect(it0.points.map((p) => [p.lat, p.lon])).toEqual([[40, -105], [40.00025, -105.0005], [40.0005, -105]]);
    expect(it0.points.map((p) => p.aglM ?? it0.aglM)).toEqual([40, 40, 55.5]);
    expect(it0.points[0].headingDeg).toBeUndefined(); // followWayline = face the direction of travel
    expect(it0.points[1].headingDeg).toBe(190); // rotateYaw -170
    expect(it0.points[2].headingDeg).toBe(270); // smoothTransition -90
    expect(it0.points[0].gimbalPitchDeg ?? it0.gimbalPitchDeg).toBe(-60);
    expect(it0.points[0].actions).toEqual([{ type: "photo" }]);
    expect(it0.points[1].actions).toEqual([{ type: "videoStart" }]);
    expect(it0.points[2].actions).toEqual([{ type: "hover", seconds: 4 }, { type: "videoStop" }]);
    expect(it0.speedMps).toBe(15);
    expect(res.takeoff).toEqual({ lat: 39.9995, lon: -105.0005 });
    expect(res.heightRef).toBe("aboveTakeoff");
    const n = res.notes.join("\n");
    expect(n).toMatch(/Mavic Air 2 or Mini 2 can't fly the original file/);
    expect(n).toMatch(/above the takeoff point/);
    expect(n).toMatch(/zoom ×1/);
    expect(n).toMatch(/1 timed or distance-interval photo group was dropped/);
    expect(n).toMatch(/pass-through/);
    expect(n).toMatch(/goHome/);
    expect(n).toMatch(/model code 68/);
    expect(n).toMatch(/above the DroneSurvey app's 15 m\/s limit/);
  });

  it("prefers the template's above-ground heights over the waylines' ellipsoid heights", () => {
    const tpl = `<kml ${NS}><Document><Folder><wpml:templateType>waypoint</wpml:templateType><wpml:waylineCoordinateSysParam><wpml:coordinateMode>WGS84</wpml:coordinateMode><wpml:heightMode>aboveGroundLevel</wpml:heightMode></wpml:waylineCoordinateSysParam><wpml:gimbalPitchMode>usePointSetting</wpml:gimbalPitchMode>
      <Placemark><Point><coordinates>-105,40</coordinates></Point><wpml:index>0</wpml:index><wpml:height>35</wpml:height><wpml:gimbalPitchAngle>-70</wpml:gimbalPitchAngle></Placemark>
      <Placemark><Point><coordinates>-105,40.001</coordinates></Point><wpml:index>1</wpml:index><wpml:height>45</wpml:height><wpml:gimbalPitchAngle>-70</wpml:gimbalPitchAngle></Placemark></Folder></Document></kml>`;
    const wl = `<kml ${NS}><Document><Folder><wpml:executeHeightMode>WGS84</wpml:executeHeightMode>
      <Placemark><Point><coordinates>-105,40</coordinates></Point><wpml:index>0</wpml:index><wpml:executeHeight>1612</wpml:executeHeight></Placemark>
      <Placemark><Point><coordinates>-105,40.001</coordinates></Point><wpml:index>1</wpml:index><wpml:executeHeight>1630</wpml:executeHeight></Placemark></Folder></Document></kml>`;
    const res = importWpml(tpl, wl, parser);
    const it0 = res.items[0] as WaypointsItem;
    expect(it0.points.map((p) => p.aglM ?? it0.aglM)).toEqual([35, 45]);
    expect(it0.gimbalPitchDeg).toBe(-70);
    expect(res.heightRef).toBe("aboveGround");
  });

  it("can't convert sea-level heights on import: sets 50 m and says so", () => {
    const tpl = `<kml ${NS}><Document><Folder><wpml:waylineCoordinateSysParam><wpml:heightMode>EGM96</wpml:heightMode></wpml:waylineCoordinateSysParam>
      <Placemark><Point><coordinates>-105,40</coordinates></Point><wpml:index>0</wpml:index><wpml:height>1650</wpml:height></Placemark>
      <Placemark><Point><coordinates>-105,40.001</coordinates></Point><wpml:index>1</wpml:index><wpml:useGlobalHeight>1</wpml:useGlobalHeight></Placemark></Folder></Document></kml>`;
    const res = importWpml(tpl, null, parser);
    const it0 = res.items[0] as WaypointsItem;
    expect(it0.aglM).toBe(50);
    expect(res.notes.join("\n")).toMatch(/above sea level or the ellipsoid \(1650 to 1650 m\)/);
    expect(res.heightRef).toBeUndefined();
  });

  it("template: global height and heading, and point-of-interest headings become fixed bearings", () => {
    const tpl = `<kml ${NS}><Document><Folder><wpml:waylineCoordinateSysParam><wpml:heightMode>relativeToStartPoint</wpml:heightMode></wpml:waylineCoordinateSysParam><wpml:globalHeight>60</wpml:globalHeight><wpml:globalWaypointHeadingParam><wpml:waypointHeadingMode>followWayline</wpml:waypointHeadingMode></wpml:globalWaypointHeadingParam>
      <Placemark><Point><coordinates>-105,40</coordinates></Point><wpml:index>0</wpml:index><wpml:useGlobalHeight>1</wpml:useGlobalHeight><wpml:useGlobalHeadingParam>0</wpml:useGlobalHeadingParam>${heading("towardPOI", 0, "40.001,-105,0")}</Placemark>
      <Placemark><Point><coordinates>-105.001,40</coordinates></Point><wpml:index>1</wpml:index><wpml:useGlobalHeight>1</wpml:useGlobalHeight><wpml:useGlobalHeadingParam>1</wpml:useGlobalHeadingParam></Placemark></Folder></Document></kml>`;
    const it0 = importWpml(tpl, null, parser).items[0] as WaypointsItem;
    expect(it0.aglM).toBe(60);
    expect(it0.points[0].headingDeg).toBe(0); // POI due north
    expect(it0.points[1].headingDeg).toBeUndefined();
  });

  it("an area template with no generated waypoints becomes an area grid", () => {
    const tpl = `<kml ${NS}><Document><Folder><wpml:templateType>mapping2d</wpml:templateType><Placemark><Polygon><outerBoundaryIs><LinearRing><coordinates>-105,40,0 -104.999,40,0 -104.999,40.001,0 -105,40,0</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark></Folder></Document></kml>`;
    const res = importWpml(tpl, null, parser);
    expect(res.items).toHaveLength(1);
    expect((res.items[0] as GridItem).type).toBe("grid");
    expect((res.items[0] as GridItem).polygon).toHaveLength(3);
  });

  it("refuses a DOCTYPE", () => {
    expect(() => importWpml(`<!DOCTYPE x [<!ENTITY a "b">]><kml/>`, null, parser)).toThrow(/DOCTYPE/);
  });

  it("isWpmlEntry spots the two WPML files", () => {
    expect(isWpmlEntry("wpmz/template.kml")).toBe(true);
    expect(isWpmlEntry("wpmz/waylines.wpml")).toBe(true);
    expect(isWpmlEntry("doc.kml")).toBe(false);
    expect(isWpmlEntry("__MACOSX/wpmz/template.kml")).toBe(false);
  });

  it("a DJI KMZ goes through the WPML reader, not the plain KML one (no more flat 50 m points)", async () => {
    const zip = new JSZip();
    zip.file("wpmz/waylines.wpml", waylines);
    zip.file("wpmz/res/readme.txt", "x");
    const res = await importKmz(await zip.generateAsync({ type: "uint8array" }), parser);
    const it0 = res.items[0] as WaypointsItem;
    expect(it0.points.map((p) => p.aglM ?? it0.aglM)).toEqual([40, 40, 55.5]);
  });
});

describe("DJI WPML export (interchange only)", () => {
  const plan: Plan = {
    name: "Test & <wpml>", drone: "MINI_2", takeoff: { lat: 39.9995, lon: -105 },
    settings: { speedMps: 3, terrainFollow: true, elevationSource: "x", finishAction: "returnHome", maxLegM: 95 },
    items: [],
  };
  const w = (o: Partial<RouteWaypoint> & { index: number; lat: number; lon: number }): RouteWaypoint => ({
    aglM: 30, altM: 30, groundM: 1600, speedMps: 2, headingDeg: null, gimbalPitchDeg: -90, actions: [], item: 0, ...o,
  });
  const route = [
    w({ index: 0, lat: 40, lon: -105, altM: 31.5, actions: [{ type: "photo" }] }),
    w({ index: 1, lat: 40.0005, lon: -105, altM: 42, headingDeg: 270, gimbalPitchDeg: -45, actions: [{ type: "videoStart" }, { type: "hover", seconds: 2.5 }, { type: "videoStop" }] }),
  ];

  it("writes relativeToStartPoint heights, smoothTransition headings, actions and no drone model", () => {
    const { template, waylines: wl } = buildWpml(plan, route, 1700000000000);
    expect(wl).toContain("<wpml:executeHeightMode>relativeToStartPoint</wpml:executeHeightMode>");
    expect(template).toContain("<wpml:heightMode>relativeToStartPoint</wpml:heightMode>");
    expect(wl).toContain("<wpml:executeHeight>31.5</wpml:executeHeight>");
    expect(wl).toContain("<wpml:waypointHeadingAngle>-90</wpml:waypointHeadingAngle>");
    expect(wl).toContain("<wpml:actionActuatorFunc>takePhoto</wpml:actionActuatorFunc>");
    expect(wl).toContain("<wpml:hoverTime>2.5</wpml:hoverTime>");
    expect(wl).toContain("<wpml:finishAction>goHome</wpml:finishAction>");
    expect(wl).not.toContain("droneEnumValue");
    expect(template).toContain("can&apos;t be flown".replace("&apos;", "'"));
    expect(template).toContain("<name>Test &amp; &lt;wpml&gt;</name>");
  });

  it("round-trips through our own importer", async () => {
    const { bytes, report } = await exportWpmlKmz(plan, route);
    expect(report[0].text).toBe(WPML_EXPORT_WARNING);
    const res = await importKmz(bytes, parser);
    const it0 = res.items[0] as WaypointsItem;
    expect(it0.points.map((p) => [p.lat, p.lon, p.aglM ?? it0.aglM])).toEqual([[40, -105, 31.5], [40.0005, -105, 42]]);
    expect(it0.points[1].headingDeg).toBe(270);
    expect(it0.points[0].headingDeg).toBeUndefined();
    expect(it0.points[0].gimbalPitchDeg ?? it0.gimbalPitchDeg).toBe(-90);
    expect(it0.points[1].gimbalPitchDeg ?? it0.gimbalPitchDeg).toBe(-45);
    expect(it0.points[1].actions).toEqual([{ type: "videoStart" }, { type: "hover", seconds: 2.5 }, { type: "videoStop" }]);
    expect(res.heightRef).toBe("aboveTakeoff");
  });
});
