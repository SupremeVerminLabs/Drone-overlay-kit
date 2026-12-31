// The plan being edited, what is selected, the drawing tool in use, undo/redo and change events.
// The pure helpers at the top (undo stack and plan edits) have no DOM, so they are unit tested in Node.
import type { LatLon, PathPoint, Plan, PlanItem } from "../core/types";
import { APP_SPEED_CAP_MPS } from "../core/types";
import { maxSpeedMps } from "../core/camera";
import { defaultPlan, normalizePlan } from "../core/missionFile";
import { bearingDeg, distanceM } from "../core/geo";
import { clickSelect, deleteSelected, ensurePointIds, type ClickMods } from "../core/batch";
import type { AimTarget } from "../core/targeting";

// ---------------------------------------------------------------------------------------------------------------
// Pure helpers
// ---------------------------------------------------------------------------------------------------------------

/** Undo/redo of whole-plan snapshots (JSON text), at most `limit` deep. */
export class UndoStack {
  private undos: string[] = [];
  private redos: string[] = [];
  constructor(readonly limit = 50) {}

  /** Remember the state before a change. Clears redo. */
  push(snapshot: string): void {
    if (this.undos[this.undos.length - 1] === snapshot) return;
    this.undos.push(snapshot);
    if (this.undos.length > this.limit) this.undos.shift();
    this.redos = [];
  }
  /** Returns the state to go back to, given the current one (kept for redo). null when there is nothing to undo. */
  undo(current: string): string | null {
    const prev = this.undos.pop();
    if (prev === undefined) return null;
    this.redos.push(current);
    return prev;
  }
  redo(current: string): string | null {
    const next = this.redos.pop();
    if (next === undefined) return null;
    this.undos.push(current);
    if (this.undos.length > this.limit) this.undos.shift();
    return next;
  }
  get canUndo() { return this.undos.length > 0; }
  get canRedo() { return this.redos.length > 0; }
  get depth() { return this.undos.length; }
  clear(): void { this.undos = []; this.redos = []; }
}

/** Moves the item with this id one place up (-1) or down (+1). Returns true when it moved. */
export function moveItem(plan: Plan, id: string, dir: -1 | 1): boolean {
  const i = plan.items.findIndex((it) => it.id === id);
  const j = i + dir;
  if (i < 0 || j < 0 || j >= plan.items.length) return false;
  [plan.items[i], plan.items[j]] = [plan.items[j], plan.items[i]];
  return true;
}

export function removeItem(plan: Plan, id: string): boolean {
  const i = plan.items.findIndex((it) => it.id === id);
  if (i < 0) return false;
  plan.items.splice(i, 1);
  return true;
}

/** Inserts a corner after corner `afterIndex` of an area outline. */
export function insertCorner(polygon: LatLon[], afterIndex: number, at: LatLon): void {
  polygon.splice(afterIndex + 1, 0, { lat: at.lat, lon: at.lon });
}

/** Removes a corner, keeping at least 3. Returns true when removed. */
export function removeCorner(polygon: LatLon[], index: number): boolean {
  if (polygon.length <= 3 || index < 0 || index >= polygon.length) return false;
  polygon.splice(index, 1);
  return true;
}

/** Midpoint of each edge of a closed outline (edge i runs from corner i to corner i+1). */
export function edgeMidpoints(polygon: LatLon[]): LatLon[] {
  return polygon.map((p, i) => {
    const q = polygon[(i + 1) % polygon.length];
    return { lat: (p.lat + q.lat) / 2, lon: (p.lon + q.lon) / 2 };
  });
}

/** Midpoint of each stretch of a patrol path; a closed loop also gets its closing stretch (last point to first). */
export function pathMidpoints(path: LatLon[], closed: boolean): LatLon[] {
  const out = edgeMidpoints(path);
  return closed ? out : out.slice(0, -1);
}

/** Fewest points a patrol keeps: a loop needs 3 corners, an open path 2 points. */
export const minPatrolPoints = (closed: boolean) => (closed ? 3 : 2);

