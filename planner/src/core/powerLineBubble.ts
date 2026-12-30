// Keep-out bubble around a power line or aerial cable (docs/POWER_LINES.md, "Keep-out bubble").
//
// Public data can't give a wire's true height: code minimums say how low a line may sag at its worst, sag changes with
// heat, load and ice, wind swings the wires sideways, and maps miss towers and newer lines. So each wire gets a box the
// planner can stand behind: sideways the wire spread + wind swing + GPS error + a compass margin near high voltage,
// up to the line's top + the obstacle clearance, and down to the ground (unless the pilot measured the lowest wire and
// planned under it). Pure, so tests can run it.
import type { Obstacle } from "./obstacleTypes";

/** Sideways error of the drone's GPS position, metres. */
export const BUBBLE_GPS_M = 5;
/** Voltage assumed when the map gives none (the 200 to 299 kV class: wide, but not the widest). */
export const BUBBLE_UNKNOWN_KV = 230;

export interface BubbleWidth {
  /** Half-width either side of the mapped line, metres. */
  halfWidthM: number;
  /** The parts that add up to it, metres. */
  spreadM: number;
  swingM: number;
  gpsM: number;
  compassM: number;
  /** Voltage used, kV (null for an aerial cable). */
  kv: number | null;
  /** False when the voltage was assumed. */
  kvKnown: boolean;
}

/** Highest voltage of a power line in kV: the map's voltage tag, else "115 kV" in its name, else null. */
export function voltageOf(ob: Obstacle): number | null {
  if (ob.voltageKv != null && Number.isFinite(ob.voltageKv) && ob.voltageKv > 0) return ob.voltageKv;
  const m = /(\d+(?:\.\d+)?)\s*kV\b/i.exec(ob.name);
  if (m) { const v = Number(m[1]); if (Number.isFinite(v) && v > 0) return v; }
  return null;
}

const isWireKind = (ob: Obstacle) => ob.kind === "powerline" || ob.kind === "aerialway";

/** The sideways part of the bubble, by voltage (table in docs/POWER_LINES.md). */
export function bubbleWidth(ob: Obstacle): BubbleWidth {
  const make = (spreadM: number, swingM: number, compassM: number, kv: number | null, kvKnown: boolean): BubbleWidth =>
    ({ halfWidthM: spreadM + swingM + BUBBLE_GPS_M + compassM, spreadM, swingM, gpsM: BUBBLE_GPS_M, compassM, kv, kvKnown });
  if (ob.kind === "aerialway") return make(2, 5, 0, null, false);
  const known = voltageOf(ob);
  // A minor line with no voltage is a small distribution line (under 35 kV).
  const kv = known ?? (ob.minorLine ? 12 : BUBBLE_UNKNOWN_KV);
  const k = known != null || !!ob.minorLine;
  if (kv < 35) return make(1.5, 3, 3, kv, k);
  if (kv < 100) return make(3, 3, 10, kv, k);
  if (kv < 200) return make(5, 5, 10, kv, k);
  if (kv < 300) return make(7, 5, 15, kv, k);
  if (kv < 450) return make(10, 8, 15, kv, k);
  return make(14, 8, 15, kv, k);
}

/** The obstacle check's sideways buffer for this obstacle: a wire's bubble when wider than the global buffer, never narrower. */
export function bufferForObstacle(ob: Obstacle, globalBufferM: number): number {
  if (!isWireKind(ob)) return globalBufferM;
  return Math.max(globalBufferM, bubbleWidth(ob).halfWidthM);
}

export interface Bubble extends BubbleWidth {
  /** Top of the bubble above sea level (line top + clearance), or null when the ground isn't known. */
  topMslM: number | null;
  /** Bottom above sea level: the ground at the crossing, or the measured lowest wire − the under margin when planned under. */
  bottomMslM: number | null;
  /** True when the bottom is the ground (the wire's real height isn't known). */
  bottomIsGround: boolean;
}

