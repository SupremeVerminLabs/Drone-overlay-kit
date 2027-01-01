// The side panel's Mission and Shape tabs (pack 07): mission settings with the height reference first, the selected
// shape's settings, the shapes list, and the multi-spot tools (batch edit with a change preview, order, aim).
// Controls read their value through a getter, so a change made elsewhere (map drag, undo) just refreshes them.
// Exact number boxes (in feet/mph or metres/m/s, View > Units) replace the small sliders; tree density keeps its slider.
import type { Action, ElevationFn, FacadeItem, GridItem, OrbitItem, PathPoint, PatrolItem, Plan, PlanItem, WaypointsItem } from "../core/types";
import { APP_MAX_ALT_M } from "../core/types";
import { DEFAULT_SAFE_START_M, MIN_SAFE_START_M } from "../core/safeStart";

/** The last safe start height, so turning it off and on again keeps the pilot's choice. */
let lastSafeStart: number | null = null;
/** Assumed obstacle height offered when the pilot first picks "Assume obstacles this tall", metres (148 ft). */
const DEFAULT_ASSUME_M = 45;
import { cameraSpec, maxSpeedMps } from "../core/camera";
import { APP_MAX_LEG_M, droneLimitsText, fmtHeight } from "../core/warnings";
import { generateItem, orbitGimbalDeg, PATROL_MAX_LAPS, patrolLapM } from "../core/generate";
import { longestSideAngle, moveItem, removeItem, type Store } from "./state";
import { gridStats } from "./compute";
import { entryText, entryUnit, fmtArea, fmtEntry, fmtGsd, fmtLength, fromEntry, getUnits, treeDensityLabel, type EntryKind } from "./units";
import { btn, h, tip } from "./dom";
import {
  applyBatch, BATCH_LIMITS, batchPreview, deleteSelected, duplicateSelected, effective, insertMidpoints, isEmptyEdit, moveSelected,
  offsetSelected, reverseSelected, type BatchEdit,
} from "../core/batch";
import { aimPoints, type PointAim } from "../core/targeting";
import { icon } from "./icons";
import { SURFACE_LIMITS_TEXT } from "../core/surface";
import { surfaceSettings } from "../core/surfaceReport";
import {
  corridorControls, facadeShapeControls, gridExtras, inspectionControls, orbitExtras, panoramaControls, pathPoiCard, poisSection, shapeSignature,
  spotPoiControl, toCorridorButton, type Kit,
} from "./shapeControls";

/** Batch edit fields as typed (blank = leave unchanged). */
interface BatchDraft { setAgl: string; offsetAgl: string; headingMode: "" | "set" | "follow"; heading: string; gimbal: string; speed: string; photo: "" | "add" | "remove"; hover: string }
const EMPTY_DRAFT: BatchDraft = { setAgl: "", offsetAgl: "", headingMode: "", heading: "", gimbal: "", speed: "", photo: "", hover: "" };
/** Longest preview table; the rest is counted. */
const PREVIEW_ROWS = 40;

const TREE_TIP = "Thicker trees: photos and lines move closer together, so the 3D model gets more views of each tree and more ground through the gaps.";
const TYPE_LABEL: Record<PlanItem["type"], string> = {
  waypoints: "Spots", grid: "Area scan", orbit: "Orbit", patrol: "Patrol", facade: "Facade", corridor: "Corridor", panorama: "Panorama", inspection: "Inspection",
};
const TYPE_ICON: Record<PlanItem["type"], string> = {
  waypoints: "waypoint", grid: "scan", orbit: "orbit", patrol: "patrol", facade: "grid", corridor: "map", panorama: "photo", inspection: "aim",
};

/** The Shape tab's heading for a shape (pack 08 frames P12-P16). */
function shapeTitle(it: PlanItem): string {
  if (it.type === "grid" && (it.obliqueDeg ?? 0) > 0) return "Oblique grid";
  if (it.type === "orbit") {
    const spiral = (it.endRadiusM != null && it.endRadiusM !== it.radiusM) || (it.endAglM != null && it.endAglM !== it.aglM);
    return spiral ? "Spiral orbit" : (it.arcDeg ?? 360) < 360 && (it.laps ?? 1) <= 1 ? "Orbit arc" : "Orbit a pin";
  }
  if (it.type === "corridor") return "Corridor scan";
  if (it.type === "inspection") return "Inspection spots";
  if (it.type === "facade" && it.shape === "circle") return "Tower (round facade)";
  return TYPE_LABEL[it.type];
}

function shapeIcon(it: PlanItem): string {
  if (it.type === "grid" && (it.obliqueDeg ?? 0) > 0) return "oblique";
  if (it.type === "orbit") return "spiral";
  if (it.type === "corridor") return "corridor";
  if (it.type === "panorama") return "panorama";
  return TYPE_ICON[it.type];
}

/** Short notes under a shape's settings (pack 08 frames P12-P16), or null. */
function SHAPE_TIPS(it: PlanItem): string[] | null {
  switch (it.type) {
    case "orbit": return ["Equal start and end values give a level orbit.", "Different end height or radius makes a spiral, changing evenly round the laps. A partial arc needs at least 30°.", "Heights use the ground data; the camera faces the centre or a point of interest."];
    case "corridor": return ["Edit the centre line to move bends.", "Review the turns at both ends and check the coverage across the width.", "The outside passes are checked as well as the centre line."];
    case "panorama": return ["Individual photos, no stitching.", "The drone app turns in place for each photo, one reviewed leg at a time.", "Review the turns and that the camera can trigger at each heading."];
    case "grid": return (it.obliqueDeg ?? 0) > 0 ? ["Angled passes add spots and time.", "Coverage is worked out again when the camera, tilt or overlap changes.", "Tilt is measured off straight down."] : null;
    case "inspection": return ["Dashed rays show where the camera points.", "Select a spot to see its angles. A tilt the gimbal can't reach is flagged in Checks."];
    default: return null;
  }
}

export interface SliderOpts {
  label: string;
  /** Limits and step in the plan's own units (metres, m/s, %, degrees). */
  min: number;
  max: number;
  step: number;
  get: () => number;
  set: (v: number) => void;
  /** Heights and lengths ("len") or speeds: shown and typed in feet/mph or metres/m/s. */
  unit?: EntryKind;
  /** Fixed unit text for anything else: "%", "°", "s". */
  suffix?: string;
  /** A small note under the box, e.g. "every 22°". */
  note?: (v: number) => string;
  hint?: string;
  key: string;
  disabled?: () => boolean;
  /** Keep a slider beside the number box (tree density). */
  range?: boolean;
  /** Take the whole row instead of half. */
  full?: boolean;
}

export class Panel {
  private syncers: (() => void)[] = [];
  private signature = "";
  /** Asks main to start a drawing tool (e.g. "Add points" on a path). */
  onAddPoints: (itemId: string) => void = () => {};
  /** Asks main to start adding spots to an inspection shape. */
  onAddInspectionSpots: (itemId: string) => void = () => {};
  /** Ground height lookup (set by main), for terrain-correct camera aiming. */
  elevation: () => ElevationFn | null = () => null;
  /** "Plan a camera check flight" (above-obstacles mode): main builds and saves the separate mission. */
  onCameraCheck: () => void = () => {};
  /** "Add camera check photos" (above-obstacles mode): main reads the photos and raises the heights where taller. */
  onCameraPhotos: () => void = () => {};
  /** Drafts of the multi-point tools, kept across panel rebuilds. */
  private draft: BatchDraft = { ...EMPTY_DRAFT };
  private offsetDraft = { n: "", e: "" };
  /** Which tool's preview the map shows. */
  private active: "batch" | "offset" | "aim" | null = null;
  /** Filled in by the multi-point tools when the panel is built; updatePreview writes into them. */
  private pv: { batch?: HTMLElement; batchApply?: HTMLButtonElement; offset?: HTMLElement; offsetApply?: HTMLButtonElement; aim?: HTMLElement; aimApply?: HTMLButtonElement } = {};

  constructor(
    private readonly root: HTMLElement,
    private readonly store: Store,
    /** The Mission tab's settings (height reference first) and its "More settings" below the review boundary. */
    private readonly missionRoot: HTMLElement = document.createElement("div"),
    private readonly moreRoot: HTMLElement = document.createElement("div"),
  ) {}

  /** Rebuilds when the plan's structure changed, else just refreshes the values. */
  update(force = false): void {
    const sig = this.structure();
    if (force || sig !== this.signature) { this.signature = sig; this.render(); }
    else this.refresh();
  }

  private structure(): string {
    const s = this.store;
    const items = s.plan.items.map((it) => `${it.id}|${it.name}|${it.type}|${s.hidden.has(it.id)}|${it.type === "waypoints" ? it.points.length : ""}|${it.type === "orbit" ? it.autoGimbal : ""}`);
    return JSON.stringify([s.selection, s.pointIds, !!s.target, items, s.plan.drone, getUnits(), shapeSignature(s.plan)]);
  }

  /** Puts current values into every control (except the one being typed in). */
  refresh(): void {
    for (const f of this.syncers) f();
    this.updatePreview();
  }

  private change(fn: (p: Plan) => void, key: string): void {
    this.store.change(fn, "panel", key);
    this.refresh();
  }

