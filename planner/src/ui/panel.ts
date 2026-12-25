// The side panel: plan name and drone, mission settings, the list of shapes, and the selected shape's settings.
// Controls read their value through a getter, so a change made elsewhere (map drag, undo) just refreshes them.
import type { Action, ElevationFn, FacadeItem, GridItem, OrbitItem, PathPoint, PatrolItem, Plan, PlanItem, WaypointsItem } from "../core/types";
import { APP_MAX_ALT_M, APP_SPEED_CAP_MPS } from "../core/types";
import { DEFAULT_SAFE_START_M, MIN_SAFE_START_M } from "../core/safeStart";

/** The last safe start height, so turning it off and on again keeps the pilot's choice. */
let lastSafeStart: number | null = null;
import { cameraSpec } from "../core/camera";
import { generateItem, orbitGimbalDeg, PATROL_MAX_LAPS, patrolLapM } from "../core/generate";
import { fitPhotoSizes, longestSideAngle, moveItem, removeItem, type Store } from "./state";
import { gridStats } from "./compute";
import { fmtArea, fmtGsd, fmtHeight, fmtLength, fmtSpeed, treeDensityLabel } from "./units";
import { btn, h, tip } from "./dom";
import {
  applyBatch, BATCH_LIMITS, deleteSelected, diffPoints, duplicateSelected, effective, insertMidpoints, isEmptyEdit, moveSelected,
  offsetSelected, reverseSelected, type BatchEdit,
} from "../core/batch";
import { aimPoints, type PointAim } from "../core/targeting";

/** Batch edit fields as typed (blank = leave unchanged). */
interface BatchDraft { setAgl: string; offsetAgl: string; headingMode: "" | "set" | "follow"; heading: string; gimbal: string; speed: string; photo: "" | "add" | "remove"; hover: string }
const EMPTY_DRAFT: BatchDraft = { setAgl: "", offsetAgl: "", headingMode: "", heading: "", gimbal: "", speed: "", photo: "", hover: "" };
/** Longest preview table; the rest is counted. */
const PREVIEW_ROWS = 40;

const TREE_TIP = "Thicker trees: photos and lines move closer together, so the 3D model gets more views of each tree and more ground through the gaps.";
const TYPE_LABEL: Record<PlanItem["type"], string> = { waypoints: "Path", grid: "Area map", orbit: "Orbit", patrol: "Patrol", facade: "Facade" };
const TYPE_ICON: Record<PlanItem["type"], string> = { waypoints: "•—•", grid: "▦", orbit: "◎", patrol: "↻", facade: "▮" };

interface SliderOpts {
  label: string;
  min: number;
  max: number;
  step: number;
  get: () => number;
  set: (v: number) => void;
  /** Text shown beside the value, e.g. "60 m (197 ft)". */
  show?: (v: number) => string;
  hint?: string;
  key: string;
  disabled?: () => boolean;
}

export class Panel {
  private syncers: (() => void)[] = [];
  private signature = "";
  /** Asks main to start a drawing tool (e.g. "Add points" on a path). */
  onAddPoints: (itemId: string) => void = () => {};
  /** Ground height lookup (set by main), for terrain-correct camera aiming. */
  elevation: () => ElevationFn | null = () => null;
  /** Drafts of the multi-point tools, kept across panel rebuilds. */
  private draft: BatchDraft = { ...EMPTY_DRAFT };
  private offsetDraft = { n: "", e: "" };
  /** Which tool's preview the map shows. */
  private active: "batch" | "offset" | "aim" | null = null;
  /** Filled in by the multi-point tools when the panel is built; updatePreview writes into them. */
  private pv: { batch?: HTMLElement; batchApply?: HTMLButtonElement; offset?: HTMLElement; offsetApply?: HTMLButtonElement; aim?: HTMLElement; aimApply?: HTMLButtonElement } = {};

  constructor(private readonly root: HTMLElement, private readonly store: Store) {}

  /** Rebuilds when the plan's structure changed, else just refreshes the values. */
  update(force = false): void {
    const sig = this.structure();
    if (force || sig !== this.signature) { this.signature = sig; this.render(); }
    else this.refresh();
  }

