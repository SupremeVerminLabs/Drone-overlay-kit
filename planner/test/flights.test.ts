import { describe, expect, it } from "vitest";
import { djiReports, linkQuality, looksLikeFlightLog, parseFlightLog, thin } from "../src/core/flights/log";
import { calibrate, interferenceSpots, qualityFromMargin, readTunedKnobs, residual, samples, tunedKnobsFile, type Estimator } from "../src/core/flights/calibrate";
import { destination, distanceM } from "../src/core/geo";
import { looksLikeLitchiCsv } from "../src/core/litchi";
import type { LatLon } from "../src/core/types";

// Synthetic flight near 38.9, -120.8: out 600 m east and back at 1 point a second; made-up link figures.
const HEADER = "latitude,longitude,altitude(m),speed(m/s),distance(m),velocityX(m/s),velocityY(m/s),velocityZ(m/s),pitch(deg),roll(deg),yaw(deg),gimbalPitch(deg),remainPowerPercent,currentVoltage,currentCurrent,batteryTemperature(c),Battery_Cell1,Battery_Cell2,Battery_Cell3,satellites,gpslevel,uplinkSignalQuality,downlinkSignalQuality,flightmode,isflying,isTakingVideo,home_latitude,home_longitude,altitudeMsl(m),time(millisecond),datetime(utc),datetime(local),dronetype,planename,pilot_latitude,pilot_longitude,videoBitrate(Mbps),linkBand,linkChannel,interference(dBm),interferenceFreq(MHz),noiseFloor(dBm),linkWarnings";
const home = { lat: 38.9071, lon: -120.8388 };
const pilot = destination(home, 270, 3);
const t0 = Date.UTC(2026, 11, 28, 22, 0, 0);
const model = (k: Record<string, number>, from: LatLon, p: LatLon) => 100 - k.lossDb - 20 * Math.log10(Math.max(1, distanceM(from, p)) / 100);
const toy: Estimator = model;
const TRUE = { lossDb: 12 };
const dipAt = (d: number) => d > 400 && d < 470; // a pretend interferer 400-470 m out

function csv(withDip = true, withPilot = true): string {
  const rows = [HEADER];
  for (let s = 0; s <= 240; s++) {
    const out = s <= 120 ? s * 5 : (240 - s) * 5;
    const p = destination(home, 90, out);
    const d = distanceM(pilot, p);
    const q = Math.round(Math.min(100, model(TRUE, pilot, p) - (withDip && dipAt(out) ? 35 : 0)));
    const at = new Date(t0 + s * 1000).toISOString().replace("T", " ").replace("Z", "");
    const cells = [p.lat.toFixed(7), p.lon.toFixed(7), "40", "5", d.toFixed(1), "0", "5", "0", "", "", "90", "-90", "80", "", "", "", "", "", "", "17", "5",
      String(q), String(q + 2), "GPS", "1", "0", home.lat.toFixed(7), home.lon.toFixed(7), "870", String(s * 1000), at, at, "Mini 2", "DJI Mini 2",
      withPilot ? pilot.lat.toFixed(7) : "", withPilot ? pilot.lon.toFixed(7) : "", "20.5", "2.4 GHz", "3",
      withDip && dipAt(out) ? "-71" : "-92", "2442.5", "-97.0", withDip && dipAt(out) ? "STRONG_DOWN_LINK_INTERFERENCE" : ""];
    rows.push(cells.join(","));
  }
  return rows.join("\r\n") + "\r\n";
}