  private render(): void {
    const scroller = this.root.closest("#side-scroll") ?? this.root.parentElement ?? this.root;
    const scroll = scroller.scrollTop;
    this.syncers = [];
    this.pv = {};
    this.missionRoot.replaceChildren(this.settingsSection());
    this.moreRoot.replaceChildren(this.moreSection());
    this.root.replaceChildren(this.selectedSection(), this.itemsSection(), poisSection(this.kit()));
    scroller.scrollTop = scroll;
    this.refresh();
  }

  /** The panel's own controls, for the shape builders in shapeControls.ts. */
  private kit(): Kit {
    return {
      store: this.store,
      slider: (o) => this.slider(o),
      check: (label, get, set, hint) => this.check(label, get, set, hint),
      select: (label, options, get, set, hint) => this.select(label, options, get, set, hint),
      optionalNumber: (label, placeholder, get, set, min, max, hint, unitKind, suffix) => this.optionalNumber(label, placeholder, get, set, min, max, hint, unitKind, suffix),
      common: (it, opts) => this.common(it, opts),
      change: (fn, key) => this.change(fn, key),
      rebuild: () => this.update(true),
      live: (it) => this.live(it),
      onSync: (fn) => { this.syncers.push(fn); },
      addInspectionSpots: (id) => this.onAddInspectionSpots(id),
    };
  }

  /** Two-column form: number boxes pair up, everything else takes the whole row. */
  private form(...kids: (HTMLElement | null | false)[]): HTMLElement {
    return h("div", { class: "form" }, ...kids);
  }

  // ---------------------------------------------------------------- controls

  private slider(o: SliderOpts): HTMLElement {
    const k = o.unit;
    const clamp = (v: number) => Math.min(o.max, Math.max(o.min, v));
    const toBox = (v: number) => (k ? entryText(k, v) : String(Math.round(v * 100) / 100));
    const num = h("input", { type: "number", step: k ? (k === "speed" ? 0.1 : 1) : o.step, "aria-label": o.label });
    const unit = h("span", { class: "unit" });
    const box = h("div", { class: "box" }, num, unit);
    const note = h("div", { class: "field-note" });
    const apply = (raw: number, metric = false) => {
      if (!Number.isFinite(raw)) return;
      const v = clamp(metric || !k ? raw : fromEntry(k, raw));
      this.change(() => o.set(v), o.key);
      if (!metric) num.value = toBox(o.get());
    };
    num.addEventListener("change", () => apply(Number(num.value)));
    num.addEventListener("keydown", (e) => { if (e.key === "Enter") apply(Number(num.value)); });
    num.addEventListener("blur", () => { num.value = toBox(o.get()); });
    let range: HTMLInputElement | null = null;
    if (o.range) {
      range = h("input", { type: "range", min: o.min, max: o.max, step: o.step, "aria-label": o.label });
      const r = range;
      r.addEventListener("input", () => apply(Number(r.value), true));
    }
    this.syncers.push(() => {
      const v = o.get();
      if (document.activeElement !== num) num.value = toBox(v);
      unit.textContent = k ? entryUnit(k) : (o.suffix ?? "");
      if (range && document.activeElement !== range) range.value = String(v);
      note.textContent = o.note ? o.note(v) : "";
      const dis = o.disabled?.() ?? false;
      num.disabled = dis;
      if (range) range.disabled = dis;
    });
    return h("div", { class: `field slider${o.full || o.range ? "" : " half"}` },
      h("label", {}, o.label, o.hint ? tip(o.hint) : null),
      range ? h("div", { class: "row" }, range, box) : box,
      note,
    );
  }

  /** An on/off switch on the right of its label. */
  private check(label: string, get: () => boolean, set: (v: boolean) => void, hint?: string, id?: string): HTMLElement {
    const box = h("input", { type: "checkbox", class: "switch", role: "switch", id, "aria-label": label });
    box.addEventListener("change", () => this.change(() => set(box.checked), `chk:${label}:${Math.random()}`));
    this.syncers.push(() => { box.checked = get(); });
    return h("label", { class: "field switch" }, h("span", { class: "switch-label" }, label, hint ? tip(hint) : null), box);
  }

  private select<T extends string>(label: string, options: [T, string][], get: () => T, set: (v: T) => void, hint?: string, id?: string): HTMLElement {
    const sel = h("select", { id, "aria-label": label });
    for (const [v, t] of options) sel.append(h("option", { value: v }, t));
    sel.addEventListener("change", () => this.change(() => set(sel.value as T), `sel:${label}:${Math.random()}`));
    this.syncers.push(() => { sel.value = get(); });
    return h("div", { class: "field" }, h("label", {}, label, hint ? tip(hint) : null), sel);
  }

  /** Number box that can be left blank (blank = use the default shown in grey). */
  private optionalNumber(label: string, placeholder: string, get: () => number | null | undefined, set: (v: number | null) => void, min: number, max: number, hint?: string, unitKind?: EntryKind, suffix = ""): HTMLElement {
    const num = h("input", { type: "number", step: 1, placeholder, "aria-label": label });
    const unit = h("span", { class: "unit" });
    const apply = () => {
      const t = num.value.trim();
      if (t === "") { this.change(() => set(null), `opt:${label}`); return; }
      const raw = Number(t);
      if (!Number.isFinite(raw)) return;
      const v = unitKind ? fromEntry(unitKind, raw) : raw;
      this.change(() => set(Math.min(max, Math.max(min, v))), `opt:${label}`);
    };
    num.addEventListener("change", apply);
    this.syncers.push(() => {
      const v = get();
      if (document.activeElement !== num) num.value = v == null ? "" : unitKind ? entryText(unitKind, v) : String(Math.round(v * 10) / 10);
      unit.textContent = unitKind ? entryUnit(unitKind) : suffix;
    });
    return h("div", { class: "field half" }, h("label", {}, label, hint ? tip(hint) : null), h("div", { class: "box" }, num, unit));
  }

  private text(label: string, get: () => string, set: (v: string) => void): HTMLElement {
    const input = h("input", { type: "text", class: "wide" });
    input.addEventListener("input", () => this.change(() => set(input.value), `text:${label}`));
    input.addEventListener("change", () => this.update(true));
    this.syncers.push(() => { if (document.activeElement !== input) input.value = get(); });
    return h("div", { class: "field" }, h("label", {}, label), input);
  }

  // ---------------------------------------------------------------- sections

  /** Height reference: the plan-wide choice between heights above the ground under each spot and above the takeoff. */
  private heightRef(id?: string): HTMLElement {
    const s = this.store;
    const note = h("p", { class: "field-note" });
    const el = this.select<"ground" | "takeoff">("Height reference", [["takeoff", "Above takeoff"], ["ground", "Above ground (terrain follow)"]],
      () => (s.plan.settings.terrainFollow ? "ground" : "takeoff"), (v) => { s.plan.settings.terrainFollow = v === "ground"; if (v !== "ground") s.plan.settings.heightMode = "ground"; },
      "Above ground keeps each spot its set height above the ground under it, using elevation data (needed to save). Above takeoff measures every height from the takeoff point.",
      id);
    el.append(note);
    this.syncers.push(() => {
      note.textContent = s.plan.settings.terrainFollow
        ? "Each spot keeps its height above the ground under it. Trees, wires and buildings are not in the ground data."
        : "Rising ground reduces clearance.";
    });
    return el;
  }

  /** Mission settings (pack 07 P02): height reference first, cruise speed, first climb, end of route. */
  private settingsSection(): HTMLElement {
    if (this.store.plan.settings.safeStartM != null) lastSafeStart = this.store.plan.settings.safeStartM;
    const s = this.store;
    const st = () => s.plan.settings;
    return h("section", { class: "block", id: "mission-block" },
      h("h2", {}, "Mission settings"),
      this.form(
        this.heightRef("sel-height-ref"),
        ...this.surfaceFields(),
        this.slider({ label: "Cruise speed", min: 0.5, max: maxSpeedMps(s.plan.drone), step: 0.1, unit: "speed", key: "set:speed", get: () => st().speedMps, set: (v) => { st().speedMps = v; }, hint: `Default speed for new shapes and for the smooth preview. ${droneLimitsText(s.plan.drone)}` }),
        this.slider({ label: "First climb", min: MIN_SAFE_START_M, max: APP_MAX_ALT_M, step: 1, unit: "len", key: "set:safestart", get: () => st().safeStartM ?? lastSafeStart ?? DEFAULT_SAFE_START_M, set: (v) => { st().safeStartM = v; lastSafeStart = v; }, hint: "Height above the takeoff point to climb straight up to before moving toward the first spot. Pick it above the tallest trees or buildings around the takeoff. Changing it turns the climb on." }),
        this.check("Climb over takeoff first", () => st().safeStartM != null, (v) => { st().safeStartM = v ? (lastSafeStart ?? DEFAULT_SAFE_START_M) : null; },
          "Before the first leg the drone climbs straight up over the takeoff to the first climb height (or the first spot's height if that's higher), then moves toward the first spot. Keeps it clear of trees around a small clearing.", "chk-safe-start"),
        h("hr", {}),
        this.select<"hover" | "returnHome">("End of route", [["hover", "Hover in place"], ["returnHome", "Return home"]], () => st().finishAction, (v) => { st().finishAction = v; }, "What the plan asks the drone to do after the last spot. The drone app may always choose to hover.", "sel-finish"),
      ),
    );
  }

