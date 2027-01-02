// File › Models… (Woodlands phase 1, docs/WOODLANDS.md): build a model from photos with a local processor and review
// it against ground data. Steps: choose (W01), photos (W02), scale and outputs (W03), build (W04), view (W05-W07),
// ground (W08-W11, W17), export (W15, W16, W18, W19). Nothing here flies a drone; the close-up route (closeupPanel.ts) goes to the mission for review.
// The decisions (flags, scale, alignment, thinning, file formats) live in core/models; this file draws and wires.
import "./models.css";
import type { ModelsBridge, OpenedFile } from "../../../electron/bridge";
import { bbox, type BBox } from "../../core/geo";
import { fromUtm } from "../../core/utm";
import { validArea, type DownloadKind } from "../../core/areaDownloads";
import { openAreaDownloads } from "../areaDownloads";
import { btn, h } from "../dom";
import { mToFt } from "../units";
import { cameraPositions, flagPhotos, intakeBlockers, intakeWarnings, isIncluded, summarize, togglePhoto } from "../../core/models/intake";
import { opticsKey, opticsLabel } from "../../core/models/photoMeta";
import { cameraKey, shutterPlan } from "../../core/models/rollingShutter";
import { checkControl, controlFileForProcessor, effectiveScale, HEIGHT_REF_TEXT, parseControlFile, processorOptions, SCALE_TEXT, type ControlFile, type HeightRef, type Quality, type ScaleMode } from "../../core/models/scale";
import { capabilityCheck, checkProcessorUrl, NO_PROCESSOR_STEPS, type JobStatus, type ProcessorInfo } from "../../core/models/processor";
import { newProject, parseProject, revisionProducts, type ModelsProject } from "../../core/models/project";
import { coverageCell, coverageGrid, thinCloud, zNear, type Coverage, type PointCloud, type VerticalRef } from "../../core/models/pointCloud";
import { alignment, groundInFrame, groundPoints, groundSupport, VERTICAL_TEXT, type Alignment, type GroundGrid, type GroundSource, type ModelFrame, type SupportStats } from "../../core/models/ground";
import { readGlb, writePointsGlb } from "../../core/models/glb";
import { readReviewPackage, writeReviewPackage, REVIEW_MAX_POINTS } from "../../core/models/reviewPackage";
import { PHONE_MAP_MAX_SIDE, readOrthophoto, readPhoneMap, writePhoneMap } from "../../core/models/phoneMap";
import { productKind, provenanceJson, type ProductRecord } from "../../core/models/provenance";
import { checkpointReport, controlInFrame, parsePoints, pointsTxt, REPORT_LIMITS, spotsKml, suggestMarkerSpots, utmHeaderFor, type CheckReport, type MarkerSpot, type PointsFile } from "../../core/models/markers";
import { GRADE_TEXT, qualityReport, readOdmStats, statsFile, type QualityReport } from "../../core/models/quality";
import { GroundModel, readGeoTiff } from "../../core/geotiff";
import { loadCloud } from "./loadCloud";
import { readIntake } from "./intakeRun";
import { PointViewer, type Layer } from "./viewer";
import { PanoramaPane } from "./panorama";
import { PhotoHintsPane, type HintTag } from "./photoHintsPane";
import { MissedPhotosPane, type MissedHost } from "./missedPhotos";
import { ChangePane } from "./change";
import { contourCard } from "./contours";
import { coveredText, RedactPane, REDACT_LIMITS, Redactor } from "./redact";
import { closeupLines, closeupPanel } from "./closeupPanel";
import { closeupArea, closeupRoute, type Closeup } from "../../core/closeup";
import type { DroneKind, ElevationFn, LatLon } from "../../core/types";
import { describe as measureLines, outlineBox, pointSurface, type P3, type Tool } from "../../core/measure";

type Step = "start" | "pano" | "redact" | "hints" | "missed" | "photos" | "scale" | "build" | "view" | "ground" | "change" | "export";
const STEPS: Array<[Step, string]> = [["photos", "1 Photos"], ["scale", "2 Scale and outputs"], ["build", "3 Build"], ["view", "4 View"], ["ground", "5 Ground"], ["change", "6 Change"], ["export", "7 Export"]];
const ACTIVE_STATES = ["uploading", "queued", "running", "downloading", "installing"];

const fmtM = (m: number, scale: ScaleMode) => (scale === "local" ? `${m.toFixed(1)} model units` : `${Math.round(mToFt(m)).toLocaleString("en-US")} ft${scale === "approximate" ? " (approx.)" : ""}`);
const mb = (b: number) => (b >= 2 ** 30 ? `${(b / 2 ** 30).toFixed(1)} GB` : `${Math.max(0.1, b / 2 ** 20).toFixed(1)} MB`);

export interface ModelsHost extends MissedHost {
  /** The open mission's name (for linking a project to it), or "". */
  missionName(): string;
  /** Marks photos with hints on the planner's map (none clears them). */
  showHints(tags: HintTag[]): void;
  /** Ground heights round these points, once they're loaded. */
  groundFor(points: LatLon[]): Promise<ElevationFn>;
  drone(): DroneKind;
  /** Puts a close-up route in the open mission; says why not when it can't. */
  addCloseup(name: string, route: Closeup): string | null;
  version: string;
  /** The main window's mission area or map view, for downloads when no model is open. */
  downloadArea?(): { area: BBox | null; label: string };
  /** The open mission's route area, for laying out ground markers. */
  markerArea?(): { area: BBox; label: string } | null;
}

export class ModelsWorkspace {
  private dlg: HTMLDialogElement | null = null;
  private body!: HTMLElement;
  private nav!: HTMLElement;
  private step: Step = "start";
  private project: ModelsProject | null = null;
  private folder = "";
  private control: ControlFile | null = null;
  /** Ground markers: the suggested spots, the surveyed points loaded, and the checkpoint being clicked on the model. */
  private spots: { list: MarkerSpot[]; label: string } | null = null;
  private points: { name: string; file: PointsFile } | null = null;
  private marking: string | null = null;
  private info: ProcessorInfo | null = null;
  private procError = "";
  private procNone = false;
  private status: JobStatus | null = null;
  private busy = "";
  private cloud: PointCloud | null = null;
  private cloudLabel = "";
  private cloudRevision: number | null = null;
  private coverage: Coverage | null = null;
  private frame: ModelFrame | null = null;
  private ground: { source: GroundSource; grid: GroundGrid | { error: string }; stats: SupportStats | null } | null = null;
  private confirmed = false;
  private shift = { x: 0, y: 0 };
  private align: Alignment | null = null;
  private viewer: PointViewer | null = null;
  private viewerError = "";
  private canvas: HTMLCanvasElement | null = null;
  private showUnsupported = false;
  private photoBlockers: string[] = [];
  /** The overhead picture shown under a version in Build › Results. */
  private overhead: { n: number; url: string; w: number; h: number; full: boolean } | null = null;
  /** Quality verdict per revision, read from OpenDroneMap's report; "loading" while it is being read. */
  private quality = new Map<number, QualityReport | { error: string } | "loading">();
  /** The measurement in the model view: which tool, the points clicked, and whether it's finished. */
  private measure: { tool: Tool | null; pts: P3[]; done: boolean } = { tool: null, pts: [], done: false };
  private pano = new PanoramaPane(() => this.render(), () => this.go("start"));
  private hints = new PhotoHintsPane(() => this.render(), () => this.go("start"), (tags) => { if (tags.length) this.close(); this.host.showHints(tags); });
  private redact = new RedactPane(() => this.render(), () => this.go("start"));
  private missed = new MissedPhotosPane(() => this.render(), () => this.go("start"), () => this.close(), () => this.host);
  /** Blur faces and plates in the phone map's overhead picture (off unless ticked, for each save). */
  private blurMap = false;
  private change = new ChangePane({
    open: () => this.cloud ? { cloud: this.cloud, label: this.cloudLabel, revision: this.cloudRevision, surveyed: this.frame?.scale === "surveyed" } : null,
    versions: () => (this.project?.revisions ?? []).filter((r) => r.pointCloud).map((r) => ({ n: r.n, when: r.createdAt.slice(0, 10) })),
    readVersion: async (n) => {
      const r = this.project!.revisions.find((x) => x.n === n)!;
      const f = await this.api!.readResult(`rev-${n}/${r.pointCloud}`);
      if ("error" in f) throw new Error(f.error);
      return { cloud: await loadCloud(f.name, f.data), label: `Version ${n}` };
    },
    readFile: async () => {
      const f = await this.api!.openFile("cloud");
      if (!f) return null;
      if ("error" in f) throw new Error(f.error);
      return { cloud: await loadCloud(f.name, f.data), label: f.name };
    },
    busy: (text, f) => this.withBusy(text, f),
    savePng: (name, png) => this.saveChecked(name, "png", png),
  });

  constructor(private host: ModelsHost) {
    window.planner?.models?.onJobStatus((s) => this.onStatus(s));
  }

  private get api(): ModelsBridge | null { return window.planner?.models ?? null; }
  get visible(): boolean { return !!this.dlg?.open; }

  open(): void {
    if (!this.dlg) this.build();
    if (!this.dlg!.open) this.dlg!.showModal();
    this.render();
  }

  close(): void { this.dlg?.close(); }

  private build(): void {
    this.nav = h("nav", { class: "models-nav", "aria-label": "Model steps" });
    this.body = h("div", { class: "models-body", id: "models-body" });
    const closeBtn = btn("Close", () => this.close(), "", "Closes Models. A build on the processor keeps going.");
    closeBtn.id = "models-close";
    this.dlg = h("dialog", { class: "models-dialog", id: "models-dialog", "aria-label": "Models" },
      h("header", { class: "models-head" }, h("h2", {}, "Models"), h("span", { class: "models-sub", id: "models-project" }), h("span", { class: "models-note" }, "Works on photos and models after a flight. Nothing here flies a drone."), closeBtn),
      h("div", { class: "models-main" }, this.nav, this.body));
    this.dlg.addEventListener("cancel", (e) => { if (this.busy) e.preventDefault(); });
    document.body.append(this.dlg);
  }

  private go(s: Step): void { this.step = s; this.render(); }

  private render(): void {
    if (!this.dlg) return;
    document.getElementById("models-project")!.textContent = this.project ? `${this.project.name}${this.folder ? ` · folder ${this.folder}` : ""}` : this.cloud ? this.cloudLabel : "";
    this.nav.replaceChildren(...(["start", "pano", "redact", "hints", "missed"].includes(this.step) ? [] : STEPS.map(([s, label]) => {
      const b = btn(label, () => this.go(s), s === this.step ? "models-step on" : "models-step");
      b.dataset.step = s;
      if (!this.project && ["photos", "scale", "build"].includes(s)) b.disabled = true;
      return b;
    })));
    const pane = h("section", { class: "models-pane", id: `models-${this.step}` });
    if (this.busy) pane.append(h("p", { class: "models-busy", id: "models-busy", role: "status" }, this.busy));
    // Measuring belongs to the View step; other steps' views don't take or show measuring clicks.
    if (this.viewer && this.step !== "view") { this.viewer.onPick = undefined; this.viewer.marks = null; }
    ({ start: () => this.renderStart(pane), pano: () => this.pano.render(pane), redact: () => this.redact.render(pane), hints: () => this.hints.render(pane), missed: () => this.missed.render(pane), photos: () => this.renderPhotos(pane), scale: () => this.renderScale(pane), build: () => this.renderBuild(pane), view: () => this.renderView(pane), ground: () => this.renderGround(pane), change: () => this.change.render(pane), export: () => this.renderExport(pane) })[this.step]();
    this.body.replaceChildren(pane);
  }

