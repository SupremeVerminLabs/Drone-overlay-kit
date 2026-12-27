// Models, photo intake (W02): the list of picked photos with what was read from each, the automatic flags (duplicate
// file, likely blur, unreadable) and the pilot's reversible choices. A flag only suggests leaving a photo out; the pilot
// can put any readable photo back, and take any photo out. Pure, so the sums are unit tested.
import { flagBlurry } from "./blur";
import { opticsKey, opticsLabel, type PhotoMeta } from "./photoMeta";
import { centroid, toLocal } from "../geo";

export type AutoFlag = "duplicate" | "blurry" | "unreadable";

export interface IntakePhoto {
  /** Position in the picked list (the Windows side reads photos by this number, never by path). */
  index: number;
  name: string;
  bytes: number;
  sha256: string;
  meta: PhotoMeta;
  /** Laplacian variance (core/models/blur.ts), or null when it couldn't be measured. */
  blur: number | null;
  /** Set by flagPhotos. */
  auto: AutoFlag | null;
  /** For a duplicate: the index of the first photo with the same bytes. */
  duplicateOf: number | null;
  /** The pilot's choice; null = follow the automatic flag. */
  manual: "include" | "exclude" | null;
}

/** True when the photo goes to the processor. Unreadable photos can't be put back. */
export function isIncluded(p: IntakePhoto): boolean {
  if (p.auto === "unreadable") return false;
  if (p.manual) return p.manual === "include";
  return p.auto == null;
}

/** Sets duplicate, unreadable and blurry flags (blur judged within each optics group). Returns the same array. */
export function flagPhotos(list: IntakePhoto[]): IntakePhoto[] {
  const firstBySha = new Map<string, number>();
  for (const p of list) {
    p.auto = null; p.duplicateOf = null;
    if (!p.meta.widthPx || !p.meta.heightPx) { p.auto = "unreadable"; continue; }
    const first = firstBySha.get(p.sha256);
    if (first != null) { p.auto = "duplicate"; p.duplicateOf = first; continue; }
    firstBySha.set(p.sha256, p.index);
  }
  const groups = new Map<string, IntakePhoto[]>();
  for (const p of list) if (p.auto == null) {
    const k = opticsKey(p.meta);
    groups.set(k, [...(groups.get(k) ?? []), p]);
  }
  for (const g of groups.values()) {
    const blurry = flagBlurry(g.map((p) => p.blur));
    g.forEach((p, i) => { if (blurry[i]) p.auto = "blurry"; });
  }
  return list;
}

/** Flips a photo in or out (reversible). Unreadable photos stay out. */
export function togglePhoto(p: IntakePhoto): void {
  if (p.auto === "unreadable") return;
  const nowIn = isIncluded(p);
  const want = nowIn ? "exclude" : "include";
  // Back to following the flag when that already gives what the pilot wants.
  p.manual = (want === "include") === (p.auto == null) ? null : want;
}

export interface OpticsGroup { key: string; label: string; count: number; included: number }

export interface IntakeSummary {
  total: number;
  included: number;
  duplicates: number;
  blurry: number;
  unreadable: number;
  /** Taken out by the pilot (not by a flag). */
  leftOut: number;
  /** Put back by the pilot despite a flag. */
  putBack: number;
  withGps: number;
  withoutGps: number;
  /** Included photos with DJI's height above takeoff. */
  withRelAlt: number;
  groups: OpticsGroup[];
  /** Same camera model with two image sizes, or a digital zoom: the picture was cropped. */
  cropChanged: boolean;
  firstTime: string | null;
  lastTime: string | null;
}

