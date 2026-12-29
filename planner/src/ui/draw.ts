// Drawing and editing on the map: the active tool (add path points, draw an area or a patrol, place an orbit or facade,
// set takeoff), and the draggable handles for every shape. Handles are kept and moved rather than rebuilt, so a drag
// never loses the marker under the mouse.
import maplibregl, { type MapMouseEvent } from "maplibre-gl";
import type { LatLon, Plan, PlanItem, PlanZone } from "../core/types";
import { newItem } from "../core/missionFile";
import { newInspectionPoint } from "../core/shapeFile";
import { newPoi, removePoi } from "../core/shapes";
import { bearingDeg, centroid, destination, distanceM } from "../core/geo";
import { edgeMidpoints, insertCorner, minPatrolPoints, pathMidpoints, removeCorner, removePathPoint, type Store, type Tool } from "./state";
import type { MapView } from "./map";
import { typingInField } from "./dom";
import { circleZone, polygonZone, zoneRing } from "../core/zones";

interface Handle {
  key: string;
  at: LatLon;
  cls: string;
  label?: string;
  title?: string;
  draggable: boolean;
  onDragStart?: () => void;
  onDrag: (p: LatLon) => void;
  onClick?: (ev: MouseEvent) => void;
  onRightClick?: () => void;
}

interface Live { marker: maplibregl.Marker; el: HTMLElement; h: Handle }

const toLL = (l: maplibregl.LngLat): LatLon => ({ lat: l.lat, lon: l.lng });

/** Starting settings a mission mode puts on the shape its tool makes (and on the plan, e.g. terrain follow). */
export type Preset = (it: PlanItem, plan: Plan) => void;

export class Draw {
  private live = new Map<string, Live>();
  private dragging = false;
  private hintEl: HTMLElement;
  private cursor: LatLon | null = null;
  /** Settings for the next shape made, from the mission mode the user picked. Used once. */
  private preset: Preset | null = null;
  /** The mode's tool, waiting for the takeoff point to be set first. */
  private pending: { tool: Tool; label: string } | null = null;
  /** Shift+drag box selection in progress (screen pixels in the map's container). */
  private box: { x0: number; y0: number; el: HTMLElement } | null = null;
  /** Group drag: where each selected point started, by id, and where the dragged one started. */
  private group: { start: Map<string, LatLon>; from: LatLon } | null = null;