  /** Everything else about the mission, below the review boundary. */
  private moreSection(): HTMLElement {
    const s = this.store;
    const st = () => s.plan.settings;
    const applyAll = btn("Use cruise speed for every shape", () => this.change((p) => { for (const it of p.items) it.speedMps = p.settings.speedMps; }, "speed-all"), "small");
    // rarely changed, so folded under its title until opened (Vermin, Jan 1: no scrolling to see a single module)
    const box = h("details", { class: "block fold", id: "more-block" }, h("summary", {}, "More settings"));
    box.open = localStorage.getItem("planner.more.open") === "1";
    box.addEventListener("toggle", () => localStorage.setItem("planner.more.open", box.open ? "1" : "0"));
    box.append(
      this.form(
        this.text("Mission name", () => s.plan.name, (v) => { s.plan.name = v; }),
        applyAll,
        this.slider({ label: "Longest straight leg", min: 20, max: 95, step: 1, unit: "len", key: "set:maxleg", get: () => st().maxLegM, set: (v) => { st().maxLegM = v; }, hint: `Longer legs get plain in-between spots. The drone app itself flies legs up to ${fmtHeight(APP_MAX_LEG_M)}.` }),
        this.slider({ label: "Obstacle distance", min: 5, max: 200, step: 1, unit: "len", key: "set:obsbuf", get: () => st().obstacleBufferM ?? 30, set: (v) => { st().obstacleBufferM = v; }, hint: "Power lines, towers and buildings closer to the route than this count as in the way." }),
        this.slider({ label: "Clearance above obstacles", min: 3, max: 60, step: 1, unit: "len", key: "set:obsclr", get: () => st().obstacleClearanceM ?? 15, set: (v) => { st().obstacleClearanceM = v; }, hint: "How far above an obstacle's top the drone must be when it's close." }),
        ...((st().ignoredObstacles?.length ?? 0) > 0
          ? [btn(`Clear ${st().ignoredObstacles!.length} obstacle override${st().ignoredObstacles!.length === 1 ? "" : "s"}`, () => this.change((p) => { p.settings.ignoredObstacles = []; }, "obs-clear"), "small")]
          : []),
      ),
    );
    return box;
  }

  private itemsSection(): HTMLElement {
    const s = this.store;
    const list = h("ul", { class: "items" });
    if (s.plan.items.length === 0) list.append(h("li", { class: "empty" }, "No shapes yet. Pick a mission type from File > New mission, or draw one with the tools over the map: Spots, Scan, Orbit, Patrol, or More for a facade, tower, corridor, panorama or inspection spots."));
    s.plan.items.forEach((it, i) => {
      const sel = s.selection.itemId === it.id;
      const hidden = s.hidden.has(it.id);
      const name = h("span", { class: "item-name", title: "Click to select, double-click to rename" }, it.name);
      name.addEventListener("click", () => s.select(it.id));
      name.addEventListener("dblclick", () => this.rename(it));
      const row = h("li", { class: `item${sel ? " sel" : ""}${hidden ? " hidden" : ""}`, "data-id": it.id },
        h("span", { class: "item-icon", title: TYPE_LABEL[it.type] }, icon(TYPE_ICON[it.type], 18)),
        name,
        btn(hidden ? "◌" : "◉", () => { if (hidden) s.hidden.delete(it.id); else s.hidden.add(it.id); s.emit("view", "panel"); this.update(true); }, "icon", hidden ? "Show on map" : "Hide on map (it is still flown)"),
        btn("✎", () => this.rename(it), "icon", "Rename"),
        btn("↑", () => this.change((p) => moveItem(p, it.id, -1), `mv:${Math.random()}`), "icon", "Fly earlier"),
        btn("↓", () => this.change((p) => moveItem(p, it.id, 1), `mv:${Math.random()}`), "icon", "Fly later"),
        btn("✕", () => this.deleteItem(it), "icon danger", "Delete"),
      );
      if (i === 0 && s.plan.items.length > 1) row.title = "Flown first";
      list.append(row);
    });
    return h("section", { class: "block", id: "shapes-block" }, h("h3", {}, "All shapes ", h("small", { class: "note" }, "flown top to bottom")), list);
  }

  /** Inline rename in the list (Electron has no window.prompt). Enter or clicking away keeps it, Esc cancels. */
  private rename(it: PlanItem): void {
    const row = [...this.root.querySelectorAll<HTMLElement>("ul.items li")].find((li) => li.dataset.id === it.id);
    const nameEl = row?.querySelector<HTMLElement>(".item-name");
    if (!row || !nameEl) return;
    const input = h("input", { type: "text", class: "rename", value: it.name, "aria-label": "Shape name" });
    let done = false;
    const finish = (keep: boolean) => {
      if (done) return;
      done = true;
      const name = input.value.trim();
      if (keep && name && name !== it.name) {
        this.store.change((p) => { const x = p.items.find((y) => y.id === it.id); if (x) x.name = name.slice(0, 80); }, "panel");
      }
      this.update(true);
    };
    input.addEventListener("keydown", (e) => {
      if (e.key === "Enter") { e.preventDefault(); finish(true); }
      else if (e.key === "Escape") { e.preventDefault(); e.stopPropagation(); finish(false); }
    });
    input.addEventListener("blur", () => finish(true));
    nameEl.replaceWith(input);
    input.focus();
    input.select();
  }

  deleteItem(it: PlanItem): void {
    if (!window.confirm(`Delete "${it.name}"? (Ctrl+Z brings it back.)`)) return;
    this.store.change((p) => removeItem(p, it.id), "panel");
    this.update(true);
  }

  private selectedSection(): HTMLElement {
    const it = this.store.selectedItem;
    const s = this.store;
    if (!it) return h("section", { class: "block muted", id: "shape-block" }, h("h2", {}, "Shape"), h("p", { class: "note" }, "Click a shape on the map or in the list below to change its settings, or draw one with the tools over the map."));
    const idx = s.plan.items.findIndex((x) => x.id === it.id);
    const nSel = it.type === "waypoints" ? s.pointIds.length : 0;
    // Several spots selected: the batch edit is the whole Shape tab (pack 07 P03); the rest follows below it.
    const body = h("section", { class: "block", id: "shape-block" });
    if (it.type === "waypoints" && nSel >= 2) body.append(this.batchCard(it));
    body.append(
      h("h2", { class: "shape-title" }, icon(shapeIcon(it), 22), shapeTitle(it), h("span", { class: "aside" }, `Shape ${idx + 1} of ${s.plan.items.length}`)),
      h("p", { class: "note", title: "Double-click the name in the list below to rename it" }, it.name),
    );
    const k = this.kit();
    const controls = it.type === "waypoints" ? this.waypointsControls(it) : it.type === "grid" ? this.gridControls(it)
      : it.type === "orbit" ? this.orbitControls(it) : it.type === "patrol" ? this.patrolControls(it)
      : it.type === "corridor" ? corridorControls(k, it) : it.type === "panorama" ? panoramaControls(k, it)
      : it.type === "inspection" ? inspectionControls(k, it) : this.facadeControls(it);
    body.append(this.form(...controls));
    const tips = SHAPE_TIPS(it);
    if (tips) body.append(h("div", { class: "info-card", id: "shape-tips" }, h("b", {}, tips[0]), ...tips.slice(1).map((t) => h("span", {}, t))));
    return body;
  }

  /** Finds the live item by id (the object may be swapped by undo). */
  private live<T extends PlanItem>(it: T): T {
    return (this.store.plan.items.find((x) => x.id === it.id) as T | undefined) ?? it;
  }

  private common(it: PlanItem, opts: { agl?: boolean; gimbal?: boolean } = {}): HTMLElement[] {
    const L = () => this.live(it);
    const out: HTMLElement[] = [];
    if (opts.agl !== false) {
      out.push(this.heightRef());
      out.push(this.slider({ label: "Height", min: 5, max: 120, step: 1, key: `${it.id}:agl`, get: () => L().aglM, set: (v) => { L().aglM = v; }, unit: "len", hint: "With terrain follow: above the ground under each spot. Otherwise: above the takeoff point. 120 m (400 ft) is the US legal limit." }));
    }
    out.push(this.slider({ label: "Speed", min: 0.5, max: maxSpeedMps(this.store.plan.drone), step: 0.1, key: `${it.id}:speed`, get: () => L().speedMps, set: (v) => { L().speedMps = v; }, unit: "speed" }));
    if (opts.gimbal !== false) {
      out.push(this.slider({
        label: "Camera tilt", min: -90, max: 0, step: 1, key: `${it.id}:gimbal`, get: () => L().gimbalPitchDeg, set: (v) => { L().gimbalPitchDeg = v; },
        suffix: "°", note: (v) => (v <= -89.5 ? "Straight down" : v >= -0.5 ? "Level" : ""),
        hint: "Gimbal pitch: 0° looks at the horizon, -90° looks straight down.",
        disabled: () => { const x = L(); return x.type === "orbit" && x.autoGimbal; },
      }));
    }
    return out;
  }