  private async withBusy<T>(text: string, f: () => Promise<T>): Promise<T | undefined> {
    this.busy = text; this.render();
    try { return await f(); }
    catch (e) { window.alert((e as Error).message); return undefined; }
    finally { this.busy = ""; this.render(); }
  }

  private async save(): Promise<void> {
    if (this.project && this.api) {
      const r = await this.api.saveProject(JSON.stringify(this.project));
      if (r.error) window.alert(`The project couldn't be saved: ${r.error}`);
    }
  }

  // ------------------------------------------------------------------------------------------------- W01

  private renderStart(pane: HTMLElement): void {
    const mission = this.host.missionName();
    const link = h("input", { type: "checkbox", id: "models-link-mission", checked: !!mission, disabled: !mission });
    const name = h("input", { type: "text", id: "models-name", value: mission || "Property model", maxlength: 80 });
    pane.append(
      h("h3", {}, "What do you want to make?"),
      h("div", { class: "models-cards" },
        h("div", { class: "models-card" }, h("h4", {}, "Build a model from photos"),
          h("p", {}, "Turn overlapping drone photos into a 3D point model you can turn, compare with ground data and share. Needs a free processor running on this PC (you'll be shown how)."),
          h("label", { class: "models-field" }, "Name", name),
          h("label", { class: "models-check" }, link, mission ? ` Goes with the open mission "${mission}"` : " No mission is open (a plain folder of photos is fine)"),
          this.cmd("Start a new project…", "models-new", () => void this.newProject(name.value.trim() || "Property model", link.checked ? mission : null), !this.api)),
        h("div", { class: "models-card" }, h("h4", {}, "Open a model project"), h("p", {}, "Pick up where you left off, follow a build still on the processor, or open an earlier result."),
          this.cmd("Open project…", "models-open", () => void this.openProject(), !this.api)),
        h("div", { class: "models-card" }, h("h4", {}, "Stitch a 360 panorama"), h("p", {}, "Join the photos of a panorama spot into one 360 picture you can look around in and save. Runs on this PC; no processor needed."),
          this.cmd("Stitch a 360 panorama…", "models-pano", () => this.go("pano"))),
        h("div", { class: "models-card" }, h("h4", {}, "Look for likely problems in photos"), h("p", {}, "Get hints of cracks, rust, missing or loose parts, plants on lines and standing water in your photos, to check yourself. Runs on this PC."),
          this.cmd("Look over photos…", "models-hints", () => this.go("hints"))),
        h("div", { class: "models-card" }, h("h4", {}, "Check for missed photos"), h("p", {}, "See which photo spots of the open mission have no photo file, and make a short mission to take those again. Runs on this PC."),
          this.cmd("Check for missed photos", "models-missed", () => this.go("missed"))),
        h("div", { class: "models-card" }, h("h4", {}, "Blur faces and number plates"), h("p", {}, "Make blurred copies of drone photos before you share them. Runs on this PC; the originals stay as they are."),
          this.cmd("Blur faces and number plates…", "models-redact", () => this.go("redact"))),
        h("div", { class: "models-card" }, h("h4", {}, "Look at a point cloud"), h("p", {}, "Open a LAS, LAZ or PLY file to turn it around and compare it with ground data. Nothing is built."),
          h("div", { class: "models-row" }, this.cmd("Open point cloud…", "models-open-cloud", () => void this.openCloudFile(), !this.api),
            this.cmd("Download USGS lidar…", "models-download-cloud", () => this.downloadCloud(), !this.api, "")))),
      ...(this.api ? [] : [h("p", { class: "models-warn" }, "Models needs the Windows app (the page in a browser can't read folders or reach a processor).")]),
      h("p", { class: "models-small" }, "Ground data is optional for a model. A model shows only what the cameras saw: gaps under trees stay gaps."));
  }

  private cmd(text: string, id: string, f: () => void, disabled = false, cls = "primary"): HTMLButtonElement {
    const b = btn(text, f, cls);
    b.id = id;
    b.disabled = disabled || !!this.busy;
    return b;
  }

  private async newProject(name: string, mission: string | null): Promise<void> {
    const r = await this.api!.project("new");
    if (!r) return;
    if ("error" in r) { window.alert(r.error); return; }
    this.resetModel();
    this.project = newProject(name);
    this.project.mission = mission;
    this.folder = r.folder;
    await this.save();
    this.go("photos");
  }

  private async openProject(): Promise<void> {
    const r = await this.api!.project("open");
    if (!r) return;
    if ("error" in r) { window.alert(r.error); return; }
    try { this.project = parseProject(r.text ?? ""); } catch (e) { window.alert((e as Error).message); return; }
    this.resetModel();
    this.folder = r.folder;
    this.control = this.project.control ? parseControlFile(this.project.control.text) : null;
    this.go(this.project.active ? "view" : this.project.photos.length ? "build" : "photos");
  }

  private resetModel(): void {
    this.measure = { tool: null, pts: [], done: false };
    if (this.viewer) this.viewer.marks = null;
    this.cloud = null; this.coverage = null; this.frame = null; this.ground = null; this.confirmed = false; this.align = null; this.cloudRevision = null;
    this.quality.clear();
    if (this.overhead) { URL.revokeObjectURL(this.overhead.url); this.overhead = null; }
    this.viewer?.setModel(null); this.viewer?.setGround(null); this.viewer?.setMask(null);
  }

  // ------------------------------------------------------------------------------------------------- W02

  private renderPhotos(pane: HTMLElement): void {
    const p = this.project!;
    const s = summarize(p.photos);
    this.photoBlockers = intakeBlockers(s);
    pane.append(h("h3", {}, "Photos"),
      h("div", { class: "models-row" },
        this.cmd(p.photos.length ? "Pick photos again…" : "Add photos…", "models-add-photos", () => void this.addPhotos()),
        this.cmd("Keep copies in the project folder", "models-copy", () => void this.copyPhotos(), !p.photos.length, ""),
      ),
      h("p", { class: "models-small" }, "Pick the original photos (straight from the card or a folder). Copies in the project folder keep the build working after the card is out."));
    if (!p.photos.length) { pane.append(h("p", {}, "No photos yet.")); return; }
    pane.append(h("p", { class: "models-summary", id: "models-photo-summary" },
      `${s.total} picked · ${s.included} included · ${s.duplicates} duplicate${s.duplicates === 1 ? "" : "s"} · ${s.blurry} look${s.blurry === 1 ? "s" : ""} blurry · ${s.unreadable} unreadable · ${s.leftOut} left out by you · ${s.withGps} with GPS`
      + (s.firstTime ? ` · taken ${s.firstTime.replace("T", " ")}${s.lastTime && s.lastTime !== s.firstTime ? ` to ${s.lastTime.replace("T", " ")}` : ""}` : "")));
    for (const w of [...this.photoBlockers, ...intakeWarnings(s)]) pane.append(h("p", { class: this.photoBlockers.includes(w) ? "models-warn" : "models-note-line" }, w));
    if (s.groups.length) pane.append(h("p", { class: "models-small" }, `Camera groups: ${s.groups.map((g) => `${g.label} (${g.included} of ${g.count})`).join("; ")}`));
    const pos = cameraPositions(p.photos);
    const wrap = h("div", { class: "models-photos" });
    if (pos.length) {
      const c = h("canvas", { class: "models-positions", id: "models-positions", width: 320, height: 320, "aria-label": "Camera positions" });
      this.drawPositions(c, pos);
      wrap.append(h("figure", {}, c, h("figcaption", {}, "Where each photo was taken (a camera position, not what the photo shows). Grey = left out.")));
    } else wrap.append(h("p", { class: "models-small" }, "No photo has a position, so there's no map of camera positions."));
    const groupIndex = new Map(s.groups.map((g, i) => [g.key, i + 1]));
    const rows = p.photos.map((ph) => {
      const inc = isIncluded(ph);
      const flag = ph.auto === "duplicate" ? `Same file as ${p.photos[ph.duplicateOf ?? 0]?.name}` : ph.auto === "blurry" ? "Looks blurry" : ph.auto === "unreadable" ? "Can't be read" : "";
      const choice = ph.manual === "include" ? "Put back by you" : ph.manual === "exclude" ? "Left out by you" : "";
      const t = btn(inc ? "Leave out" : "Put back", () => { togglePhoto(ph); void this.save(); this.render(); }, "small");
      t.disabled = ph.auto === "unreadable";
      return h("tr", { class: inc ? "" : "out" },
        h("td", {}, ph.name), h("td", {}, `${groupIndex.get(opticsKey(ph.meta)) ?? "–"}`), h("td", { title: opticsLabel(ph.meta) }, ph.meta.model ?? "?"),
        h("td", {}, ph.meta.takenAt?.replace("T", " ") ?? "–"), h("td", {}, ph.meta.lat != null ? "Yes" : "No"),
        h("td", {}, ph.meta.relAltM != null ? `${Math.round(mToFt(ph.meta.relAltM))} ft` : "–"),
        h("td", {}, ph.blur != null ? ph.blur.toFixed(0) : "–"), h("td", {}, [flag, choice].filter(Boolean).join(" · ") || (inc ? "Included" : "")), h("td", {}, t));
    });
    wrap.append(h("div", { class: "models-table-wrap" }, h("table", { class: "models-table", id: "models-photo-table" },
      h("thead", {}, h("tr", {}, ...["Photo", "Group", "Camera", "Taken", "GPS", "Above takeoff", "Sharpness", "Status", ""].map((x) => h("th", {}, x)))), h("tbody", {}, ...rows))));
    pane.append(wrap, h("p", { class: "models-small" }, "Height above takeoff is from the drone's barometer: it's never used as a ground elevation."),
      this.cmd("Next: scale and outputs", "models-next-scale", () => this.go("scale"), this.photoBlockers.length > 0));
  }

  private drawPositions(c: HTMLCanvasElement, pos: Array<{ x: number; y: number; included: boolean }>): void {
    const g = c.getContext("2d");
    if (!g) return;
    g.fillStyle = "#151a20"; g.fillRect(0, 0, c.width, c.height);
    const xs = pos.map((p) => p.x), ys = pos.map((p) => p.y);
    const span = Math.max(1, Math.max(...xs) - Math.min(...xs), Math.max(...ys) - Math.min(...ys));
    const s = (c.width - 30) / span, cx = (Math.max(...xs) + Math.min(...xs)) / 2, cy = (Math.max(...ys) + Math.min(...ys)) / 2;
    for (const p of pos) {
      g.fillStyle = p.included ? "#ACC5BE" : "#666";
      g.beginPath(); g.arc(c.width / 2 + (p.x - cx) * s, c.height / 2 - (p.y - cy) * s, 3, 0, Math.PI * 2); g.fill();
    }
    g.fillStyle = "#aab"; g.font = "12px sans-serif"; g.fillText("N ↑", 8, 16);
    g.fillText(`${Math.round(mToFt(span)).toLocaleString("en-US")} ft across`, 8, c.height - 8);
  }

