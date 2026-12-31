// Export… and the interchange imports. Keeps three things apart, as the pilot asked:
//   - flight file: the .dsmission the DroneSurvey app flies on the Mavic Air 2 / Mini 2,
//   - overlay geometry: KML/KMZ for Google Earth and GIS,
//   - other software: Litchi CSV (a third-party flight app) and DJI WPML KMZ (interchange only; DJI Fly waypoint files
//     can't be flown by a Mavic Air 2 or Mini 2),
//   - DJI Fly waypoints (untested) for the DJI drones no other app can fly (Air 3, Mavic 3 / 4, Mini 4 / 5 Pro).
// Litchi and WPML always go through a preview that lists what the other format can't hold, before anything is saved.
import type { AnyFileKind, OpenedFile } from "../../electron/bridge";
import type { Plan } from "../core/types";
import type { ImportResult, LossNote } from "../core/importCommon";
import { exportLitchiCsv, importLitchiCsv, LITCHI_LABEL } from "../core/litchi";
import { exportWpmlKmz, WPML_EXPORT_WARNING } from "../core/wpml";
import { DJI_FLY_DRONES, DJI_FLY_WARNING, exportDjiFly, type DjiFlyDroneId } from "../core/djiFly";
import { baseName, type Opened } from "./files";
import type { Computed } from "./compute";
import { btn, h } from "./dom";

type NativeKind = "mission" | "kml" | "kmz";
type FormatId = NativeKind | "litchi" | "wpml" | "djifly";
type OtherFormat = "litchi" | "wpml" | "djifly";

export interface ExportDeps {
  plan(): Plan;
  /** The route as it is right now (recomputed). */
  computed(): Computed;
  /** The existing Save mission / Export KML / Export KMZ paths, with their own checks. */
  saveNative(kind: NativeKind): Promise<void>;
  /** The explicit "plan heights relative to launch instead" choice: terrain follow off, whole route recomputed. */
  launchRelative(): void;
  toast(text: string): void;
}

interface Format { id: FormatId; name: string; ext: string; tag: string; tagClass: string; text: string }

/** The export choices, each labelled with what it is for. Exported for tests and the smoke check. */
export const EXPORT_FORMATS: readonly Format[] = [
  {
    id: "mission", name: "DroneSurvey mission", ext: ".dsmission", tag: "Flight file: DroneSurvey app", tagClass: "fly",
    text: "What the DroneSurvey app flies on your Mavic Air 2 or Mini 2. Reopens here with every setting. This is the default and the only format the app executes.",
  },
  {
    id: "kml", name: "KML overlay", ext: ".kml", tag: "Overlay geometry", tagClass: "overlay",
    text: "The route and shapes for Google Earth or a GIS program, to look at or share. Not a flight file.",
  },
  {
    id: "kmz", name: "KMZ overlay", ext: ".kmz", tag: "Overlay geometry", tagClass: "overlay",
    text: "The same as KML, zipped. Not a flight file.",
  },
  {
    id: "litchi", name: "Litchi CSV", ext: ".csv", tag: "Third-party flight app", tagClass: "third",
    text: `${LITCHI_LABEL} Shows what Litchi can't hold before saving.`,
  },
  {
    id: "wpml", name: "DJI WPML KMZ", ext: ".kmz", tag: "Interchange only", tagClass: "interchange",
    text: "For other planning software. DJI Fly waypoint KMZ files can't be flown by a Mavic Air 2 or Mini 2; use the DroneSurvey mission for that. Shows what's lost before saving.",
  },
  {
    id: "djifly", name: "DJI Fly waypoints", ext: ".kmz", tag: "Flight file: DJI Fly (untested)", tagClass: "third",
    text: "For drones no other app can fly: Air 3 and 3S, Mavic 3 and 4 Pro, Mini 4 Pro and 5 Pro. DJI Fly flies it as a plain waypoint route, with none of this planner's safety checks. Shows what's lost before saving.",
  },
];

/** The DJI Fly drone picked last, for the next export. */
let djiFlyPick: DjiFlyDroneId = "MINI_4_PRO";

const KIND_LABEL: Record<LossNote["kind"], string> = { lost: "Not in the file", changed: "Converted", check: "Set or check by hand" };