  private waypointsControls(it: WaypointsItem): HTMLElement[] {
    const L = () => this.live(it);
    const out: HTMLElement[] = [...this.common(it)];
    out.push(h("div", { class: "row gap" },
      btn("Add spots on the map", () => this.onAddPoints(it.id), "outline small"),
      h("span", { class: "note" }, `${it.points.length} spot${it.points.length === 1 ? "" : "s"}`),
    ));
    out.push(this.pointsList(it));
    const nSel = this.store.pointIds.length;
    if (nSel >= 1) out.push(this.orderCard(it));
    out.push(this.aimCard(it));
    const poiCard = pathPoiCard(this.kit(), it);
    if (poiCard) out.push(poiCard);
    const toCorr = toCorridorButton(this.kit(), it);
    if (toCorr) out.push(toCorr);
    const idx = this.store.selection.point;
    const pt = idx !== null ? it.points[idx] : undefined;
    if (nSel > 1) return out;
    if (idx === null || !pt) {
      out.push(h("p", { class: "note" }, "Click a numbered point (on the map or in the list) to set its own height, direction, camera tilt and actions. Right-click a point on the map to delete it."));
      return out;
    }
    const P = (): PathPoint | undefined => L().points[idx];
    const box = h("div", { class: "subcard form" }, h("h4", {}, `Spot ${idx + 1}`));
    box.append(
      this.optionalNumber("Height above ground", `${entryText("len", it.aglM)} (shape's)`, () => P()?.aglM, (v) => { const p = P(); if (!p) return; if (v === null) delete p.aglM; else p.aglM = v; }, 1, 120, "Blank uses the shape's height.", "len"),
      this.optionalNumber("Facing", "follow the path", () => P()?.headingDeg ?? null, (v) => { const p = P(); if (!p) return; if (v === null) delete p.headingDeg; else p.headingDeg = ((v % 360) + 360) % 360; }, 0, 360, "Degrees from north: 0 north, 90 east. Blank faces the direction of travel.", undefined, "°"),
      this.optionalNumber("Camera tilt", `${Math.round(it.gimbalPitchDeg)} (shape's)`, () => P()?.gimbalPitchDeg, (v) => { const p = P(); if (!p) return; if (v === null) delete p.gimbalPitchDeg; else p.gimbalPitchDeg = v; }, -90, 0, "0 level, -90 straight down. Blank uses the shape's tilt.", undefined, "°"),
    );
    if (this.store.plan.pois?.length) box.append(spotPoiControl(this.kit(), it, idx));
    const has = (t: Action["type"]) => !!P()?.actions?.some((a) => a.type === t);
    const setActions = (photo: boolean, hover: number, vStart: boolean, vStop: boolean) => {
      const p = P();
      if (!p) return;
      const a: Action[] = [];
      if (vStart) a.push({ type: "videoStart" });
      if (hover > 0) a.push({ type: "hover", seconds: hover });
      if (photo) a.push({ type: "photo" });
      if (vStop) a.push({ type: "videoStop" });
      p.actions = a;
    };
    const hoverS = () => { const a = P()?.actions?.find((x) => x.type === "hover"); return a && a.type === "hover" ? a.seconds : 0; };
    box.append(
      h("h4", {}, "On arrival"),
      this.check("Take a photo", () => has("photo"), (v) => setActions(v, hoverS(), has("videoStart"), has("videoStop"))),
      this.check("Stop here", () => !!P()?.stop || !!P()?.actions?.length, (v) => { const p = P(); if (p) { if (v) p.stop = true; else delete p.stop; } },
        "The drone stops here. Points with a photo, hover or video always stop; points with nothing to do are flown through without stopping, corners rounded."),
      this.slider({ label: "Hover", min: 0, max: 60, step: 1, key: `${it.id}:${idx}:hover`, get: hoverS, set: (v) => setActions(has("photo"), v, has("videoStart"), has("videoStop")), suffix: "s", note: (v) => (v > 0 ? "" : "No hover") }),
      this.check("Start video", () => has("videoStart"), (v) => setActions(has("photo"), hoverS(), v, has("videoStop"))),
      this.check("Stop video", () => has("videoStop"), (v) => setActions(has("photo"), hoverS(), has("videoStart"), v)),
      h("div", { class: "row gap" },
        btn("Delete this point", () => this.change((p) => { const x = p.items.find((y) => y.id === it.id); if (x?.type === "waypoints") x.points.splice(idx, 1); }, `del:${Math.random()}`), "small danger"),
      ),
    );
    out.splice(out.indexOf(this.pointsListEl as HTMLElement) + 1, 0, box);
    return out;
  }

  // ---------------------------------------------------------------- path points: list, batch edit, order, aim

  private pointsListEl: HTMLElement | null = null;

  /** Table of the path's points; click, Shift+click and Ctrl+click select, like on the map. */
  private pointsList(it: WaypointsItem): HTMLElement {
    const s = this.store;
    const sel = new Set(s.pointIds);
    const body = h("tbody");
    const rows: HTMLTableRowElement[] = [];
    it.points.forEach((p, i) => {
      const row = h("tr", { class: sel.has(p.id ?? "") ? "sel" : "", "data-id": p.id ?? "", title: "Click to select. Ctrl+click adds or removes, Shift+click selects a range." });
      row.addEventListener("click", (ev) => {
        if (!p.id) return;
        s.clickPoint(it.id, p.id, { shift: ev.shiftKey, ctrl: ev.ctrlKey || ev.metaKey });
      });
      row.addEventListener("mousedown", (ev) => { if (ev.shiftKey) ev.preventDefault(); }); // no text selection on Shift+click
      rows.push(row);
      body.append(row);
      void i;
    });
    const fill = () => {
      const x = this.live(it);
      const pvIds = new Set(this.store.preview?.ids ?? []);
      x.points.forEach((p, i) => {
        const row = rows[i];
        if (!row) return;
        const e = effective(p, x);
        const own = (v: unknown) => (v === undefined ? "dflt" : "");
        const acts: string[] = [];
        if (e.photo) acts.push("📷");
        if (e.hoverS > 0) acts.push(`${Math.round(e.hoverS)}s`);
        if (e.video) acts.push(e.video === "start" ? "●rec" : e.video === "stop" ? "■rec" : "●■");
        row.replaceChildren(
          h("td", { class: "n" }, String(i + 1)),
          h("td", { class: own(p.aglM) }, fmtEntry("len", e.aglM)),
          h("td", { class: p.headingDeg == null ? "dflt" : "" }, e.headingDeg == null ? "path" : `${Math.round(e.headingDeg)}°`),
          h("td", { class: own(p.gimbalPitchDeg) }, `${Math.round(e.gimbalPitchDeg)}°`),
          h("td", { class: "acts" }, acts.join(" ") || "–"),
        );
        row.classList.toggle("pv", pvIds.has(p.id ?? ""));
      });
    };
    this.syncers.push(fill);
    const n = s.pointIds.length;
    const box = h("div", { class: "subcard points" },
      h("div", { class: "row gap" },
        h("h4", {}, "Points"),
        h("span", { class: "note", id: "points-selected" }, n ? `${n} selected` : "none selected"),
        h("span", { class: "spacer" }),
        btn("All", () => s.selectAllPoints(), "small", "Select every point (Ctrl+A)"),
        btn("None", () => s.clearPoints(), "small", "Clear the selection (Esc)"),
      ),
      h("div", { class: "points-scroll" },
        h("table", { class: "points-table" },
          h("thead", {}, h("tr", {}, h("th", {}, "#"), h("th", {}, "Height"), h("th", {}, "Facing"), h("th", {}, "Tilt"), h("th", {}, "On arrival"))),
          body,
        ),
      ),
      h("p", { class: "note" }, "Grey values come from the shape. Select several points with Shift+click, Ctrl+click, Ctrl+A or Shift+drag on the map; then change them together below."),
    );
    this.pointsListEl = box;
    return box;
  }

  /** Reads the batch draft. Returns the edit, or a plain reason when a field can't be used. */
  private parseDraft(): { edit: BatchEdit; error: string | null } {
    const d = this.draft;
    const edit: BatchEdit = {};
    const errors: string[] = [];
    const num = (raw: string, label: string): number | undefined => {
      const t = raw.trim();
      if (t === "") return undefined;
      const v = Number(t);
      if (!Number.isFinite(v)) { errors.push(`${label} isn't a number`); return undefined; }
      return v;
    };
    const len = (v: number | undefined) => (v === undefined ? undefined : fromEntry("len", v));
    edit.setAglM = len(num(d.setAgl, "Height"));
    edit.offsetAglM = len(num(d.offsetAgl, "Raise or lower"));
    if (edit.offsetAglM === 0) edit.offsetAglM = undefined;
    if (d.headingMode === "follow") edit.heading = "follow";
    else if (d.headingMode === "set") { const v = num(d.heading, "Facing"); if (v === undefined && !errors.length) errors.push("type a facing in degrees"); else edit.heading = v; }
    edit.gimbalPitchDeg = num(d.gimbal, "Camera tilt");
    const spd = num(d.speed, "Speed");
    edit.speedMps = spd === undefined ? undefined : fromEntry("speed", spd);
    if (d.photo) edit.photo = d.photo;
    edit.hoverS = num(d.hover, "Hover");
    return { edit, error: errors.length ? `Can't preview: ${errors.join("; ")}.` : null };
  }