  constructor(private readonly view: MapView, private readonly store: Store, hintEl: HTMLElement) {
    this.hintEl = hintEl;
    window.addEventListener("resize", () => this.placeHint());
    const map = view.map;
    map.on("click", (e) => this.onMapClick(e));
    map.on("dblclick", (e) => this.onDoubleClick(e));
    map.on("mousemove", (e) => this.onMove(e));
    map.on("mousedown", (e) => this.onBoxStart(e));
    window.addEventListener("mousemove", (e) => this.onBoxMove(e));
    window.addEventListener("mouseup", (e) => this.onBoxEnd(e));
    window.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && this.store.tool.kind !== "none") { e.preventDefault(); this.cancel(); return; }
      if (this.store.tool.kind !== "none" || typingInField()) return;
      if (e.key === "Escape") { if (this.store.clearPoints()) e.preventDefault(); return; }
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "a" && this.store.selectedPath) {
        e.preventDefault();
        this.store.selectAllPoints();
      }
    });
    store.on((kind) => { if (kind === "preview") { this.sync(); this.renderEdit(); } });
  }

  // ------------------------------------------------------------------ box selection (Shift+drag)

  private onBoxStart(e: MapMouseEvent): void {
    const ev = e.originalEvent;
    if (!ev.shiftKey || ev.button !== 0 || this.store.tool.kind !== "none" || this.isMarkerEvent(e)) return;
    if (!this.store.plan.items.some((it) => it.type === "waypoints" && !this.store.hidden.has(it.id))) return;
    ev.preventDefault();
    this.view.map.dragPan.disable();
    const el = document.createElement("div");
    el.className = "select-box";
    el.style.left = `${e.point.x}px`;
    el.style.top = `${e.point.y}px`;
    this.view.map.getCanvasContainer().append(el);
    this.box = { x0: e.point.x, y0: e.point.y, el };
  }

  private boxPoint(ev: MouseEvent): { x: number; y: number } {
    const r = this.view.map.getCanvasContainer().getBoundingClientRect();
    return { x: ev.clientX - r.left, y: ev.clientY - r.top };
  }

  private onBoxMove(ev: MouseEvent): void {
    if (!this.box) return;
    const p = this.boxPoint(ev);
    const b = this.box;
    b.el.style.left = `${Math.min(b.x0, p.x)}px`;
    b.el.style.top = `${Math.min(b.y0, p.y)}px`;
    b.el.style.width = `${Math.abs(p.x - b.x0)}px`;
    b.el.style.height = `${Math.abs(p.y - b.y0)}px`;
  }

  private onBoxEnd(ev: MouseEvent): void {
    if (!this.box) return;
    const b = this.box;
    this.box = null;
    b.el.remove();
    this.view.map.dragPan.enable();
    const p = this.boxPoint(ev);
    const [x1, x2] = [Math.min(b.x0, p.x), Math.max(b.x0, p.x)];
    const [y1, y2] = [Math.min(b.y0, p.y), Math.max(b.y0, p.y)];
    if (x2 - x1 < 3 && y2 - y1 < 3) return;
    const inside = (q: LatLon) => {
      const s = this.view.map.project([q.lon, q.lat]);
      return s.x >= x1 && s.x <= x2 && s.y >= y1 && s.y <= y2;
    };
    // The selected path first; otherwise the path with the most points in the box.
    const paths = this.store.plan.items.filter((it) => it.type === "waypoints" && !this.store.hidden.has(it.id));
    const sel = this.store.selectedPath;
    let best: { id: string; ids: string[] } | null = null;
    for (const it of paths) {
      if (it.type !== "waypoints") continue;
      const ids = it.points.filter(inside).map((q) => q.id as string);
      if (sel && it.id === sel.id && ids.length) { best = { id: it.id, ids }; break; }
      if (ids.length && (!best || ids.length > best.ids.length)) best = { id: it.id, ids };
    }
    if (!best) return;
    const add = (ev.ctrlKey || ev.metaKey) && sel?.id === best.id ? this.store.pointIds : [];
    this.store.setPoints(best.id, [...add, ...best.ids]);
  }

  /** Draws the edit preview overlay (aim lines, ghost positions) and the camera target. */
  renderEdit(): void {
    const pv = this.store.preview;
    this.view.renderEdit(pv?.aimLines ?? [], pv?.ghosts ?? [], this.store.target?.at ?? null);
  }

  // ------------------------------------------------------------------ tools

  start(tool: Tool): void {
    this.preset = null;
    this.pending = null;
    this.store.setTool(tool);
  }

  /**
   * Starts a mission mode's tool with its starting settings. With no takeoff point yet, asks for that first and then
   * carries on with the tool. label says what the tool will ask for next, for the hint.
   */
  startMode(tool: Tool, preset: Preset | null, label: string): void {
    this.preset = preset;
    if (!this.store.plan.takeoff) {
      this.pending = { tool, label };
      this.store.setTool({ kind: "takeoff" });
    } else {
      this.pending = null;
      this.store.setTool(tool);
    }
  }

  /** Esc / Cancel: throw away what is being drawn. Points already added to a path stay (Ctrl+Z removes them). */
  cancel(): void {
    this.preset = null;
    this.pending = null;
    this.selectWholePath();
    this.store.setTool({ kind: "none" });
  }

  /** Drawing leaves the last new spot selected; once it ends, select the whole path so Aim and batch edits cover it. */
  private selectWholePath(): void {
    const t = this.store.tool;
    if (t.kind === "waypoints" && t.itemId) this.store.select(t.itemId);
  }

  /** Finish: closes an area or a patrol loop being drawn, or stops adding path points. */
  finish(): void {
    const t = this.store.tool;
    if (t.kind === "area") {
      if (t.corners.length < 3) { this.flashHint("An area needs at least 3 corners."); return; }
      const corners = t.corners.map((p) => ({ lat: p.lat, lon: p.lon }));
      this.addItem("grid", centroid(corners), (it) => { if (it.type === "grid") it.polygon = corners; });
    } else if (t.kind === "patrol") {
      this.finishPatrol(true);
      return;
    } else if (t.kind === "corridor") {
      if (t.points.length < 2) { this.flashHint("A corridor needs a line of at least 2 points."); return; }
      const path = t.points.map((p) => ({ lat: p.lat, lon: p.lon }));
      this.addItem("corridor", centroid(path), (it) => { if (it.type === "corridor") it.path = path; });
    } else if (t.kind === "zone") {
      if (t.shape === "circle") return; // a circle finishes on its second click
      if (t.corners.length < 3) { this.flashHint("A zone outline needs at least 3 corners."); return; }
      this.addZone(t.zoneKind, (name) => polygonZone(name, t.zoneKind, t.corners));
    }
    this.selectWholePath();
    this.store.setTool({ kind: "none" });
  }

  /** Called with the new zone's id after a zone is drawn (main shows it in the Mission tab). */
  onZoneAdded: (id: string) => void = () => {};

  private addZone(kind: "noFly" | "keepIn", make: (name: string) => PlanZone): void {
    const n = (this.store.plan.zones ?? []).filter((z) => z.kind === kind).length + 1;
    const z = make(`${kind === "noFly" ? "No-fly zone" : "Keep-in zone"} ${n}`);
    this.store.change((p) => { p.zones = [...(p.zones ?? []), z]; }, "map");
    this.onZoneAdded(z.id);
  }

  /** Ends a patrol being drawn: closed = a loop back to the first point, else an out-and-back path. */
  finishPatrol(closed: boolean): void {
    const t = this.store.tool;
    if (t.kind !== "patrol") return;
    const need = minPatrolPoints(closed);
    if (t.points.length < need) {
      this.flashHint(closed ? "A loop needs at least 3 corners. Click to add more, or use Done (open path)." : "A path needs at least 2 points.");
      return;
    }
    const path = t.points.map((p) => ({ lat: p.lat, lon: p.lon }));
    this.addItem("patrol", centroid(path), (it) => { if (it.type === "patrol") { it.path = path; it.closed = closed; } });
    this.store.setTool({ kind: "none" });
  }

  private addItem(type: PlanItem["type"], at: LatLon, init?: (it: PlanItem) => void): PlanItem {
    const it = newItem(type, at, this.store.plan.drone);
    it.speedMps = this.store.plan.settings.speedMps;
    init?.(it);
    const preset = this.preset;
    this.preset = null;
    this.store.change((p) => { p.items.push(it); preset?.(it, p); }, "map");
    this.store.select(it.id);
    return it;
  }

  /** Called by main whenever the tool changes. */
  toolChanged(): void {
    const t = this.store.tool;
    const map = this.view.map;
    if (t.kind === "none") { this.pending = null; this.preset = null; }
    map.getCanvas().style.cursor = t.kind === "none" ? "" : "crosshair";
    if (t.kind === "none") map.doubleClickZoom.enable(); else map.doubleClickZoom.disable();
    this.renderPreview();
    this.renderHint();
    this.sync();
  }

  private flashHint(text: string): void {
    const el = this.hintEl.querySelector(".hint-text");
    if (el) el.textContent = text;
  }

  private renderHint(): void {
    const t = this.store.tool;
    const h = this.hintEl;
    h.replaceChildren();
    let text = "";
    let canFinish = false;
    switch (t.kind) {
      case "none": text = "Click a shape to select it. Drag the handles to change it. Right-click a point or corner to delete it."; break;
      case "waypoints": text = "Click the map to add path points. Esc or Done when finished."; canFinish = true; break;
      case "area": {
        const n = t.corners.length;
        text = n < 3 ? `Click to add the area's corners (${n} so far, need 3+).` : `${n} corners. Click to add more; double-click or Finish to close the area.`;
        canFinish = true;
        break;
      }
      case "orbit": text = "Click the thing to circle around (the orbit's centre)."; break;
      case "patrol": {
        const n = t.points.length;
        text = n < 2
          ? `Click the corners or points to patrol (${n} so far).`
          : `${n} points. Click to add more, then Finish (loop back to point 1) or Done (open path, out and back).`;
        break;
      }
      case "facade": text = t.start ? "Now click the other end of the wall. The drone flies on the left side (start → end); swap later if needed." : "Click one end of the wall (the facade start)."; break;
      case "target": text = "Click the thing the camera should look at (the target). Esc cancels."; break;
      case "corridor": {
        const n = t.points.length;
        text = n < 2 ? `Click along the road, stream or line to follow (${n} so far, need 2+).` : `${n} points. Click to add more; double-click or Finish to end the line.`;
        canFinish = true;
        break;
      }
      case "panorama": text = "Click where the drone should stop and take the panorama."; break;
      case "inspection": text = "Click each spot to take photos from. Set each spot's shots in the Shape tab. Esc or Done when finished."; canFinish = true; break;
      case "tower": text = "Click the middle of the tower, tank or headframe. Set its size in the Shape tab."; break;
      case "poi": text = "Click the point of interest (an adit, a building, a tree). Spots and shapes can then face it."; break;
      case "zone": {
        const what = t.zoneKind === "noFly" ? "no-fly zone" : "keep-in zone";
        if (t.shape === "circle") text = t.corners.length ? `Now click the edge of the ${what} (sets its size).` : `Click the centre of the ${what}.`;
        else {
          const n = t.corners.length;
          text = n < 3 ? `Click the corners of the ${what} (${n} so far, need 3+).` : `${n} corners. Click to add more; double-click or Finish to close the ${what}.`;
          canFinish = true;
        }
        break;
      }
      case "takeoff":
        text = this.pending
          ? `Step 1 of 2: click where you'll launch from (every height is measured from here). Next: ${this.pending.label}.`
          : "Click where you'll launch from. Every height is measured from here.";
        break;
    }
    const span = document.createElement("span");
    span.className = "hint-text";
    span.textContent = text;
    h.append(span);
    if (canFinish) h.append(button(t.kind === "area" || t.kind === "corridor" || t.kind === "zone" ? "Finish" : "Done", () => this.finish(), "primary"));
    if (t.kind === "patrol") {
      const loop = button("Finish (loop)", () => this.finishPatrol(true), "primary");
      loop.id = "hint-finish-loop";
      loop.title = "Fly around the outline and back to the first point (double-click works too)";
      const open = button("Done (open path)", () => this.finishPatrol(false));
      open.id = "hint-done-open";
      open.title = "Fly along the path to its end and back again";
      h.append(loop, open);
    }
    if (t.kind !== "none") h.append(button("Cancel (Esc)", () => this.cancel()));
    h.classList.toggle("active", t.kind !== "none");
    this.placeHint();
  }

  /** Keeps the hint (and its Finish and Cancel buttons) below the drawing bar, also when the bar wraps on a laptop screen. */
  private placeHint(): void {
    const bar = document.getElementById("drawbar");
    if (!bar || bar.offsetParent == null || bar.offsetParent !== this.hintEl.offsetParent) { this.hintEl.style.top = ""; return; }
    this.hintEl.style.top = `${Math.max(88, bar.offsetTop + bar.offsetHeight + 10)}px`;
  }

  private isMarkerEvent(e: MapMouseEvent): boolean {
    const target = e.originalEvent.target as HTMLElement | null;
    return !!target?.closest?.(".maplibregl-marker");
  }

  private onMapClick(e: MapMouseEvent): void {
    if (this.isMarkerEvent(e)) return;
    const p = toLL(e.lngLat);
    const t = this.store.tool;
    switch (t.kind) {
      case "none": this.pick(e); return;
      case "waypoints": {
        const existing = t.itemId ? this.store.item(t.itemId) : undefined;
        if (existing && existing.type === "waypoints") {
          this.store.change(() => existing.points.push({ lat: p.lat, lon: p.lon }), "map");
          this.store.select(existing.id, existing.points.length - 1);
        } else {
          const it = this.addItem("waypoints", p, (x) => { if (x.type === "waypoints") x.points = [{ lat: p.lat, lon: p.lon }]; });
          this.store.tool = { kind: "waypoints", itemId: it.id };
          this.store.select(it.id, 0);
        }
        this.renderHint();
        return;
      }
      case "area":
        t.corners.push(p);
        this.renderPreview();
        this.renderHint();
        return;
      case "patrol":
        t.points.push(p);
        this.renderPreview();
        this.renderHint();
        return;
      case "orbit":
        this.addItem("orbit", p);
        this.store.setTool({ kind: "none" });
        return;
      case "facade":
        if (!t.start) { this.store.setTool({ kind: "facade", start: p }); return; }
        if (distanceM(t.start, p) < 1) { this.flashHint("The wall needs two different ends."); return; }
        {
          const start = t.start;
          this.addItem("facade", start, (it) => { if (it.type === "facade") { it.start = start; it.end = p; } });
        }
        this.store.setTool({ kind: "none" });
        return;
      case "corridor":
        t.points.push(p);
        this.renderPreview();
        this.renderHint();
        return;
      case "panorama":
        this.addItem("panorama", p);
        this.store.setTool({ kind: "none" });
        return;
      case "inspection": {
        const existing = t.itemId ? this.store.item(t.itemId) : undefined;
        if (existing && existing.type === "inspection") {
          this.store.change(() => existing.points.push(newInspectionPoint(p, existing.aglM, existing.gimbalPitchDeg)), "map");
          this.store.select(existing.id, existing.points.length - 1);
        } else {
          const it = this.addItem("inspection", p);
          this.store.tool = { kind: "inspection", itemId: it.id };
          this.store.select(it.id, 0);
        }
        this.renderHint();
        return;
      }
      case "tower":
        this.addItem("facade", p, (it) => {
          if (it.type !== "facade") return;
          Object.assign(it, { shape: "circle", center: p, radiusM: 8, distanceM: 12, start: destination(p, 270, 8), end: destination(p, 90, 8) });
          it.name = it.name.replace(/^Facade/, "Tower");
        });
        this.store.setTool({ kind: "none" });
        return;
      case "poi":
        this.store.change((plan) => { plan.pois = [...(plan.pois ?? []), newPoi(p, plan.pois)]; }, "map");
        this.store.setTool({ kind: "none" });
        return;
      case "zone":
        if (t.shape === "circle" && t.corners.length) {
          const center = t.corners[0];
          const r = distanceM(center, p);
          if (r < 1) { this.flashHint("Click further from the centre to set the zone's size."); return; }
          this.addZone(t.zoneKind, (name) => circleZone(name, t.zoneKind, center, r));
          this.store.setTool({ kind: "none" });
          return;
        }
        t.corners.push(p);
        this.renderPreview();
        this.renderHint();
        return;
      case "target":
        this.store.target = { at: p, heightM: this.store.target?.heightM ?? 0 };
        this.store.setTool({ kind: "none" });
        this.store.emit("view", "map");
        this.renderEdit();
        return;
      case "takeoff": {
        this.store.change((plan) => { plan.takeoff = p; }, "map");
        const next = this.pending;
        this.pending = null;
        this.store.setTool(next ? next.tool : { kind: "none" });
        return;
      }
    }
  }

  /** No tool: a click on a shape selects it; a click on airspace shows what it is. */
  private pick(e: MapMouseEvent): void {
    const map = this.view.map;
    const box: [maplibregl.PointLike, maplibregl.PointLike] = [[e.point.x - 4, e.point.y - 4], [e.point.x + 4, e.point.y + 4]];
    let shapes: maplibregl.MapGeoJSONFeature[] = [];
    let air: maplibregl.MapGeoJSONFeature[] = [];
    let obs: maplibregl.MapGeoJSONFeature[] = [];
    try {
      shapes = map.queryRenderedFeatures(box, { layers: ["plan-wall", "plan-patrol", "plan-patrol-close", "plan-outline", "spots", "route-line", "plan-fill"] });
      air = map.queryRenderedFeatures(e.point, { layers: ["airspace-fill"] });
      obs = map.queryRenderedFeatures(box, { layers: ["obstacle-point", "obstacle-line", "obstacle-fill"] });
    } catch {
      return; // map style not ready yet
    }
    for (const f of shapes) {
      const props = f.properties ?? {};
      if (typeof props.itemId === "string") { this.store.select(props.itemId); return; }
      if (typeof props.item === "number") { const it = this.store.plan.items[props.item]; if (it) { this.store.select(it.id); return; } }
    }
    if (obs.length) {
      const div = document.createElement("div");
      div.className = "air-popup";
      const seen = new Set<string>();
      for (const f of obs) {
        const p = f.properties ?? {};
        if (seen.has(String(p.id)) || seen.size >= 4) continue;
        seen.add(String(p.id));
        const title = document.createElement("b");
        title.textContent = String(p.name);
        const m = Number(p.height);
        const detail = document.createElement("div");
        const known = p.known === true || p.known === "true";
        detail.textContent = `${known ? "" : "About "}${Math.round(m)} m (${Math.round(m * 3.28084)} ft) tall${known ? "" : " (height not in the data, assumed)"} · ${p.source === "faa" ? "FAA obstacle file" : p.source === "you" ? "set by you in the 3D view" : "OpenStreetMap"}`;
        div.append(title, detail);
      }
      new maplibregl.Popup({ maxWidth: "320px" }).setLngLat(e.lngLat).setDOMContent(div).addTo(map);
      return;
    }
    if (air.length) {
      const div = document.createElement("div");
      div.className = "air-popup";
      for (const f of air.slice(0, 4)) {
        const p = f.properties ?? {};
        const title = document.createElement("b");
        const ceiling = Number(p.ceiling);
        title.textContent = p.kind === "security"
          ? `No drones — ${String(p.name)}`
          : ceiling >= 0 ? `LAANC up to ${ceiling} ft — ${String(p.name)}` : `Controlled airspace — ${String(p.name)}`;
        const detail = document.createElement("div");
        detail.textContent = String(p.detail ?? "");
        div.append(title, detail);
      }
      new maplibregl.Popup({ maxWidth: "320px" }).setLngLat(e.lngLat).setDOMContent(div).addTo(map);
      return;
    }
    this.store.select(null);
  }

  private onDoubleClick(e: MapMouseEvent): void {
    const t = this.store.tool;
    if (t.kind !== "area" && t.kind !== "patrol" && t.kind !== "corridor" && t.kind !== "zone") return;
    e.preventDefault();
    // A double-click also sent two clicks; the second one added a corner on top of the first.
    const c = t.kind === "patrol" || t.kind === "corridor" ? t.points : t.corners;
    if (c.length >= 2) {
      const a = this.view.map.project([c[c.length - 1].lon, c[c.length - 1].lat]);
      const b = this.view.map.project([c[c.length - 2].lon, c[c.length - 2].lat]);
      if (Math.hypot(a.x - b.x, a.y - b.y) < 6) c.pop();
    }
    this.finish();
  }

  private onMove(e: MapMouseEvent): void {
    const t = this.store.tool;
    if (t.kind !== "area" && t.kind !== "patrol" && t.kind !== "corridor" && t.kind !== "zone" && !(t.kind === "facade" && t.start)) return;
    this.cursor = toLL(e.lngLat);
    this.renderPreview();
  }

  private renderPreview(): void {
    const t = this.store.tool;
    if (t.kind === "area") {
      const pts = this.cursor && t.corners.length ? [...t.corners, this.cursor] : t.corners;
      this.view.renderDrawing(pts, true);
    } else if (t.kind === "patrol" || t.kind === "corridor") {
      const pts = this.cursor && t.points.length ? [...t.points, this.cursor] : t.points;
      this.view.renderDrawing(pts, false);
    } else if (t.kind === "zone") {
      if (t.shape === "circle") {
        const c = t.corners[0];
        const r = c && this.cursor ? distanceM(c, this.cursor) : 0;
        this.view.renderDrawing(c && r >= 1 ? zoneRing(circleZone("", t.zoneKind, c, r)) : [], true);
      } else {
        const pts = this.cursor && t.corners.length ? [...t.corners, this.cursor] : t.corners;
        this.view.renderDrawing(pts, true);
      }
    } else if (t.kind === "facade" && t.start && this.cursor) {
      this.view.renderDrawing([t.start, this.cursor], false);
    } else {
      this.cursor = null;
      this.view.renderDrawing([], false);
    }
  }

  // ------------------------------------------------------------------ handles

  /** Brings the map handles in line with the plan. Skipped mid-drag; runs again when the drag ends. */
  sync(): void {
    if (this.dragging) return;
    const want = this.handles(this.store.plan);
    const keep = new Set(want.map((h) => h.key));
    for (const [k, l] of this.live) if (!keep.has(k)) { l.marker.remove(); this.live.delete(k); }
    for (const h of want) {
      const l = this.live.get(h.key);
      if (l) {
        const old = l.h;
        l.h = h;
        l.marker.setLngLat([h.at.lon, h.at.lat]);
        l.marker.setDraggable(h.draggable);
        setCls(l.el, old.cls, h.cls);
        l.el.textContent = h.label ?? "";
        l.el.title = h.title ?? "";
      } else {
        this.create(h);
      }
    }
  }

  private create(h: Handle): void {
    const el = document.createElement("div");
    el.className = `handle ${h.cls}`;
    el.textContent = h.label ?? "";
    el.title = h.title ?? "";
    const marker = new maplibregl.Marker({ element: el, draggable: h.draggable }).setLngLat([h.at.lon, h.at.lat]).addTo(this.view.map);
    const live: Live = { marker, el, h };
    this.live.set(h.key, live);
    marker.on("dragstart", () => { this.dragging = true; live.h.onDragStart?.(); });
    marker.on("drag", () => live.h.onDrag(toLL(marker.getLngLat())));
    marker.on("dragend", () => { this.dragging = false; this.group = null; this.sync(); });
    el.addEventListener("click", (ev) => { ev.stopPropagation(); const k = this.store.tool.kind; if (k === "none" || k === "waypoints" || k === "inspection") live.h.onClick?.(ev); });
    el.addEventListener("contextmenu", (ev) => { ev.preventDefault(); ev.stopPropagation(); live.h.onRightClick?.(); });
  }

  private handles(plan: Plan): Handle[] {
    const s = this.store;
    const sel = s.selection;
    const out: Handle[] = [];
    if (plan.takeoff) {
      out.push({
        key: "takeoff", at: plan.takeoff, cls: "h-takeoff", label: "H", title: "Takeoff point (drag to move)", draggable: true,
        onDrag: (p) => s.change((pl) => { pl.takeoff = p; }, "drag", "takeoff"),
      });
    }
    for (const poi of plan.pois ?? []) {
      const pid = poi.id;
      out.push({
        key: `poi:${pid}`, at: poi, cls: "h-poi", label: "◆",
        title: `${poi.name} (point of interest). Drag to move, right-click to delete. Spots and shapes can face it from the Shape tab.`,
        draggable: true,
        onDrag: (p) => s.change((pl) => { const q = pl.pois?.find((x) => x.id === pid); if (q) { q.lat = p.lat; q.lon = p.lon; q.groundM = null; } }, "drag", `poi:${pid}`),
        onRightClick: () => {
          if (!window.confirm(`Delete the point of interest "${poi.name}"? Spots that face it keep their last facing. (Ctrl+Z brings it back.)`)) return;
          s.change((pl) => removePoi(pl, pid), "map");
        },
      });
    }
    plan.items.forEach((it) => {
      if (s.hidden.has(it.id)) return;
      const isSel = sel.itemId === it.id;
      const id = it.id;
      const selectMe = () => s.select(id);
      switch (it.type) {
        case "waypoints": {
          const multi = isSel ? new Set(s.pointIds) : new Set<string>();
          const pv = isSel && s.preview ? new Set(s.preview.ids) : new Set<string>();
          it.points.forEach((pt, i) => {
            const pid = pt.id ?? `i${i}`;
            const at = (pl: Plan) => { const x = find(pl, id); return x?.type === "waypoints" ? x.points.find((q) => q.id === pid) : undefined; };
            out.push({
              key: `wp:${id}:${pid}`, at: pt, label: String(i + 1),
              cls: `h-wp${isSel ? " sel-item" : ""}${isSel && sel.point === i ? " sel" : ""}${multi.has(pid) ? " msel" : ""}${pv.has(pid) ? " pv" : ""}`,
              title: `${it.name}, point ${i + 1}. Click to select (Ctrl+click adds, Shift+click selects a range). Drag to move (moves every selected point), right-click to delete.`,
              draggable: true,
              onDragStart: () => {
                // Dragging one of several selected points moves them all.
                const sp = s.selection.itemId === id && s.pointIds.length > 1 && s.pointIds.includes(pid) ? s.pointIds : null;
                const x = find(s.plan, id);
                this.group = sp && x?.type === "waypoints"
                  ? { start: new Map(x.points.filter((q) => sp.includes(q.id as string)).map((q) => [q.id as string, { lat: q.lat, lon: q.lon }])), from: { lat: pt.lat, lon: pt.lon } }
                  : null;
              },
              onDrag: (p) => {
                const g = this.group;
                s.change((pl) => {
                  if (g) {
                    const x = find(pl, id);
                    if (x?.type !== "waypoints") return;
                    const dLat = p.lat - g.from.lat, dLon = p.lon - g.from.lon;
                    for (const q of x.points) {
                      const st = q.id ? g.start.get(q.id) : undefined;
                      if (st) { q.lat = st.lat + dLat; q.lon = st.lon + dLon; }
                    }
                  } else {
                    const q = at(pl);
                    if (q) { q.lat = p.lat; q.lon = p.lon; }
                  }
                }, "drag", `wp:${id}:${pid}`);
                if (g) for (const [qid, st] of g.start) if (qid !== pid) this.live.get(`wp:${id}:${qid}`)?.marker.setLngLat([st.lon + p.lon - g.from.lon, st.lat + p.lat - g.from.lat]);
              },
              onClick: (ev) => {
                if (!pt.id) { s.select(id, i); return; }
                s.clickPoint(id, pt.id, { shift: ev.shiftKey, ctrl: ev.ctrlKey || ev.metaKey });
              },
              onRightClick: () => s.change((pl) => { const x = find(pl, id); if (x?.type === "waypoints") { const k = x.points.findIndex((q) => q.id === pid); if (k >= 0) x.points.splice(k, 1); } }, "map"),
            });
          });
          break;
        }
        case "grid":
          if (!isSel) break;
          it.polygon.forEach((pt, i) => {
            out.push({
              key: `corner:${id}:${i}`, at: pt, cls: "h-corner", title: "Corner. Drag to move, right-click to delete.", draggable: true,
              onDrag: (p) => s.change((pl) => { const x = find(pl, id); if (x?.type === "grid" && x.polygon[i]) x.polygon[i] = p; }, "drag", `corner:${id}:${i}`),
              onClick: selectMe,
              onRightClick: () => {
                const x = find(s.plan, id);
                if (x?.type !== "grid") return;
                if (x.polygon.length <= 3) { this.flashHint("An area needs at least 3 corners."); return; }
                s.change((pl) => { const y = find(pl, id); if (y?.type === "grid") removeCorner(y.polygon, i); }, "map");
              },
            });
          });
          edgeMidpoints(it.polygon).forEach((m, i) => {
            const key = `mid:${id}:${i}`;
            out.push({
              key, at: m, cls: "h-mid", title: "Drag to add a corner here.", draggable: true,
              onDragStart: () => s.change((pl) => { const x = find(pl, id); if (x?.type === "grid") insertCorner(x.polygon, i, m); }, "drag", key),
              onDrag: (p) => s.change((pl) => { const x = find(pl, id); if (x?.type === "grid" && x.polygon[i + 1]) x.polygon[i + 1] = p; }, "drag", key),
            });
          });
          break;
        case "orbit":
          out.push({
            key: `orbit-c:${id}`, at: it.center, cls: `h-orbit${isSel ? " sel" : ""}`, label: "◎", title: `${it.name} centre. Drag to move.`, draggable: true,
            onDrag: (p) => s.change((pl) => { const x = find(pl, id); if (x?.type === "orbit") x.center = p; }, "drag", `orbit-c:${id}`),
            onClick: selectMe,
          });
          if (isSel) {
            out.push({
              key: `orbit-r:${id}`, at: destination(it.center, 90, it.radiusM), cls: "h-radius", title: "Drag to change the radius.", draggable: true,
              onDrag: (p) => s.change((pl) => { const x = find(pl, id); if (x?.type === "orbit") x.radiusM = Math.max(2, Math.round(distanceM(x.center, p) * 10) / 10); }, "drag", `orbit-r:${id}`),
            });
          }
          break;
        case "patrol": {
          if (!isSel) break;
          const closed = it.closed;
          it.path.forEach((pt, i) => {
            out.push({
              key: `pp:${id}:${i}`, at: pt, cls: "h-patrol", label: String(i + 1),
              title: `${it.name}, point ${i + 1}${i === 0 ? " (start)" : ""}. Drag to move, right-click to delete.`, draggable: true,
              onDrag: (p) => s.change((pl) => { const x = find(pl, id); if (x?.type === "patrol" && x.path[i]) x.path[i] = p; }, "drag", `pp:${id}:${i}`),
              onClick: selectMe,
              onRightClick: () => {
                const x = find(s.plan, id);
                if (x?.type !== "patrol") return;
                const min = minPatrolPoints(x.closed);
                if (x.path.length <= min) { this.flashHint(x.closed ? "A loop needs at least 3 corners." : "A path needs at least 2 points."); return; }
                s.change((pl) => { const y = find(pl, id); if (y?.type === "patrol") removePathPoint(y.path, i, min); }, "map");
              },
            });
          });
          pathMidpoints(it.path, closed).forEach((m, i) => {
            const key = `pmid:${id}:${i}`;
            out.push({
              key, at: m, cls: "h-mid h-mid-patrol", title: "Drag to add a point here.", draggable: true,
              onDragStart: () => s.change((pl) => { const x = find(pl, id); if (x?.type === "patrol") insertCorner(x.path, i, m); }, "drag", key),
              onDrag: (p) => s.change((pl) => { const x = find(pl, id); if (x?.type === "patrol" && x.path[i + 1]) x.path[i + 1] = p; }, "drag", key),
            });
          });
          break;
        }
        case "facade":
          if (!isSel) break;
          if (it.shape === "circle" && it.center) {
            const c = it.center;
            out.push(
              {
                key: `fc:${id}`, at: c, cls: "h-facade", label: "◎", title: "Middle of the tower. Drag to move.", draggable: true,
                onDrag: (p) => s.change((pl) => { const x = find(pl, id); if (x?.type === "facade" && x.center) { x.center = p; syncCircleEnds(x); } }, "drag", `fc:${id}`),
              },
              {
                key: `fr:${id}`, at: destination(c, 90, Math.max(0.5, it.radiusM ?? 10)), cls: "h-radius", title: "Drag to change the tower's radius (to its surface).", draggable: true,
                onDrag: (p) => s.change((pl) => { const x = find(pl, id); if (x?.type === "facade" && x.center) { x.radiusM = Math.max(0.5, Math.round(distanceM(x.center, p) * 10) / 10); syncCircleEnds(x); } }, "drag", `fr:${id}`),
              },
            );
            break;
          }
          out.push(
            {
              key: `fs:${id}`, at: it.start, cls: "h-facade", label: "A", title: "Wall start. Drag to move.", draggable: true,
              onDrag: (p) => s.change((pl) => { const x = find(pl, id); if (x?.type === "facade") x.start = p; }, "drag", `fs:${id}`),
            },
            {
              key: `fe:${id}`, at: it.end, cls: "h-facade", label: "B", title: "Wall end. Drag to move.", draggable: true,
              onDrag: (p) => s.change((pl) => { const x = find(pl, id); if (x?.type === "facade") x.end = p; }, "drag", `fe:${id}`),
            },
          );
          {
            // Little arrow on the drone's side of the wall, half way along.
            const mid = { lat: (it.start.lat + it.end.lat) / 2, lon: (it.start.lon + it.end.lon) / 2 };
            out.push({ key: `fside:${id}`, at: destination(mid, bearingDeg(it.start, it.end) - 90, Math.max(0.5, it.distanceM)), cls: "h-side", label: "✈", title: "The drone flies on this side of the wall.", draggable: false, onDrag: () => {} });
          }
          break;
        case "corridor": {
          if (!isSel) break;
          it.path.forEach((pt, i) => {
            out.push({
              key: `cp:${id}:${i}`, at: pt, cls: "h-patrol h-corridor", label: String(i + 1),
              title: `${it.name}, line point ${i + 1}. Drag to move, right-click to delete.`, draggable: true,
              onDrag: (p) => s.change((pl) => { const x = find(pl, id); if (x?.type === "corridor" && x.path[i]) x.path[i] = p; }, "drag", `cp:${id}:${i}`),
              onClick: selectMe,
              onRightClick: () => {
                const x = find(s.plan, id);
                if (x?.type !== "corridor") return;
                if (x.path.length <= 2) { this.flashHint("A corridor needs a line of at least 2 points."); return; }
                s.change((pl) => { const y = find(pl, id); if (y?.type === "corridor") removePathPoint(y.path, i, 2); }, "map");
              },
            });
          });
          pathMidpoints(it.path, false).forEach((m, i) => {
            const key = `cmid:${id}:${i}`;
            out.push({
              key, at: m, cls: "h-mid h-mid-patrol", title: "Drag to add a point here.", draggable: true,
              onDragStart: () => s.change((pl) => { const x = find(pl, id); if (x?.type === "corridor") insertCorner(x.path, i, m); }, "drag", key),
              onDrag: (p) => s.change((pl) => { const x = find(pl, id); if (x?.type === "corridor" && x.path[i + 1]) x.path[i + 1] = p; }, "drag", key),
            });
          });
          break;
        }
        case "panorama":
          out.push({
            key: `pano:${id}`, at: it.center, cls: `h-orbit h-pano${isSel ? " sel" : ""}`, label: it.kind === "180" ? "◠" : "◉",
            title: `${it.name}: panorama spot. Drag to move.`, draggable: true,
            onDrag: (p) => s.change((pl) => { const x = find(pl, id); if (x?.type === "panorama") x.center = p; }, "drag", `pano:${id}`),
            onClick: selectMe,
          });
          break;
        case "inspection":
          it.points.forEach((pt, i) => {
            out.push({
              key: `ip:${id}:${i}`, at: pt, label: String(i + 1),
              cls: `h-insp${isSel ? " sel-item" : ""}${isSel && sel.point === i ? " sel" : ""}`,
              title: `${it.name}, spot ${i + 1} (${pt.shots.length} photo${pt.shots.length === 1 ? "" : "s"}). Click to edit its shots, drag to move, right-click to delete.`,
              draggable: true,
              onDrag: (p) => s.change((pl) => { const x = find(pl, id); const q = x?.type === "inspection" ? x.points[i] : undefined; if (q) { q.lat = p.lat; q.lon = p.lon; } }, "drag", `ip:${id}:${i}`),
              onClick: () => s.select(id, i),
              onRightClick: () => {
                const x = find(s.plan, id);
                if (x?.type !== "inspection") return;
                if (x.points.length <= 1) { this.flashHint("An inspection needs at least one spot. Delete the whole shape from the list instead."); return; }
                s.change((pl) => { const y = find(pl, id); if (y?.type === "inspection") y.points.splice(i, 1); }, "map");
                s.select(id, null);
              },
            });
          });
          break;
      }
    });
    return out;
  }
}

/** A round facade keeps a start and end on its circle, so code that reads a wall still has one. */
function syncCircleEnds(x: Extract<PlanItem, { type: "facade" }>): void {
  if (!x.center) return;
  const r = Math.max(0.5, x.radiusM ?? 10);
  x.start = destination(x.center, 270, r);
  x.end = destination(x.center, 90, r);
}

/** Swaps our own classes without touching the ones MapLibre puts on a marker. */
function setCls(el: HTMLElement, oldCls: string, newCls: string): void {
  if (oldCls === newCls) return;
  for (const c of oldCls.split(" ").filter(Boolean)) el.classList.remove(c);
  for (const c of newCls.split(" ").filter(Boolean)) el.classList.add(c);
}

function find(plan: Plan, id: string): PlanItem | undefined {
  return plan.items.find((x) => x.id === id);
}

export function button(text: string, onClick: () => void, cls = ""): HTMLButtonElement {
  const b = document.createElement("button");
  b.type = "button";
  b.textContent = text;
  if (cls) b.className = cls;
  b.addEventListener("click", onClick);
  return b;
}