let current: HTMLDialogElement | null = null;

function closeDialog(): void {
  current?.close();
  current?.remove();
  current = null;
}

function dialogShell(title: string): { dlg: HTMLDialogElement; body: HTMLElement; foot: HTMLElement } {
  closeDialog();
  const body = h("div", { class: "interop-body" });
  const foot = h("div", { class: "interop-foot" });
  const dlg = h("dialog", { id: "interop-dialog", class: "interop-dialog", "aria-label": title },
    h("h2", { text: title }), body, foot);
  dlg.addEventListener("close", () => { if (current === dlg) { dlg.remove(); current = null; } });
  document.body.append(dlg);
  current = dlg;
  dlg.showModal();
  return { dlg, body, foot };
}

/** Shows the Export… dialog. */
export function openExportDialog(deps: ExportDeps, initial?: OtherFormat): void {
  const { body, foot } = dialogShell("Export");
  let choice: FormatId = initial ?? "mission";
  const list = h("div", { class: "interop-formats", role: "radiogroup" });
  for (const f of EXPORT_FORMATS) {
    const input = h("input", { type: "radio", name: "interop-format", value: f.id, id: `interop-fmt-${f.id}` });
    input.checked = f.id === choice;
    input.addEventListener("change", () => { if (input.checked) choice = f.id; });
    list.append(h("label", { class: "interop-format", for: `interop-fmt-${f.id}` },
      input,
      h("span", { class: "interop-format-text" },
        h("b", {}, `${f.name} `, h("span", { class: "interop-ext", text: f.ext })),
        h("span", { class: `interop-tag interop-tag-${f.tagClass}`, text: f.tag }),
        h("span", { class: "interop-desc", text: f.text }))));
  }
  body.append(list);
  foot.append(
    btn("Cancel", closeDialog),
    btn("Next", () => void next(), "primary"),
  );
  async function next() {
    if (choice === "mission" || choice === "kml" || choice === "kmz") {
      closeDialog();
      await deps.saveNative(choice);
      return;
    }
    const c = deps.computed();
    if (c.route.length === 0) { window.alert("There's nothing to export yet: the route is empty. Add a shape first."); return; }
    // Same block as saving a flight file: with terrain follow on and ground heights missing, no file is written.
    if (c.heights.blocked || c.surfaceReport?.blocked) { showBlocked(deps, c, choice); return; }
    await showOther(deps, c, choice);
  }
  // Export > Litchi CSV or DJI WPML: straight to that format's preview (Back returns to the list).
  if (initial) void next();
}

/** Export blocked: terrain follow is on but the heights can't all be set against the ground. */
function showOther(deps: ExportDeps, c: Computed, choice: OtherFormat): Promise<void> | void {
  if (choice === "litchi") return showLitchiPreview(deps, c);
  if (choice === "djifly") return showDjiFlyPreview(deps, c);
  return showWpmlPreview(deps, c);
}

function showBlocked(deps: ExportDeps, c: Computed, choice: OtherFormat): void {
  const { body, foot } = dialogShell(choice === "litchi" ? "Export for Litchi" : choice === "djifly" ? "Export DJI Fly waypoints (untested)" : "Export DJI WPML KMZ (interchange only)");
  const above = !!c.surfaceReport?.blocked;
  body.append(
    h("p", { class: "interop-banner", text: above ? "Can't export yet: heights are set above obstacles, but the obstacle heights aren't complete." : "Can't export yet: terrain follow is on, but the heights can't all be set against the ground." }),
    h("ul", {}, ...[...c.heights.blockLines, ...(c.surfaceReport?.blockLines ?? [])].map((t) => h("li", { text: t }))),
    h("p", { text: "Wait for the ground heights to load, or plan every height relative to the launch point instead. That turns terrain follow off and recomputes the whole route." }),
  );
  foot.append(
    btn("Back", () => openExportDialog(deps)),
    btn("Cancel", closeDialog),
    btn("Plan heights relative to launch instead", () => {
      deps.launchRelative();
      const again = deps.computed();
      if (again.heights.blocked || again.surfaceReport?.blocked) showBlocked(deps, again, choice);
      else void showOther(deps, again, choice);
    }, "danger"),
  );
}