  /** Batch edit (pack 07 P03): count above the form, blank fields keep each spot's value, a change preview, one undo step. */
  private batchCard(it: WaypointsItem): HTMLElement {
    const d = this.draft;
    const s = this.store;
    const field = (key: keyof BatchDraft, label: string, hint: string, unit: string, opts: { step?: number } = {}) => {
      const input = h("input", { type: "number", id: `batch-${key}`, placeholder: "Unchanged", step: opts.step ?? 1, value: String(d[key]), "aria-label": label });
      input.addEventListener("input", () => { (d as unknown as Record<string, string>)[key] = input.value; this.active = "batch"; this.updatePreview(); });
      return h("div", { class: "field half" }, h("label", {}, label, tip(hint)), h("div", { class: "box" }, input, h("span", { class: "unit" }, unit)));
    };
    const choice = <K extends "headingMode" | "photo">(key: K, label: string, options: [BatchDraft[K], string][]) => {
      const sel = h("select", { id: `batch-${key}`, "aria-label": label });
      for (const [v, t] of options) sel.append(h("option", { value: v }, t));
      sel.value = d[key];
      sel.addEventListener("change", () => { d[key] = sel.value as BatchDraft[K]; this.active = "batch"; this.updatePreview(); });
      return h("div", { class: "field half" }, h("label", {}, label), sel);
    };
    const x = this.live(it);
    const order = x.points.map((p, i) => (p.id && s.pointIds.includes(p.id) ? i + 1 : 0)).filter((n) => n > 0);
    const ids = order.length <= 6 ? order.join(" + ") : `${order.slice(0, 5).join(" + ")} + ${order.length - 5} more`;
    const lu = entryUnit("len"), su = entryUnit("speed");
    const preview = h("div", { class: "change-preview", id: "batch-preview" });
    const apply = btn(`Apply to ${order.length} spots`, () => this.applyBatchDraft(it), "primary");
    apply.prepend(icon("check", 18));
    apply.id = "batch-apply";
    const clear = btn("Clear", () => { this.draft = { ...EMPTY_DRAFT }; this.active = null; this.update(true); }, "", "Empty every field. Nothing in the route changes.");
    clear.id = "batch-clear";
    this.pv.batch = preview;
    this.pv.batchApply = apply;
    return h("div", { class: "batch", id: "batch-card" },
      h("div", { class: "batch-head" }, h("h2", {}, `Edit ${order.length} spots`), h("span", { class: "batch-ids", title: "Selected spots, in flying order" }, ids)),
      h("p", { class: "note" }, "Blank fields keep each original value."),
      h("div", { class: "form" },
        field("offsetAgl", "Raise or lower", `Adds this to each spot's height: +10 raises, -5 lowers. Applied after Height when both are filled in.`, lu),
        field("speed", "Speed", `Speed of the leg flown into each spot (up to ${fmtEntry("speed", BATCH_LIMITS.speed[1])}, the drone app's cap).`, su, { step: 0.1 }),
        field("gimbal", "Camera tilt", "0 level, -90 straight down.", "°"),
        choice("photo", "On arrival", [["", "Unchanged"], ["add", "Take a photo"], ["remove", "No photo"]]),
        field("setAgl", "Height", `Sets every spot to this height (${fmtEntry("len", BATCH_LIMITS.aglM[0])} to ${fmtEntry("len", BATCH_LIMITS.aglM[1])}).`, lu),
        field("hover", "Hover", "Seconds to hover on arrival; 0 removes the hover.", "s"),
        choice("headingMode", "Facing", [["", "Unchanged"], ["set", "Set to…"], ["follow", "Follow the path"]]),
        field("heading", "Facing direction", "Degrees from north: 0 north, 90 east. Used when Facing is Set to…", "°"),
      ),
      preview,
      h("p", { class: "note" }, "Preview only. Undo as one change. Esc clears the fields without applying."),
      h("div", { class: "batch-actions" }, clear, apply),
    );
  }

  private applyBatchDraft(it: WaypointsItem): void {
    const { edit, error } = this.parseDraft();
    if (error || isEmptyEdit(edit)) return;
    const ids = [...this.store.pointIds];
    this.store.change((p) => {
      const x = p.items.find((y) => y.id === it.id);
      if (x?.type === "waypoints") x.points = applyBatch(x.points, ids, edit, x).points;
    }, "panel");
    this.draft = { ...EMPTY_DRAFT };
    this.active = null;
    this.update(true);
  }

  private orderCard(it: WaypointsItem): HTMLElement {
    const s = this.store;
    const n = s.pointIds.length;
    const L = () => this.live(it);
    /** Runs a sequence operation on the live path as one undo step, then selects `select` (or keeps the selection). */
    const run = (op: (pts: PathPoint[], ids: string[]) => { points: PathPoint[]; select?: string[] }) => {
      const ids = [...s.pointIds];
      let select: string[] | undefined;
      s.change((p) => {
        const x = p.items.find((y) => y.id === it.id);
        if (x?.type !== "waypoints") return;
        const r = op(x.points, ids);
        x.points = r.points;
        select = r.select;
      }, "panel");
      if (select) s.setPoints(it.id, select);
      this.update(true);
    };
    const offN = h("input", { type: "number", class: "num", id: "offset-n", placeholder: "0", step: 1, value: this.offsetDraft.n });
    const offE = h("input", { type: "number", class: "num", id: "offset-e", placeholder: "0", step: 1, value: this.offsetDraft.e });
    const onOff = () => { this.offsetDraft = { n: offN.value, e: offE.value }; this.active = "offset"; this.updatePreview(); };
    offN.addEventListener("input", onOff);
    offE.addEventListener("input", onOff);
    const offPreview = h("div", { class: "preview", id: "offset-preview" });
    const offApply = btn("Move", () => {
      const nM = Number(this.offsetDraft.n || 0), eM = Number(this.offsetDraft.e || 0);
      if (!Number.isFinite(nM) || !Number.isFinite(eM) || (nM === 0 && eM === 0)) return;
      run((pts, ids) => ({ points: offsetSelected(pts, ids, nM, eM) }));
      this.offsetDraft = { n: "", e: "" };
      this.active = null;
      this.update(true);
    }, "primary small", "Move the selected points by this much");
    offApply.id = "offset-apply";
    this.pv.offset = offPreview;
    this.pv.offsetApply = offApply;
    const lastSelected = () => { const x = L(); const last = s.pointIds[s.pointIds.length - 1]; return x.points.findIndex((q) => q.id === last) === x.points.length - 1; };
    const del = btn(`Delete ${n === 1 ? "point" : `${n} points`}`, () => run((pts, ids) => ({ points: deleteSelected(pts, ids), select: [] })), "small danger", "Delete the selected points (Delete key). Ctrl+Z brings them back.");
    del.id = "order-delete";
    return h("div", { class: "subcard order" },
      h("h4", {}, n === 1 ? "Order and position (1 point)" : `Order and position (${n} points)`),
      h("div", { class: "row gap wrap" },
        btn("↑ Earlier", () => run((pts, ids) => ({ points: moveSelected(pts, ids, -1) })), "small", "Fly the selected points one place earlier"),
        btn("↓ Later", () => run((pts, ids) => ({ points: moveSelected(pts, ids, 1) })), "small", "Fly the selected points one place later"),
        n >= 2 ? btn("Reverse", () => run((pts, ids) => ({ points: reverseSelected(pts, ids) })), "small", "Reverse the order of the selected points (unselected points keep their places). Select all to reverse the whole path.") : null,
        btn("Duplicate", () => run((pts, ids) => { const r = duplicateSelected(pts, ids); return { points: r.points, select: r.newIds }; }), "small", "Copy the selected points (with their settings and actions) 5 m north-east, right after the last selected point"),
        btn("Insert midpoint", () => run((pts, ids) => { const r = insertMidpoints(pts, ids, L()); return { points: r.points, select: r.newIds.length ? r.newIds : ids }; }), "small", lastSelected() && n === 1 ? "The last point has no next point to put a midpoint before" : "Add a point half way to the next point after each selected point"),
        del,
      ),
      h("div", { class: "row gap" },
        h("span", { class: "note", title: "Negative numbers move south or west" }, "Move"), offN, h("span", { class: "note" }, "m N"), offE, h("span", { class: "note" }, "m E"), offApply,
      ),
      offPreview,
    );
  }

  private aimCard(it: WaypointsItem): HTMLElement {
    const s = this.store;
    const t = s.target;
    const height = h("input", { type: "number", class: "num", id: "aim-height", min: 0, max: 300, step: 1, value: String(t?.heightM ?? 0) });
    height.addEventListener("input", () => {
      const v = Number(height.value);
      if (s.target && Number.isFinite(v)) { s.target = { ...s.target, heightM: Math.min(300, Math.max(0, v)) }; this.active = "aim"; this.updatePreview(); }
    });
    const pick = btn(t ? "Pick again" : "Pick target on the map", () => { this.active = "aim"; s.setTool({ kind: "target" }); }, t ? "small" : "small primary", "Click the thing the camera should look at");
    pick.id = "aim-pick";
    const preview = h("div", { class: "preview", id: "aim-preview" });
    const apply = btn("Apply facing and tilt", () => this.applyAim(it), "primary small");
    apply.id = "aim-apply";
    this.pv.aim = preview;
    this.pv.aimApply = apply;
    if (t && this.active === null) this.active = "aim";
    const body = h("details", { class: "subcard aim", open: !!t },
      h("summary", {}, "Aim the camera at a target"),
      h("p", { class: "note" }, "Points the drone and tilts the camera at one spot (a building, a tree, a pin) from the selected points, or from every point when none is selected. Uses the ground height under each point and the target when it's loaded."),
      h("div", { class: "row gap" }, pick, t ? btn("Clear", () => { s.target = null; this.active = null; s.setPreview(null); this.update(true); }, "small") : null),
    );
    if (t) {
      body.append(
        h("div", { class: "row gap" }, h("span", { class: "note" }, "Aim"), height, h("span", { class: "note" }, "m above the target's ground")),
        preview,
        h("div", { class: "row gap" }, apply),
      );
    }
    return body;
  }

