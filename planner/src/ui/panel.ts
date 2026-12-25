// The side panel: plan name and drone, mission settings, the list of shapes, and the selected shape's settings.
// Controls read their value through a getter, so a change made elsewhere (map drag, undo) just refreshes them.
import type { Action, FacadeItem, GridItem, OrbitItem, PathPoint, PatrolItem, Plan, PlanItem, WaypointsItem } from "../core/types";
import { APP_SPEED_CAP_MPS } from "../core/types";
import { cameraSpec } from "../core/camera";
import { generateItem, orbitGimbalDeg, PATROL_MAX_LAPS, patrolLapM } from "../core/generate";
import { fitPhotoSizes, longestSideAngle, moveItem, removeItem, type Store } from "./state";
import { gridStats } from "./compute";
import { fmtArea, fmtGsd, fmtHeight, fmtLength, fmtSpeed, treeDensityLabel } from "./units";
import { btn, h, tip } from "./dom";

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
    return JSON.stringify([s.selection, items, s.plan.drone]);
  }

  /** Puts current values into every control (except the one being typed in). */
  refresh(): void {
    for (const f of this.syncers) f();
  }

  private change(fn: (p: Plan) => void, key: string): void {
    this.store.change(fn, "panel", key);
    this.refresh();
  }

  private render(): void {
    const scroller = this.root.parentElement ?? this.root;
    const scroll = scroller.scrollTop;
    this.syncers = [];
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
    const s = this.store;
    const st = () => s.plan.settings;
    const applyAll = btn("Use this speed for every shape", () => this.change((p) => { for (const it of p.items) it.speedMps = p.settings.speedMps; }, "speed-all"), "small");
    return h("details", { class: "card", open: true },
      h("summary", {}, "Mission settings"),
      this.slider({ label: "Speed", min: 0.5, max: APP_SPEED_CAP_MPS, step: 0.1, key: "set:speed", get: () => st().speedMps, set: (v) => { st().speedMps = v; }, show: fmtSpeed, hint: "Default speed for new shapes and for the smooth-flight estimate." }),
      h("p", { class: "note" }, "The drone app flies automated legs at up to 3 m/s (6.7 mph)."),
      applyAll,
      this.check("Terrain follow", () => st().terrainFollow, (v) => { st().terrainFollow = v; }, "Keeps each spot the set height above the ground under it, using elevation data, instead of above the takeoff point."),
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
    const idx = this.store.selection.point;
    const pt = idx !== null ? it.points[idx] : undefined;
    if (idx === null || !pt) {
      out.push(h("p", { class: "note" }, "Click a numbered point on the map to set its own height, direction, camera tilt and actions. Right-click a point to delete it."));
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
    out.push(box);
    return out;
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
