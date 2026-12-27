import { fromLocal, normDeg, toLocal, distanceM } from "../core/geo";
import { APP_MAX_WAYPOINTS, APP_MIN_ALT_M, APP_MAX_ALT_M, APP_SPEED_CAP_MPS } from "../core/types";
import type { LatLon, ElevationFn, Plan, WaypointsItem } from "../core/types";

export interface Pose {
  x: number;
  y: number;
  h: number;
  yaw: number;
  pitch: number;
  photo?: boolean;
}
export const clamp = (n: number, a: number, b: number) => Math.min(b, Math.max(a, n));
export const turn = (a: number, b: number) => normDeg(b - a + 180) - 180;
const dist = (a: Pose, b: Pose) => Math.hypot(a.x - b.x, a.y - b.y);
export function moved(a: Pose, b: Pose, step = 10) {
  return (
    dist(a, b) >= step ||
    Math.abs(a.h - b.h) >= step / 2 ||
    Math.abs(turn(a.yaw, b.yaw)) >= 18 ||
    Math.abs(a.pitch - b.pitch) >= 12
  );
}
export function axis(v: number, dead = 0.14) {
  const a = clamp((Math.abs(v) - dead) / (1 - dead), 0, 1);
  return Math.sign(v) * a * (0.42 + 0.58 * a);
}
export type Input = { forward: number; right: number; up: number; yaw: number; pitch: number };
export function advance(p: Pose, u: Input, seconds: number, fast = false): Pose {
  const t = clamp(seconds, 0, 0.075),
    angle = (p.yaw * Math.PI) / 180;
  // Virtual travel rate only. Mission speed is a separate, capped value.
  const d = (t * (fast ? 30 : 9)) / Math.max(1, Math.hypot(u.forward, u.right));
  return {
    x: p.x + d * (u.forward * Math.sin(angle) + u.right * Math.cos(angle)),
    y: p.y + d * (u.forward * Math.cos(angle) - u.right * Math.sin(angle)),
    h: clamp(p.h + t * u.up * (fast ? 15 : 5), APP_MIN_ALT_M, APP_MAX_ALT_M),
    yaw: normDeg(p.yaw + t * u.yaw * 75),
    pitch: clamp(p.pitch + t * u.pitch * 45, -90, 0),
  };
}

// Bounded Hermite tangents. At reversals and stationary turns, stop at the pin.
// Height and pitch ease monotonically. Never overshoot the pin altitude envelope.
export function smooth(pins: Pose[], amount: number): Pose[] {
  const result: Pose[] = [];
  const gain = clamp(amount, 0, 1);
  for (let i = 0; i < pins.length; i++) {
    const a = pins[i],
      b = pins[i + 1];
    if (
      ![a.x, a.y, a.h, a.yaw, a.pitch].every(Number.isFinite) ||
      a.h < 5 ||
      a.h > 120 ||
      a.pitch > 0 ||
      a.pitch < -90
    )
      throw Error("Invalid pin height or angle.");
    result.push({ ...a });
    if (!b) break;
    const length = dist(a, b),
      angle = turn(a.yaw, b.yaw);
    const steps = Math.ceil(
      Math.max(
        1,
        length / 65,
        gain
          ? Math.max(
              length / 18,
              Math.abs(angle) / 18,
              Math.abs(a.pitch - b.pitch) / 12,
              Math.abs(a.h - b.h) / 10,
              4,
            )
          : 1,
      ),
    );
    if (result.length + steps > APP_MAX_WAYPOINTS)
      throw Error("Over 2,000 spots. Reduce the path or disable smoothing.");
    function tangent(k: number, key: "x" | "y") {
      const prev = pins[k - 1],
        next = pins[k + 1],
        mid = pins[k];
      if (!prev || !next) return b[key] - a[key];
      const left = dist(prev, mid),
        right = dist(mid, next);
      if (left < 0.01 || right < 0.01) return 0;
      return Math.min(left, right) * 0.5 * ((mid[key] - prev[key]) / left + (next[key] - mid[key]) / right);
    }
    for (let j = 1; j < steps; j++) {
      const t = j / steps,
        e = t * t * (3 - 2 * t),
        r = t + (e - t) * gain;
      function coord(key: "x" | "y") {
        const value =
          a[key] +
          (b[key] - a[key]) * e +
          t * (1 - t) * ((1 - t) * tangent(i, key) - t * tangent(i + 1, key));
        return (1 - gain) * (a[key] + (b[key] - a[key]) * t) + gain * value;
      }
      result.push({
        x: coord("x"),
        y: coord("y"),
        h: a.h + (b.h - a.h) * r,
        yaw: normDeg(a.yaw + angle * r),
        pitch: a.pitch + (b.pitch - a.pitch) * r,
      });
    }
  }
  return result;
}

export function compilePath(
  plan: Plan,
  home: LatLon,
  path: Pose[],
  speed: number,
  elev: ElevationFn,
  id: string,
): WaypointsItem {
  if (path.length < 2 || path.length > APP_MAX_WAYPOINTS || !(speed >= 0.5 && speed <= APP_SPEED_CAP_MPS))
    throw Error("Check pin count and speed.");
  if (plan.takeoff && distanceM(home, plan.takeoff) > 0.1) throw Error("Takeoff changed. Reopen 3D.");
  const origin = elev(home);
  const points = path.map((p) => {
    const q = fromLocal(home, p),
      g = elev(q);
    let height = p.h;
    if (
      !Number.isFinite(q.lat + q.lon + p.h + p.yaw + p.pitch) ||
      Math.abs(q.lat) > 85 ||
      Math.abs(q.lon) > 180 ||
      p.pitch < -90 ||
      p.pitch > 0 ||
      p.h < 5 ||
      p.h > 120
    )
      throw Error("Out-of-range camera pose.");
    if (plan.settings.terrainFollow || plan.settings.heightMode === "obstacles") {
      if (origin == null || g == null || !Number.isFinite(g + origin))
        throw Error("Waiting for ground heights. Check coverage in the planner.");
      height += origin - g;
    }
    if (height < 5 || height > 120) throw Error("A sampled height is outside 5–120 m. Edit the pins.");
    return {
      ...q,
      aglM: Math.ceil(height * 100) / 100,
      headingDeg: normDeg(p.yaw),
      gimbalPitchDeg: p.pitch,
      actions: p.photo ? [{ type: "photo" as const }] : [],
    };
  });
  return {
    type: "waypoints",
    name: "3D camera path",
    id,
    aglM: points[0].aglM,
    speedMps: speed,
    gimbalPitchDeg: points[0].gimbalPitchDeg,
    points,
  };
}

export function poseAt(home: LatLon, p: LatLon, h: number, yaw: number, pitch: number): Pose {
  return { ...toLocal(home, p), h, yaw, pitch };
}