  private aims(it: WaypointsItem): PointAim[] {
    const s = this.store;
    if (!s.target) return [];
    const x = this.live(it);
    const ids = s.pointIds.length ? new Set(s.pointIds) : null;
    return aimPoints(x.points, ids, x.aglM, s.target, this.elevation(), s.plan.takeoff, s.plan.settings.terrainFollow);
  }

  private applyAim(it: WaypointsItem): void {
    const aims = this.aims(it);
    if (!aims.length) return;
    const by = new Map(aims.map((a) => [a.id, a]));
    this.store.change((p) => {
      const x = p.items.find((y) => y.id === it.id);
      if (x?.type !== "waypoints") return;
      for (const q of x.points) {
        const a = q.id ? by.get(q.id) : undefined;
        if (!a) continue;
        if (a.headingDeg !== null) q.headingDeg = a.headingDeg;
        q.gimbalPitchDeg = a.pitchDeg;
      }
    }, "panel");
    this.update(true);
  }

  /** Aim (drawing bar): pick a camera target for the selected path. False when no path is selected. */
  startAim(): boolean {
    const path = this.store.selectedPath;
    if (!path) return false;
    // Still drawing: the last spot is selected only because it was just placed.
    if (this.store.tool.kind === "waypoints") this.store.select(path.id);
    this.active = "aim";
    this.store.setTool({ kind: "target" });
    return true;
  }

  /** Esc: empties the batch fields and drops the preview, applying nothing. True when there was something to clear. */
  clearDraft(): boolean {
    const had = Object.values(this.draft).some((v) => v !== "") || this.offsetDraft.n !== "" || this.offsetDraft.e !== "";
    if (!had) return false;
    this.draft = { ...EMPTY_DRAFT };
    this.offsetDraft = { n: "", e: "" };
    this.active = null;
    this.update(true);
    return true;
  }

  /** Recomputes the multi-point previews (e.g. once ground heights have loaded). */
  refreshPreview(): void { this.updatePreview(); }

  /** Works out what the active multi-point tool would change, shows it in the panel and highlights it on the map. */
  private updatePreview(): void {
    const s = this.store;
    const it = s.selectedPath;
    const setText = (el: HTMLElement | undefined, ...kids: (Node | string)[]) => { if (el) el.replaceChildren(...kids); };
    if (!it) { s.setPreview(null); return; }
    const x = this.live(it);
    const ids = s.pointIds;
    const num = (i: number) => `#${i + 1}`;

    // Batch fields: old → new for every selected spot, and the proposed path for the dashed profile line.
    let batchIds: string[] = [];
    let proposal: PathPoint[] | null = null;
    if (this.pv.batch) {
      const { edit, error } = this.parseDraft();
      let ok = false;
      const head = (right: string) => h("div", { class: "cp-head" }, h("span", {}, "Change preview"), h("span", { id: "batch-count" }, right));
      if (error) setText(this.pv.batch, head(""), h("div", { class: "cp-warn" }, error));
      else if (isEmptyEdit(edit)) setText(this.pv.batch, head(`0 of ${ids.length}`), h("div", { class: "note" }, "Fill in a field to see each spot's old and new values here."));
      else {
        const { rows, changedCount } = batchPreview(x.points, ids, edit, x);
        batchIds = rows.filter((r) => r.changed.length).map((r) => r.id);
        ok = changedCount > 0;
        proposal = ok ? applyBatch(x.points, ids, edit, x).points : null;
        const list = h("ul", { class: "cp-rows" });
        const deg = (v: number) => `${Math.round(v)}°`;
        for (const r of rows.slice(0, PREVIEW_ROWS)) {
          const extra: string[] = [];
          for (const k of r.changed) {
            if (k === "gimbalPitchDeg") extra.push(`Tilt ${deg(r.after.gimbalPitchDeg)}`);
            else if (k === "speedMps") extra.push(fmtEntry("speed", r.after.speedMps));
            else if (k === "headingDeg") extra.push(r.after.headingDeg == null ? "Follow path" : `Face ${deg(r.after.headingDeg)}`);
            else if (k === "photo") extra.push(r.after.photo ? "Photo" : "No photo");
            else if (k === "hoverS") extra.push(r.after.hoverS > 0 ? `Hover ${Math.round(r.after.hoverS)} s` : "No hover");
          }
          const hChanged = r.changed.includes("aglM");
          list.append(h("li", { class: r.changed.length ? "" : "same", "data-id": r.id },
            h("span", { class: "cp-n" }, String(r.index + 1)),
            h("span", {}, fmtEntry("len", r.before.aglM)),
            h("span", { class: "cp-arrow" }, "›"),
            h("span", { class: hChanged ? "cp-new" : "" }, fmtEntry("len", r.after.aglM)),
            h("span", { class: "cp-extra" }, r.changed.length ? extra.join(" · ") : "No change"),
          ));
        }
        setText(this.pv.batch,
          head(`${changedCount} of ${ids.length}`),
          list,
          rows.length > PREVIEW_ROWS ? h("div", { class: "note" }, `…and ${rows.length - PREVIEW_ROWS} more`) : "",
          rows.some((r) => r.clamped) ? h("div", { class: "cp-warn" }, `${rows.filter((r) => r.clamped).length} spot${rows.filter((r) => r.clamped).length === 1 ? "" : "s"} held inside the drone app's limits (height ${fmtEntry("len", BATCH_LIMITS.aglM[0])} to ${fmtEntry("len", BATCH_LIMITS.aglM[1])}, tilt -90 to 0°, speed up to ${fmtEntry("speed", BATCH_LIMITS.speed[1])}, hover up to 60 s).`) : "",
        );
      }
      if (this.pv.batchApply) this.pv.batchApply.disabled = !ok;
    }

    // Offset
    let offIds: string[] = [];
    let ghosts: { lat: number; lon: number }[] = [];
    if (this.pv.offset) {
      const nM = Number(this.offsetDraft.n || 0), eM = Number(this.offsetDraft.e || 0);
      const valid = Number.isFinite(nM) && Number.isFinite(eM) && (nM !== 0 || eM !== 0);
      if (valid) {
        const moved = offsetSelected(x.points, ids, nM, eM);
        const set = new Set(ids);
        ghosts = moved.filter((q) => q.id && set.has(q.id));
        offIds = [...ids];
        setText(this.pv.offset, `${ids.length} point${ids.length === 1 ? "" : "s"} would move ${Math.round(Math.hypot(nM, eM) * 10) / 10} m (pink rings on the map).`);
      } else setText(this.pv.offset, "");
      if (this.pv.offsetApply) this.pv.offsetApply.disabled = !valid;
    }

    // Aim
    let aimIds: string[] = [];
    let aimLines: { from: { lat: number; lon: number }; to: { lat: number; lon: number }; clamped: boolean }[] = [];
    if (this.pv.aim && s.target) {
      const aims = this.aims(it);
      aimIds = aims.map((a) => a.id);
      aimLines = aims.map((a) => ({ from: x.points[a.index], to: s.target!.at, clamped: a.clamped }));
      const approx = aims.some((a) => a.approximate);
      const clamped = aims.filter((a) => a.clamped).length;
      const list = h("ul", { class: "changes" });
      for (const a of aims.slice(0, PREVIEW_ROWS)) {
        const q = x.points[a.index];
        const e = effective(q, x);
        const was = `${e.headingDeg == null ? "path" : `${Math.round(e.headingDeg)}°`} / ${Math.round(e.gimbalPitchDeg)}°`;
        const now = `${a.headingDeg == null ? "unchanged" : `${Math.round(a.headingDeg)}°`} / ${Math.round(a.pitchDeg)}°`;
        list.append(h("li", { class: a.clamped ? "warn" : "" }, h("b", {}, num(a.index)), ` ${was} → ${now} · ${Math.round(a.horizontalM)} m away`, a.clamped ? " (held level)" : ""));
      }
      setText(this.pv.aim,
        h("div", {}, h("b", { id: "aim-count" }, `${aims.length} point${aims.length === 1 ? "" : "s"}`), ids.length ? " (selected)" : " (the whole path; select points to aim only some)", h("span", { class: "note" }, " · facing / tilt now → after")),
        approx ? h("div", { class: "warn" }, "Ground heights at the takeoff or the target aren't loaded, so the tilt is approximate: heights are measured from the takeoff point and the target is assumed level with it.") : "",
        clamped ? h("div", { class: "warn" }, `The target is above the drone at ${clamped} point${clamped === 1 ? "" : "s"}: the camera can't look up, so the tilt is held level (0°).`) : "",
        list,
        aims.length > PREVIEW_ROWS ? h("div", { class: "note" }, `…and ${aims.length - PREVIEW_ROWS} more`) : "",
      );
      if (this.pv.aimApply) this.pv.aimApply.disabled = aims.length === 0;
    }

    if (this.active === "batch" && batchIds.length) s.setPreview({ ids: batchIds, proposal: proposal ? { itemId: x.id, points: proposal } : undefined });
    else if (this.active === "offset" && offIds.length) s.setPreview({ ids: offIds, ghosts });
    else if (this.active === "aim" && aimIds.length) s.setPreview({ ids: aimIds, aimLines });
    else s.setPreview(null);
  }