export function summarize(list: IntakePhoto[]): IntakeSummary {
  const s: IntakeSummary = { total: list.length, included: 0, duplicates: 0, blurry: 0, unreadable: 0, leftOut: 0, putBack: 0, withGps: 0, withoutGps: 0, withRelAlt: 0, groups: [], cropChanged: false, firstTime: null, lastTime: null };
  const groups = new Map<string, OpticsGroup>();
  const sizesByModel = new Map<string, Set<string>>();
  for (const p of list) {
    if (p.auto === "duplicate") s.duplicates++;
    if (p.auto === "blurry") s.blurry++;
    if (p.auto === "unreadable") s.unreadable++;
    if (p.manual === "exclude" && p.auto == null) s.leftOut++;
    if (p.manual === "include" && p.auto != null) s.putBack++;
    if (p.auto === "unreadable") continue;
    const k = opticsKey(p.meta);
    const g = groups.get(k) ?? { key: k, label: opticsLabel(p.meta), count: 0, included: 0 };
    g.count++;
    groups.set(k, g);
    const model = `${p.meta.make}|${p.meta.model}`;
    const set = sizesByModel.get(model) ?? new Set<string>();
    set.add(`${Math.max(p.meta.widthPx, p.meta.heightPx)}x${Math.min(p.meta.widthPx, p.meta.heightPx)}`);
    sizesByModel.set(model, set);
    if ((p.meta.digitalZoom ?? 0) > 1.001) s.cropChanged = true;
    if (!isIncluded(p)) continue;
    s.included++;
    g.included++;
    if (p.meta.lat != null) s.withGps++; else s.withoutGps++;
    if (p.meta.relAltM != null) s.withRelAlt++;
    const t = p.meta.takenAt;
    if (t) { if (!s.firstTime || t < s.firstTime) s.firstTime = t; if (!s.lastTime || t > s.lastTime) s.lastTime = t; }
  }
  for (const set of sizesByModel.values()) if (set.size > 1) s.cropChanged = true;
  s.groups = [...groups.values()].sort((a, b) => b.count - a.count);
  return s;
}

/** Problems that stop a build, in plain words (empty = ready). */
export function intakeBlockers(s: IntakeSummary): string[] {
  const out: string[] = [];
  if (s.included === 0) out.push("No photos are included.");
  else if (s.included < 5) out.push(`Only ${s.included} photo${s.included === 1 ? " is" : "s are"} included. A model needs many overlapping photos of the same place (at least 5, usually dozens).`);
  return out;
}

/** Warnings shown above the list (the build can still go ahead). */
export function intakeWarnings(s: IntakeSummary): string[] {
  const out: string[] = [];
  if (s.groups.length > 1) out.push(`${s.groups.length} different cameras or lens settings. Each is matched as its own group; a group with few photos may not join the model.`);
  if (s.cropChanged) out.push("Some photos were taken at a different size or with digital zoom (cropped). They're grouped separately.");
  if (s.included > 0 && s.withoutGps === s.included) out.push("No photo has a GPS position. The model can still be built, but only at a local scale: no feet, acres or map position.");
  else if (s.withoutGps > 0) out.push(`${s.withoutGps} included photo${s.withoutGps === 1 ? " has" : "s have"} no GPS position. ${s.withoutGps === 1 ? "It" : "They"} can still help the model.`);
  if (s.putBack > 0) out.push(`${s.putBack} flagged photo${s.putBack === 1 ? " was" : "s were"} put back by you.`);
  return out;
}

/** Camera positions (where each photo was taken, not what it shows) in metres east/north of their middle. */
export function cameraPositions(list: IntakePhoto[]): Array<{ index: number; x: number; y: number; included: boolean }> {
  const withPos = list.filter((p) => p.meta.lat != null && p.meta.lon != null);
  if (!withPos.length) return [];
  const mid = centroid(withPos.map((p) => ({ lat: p.meta.lat!, lon: p.meta.lon! })));
  return withPos.map((p) => { const q = toLocal(mid, { lat: p.meta.lat!, lon: p.meta.lon! }); return { index: p.index, x: q.x, y: q.y, included: isIncluded(p) }; });
}