/** Removes a patrol point, keeping at least `min`. Returns true when removed. */
export function removePathPoint(path: LatLon[], index: number, min: number): boolean {
  if (path.length <= min || index < 0 || index >= path.length) return false;
  path.splice(index, 1);
  return true;
}

/** Line direction (0..180) along the outline's longest edge: the fewest turns for most shapes. */
export function longestSideAngle(polygon: LatLon[]): number {
  let best = 0, bestLen = -1;
  for (let i = 0; i < polygon.length; i++) {
    const a = polygon[i], b = polygon[(i + 1) % polygon.length];
    const d = distanceM(a, b);
    if (d > bestLen) { bestLen = d; best = bearingDeg(a, b); }
  }
  return Math.round(best % 180);
}

/** Keeps every speed in the plan at or under the chosen drone's top speed. */
export function capSpeeds(plan: Plan): void {
  const top = maxSpeedMps(plan.drone);
  const cap = (v: number) => Math.min(top, Math.max(0.5, Number.isFinite(v) ? v : top));
  plan.settings.speedMps = cap(plan.settings.speedMps);
  for (const it of plan.items) {
    it.speedMps = cap(it.speedMps);
    if (it.type === "waypoints") for (const p of it.points) if (p.speedMps !== undefined) p.speedMps = cap(p.speedMps);
  }
}

/** After a drone change: grids keep only photo sizes that drone has. */
export function fitPhotoSizes(plan: Plan, allowed: number[]): void {
  for (const it of plan.items) if (it.type === "grid" && !allowed.includes(it.photoWidthPx)) it.photoWidthPx = allowed[0];
}

/**
 * Plan from saved JSON, with damaged shapes dropped, or null when it doesn't look like a plan. Path points keep their
 * ids (and their own speeds) from the JSON, then any point still without an id gets one.
 */
export function planFromJson(text: string | null): Plan | null {
  if (!text) return null;
  try {
    const raw = JSON.parse(text);
    const plan = normalizePlan(raw)?.plan ?? null;
    if (plan) { keepPointExtras(plan, raw); ensurePointIds(plan); }
    return plan;
  } catch {
    return null;
  }
}

/**
 * Copies point ids and per-point speeds from raw saved JSON onto a parsed plan (matched by shape id and position:
 * parsing keeps a path's points in order or drops the whole shape). Harmless once the file reader keeps them itself.
 */
export function keepPointExtras(plan: Plan, raw: unknown): void {
  const items = (raw && typeof raw === "object" && Array.isArray((raw as { items?: unknown }).items)) ? (raw as { items: unknown[] }).items : [];
  for (const it of plan.items) {
    if (it.type !== "waypoints") continue;
    const r = items.find((x) => !!x && typeof x === "object" && (x as { id?: unknown }).id === it.id) as { points?: unknown } | undefined;
    const pts = r && Array.isArray(r.points) ? (r.points as Partial<PathPoint>[]) : null;
    if (!pts || pts.length !== it.points.length) continue;
    it.points.forEach((p, i) => {
      const q = pts[i];
      if (!q || typeof q !== "object") return;
      if (p.id === undefined && typeof q.id === "string" && q.id) p.id = q.id.slice(0, 64);
      if (p.speedMps === undefined && typeof q.speedMps === "number" && Number.isFinite(q.speedMps)) p.speedMps = Math.min(APP_SPEED_CAP_MPS, Math.max(0.5, q.speedMps));
    });
  }
}

// ---------------------------------------------------------------------------------------------------------------
// Store
// ---------------------------------------------------------------------------------------------------------------