  private async addPhotos(): Promise<void> {
    const picked = await this.api!.pickPhotos();
    if (!picked) return;
    if (picked.dropped) window.alert(`Only the first 2,000 photos are used (${picked.dropped} left out).`);
    await this.withBusy("Reading photos…", async () => {
      const list = await readIntake(picked.names, picked.bytes, (n) => this.api!.readPhoto(n), (d, t) => {
        const el = document.getElementById("models-busy");
        if (el) el.textContent = `Reading photos… ${d} of ${t}`;
      });
      this.project!.photos = flagPhotos(list);
      await this.save();
    });
  }

  private async copyPhotos(): Promise<void> {
    await this.withBusy("Copying photos into the project folder…", async () => {
      const r = await this.api!.copyPhotos();
      await this.save();
      window.alert(r.error ?? `Copied ${r.copied} photo${r.copied === 1 ? "" : "s"} into the project's photos folder.`);
    });
  }

  // ------------------------------------------------------------------------------------------------- W03

  private photoCenter(): { lat: number; lon: number } | null {
    const pts = this.project?.photos.filter((p) => isIncluded(p) && p.meta.lat != null) ?? [];
    if (!pts.length) return null;
    return { lat: pts.reduce((s, p) => s + p.meta.lat!, 0) / pts.length, lon: pts.reduce((s, p) => s + p.meta.lon!, 0) / pts.length };
  }

  private scaleProblems(): string[] {
    const b = this.project!.build;
    if (b.scale !== "surveyed") return [];
    if (!this.control) return ["Load a ground control file, or pick another scale."];
    return checkControl(this.control, new Set(b.checks), b.heightRef, this.photoCenter()).problems;
  }

  private renderScale(pane: HTMLElement): void {
    const p = this.project!, b = p.build;
    const s = summarize(p.photos);
    const radios = (["local", "approximate", "surveyed"] as ScaleMode[]).map((m) => {
      const r = h("input", { type: "radio", name: "models-scale", value: m, id: `models-scale-${m}`, checked: b.scale === m });
      r.addEventListener("change", () => { b.scale = m; void this.save(); this.render(); });
      return h("label", { class: "models-radio" }, r, h("span", {}, h("b", {}, { local: "Local only", approximate: "Approximate (photo GPS)", surveyed: "Surveyed control" }[m]), h("br"), SCALE_TEXT[m]));
    });
    pane.append(h("h3", {}, "Scale"), ...radios);
    const eff = effectiveScale(b, s.withGps, !!this.control);
    if (eff !== b.scale) pane.append(h("p", { class: "models-warn" }, eff === "local" ? "No included photo has GPS, so this model can only be local." : "Until a control file is loaded, this model is approximate."));
    if (b.scale === "surveyed") {
      const hr = h("select", { id: "models-height-ref" }, ...(["unknown", "ellipsoid", "navd88"] as HeightRef[]).map((v) => h("option", { value: v, selected: b.heightRef === v }, HEIGHT_REF_TEXT[v])));
      hr.addEventListener("change", () => { b.heightRef = hr.value as HeightRef; void this.save(); this.render(); });
      pane.append(h("div", { class: "models-row" }, this.cmd(this.control ? "Load another control file…" : "Load control file (gcp_list.txt)…", "models-load-control", () => void this.loadControl(), false, ""),
        h("label", { class: "models-field" }, "Control heights are", hr)),
        h("p", { class: "models-small" }, "The control file comes from the marker finder (steps below) or another tool such as WebODM's control point editor: one line per mark with x y z, the pixel in a photo, and the photo's name. Its first line names the map reference."),
        this.markerGuide());
      if (this.control) {
        const c = checkControl(this.control, new Set(b.checks), b.heightRef, this.photoCenter());
        pane.append(h("p", {}, `Map reference: ${this.control.crs?.label ?? "not recognised"} · units: ${this.control.units === "ft" ? "feet" : "metres"} · ${this.control.names.length} points, ${this.control.marks.length} marks`));
        const list = h("div", { class: "models-checks", id: "models-control-points" }, ...this.control.names.map((n) => {
          const cb = h("input", { type: "checkbox", checked: b.checks.includes(n) });
          cb.addEventListener("change", () => { b.checks = cb.checked ? [...b.checks, n] : b.checks.filter((x) => x !== n); void this.save(); this.render(); });
          return h("label", { class: "models-check" }, cb, ` ${n} is a checkpoint (kept out of the fit)`);
        }));
        pane.append(h("p", { class: "models-small" }, "Keep about 1 in 4 points out as checkpoints, inside the area and away from control points. Points named chk… are ticked when the file is loaded."), list);
        for (const x of c.problems) pane.append(h("p", { class: "models-warn" }, x));
        for (const x of c.warnings) pane.append(h("p", { class: "models-note-line" }, x));
      }
    }
    const o = b.outputs;
    const out = (k: keyof typeof o, label: string, note: string) => {
      const cb = h("input", { type: "checkbox", checked: o[k], id: `models-out-${k}` });
      cb.addEventListener("change", () => { o[k] = cb.checked; void this.save(); });
      return h("label", { class: "models-check" }, cb, ` ${label}`, h("span", { class: "models-small" }, ` ${note}`));
    };
    const q = h("select", { id: "models-quality" }, ...(["preview", "low", "medium", "high"] as Quality[]).map((v) => h("option", { value: v, selected: b.quality === v }, { preview: "Quick look (overhead picture only, fastest)", low: "Low (fast)", medium: "Medium", high: "High (slow, needs lots of memory)" }[v])));
    q.addEventListener("change", () => { b.quality = q.value as Quality; void this.save(); this.render(); });
    const quick = b.quality === "preview";
    pane.append(h("h3", {}, "Outputs"),
      h("label", { class: "models-field" }, "Detail", q),
      quick
        ? h("p", { class: "models-note-line", id: "models-quick-note" }, "Quick look builds only a rough overhead picture and a thin point cloud, often in a few minutes, so you can check for gaps and blur before a full build or before leaving the site. Don't measure on it: heights and shapes are rough. Build again with Low or higher for the model.")
        : h("div", {},
          h("label", { class: "models-check" }, h("input", { type: "checkbox", checked: true, disabled: true }), " Point cloud (always)"),
          out("mesh", "Textured 3D mesh", "for turning and sharing"),
          out("orthophoto", "Overhead picture", "stitched from the photos"),
          out("surface", "Top-surface heights", "treetops and roofs, as a grid"),
          out("groundEstimate", "Photo ground estimate", "only ground the cameras saw; not bare earth under trees")),
      ...(quick ? [] : [this.shutterBox()]),
      this.cmd("Next: build", "models-next-build", () => this.go("build"), this.scaleProblems().length > 0));
  }

  private async loadControl(): Promise<void> {
    const f = await this.api!.openFile("control");
    if (!f) return;
    if ("error" in f) { window.alert(f.error); return; }
    const text = new TextDecoder().decode(f.data);
    this.control = parseControlFile(text);
    this.project!.control = { name: f.name, text };
    const b = this.project!.build;
    b.checks = b.checks.filter((n) => this.control!.names.includes(n));
    if (!b.checks.length) b.checks = this.control.names.filter((n) => /^chk/i.test(n));
    await this.save();
    this.render();
  }

  /** Ground markers, start to finish: lay out, survey, find in the photos, load, keep checkpoints out, check. */
  private markerGuide(): HTMLElement {
    const box = h("details", { class: "models-markers", id: "models-markers", open: !this.control }, h("summary", {}, "Ground markers, start to finish"));
    const step = (n: number, title: string, text: string) => h("p", {}, h("b", {}, `${n} ${title}. `), text);
    const sp = this.spots, pf = this.points;
    box.append(step(1, "Lay out markers", "Print them with the marker finder (tools/gcp in the kit) and lay them before the flight: control points at the corners and the middle, checkpoints in between."),
      h("div", { class: "models-row" }, this.cmd("Suggest marker spots", "models-suggest-spots", () => this.suggestSpots(), false, ""),
        sp ? this.cmd("Save spots as KML…", "models-save-spots", () => void this.saveChecked(`${this.project?.name ?? "site"} marker spots`, "kml", new TextEncoder().encode(spotsKml(sp.list, `${this.project?.name ?? "Site"} marker spots`))), false, "") : null));
    if (sp) {
      const n = sp.list.filter((s) => !s.check).length;
      box.append(h("p", { id: "models-spots" }, `${n} control points (${sp.list.filter((s) => !s.check).map((s) => s.name).join(", ")}) and ${sp.list.length - n} checkpoints (${sp.list.filter((s) => s.check).map((s) => s.name).join(", ")}) for ${sp.label}. Use marker number N for gcpN or chkN, and keep those names in the points file. The KML opens in the phone app's KML / KMZ files.`));
    }
    box.append(step(2, "Survey each marker's centre", "Use an RTK rover or a total station (about 1 to 3 cm). The phone app's Ground control points page also works, but it's metres off and only catches gross errors. Load the receiver's CSV or a points.txt here to check it."),
      h("div", { class: "models-row" }, this.cmd("Load surveyed points (points.txt or CSV)…", "models-load-points", () => void this.loadPoints(), false, ""),
        pf && !pf.file.problems.length ? this.cmd("Save points.txt for the marker finder…", "models-save-points", () => void this.saveChecked("points", "txt", new TextEncoder().encode(pointsTxt(pf.file))), false, "") : null));
    if (pf) {
      const crs = parseControlFile(`${pf.file.header}\n`).crs;
      box.append(h("p", { id: "models-points" }, `${pf.name}: ${pf.file.points.length} points · ${crs?.label ?? "map reference not known"}${pf.file.points.length ? ` · markers ${pf.file.points.map((p) => p.id).filter(Number.isInteger).join(", ")}` : ""}`));
      for (const x of pf.file.problems) box.append(h("p", { class: "models-warn" }, x));
      for (const x of pf.file.notes) box.append(h("p", { class: "models-small" }, x));
    }
    box.append(step(3, "Find the markers in the photos", "Run the marker finder on this PC (Python 3 with OpenCV). It writes gcp\\gcp_list.txt:"),
      h("pre", { class: "models-code", id: "models-finder-cmd" }, "python tools\\gcp\\find_markers.py find YOUR_PHOTOS_FOLDER points.txt --out gcp"),
      step(4, "Load the control file", "Load gcp_list.txt with the button above, say which heights it uses, and keep the checkpoints out."),
      step(5, "Build, then check", "On 4 View, click each checkpoint marker's centre on the model for the sideways error; the height error is read by itself. The report is on 3 Build › Results."));
    return box;
  }

  private suggestSpots(): void {
    const gps = (this.project?.photos ?? []).filter((p) => isIncluded(p) && p.meta.lat != null && p.meta.lon != null).map((p) => ({ lat: p.meta.lat!, lon: p.meta.lon! }));
    const from = this.host.markerArea?.() ?? (bbox(gps) ? { area: bbox(gps)!, label: "the area the photos cover" } : null);
    if (!from) { window.alert("Open the mission for this site in the planner first, or add photos with GPS, so there's an area to lay markers in."); return; }
    this.spots = { list: suggestMarkerSpots(from.area), label: from.label };
    this.render();
  }

  private async loadPoints(): Promise<void> {
    const f = await this.api!.openFile("points");
    if (!f) return;
    if ("error" in f) { window.alert(f.error); return; }
    const c = this.photoCenter();
    this.points = { name: f.name, file: parsePoints(new TextDecoder().decode(f.data), { heightRef: this.project!.build.heightRef, utmHeader: c ? utmHeaderFor(c) : null }) };
    this.render();
  }

  // ------------------------------------------------------------------------------------------------- W04