  private structure(): string {
    const s = this.store;
    const items = s.plan.items.map((it) => `${it.id}|${it.name}|${it.type}|${s.hidden.has(it.id)}|${it.type === "waypoints" ? it.points.length : ""}|${it.type === "orbit" ? it.autoGimbal : ""}`);
    return JSON.stringify([s.selection, s.pointIds, !!s.target, items, s.plan.drone]);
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
    const scroller = this.root.parentElement ?? this.root;
    const scroll = scroller.scrollTop;
    this.syncers = [];
    this.pv = {};
    this.root.replaceChildren(this.planSection(), this.settingsSection(), this.itemsSection(), this.selectedSection());
    scroller.scrollTop = scroll;
    this.refresh();
  }

  // ---------------------------------------------------------------- controls

  private slider(o: SliderOpts): HTMLElement {
    const range = h("input", { type: "range", min: o.min, max: o.max, step: o.step });
    const num = h("input", { type: "number", min: o.min, max: o.max, step: o.step, class: "num" });
    const out = h("span", { class: "val" });
    const apply = (raw: number) => {
      if (!Number.isFinite(raw)) return;
      const v = Math.min(o.max, Math.max(o.min, raw));
      this.change(() => o.set(v), o.key);
    };
    range.addEventListener("input", () => apply(Number(range.value)));
    num.addEventListener("change", () => apply(Number(num.value)));
    num.addEventListener("keydown", (e) => { if (e.key === "Enter") apply(Number(num.value)); });
    this.syncers.push(() => {
      const v = o.get();
      if (document.activeElement !== range) range.value = String(v);
      if (document.activeElement !== num) num.value = String(Math.round(v * 100) / 100);
      out.textContent = o.show ? o.show(v) : "";
      const dis = o.disabled?.() ?? false;
      range.disabled = dis;
      num.disabled = dis;
    });
    return h("div", { class: "field slider" },
      h("label", {}, o.label, o.hint ? tip(o.hint) : null, out),
      h("div", { class: "row" }, range, num),
    );
  }

  private check(label: string, get: () => boolean, set: (v: boolean) => void, hint?: string): HTMLElement {
    const box = h("input", { type: "checkbox" });
    box.addEventListener("change", () => this.change(() => set(box.checked), `chk:${label}:${Math.random()}`));
    this.syncers.push(() => { box.checked = get(); });
    return h("label", { class: "field check" }, box, " ", label, hint ? tip(hint) : null);
  }

  private select<T extends string>(label: string, options: [T, string][], get: () => T, set: (v: T) => void, hint?: string): HTMLElement {
    const sel = h("select");
    for (const [v, t] of options) sel.append(h("option", { value: v }, t));
    sel.addEventListener("change", () => this.change(() => set(sel.value as T), `sel:${label}:${Math.random()}`));
    this.syncers.push(() => { sel.value = get(); });
    return h("div", { class: "field" }, h("label", {}, label, hint ? tip(hint) : null), sel);
  }

  /** Number box that can be left blank (blank = use the default shown in grey). */
  private optionalNumber(label: string, placeholder: string, get: () => number | null | undefined, set: (v: number | null) => void, min: number, max: number, hint?: string, show?: (v: number) => string): HTMLElement {
    const num = h("input", { type: "number", min, max, step: 1, placeholder, class: "num wide" });
    const out = h("span", { class: "val" });
    const apply = () => {
      const t = num.value.trim();
      if (t === "") { this.change(() => set(null), `opt:${label}`); return; }
      const v = Number(t);
      if (Number.isFinite(v)) this.change(() => set(Math.min(max, Math.max(min, v))), `opt:${label}`);
    };
    num.addEventListener("change", apply);
    this.syncers.push(() => {
      const v = get();
      if (document.activeElement !== num) num.value = v == null ? "" : String(v);
      out.textContent = v != null && show ? show(v) : "";
    });
    return h("div", { class: "field" }, h("label", {}, label, hint ? tip(hint) : null, out), num);
  }

  private text(label: string, get: () => string, set: (v: string) => void): HTMLElement {
    const input = h("input", { type: "text", class: "wide" });
    input.addEventListener("input", () => this.change(() => set(input.value), `text:${label}`));
    input.addEventListener("change", () => this.update(true));
    this.syncers.push(() => { if (document.activeElement !== input) input.value = get(); });
    return h("div", { class: "field" }, h("label", {}, label), input);
  }