export type Tool =
  | { kind: "none" }
  | { kind: "waypoints"; itemId: string | null }
  | { kind: "area"; corners: LatLon[] }
  | { kind: "orbit" }
  | { kind: "patrol"; points: LatLon[] }
  | { kind: "facade"; start: LatLon | null }
  | { kind: "takeoff" }
  /** Draw a corridor's centre line (2+ points). */
  | { kind: "corridor"; points: LatLon[] }
  /** Click the panorama spot. */
  | { kind: "panorama" }
  /** Click inspection points (added to itemId once the first click made the shape). */
  | { kind: "inspection"; itemId: string | null }
  /** Click the middle of a tower or tank (a round facade). */
  | { kind: "tower" }
  /** Click a point of interest. */
  | { kind: "poi" }
  /** Pick a camera target (point of interest) on the map, for the selected path. */
  | { kind: "target" }
  /** The pilot's own planning zone (core/zones.ts): an outline clicked corner by corner, or a circle (centre, then edge). */
  | { kind: "zone"; zoneKind: "noFly" | "keepIn"; shape: "polygon" | "circle"; corners: LatLon[] };

export interface Selection { itemId: string | null; point: number | null }

/**
 * What changed. "plan" carries where it came from, so the side panel doesn't rebuild under the user's cursor.
 * "preview" is only the map highlight of what a batch edit, offset or aim would change (nothing in the plan changed).
 */
export type ChangeKind = "plan" | "selection" | "tool" | "view" | "saved" | "preview";

/** What the map shows for an edit that is being previewed (before Apply). */
export interface EditPreview {
  /** Points the edit would change, by id. */
  ids: string[];
  /** Where moved points would end up. */
  ghosts?: LatLon[];
  /** Aim lines from points to a target; clamped = the target is above the drone (tilt held level). */
  aimLines?: { from: LatLon; to: LatLon; clamped: boolean }[];
  /** A batch edit's proposed path (nothing applied), for the dashed line on the height profile. */
  proposal?: { itemId: string; points: PathPoint[] };
}
export type ChangeSource = "panel" | "map" | "drag" | "undo" | "file" | "other";
export type Listener = (kind: ChangeKind, source: ChangeSource) => void;

const AUTOSAVE_KEY = "dsplanner.autosave.v1";
/** Changes with the same key less than this far apart are one undo step (slider drags, marker drags). */
const COALESCE_MS = 1200;

export class Store {
  plan: Plan = defaultPlan();
  selection: Selection = { itemId: null, point: null };
  tool: Tool = { kind: "none" };
  dirty = false;
  /** The plan as last saved or opened, to tell whether an undo got back to it. */
  private savedSnapshot = "";
  fileName: string | null = null;
  /** Items hidden on the map (still flown). Not saved in the file. */
  hidden = new Set<string>();
  /** Selected points of the selected path, by id, in flying order. selection.point is the last one clicked. */
  pointIds: string[] = [];
  /** Where a Shift+click range starts. */
  private anchor: string | null = null;
  /** The point the single-point editor shows (the last one clicked). */
  private primaryId: string | null = null;
  /** Camera target picked on the map (not saved). */
  target: AimTarget | null = null;
  /** The edit being previewed, for the map highlight. */
  preview: EditPreview | null = null;
  private previewSig = "";
  readonly undoStack = new UndoStack(50);
  private listeners: Listener[] = [];
  private lastKey: string | null = null;
  private lastTime = 0;

  on(l: Listener): void { this.listeners.push(l); }
  emit(kind: ChangeKind, source: ChangeSource = "other"): void { for (const l of this.listeners) l(kind, source); }

  item(id: string | null): PlanItem | undefined {
    return id ? this.plan.items.find((it) => it.id === id) : undefined;
  }
  get selectedItem(): PlanItem | undefined { return this.item(this.selection.itemId); }

  /**
   * Changes the plan. Saves an undo step first, unless this change continues the last one (same coalesceKey,
   * within a moment), so dragging a slider or a marker is one undo step.
   */
  change(mutate: (plan: Plan) => void, source: ChangeSource = "other", coalesceKey?: string): void {
    const now = Date.now();
    const continues = coalesceKey !== undefined && coalesceKey === this.lastKey && now - this.lastTime < COALESCE_MS;
    if (!continues) this.undoStack.push(JSON.stringify(this.plan));
    this.lastKey = coalesceKey ?? null;
    this.lastTime = now;
    mutate(this.plan);
    capSpeeds(this.plan);
    ensurePointIds(this.plan);
    this.dirty = true;
    this.fixSelection();
    this.emit("plan", source);
  }

