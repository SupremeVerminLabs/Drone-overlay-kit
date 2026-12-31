// The MapLibre map: basemaps, plan shapes, route, photo spots, airspace, the drawing preview and the lat/lon search box.
import maplibregl, { type GeoJSONSource } from "maplibre-gl";
import "maplibre-gl/dist/maplibre-gl.css";
import type { FeatureCollection } from "geojson";
import { BASEMAPS, NAIP_UNDERLAY, empty, style } from "./mapStyle";
import { googleKey } from "./googleKey";
import type { LatLon, Plan, PlanZone, RouteWaypoint } from "../core/types";
import { zoneLabelPoint, zoneRing } from "../core/zones";
import type { Zone } from "../core/airspace";
import type { Obstacle, ObstacleConflict } from "../core/obstacleTypes";
import { bearingDeg, bbox, destination } from "../core/geo";
import { parseLatLon } from "./units";
import { corridorEdges, orbitOutline, shapeExtentPoints } from "../core/shapes";
import { icon } from "./icons";

export { BASEMAPS, DEFAULT_BASEMAP, GEORGETOWN } from "./mapStyle";

type FC = FeatureCollection;
const ll = (p: LatLon): [number, number] => [p.lon, p.lat];

/** Ring of points around a centre, for drawing an orbit. */
export function circleRing(center: LatLon, radiusM: number, segments = 64): [number, number][] {
  const out: [number, number][] = [];
  for (let i = 0; i <= segments; i++) out.push(ll(destination(center, (i * 360) / segments, radiusM)));
  return out;
}

class SearchControl implements maplibregl.IControl {
  readonly el = document.createElement("div");
  constructor(private readonly go: (p: LatLon) => void) {}
  onAdd(): HTMLElement {
    this.el.className = "maplibregl-ctrl search-ctrl";
    const input = document.createElement("input");
    input.type = "text";
    input.placeholder = "Go to lat, lon (e.g. 38.906, -120.838)";
    input.title = "Type a latitude and longitude, then press Enter";
    input.addEventListener("keydown", (e) => {
      if (e.key !== "Enter") return;
      const p = parseLatLon(input.value);
      if (p) { input.classList.remove("bad"); this.go(p); } else input.classList.add("bad");
    });
    input.addEventListener("input", () => input.classList.remove("bad"));
    this.el.append(input);
    return this.el;
  }
  onRemove(): void { this.el.remove(); }
}

/** "Fit mission": zooms to everything in the plan (the expand button under zoom). */
class FitControl implements maplibregl.IControl {
  private el = document.createElement("div");
  constructor(private readonly go: () => void) {}
  onAdd(): HTMLElement {
    this.el.className = "maplibregl-ctrl maplibregl-ctrl-group";
    const b = document.createElement("button");
    b.type = "button";
    b.className = "fit-ctrl";
    b.id = "btn-fit";
    b.title = "Fit the mission on the map";
    b.setAttribute("aria-label", "Fit the mission on the map");
    b.append(icon("expand", 20));
    b.addEventListener("click", () => this.go());
    this.el.append(b);
    return this.el;
  }
  onRemove(): void { this.el.remove(); }
}

export class MapView {
  readonly map: maplibregl.Map;
  private search: SearchControl;
  /** The expand button under zoom (set by main). */
  onFit: () => void = () => {};
  private climbMarker: maplibregl.Marker | null = null;
  /** Text labels on the map (there are no map fonts): the pilot's zones and battery-split part starts. */
  private zoneTags: maplibregl.Marker[] = [];
  private partTags: maplibregl.Marker[] = [];
  private hintTags: maplibregl.Marker[] = [];
  readonly ready: Promise<void>;
  private loaded = false;
  private basemap = "usgsImagery";

