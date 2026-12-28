// Opening, saving, exporting and importing files. Uses Windows' dialogs through window.planner in the app, and an
// <input type=file> / download link when the page runs in a plain browser (npm run dev).
import type { OpenedFile, FileKind } from "../../electron/bridge";
import type { Plan, RouteWaypoint } from "../core/types";
import { buildMissionFile, parseMissionFile, serializeMission, type MissionFileJson, type SurfaceSaveInfo } from "../core/missionFile";
import { exportKml, exportKmz, importKml, importKmz, type ImportResult } from "../core/kml";
import type { Computed } from "./compute";
import JSZip from "jszip";
import { aiCheckPackFiles } from "../core/aiCheckPack";

const enc = new TextEncoder();
const dec = new TextDecoder();

export function appVersion(): string {
  return window.planner?.version || "dev";
}

const EXT: Record<FileKind, string> = { mission: ".dsmission", kml: ".kml", kmz: ".kmz" };
const MIME: Record<FileKind, string> = { mission: "application/json", kml: "application/vnd.google-earth.kml+xml", kmz: "application/vnd.google-earth.kmz" };

/** Shows an open dialog. null when cancelled. */
export async function pickFile(kinds: FileKind[]): Promise<OpenedFile | null> {
  if (window.planner) return window.planner.openFile(kinds);
  return new Promise((resolve) => {
    const input = document.createElement("input");
    input.type = "file";
    input.accept = kinds.map((k) => EXT[k]).join(",");
    input.addEventListener("change", async () => {
      const f = input.files?.[0];
      if (!f) { resolve(null); return; }
      resolve({ name: f.name, data: new Uint8Array(await f.arrayBuffer()) });
    });
    input.addEventListener("cancel", () => resolve(null));
    input.click();
  });
}

/** Shows a save dialog (or downloads in a browser). Returns the saved name, or null when cancelled. */
export async function writeFile(name: string, kind: FileKind, data: Uint8Array): Promise<string | null> {
  if (window.planner) return window.planner.saveFile(name, kind, data);
  const file = name.toLowerCase().endsWith(EXT[kind]) ? name : `${name}${EXT[kind]}`;
  const blob = new Blob([data as BlobPart], { type: MIME[kind] });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = file;
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 5000);
  return file;
}

export function kindOf(name: string): FileKind | null {
  const n = name.toLowerCase();
  if (n.endsWith(".dsmission")) return "mission";
  if (n.endsWith(".kml")) return "kml";
  if (n.endsWith(".kmz")) return "kmz";
  return null;
}

export type Opened =
  | { kind: "mission"; plan: Plan; route: RouteWaypoint[]; json: unknown }
  | { kind: "import"; result: ImportResult };

/** Reads a mission, KML or KMZ file. Throws an Error with a plain reason when it can't. */
export async function readOpened(file: OpenedFile): Promise<Opened> {
  const kind = kindOf(file.name);
  if (kind === "mission") {
    const text = dec.decode(file.data);
    const r = parseMissionFile(text);
    return { kind: "mission", plan: r.plan, route: r.route, json: JSON.parse(text) };
  }
  if (kind === "kml") return { kind: "import", result: importKml(dec.decode(file.data), new DOMParser()) };
  if (kind === "kmz") return { kind: "import", result: await importKmz(file.data, new DOMParser()) };
  throw new Error(`"${file.name}" isn't a .dsmission, .kml or .kmz file.`);
}

/** A file name from the plan's name. */
export function baseName(plan: Plan): string {
  return (plan.name.trim() || "mission").replace(/[\\/:*?"<>|]+/g, "-").slice(0, 100);
}

/** The mission file a save would write right now. Throws HeightsIncompleteError when terrain follow can't be applied. */
export function missionJson(plan: Plan, c: Computed): MissionFileJson {
  return buildMissionFile(plan, c.route, c.est, appVersion(), new Date().toISOString(), c.takeoffGroundM, undefined, surfaceSaveInfo(c), c.powerLineFile);
}

/** What the save needs to know about the obstacle heights (above-obstacles mode), or null in ground mode. */
export function surfaceSaveInfo(c: Computed): SurfaceSaveInfo | null {
  const r = c.surfaceReport;
  return r ? { blocked: r.blocked, lines: r.blockLines, sources: c.surface?.sources ?? [] } : null;
}

/** The exact bytes a mission file is written as (Save and Send to phone both use this). */
export function missionBytes(file: MissionFileJson): Uint8Array {
  return enc.encode(serializeMission(file));
}

/** Writes a mission file through the save dialog, suggesting defaultName. Returns the saved name, or null when cancelled. */
export async function writeMission(file: MissionFileJson, defaultName: string): Promise<string | null> {
  return writeFile(defaultName, "mission", missionBytes(file));
}

export async function saveMission(plan: Plan, c: Computed): Promise<string | null> {
  return writeMission(missionJson(plan, c), baseName(plan));
}

export async function saveKml(plan: Plan, c: Computed): Promise<string | null> {
  return writeFile(baseName(plan), "kml", enc.encode(exportKml(plan, c.route)));
}

export async function saveKmz(plan: Plan, c: Computed): Promise<string | null> {
  return writeFile(baseName(plan), "kmz", await exportKmz(plan, c.route));
}

/**
 * File › Export AI check pack (docs/POWER_LINES.md): the mission, its route and power line crossings, and a ready-made
 * prompt, zipped, for an AI assistant with web access to check against the real terrain and obstacles. Throws the save's
 * own reason when the mission can't be written yet (heights incomplete). Returns the saved name, or null when cancelled.
 */
export async function saveAiCheckPack(plan: Plan, c: Computed): Promise<string | null> {
  const file = missionJson(plan, c);
  const lines = (c.powerLineFile ?? []).map((l) => ({ id: l.id, name: l.name, pts: l.pts }));
  const files = aiCheckPackFiles({
    plan, route: c.route, takeoffGroundM: c.takeoffGroundM, readouts: c.powerLines ?? [], lines,
    missionText: serializeMission(file), kmlText: exportKml(plan, c.route), nowIso: new Date().toISOString(), appVersion: appVersion(),
  });
  const zip = new JSZip();
  for (const [name, text] of Object.entries(files)) zip.file(name, text);
  const data = await zip.generateAsync({ type: "uint8array", compression: "DEFLATE" });
  const name = `${baseName(plan)} AI check pack`;
  if (window.planner) return window.planner.saveFile(name, "zip", data);
  const blob = new Blob([data as BlobPart], { type: "application/zip" });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = `${name}.zip`;
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 5000);
  return `${name}.zip`;
}