  private gridControls(it: GridItem): HTMLElement[] {
    const L = () => this.live(it);
    const drone = () => this.store.plan.drone;
    const out: HTMLElement[] = [...this.common(it)];
    out.push(
      this.slider({ label: "Front overlap", min: 50, max: 95, step: 1, key: `${it.id}:front`, get: () => L().frontOverlapPct, set: (v) => { L().frontOverlapPct = v; }, suffix: "%", hint: "How much each photo overlaps the next one along a line. 70–80% suits most maps." }),
      this.slider({ label: "Side overlap", min: 40, max: 95, step: 1, key: `${it.id}:side`, get: () => L().sideOverlapPct, set: (v) => { L().sideOverlapPct = v; }, suffix: "%", hint: "How much neighbouring flight lines overlap. 60–70% suits most maps." }),
    );
    const angle = this.slider({ label: "Line direction", min: 0, max: 179, step: 1, key: `${it.id}:angle`, get: () => L().angleDeg, set: (v) => { L().angleDeg = v; }, suffix: "°", note: () => "from north", hint: "Which way the flight lines run." });
    angle.append(btn("Fit to longest side", () => this.change(() => { L().angleDeg = longestSideAngle(L().polygon); }, `${it.id}:fit:${Math.random()}`), "small", "Run the lines along the area's longest edge: fewer turns."));
    out.push(
      angle,
      this.slider({ label: "Margin", min: 0, max: 50, step: 1, key: `${it.id}:margin`, get: () => L().marginM, set: (v) => { L().marginM = v; }, unit: "len", hint: "Extra distance flown past the area's edge, so the edges are covered well." }),
      this.check("Crosshatch (second pass at 90°)", () => L().crosshatch, (v) => { L().crosshatch = v; }, "Flies the area twice, crossing at right angles. Better 3D models, twice the photos."),
    );
    const sizes = cameraSpec(drone()).photoWidthOptions;
    if (sizes.length > 1) {
      out.push(this.select<string>("Photo size", sizes.map((w) => [String(w), w === 8000 ? "48 MP (8000 px wide)" : "12 MP (4000 px wide)"] as [string, string]), () => String(L().photoWidthPx), (v) => { L().photoWidthPx = Number(v); }, "Bigger photos show more detail (smaller GSD) but files are 4× larger."));
    }

    // Tree density, with the live numbers under it.
    const tree = this.slider({ label: "Tree density", min: 0, max: 100, step: 1, key: `${it.id}:trees`, get: () => L().treeDensityPct ?? 0, set: (v) => { L().treeDensityPct = v; }, suffix: "%", range: true, note: (v) => treeDensityLabel(v), hint: TREE_TIP });
    tree.classList.add("tree");
    tree.title = TREE_TIP;
    tree.append(h("div", { class: "ticks" }, ...["Open", "Light", "Medium", "Dense", "Very dense"].map((t) => h("span", {}, t))));
    out.push(tree);
    out.push(this.slider({ label: "Treetops or roofs", min: 0, max: 60, step: 1, key: `${it.id}:canopy`, get: () => L().canopyM ?? 0, set: (v) => { const x = L(); if (v < 1) delete x.canopyM; else x.canopyM = Math.round(v); }, unit: "len",
      note: (v) => (v < 1 ? "Overlap set on the ground" : "Overlap set on top of them"), hint: "How tall the trees or buildings you're mapping are. Photos overlap least on whatever is closest to the camera, so the planner spaces them for that height and the overlap you set holds on the treetops. More photos." }));
    out.push(...gridExtras(this.kit(), it));

    const stats = h("dl", { class: "stats" });
    const row = (k: string, hint?: string) => {
      const dd = h("dd");
      stats.append(h("dt", {}, k, hint ? tip(hint) : null), dd);
      return dd;
    };
    const used = row("Overlap used", "Front and side overlap after the tree density slider is applied, on the treetops or roofs when their height is set.");
    const photoSp = row("Photo spacing", "Distance between photos along a line.");
    const lineSp = row("Line spacing", "Distance between flight lines.");
    const gsd = row("GSD", "Ground sample distance: the ground size of one pixel. Smaller is sharper.");
    const topGsd = row("GSD on top", "Detail on the treetops or roofs, which are closer to the camera.");
    const onGround = row("Overlap on the ground", "With a treetop or roof height set, photos overlap more on the ground below than on top.");
    const shutter = row("Shutter", "Slowest shutter that keeps the drone's own movement under one pixel of blur on the closest surface, at this grid's speed. Wind and shake add more; set the shutter in DJI Fly or the app's camera settings.");
    const area = row("Area");
    const photos = row("Photos");
    this.syncers.push(() => {
      const g = gridStats(L(), drone(), this.store.plan.items.findIndex((x) => x.id === it.id));
      used.textContent = `front ${Math.round(g.front)}% · side ${Math.round(g.side)}%`;
      photoSp.textContent = fmtLength(g.photoSpacingM);
      lineSp.textContent = fmtLength(g.lineSpacingM);
      gsd.textContent = fmtGsd(g.gsdCm);
      topGsd.textContent = g.canopyM > 0 ? fmtGsd(g.topGsdCm) : "same as above";
      onGround.textContent = g.canopyM > 0 ? `front ${Math.round(g.groundFront)}% · side ${Math.round(g.groundSide)}%` : "same as above";
      shutter.textContent = g.shutter ? `1/${g.shutter} s or faster` : "too fast to keep sharp: slow down or fly higher";
      shutter.classList.toggle("bad", !g.shutter);
      area.textContent = fmtArea(g.areaM2);
      photos.textContent = g.photos === null ? (g.error ?? "–") : g.photos.toLocaleString("en-US");
      photos.classList.toggle("bad", g.photos === null);
    });
    out.push(stats);
    out.push(h("p", { class: "note" }, "Drag the corners on the map to reshape. Drag a small dot between corners to add one; right-click a corner to delete it."));
    return out;
  }

  private orbitControls(it: OrbitItem): HTMLElement[] {
    const L = () => this.live(it);
    const out: HTMLElement[] = [];
    out.push(
      ...this.common(it, { gimbal: false }),
      this.slider({ label: "Radius", min: 2, max: 300, step: 1, key: `${it.id}:radius`, get: () => L().radiusM, set: (v) => { L().radiusM = v; }, unit: "len", hint: "Distance from the centre. You can also drag the handle on the circle." }),
      this.slider({ label: "Photo points", min: 3, max: 72, step: 1, key: `${it.id}:points`, get: () => L().points, set: (v) => { L().points = Math.round(v); }, note: (v) => `Every ${Math.round(360 / Math.max(1, v))}°` }),
      this.select<string>("Direction", [["cw", "Clockwise"], ["ccw", "Counter-clockwise"]], () => (L().clockwise ? "cw" : "ccw"), (v) => { L().clockwise = v === "cw"; }),
      this.slider({ label: "Start direction", min: 0, max: 359, step: 1, key: `${it.id}:start`, get: () => L().startAngleDeg, set: (v) => { L().startAngleDeg = v; }, suffix: "°", note: () => "from north", hint: "Where on the circle the first photo is taken." }),
      this.slider({ label: "Height of the thing circled", min: 0, max: 100, step: 1, key: `${it.id}:target`, get: () => L().targetHeightM, set: (v) => { L().targetHeightM = v; }, unit: "len", hint: "The camera aims at this height above the ground in the middle (for the auto-aim)." }),
      this.check("Aim the camera at the centre automatically", () => L().autoGimbal, (v) => { L().autoGimbal = v; }),
    );
    const g = this.slider({
      label: "Camera tilt", min: -90, max: 0, step: 1, key: `${it.id}:gimbal`, get: () => (L().autoGimbal ? orbitGimbalDeg(L().aglM, L().targetHeightM, L().radiusM) : L().gimbalPitchDeg),
      set: (v) => { L().gimbalPitchDeg = v; }, suffix: "°",
      note: () => (L().poiId ? "Aimed at the point of interest from each spot" : L().autoGimbal ? "Aimed at the centre automatically" : ""), disabled: () => L().autoGimbal || !!L().poiId,
      hint: "0° level, -90° straight down. Turn off auto-aim to set it yourself.",
    });
    out.push(g, ...orbitExtras(this.kit(), it));
    return out;
  }

