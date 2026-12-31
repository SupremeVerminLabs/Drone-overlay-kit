// The planner's drone table (core/camera.ts) and the drone app's (core/DroneSpecs.kt, core/Obstacles.kt) must say the same
// thing, so a plan made for a drone in the planner gets the same limits on the phone. Reads the Kotlin source directly.
import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { cameraSpec, DRONE_KINDS, maxSpeedMps, sensorStopMps } from "../src/core/camera";
import type { DroneKind } from "../src/core/types";

const kt = (f: string) => readFileSync(new URL(`../../core/src/main/kotlin/com/dronesurvey/core/${f}`, import.meta.url), "utf8");
const specsKt = kt("DroneSpecs.kt");
const obstaclesKt = kt("Obstacles.kt");

// Kotlin names for each planner drone: the DroneSpec val and the front sensor val (null = none).
const KOTLIN: Record<DroneKind, [string, string | null]> = {
  MAVIC_AIR_2: ["AIR_2", "AIR2_FRONT"],
  MINI_2: ["MINI_2", null],
  AIR_2S: ["AIR_2S", "AIR2S_FRONT"],
  MINI_SE: ["MINI_SE", null],
  MAVIC_2_PRO: ["MAVIC_2", "MAVIC2_FRONT"],
  MAVIC_2_ZOOM: ["MAVIC_2", "MAVIC2_FRONT"],
  PHANTOM_4_PRO_V2: ["PHANTOM_4_PRO_V2", "P4P_FRONT"],
};

function args(src: string, name: string, ctor: string): number[] {
  const m = new RegExp(`val ${name} = ${ctor}\\(([^)]*)\\)`).exec(src);
  if (!m) throw new Error(`${name} not found in the Kotlin table`);
  return m[1].split(",").map((a) => Number.parseFloat(a.replace(/SensorDir\.\w+|"[^"]*"/g, "NaN")));
}

describe("drone limits match the drone app", () => {
  for (const d of DRONE_KINDS) {
    it(d, () => {
      const [specName, frontName] = KOTLIN[d];
      // DroneSpec(ratedMin, usableMin, windLimitMs, lowTempC, gimbalUpDeg, fastMs, fastTiltDeg, normalMs, normalTiltDeg, airSense)
      const k = args(specsKt, specName, "DroneSpec");
      const s = cameraSpec(d);
      expect(s.ratedFlightMin).toBe(k[0]);
      expect(s.windLimitMps).toBe(k[2]);
      expect(s.sportMps).toBe(k[5]);
      expect(s.normalMps).toBe(k[7]);
      // ObstacleSensor(dir, label, ..., maxM): range is the last argument.
      expect(s.frontSensorM).toBe(frontName ? args(obstaclesKt, frontName, "ObstacleSensor").at(-1) : null);
    });
  }
  it("speeds for the Mavic Air 2: 15 m/s top (DJI's stick limit), front sensors stop from 7.5 m/s (17 mph)", () => {
    expect(maxSpeedMps("MAVIC_AIR_2")).toBe(15);
    expect(sensorStopMps("MAVIC_AIR_2")).toBe(7.5);
    expect(maxSpeedMps("MINI_SE")).toBe(13);
    expect(sensorStopMps("MINI_2")).toBeNull();
  });
});