  /** Puts a whole new plan in place (New, Open). Clears undo. */
  replace(plan: Plan, fileName: string | null, dirty: boolean): void {
    this.plan = plan;
    capSpeeds(this.plan);
    ensurePointIds(this.plan);
    this.fileName = fileName;
    this.dirty = dirty;
    this.savedSnapshot = dirty ? "" : JSON.stringify(planFromJson(JSON.stringify(this.plan)));
    this.undoStack.clear();
    this.lastKey = null;
    this.hidden.clear();
    this.pointIds = [];
    this.anchor = null;
    this.primaryId = null;
    this.target = null;
    this.setPreview(null);
    this.selection = { itemId: plan.items[0]?.id ?? null, point: null };
    this.tool = { kind: "none" };
    this.emit("plan", "file");
    this.emit("selection", "file");
    this.emit("tool", "file");
  }

  undo(): void { this.restore(this.undoStack.undo(JSON.stringify(this.plan))); }
  redo(): void { this.restore(this.undoStack.redo(JSON.stringify(this.plan))); }
  private restore(snapshot: string | null): void {
    const p = planFromJson(snapshot);
    if (!p) return;
    this.plan = p;
    this.lastKey = null;
    this.dirty = JSON.stringify(p) !== this.savedSnapshot;
    this.fixSelection();
    this.emit("plan", "undo");
    this.emit("selection", "undo");
  }

  select(itemId: string | null, point: number | null = null): void {
    const it = this.item(itemId);
    const id = point !== null && it?.type === "waypoints" ? it.points[point]?.id : undefined;
    const ids = id ? [id] : [];
    if (this.selection.itemId === itemId && this.selection.point === point && sameIds(ids, this.pointIds)) return;
    if (itemId !== this.selection.itemId) this.target = null;
    this.selection = { itemId, point };
    this.pointIds = ids;
    this.anchor = id ?? null;
    this.primaryId = id ?? null;
    this.emit("selection", "other");
  }

  /** The selected path, when the selection is a waypoint path. */
  get selectedPath(): Extract<PlanItem, { type: "waypoints" }> | undefined {
    const it = this.selectedItem;
    return it?.type === "waypoints" ? it : undefined;
  }

  /** A click on a path point: plain selects it, Ctrl adds or removes it, Shift selects a range (flying order). */
  clickPoint(itemId: string, pointId: string, mods: ClickMods = {}): void {
    const it = this.item(itemId);
    if (it?.type !== "waypoints") return;
    const order = it.points.map((p) => p.id ?? "");
    const cur = this.selection.itemId === itemId ? { ids: this.pointIds, anchor: this.anchor } : { ids: [], anchor: null };
    const next = clickSelect(cur, order, pointId, mods);
    this.setPoints(itemId, next.ids, pointId, next.anchor);
  }

  /** Selects these points of a path (by id). primary is the one the single-point editor shows. */
  setPoints(itemId: string, ids: string[], primary: string | null = ids[ids.length - 1] ?? null, anchor: string | null = primary): void {
    const it = this.item(itemId);
    if (it?.type !== "waypoints") return;
    const want = new Set(ids);
    const inOrder = it.points.map((p) => p.id as string).filter((id) => want.has(id));
    let idx = primary && want.has(primary) ? it.points.findIndex((p) => p.id === primary) : -1;
    if (idx < 0 && inOrder.length) idx = it.points.findIndex((p) => p.id === inOrder[inOrder.length - 1]);
    if (itemId !== this.selection.itemId) this.target = null;
    this.selection = { itemId, point: idx >= 0 ? idx : null };
    this.pointIds = inOrder;
    this.anchor = anchor;
    this.primaryId = idx >= 0 ? (it.points[idx].id ?? null) : null;
    this.emit("selection", "other");
  }

  /** Every point of the selected path (Ctrl+A). */
  selectAllPoints(): boolean {
    const it = this.selectedPath;
    if (!it || it.points.length === 0) return false;
    this.setPoints(it.id, it.points.map((p) => p.id as string), this.pointIds[0] ?? it.points[0].id ?? null, this.anchor ?? it.points[0].id ?? null);
    return true;
  }