function reportList(notes: LossNote[], c: Computed): HTMLElement {
  const problems = c.warnings.filter((w) => w.level === "danger").length;
  const all = problems
    ? [{ kind: "check" as const, text: `This mission has ${problems} problem${problems === 1 ? "" : "s"} in the Warnings list. The other program won't show ${problems === 1 ? "it" : "them"}.` }, ...notes]
    : notes;
  const wrap = h("div", { class: "interop-report" });
  for (const kind of ["lost", "changed", "check"] as const) {
    const items = all.filter((n) => n.kind === kind);
    if (!items.length) continue;
    wrap.append(h("h3", { class: `interop-kind interop-kind-${kind}`, text: KIND_LABEL[kind] }));
    wrap.append(h("ul", {}, ...items.map((n) => h("li", { text: n.text }))));
  }
  return wrap;
}

function previewShell(deps: ExportDeps, title: string, banner: string, notes: LossNote[], c: Computed, sample: string, sampleTitle: string, saveText: string, onSave: () => Promise<void>, top?: HTMLElement) {
  const { body, foot } = dialogShell(title);
  if (top) body.append(top);
  body.append(
    h("p", { class: "interop-banner", text: banner }),
    reportList(notes, c),
    h("h3", { class: "interop-kind", text: sampleTitle }),
    h("pre", { class: "interop-sample", text: sample }),
  );
  foot.append(
    btn("Back", () => openExportDialog(deps)),
    btn("Cancel", closeDialog),
    btn(saveText, () => void onSave(), "primary"),
  );
}

function showLitchiPreview(deps: ExportDeps, c: Computed): void {
  const plan = deps.plan();
  const out = exportLitchiCsv(plan, c.route);
  const lines = out.csv.split("\r\n");
  const sample = lines.slice(0, 6).join("\n") + (lines.length > 6 ? `\n… ${lines.length - 6} more row${lines.length - 6 === 1 ? "" : "s"}` : "");
  previewShell(deps, "Export for Litchi", LITCHI_LABEL, out.report.filter((n) => n.text !== LITCHI_LABEL), c, sample, `First rows (${out.rows.length} waypoint${out.rows.length === 1 ? "" : "s"})`, "Save .csv…", async () => {
    const name = await writeAny(`${baseName(plan)} (Litchi)`, "csv", new TextEncoder().encode(out.csv));
    if (name) { closeDialog(); deps.toast(`Exported ${name} for Litchi. Not tested on your aircraft from this planner.`); }
  });
}

async function showWpmlPreview(deps: ExportDeps, c: Computed): Promise<void> {
  const plan = deps.plan();
  const out = await exportWpmlKmz(plan, c.route);
  const lines = out.files.waylines.split("\n");
  const sample = lines.slice(0, 6).map((l) => (l.length > 400 ? `${l.slice(0, 400)}…` : l)).join("\n") + (lines.length > 6 ? `\n… ${lines.length - 6} more line${lines.length - 6 === 1 ? "" : "s"}` : "");
  previewShell(deps, "Export DJI WPML KMZ (interchange only)", WPML_EXPORT_WARNING, out.report.slice(1), c, sample, "Start of wpmz/waylines.wpml", "Save .kmz…", async () => {
    const name = await writeAny(`${baseName(plan)} (DJI WPML interchange)`, "kmz", out.bytes);
    if (name) { closeDialog(); deps.toast(`Exported ${name}. Interchange only: a Mavic Air 2 or Mini 2 can't fly it.`); }
  });
}