  // ---------------------------------------------------------------- sections

  private planSection(): HTMLElement {
    const s = this.store;
    return h("section", { class: "card" },
      h("h3", {}, "Mission"),
      this.text("Name", () => s.plan.name, (v) => { s.plan.name = v; }),
      this.select<Plan["drone"]>("Drone", [["MAVIC_AIR_2", "DJI Mavic Air 2"], ["MINI_2", "DJI Mini 2"]], () => s.plan.drone, (v) => {
        s.plan.drone = v;
        fitPhotoSizes(s.plan, cameraSpec(v).photoWidthOptions);
      }, "Overlap and photo spacing are worked out for this drone's camera."),
    );
  }

  private settingsSection(): HTMLElement {
    if (this.store.plan.settings.safeStartM != null) lastSafeStart = this.store.plan.settings.safeStartM;
    const s = this.store;
    const st = () => s.plan.settings;
    const applyAll = btn("Use this speed for every shape", () => this.change((p) => { for (const it of p.items) it.speedMps = p.settings.speedMps; }, "speed-all"), "small");
    return h("details", { class: "card", open: true },
      h("summary", {}, "Mission settings"),
      this.slider({ label: "Speed", min: 0.5, max: APP_SPEED_CAP_MPS, step: 0.1, key: "set:speed", get: () => st().speedMps, set: (v) => { st().speedMps = v; }, show: fmtSpeed, hint: "Default speed for new shapes and for the smooth-flight estimate." }),
      h("p", { class: "note" }, "The drone app flies automated legs at up to 3 m/s (6.7 mph)."),
      applyAll,
      this.check("Terrain follow", () => st().terrainFollow, (v) => { st().terrainFollow = v; }, "Keeps each spot the set height above the ground under it, using elevation data, instead of above the takeoff point."),
      this.check("Climb straight up first (safe start)", () => st().safeStartM != null, (v) => { st().safeStartM = v ? (lastSafeStart ?? DEFAULT_SAFE_START_M) : null; },
        "Before the first leg the drone climbs straight up over the takeoff to the safe start height (or the first spot's height if that's higher), then moves toward the first spot. Keeps it clear of trees around a small clearing."),
      this.slider({ label: "Safe start height", min: MIN_SAFE_START_M, max: APP_MAX_ALT_M, step: 1, key: "set:safestart", get: () => st().safeStartM ?? lastSafeStart ?? DEFAULT_SAFE_START_M, set: (v) => { st().safeStartM = v; lastSafeStart = v; }, show: fmtHeight, hint: "Height above the takeoff point to climb to before moving. Pick it above the tallest trees or buildings around the takeoff. Moving this turns the safe start on." }),
      this.select<"hover" | "returnHome">("When finished", [["hover", "Hover in place"], ["returnHome", "Return home"]], () => st().finishAction, (v) => { st().finishAction = v; }, "What the plan asks the drone to do after the last spot. The drone app may always choose to hover."),
      this.slider({ label: "Longest straight leg", min: 20, max: 95, step: 1, key: "set:maxleg", get: () => st().maxLegM, set: (v) => { st().maxLegM = v; }, show: fmtLength, hint: "Longer legs get plain in-between spots. The drone app refuses legs over 100 m." }),
      this.slider({ label: "Obstacle distance", min: 5, max: 200, step: 1, key: "set:obsbuf", get: () => st().obstacleBufferM ?? 30, set: (v) => { st().obstacleBufferM = v; }, show: fmtLength, hint: "Power lines, towers and buildings closer to the route than this count as in the way." }),
      this.slider({ label: "Clearance above obstacles", min: 3, max: 60, step: 1, key: "set:obsclr", get: () => st().obstacleClearanceM ?? 15, set: (v) => { st().obstacleClearanceM = v; }, show: fmtLength, hint: "How far above an obstacle's top the drone must be when it's close." }),
      ...((st().ignoredObstacles?.length ?? 0) > 0
        ? [btn(`Clear ${st().ignoredObstacles!.length} obstacle override${st().ignoredObstacles!.length === 1 ? "" : "s"}`, () => this.change((p) => { p.settings.ignoredObstacles = []; }, "obs-clear"), "small")]
        : []),
    );
  }

