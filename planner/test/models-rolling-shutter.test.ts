import { describe, expect, it } from "vitest";
import { cameraKey, shutterOptions, shutterPlan } from "../src/core/models/rollingShutter";
import { DEFAULT_BUILD, processorOptions } from "../src/core/models/scale";

const air2 = cameraKey("DJI", "FC3170"), mini2 = cameraKey("DJI", "FC7303");
const opts = (s: Partial<typeof DEFAULT_BUILD>, cams: string[]) => Object.fromEntries(processorOptions({ ...DEFAULT_BUILD, ...s }, cams).map((o) => [o.name, o.value]));

describe("rolling shutter correction", () => {
  it("is on for Air 2 photos with OpenDroneMap's own 27 ms", () => {
    const p = shutterPlan(DEFAULT_BUILD, [air2, air2]);
    expect(p).toMatchObject({ on: true, readoutMs: null, needsValue: false });
    expect(p.lines.join(" ")).toMatch(/Mavic Air 2 \(FC3170\): 27 ms/);
    expect(opts({}, [air2])).toMatchObject({ "rolling-shutter": true });
    expect(opts({}, [air2])).not.toHaveProperty("rolling-shutter-readout");
  });

  it("stays off for the Mini 2 until a measured readout is entered", () => {
    const p = shutterPlan(DEFAULT_BUILD, [mini2]);
    expect(p).toMatchObject({ on: false, needsValue: true });
    expect(p.lines[0]).toMatch(/Mini 2 \(FC7303\) isn't in the planner's copy of OpenDroneMap's list/);
    expect(opts({}, [mini2])).not.toHaveProperty("rolling-shutter");
    expect(opts({ readoutMs: 22 }, [mini2])).toMatchObject({ "rolling-shutter": true, "rolling-shutter-readout": "22" });
  });

  it("says a measured readout replaces the listed one for every photo, and can be turned off", () => {
    expect(shutterPlan({ rollingShutter: true, readoutMs: 22 }, [air2, mini2]).lines.join(" ")).toMatch(/lists 27 ms for the Mavic Air 2.*replaces/);
    expect(shutterOptions(shutterPlan({ rollingShutter: false, readoutMs: 22 }, [air2]))).toEqual([]);
  });
});

describe("rolling shutter with photos that carry no camera name", () => {
  it("leaves correction off rather than letting OpenDroneMap guess", () => {
    const p = shutterPlan({ rollingShutter: true, readoutMs: null }, [cameraKey("DJI", "FC3170"), cameraKey(null, null)]);
    expect(p.on).toBe(false);
    expect(p.needsValue).toBe(true);
    expect(p.lines[0]).toMatch(/unknown camera/);
  });
});

describe("rolling shutter with the Phantom 4 Pro V2's mechanical shutter", () => {
  const p4p = cameraKey("DJI", "FC6310S");
  it("needs no readout and no correction", () => {
    const p = shutterPlan(DEFAULT_BUILD, [p4p, p4p]);
    expect(p).toMatchObject({ on: false, needsValue: false });
    expect(p.lines.join(" ")).toMatch(/Phantom 4 Pro V2 \(FC6310S\): mechanical shutter/);
    expect(opts({}, [p4p])).not.toHaveProperty("rolling-shutter");
  });
  it("doesn't change what a mixed build does for the Air 2", () => {
    const p = shutterPlan(DEFAULT_BUILD, [air2, p4p]);
    expect(p).toMatchObject({ on: true, needsValue: false });
    expect(p.lines.join(" ")).toMatch(/27 ms.*mechanical shutter/);
  });
});
