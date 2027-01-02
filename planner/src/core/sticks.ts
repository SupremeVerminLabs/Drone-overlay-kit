// What the remote's sticks and gimbal wheel would do during a plan's playback, for the stick view beside it.
// Purely visual: it never talks to a drone. The drone app flies a plan with DJI virtual sticks in body velocity mode:
// forward and sideways speed, climb rate and turn rate. This shows those commands as the stick throws a pilot would
// make, scaled the way the app's own stick preview scales them (core AutoSticks.kt StickCommand.asSticks at its default cap).
//
// Approximate: the motion comes from the playback timeline (core/simulate.ts), not from the phone's controller, so
// the real flight's small corrections, wind and speed-ups aren't in it. The view says so on screen.
import type { DroneKind } from "./types";
import type { SimSegment, Timeline } from "./simulate";

/** Full right-stick throw in the app's stick preview (AutoSticks.kt StickCommand.CEILING_MS, DJI's limit); faster is shown as full. */
export const CEILING_MS = 15;
/** Full throttle throw (AutoSticks.kt StickCommand.MAX_VERTICAL_MS). */
export const MAX_VERTICAL_MS = 4;
/** Full yaw throw (AutoSticks.kt StickCommand.MAX_YAW_DEG_S). */
export const MAX_YAW_DEG_S = 100;
/** How fast the app turns to face a new direction (core LegSupervisor.kt TURN_DEG_S). */
export const TURN_DEG_S = 20;
/** Gimbal tilt rate used to show the wheel turning. An assumption for the picture only: the app sets the angle directly. */
export const GIMBAL_DEG_S = 30;

/** Slower than this (m/s, and degrees a second for turning) counts as not pushed: the words and the arrows both go by it. */
export const MIN_MS = 0.05, MIN_YAW_DEG_S = 0.5;

/** Stick mode: which stick does what. Mode 2 (left = throttle and yaw) is DJI's default. */
export type StickMode = 1 | 2 | 3;

/** One stick's position, -1..1 each way: x right, y up (pushed away from the pilot). */
export interface StickPos { x: number; y: number }

export interface Sticks {
  /** The commands, in body terms. */
  forwardMs: number;
  rightMs: number;
  upMs: number;
  yawDegS: number;
  /** Throws, -1..1, as the app's preview scales them. */
  pitch: number;
  roll: number;
  throttle: number;
  yaw: number;
  left: StickPos;
  right: StickPos;
  /** Camera tilt, degrees (0 level, -90 straight down), and how fast it is changing (+ = tilting up). */
  gimbalDeg: number;
  gimbalDegS: number;
  /** Which way the drone faces, degrees from north. */
  headingDeg: number;
  phase: "move" | "spot" | "done" | "empty";
}

export interface Controller {
  /** Shape of the drawing. */
  style: "rcn1" | "minise" | "mavic2" | "p4";
  /** Name shown under the drawing. */
  name: string;
  /** Where the gimbal wheel is, in words. */
  gimbalControl: string;
}

/** The remote each drone the planner knows ships with. Simple own drawings, labelled by name: no maker's art. */
export function controllerFor(drone: DroneKind): Controller {
  switch (drone) {
    case "MAVIC_AIR_2": return { style: "rcn1", name: "RC-N1 remote (Mavic Air 2)", gimbalControl: "left wheel on top" };
    case "AIR_2S": return { style: "rcn1", name: "RC-N1 remote (Air 2S)", gimbalControl: "left wheel on top" };
    case "MINI_2": return { style: "rcn1", name: "RC-N1 remote (Mini 2)", gimbalControl: "left wheel on top" };
    case "MINI_SE": return { style: "minise", name: "Mini SE remote", gimbalControl: "left wheel on top" };
    case "MAVIC_2_PRO": return { style: "mavic2", name: "Mavic 2 remote (Mavic 2 Pro)", gimbalControl: "left dial on the shoulder" };
    case "MAVIC_2_ZOOM": return { style: "mavic2", name: "Mavic 2 remote (Mavic 2 Zoom)", gimbalControl: "left dial on the shoulder" };
    case "PHANTOM_4_PRO_V2": return { style: "p4", name: "Phantom 4 Pro V2 remote", gimbalControl: "left dial on the back" };
  }
}

export const MODE_LABELS: Record<StickMode, { left: string; right: string }> = {
  1: { left: "Pitch / Yaw", right: "Throttle / Roll" },
  2: { left: "Throttle / Yaw", right: "Pitch / Roll" },
  3: { left: "Pitch / Roll", right: "Throttle / Yaw" },
};

const clamp1 = (v: number) => (Number.isFinite(v) ? Math.max(-1, Math.min(1, v)) : 0);
const norm180 = (d: number) => ((((d + 180) % 360) + 360) % 360) - 180;
const M_PER_DEG_LAT = 111_320;

/** Where each stick sits for these throws in the given mode. */
export function sticksForMode(pitch: number, roll: number, throttle: number, yaw: number, mode: StickMode): { left: StickPos; right: StickPos } {
  switch (mode) {
    case 1: return { left: { x: yaw, y: pitch }, right: { x: roll, y: throttle } };
    case 3: return { left: { x: roll, y: pitch }, right: { x: yaw, y: throttle } };
    default: return { left: { x: yaw, y: throttle }, right: { x: roll, y: pitch } };
  }
}