  private itemsSection(): HTMLElement {
    const s = this.store;
    const list = h("ul", { class: "items" });
    if (s.plan.items.length === 0) list.append(h("li", { class: "empty" }, "No shapes yet. Click New to pick a mission type, or use Add in the toolbar: Waypoints, Area map, Orbit, Patrol or Facade."));
    s.plan.items.forEach((it, i) => {
      const sel = s.selection.itemId === it.id;
      const hidden = s.hidden.has(it.id);
      const name = h("span", { class: "item-name", title: "Click to select, double-click to rename" }, it.name);
      name.addEventListener("click", () => s.select(it.id));
      name.addEventListener("dblclick", () => this.rename(it));
      const row = h("li", { class: `item${sel ? " sel" : ""}${hidden ? " hidden" : ""}`, "data-id": it.id },
        h("span", { class: "item-icon", title: TYPE_LABEL[it.type] }, TYPE_ICON[it.type]),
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
    return h("section", { class: "card" }, h("h3", {}, "Shapes ", h("small", {}, "(flown top to bottom)")), list);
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
    if (!it) return h("section", { class: "card muted" }, h("h3", {}, "Selected shape"), h("p", {}, "Click a shape on the map or in the list to change its settings."));
    const body = h("section", { class: "card" }, h("h3", {}, `${TYPE_LABEL[it.type]}: ${it.name}`));
    switch (it.type) {
      case "waypoints": body.append(...this.waypointsControls(it)); break;
      case "grid": body.append(...this.gridControls(it)); break;
      case "orbit": body.append(...this.orbitControls(it)); break;
      case "patrol": body.append(...this.patrolControls(it)); break;
      case "facade": body.append(...this.facadeControls(it)); break;
    }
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
      out.push(this.slider({ label: "Height above ground", min: 5, max: 120, step: 1, key: `${it.id}:agl`, get: () => L().aglM, set: (v) => { L().aglM = v; }, show: fmtHeight, hint: "How high above the ground under each spot. 120 m (400 ft) is the US legal limit." }));
    }
    out.push(this.slider({ label: "Speed", min: 0.5, max: APP_SPEED_CAP_MPS, step: 0.1, key: `${it.id}:speed`, get: () => L().speedMps, set: (v) => { L().speedMps = v; }, show: fmtSpeed }));
    if (opts.gimbal !== false) {
      out.push(this.slider({
        label: "Camera tilt", min: -90, max: 0, step: 1, key: `${it.id}:gimbal`, get: () => L().gimbalPitchDeg, set: (v) => { L().gimbalPitchDeg = v; },
        show: (v) => `${Math.round(v)}°${v <= -89.5 ? " (straight down)" : v >= -0.5 ? " (level)" : ""}`,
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
      btn("Add points on the map", () => this.onAddPoints(it.id), "primary small"),
      h("span", { class: "note" }, `${it.points.length} point${it.points.length === 1 ? "" : "s"}`),
    ));
    out.push(this.pointsList(it));
    const nSel = this.store.pointIds.length;
    if (nSel >= 2) out.push(this.batchCard(it));
    if (nSel >= 1) out.push(this.orderCard(it));
    out.push(this.aimCard(it));
    const idx = this.store.selection.point;
    const pt = idx !== null ? it.points[idx] : undefined;
    if (nSel > 1) return out;
    if (idx === null || !pt) {
      out.push(h("p", { class: "note" }, "Click a numbered point (on the map or in the list) to set its own height, direction, camera tilt and actions. Right-click a point on the map to delete it."));
      return out;
    }
    const P = (): PathPoint | undefined => L().points[idx];
    const box = h("div", { class: "subcard" }, h("h4", {}, `Point ${idx + 1}`));
    box.append(
      this.optionalNumber("Height above ground (m)", `${Math.round(it.aglM)} (shape's)`, () => P()?.aglM, (v) => { const p = P(); if (!p) return; if (v === null) delete p.aglM; else p.aglM = v; }, 1, 120, "Blank uses the shape's height.", fmtHeight),
      this.optionalNumber("Facing (degrees from north)", "follow the path", () => P()?.headingDeg ?? null, (v) => { const p = P(); if (!p) return; if (v === null) delete p.headingDeg; else p.headingDeg = ((v % 360) + 360) % 360; }, 0, 360, "Which way the drone points: 0 north, 90 east. Blank faces the direction of travel."),
      this.optionalNumber("Camera tilt (degrees)", `${Math.round(it.gimbalPitchDeg)} (shape's)`, () => P()?.gimbalPitchDeg, (v) => { const p = P(); if (!p) return; if (v === null) delete p.gimbalPitchDeg; else p.gimbalPitchDeg = v; }, -90, 0, "0 level, -90 straight down. Blank uses the shape's tilt."),
    );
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
      this.slider({ label: "Hover", min: 0, max: 60, step: 1, key: `${it.id}:${idx}:hover`, get: hoverS, set: (v) => setActions(has("photo"), v, has("videoStart"), has("videoStop")), show: (v) => (v > 0 ? `${v} s` : "none") }),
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
          h("td", { class: own(p.aglM) }, `${Math.round(e.aglM)} m`),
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
    edit.setAglM = num(d.setAgl, "Height");
    edit.offsetAglM = num(d.offsetAgl, "Raise / lower");
    if (edit.offsetAglM === 0) edit.offsetAglM = undefined;
    if (d.headingMode === "follow") edit.heading = "follow";
    else if (d.headingMode === "set") { const v = num(d.heading, "Facing"); if (v === undefined && !errors.length) errors.push("type a facing in degrees"); else edit.heading = v; }
    edit.gimbalPitchDeg = num(d.gimbal, "Camera tilt");
    edit.speedMps = num(d.speed, "Speed");
    if (d.photo) edit.photo = d.photo;
    edit.hoverS = num(d.hover, "Hover");
    return { edit, error: errors.length ? `Can't preview: ${errors.join("; ")}.` : null };
  }

  private batchCard(it: WaypointsItem): HTMLElement {
    const d = this.draft;
    const field = (key: keyof BatchDraft, label: string, placeholder: string, hint: string, opts: { min?: number; max?: number; step?: number } = {}) => {
      const input = h("input", { type: "number", class: "num wide", id: `batch-${key}`, placeholder, min: opts.min, max: opts.max, step: opts.step ?? 1, value: String(d[key]) });
      input.addEventListener("input", () => { (d as unknown as Record<string, string>)[key] = input.value; this.active = "batch"; this.updatePreview(); });
      return h("div", { class: "field" }, h("label", {}, label, tip(hint)), input);
    };
    const choice = <K extends "headingMode" | "photo">(key: K, label: string, options: [BatchDraft[K], string][]) => {
      const sel = h("select", { id: `batch-${key}` });
      for (const [v, t] of options) sel.append(h("option", { value: v }, t));
      sel.value = d[key];
      sel.addEventListener("change", () => { d[key] = sel.value as BatchDraft[K]; this.active = "batch"; this.updatePreview(); });
      return h("div", { class: "field" }, h("label", {}, label), sel);
    };
    const preview = h("div", { class: "preview", id: "batch-preview" });
    const apply = btn("Apply to selected points", () => this.applyBatchDraft(it), "primary small");
    apply.id = "batch-apply";
    const clear = btn("Clear fields", () => { this.draft = { ...EMPTY_DRAFT }; this.active = null; this.update(true); }, "small");
    this.pv.batch = preview;
    this.pv.batchApply = apply;
    return h("div", { class: "subcard batch" },
      h("h4", {}, `Change ${this.store.pointIds.length} selected points`),
      h("p", { class: "note" }, "Leave a field blank to keep each point's own value. Nothing changes until you press Apply; Ctrl+Z undoes it in one step."),
      h("div", { class: "grid2" },
        field("setAgl", "Height above ground (m)", "unchanged", `Sets every selected point to this height (${BATCH_LIMITS.aglM[0]}–${BATCH_LIMITS.aglM[1]} m).`, { min: BATCH_LIMITS.aglM[0], max: BATCH_LIMITS.aglM[1] }),
        field("offsetAgl", "Raise / lower (m)", "unchanged", "Adds this to each point's height: +10 raises by 10 m, -5 lowers by 5 m. Applied after Height when both are filled in."),
        choice("headingMode", "Facing", [["", "unchanged"], ["set", "set to…"], ["follow", "follow the path"]]),
        field("heading", "Facing (degrees from north)", d.headingMode === "set" ? "0–359" : "pick 'set to…'", "0 north, 90 east. Used when Facing is 'set to…'.", { min: 0, max: 359 }),
        field("gimbal", "Camera tilt (°)", "unchanged", "0 level, -90 straight down.", { min: -90, max: 0 }),
        field("speed", "Speed (m/s)", "unchanged", "Speed of the leg flown into each selected point (0.5–3 m/s, the drone app's cap).", { min: 0.5, max: 3, step: 0.1 }),
        choice("photo", "Photo", [["", "unchanged"], ["add", "take a photo"], ["remove", "no photo"]]),
        field("hover", "Hover (s)", "unchanged", "Seconds to hover on arrival; 0 removes the hover.", { min: 0, max: 60 }),
      ),
      preview,
      h("div", { class: "row gap" }, apply, clear),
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

    // Batch fields
    let batchIds: string[] = [];
    if (this.pv.batch) {
      const { edit, error } = this.parseDraft();
      let ok = false;
      if (error) setText(this.pv.batch, h("span", { class: "bad" }, error));
      else if (isEmptyEdit(edit)) setText(this.pv.batch, "Fill in a field to see what would change.");
      else {
        const r = applyBatch(x.points, ids, edit, x);
        const changes = diffPoints(x.points, r.points, x);
        batchIds = changes.map((c) => c.id);
        ok = changes.length > 0;
        const list = h("ul", { class: "changes" });
        for (const c of changes.slice(0, PREVIEW_ROWS)) {
          list.append(h("li", {}, h("b", {}, num(c.index)), " ", Object.entries(c.fields).map(([k, [a, b]]) => `${k} ${a} → ${b}`).join(" · ")));
        }
        setText(this.pv.batch,
          h("div", {}, h("b", { id: "batch-count" }, `${changes.length} of ${ids.length} selected points change`), changes.length < ids.length ? ` (${ids.length - changes.length} already match)` : ""),
          list,
          changes.length > PREVIEW_ROWS ? h("div", { class: "note" }, `…and ${changes.length - PREVIEW_ROWS} more`) : "",
          r.clamped.length ? h("div", { class: "warn" }, `${r.clamped.length} point${r.clamped.length === 1 ? "" : "s"} held inside the drone app's limits (height ${BATCH_LIMITS.aglM[0]}–${BATCH_LIMITS.aglM[1]} m, tilt -90–0°, speed 0.5–3 m/s, hover up to 60 s).`) : "",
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

    if (this.active === "batch" && batchIds.length) s.setPreview({ ids: batchIds });
    else if (this.active === "offset" && offIds.length) s.setPreview({ ids: offIds, ghosts });
    else if (this.active === "aim" && aimIds.length) s.setPreview({ ids: aimIds, aimLines });
    else s.setPreview(null);
  }

  private gridControls(it: GridItem): HTMLElement[] {
    const L = () => this.live(it);
    const drone = () => this.store.plan.drone;
    const pct = (v: number) => `${Math.round(v)}%`;
    const out: HTMLElement[] = [...this.common(it)];
    out.push(
      this.slider({ label: "Front overlap", min: 50, max: 95, step: 1, key: `${it.id}:front`, get: () => L().frontOverlapPct, set: (v) => { L().frontOverlapPct = v; }, show: pct, hint: "How much each photo overlaps the next one along a line. 70–80% suits most maps." }),
      this.slider({ label: "Side overlap", min: 40, max: 95, step: 1, key: `${it.id}:side`, get: () => L().sideOverlapPct, set: (v) => { L().sideOverlapPct = v; }, show: pct, hint: "How much neighbouring flight lines overlap. 60–70% suits most maps." }),
    );
    const angle = this.slider({ label: "Line direction", min: 0, max: 179, step: 1, key: `${it.id}:angle`, get: () => L().angleDeg, set: (v) => { L().angleDeg = v; }, show: (v) => `${Math.round(v)}° from north`, hint: "Which way the flight lines run." });
    angle.append(btn("Fit to longest side", () => this.change(() => { L().angleDeg = longestSideAngle(L().polygon); }, `${it.id}:fit:${Math.random()}`), "small", "Run the lines along the area's longest edge: fewer turns."));
    out.push(
      angle,
      this.slider({ label: "Margin", min: 0, max: 50, step: 1, key: `${it.id}:margin`, get: () => L().marginM, set: (v) => { L().marginM = v; }, show: fmtLength, hint: "Extra distance flown past the area's edge, so the edges are covered well." }),
      this.check("Crosshatch (second pass at 90°)", () => L().crosshatch, (v) => { L().crosshatch = v; }, "Flies the area twice, crossing at right angles. Better 3D models, twice the photos."),
    );
    const sizes = cameraSpec(drone()).photoWidthOptions;
    if (sizes.length > 1) {
      out.push(this.select<string>("Photo size", sizes.map((w) => [String(w), w === 8000 ? "48 MP (8000 px wide)" : "12 MP (4000 px wide)"] as [string, string]), () => String(L().photoWidthPx), (v) => { L().photoWidthPx = Number(v); }, "Bigger photos show more detail (smaller GSD) but files are 4× larger."));
    }

    // Tree density, with the live numbers under it.
    const tree = this.slider({ label: "Tree density", min: 0, max: 100, step: 1, key: `${it.id}:trees`, get: () => L().treeDensityPct ?? 0, set: (v) => { L().treeDensityPct = v; }, show: (v) => treeDensityLabel(v), hint: TREE_TIP });
    tree.classList.add("tree");
    tree.title = TREE_TIP;
    tree.append(h("div", { class: "ticks" }, ...["Open", "Light", "Medium", "Dense", "Very dense"].map((t) => h("span", {}, t))));
    out.push(tree);

    const stats = h("dl", { class: "stats" });
    const row = (k: string, hint?: string) => {
      const dd = h("dd");
      stats.append(h("dt", {}, k, hint ? tip(hint) : null), dd);
      return dd;
    };
    const used = row("Overlap used", "Front and side overlap after the tree density slider is applied.");
    const photoSp = row("Photo spacing", "Distance between photos along a line.");
    const lineSp = row("Line spacing", "Distance between flight lines.");
    const gsd = row("GSD", "Ground sample distance: the ground size of one pixel. Smaller is sharper.");
    const area = row("Area");
    const photos = row("Photos");
    this.syncers.push(() => {
      const g = gridStats(L(), drone(), this.store.plan.items.findIndex((x) => x.id === it.id));
      used.textContent = `front ${Math.round(g.front)}% · side ${Math.round(g.side)}%`;
      photoSp.textContent = fmtLength(g.photoSpacingM);
      lineSp.textContent = fmtLength(g.lineSpacingM);
      gsd.textContent = fmtGsd(g.gsdCm);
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
      this.slider({ label: "Radius", min: 2, max: 300, step: 1, key: `${it.id}:radius`, get: () => L().radiusM, set: (v) => { L().radiusM = v; }, show: fmtLength, hint: "Distance from the centre. You can also drag the handle on the circle." }),
      this.slider({ label: "Photo points", min: 3, max: 72, step: 1, key: `${it.id}:points`, get: () => L().points, set: (v) => { L().points = Math.round(v); }, show: (v) => `${Math.round(v)} (every ${Math.round(360 / Math.max(1, v))}°)` }),
      this.select<string>("Direction", [["cw", "Clockwise"], ["ccw", "Counter-clockwise"]], () => (L().clockwise ? "cw" : "ccw"), (v) => { L().clockwise = v === "cw"; }),
      this.slider({ label: "Start direction", min: 0, max: 359, step: 1, key: `${it.id}:start`, get: () => L().startAngleDeg, set: (v) => { L().startAngleDeg = v; }, show: (v) => `${Math.round(v)}° from north`, hint: "Where on the circle the first photo is taken." }),
      this.slider({ label: "Height of the thing circled", min: 0, max: 100, step: 1, key: `${it.id}:target`, get: () => L().targetHeightM, set: (v) => { L().targetHeightM = v; }, show: fmtHeight, hint: "The camera aims at this height above the ground in the middle (for the auto-aim)." }),
      this.check("Aim the camera at the centre automatically", () => L().autoGimbal, (v) => { L().autoGimbal = v; }),
    );
    const g = this.slider({
      label: "Camera tilt", min: -90, max: 0, step: 1, key: `${it.id}:gimbal`, get: () => (L().autoGimbal ? orbitGimbalDeg(L().aglM, L().targetHeightM, L().radiusM) : L().gimbalPitchDeg),
      set: (v) => { L().gimbalPitchDeg = v; }, show: (v) => `${Math.round(v)}°${L().autoGimbal ? " (auto)" : ""}`, disabled: () => L().autoGimbal,
      hint: "0° level, -90° straight down. Turn off auto-aim to set it yourself.",
    });
    out.push(g);
    return out;
  }

  private patrolControls(it: PatrolItem): HTMLElement[] {
    const L = () => this.live(it);
    const out: HTMLElement[] = [...this.common(it)];
    out.push(
      this.select<string>("Route", [["loop", "Loop: around the outline, back to the start"], ["open", "Out and back: to the end of the path and back"]],
        () => (L().closed ? "loop" : "open"), (v) => { L().closed = v === "loop"; },
        "A loop flies around the outline and back to point 1 each lap. Out and back flies to the last point and back again."),
      this.slider({ label: "Laps", min: 1, max: PATROL_MAX_LAPS, step: 1, key: `${it.id}:laps`, get: () => L().laps, set: (v) => { L().laps = Math.round(v); }, show: (v) => `${Math.round(v)} lap${Math.round(v) === 1 ? "" : "s"}` }),
      this.slider({
        label: "Photo every", min: 0, max: 200, step: 1, key: `${it.id}:photoEvery`, get: () => L().photoEveryM, set: (v) => { L().photoEveryM = Math.round(v); },
        show: (v) => (v <= 0 ? "off" : `${fmtLength(v)} (and every corner)`),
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
      h("p", { class: "note" }, "Drag the numbered points on the map to move them. Drag a small dot between points to add one; right-click a point to delete it. Point 1 is where each lap starts."),
    );
    return out;
  }

  private facadeControls(it: FacadeItem): HTMLElement[] {
    const L = () => this.live(it);
    const pct = (v: number) => `${Math.round(v)}%`;
    return [
      ...this.common(it, { agl: false, gimbal: false }),
      this.slider({ label: "Distance from the wall", min: 2, max: 100, step: 1, key: `${it.id}:dist`, get: () => L().distanceM, set: (v) => { L().distanceM = v; }, show: fmtLength }),
      this.slider({ label: "Lowest height", min: 2, max: 120, step: 1, key: `${it.id}:min`, get: () => L().minAglM, set: (v) => { L().minAglM = v; }, show: fmtHeight, hint: "Height of the bottom row of photos, above the ground." }),
      this.slider({ label: "Highest height", min: 2, max: 120, step: 1, key: `${it.id}:max`, get: () => L().maxAglM, set: (v) => { L().maxAglM = v; }, show: fmtHeight, hint: "Height of the top row of photos, above the ground." }),
      this.slider({ label: "Overlap along the wall", min: 30, max: 95, step: 1, key: `${it.id}:front`, get: () => L().frontOverlapPct, set: (v) => { L().frontOverlapPct = v; }, show: pct }),
      this.slider({ label: "Overlap between rows", min: 30, max: 95, step: 1, key: `${it.id}:side`, get: () => L().sideOverlapPct, set: (v) => { L().sideOverlapPct = v; }, show: pct }),
      h("div", { class: "row gap" },
        btn("Fly the other side of the wall", () => this.change(() => { const x = L(); [x.start, x.end] = [x.end, x.start]; }, `${it.id}:swap:${Math.random()}`), "small"),
      ),
      h("p", { class: "note" }, "The camera looks level at the wall. The dashed line and ✈ show where the drone flies. Drag A and B to move the wall's ends."),
    ];
  }
}