  private renderBuild(pane: HTMLElement): void {
    const p = this.project!;
    const s = summarize(p.photos);
    const url = h("input", { type: "text", id: "models-proc-url", value: p.processorUrl, size: 34, spellcheck: false });
    url.addEventListener("change", () => { p.processorUrl = url.value.trim(); this.info = null; void this.save(); });
    pane.append(h("h3", {}, "Build on a processor"),
      h("div", { class: "models-row" }, h("label", { class: "models-field" }, "Processor address", url), this.cmd("Check", "models-proc-check", () => void this.checkProcessor(), false, "")),
      h("p", { class: "models-small" }, "Photos go only to a processor on this PC or your home network. Nothing is uploaded to the internet."));
    if (this.procNone) {
      pane.append(h("div", { class: "models-none", id: "models-no-processor" }, h("h4", {}, "No processor found"), h("p", {}, this.procError), ...NO_PROCESSOR_STEPS.map((l) => h("p", {}, l)),
        btn("OpenDroneMap's guide", () => void window.planner?.openExternal("https://docs.opendronemap.org/"), "", "Opens docs.opendronemap.org in your browser")));
    } else if (this.procError) pane.append(h("p", { class: "models-warn" }, this.procError));
    let blockers: string[] = [];
    if (this.info) {
      const photoBytes = p.photos.filter(isIncluded).reduce((t, x) => t + x.bytes, 0);
      const c = capabilityCheck(this.info, s.included, this.freeBytes, photoBytes);
      blockers = c.blockers;
      pane.append(h("p", { id: "models-proc-found" }, `Found ${this.info.engine} ${this.info.engineVersion} (API ${this.info.apiVersion})${this.info.cores ? `, ${this.info.cores} cores` : ""}${this.info.memoryBytes ? `, ${(this.info.memoryBytes / 2 ** 30).toFixed(0)} GB memory` : ""}.`));
      for (const x of c.blockers) pane.append(h("p", { class: "models-warn" }, x));
      for (const x of c.notes) pane.append(h("p", { class: "models-note-line" }, x));
    }
    const problems = [...intakeBlockers(s), ...this.scaleProblems(), ...blockers];
    const running = !!this.status && ACTIVE_STATES.includes(this.status.state);
    pane.append(h("p", {}, `${s.included} photos · scale: ${effectiveScale(p.build, s.withGps, !!this.control)} · ${p.build.quality === "preview" ? "quick look: rough overhead picture and thin point cloud" : `outputs: point cloud${p.build.outputs.mesh ? ", mesh" : ""}${p.build.outputs.orthophoto ? ", overhead picture" : ""}${p.build.outputs.surface ? ", top surface" : ""}${p.build.outputs.groundEstimate ? ", photo ground estimate" : ""}`}`));
    for (const x of [...intakeBlockers(s), ...this.scaleProblems()]) pane.append(h("p", { class: "models-warn" }, x));
    pane.append(h("div", { class: "models-row" },
      this.cmd("Start build", "models-start", () => void this.startBuild(), !this.info || problems.length > 0 || running),
      p.job && !running ? this.cmd("Follow the build on the processor", "models-follow", () => void this.follow(), false, "") : null,
      running ? this.cmd("Cancel build", "models-cancel", () => void this.api!.cancelBuild(), false, "danger") : null));
    if (this.status && this.status.state !== "idle") {
      const st = this.status;
      pane.append(h("div", { class: "models-status", id: "models-job" }, h("b", {}, { checking: "Checking", "no-processor": "No processor", uploading: "Sending photos", queued: "Waiting", running: "Building", downloading: "Bringing results back", installing: "Checking results", done: "Done", failed: "Stopped", canceled: "Canceled", idle: "" }[st.state]),
        h("progress", { max: 100, value: st.progress }), h("p", {}, st.message)));
    }
    pane.append(h("h3", {}, "Results"));
    if (!p.revisions.length) pane.append(h("p", { class: "models-small" }, "No results yet. Each build is kept as its own version; a new one replaces the one in use only after it passes the check."));
    for (const r of [...p.revisions].reverse()) {
      pane.append(h("div", { class: "models-rev" }, h("b", {}, `Version ${r.n}${p.active === r.n ? " (in use)" : ""}`),
        ` · ${r.createdAt.slice(0, 16).replace("T", " ")} · ${r.points.toLocaleString("en-US")} points · ${revisionProducts(r.files).join(", ")} `,
        btn("Open in viewer", () => void this.openRevision(r.n), "small"),
        ...(() => {
          const ortho = r.files.find((f) => /odm_orthophoto\.tif$/i.test(f));
          if (!ortho) return [];
          const b = btn(this.overhead?.n === r.n ? "Hide overhead picture" : "Overhead picture", () => void this.toggleOverhead(r.n, ortho), "small");
          b.id = `models-overhead-${r.n}`;
          return [" ", b];
        })()));
      if (this.overhead?.n === r.n) pane.append(this.overheadBox(this.overhead));
      if (p.active === r.n) pane.append(this.qualityBox(r.n), ...[this.accuracyBox(r.n)].filter((x): x is HTMLElement => !!x));
      else {
        const q = this.qualityFor(r.n);
        const more = h("details", { class: "models-quality-more" }, h("summary", {}, typeof q === "object" && !("error" in q) ? `Quality: ${GRADE_TEXT[q.grade]}` : "Quality"), this.qualityBox(r.n));
        pane.append(more);
      }
    }
  }

  /** The overhead picture of a version, shrunk to at most 4096 pixels across, to check coverage by eye. */
  private async toggleOverhead(n: number, file: string): Promise<void> {
    if (this.overhead?.n === n) { URL.revokeObjectURL(this.overhead.url); this.overhead = null; this.render(); return; }
    await this.withBusy("Opening the overhead picture…", async () => {
      const f = await this.api!.readResult(`rev-${n}/${file}`);
      if ("error" in f) throw new Error(f.error);
      const o = await readOrthophoto(f.data);
      const cv = new OffscreenCanvas(o.width, o.height);
      cv.getContext("2d")!.putImageData(new ImageData(o.rgba as Uint8ClampedArray<ArrayBuffer>, o.width, o.height), 0, 0);
      if (this.overhead) URL.revokeObjectURL(this.overhead.url);
      this.overhead = { n, url: URL.createObjectURL(await cv.convertToBlob({ type: "image/png" })), w: o.width, h: o.height, full: false };
    });
  }

  private overheadBox(o: NonNullable<typeof this.overhead>): HTMLElement {
    const img = h("img", { src: o.url, id: "models-overhead-img", class: o.full ? "models-overhead-full" : "", alt: `Overhead picture of version ${o.n}, north up` });
    const size = btn(o.full ? "Fit to the window" : "Full size", () => { o.full = !o.full; this.render(); }, "small");
    size.id = "models-overhead-size";
    return h("div", { class: "models-overhead", id: "models-overhead" },
      h("div", { class: "models-row" }, size, h("span", { class: "models-small" }, `${o.w} x ${o.h} pixels, north up. Dark red: nothing stitched there. A hole inside the flown area is a gap to fly again; smeared or doubled patches are usually blur or too little overlap.`)),
      h("div", { class: "models-overhead-scroll" }, img));
  }

  /** The verdict for a revision, starting the read of its report the first time it is asked for. */
  private qualityFor(n: number): QualityReport | { error: string } | "loading" {
    const have = this.quality.get(n);
    if (have) return have;
    this.quality.set(n, "loading");
    void this.loadQuality(n).then((q) => { this.quality.set(n, q); if (this.visible && (this.step === "build" || this.step === "view")) this.render(); });
    return "loading";
  }

  private async loadQuality(n: number): Promise<QualityReport | { error: string }> {
    const r = this.project?.revisions.find((x) => x.n === n);
    const file = r ? statsFile(r.files) : null;
    if (!file || !this.api) return { error: "This build has no OpenDroneMap report (odm_report/stats.json), so its quality can't be judged here." };
    try {
      const f = await this.api.readResult(`rev-${n}/${file}`);
      if ("error" in f) return { error: f.error };
      return qualityReport(readOdmStats(new TextDecoder().decode(f.data)));
    } catch (e) { return { error: (e as Error).message }; }
  }

  /** Model quality: OpenDroneMap's own numbers for one build, with a plain verdict. */
  private qualityBox(n: number): HTMLElement {
    const q = this.qualityFor(n);
    const box = h("div", { class: "models-quality", id: `models-quality-${n}` }, h("h4", {}, `Model quality, version ${n}`));
    if (q === "loading") { box.append(h("p", { class: "models-small" }, "Reading OpenDroneMap's report…")); return box; }
    if ("error" in q) { box.append(h("p", { class: "models-note-line" }, q.error)); return box; }
    box.classList.add(`grade-${q.grade}`);
    box.append(h("p", { class: "models-quality-head" }, q.headline));
    if (q.notFor) box.append(h("p", {}, `Not good enough for ${q.notFor}.`));
    const rows = h("table", { class: "models-quality-table" });
    for (const r of q.rows) rows.append(h("tr", { class: `grade-${r.grade}` }, h("th", {}, r.label), h("td", {}, h("b", {}, r.grade === "unknown" ? "" : GRADE_TEXT[r.grade]), r.grade === "unknown" ? "" : " · ", r.value, r.note ? h("div", { class: "models-small" }, r.note) : null)));
    box.append(rows, h("p", { class: "models-small" }, "From OpenDroneMap's report for this build (odm_report/stats.json; the full report is report.pdf in the same folder). The limits are rules of thumb for small DJI drones, not a survey standard."));
    return box;
  }

  private freeBytes: number | null = null;

  private async checkProcessor(): Promise<void> {
    const u = checkProcessorUrl(this.project!.processorUrl);
    if ("error" in u) { this.procError = u.error; this.procNone = false; this.info = null; this.render(); return; }
    await this.withBusy("Looking for the processor…", async () => {
      const r = await this.api!.processorInfo(u.url);
      this.freeBytes = await this.api!.freeSpace();
      if ("info" in r) { this.info = r.info; this.procError = ""; this.procNone = false; }
      else { this.info = null; this.procError = r.error; this.procNone = !!r.none; }
    });
  }

  /** Camera of each included photo (make and model, lower case), for rolling shutter readouts. */
  private cameras(): string[] {
    return (this.project?.photos ?? []).filter(isIncluded).map((x) => cameraKey(x.meta.make, x.meta.model));
  }

  /** Rolling shutter correction: on by default, with OpenDroneMap's readout or one the pilot measured. */
  private shutterBox(): HTMLElement {
    const b = this.project!.build, plan = shutterPlan(b, this.cameras());
    const on = h("input", { type: "checkbox", id: "models-rolling-shutter", checked: b.rollingShutter });
    on.addEventListener("change", () => { b.rollingShutter = on.checked; void this.save(); this.render(); });
    const ms = h("input", { type: "number", id: "models-readout", min: 1, max: 200, step: 0.5, value: b.readoutMs ?? "", placeholder: "OpenDroneMap's list" });
    ms.addEventListener("change", () => { const v = Number(ms.value); b.readoutMs = ms.value && v > 0 ? v : null; void this.save(); this.render(); });
    return h("div", { class: "models-shutter", id: "models-shutter" },
      h("label", { class: "models-check" }, on, " Correct rolling shutter", h("span", { class: "models-small" }, b.rollingShutter && !plan.on ? " (on, but off for this build until a measured readout is entered)" : " for photos taken while moving (each photo is read out line by line, so it skews slightly)")),
      b.rollingShutter ? h("label", { class: "models-field" }, "Measured readout (ms), optional", ms) : null,
      ...plan.lines.map((t) => h("p", { class: plan.needsValue ? "models-note-line" : "models-small", id: plan.needsValue ? "models-shutter-unmeasured" : undefined }, t)),
      b.rollingShutter ? h("p", { class: "models-small" }, "Only enter a readout you measured (OpenDroneMap's rolling shutter calibration guide shows how, with a phone screen and the drone's camera); it applies to every photo in the build.") : null);
  }