/** Which way each stick is pushed, however little: -1, 0 or 1 each way. */
export function pushes(s: Sticks, mode: StickMode): { left: StickPos; right: StickPos } {
  const dir = (v: number, min: number) => (Math.abs(v) >= min ? Math.sign(v) : 0);
  return sticksForMode(dir(s.forwardMs, MIN_MS), dir(s.rightMs, MIN_MS), dir(s.upMs, MIN_MS), dir(s.yawDegS, MIN_YAW_DEG_S), mode);
}

function build(forwardMs: number, rightMs: number, upMs: number, yawDegS: number, gimbalDeg: number, gimbalDegS: number,
  headingDeg: number, phase: Sticks["phase"], mode: StickMode): Sticks {
  const pitch = clamp1(forwardMs / CEILING_MS), roll = clamp1(rightMs / CEILING_MS);
  const throttle = clamp1(upMs / MAX_VERTICAL_MS), yaw = clamp1(yawDegS / MAX_YAW_DEG_S);
  return { forwardMs, rightMs, upMs, yawDegS, pitch, roll, throttle, yaw, ...sticksForMode(pitch, roll, throttle, yaw, mode),
    gimbalDeg, gimbalDegS, headingDeg, phase };
}

function segmentAt(segs: SimSegment[], t: number): SimSegment {
  let lo = 0, hi = segs.length - 1;
  while (lo < hi) {
    const mid = (lo + hi) >> 1;
    if (segs[mid].t1 <= t) lo = mid + 1; else hi = mid;
  }
  return segs[lo];
}

/** The sticks and gimbal t seconds into the playback. */
export function sticksAt(tl: Timeline, tIn: number, mode: StickMode = 2): Sticks {
  const segs = tl.segments;
  if (segs.length === 0) return build(0, 0, 0, 0, 0, 0, 0, "empty", mode);
  const t = Math.min(tl.totalS, Math.max(0, Number.isFinite(tIn) ? tIn : 0));
  const s = segmentAt(segs, t);
  const dur = s.t1 - s.t0;
  if (t >= tl.totalS) return build(0, 0, 0, 0, s.to.gimbalPitchDeg, 0, s.to.headingDeg, "done", mode);
  if (s.kind === "spot" || dur <= 0) return build(0, 0, 0, 0, s.to.gimbalPitchDeg, 0, s.to.headingDeg, "spot", mode);

  const into = t - s.t0;
  // Turn first toward the new facing at the app's turn rate (all of the leg at most).
  const dHead = norm180(s.to.headingDeg - s.from.headingDeg);
  const turnS = Math.min(dur, Math.abs(dHead) / TURN_DEG_S);
  const turning = turnS > 0 && into < turnS;
  const yawDegS = turning ? dHead / turnS : 0;
  const headingDeg = turnS > 0 ? s.from.headingDeg + dHead * Math.min(1, into / turnS) : s.to.headingDeg;
  // Gimbal: from the old angle to the new one at GIMBAL_DEG_S, at the start of the leg.
  const dGim = s.to.gimbalPitchDeg - s.from.gimbalPitchDeg;
  const gimS = Math.min(dur, Math.abs(dGim) / GIMBAL_DEG_S);
  const gimbalDegS = gimS > 0 && into < gimS ? dGim / gimS : 0;
  const gimbalDeg = gimS > 0 ? s.from.gimbalPitchDeg + dGim * Math.min(1, into / gimS) : s.to.gimbalPitchDeg;
  // Speed over the leg, north/east/up, then turned into the drone's own forward/right.
  const latMid = ((s.from.p.lat + s.to.p.lat) / 2) * (Math.PI / 180);
  const vN = ((s.to.p.lat - s.from.p.lat) * M_PER_DEG_LAT) / dur;
  const vE = ((s.to.p.lon - s.from.p.lon) * M_PER_DEG_LAT * Math.cos(latMid)) / dur;
  const upMs = (s.to.altM - s.from.altM) / dur;
  const h = headingDeg * (Math.PI / 180);
  const forwardMs = vN * Math.cos(h) + vE * Math.sin(h);
  const rightMs = -vN * Math.sin(h) + vE * Math.cos(h);
  return build(forwardMs, rightMs, upMs, yawDegS, gimbalDeg, gimbalDegS, ((headingDeg % 360) + 360) % 360, "move", mode);
}

/** The next time the gimbal starts to move after t, and the angle it goes to; null when it doesn't change again. */
export function nextGimbalChange(tl: Timeline, t: number): { atS: number; toDeg: number } | null {
  for (const s of tl.segments) {
    if (s.kind !== "move" || s.t0 < t) continue;
    if (Math.abs(s.to.gimbalPitchDeg - s.from.gimbalPitchDeg) >= 0.5) return { atS: s.t0, toDeg: s.to.gimbalPitchDeg };
  }
  return null;
}