  private patrolControls(it: PatrolItem): HTMLElement[] {
    const L = () => this.live(it);
    const out: HTMLElement[] = [...this.common(it)];
    out.push(
      this.select<string>("Route", [["loop", "Loop: around the outline, back to the start"], ["open", "Out and back: to the end of the path and back"]],
        () => (L().closed ? "loop" : "open"), (v) => { L().closed = v === "loop"; },
        "A loop flies around the outline and back to point 1 each lap. Out and back flies to the last point and back again."),
      this.slider({ label: "Laps", min: 1, max: PATROL_MAX_LAPS, step: 1, key: `${it.id}:laps`, get: () => L().laps, set: (v) => { L().laps = Math.round(v); }, note: (v) => `${Math.round(v)} lap${Math.round(v) === 1 ? "" : "s"}` }),
      this.slider({
        label: "Photo every", min: 0, max: 200, step: 1, key: `${it.id}:photoEvery`, get: () => L().photoEveryM, set: (v) => { L().photoEveryM = Math.round(v); },
        unit: "len", note: (v) => (v <= 0 ? "Off: no photos" : "And at every corner"),
        hint: "0 takes no photos. Otherwise a photo spot about this far apart along the path, and one at every corner.",
      }),
      this.check("Record video for the whole patrol", () => L().video, (v) => { L().video = v; }, "Starts recording at the first spot and stops at the last one."),
    );
    const stats = h("dl", { class: "stats" });
    const row = (k: string, hint?: string) => {
      const dd = h("dd");
      stats.append(h("dt", {}, k, hint ? tip(hint) : null), dd);
      return dd;
    };
    const pts = row("Points");
    const lap = row("One lap", "Distance around the loop (or to the end and back), not counting the flight from takeoff.");
    const total = row("All laps", "Lap length times the number of laps, not counting the flight from takeoff.");
    const photos = row("Photos");
    this.syncers.push(() => {
      const x = L();
      const lapM = patrolLapM(x);
      pts.textContent = String(x.path.length);
      lap.textContent = fmtLength(lapM);
      total.textContent = fmtLength(lapM * Math.max(1, Math.round(x.laps)));
      let n = 0;
      try {
        const idx = this.store.plan.items.findIndex((y) => y.id === x.id);
        n = generateItem(x, this.store.plan.drone, idx).reduce((c, w) => c + w.actions.filter((a) => a.type === "photo").length, 0);
        photos.textContent = n === 0 ? (x.video ? "none (video)" : "none") : n.toLocaleString("en-US");
        photos.classList.remove("bad");
      } catch (e) {
        photos.textContent = (e as Error).message;
        photos.classList.add("bad");
      }
    });
    out.push(
      stats,
      h("div", { class: "row gap" },
        btn("Reverse direction", () => this.change(() => { L().path.reverse(); }, `${it.id}:rev:${Math.random()}`), "small", "Fly the same path the other way round (the last point becomes point 1)."),
      ),
      ...(it.closed ? [] : [toCorridorButton(this.kit(), it)].filter((x): x is HTMLElement => !!x)),
      h("p", { class: "note" }, "Drag the numbered points on the map to move them. Drag a small dot between points to add one; right-click a point to delete it. Point 1 is where each lap starts."),
    );
    return out;
  }

  private facadeControls(it: FacadeItem): HTMLElement[] {
    const L = () => this.live(it);
    const round = it.shape === "circle" && !!it.center;
    return [
      ...facadeShapeControls(this.kit(), it),
      ...this.common(it, { agl: false, gimbal: false }),
      this.slider({ label: round ? "Distance from the surface" : "Distance from the wall", min: 2, max: 100, step: 1, key: `${it.id}:dist`, get: () => L().distanceM, set: (v) => { L().distanceM = v; }, unit: "len" }),
      this.slider({ label: "Lowest height", min: 2, max: 120, step: 1, key: `${it.id}:min`, get: () => L().minAglM, set: (v) => { L().minAglM = v; }, unit: "len", hint: "Height of the bottom row of photos, above the ground." }),
      this.slider({ label: "Highest height", min: 2, max: 120, step: 1, key: `${it.id}:max`, get: () => L().maxAglM, set: (v) => { L().maxAglM = v; }, unit: "len", hint: "Height of the top row of photos, above the ground." }),
      this.slider({ label: "Overlap along the wall", min: 30, max: 95, step: 1, key: `${it.id}:front`, get: () => L().frontOverlapPct, set: (v) => { L().frontOverlapPct = v; }, suffix: "%" }),
      this.slider({ label: "Overlap between rows", min: 30, max: 95, step: 1, key: `${it.id}:side`, get: () => L().sideOverlapPct, set: (v) => { L().sideOverlapPct = v; }, suffix: "%" }),
      round ? null : h("div", { class: "row gap" },
        btn("Fly the other side of the wall", () => this.change(() => { const x = L(); [x.start, x.end] = [x.end, x.start]; }, `${it.id}:swap:${Math.random()}`), "small"),
      ),
      h("p", { class: "note" }, round
        ? "The camera looks level at the tower from every side, row by row from the bottom. The dashed circle shows where the drone flies. Drag ◎ to move the tower and the round handle to change its size."
        : "The camera looks level at the wall. The dashed line and ✈ show where the drone flies. Drag A and B to move the wall's ends."),
    ].filter((x): x is HTMLElement => !!x);
  }

  // ---------------------------------------------------------------- above-obstacles heights

  /**
   * "Height measured from: Ground / Above obstacles (lidar)" and, above obstacles, its clearance, buffer, tree growth,
   * what to do where lidar is missing, and the camera check button. Logic lives in core/surface.ts and surfaceReport.ts.
   */
  private surfaceFields(): HTMLElement[] {
    const s = this.store;
    const st = () => s.plan.settings;
    const on = () => st().heightMode === "obstacles";
    const v = () => surfaceSettings(st());
    const from = this.select<"ground" | "obstacles">("Height measured from", [["ground", "Ground"], ["obstacles", "Above obstacles (lidar)"]],
      () => (on() ? "obstacles" : "ground"),
      (x) => { st().heightMode = x; if (x === "obstacles") st().terrainFollow = true; },
      "Above obstacles: each spot flies the clearance above the highest treetop, roof or tower within the buffer, from USGS 3DEP lidar (height above ground, 2 m detail). Needs ground heights and lidar for the whole route to save.",
      "sel-height-from");
    const only = (el: HTMLElement) => {
      el.classList.add("surface-only");
      this.syncers.push(() => { el.hidden = !on(); });
      return el;
    };
    // Tree growth: a small number per year, so its own box with a finer step than the other lengths.
    const toUnit = (m: number) => (getUnits() === "imperial" ? m * 3.28084 : m);
    const growthNum = h("input", { type: "number", step: 0.1, min: 0, id: "inp-surface-growth", "aria-label": "Tree growth allowance per year" });
    const growthUnit = h("span", { class: "unit" });
    growthNum.addEventListener("change", () => {
      const raw = Number(growthNum.value);
      if (!Number.isFinite(raw)) return;
      const m = Math.min(3, Math.max(0, fromEntry("len", raw)));
      this.change(() => { st().surfaceGrowthMPerYear = m; }, "set:surf-growth");
    });
    this.syncers.push(() => {
      if (document.activeElement !== growthNum) growthNum.value = String(Math.round(toUnit(v().growthMPerYear) * 10) / 10);
      growthUnit.textContent = `${entryUnit("len")} per year`;
    });
    const growth = h("div", { class: "field half" },
      h("label", {}, "Tree growth allowance", tip("Added to trees and other things over 2 m (7 ft) tall for every year since the lidar was flown, because trees keep growing. 0.5 m (1.6 ft) per year by default.")),
      h("div", { class: "box" }, growthNum, growthUnit));

    let lastAssume = st().surfaceAssumeUnknownM ?? DEFAULT_ASSUME_M;
    const missing = this.select<"block" | "assume">("Where lidar is missing", [["block", "Don't save"], ["assume", "Assume obstacles this tall"]],
      () => (v().assumeUnknownM == null ? "block" : "assume"),
      (x) => { st().surfaceAssumeUnknownM = x === "assume" ? lastAssume : null; },
      "Don't save (default): the planner refuses to save while any part of the route has no lidar, because unknown is never treated as clear. Assume: places without lidar count as having obstacles this tall above the ground (shown as assumed everywhere).",
      "sel-surface-missing");
    const assume = this.optionalNumber("Assumed obstacle height", "off", () => v().assumeUnknownM, (x) => { st().surfaceAssumeUnknownM = x; if (x != null) lastAssume = x; }, 0, 100,
      "Height above the ground assumed where no lidar exists. Pick it above the tallest trees around.", "len");
    assume.id = "surface-assume";
    this.syncers.push(() => { assume.hidden = !on() || v().assumeUnknownM == null; });

    const note = h("p", { class: "field-note surface-note" });
    this.syncers.push(() => {
      note.textContent = "Shape heights aren't used in this mode: every spot flies the clearance above the highest surface within the buffer. " + SURFACE_LIMITS_TEXT;
    });
    const check = btn("Plan a camera check flight", () => this.onCameraCheck(), "small",
      "Saves a separate mission: a circle of straight-down photos high above your plan. Its photos can later raise the obstacle heights where they see something taller than the lidar (never lower them).");
    check.id = "btn-camera-check";
    const photos = btn("Add camera check photos", () => this.onCameraPhotos(), "small",
      "Pick the photos from a camera check flight. Wherever neighbouring photos show something taller than the lidar, its height is raised. Nothing is ever lowered.");
    photos.id = "btn-camera-photos";
    return [
      from,
      only(this.slider({ label: "Clearance", min: 3, max: 60, step: 1, unit: "len", key: "set:surf-clear", get: () => v().clearanceM, set: (x) => { st().surfaceClearanceM = x; }, hint: "How far above the highest treetop, roof or tower within the buffer each spot flies. 10 m (33 ft) by default." })),
      only(this.slider({ label: "Buffer either side", min: 0, max: 50, step: 1, unit: "len", key: "set:surf-buf", get: () => v().bufferM, set: (x) => { st().surfaceBufferM = x; }, hint: "Surfaces this far either side of the flight line and around each spot count. 10 m (33 ft) by default." })),
      only(growth),
      only(missing),
      assume,
      only(note),
      only(h("div", { class: "row gap" }, check, photos)),
    ];
  }
}