describe("flight track import", () => {
  it("tells a flight track from a waypoint mission", () => {
    expect(looksLikeFlightLog(csv())).toBe(true);
    expect(looksLikeFlightLog("latitude,longitude,altitude(m),heading(deg)\n40,-105,30,0\n")).toBe(false);
    expect(looksLikeLitchiCsv(csv())).toBe(true); // why File › Open must check for a flight track first
  });

  it("reads positions, times, link figures and the pilot", () => {
    const f = parseFlightLog(csv(), "test_v2.csv");
    expect(f.points).toHaveLength(241);
    expect(f.startMs).toBe(t0);
    expect(f.endMs - f.startMs).toBe(240_000);
    expect(f.drone).toBe("DJI Mini 2");
    expect(f.pilotFrom).toBe("phone");
    expect(distanceM(f.pilot, pilot)).toBeLessThan(0.1);
    expect(f.band).toBe("2.4 GHz");
    expect(f.channel).toBe(3);
    const p = f.points[90];
    expect(p.altMslM).toBe(870);
    expect(p.videoMbps).toBe(20.5);
    expect(p.warnings).toEqual(["STRONG_DOWN_LINK_INTERFERENCE"]);
    expect(linkQuality(p)).toBe(p.up); // the weaker direction
    expect(f.notes).toEqual([]);
  });

  it("falls back to the home point when there is no pilot position", () => {
    const f = parseFlightLog(csv(true, false));
    expect(f.pilotFrom).toBe("home");
    expect(distanceM(f.pilot, home)).toBeLessThan(0.1);
    expect(f.notes.join(" ")).toMatch(/home point stands in/);
  });

  it("refuses a file with no positions", () => {
    expect(() => parseFlightLog("a,b\n1,2\n", "x.csv")).toThrow(/latitude/);
  });

  it("joins DJI's own warnings into stretches", () => {
    const r = djiReports(parseFlightLog(csv()));
    expect(r).toHaveLength(2);
    expect(r[0].warnings).toEqual(["STRONG_DOWN_LINK_INTERFERENCE"]);
    expect(r[0].strongestDbm).toBe(-71);
    expect(r[0].endMs - r[0].startMs).toBeGreaterThanOrEqual(10_000);
  });

  it("thins to one point a second", () => {
    const f = parseFlightLog(csv());
    expect(thin(f.points, 2000)).toHaveLength(121);
  });
});

describe("comparison and tuning", () => {
  const f = parseFlightLog(csv(), "dip_v2.csv");

  it("maps spare signal to DJI's 0 to 100", () => {
    expect(qualityFromMargin(-3)).toBe(0);
    expect(qualityFromMargin(7.5)).toBe(50);
    expect(qualityFromMargin(40)).toBe(100);
    expect(qualityFromMargin(10, 20)).toBe(50);
  });

  it("ignores full-strength readings where the estimate is also full", () => {
    expect(residual(100, 104)).toBe(0);
    expect(residual(100, 90)).toBe(10);
    expect(residual(60, 80)).toBe(-20);
  });

  it("marks the stretch where the real link fell well below the estimate", () => {
    const spots = interferenceSpots(samples([f], toy, TRUE));
    expect(spots).toHaveLength(2); // once out, once back
    for (const s of spots) {
      expect(s.worstDrop).toBeGreaterThanOrEqual(34);
      expect(s.distanceFromPilotM).toBeGreaterThan(395);
      expect(s.distanceFromPilotM).toBeLessThan(475);
      expect(s.strongestInterferenceDbm).toBe(-71);
      expect(s.warnings).toContain("STRONG_DOWN_LINK_INTERFERENCE");
    }
  });

  it("tunes a knob back to the value the flight was made with, leaving the interference out", () => {
    const c = calibrate([f], toy, { lossDb: 0 }, [{ name: "lossDb", label: "Extra loss", unit: "dB", min: 0, max: 30 }]);
    expect(c.knobs.lossDb).toBeGreaterThan(10);
    expect(c.knobs.lossDb).toBeLessThan(13);
    expect(c.before.typicalError).toBeGreaterThan(8);
    expect(c.after.typicalError).toBeLessThan(2);
    expect(c.leftOut).toBeGreaterThan(20);
    expect(c.moved.map((m) => m.name)).toEqual(["lossDb"]);
  });

  it("keeps knobs inside their range", () => {
    const c = calibrate([f], toy, { lossDb: 0 }, [{ name: "lossDb", label: "Extra loss", unit: "dB", min: 0, max: 5 }]);
    expect(c.knobs.lossDb).toBeLessThanOrEqual(5);
    expect(c.knobs.lossDb).toBeGreaterThan(4);
  });

  it("saves and reads the tuned settings file", () => {
    const c = calibrate([f], toy, { lossDb: 0, other: 3 }, [{ name: "lossDb", label: "Extra loss", unit: "dB", min: 0, max: 30 }]);
    const text = JSON.stringify(tunedKnobsFile(c, [f], new Date(0)));
    expect(readTunedKnobs(text)).toEqual(c.knobs);
    expect(() => readTunedKnobs('{"kind":"mission"}')).toThrow();
  });
});