  /** Clears the point selection, keeping the path selected (Esc). True when something was cleared. */
  clearPoints(): boolean {
    if (this.pointIds.length === 0 && this.selection.point === null) return false;
    this.selection = { itemId: this.selection.itemId, point: null };
    this.pointIds = [];
    this.anchor = null;
    this.primaryId = null;
    this.emit("selection", "other");
    return true;
  }

  /** Deletes the selected points of the selected path as one undo step. */
  deleteSelectedPoints(): void {
    const it = this.selectedPath;
    if (!it || this.pointIds.length === 0) return;
    const ids = this.pointIds;
    this.change((p) => { const x = p.items.find((y) => y.id === it.id); if (x?.type === "waypoints") x.points = deleteSelected(x.points, ids); }, "panel");
  }

  /** Shows (or with null, clears) the map highlight of an edit being previewed. Changes nothing in the plan. */
  setPreview(p: EditPreview | null): void {
    const sig = p ? JSON.stringify(p) : "";
    if (sig === this.previewSig) return;
    this.previewSig = sig;
    this.preview = p;
    this.emit("preview", "panel");
  }

  setTool(tool: Tool): void {
    this.tool = tool;
    this.emit("tool", "other");
  }

  /** The plan as the saved file holds it, for markSaved. Take it when the file is built, not when it's written. */
  snapshot(): string {
    return JSON.stringify(planFromJson(JSON.stringify(this.plan)));
  }

  /** `snapshot`: the plan the saved file was built from (default: the plan now). Later edits stay unsaved. */
  markSaved(fileName: string | null, snapshot?: string): void {
    this.savedSnapshot = snapshot ?? this.snapshot();
    this.dirty = this.snapshot() !== this.savedSnapshot;
    if (fileName) this.fileName = fileName;
    this.emit("saved", "other");
  }

  private fixSelection(): void {
    const it = this.selectedItem;
    if (!it || it.type !== "waypoints") {
      this.selection = { itemId: it?.id ?? null, point: null };
      this.pointIds = []; this.anchor = null; this.primaryId = null; this.target = null;
      return;
    }
    // Points are kept by id, so a reorder or undo keeps the same points selected wherever they moved to.
    const have = new Set(it.points.map((p) => p.id));
    const before = new Set(this.pointIds);
    this.pointIds = it.points.map((p) => p.id as string).filter((id) => before.has(id));
    if (this.anchor && !have.has(this.anchor)) this.anchor = null;
    if (this.primaryId && !this.pointIds.includes(this.primaryId)) this.primaryId = null;
    if (!this.primaryId && this.pointIds.length) this.primaryId = this.pointIds[this.pointIds.length - 1];
    const idx = this.primaryId ? it.points.findIndex((p) => p.id === this.primaryId) : -1;
    this.selection = { itemId: it.id, point: idx >= 0 ? idx : null };
  }

  // ----- autosave -----

  autosave(): void {
    try {
      localStorage.setItem(AUTOSAVE_KEY, JSON.stringify({ plan: this.plan, dirty: this.dirty, fileName: this.fileName }));
    } catch { /* storage full or unavailable: nothing to do */ }
  }

  /** Brings back the plan from the last session. True when there was one. */
  restoreAutosave(): boolean {
    try {
      const raw = localStorage.getItem(AUTOSAVE_KEY);
      if (!raw) return false;
      const o = JSON.parse(raw) as { plan?: unknown; dirty?: boolean; fileName?: string | null };
      const plan = planFromJson(JSON.stringify(o.plan ?? null));
      if (!plan) { localStorage.removeItem(AUTOSAVE_KEY); return false; }
      this.replace(plan, o.fileName ?? null, !!o.dirty);
      return true;
    } catch {
      try { localStorage.removeItem(AUTOSAVE_KEY); } catch { /* storage unavailable */ }
      return false;
    }
  }
}

function sameIds(a: string[], b: string[]): boolean {
  return a.length === b.length && a.every((x, i) => x === b[i]);
}
