// Rolling shutter correction for model builds. These drones' cameras read the sensor out line by line, so a photo
// taken while moving is slightly skewed (the Air 2 reads out in 27 ms: about 16 cm at 6 m/s). OpenDroneMap can undo
// it (its rolling-shutter option) when it knows each camera's readout time. Pure, no DOM.

/** Readout times (ms) from OpenDroneMap's own list (opendm/rollingshutter.py), for the DJI cameras pilots here fly. */
export const ODM_READOUT_MS: Record<string, { name: string; ms: string }> = {
  "dji fc3170": { name: "Mavic Air 2", ms: "27" },
  "dji fc3411": { name: "Air 2S", ms: "32" },
  "dji fc2103": { name: "Mavic Air", ms: "32" },
  "dji fc7203": { name: "Mavic Mini", ms: "19 or 25 (by photo size)" },
  "dji fc3682": { name: "Mini 3", ms: "23" },
  "dji fc3582": { name: "Mini 3 Pro", ms: "26 or 60 (by photo size)" },
};

/** Cameras we know by name that OpenDroneMap's list leaves out, so their readout is a guess until measured. */
const UNLISTED_NAMES: Record<string, string> = { "dji fc7303": "Mini 2" };

/** Cameras with a mechanical shutter (on by default): their photos aren't skewed, so they need no readout and no correction. */
export const MECHANICAL_SHUTTER: Record<string, string> = { "dji fc6310s": "Phantom 4 Pro V2", "dji fc6310": "Phantom 4 Pro" };

export interface ShutterPlan {
  /** Ask OpenDroneMap to correct. */
  on: boolean;
  /** Readout to send for every photo, or null to let OpenDroneMap use its list. */
  readoutMs: number | null;
  /** A camera in the build has no listed readout and none was entered. */
  needsValue: boolean;
  lines: string[];
}

export const cameraKey = (make: string | null, model: string | null) => `${make ?? ""} ${model ?? ""}`.trim().toLowerCase();

const label = (key: string) => {
  const name = ODM_READOUT_MS[key]?.name ?? UNLISTED_NAMES[key] ?? MECHANICAL_SHUTTER[key];
  const model = key.replace(/^dji /, "").toUpperCase();
  return name ? `${name} (${model})` : key || "unknown camera";
};

/** What the build will do about rolling shutter, for the cameras (cameraKey values) of the included photos. */
export function shutterPlan(s: { rollingShutter: boolean; readoutMs: number | null }, cameras: string[]): ShutterPlan {
  // photos with no make or model stay in as "unknown camera", so they need a measured value too, never ODM's 30 ms guess
  const all = [...new Set(cameras)];
  const keys = all.filter((k) => !MECHANICAL_SHUTTER[k]);
  const mech = all.filter((k) => MECHANICAL_SHUTTER[k]).map((k) => `${label(k)}: mechanical shutter, its photos need no correction (unless it was switched to the electronic shutter).`);
  if (s.rollingShutter && all.length && !keys.length) return { on: false, readoutMs: null, needsValue: false, lines: mech };
  if (!s.rollingShutter) return { on: false, readoutMs: null, needsValue: false, lines: ["Off: photos are used as taken."] };
  const unlisted = keys.filter((k) => !ODM_READOUT_MS[k]);
  if (s.readoutMs != null && s.readoutMs > 0) {
    const lines = [`Your measured readout, ${s.readoutMs} ms, is used for every photo in this build.`];
    for (const k of keys.filter((k) => ODM_READOUT_MS[k])) lines.push(`OpenDroneMap lists ${ODM_READOUT_MS[k].ms} ms for the ${label(k)}; your value replaces it here.`);
    return { on: true, readoutMs: s.readoutMs, needsValue: false, lines: [...lines, ...mech] };
  }
  if (unlisted.length) return {
    on: false, readoutMs: null, needsValue: true,
    lines: [`${unlisted.map(label).join(" and ")} ${unlisted.length === 1 ? "isn't" : "aren't"} in the planner's copy of OpenDroneMap's list, so the readout isn't known. Correction stays off until you enter a measured value (OpenDroneMap would otherwise guess 30 ms).`, ...mech],
  };
  return { on: true, readoutMs: null, needsValue: false, lines: [...keys.map((k) => `${label(k)}: ${ODM_READOUT_MS[k].ms} ms, from OpenDroneMap's list.`), ...mech] };
}

/** The processing options for a plan ([] when off). */
export function shutterOptions(p: ShutterPlan): Array<{ name: string; value: string | boolean }> {
  if (!p.on) return [];
  return [{ name: "rolling-shutter", value: true }, ...(p.readoutMs != null ? [{ name: "rolling-shutter-readout", value: String(p.readoutMs) }] : [])];
}