  private async startBuild(): Promise<void> {
    const p = this.project!;
    const indexes = p.photos.filter(isIncluded).map((x) => x.index);
    if (await this.api!.photoCount() < p.photos.length) { window.alert("The photos need picking again (the planner was restarted): use Photos › Pick photos again."); return; }
    const control = p.build.scale === "surveyed" && this.control ? controlFileForProcessor(this.control, new Set(p.build.checks)) : null;
    await this.save();
    const r = await this.api!.startBuild(p.processorUrl, p.name, processorOptions(p.build, this.cameras()), indexes, control);
    if (r.error) window.alert(r.error);
  }

  private async follow(): Promise<void> {
    const r = await this.api!.followBuild(this.project!.processorUrl, this.project!.job!.uuid);
    if (r.error) window.alert(r.error);
  }

  private onStatus(s: JobStatus): void {
    const was = this.status?.state;
    this.status = s;
    if (s.state === "done" && was !== "done") {
      void this.api?.reloadProject().then((text) => {
        if (text) { try { const fresh = parseProject(text); this.project = { ...this.project!, revisions: fresh.revisions, active: fresh.active, job: fresh.job }; } catch { /* keep */ } }
        this.render();
      });
    }
    if (this.visible && this.step === "build") this.render();
  }

  // ------------------------------------------------------------------------------------------------- W05-W07

  private async openRevision(n: number): Promise<void> {
    const r = this.project!.revisions.find((x) => x.n === n);
    if (!r?.pointCloud) { window.alert("That version has no point cloud."); return; }
    await this.withBusy("Opening the point cloud…", async () => {
      const f = await this.api!.readResult(`rev-${n}/${r.pointCloud}`);
      if ("error" in f) throw new Error(f.error);
      await this.setCloud(f.name, f.data, `Version ${n}`, n);
    });
    this.go("view");
  }

  private async openCloudFile(): Promise<void> {
    const f = await this.api!.openFile("cloud");
    if (!f) return;
    if ("error" in f) { window.alert(f.error); return; }
    await this.useCloudFile(f);
  }

  /** Where this model sits on the map: the open point cloud's UTM box, else the photos' GPS, else the main window's area. */
  private downloadArea(): { area: BBox | null; label: string } {
    const c = this.cloud;
    if (c?.crs?.kind === "utm") {
      const { zone, south } = c.crs, b = c.bounds;
      const corners = [fromUtm(b.minX, b.minY, zone, south), fromUtm(b.maxX, b.maxY, zone, south), fromUtm(b.minX, b.maxY, zone, south), fromUtm(b.maxX, b.minY, zone, south)];
      const box = bbox(corners, 50);
      if (box) return { area: validArea(box), label: "the open model, with 50 m round it" };
    }
    const gps = (this.project?.photos ?? []).filter((p) => p.meta.lat != null && p.meta.lon != null).map((p) => ({ lat: p.meta.lat!, lon: p.meta.lon! }));
    const box = bbox(gps, 100);
    if (box) return { area: validArea(box), label: "the model's photos, with 100 m round them" };
    return this.host.downloadArea?.() ?? { area: null, label: "" };
  }

  private downloadFor(title: string, kinds: DownloadKind[], use: (f: OpenedFile) => Promise<void>): void {
    const { area, label } = this.downloadArea();
    void openAreaDownloads({ title, kinds, area, areaLabel: label, use });
  }

  private downloadCloud(): void {
    this.downloadFor("Download a USGS lidar point cloud", ["lidar"], (f) => this.useCloudFile(f));
  }

  private async useCloudFile(f: OpenedFile): Promise<void> {
    await this.withBusy("Opening the point cloud…", async () => {
      if (!this.project) this.resetModel();
      await this.setCloud(f.name, f.data, f.name, null);
    });
    this.go("view");
  }

  private modelScale(): ScaleMode {
    if (this.project && this.cloudRevision != null) return effectiveScale(this.project.build, summarize(this.project.photos).withGps, !!this.control);
    return this.cloud?.crs?.kind === "utm" ? "approximate" : "local";
  }

  /** revision: the build version this cloud is, or null for a file; set before the scale is worked out, which depends on it. */
  private async setCloud(name: string, data: Uint8Array, label: string, revision: number | null): Promise<void> {
    const c = await loadCloud(name, data, (f) => { const el = document.getElementById("models-busy"); if (el) el.textContent = `Opening the point cloud… ${Math.round(f * 100)}%`; });
    if (!c.count) throw new Error("That point cloud has no points.");
    this.cloud = c;
    this.cloudLabel = label;
    this.cloudRevision = revision;
    this.marking = null;
    this.coverage = coverageGrid(c, coverageCell(c.bounds));
    const scale = this.modelScale();
    const b = this.project?.build;
    const vertical: VerticalRef = scale === "surveyed" && b && b.heightRef !== "unknown" ? b.heightRef : c.crs?.vertical ?? "unknown";
    this.frame = { scale, crs: c.crs, origin: c.origin, vertical };
    this.ground = null; this.confirmed = false; this.align = null;
    this.measure = { tool: null, pts: [], done: false };
    this.ensureViewer();
    if (this.viewer) this.viewer.marks = null;
    this.viewer?.setModel(this.modelLayer(), this.localBounds());
    this.viewer?.setGround(null);
    this.viewer?.setMask(this.coverageMask());
  }

  private localBounds() {
    const c = this.cloud!, b = c.bounds, o = c.origin;
    return { minX: b.minX - o[0], minY: b.minY - o[1], minZ: b.minZ - o[2], maxX: b.maxX - o[0], maxY: b.maxY - o[1], maxZ: b.maxZ - o[2] };
  }

  private modelLayer(): Layer {
    const c = this.cloud!;
    return { xyz: c.xyz, rgb: c.rgb ?? new Uint8Array(c.count * 3).fill(200), count: c.count };
  }

  /** Unsupported cells of the coverage grid as red points at the model's base. */
  private coverageMask(): Layer | null {
    const cov = this.coverage, b = this.cloud ? this.localBounds() : null;
    if (!cov || !b) return null;
    const xyz: number[] = [];
    for (let r = 0; r < cov.rows; r++) for (let c = 0; c < cov.cols; c++) if (!cov.supported[r * cov.cols + c]) xyz.push(cov.x0 + (c + 0.5) * cov.cellM, cov.y0 + (r + 0.5) * cov.cellM, b.minZ);
    const n = xyz.length / 3, rgb = new Uint8Array(n * 3);
    for (let i = 0; i < n; i++) rgb.set([200, 60, 60], i * 3);
    return { xyz: new Float32Array(xyz), rgb, count: n };
  }

  private ensureViewer(): void {
    if (this.viewer || this.viewerError) return;
    this.canvas = h("canvas", { class: "models-canvas", id: "models-canvas" });
    try { this.viewer = new PointViewer(this.canvas); }
    catch (e) { this.viewerError = (e as Error).message; this.canvas = null; }
  }

  private viewerBox(): HTMLElement {
    this.ensureViewer();
    if (!this.canvas) return h("p", { class: "models-warn", id: "models-no-webgl" }, this.viewerError);
    const box = h("div", { class: "models-viewer" }, this.canvas);
    requestAnimationFrame(() => this.viewer?.draw());
    return box;
  }

  private renderView(pane: HTMLElement): void {
    pane.append(h("h3", {}, "Point cloud"));
    const p = this.project;
    pane.append(h("div", { class: "models-row" },
      p?.active ? this.cmd(`Open version ${p.active} (in use)`, "models-open-active", () => void this.openRevision(p.active!), false, "") : null,
      this.cmd("Open a point cloud file…", "models-open-file", () => void this.openCloudFile(), !this.api, ""),
      this.cmd("Download USGS lidar…", "models-download-file", () => this.downloadCloud(), !this.api, "")));
    if (!this.cloud) { pane.append(h("p", {}, p?.revisions.length ? "Open a version to look at it." : "Nothing open yet. Build a model, or open a LAS, LAZ or PLY file.")); return; }
    const c = this.cloud, lb = this.localBounds(), v = this.viewer, scale = this.frame!.scale;
    if (v) v.opts.mode = "model";
    const colour = h("select", { id: "models-colour" }, h("option", { value: "rgb", selected: v?.opts.colour === "rgb" }, c.rgb ? "Photo colours" : "Grey (no colours in file)"), h("option", { value: "height", selected: v?.opts.colour === "height" }, "By height"));
    colour.addEventListener("change", () => { if (v) { v.opts.colour = colour.value as "rgb" | "height"; v.draw(); } });
    const size = h("input", { type: "range", min: 1, max: 8, step: 0.5, value: v?.opts.size ?? 2, id: "models-size" });
    size.addEventListener("input", () => { if (v) { v.opts.size = Number(size.value); v.draw(); } });
    const lo = h("input", { type: "range", min: 0, max: 100, value: Math.round((v?.opts.clipLow ?? 0) * 100), id: "models-clip-low" });
    const hi = h("input", { type: "range", min: 0, max: 100, value: Math.round((v?.opts.clipHigh ?? 1) * 100), id: "models-clip-high" });
    const clip = () => { if (v) { v.opts.clipLow = Math.min(Number(lo.value), Number(hi.value)) / 100; v.opts.clipHigh = Math.max(Number(lo.value), Number(hi.value)) / 100; v.draw(); } };
    lo.addEventListener("input", clip); hi.addEventListener("input", clip);
    const mask = h("input", { type: "checkbox", id: "models-mask", checked: !!v?.opts.showMask });
    mask.addEventListener("change", () => { if (v) { this.viewer!.setMask(this.coverageMask()); v.opts.showMask = mask.checked; v.draw(); } });
    pane.append(h("div", { class: "models-split" }, this.viewerBox(), h("div", { class: "models-side" },
      h("p", { id: "models-cloud-facts" }, `${c.count.toLocaleString("en-US")} points shown${c.inFile > c.count ? ` of ${c.inFile.toLocaleString("en-US")} in the file (spread evenly)` : ""}.`),
      h("p", {}, scale === "local" ? "Local scale: shape only. No feet, acres or distances." : `About ${fmtM(lb.maxX - lb.minX, scale)} by ${fmtM(lb.maxY - lb.minY, scale)}, ${fmtM(lb.maxZ - lb.minZ, scale)} from lowest to highest point.`),
      h("p", { class: "models-small" }, `Map reference: ${c.crs?.label ?? "none in the file"} · heights: ${VERTICAL_TEXT[this.frame!.vertical]}`),
      v ? this.measurePanel(v) : null,
      v ? closeupPanel({ local: scale === "local", outlined: () => this.measure.tool === "area" && this.measure.done, make: (d) => void this.closeup(v, d) }) : null,
      this.coverage ? h("p", { id: "models-coverage" }, `Supported: ${Math.round(this.coverage.share * 100)}% of the area (${this.coverage.rule}). Gaps are shown as gaps; nothing is filled in.`) : null,
      this.qualityLine(),
      this.checkPanel(v),
      h("label", { class: "models-field" }, "Colour", colour),
      h("label", { class: "models-field" }, "Point size", size),
      h("label", { class: "models-field" }, "Hide below", lo), h("label", { class: "models-field" }, "Hide above", hi),
      h("label", { class: "models-check" }, mask, " Show where the model has no support (red)"),
      h("div", { class: "models-row" }, btn("Reset view", () => v?.reset(), "small"), btn("Overhead", () => v?.topView(), "small")),
      h("p", { class: "models-small" }, "Drag to turn, right-drag or Shift+drag to move, wheel to zoom."))));
  }