/**
 * The full bubble at a crossing. topMslM / groundM / bottomWireMslM come from crossingHeights (core/powerLines.ts);
 * underPlanned: the pilot planned under this line with a measured lowest wire.
 */
export function bubbleAt(
  ob: Obstacle, topMslM: number | null, groundM: number | null, clearanceM: number,
  under: { bottomWireMslM: number | null; marginM: number } | null,
): Bubble {
  const w = bubbleWidth(ob);
  const measuredUnder = !!under && under.bottomWireMslM != null;
  return {
    ...w,
    topMslM: topMslM != null ? topMslM + clearanceM : null,
    bottomMslM: measuredUnder ? (under!.bottomWireMslM as number) - under!.marginM : groundM,
    bottomIsGround: !measuredUnder,
  };
}

/** Default length text for the card lines below ("82 ft"); the card passes the pilot's unit setting instead. */
const ftText = (m: number) => `${Math.round(m * 3.28084)} ft`;

/** How the pilot knows the lowest wire under a planned under-pass, for the bubble's floor. */
export type BubbleFloorSource = "manual" | "estimate" | "lidar" | "lidar-measured";

/** "your measured lowest wire", "your estimate (bypassed)", "the lidar estimate (bypassed)", "the lidar lowest wire (treated as measured)". */
export function floorSourceWords(src: BubbleFloorSource | null | undefined): string {
  if (src === "estimate") return "your estimate of the lowest wire (bypassed)";
  if (src === "lidar-measured") return "the lidar lowest wire (treated as measured)";
  if (src === "lidar") return "the lidar estimate of the lowest wire (bypassed)";
  return "your measured lowest wire";
}

/**
 * "Keep out: 82 ft either side, from the ground up to 213 ft above it." (heights above the ground at the crossing).
 * len formats a length in the pilot's units; floorSource says where a raised floor's lowest wire came from.
 */
export function bubbleText(b: Bubble, groundM: number | null, len: (m: number) => string = ftText, floorSource: BubbleFloorSource | null = "manual"): string {
  const side = `${len(b.halfWidthM)} either side`;
  if (b.topMslM == null || groundM == null) return `Keep out: ${side}, from the ground up past the line's top (ground height here isn't known).`;
  const top = len(b.topMslM - groundM);
  if (b.bottomIsGround || b.bottomMslM == null) return `Keep out: ${side}, from the ground up to ${top} above it.`;
  return `Keep out: ${side}, from ${len(b.bottomMslM - groundM)} (${floorSourceWords(floorSource)} less your margin) up to ${top} above the ground.`;
}

/**
 * Why the bubble is that big, in one plain line. With a raised floor (bottomIsGround false: a planned under-pass) it
 * says what the floor stands on instead of claiming the bubble reaches the ground.
 */
export function bubbleWhyText(w: BubbleWidth & { bottomIsGround?: boolean }, len: (m: number) => string = ftText, floorSource: BubbleFloorSource | null = "manual"): string {
  const kv = w.kv == null ? "an aerial cable" : w.kvKnown ? `${Math.round(w.kv)} kV` : "voltage not in the map data, so treated as 230 kV";
  const parts = [`wires ${len(w.spreadM)}`, `wind swing ${len(w.swingM)}`, `GPS ${len(w.gpsM)}`];
  if (w.compassM > 0) parts.push(`compass trouble near high voltage ${len(w.compassM)}`);
  const height = w.bottomIsGround === false
    ? floorSource === "manual" || floorSource == null
      ? "Public data can't tell how high the wires really hang; here the floor stands on your own measurement, not on map data."
      : `Public data can't tell how high the wires really hang; here the floor stands on ${floorSourceWords(floorSource)}, so the real wire can be lower.`
    : "Public data can't tell how high the wires really hang, so the bubble reaches the ground.";
  return `${height} Width (${kv}): ${parts.join(" + ")}.`;
}
