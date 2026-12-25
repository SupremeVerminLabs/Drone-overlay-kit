// The plan being edited, what is selected, the drawing tool in use, undo/redo and change events.
// The pure helpers at the top (undo stack and plan edits) have no DOM, so they are unit tested in Node.
import type { LatLon, Plan, PlanItem } from "../core/types";
import { APP_SPEED_CAP_MPS } from "../core/types";
import { defaultPlan, normalizePlan } from "../core/missionFile";
import { bearingDeg, distanceM } from "../core/geo";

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

/** Keeps every speed in the plan at or under the drone app's cap. */
export function capSpeeds(plan: Plan): void {
  const cap = (v: number) => Math.min(APP_SPEED_CAP_MPS, Math.max(0.5, Number.isFinite(v) ? v : APP_SPEED_CAP_MPS));
  plan.settings.speedMps = cap(plan.settings.speedMps);
  for (const it of plan.items) it.speedMps = cap(it.speedMps);
}

/** After a drone change: grids keep only photo sizes that drone has. */
export function fitPhotoSizes(plan: Plan, allowed: number[]): void {
  for (const it of plan.items) if (it.type === "grid" && !allowed.includes(it.photoWidthPx)) it.photoWidthPx = allowed[0];
}

/** Plan from saved JSON, with damaged shapes dropped, or null when it doesn't look like a plan. */
export function planFromJson(text: string | null): Plan | null {
  if (!text) return null;
  try {
    return normalizePlan(JSON.parse(text))?.plan ?? null;
  } catch {
    return null;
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
  | { kind: "takeoff" };

export interface Selection { itemId: string | null; point: number | null }

/** What changed. "plan" carries where it came from, so the side panel doesn't rebuild under the user's cursor. */
export type ChangeKind = "plan" | "selection" | "tool" | "view" | "saved";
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
    this.dirty = true;
    this.fixSelection();
    this.emit("plan", source);
  }

  /** Puts a whole new plan in place (New, Open). Clears undo. */
  replace(plan: Plan, fileName: string | null, dirty: boolean): void {
    this.plan = plan;
    capSpeeds(this.plan);
    this.fileName = fileName;
    this.dirty = dirty;
    this.savedSnapshot = dirty ? "" : JSON.stringify(planFromJson(JSON.stringify(this.plan)));
    this.undoStack.clear();
    this.lastKey = null;
    this.hidden.clear();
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
    if (this.selection.itemId === itemId && this.selection.point === point) return;
    this.selection = { itemId, point };
    this.emit("selection", "other");
  }

  setTool(tool: Tool): void {
    this.tool = tool;
    this.emit("tool", "other");
  }

  markSaved(fileName: string | null): void {
    this.dirty = false;
    this.savedSnapshot = JSON.stringify(planFromJson(JSON.stringify(this.plan)));
    if (fileName) this.fileName = fileName;
    this.emit("saved", "other");
  }

  private fixSelection(): void {
    const it = this.selectedItem;
    if (!it) { this.selection = { itemId: null, point: null }; return; }
    if (this.selection.point !== null && (it.type !== "waypoints" || this.selection.point >= it.points.length)) {
      this.selection = { itemId: it.id, point: null };
    }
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