  /** Measure: distance, height, area and pile volume, by clicking points on the model. */
  private measurePanel(v: PointViewer): HTMLElement {
    const box = h("div", { class: "models-measure", id: "models-measure" });
    const scale = this.frame!.scale, units = scale === "local" ? "model" : "real";
    const c = this.cloud!, lb = this.localBounds();
    const spacing = Math.sqrt(((lb.maxX - lb.minX) * (lb.maxY - lb.minY)) / Math.max(1, c.count));
    const TOOLS: Array<[Tool, string, string]> = [
      ["distance", "Distance", "Click two points on the model."],
      ["height", "Height", "Click the top, then the bottom (or the other way round)."],
      ["area", "Area", "Click the corners of the area, then press Finish."],
      ["volume", "Pile volume", "Click around the pile where it meets the ground, then press Finish. Use the Overhead view for this."],
    ];
    const hint = h("p", { class: "models-small", id: "models-measure-hint" });
    const result = h("div", { class: "models-measure-result", id: "models-measure-result", role: "status" });
    const finish = btn("Finish", () => { this.measure.done = true; show(); }, "small");
    finish.id = "models-measure-finish";
    const undo = btn("Undo point", () => { this.measure.pts.pop(); this.measure.done = false; show(); }, "small");
    const clear = btn("Clear", () => { this.measure.pts = []; this.measure.done = false; show(); }, "small");
    const toolBtns = TOOLS.map(([t, label]) => {
      const b = btn(label, () => { this.measure = { tool: this.measure.tool === t ? null : t, pts: [], done: false }; show(); }, "small");
      b.dataset.tool = t;
      return b;
    });
    const accuracy = scale === "local"
      ? "This model has no real scale, so these are in the model's own units, not feet."
      : scale === "approximate"
        ? "Scaled from the photos' GPS: lengths are usually within a few percent. Volumes grow with the cube of any scale error, so they can be 10% or more off. Build with ground control (Surveyed scale) for numbers you'll pay or bill on."
        : "Scaled with your ground control points: lengths are about as good as your control (often within a few inches across the site), and a well-photographed pile's volume usually within a few percent.";
    const show = () => {
      const m = this.measure, two = m.tool === "distance" || m.tool === "height";
      if (two && m.pts.length >= 2) m.done = true;
      toolBtns.forEach((b) => b.classList.toggle("on", b.dataset.tool === m.tool));
      box.closest(".models-split")?.classList.toggle("models-measuring", !!m.tool);
      finish.hidden = two || !m.tool;
      finish.disabled = m.done || m.pts.length < 3;
      undo.disabled = clear.disabled = !m.pts.length;
      hint.textContent = m.tool ? TOOLS.find(([t]) => t === m.tool)![2] + " Clicks snap to the nearest shown point." : "Pick a tool, then click on the model.";
      let lines: string[] = [];
      if (m.tool && m.done) {
        let surf;
        if (m.tool === "volume") {
          const [lo, hi] = v.clipRange();
          surf = pointSurface(c.xyz, c.count, outlineBox(m.pts, 2 * spacing), lo, hi);
        }
        lines = measureLines(m.tool, m.pts, units, surf);
        if (lines.length) lines.push(`Points here are about ${spacing < 0.3 ? `${(spacing * 39.37).toFixed(1)} in` : `${(spacing * 3.28084).toFixed(1)} ft`} apart, so each click can be off by about that.`, accuracy);
      } else if (m.tool && m.pts.length) lines = [`${m.pts.length} point${m.pts.length === 1 ? "" : "s"} so far.`];
      result.replaceChildren(...lines.map((t, i) => h("p", { class: i >= lines.length - 2 && m.done ? "models-small" : "" }, t)));
      const label = m.done ? lines[0]?.split(": ")[1]?.replace(/\.$/, "") : undefined;
      v.marks = m.pts.length ? { pts: m.pts, closed: m.done && (m.tool === "area" || m.tool === "volume"), vertical: m.tool === "height", label } : null;
      v.draw();
    };
    v.onPick = (p) => {
      if (this.marking) { this.pickCheck(p); return; }
      const m = this.measure;
      if (!m.tool) return;
      if (m.done) { m.pts = []; m.done = false; } // a click after a finished measurement starts a new one
      m.pts.push(p);
      show();
    };
    box.append(h("h4", {}, "Measure"), h("div", { class: "models-row" }, ...toolBtns), hint, result, h("div", { class: "models-row" }, finish, undo, clear));
    requestAnimationFrame(show);
    return box;
  }

  private async closeup(v: PointViewer, distM: number): Promise<void> {
    const c = this.cloud!, frame = this.frame!, outline = this.measure.pts;
    const r = await this.withBusy("Making the close-up route…", async () => closeupRoute(c.xyz, c.count, frame, outline, v.clipRange(), distM, this.host.drone(), await this.host.groundFor(closeupArea(frame, outline, distM))));
    if (!r) return;
    const error = "error" in r ? r.error : this.host.addCloseup(`Close-up of ${this.project?.name ?? this.cloudLabel}`, r);
    if (error || "error" in r) { window.alert(error); return; }
    this.close();
    window.alert(`Close-up route added to the mission.\n\n${closeupLines(r).join("\n\n")}`);
  }

  private qualityLine(): HTMLElement | null {
    if (this.cloudRevision == null) return null;
    const q = this.qualityFor(this.cloudRevision);
    if (q === "loading" || "error" in q) return null;
    return h("p", { id: "models-quality-line", class: q.grade === "poor" ? "models-warn" : q.grade === "fair" ? "models-note-line" : "" }, `Model quality: ${q.headline} Details on Build › Results.`);
  }

  /** The checkpoint report for the open model, a reason there is none, or null when the open model isn't a surveyed build. */
  private checkReport(): CheckReport | string | null {
    const p = this.project, c = this.cloud;
    if (!p || !c || !this.control || this.cloudRevision == null || this.frame?.scale !== "surveyed") return null;
    if (c.crs?.kind !== "utm") return "Checkpoint accuracy: unknown (the model has no map grid).";
    const pos = controlInFrame(this.control, c.crs);
    if (!pos) return "Checkpoint accuracy: unknown (the control file's map reference isn't known).";
    return checkpointReport(pos, p.build.checks, (e, n) => zNear(c, e, n, 0.75), p.checkPicks[String(this.cloudRevision)] ?? {});
  }

  /** Checkpoint accuracy in the View: the headline, and a button per checkpoint to click its marker on the model. */
  private checkPanel(v: PointViewer | null): HTMLElement | null {
    const r = this.checkReport();
    if (r == null) return null;
    if (typeof r === "string") return h("p", { class: "models-note-line", id: "models-residuals" }, r);
    const box = h("div", { class: "models-checkpoints", id: "models-residuals" }, h("h4", {}, "Checkpoint accuracy"), h("p", { id: "models-check-head" }, r.headline));
    for (const row of r.rows) {
      const on = this.marking === row.name;
      const b = btn(on ? `Click ${row.name}'s centre…` : `${row.dH == null ? "Mark" : "Mark again:"} ${row.name}`, () => { this.marking = on ? null : row.name; this.render(); }, on ? "small on" : "small");
      b.dataset.check = row.name;
      box.append(h("div", { class: "models-row" }, b, h("span", { class: "models-small" }, checkRowText(row))));
    }
    if (this.marking && v && this.cloud?.crs?.kind === "utm") {
      const name = this.marking, p = controlInFrame(this.control!, this.cloud.crs)?.get(name), o = this.cloud.origin;
      box.append(h("p", { class: "models-small" }, `Find ${name}'s marker in the photo colours (the post shows its surveyed spot) and click its centre, where the black squares' corners meet. The Overhead view helps.`));
      if (p) requestAnimationFrame(() => { v.marks = { pts: [{ x: p.e - o[0], y: p.n - o[1], z: p.z - o[2] }], closed: false, vertical: false, label: `${name} (surveyed)` }; v.draw(); });
    }
    return box;
  }

  /** The pilot clicked the marker's centre for the checkpoint being marked: keep it for this version. */
  private pickCheck(pt: P3): void {
    const p = this.project, c = this.cloud, name = this.marking;
    if (!p || !c || !name || this.cloudRevision == null) return;
    const key = String(this.cloudRevision);
    p.checkPicks[key] = { ...(p.checkPicks[key] ?? {}), [name]: [pt.x + c.origin[0], pt.y + c.origin[1], pt.z + c.origin[2]] };
    this.marking = null;
    void this.save();
    this.render();
  }

  /** Checkpoint accuracy on Build › Results, for the version in use. */
  private accuracyBox(n: number): HTMLElement | null {
    const p = this.project!;
    if (p.build.scale !== "surveyed" || !this.control) return null;
    const box = h("div", { class: "models-quality models-accuracy", id: `models-accuracy-${n}` }, h("h4", {}, `Checkpoint accuracy, version ${n}`));
    const r = this.cloudRevision === n ? this.checkReport() : null;
    if (r == null) {
      box.append(h("p", {}, p.build.checks.length ? `${p.build.checks.length} checkpoint${p.build.checks.length === 1 ? " was" : "s were"} kept out of this build. Open it to measure them.` : "No checkpoints were kept out of this build, so its accuracy can't be tested."),
        p.build.checks.length ? btn("Open and measure", () => void this.openRevision(n), "small") : "");
      return box;
    }
    if (typeof r === "string") { box.append(h("p", {}, r)); return box; }
    box.classList.add(r.rmseH == null && r.rmseZ == null ? "grade-fair" : "grade-good");
    const cm = (m: number | null) => (m == null ? "–" : `${(m * 100).toFixed(1)} cm`);
    const table = h("table", { class: "models-quality-table models-accuracy-table" },
      h("tr", {}, ...["Checkpoint", "East", "North", "Sideways", "Height", ""].map((t) => h("th", {}, t))),
      ...r.rows.map((row) => h("tr", {}, h("td", {}, row.name), h("td", {}, cm(row.dE)), h("td", {}, cm(row.dN)), h("td", {}, cm(row.dH)), h("td", {}, cm(row.dZ)), h("td", { class: "models-small" }, row.note))),
      h("tr", {}, h("th", {}, "RMS"), h("td", {}), h("td", {}), h("th", {}, cm(r.rmseH)), h("th", {}, cm(r.rmseZ)), h("td", {})),
      h("tr", {}, h("th", {}, "At 95%"), h("td", {}), h("td", {}), h("th", {}, cm(r.h95)), h("th", {}, cm(r.z95)), h("td", { class: "models-small" }, "ASPRS: 1.73 x and 1.96 x RMS")));
    box.append(h("p", { class: "models-quality-head" }, r.headline), table, ...REPORT_LIMITS.map((t) => h("p", { class: "models-small" }, t)));
    if (r.nH < r.rows.length) box.append(btn("Mark checkpoints on the model", () => this.go("view"), "small"));
    return box;
  }

