// A progress record saved from the phone (Missions › review › progress card › Save progress file): which spots of a mission
// the phone counts as done. Same text the app keeps for itself (app core/MissionProgress.kt, "# DroneSurvey mission progress
// v1"). The planner only shows it and picks the start spot from it; nothing is marked flown in the mission file.

export const PROGRESS_HEAD = "# DroneSurvey mission progress v1";

export interface PhoneProgress {
  /** The mission file's SHA-256 (hex) as the phone received it. */
  sha256: string;
  name: string;
  total: number;
  /** Done spots, 0-based, sorted. */
  done: number[];
  /** When the phone last added a spot (ms since 1970), or 0. */
  updatedMs: number;
}

/** Reads a progress record; null when the text isn't one. Lines it can't read are skipped (as the phone does). */
export function parsePhoneProgress(text: string): PhoneProgress | null {
  const lines = text.split(/\r?\n/).filter((l) => l.trim());
  if (lines[0] !== PROGRESS_HEAD) return null;
  let key: string | null = null, name = "", total = 0, updatedMs = 0;
  const done = new Set<number>();
  for (const l of lines.slice(1)) {
    if (l.startsWith("key,")) key = l.slice(4);
    else if (l.startsWith("name,")) name = l.slice(5).slice(0, 200);
    else if (l.startsWith("total,")) total = Number(l.slice(6));
    else if (l.startsWith("updated,")) updatedMs = Number(l.slice(8)) || 0;
    else if (l.startsWith("done,")) { const i = Number(l.split(",")[1]); if (Number.isInteger(i)) done.add(i); }
    if (done.size > 100_000) break;
  }
  if (!key || !Number.isInteger(total) || total <= 0) return null;
  const sha = /^([0-9a-f]{64}):/i.exec(key)?.[1]?.toLowerCase() ?? "";
  return { sha256: sha, name, total, done: [...done].filter((i) => i >= 0 && i < total).sort((a, b) => a - b), updatedMs };
}

/** Where to carry on (0-based), as the phone works it out: the first spot not done after the highest done one, else the first not done. */
export function phoneResumeIndex(p: Pick<PhoneProgress, "done" | "total">): number | null {
  const d = new Set(p.done);
  if (!d.size || d.size >= p.total) return null;
  for (let i = Math.max(...d) + 1; i < p.total; i++) if (!d.has(i)) return i;
  for (let i = 0; i < p.total; i++) if (!d.has(i)) return i;
  return null;
}

/** "Done: spots 1–37, 50–60 of 120" (the phone's wording), or "Nothing done yet". */
export function phoneDoneWords(p: Pick<PhoneProgress, "done" | "total">): string {
  if (!p.done.length) return "Nothing done yet";
  if (p.done.length >= p.total) return `Done: all ${p.total} spots`;
  const runs: Array<[number, number]> = [];
  for (const i of p.done) { const r = runs[runs.length - 1]; if (r && i === r[1] + 1) r[1] = i; else runs.push([i, i]); }
  const one = ([a, b]: [number, number]) => (a === b ? `${a + 1}` : `${a + 1}–${b + 1}`);
  const shown = runs.slice(0, 3).map(one).join(", ") + (runs.length > 3 ? ` and ${runs.length - 3} more` : "");
  return `Done: ${runs.length === 1 && runs[0][0] === runs[0][1] ? "spot" : "spots"} ${shown} of ${p.total}`;
}