  constructor(container: HTMLElement, start: LatLon, zoom: number) {
    // MapLibre lets 16 pictures load at once across every layer. USGS NAIP pictures can take 10 s or more each, so they
    // filled all 16 slots and the quick imagery, terrain and the rest waited behind them. The browser still asks each
    // host for at most 6 at a time, so a higher limit only lets the quick hosts through.
    maplibregl.setMaxParallelImageRequests(64);
    this.map = new maplibregl.Map({
      container,
      style: style(),
      center: ll(start),
      zoom,
      maxZoom: 22,
      attributionControl: { compact: false },
      doubleClickZoom: true,
    });
    this.search = new SearchControl((p) => { this.flyTo(p, 16); this.search.el.classList.remove("open"); });
    this.map.addControl(this.search, "top-right");
    this.map.addControl(new maplibregl.NavigationControl({ visualizePitch: false, showCompass: false }), "top-right");
    this.map.addControl(new FitControl(() => this.onFit()), "top-right");
    this.map.addControl(new maplibregl.ScaleControl({ unit: "imperial", maxWidth: 120 }), "bottom-left");
    this.map.addControl(new maplibregl.ScaleControl({ unit: "metric", maxWidth: 120 }), "bottom-left");

    this.map.dragRotate.disable();
    // Shift+drag selects path points (ui/draw.ts) instead of zooming to a box.
    this.map.boxZoom.disable();
    this.map.touchZoomRotate.disableRotation();
    this.ready = new Promise((resolve) => this.map.once("load", () => { this.loaded = true; resolve(); }));
  }

  setBasemap(id: string): void {
    if (!BASEMAPS.some((b) => b.id === id)) return;
    this.basemap = id;
    const apply = () => {
      for (const b of BASEMAPS) if (this.map.getLayer(`base-${b.id}`)) this.map.setLayoutProperty(`base-${b.id}`, "visibility", b.id === id ? "visible" : "none");
      this.googleCredit.hidden = id !== "google";
      this.map.setLayoutProperty(NAIP_UNDERLAY, "visibility", id === "naip" ? "visible" : "none");
    };
    if (this.loaded) apply(); else void this.ready.then(apply);
  }
  get currentBasemap(): string { return this.basemap; }