  // ------------------------------------------------------------------------------------------------- W08-W11, W17

  private async loadGround(): Promise<void> {
    const f = await this.api!.openFile("ground");
    if (!f) return;
    if ("error" in f) { window.alert(f.error); return; }
    await this.useGround(f);
  }

  private async useGround(f: OpenedFile): Promise<void> {
    await this.withBusy("Reading the ground source…", async () => {
      let source: GroundSource;
      if (/\.tiff?$/i.test(f.name)) source = { kind: "grid", name: f.name, model: new GroundModel(f.name, await readGeoTiff(f.data)), vertical: "unknown", date: null };
      else {
        const cloud = await loadCloud(f.name, f.data, undefined, 8_000_000);
        let n = 0;
        for (let i = 0; i < cloud.count; i++) if (cloud.cls?.[i] === 2) n++;
        source = { kind: "points", name: f.name, cloud, groundCount: n, vertical: cloud.crs?.vertical ?? "unknown", date: null };
      }
      this.confirmed = false; this.shift = { x: 0, y: 0 };
      this.ground = { source, grid: { error: "" }, stats: null };
      this.regrid();
    });
  }

  private regrid(): void {
    if (!this.ground || !this.frame || !this.cloud) return;
    const grid = groundInFrame(this.ground.source, this.frame, this.localBounds(), Math.max(0.5, this.coverage?.cellM ?? 1), this.shift);
    this.ground.grid = grid;
    this.ground.stats = "error" in grid || !this.coverage ? null : groundSupport(grid, this.coverage);
    this.align = alignment(this.frame, this.ground, this.confirmed);
    this.viewer?.setGround(this.groundLayer());
  }

  private groundLayer(): Layer | null {
    const g = this.ground?.grid;
    if (!g || "error" in g) return null;
    const pts = groundPoints(g), rgb = new Uint8Array(pts.count * 3);
    for (let i = 0; i < pts.count; i++) rgb.set(pts.support[i] === 1 ? [140, 200, 150] : [225, 175, 70], i * 3);
    return { xyz: pts.xyz, rgb, count: pts.count };
  }

  private unsupportedLayer(): Layer | null {
    const g = this.ground?.grid, st = this.ground?.stats;
    if (!g || "error" in g || !st || !this.cloud) return null;
    const z = this.localBounds().minZ, xyz: number[] = [];
    for (let k = 0; k < st.codes.length; k++) if (st.codes[k] === 3) xyz.push(g.originX + ((k % g.cols) + 0.5) * g.cellM, g.originY - (Math.floor(k / g.cols) + 0.5) * g.cellM, z);
    const n = xyz.length / 3, rgb = new Uint8Array(n * 3);
    for (let i = 0; i < n; i++) rgb.set([230, 50, 50], i * 3);
    return { xyz: new Float32Array(xyz), rgb, count: n };
  }

  private renderGround(pane: HTMLElement): void {
    pane.append(h("h3", {}, "Ground under the model"),
      h("div", { class: "models-row" }, this.cmd(this.ground ? "Load another ground source…" : "Load ground (terrain GeoTIFF or lidar LAS/LAZ)…", "models-load-ground", () => void this.loadGround(), !this.cloud || !this.api, ""),
        this.cmd("Download for this area…", "models-download-ground", () => this.downloadFor("Download ground for this model", ["terrain", "lidar"], (f) => this.useGround(f)), !this.cloud || !this.api, ""),
        btn("USGS download site", () => void window.planner?.openExternal("https://apps.nationalmap.gov/downloader/"), "", "Opens the USGS download site in your browser")),
      h("p", { class: "models-small" }, "Use a bare-earth terrain GeoTIFF or a lidar file with ground-classified points. A shaded relief picture has no heights, and the lowest lidar returns aren't bare earth."));
    if (!this.cloud) { pane.append(h("p", {}, "Open a model first (step 4).")); return; }
    if (!this.ground) { pane.append(h("p", { id: "models-no-ground" }, "No ground source loaded. The model can still be viewed and exported without one.")); return; }
    const g = this.ground, src = g.source, v = this.viewer, a = this.align!;
    const vert = h("select", { id: "models-ground-vertical" }, ...(["unknown", "navd88", "ellipsoid"] as VerticalRef[]).map((x) => h("option", { value: x, selected: src.vertical === x }, x === "unknown" ? "Not stated" : VERTICAL_TEXT[x])));
    vert.addEventListener("change", () => { src.vertical = vert.value as VerticalRef; this.regrid(); this.render(); });
    const date = h("input", { type: "date", id: "models-ground-date", value: src.date ?? "" });
    date.addEventListener("change", () => { src.date = date.value || null; });
    const facts = src.kind === "grid"
      ? `Terrain grid ${src.model.grid.width} x ${src.model.grid.height}, ${src.model.pixelM.toFixed(1)} m pixels, ${Math.round(src.model.filled * 100)}% has data. How each cell was measured: unknown (a finished grid doesn't say).`
      : `Lidar ${src.cloud.inFile.toLocaleString("en-US")} points, ${src.groundCount.toLocaleString("en-US")} classified as ground. Reference: ${src.cloud.crs?.label ?? "not stated"}.`;
    pane.append(h("p", { id: "models-ground-facts" }, `${src.name}: ${facts}`),
      h("div", { class: "models-row" }, h("label", { class: "models-field" }, "Ground heights are", vert), h("label", { class: "models-field" }, "Collected", date)),
      h("p", { class: "models-small" }, `Model photos: ${this.project?.photos.find((x) => x.meta.takenAt)?.meta.takenAt?.slice(0, 10) ?? "date unknown"} · ground: ${src.date ?? "date unknown"}. Older ground may not show newer roads, fire or logging.`));
    if ("error" in g.grid) { pane.append(h("p", { class: "models-warn", id: "models-ground-error" }, g.grid.error)); return; }
    const st = g.stats;
    if (st) pane.append(h("p", { id: "models-support" }, `Under the model: ${st.observed ? `${Math.round((st.observed / st.underModel) * 100)}% observed ground returns, ` : ""}${st.unknown ? `${Math.round((st.unknown / st.underModel) * 100)}% ground with unknown support, ` : ""}${Math.round((st.noGround / st.underModel) * 100)}% with no ground data.`));
    const status = { none: "No ground", blocked: "Can't be placed", check: "Check the match", confirmed: "Match confirmed" }[a.horizontal];
    pane.append(h("div", { class: `models-align ${a.horizontal}`, id: "models-align" }, h("b", {}, `Alignment: ${status} · heights ${a.vertical === "tied" ? "tied (same reference)" : "kept apart"}`), ...a.reasons.map((r) => h("p", {}, r))));
    if (a.horizontal === "check" || a.horizontal === "confirmed") {
      const nx = h("input", { type: "number", step: 0.5, value: Math.round(mToFt(this.shift.x) * 10) / 10, id: "models-nudge-x" });
      const ny = h("input", { type: "number", step: 0.5, value: Math.round(mToFt(this.shift.y) * 10) / 10, id: "models-nudge-y" });
      const apply = () => { this.shift = { x: Number(nx.value) / 3.28084 || 0, y: Number(ny.value) / 3.28084 || 0 }; this.confirmed = false; this.regrid(); this.render(); };
      nx.addEventListener("change", apply); ny.addEventListener("change", apply);
      const ok = h("input", { type: "checkbox", id: "models-confirm", checked: this.confirmed });
      ok.addEventListener("change", () => { this.confirmed = ok.checked; this.regrid(); this.render(); });
      pane.append(h("div", { class: "models-row" }, h("label", { class: "models-field" }, "Move ground east (ft)", nx), h("label", { class: "models-field" }, "north (ft)", ny)),
        h("label", { class: "models-check" }, ok, " I checked features in both and they line up"));
    }
    if (v) {
      const modes: Array<[string, () => void, boolean, string]> = [
        ["Model", () => { v.opts.mode = "model"; v.setMask(null); v.draw(); }, true, "models-mode-model"],
        ["Ground alone", () => { v.opts.mode = "ground"; v.opts.groundZOffset = 0; v.draw(); }, true, "models-mode-ground"],
        ["Swipe", () => { v.opts.mode = "swipe"; v.opts.groundZOffset = 0; if (!a.linked3d) v.topView(); v.draw(); }, a.swipe, "models-mode-swipe"],
        ["Same angle, side by side", () => { v.opts.mode = "side"; v.opts.groundZOffset = a.linked3d ? 0 : this.baseOffset(); v.draw(); }, a.swipe, "models-mode-side"],
      ];
      const un = h("input", { type: "checkbox", id: "models-unsupported", checked: this.showUnsupported });
      un.addEventListener("change", () => { this.showUnsupported = un.checked; v.setMask(un.checked ? this.unsupportedLayer() : null); v.opts.showMask = un.checked; v.opts.mode = "model"; v.draw(); });
      pane.append(h("div", { class: "models-split" }, this.viewerBox(), h("div", { class: "models-side" },
        h("div", { class: "models-row" }, ...modes.map(([t, f, en, id]) => { const b = btn(t, f, "small"); b.id = id; b.disabled = !en; return b; })),
        a.swipe && !a.linked3d ? h("p", { class: "models-note-line" }, "Swipe is overhead only and the side-by-side view isn't height-linked: the ground is drawn at the model's base for shape comparison, because the heights don't share a reference.") : null,
        h("label", { class: "models-check" }, un, " Mark model areas with no ground data (red)"),
        h("p", { class: "models-small" }, "Ground colours: green = observed ground returns, amber = support unknown. Empty = no data; nothing is filled in."))));
    } else pane.append(this.viewerBox());
  }

  /** Lifts the ground to the model's lowest point for an unlinked shape comparison (shown and labelled as such). */
  private baseOffset(): number {
    const g = this.ground?.grid;
    if (!g || "error" in g) return 0;
    let lo = Infinity;
    for (const z of g.heights) if (!Number.isNaN(z) && z < lo) lo = z;
    return Number.isFinite(lo) ? this.localBounds().minZ - lo : 0;
  }

  // ------------------------------------------------------------------------------------------------- W15, W16, W18, W19