async function showDjiFlyPreview(deps: ExportDeps, c: Computed): Promise<void> {
  const plan = deps.plan();
  const pick = h("select", { id: "djifly-drone", "aria-label": "Drone in DJI Fly" });
  for (const d of DJI_FLY_DRONES) {
    const o = h("option", { value: d.id, text: d.waypoints ? d.label : `${d.label} (no waypoints in DJI Fly)` });
    o.selected = d.id === djiFlyPick;
    pick.append(o);
  }
  pick.addEventListener("change", () => { djiFlyPick = pick.value as DjiFlyDroneId; void showDjiFlyPreview(deps, c); });
  const top = h("label", { class: "interop-drone" }, "Drone: ", pick);
  let out: Awaited<ReturnType<typeof exportDjiFly>>;
  try {
    out = await exportDjiFly(plan, c.route, djiFlyPick);
  } catch (e) {
    const { body, foot } = dialogShell("Export DJI Fly waypoints (untested)");
    body.append(top, h("p", { class: "interop-banner", text: (e as Error).message }));
    foot.append(btn("Back", () => openExportDialog(deps)), btn("Cancel", closeDialog));
    return;
  }
  const lines = out.first.waylines.split("\n");
  const sample = lines.slice(0, 6).map((l) => (l.length > 400 ? `${l.slice(0, 400)}…` : l)).join("\n") + (lines.length > 6 ? `\n… ${lines.length - 6} more line${lines.length - 6 === 1 ? "" : "s"}` : "");
  const label = DJI_FLY_DRONES.find((d) => d.id === djiFlyPick)!.label.replace(/^DJI /, "");
  previewShell(deps, "Export DJI Fly waypoints (untested)", DJI_FLY_WARNING, out.report, c, sample, out.zipped ? `Start of part 1 of ${out.parts}` : "Start of wpmz/waylines.wpml", out.zipped ? "Save .zip…" : "Save .kmz…", async () => {
    const name = await writeAny(`${baseName(plan)} (DJI Fly, ${label})`, out.zipped ? "zip" : "kmz", out.bytes);
    if (name) { closeDialog(); deps.toast(`Exported ${name} for DJI Fly. Untested: check the route on DJI Fly's map before flying.`); }
  }, top);
}

const EXT: Record<AnyFileKind, string> = { mission: ".dsmission", kml: ".kml", kmz: ".kmz", csv: ".csv", zip: ".zip" };
const MIME: Record<AnyFileKind, string> = { mission: "application/json", kml: "application/vnd.google-earth.kml+xml", kmz: "application/vnd.google-earth.kmz", csv: "text/csv", zip: "application/zip" };

/** Save dialog in the app, download in a plain browser. Returns the saved name, or null when cancelled. */
async function writeAny(name: string, kind: AnyFileKind, data: Uint8Array): Promise<string | null> {
  if (window.planner) return window.planner.saveFile(name, kind, data);
  const file = name.toLowerCase().endsWith(EXT[kind]) ? name : `${name}${EXT[kind]}`;
  const url = URL.createObjectURL(new Blob([data as BlobPart], { type: MIME[kind] }));
  const a = h("a", { href: url, download: file });
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 5000);
  return file;
}

/** Open dialog for Import: KML, KMZ (plain or DJI WPML) and Litchi CSV. null when cancelled. */
export async function pickImportFile(): Promise<OpenedFile | null> {
  const kinds: AnyFileKind[] = ["kml", "kmz", "csv"];
  if (window.planner) return window.planner.openFile(kinds);
  return new Promise((resolve) => {
    const input = h("input", { type: "file", accept: kinds.map((k) => EXT[k]).join(",") });
    input.addEventListener("change", async () => {
      const f = input.files?.[0];
      resolve(f ? { name: f.name, data: new Uint8Array(await f.arrayBuffer()) } : null);
    });
    input.addEventListener("cancel", () => resolve(null));
    input.click();
  });
}

/** Reads the interchange files files.ts doesn't know (Litchi .csv). null for anything else. Throws plain errors. */
export function readInteropFile(file: OpenedFile): Opened | null {
  if (!file.name.toLowerCase().endsWith(".csv")) return null;
  const name = file.name.replace(/\.csv$/i, "").slice(0, 80) || "Litchi mission";
  return { kind: "import", result: importLitchiCsv(new TextDecoder().decode(file.data), name) };
}

/** A line to add to an import's notes when its heights won't fly as in the file with the current terrain follow. */
export function interopHeightAdvice(result: ImportResult, terrainFollow: boolean): string[] {
  if (result.heightRef === "aboveTakeoff" && terrainFollow) {
    return ["Terrain follow is on in this mission. To fly these heights exactly as the file did (above takeoff), turn terrain follow off in Mission settings. Nothing was changed for you."];
  }
  if (result.heightRef === "aboveGround" && !terrainFollow) {
    return ["Terrain follow is off in this mission, so these heights would be flown above the takeoff point. Turn terrain follow on in Mission settings to follow the ground. Nothing was changed for you."];
  }
  return [];
}