  private googleCredit = Object.assign(document.createElement("div"), { className: "gcredit", hidden: true, textContent: "Google" });
  private googleSession = "";
  /**
   * Adds Google's satellite map with the pilot's key (a session first, as Google's Map Tiles API asks) and shows it.
   * Resolves to null, or to why it couldn't.
   * shortcut: the session is made once per run and lasts about two weeks; a planner left open longer needs a restart.
   */
  async useGoogle(): Promise<string | null> {
    const key = googleKey(), b = BASEMAPS.find((x) => x.id === "google")!;
    if (!key) return "No Google key is saved.";
    await this.ready;
    if (!this.map.getSource("google")) {
      try {
        const r = await fetch(`https://tile.googleapis.com/v1/createSession?key=${encodeURIComponent(key)}`, {
          method: "POST", headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ mapType: "satellite", language: navigator.language || "en-US", region: "US" }),
        });
        if (!r.ok) return r.status === 400 || r.status === 403
          ? "Google turned the key down. Check that the Map Tiles API is on for it and its project has billing set up."
          : `Google's map didn't start (HTTP ${r.status}).`;
        this.googleSession = ((await r.json()) as { session?: string }).session ?? "";
      } catch {
        return "Google's map couldn't be reached (no internet?).";
      }
      if (this.map.getSource("google")) return null;
      this.map.addSource("google", {
        type: "raster", tiles: [`${b.tiles}?session=${this.googleSession}&key=${encodeURIComponent(key)}`],
        tileSize: 256, maxzoom: b.maxzoom, attribution: b.attribution,
      });
      this.map.addLayer({ id: "base-google", type: "raster", source: "google", layout: { visibility: "none" } }, "airspace-fill");
      this.map.getContainer().append(this.googleCredit);
      // Google asks for the copyright of what's on screen to be shown with its map.
      this.map.on("moveend", () => void this.googleCopyright(key));
    }
    this.setBasemap("google");
    void this.googleCopyright(key);
    return null;
  }

  private async googleCopyright(key: string): Promise<void> {
    if (this.basemap !== "google" || !this.googleSession) return;
    const b = this.map.getBounds(), z = Math.min(22, Math.round(this.map.getZoom()));
    try {
      const r = await fetch(`https://tile.googleapis.com/tile/v1/viewport?session=${this.googleSession}&key=${encodeURIComponent(key)}&zoom=${z}`
        + `&north=${b.getNorth()}&south=${b.getSouth()}&east=${b.getEast()}&west=${b.getWest()}`);
      const c = r.ok ? ((await r.json()) as { copyright?: string }).copyright : "";
      this.googleCredit.textContent = c ? `Google · ${c}` : "Google";
    } catch { /* keeps the last line */ }
  }

  private set(id: string, data: FC): void {
    if (!this.loaded) { void this.ready.then(() => this.set(id, data)); return; }
    (this.map.getSource(id) as GeoJSONSource | undefined)?.setData(data);
  }

  renderPlan(plan: Plan, hidden: Set<string>, selectedId: string | null): void {
    const fc = empty();
    for (const it of plan.items) {
      if (hidden.has(it.id)) continue;
      const props = { itemId: it.id, sel: it.id === selectedId };
      if (it.type === "grid" && it.polygon.length >= 3) {
        const ring = [...it.polygon.map(ll), ll(it.polygon[0])];
        fc.features.push({ type: "Feature", properties: { ...props, kind: "area" }, geometry: { type: "Polygon", coordinates: [ring] } });
      } else if (it.type === "orbit") {
        const outline = orbitOutline(it);
        fc.features.push(outline
          ? { type: "Feature", properties: { ...props, kind: "orbit" }, geometry: { type: "LineString", coordinates: outline.map(ll) } }
          : { type: "Feature", properties: { ...props, kind: "orbit" }, geometry: { type: "Polygon", coordinates: [circleRing(it.center, it.radiusM)] } });
      } else if (it.type === "patrol" && it.path.length >= 2) {
        fc.features.push({ type: "Feature", properties: { ...props, kind: "patrol" }, geometry: { type: "LineString", coordinates: it.path.map(ll) } });
        // The stretch from the last point back to the first, dashed so the loop's start and end are easy to see.
        if (it.closed && it.path.length >= 3) {
          fc.features.push({ type: "Feature", properties: { ...props, kind: "patrol-close" }, geometry: { type: "LineString", coordinates: [ll(it.path[it.path.length - 1]), ll(it.path[0])] } });
        }
      } else if (it.type === "facade" && it.shape === "circle" && it.center) {
        // A tower or tank: its outline as the wall, and the circle the drone flies (distanceM out from it) dashed.
        const r = Math.max(0.5, it.radiusM ?? 10);
        fc.features.push({ type: "Feature", properties: { ...props, kind: "wall" }, geometry: { type: "LineString", coordinates: circleRing(it.center, r) } });
        fc.features.push({ type: "Feature", properties: { ...props, kind: "standoff" }, geometry: { type: "LineString", coordinates: circleRing(it.center, r + Math.max(0.5, it.distanceM)) } });
      } else if (it.type === "corridor" && it.path.length >= 2) {
        // The strip the passes cover, and the drawn centre line dashed.
        const edges = corridorEdges(it, plan.drone);
        if (edges) {
          const ring = [...edges[0], ...edges[1].slice().reverse(), edges[0][0]].map(ll);
          fc.features.push({ type: "Feature", properties: { ...props, kind: "area" }, geometry: { type: "Polygon", coordinates: [ring] } });
        }
        fc.features.push({ type: "Feature", properties: { ...props, kind: "standoff" }, geometry: { type: "LineString", coordinates: it.path.map(ll) } });
      } else if (it.type === "panorama") {
        fc.features.push({ type: "Feature", properties: { ...props, kind: "orbit" }, geometry: { type: "Polygon", coordinates: [circleRing(it.center, 6, 24)] } });
      } else if (it.type === "inspection" && it.points.length >= 2) {
        fc.features.push({ type: "Feature", properties: { ...props, kind: "standoff" }, geometry: { type: "LineString", coordinates: it.points.map(ll) } });
      } else if (it.type === "facade") {
        fc.features.push({ type: "Feature", properties: { ...props, kind: "wall" }, geometry: { type: "LineString", coordinates: [ll(it.start), ll(it.end)] } });
        // The line the drone flies: distanceM to the left of the wall (start → end).
        const b = bearingDeg(it.start, it.end);
        const a = destination(it.start, b - 90, Math.max(0.5, it.distanceM));
        const c = destination(it.end, b - 90, Math.max(0.5, it.distanceM));
        fc.features.push({ type: "Feature", properties: { ...props, kind: "standoff" }, geometry: { type: "LineString", coordinates: [ll(a), ll(c)] } });
      }
    }
    this.set("plan", fc);
  }

  /** startAt: Start from spot (display only), legs before that route index are drawn dashed as flown. */
  renderRoute(route: RouteWaypoint[], takeoff: LatLon | null, plan: Plan, hidden: Set<string>, selectedId: string | null, startAt: number | null = null): void {
    const flownTo = (i: number) => startAt != null && i < startAt;
    const hiddenIdx = new Set(plan.items.map((it, i) => (hidden.has(it.id) ? i : -1)).filter((i) => i >= 0));
    const selIdx = plan.items.findIndex((it) => it.id === selectedId);
    const legs = empty();
    const spots = empty();
    if (takeoff && route.length > 0 && !hiddenIdx.has(route[0].item)) {
      legs.features.push({ type: "Feature", properties: { kind: flownTo(0) ? "flown" : "takeoff" }, geometry: { type: "LineString", coordinates: [ll(takeoff), ll(route[0])] } });
    }
    // Consecutive spots of the same shape become one line; the link between shapes belongs to the next shape.
    let run: [number, number][] = [];
    let runItem = -2;
    let runPart: number | undefined;
    let runFlown = false;
    const flush = () => {
      if (run.length >= 2 && !hiddenIdx.has(runItem)) {
        legs.features.push({ type: "Feature", properties: { kind: runFlown ? "flown" : "leg", item: runItem, sel: runItem === selIdx, ...(runPart !== undefined ? { part: runPart } : {}) }, geometry: { type: "LineString", coordinates: run } });
      }
    };
    for (let i = 0; i < route.length; i++) {
      const w = route[i];
      if (w.item !== runItem || w.part !== runPart || flownTo(i) !== runFlown) {
        flush();
        run = i > 0 ? [ll(route[i - 1])] : [];
        runItem = w.item;
        runPart = w.part;
        runFlown = flownTo(i);
      }
      run.push(ll(w));
      if (!hiddenIdx.has(w.item)) {
        const photo = w.actions.some((a) => a.type === "photo");
        spots.features.push({ type: "Feature", properties: { photo, sel: w.item === selIdx, index: w.index, item: w.item }, geometry: { type: "Point", coordinates: ll(w) } });
      }
    }
    flush();
    this.set("route", legs);
    this.set("spots", spots);
  }

  /** The pilot's own zones, each with a label naming its kind (not shown by colour alone); hit = the route breaks it. */
  renderZones(zones: PlanZone[], hitIds: Set<string>): void {
    const fc = empty();
    for (const z of zones) {
      const ring = zoneRing(z).map(ll);
      if (ring.length < 3) continue;
      ring.push(ring[0]);
      fc.features.push({ type: "Feature", properties: { id: z.id, kind: z.kind, hit: hitIds.has(z.id) }, geometry: { type: "Polygon", coordinates: [ring] } });
    }
    this.set("zones", fc);
    for (const m of this.zoneTags) m.remove();
    this.zoneTags = zones.map((z) => {
      const el = document.createElement("div");
      el.className = `zone-tag ${z.kind === "noFly" ? "nofly" : "keepin"}${hitIds.has(z.id) ? " hit" : ""}`;
      el.textContent = `${z.kind === "noFly" ? "No-fly" : "Keep-in"}: ${z.name}`;
      el.title = "Your planning zone. The drone doesn't know about it.";
      return new maplibregl.Marker({ element: el, anchor: "center" }).setLngLat(ll(zoneLabelPoint(z))).addTo(this.map);
    });
  }

  /** A loaded ground model's edge, or null to clear it. */
  renderGroundModel(outline: LatLon[] | null): void {
    const fc = empty();
    if (outline && outline.length >= 3) fc.features.push({ type: "Feature", properties: {}, geometry: { type: "LineString", coordinates: [...outline.map(ll), ll(outline[0])] } });
    this.set("groundmodel", fc);
  }

  /** "Part 2" labels where each battery-split part starts (empty clears them). */
  setPartTags(tags: { at: LatLon; text: string }[]): void { this.partTags = this.tags(this.partTags, tags); }
  /** Photos with hints to review, where each was taken (empty clears them). */
  setHintTags(tags: { at: LatLon; text: string }[]): void { this.hintTags = this.tags(this.hintTags, tags); }

  private tags(old: maplibregl.Marker[], tags: { at: LatLon; text: string }[]): maplibregl.Marker[] {
    for (const m of old) m.remove();
    return tags.map((t) => {
      const el = document.createElement("div");
      el.className = "part-tag";
      el.textContent = t.text;
      return new maplibregl.Marker({ element: el, anchor: "bottom", offset: [0, -10] }).setLngLat(ll(t.at)).addTo(this.map);
    });
  }

  renderAirspace(zones: Zone[]): void {
    const fc = empty();
    for (const z of zones) {
      for (const r of z.rings) {
        const ring = r.map(ll);
        if (ring.length && (ring[0][0] !== ring[ring.length - 1][0] || ring[0][1] !== ring[ring.length - 1][1])) ring.push(ring[0]);
        fc.features.push({
          type: "Feature",
          properties: { kind: z.kind, ceiling: z.ceilingFt ?? -1, name: z.name, detail: z.detail },
          geometry: { type: "Polygon", coordinates: [ring] },
        });
      }
    }
    this.set("airspace", fc);
  }

  /** Known obstacles; the ones the route passes too close to are drawn red, with a ring at the closest spot. */
  renderObstacles(obstacles: Obstacle[], conflicts: ObstacleConflict[]): void {
    const hit = new Set(conflicts.filter((c) => !c.overridden).map((c) => c.obstacleId));
    const fc = empty();
    for (const o of obstacles) {
      const properties = { id: o.id, name: o.name, height: o.heightM, known: o.heightKnown, source: o.source, hit: hit.has(o.id) };
      const g = o.geometry;
      if (g.type === "point") fc.features.push({ type: "Feature", properties, geometry: { type: "Point", coordinates: ll(g.p) } });
      else if (g.type === "line" && g.pts.length >= 2) fc.features.push({ type: "Feature", properties, geometry: { type: "LineString", coordinates: g.pts.map(ll) } });
      else if (g.type === "polygon" && g.ring.length >= 3) {
        const ring = g.ring.map(ll);
        ring.push(ring[0]);
        fc.features.push({ type: "Feature", properties, geometry: { type: "Polygon", coordinates: [ring] } });
      }
    }
    this.set("obstacles", fc);
    const rings = empty();
    for (const c of conflicts) rings.features.push({ type: "Feature", properties: { id: c.obstacleId, overridden: c.overridden }, geometry: { type: "Point", coordinates: ll(c.at) } });
    this.set("conflicts", rings);
  }

  setObstaclesVisible(on: boolean): void {
    const apply = () => {
      for (const id of ["obstacle-fill", "obstacle-line", "obstacle-point", "conflict-ring"]) this.map.setLayoutProperty(id, "visibility", on ? "visible" : "none");
    };
    if (this.loaded) apply(); else void this.ready.then(apply);
  }

  setAirspaceVisible(on: boolean): void {
    const apply = () => {
      for (const id of ["airspace-fill", "airspace-line"]) this.map.setLayoutProperty(id, "visibility", on ? "visible" : "none");
    };
    if (this.loaded) apply(); else void this.ready.then(apply);
  }

  /** The shape being drawn: a line, or a closed outline once it has 3 corners. */
  renderDrawing(points: LatLon[], closed: boolean): void {
    const fc = empty();
    if (points.length >= 2) {
      const coords = points.map(ll);
      if (closed && points.length >= 3) {
        fc.features.push({ type: "Feature", properties: {}, geometry: { type: "Polygon", coordinates: [[...coords, coords[0]]] } });
      } else {
        fc.features.push({ type: "Feature", properties: {}, geometry: { type: "LineString", coordinates: coords } });
      }
    }
    this.set("drawing", fc);
  }

  /** Edit preview: aim lines to a camera target, where moved points would go, and the target. Empty clears it. */
  renderEdit(aimLines: { from: LatLon; to: LatLon; clamped: boolean }[], ghosts: LatLon[], target: LatLon | null): void {
    const fc = empty();
    for (const a of aimLines) fc.features.push({ type: "Feature", properties: { kind: "aim", clamped: a.clamped }, geometry: { type: "LineString", coordinates: [ll(a.from), ll(a.to)] } });
    for (const g of ghosts) fc.features.push({ type: "Feature", properties: { kind: "ghost" }, geometry: { type: "Point", coordinates: ll(g) } });
    if (target) fc.features.push({ type: "Feature", properties: { kind: "target" }, geometry: { type: "Point", coordinates: ll(target) } });
    this.set("edit", fc);
  }

  /** Playback: the camera's ground footprint (four corners), or null to hide it. */
  renderSim(footprint: LatLon[] | null, clipped = false): void {
    const fc = empty();
    if (footprint && footprint.length >= 3) {
      const ring = footprint.map(ll);
      ring.push(ring[0]);
      fc.features.push({ type: "Feature", properties: { kind: "footprint", clipped }, geometry: { type: "Polygon", coordinates: [ring] } });
    }
    this.set("sim", fc);
  }

  /** Shows or hides the "go to lat, lon" box (the search button over the map). */
  toggleSearch(): void {
    const open = this.search.el.classList.toggle("open");
    if (open) this.search.el.querySelector("input")?.focus();
  }

  /** The check last located: a leg dashed in orange, or a ring around one spot. null clears it. */
  renderFocus(points: LatLon[] | null): void {
    const fc = empty();
    if (points && points.length >= 2) fc.features.push({ type: "Feature", properties: {}, geometry: { type: "LineString", coordinates: points.map(ll) } });
    if (points && points.length === 1) fc.features.push({ type: "Feature", properties: {}, geometry: { type: "Point", coordinates: ll(points[0]) } });
    this.set("focus", fc);
  }

  /** Pans and zooms to a few points (a leg or a spot), leaving room for the panels over the map. */
  /** [right] adds room on the right, for a panel over the map. */
  fitPoints(points: LatLon[], maxZoom = 18, right = 120): void {
    if (!points.length) return;
    if (points.length === 1) { this.flyTo(points[0], Math.max(this.map.getZoom(), maxZoom)); return; }
    const bb = bbox(points, 15);
    if (!bb) return;
    this.map.fitBounds([[bb.west, bb.south], [bb.east, bb.north]], { padding: { top: 120, bottom: 60, left: 80, right }, maxZoom, duration: 600 });
  }

  /** "Climb to 164 ft" above the takeoff when the mission starts with a straight climb; null hides it. */
  setClimbTag(at: LatLon | null, text = ""): void {
    if (!at) { this.climbMarker?.remove(); this.climbMarker = null; return; }
    if (!this.climbMarker) {
      const el = document.createElement("div");
      el.className = "climb-tag";
      el.id = "climb-tag";
      this.climbMarker = new maplibregl.Marker({ element: el, anchor: "bottom", offset: [0, -34] }).setLngLat(ll(at)).addTo(this.map);
    }
    const el = this.climbMarker.getElement();
    el.replaceChildren(icon("up", 16), document.createTextNode(text));
    this.climbMarker.setLngLat(ll(at));
  }

  flyTo(p: LatLon, zoom?: number): void {
    this.map.flyTo({ center: ll(p), zoom: zoom ?? Math.max(this.map.getZoom(), 17), speed: 1.6 });
  }

  /** Zooms to everything in the plan. */
  fitPlan(plan: Plan): void {
    const pts: LatLon[] = [];
    if (plan.takeoff) pts.push(plan.takeoff);
    for (const it of plan.items) {
      if (it.type === "waypoints") pts.push(...it.points);
      else if (it.type === "grid") pts.push(...it.polygon);
      else if (it.type === "orbit") pts.push(destination(it.center, 0, it.radiusM), destination(it.center, 180, it.radiusM), destination(it.center, 90, it.radiusM), destination(it.center, 270, it.radiusM));
      else if (it.type === "patrol") pts.push(...it.path);
      else pts.push(...shapeExtentPoints(it));
    }
    for (const p of plan.pois ?? []) pts.push(p);
    const bb = bbox(pts, 30);
    if (!bb) return;
    this.map.fitBounds([[bb.west, bb.south], [bb.east, bb.north]], { padding: 60, maxZoom: 18, duration: 0 });
  }
}
