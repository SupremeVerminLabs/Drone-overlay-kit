// Models project folder: project.json (photos without their paths, settings, job, revisions) plus results/rev-N
// folders. A new build becomes a new revision; it becomes the active one only after it validates, and older
// revisions stay on disk until the pilot deletes them. Pure helpers here; the Windows side does the file work.
import type { IntakePhoto } from "./intake";
import { DEFAULT_BUILD, type BuildSettings } from "./scale";
import { DEFAULT_PROCESSOR_URL } from "./processor";

export interface Revision {
  n: number;
  createdAt: string;
  /** NodeODM task id it came from. */
  uuid: string;
  /** Paths inside results/rev-N. */
  files: string[];
  pointCloud: string | null;
  points: number;
}

export interface ModelsProject {
  format: "dronesurvey-models";
  version: 1;
  name: string;
  createdAt: string;
  /** Name of a mission this project goes with, if the pilot linked one. */
  mission: string | null;
  photos: IntakePhoto[];
  build: BuildSettings;
  control: { name: string; text: string } | null;
  processorUrl: string;
  /** A job still on the processor (so it can be followed after a restart). */
  job: { uuid: string; startedAt: string } | null;
  revisions: Revision[];
  active: number | null;
  /** Where the pilot clicked each checkpoint marker's centre on a version's model: revision -> name -> model grid e, n, z (m). */
  checkPicks: Record<string, Record<string, [number, number, number]>>;
}

export function newProject(name: string, now = new Date()): ModelsProject {
  return { format: "dronesurvey-models", version: 1, name, createdAt: now.toISOString(), mission: null, photos: [], build: structuredClone(DEFAULT_BUILD), control: null, processorUrl: DEFAULT_PROCESSOR_URL, job: null, revisions: [], active: null, checkPicks: {} };
}

/** Reads project.json text, or throws plain words. Unknown fields are ignored; a newer version is refused. */
export function parseProject(text: string): ModelsProject {
  let j: Partial<ModelsProject>;
  try { j = JSON.parse(text) as Partial<ModelsProject>; } catch { throw new Error("The project file isn't readable."); }
  if (j.format !== "dronesurvey-models") throw new Error("This folder's project.json isn't a DroneSurvey models project.");
  if (typeof j.version !== "number" || j.version > 1) throw new Error("This project was made by a newer planner. Update the planner to open it.");
  const base = newProject(String(j.name ?? "Model"));
  return {
    ...base, ...j, format: "dronesurvey-models", version: 1,
    photos: Array.isArray(j.photos) ? j.photos : [],
    build: { ...base.build, ...(j.build ?? {}), outputs: { ...base.build.outputs, ...(j.build?.outputs ?? {}) } },
    revisions: Array.isArray(j.revisions) ? j.revisions : [],
    checkPicks: j.checkPicks && typeof j.checkPicks === "object" ? j.checkPicks : {},
  };
}

export const nextRevision = (p: ModelsProject) => p.revisions.reduce((m, r) => Math.max(m, r.n), 0) + 1;

/** The point cloud to show from a revision's files, best first. */
export function pickPointCloud(files: string[]): string | null {
  const prefs = [/odm_georeferencing\/odm_georeferenced_model\.laz$/i, /odm_georeferencing\/odm_georeferenced_model\.las$/i, /odm_georeferenced_model\.(laz|las)$/i, /odm_filterpoints\/point_cloud\.ply$/i, /\.(laz|las|ply)$/i];
  for (const re of prefs) { const f = files.find((x) => re.test(x)); if (f) return f; }
  return null;
}

/** Plain list of what a revision holds. */
export function revisionProducts(files: string[]): string[] {
  const out: string[] = [];
  if (pickPointCloud(files)) out.push("point cloud");
  if (files.some((f) => /odm_textured_model(_geo)?\.obj$/i.test(f))) out.push("textured mesh");
  if (files.some((f) => /odm_orthophoto\.tif$/i.test(f))) out.push("overhead picture");
  if (files.some((f) => /dsm\.tif$/i.test(f))) out.push("top-surface heights");
  if (files.some((f) => /dtm\.tif$/i.test(f))) out.push("photo ground estimate");
  return out;
}