  private renderExport(pane: HTMLElement): void {
    pane.append(h("h3", {}, "Export"));
    if (!this.cloud) { pane.append(h("p", {}, "Open a model first (step 4).")); return; }
    const c = this.cloud;
    const title = h("input", { type: "text", id: "models-pic-title", placeholder: "Optional title", maxlength: 80 });
    const detail = h("select", { id: "models-glb-detail" }, ...[500_000, 1_000_000, 3_000_000].map((n) => h("option", { value: n, selected: n === 1_000_000 }, `${(n / 1e6).toFixed(1)} million points (about ${mb(Math.min(n, c.count) * 16)})`)));
    const withGround = h("input", { type: "checkbox", id: "models-review-ground", checked: !!this.groundGridOk(), disabled: !this.groundGridOk() });
    const withLoc = h("input", { type: "checkbox", id: "models-review-location", checked: this.frame!.scale !== "local", disabled: this.frame!.scale === "local" });
    const rev = this.cloudRevision != null ? this.project?.revisions.find((r) => r.n === this.cloudRevision) : null;
    const files = rev ? rev.files.filter((f) => productKind(f)) : [];
    const fileBoxes = files.map((f) => ({ f, cb: h("input", { type: "checkbox", checked: true }) }));
    const ortho = rev?.files.find((f) => /odm_orthophoto\.tif$/i.test(f)) ?? null;
    pane.append(h("div", { class: "models-cards" },
      h("div", { class: "models-card" }, h("h4", {}, "Picture"), h("p", {}, "A PNG of the view as it is now. No location, notes or file names are added; landmarks in the picture can still show where it is."), title,
        this.cmd("Save picture…", "models-save-png", () => void this.savePicture(title.value.trim()), !this.viewer, "")),
      h("div", { class: "models-card" }, h("h4", {}, "Rotatable 3D model (GLB)"), h("p", {}, "Points with their colours, centred, with no map position or names. Opens in Windows 3D Viewer and most 3D apps. A shape can still identify a place."), detail,
        this.cmd("Save 3D model…", "models-save-glb", () => void this.saveGlb(Number(detail.value)), false, "")),
      h("div", { class: "models-card" }, h("h4", {}, "Analysis files"), h("p", {}, "Copies of the processor's files with a provenance.json saying how each was made. These can show where the place is."),
        files.length ? h("div", { class: "models-checks" }, ...fileBoxes.map(({ f, cb }) => h("label", { class: "models-check" }, cb, ` ${f} (${productKind(f)!.kind})`))) : h("p", { class: "models-small" }, "Open a built version (not a loose file) to copy its analysis files."),
        this.cmd("Copy to a folder…", "models-save-analysis", () => void this.saveAnalysis(rev!.n, fileBoxes.filter((x) => x.cb.checked).map((x) => x.f)), !files.length, "")),
      h("div", { class: "models-card" }, h("h4", {}, "Phone review copy"), h("p", {}, `A small .dsreview file for the DroneSurvey app (copy it over USB, then open it from the app's ground tools). Up to ${REVIEW_MAX_POINTS.toLocaleString("en-US")} points; raw photos and full point data stay here. No findings or notes are included.`),
        h("label", { class: "models-check" }, withGround, " Include the ground grid", this.align?.swipe ? "" : " (not aligned: shown on its own on the phone)"),
        h("label", { class: "models-check" }, withLoc, " Include the location (anyone with the file can see where this is)"),
        this.cmd("Save review copy…", "models-save-review", () => void this.saveReview(withGround.checked, withLoc.checked), false, "")),
      h("div", { class: "models-card" }, h("h4", {}, "Phone map"), h("p", {}, `The overhead picture as a .dsmap file for the DroneSurvey app: it shows on the phone's map under the drone and your position, with no signal needed. Up to ${PHONE_MAP_MAX_SIDE} pixels across. Copy it over USB or cloud storage, then open it from Map layers › Background. Anyone with the file can see where this is.`),
        ortho ? null : h("p", { class: "models-small" }, "Build with the overhead picture output, then open that version, to make one."),
        ortho ? (() => {
          const cb = h("input", { type: "checkbox", id: "models-map-blur", checked: this.blurMap });
          cb.addEventListener("change", () => { this.blurMap = cb.checked; });
          return h("div", {}, h("label", { class: "models-check" }, cb, " Blur faces and number plates first"),
            h("p", { class: "models-small", id: "models-map-blur-note" }, "Off unless ticked. It can miss some, and from straight above it finds few: look over the map before you share it."));
        })() : null,
        this.cmd("Save phone map…", "models-save-map", () => void this.savePhoneMap(rev!.n, ortho!), !ortho, "")),
      contourCard({
        cloud: c, frame: this.frame!, name: this.project?.name ?? "site",
        ground: this.align?.swipe && this.groundGridOk() ? { grid: this.groundGridOk()!, vertical: this.ground!.source.vertical, name: this.ground!.source.name } : null,
        busy: (text, f) => this.withBusy(text, f),
        save: (name, kind, data) => this.saveChecked(name, kind, data),
      })));
  }

  private groundGridOk(): GroundGrid | null {
    const g = this.ground?.grid;
    return g && !("error" in g) ? g : null;
  }

  private async savePicture(title: string): Promise<void> {
    await this.withBusy("Making the picture…", async () => {
      let png = await this.viewer!.png();
      if (title) {
        const img = await createImageBitmap(new Blob([png as BlobPart], { type: "image/png" }));
        const cv = new OffscreenCanvas(img.width, img.height + 56), g = cv.getContext("2d")!;
        g.fillStyle = "#111418"; g.fillRect(0, 0, cv.width, cv.height); g.drawImage(img, 0, 56);
        g.fillStyle = "#eef"; g.font = "28px sans-serif"; g.fillText(title, 18, 38);
        png = new Uint8Array(await (await cv.convertToBlob({ type: "image/png" })).arrayBuffer());
      }
      await this.saveChecked(title || this.project?.name || "model", "png", png);
    });
  }

  private async saveGlb(maxPoints: number): Promise<void> {
    await this.withBusy("Making the 3D model…", async () => {
      const glb = writePointsGlb(thinCloud(this.cloud!, maxPoints));
      readGlb(glb); // structure check before writing
      await this.saveChecked(this.project?.name ?? "model", "glb", glb);
    });
  }

  private async saveChecked(name: string, kind: "png" | "glb" | "dsreview" | "dsmap" | "kml" | "txt" | "dxf", data: Uint8Array): Promise<void> {
    const r = await this.api!.saveFile(name, kind, data);
    if (!r) return;
    const want = [...new Uint8Array(await crypto.subtle.digest("SHA-256", data as BufferSource))].map((x) => x.toString(16).padStart(2, "0")).join("");
    window.alert(r.sha256 === want && r.bytes === data.length ? `Saved ${r.name} (${mb(r.bytes)}) and checked it reads back intact.` : `${r.name} was written but didn't read back the same. Save it again.`);
  }

  private async saveAnalysis(rev: number, files: string[]): Promise<void> {
    if (!files.length) return;
    const p = this.project!;
    const products: ProductRecord[] = files.map((f) => ({ file: f.replace(/[\\/]/g, "_"), bytes: 0, kind: productKind(f)!.kind, acquisition: productKind(f)!.acquisition, reference: this.cloud?.crs?.label ?? "not stated", heights: VERTICAL_TEXT[this.frame?.vertical ?? "unknown"], units: "metres", noData: "as written by the processor" }));
    const r = this.cloudRevision === rev ? this.checkReport() : null;
    const sidecar = provenanceJson({
      project: p.name, revision: rev, createdAt: new Date().toISOString(), scale: this.frame?.scale ?? "approximate", products,
      sources: [{ name: `${summarize(p.photos).included} drone photos`, acquisition: "photogrammetry", date: p.photos.find((x) => x.meta.takenAt)?.meta.takenAt?.slice(0, 10) ?? null, credit: "" },
        ...(this.ground ? [{ name: this.ground.source.name, acquisition: (this.ground.source.kind === "grid" ? "terrain grid" : "lidar") as "terrain grid" | "lidar", date: this.ground.source.date, credit: "" }] : [])],
      checkpoints: typeof r === "object" && r?.rmseZ != null ? { status: "measured", rmseM: r.rmseZ, count: r.nZ, note: r.headline } : { status: "unknown", note: typeof r === "string" ? r : r?.headline ?? (p.build.checks.length ? "Checkpoints not measured on this version." : "No checkpoints were kept out.") },
      alignment: this.align ? `${this.align.horizontal}; heights ${this.align.vertical}` : "no ground source",
      operations: ["OpenDroneMap build on a local processor", `options: ${processorOptions(p.build, this.cameras()).map((o) => `${o.name}=${o.value}`).join(", ")}`],
    });
    await this.withBusy("Copying files…", async () => {
      const out = await this.api!.exportAnalysis(rev, files, sidecar);
      if (!out) return;
      window.alert("error" in out ? out.error : `Copied ${out.copied} file${out.copied === 1 ? "" : "s"} (${mb(out.bytes)}) and provenance.json into ${out.folder}.`);
    });
  }

  private async saveReview(withGround: boolean, withLocation: boolean): Promise<void> {
    await this.withBusy("Making the phone review copy…", async () => {
      const g = withGround ? this.groundGridOk() : null;
      const out = await writeReviewPackage({
        name: this.project?.name ?? this.cloudLabel, createdBy: `DroneSurvey Planner ${this.host.version}`, createdAt: new Date().toISOString(),
        scale: this.frame!.scale, frame: this.frame!, points: this.cloud!, pointsSource: "Photogrammetry (photo model)",
        pointsDate: this.project?.photos.find((x) => x.meta.takenAt)?.meta.takenAt?.slice(0, 10) ?? null, coverage: this.coverage,
        ground: g ? { grid: g, name: "Ground", source: this.ground!.source.kind === "grid" ? `Terrain grid ${this.ground!.source.name}` : `Lidar ground returns ${this.ground!.source.name}`, date: this.ground!.source.date, aligned: !!this.align?.swipe } : null,
        includeLocation: withLocation,
      });
      await readReviewPackage(out.bytes); // reopen and validate before writing
      await this.saveChecked(this.project?.name ?? "model", "dsreview", out.bytes);
    });
  }

  private async savePhoneMap(rev: number, file: string): Promise<void> {
    await this.withBusy("Making the phone map…", async () => {
      const f = await this.api!.readResult(`rev-${rev}/${file}`);
      if ("error" in f) { window.alert(f.error); return; }
      let ortho;
      try { ortho = await readOrthophoto(f.data); } catch (e) { window.alert((e as Error).message); return; }
      if (this.blurMap) {
        const el = document.getElementById("models-busy");
        if (el) el.textContent = "Looking for faces and number plates in the overhead picture…";
        const r = await Redactor.get().picture(ortho.rgba, ortho.width, ortho.height);
        ortho = { ...ortho, rgba: r.rgba };
        window.alert(`Covered in the overhead picture: ${coveredText(r.boxes)}. ${REDACT_LIMITS}`);
      }
      const cv = new OffscreenCanvas(ortho.width, ortho.height);
      cv.getContext("2d")!.putImageData(new ImageData(ortho.rgba as Uint8ClampedArray<ArrayBuffer>, ortho.width, ortho.height), 0, 0);
      const blob = await cv.convertToBlob({ type: "image/webp", quality: 0.85 });
      if (blob.type !== "image/webp") { window.alert("This computer couldn't make a WebP picture for the phone."); return; }
      const p = this.project;
      const out = await writePhoneMap({
        name: p?.name ?? "Overhead picture", createdBy: `DroneSurvey Planner ${this.host.version}`, createdAt: new Date().toISOString(),
        source: `Overhead picture from ${p ? summarize(p.photos).included : "the"} drone photos (OpenDroneMap)`,
        date: p?.photos.find((x) => x.meta.takenAt)?.meta.takenAt?.slice(0, 10) ?? null,
        ortho, webp: new Uint8Array(await blob.arrayBuffer()),
      });
      await readPhoneMap(out); // reopen and check before writing
      await this.saveChecked(p?.name ?? "map", "dsmap", out);
    });
  }

  /** For the smoke test. */
  get debug() { return { step: this.step, photos: this.project?.photos.length ?? 0, status: this.status?.state ?? null }; }
}

function checkRowText(r: { dE: number | null; dN: number | null; dH: number | null; dZ: number | null; note: string }): string {
  const cm = (m: number) => `${m >= 0 ? "+" : ""}${(m * 100).toFixed(1)} cm`;
  return [r.dH != null ? `sideways ${(r.dH * 100).toFixed(1)} cm (east ${cm(r.dE!)}, north ${cm(r.dN!)})` : "", r.dZ != null ? `height ${cm(r.dZ)}` : "", r.note].filter(Boolean).join(" · ");
}
