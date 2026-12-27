// Two parts of the side panel. In the Checks tab, "Ground heights": how heights are worked out, the state of the ground
// data and exactly what is missing, the explicit "relative to launch" choice, terrain spots and each spot's heights.
// In the Mission tab, the review boundary (centre, radius, furthest planned point) with its circle and red
// out-of-bounds stretches on the map. The boundary is a planning guide only; nothing can enforce it in flight.
import "./review.css";
import type { GeoJSONSource } from "maplibre-gl";
import type { Feature, FeatureCollection } from "geojson";
import type { LatLon } from "../core/types";
import { circleRing, DEFAULT_REVIEW_RADIUS_M } from "../core/boundary";
import { TERRAIN_SPOT_TOLERANCE_M } from "../core/heights";
import type { Computed } from "./compute";
import type { Store } from "./state";
import type { MapView } from "./map";
import { btn, h, tip } from "./dom";
import { entryText, entryUnit, fromEntry, mToFt } from "./units";
import { ASSUMED_SOURCE_ID, SURFACE_LIMITS_TEXT, UNKNOWN_SOURCE_ID, sourceText } from "../core/surface";

const MAX_ROWS = 300;

export class HeightsCard {
  private mode = h("div", { class: "note" });
  private state = h("div", { class: "hc-state" });
  private missing = h("ul", { class: "hc-missing" });
  private launchBtn: HTMLButtonElement;
  private spotsChk = h("input", { type: "checkbox", id: "chk-terrain-spots" });
  private tolInput = h("input", { type: "number", min: 1, max: 50, step: 0.5, id: "inp-terrain-tol" });
  private spotsNote = h("div", { class: "note" });
  private tableSummary = h("summary", {}, "Spot heights");
  /** Above-obstacles mode: where the obstacle heights came from, how old, what is unknown or assumed. */
  private surface = h("div", { id: "surface-card", class: "surface-card", hidden: true });
  private tableWrap = h("div", { class: "hc-table-wrap" });
  private bChk = h("input", { type: "checkbox", id: "chk-boundary", class: "switch", role: "switch", "aria-label": "Review boundary" });
  private bFt = h("input", { type: "number", step: 1, id: "inp-boundary-ft", "aria-label": "Boundary radius" });
  private bUnit = h("span", { class: "unit" });
  private bM = h("span", { class: "field-note" });
  private bCentre = h("div", { class: "note" });
  private bResult = h("div", { id: "boundary-result" });
  private picking = false;
  private pickBtn: HTMLButtonElement;
  /** "Plan heights relative to launch instead". */
  onLaunchRelative: () => void = () => {};
  /** Shown briefly at the bottom of the map. */
  toast: (text: string) => void = () => {};

  constructor(root: HTMLElement, private readonly store: Store, private readonly view: MapView, boundaryRoot: HTMLElement = document.createElement("div")) {
    this.launchBtn = btn("Plan heights relative to launch instead", () => this.onLaunchRelative(), "small danger",
      "Turns terrain follow off and recomputes the whole route. Every height is then measured from the takeoff point; hills are not allowed for.");
    this.launchBtn.id = "btn-launch-relative";
    this.spotsChk.addEventListener("change", () => this.store.change((p) => { p.settings.terrainSpots = this.spotsChk.checked; }, "panel"));
    this.tolInput.addEventListener("change", () => {
      const v = Number(this.tolInput.value);
      if (!Number.isFinite(v)) return;
      this.store.change((p) => { p.settings.terrainSpotToleranceM = Math.min(50, Math.max(1, v)); }, "panel", "hc:tol");
    });
    this.bChk.addEventListener("change", () => {
      const on = this.bChk.checked;
      const mc = this.view.map.getCenter();
      const centre: LatLon = this.store.plan.takeoff ?? { lat: mc.lat, lon: mc.lng };
      this.store.change((p) => {
        p.settings.reviewBoundary = on ? { center: { lat: centre.lat, lon: centre.lon }, radiusM: DEFAULT_REVIEW_RADIUS_M } : null;
      }, "panel");
    });
    this.bFt.addEventListener("change", () => {
      const v = Number(this.bFt.value);
      if (!Number.isFinite(v) || v <= 0) return;
      this.store.change((p) => { if (p.settings.reviewBoundary) p.settings.reviewBoundary.radiusM = Math.min(20000, Math.max(1, fromEntry("len", v))); }, "panel", "hc:radius");
    });
    this.pickBtn = btn("Pick", () => this.pick(), "small", "Click the map to put the boundary's centre there");
    const useTakeoff = btn("Takeoff", () => {
      const t = this.store.plan.takeoff;
      if (!t) { this.toast("Set the takeoff point first."); return; }
      this.setCentre(t);
    }, "small");

    root.replaceChildren(h("section", { class: "block", id: "heights-card" },
      h("h3", {}, "Ground heights"),
      this.mode,
      this.state,
      this.missing,
      h("div", { class: "hc-row" }, this.launchBtn),
      h("div", { class: "hc-row" },
        h("label", {}, this.spotsChk, " Terrain spots inside legs"),
        tip("With terrain follow on, adds plain spots inside a straight leg where the ground bends away from a straight line by more than the tolerance, so the drone keeps its height above the ground over humps and dips. Never added where ground data is missing."),
        h("label", {}, " tolerance ", this.tolInput, " m"),
      ),
      this.spotsNote,
      this.surface,
      h("details", {}, this.tableSummary, this.tableWrap),
    ));
    boundaryRoot.replaceChildren(h("section", { class: "block", id: "boundary-block" },
      h("label", { class: "field switch" },
        h("span", { class: "switch-label" }, "Review boundary",
          tip("A circle you want the whole route to stay inside. Every leg is checked along its length (and an orbit's own circle too). It's a planning check only: nothing in the mission file can keep the drone inside in flight.")),
        this.bChk),
      h("div", { class: "form" },
        h("div", { class: "field half" }, h("label", {}, "Radius"), h("div", { class: "box" }, this.bFt, this.bUnit), this.bM),
        h("div", { class: "field half" }, h("label", {}, "Centre"), h("div", { class: "hc-row" }, useTakeoff, this.pickBtn)),
      ),
      this.bCentre,
      this.bResult,
      h("p", { class: "note" }, "Planning guide only. No flight restriction: watch the drone and be ready to take over."),
    ));
  }

  private setCentre(c: LatLon): void {
    this.store.change((p) => {
      const r = p.settings.reviewBoundary?.radiusM ?? DEFAULT_REVIEW_RADIUS_M;
      p.settings.reviewBoundary = { center: { lat: c.lat, lon: c.lon }, radiusM: r };
    }, "panel");
  }

  private pick(): void {
    if (this.picking) return;
    this.picking = true;
    this.pickBtn.textContent = "Click the map…";
    const map = this.view.map;
    map.getCanvas().style.cursor = "crosshair";
    map.once("click", (e) => {
      this.picking = false;
      this.pickBtn.textContent = "Pick";
      map.getCanvas().style.cursor = "";
      this.setCentre({ lat: e.lngLat.lat, lon: e.lngLat.lng });
    });
  }

  update(c: Computed): void {
    const p = this.store.plan;
    const s = p.settings;
    const hr = c.heights;
    this.mode.textContent = s.terrainFollow
      ? "Terrain follow is on: each spot is planned its set height above the ground under it. The file stores that as height above the takeoff point (what the drone measures)."
      : "Terrain follow is off: every height is measured from the takeoff point. Over rising ground the drone is closer to the ground than the number shows.";
    this.state.textContent = hr.blocked ? `${hr.text}. Saving a flight file is blocked until this is resolved.` : hr.text;
    this.state.className = `hc-state ${hr.state}${hr.blocked ? " blocked" : ""}`;
    this.missing.replaceChildren(...hr.blockLines.map((t) => h("li", {}, t)));
    const heightsMissing = s.terrainFollow && c.route.length > 0 && (!hr.gaps.takeoffKnown || hr.gaps.missingSpots.length > 0);
    this.launchBtn.hidden = !heightsMissing;

    this.spotsChk.checked = s.terrainSpots !== false;
    this.spotsChk.disabled = !s.terrainFollow;
    if (document.activeElement !== this.tolInput) this.tolInput.value = String(s.terrainSpotToleranceM ?? TERRAIN_SPOT_TOLERANCE_M);
    this.tolInput.disabled = !s.terrainFollow || s.terrainSpots === false;
    const ts = c.terrainSpots;
    this.spotsNote.textContent = !s.terrainFollow ? "Terrain spots work only with terrain follow on."
      : s.terrainSpots === false ? "Off: legs keep a straight height line between spots."
        : ts?.added ? `${ts.added} terrain spot${ts.added === 1 ? "" : "s"} added (tolerance ${Math.round(ts.toleranceM)} m).`
          : ts?.note ?? "No terrain spots needed: the ground under each leg is close to a straight line.";

    if (s.heightMode === "obstacles") {
      this.mode.textContent = "Heights are measured above obstacles: each spot flies the clearance above the highest treetop, roof or tower within the buffer (USGS 3DEP lidar on top of the ground heights). The file stores that as height above the takeoff point.";
      this.spotsChk.disabled = true;
      this.tolInput.disabled = true;
      this.spotsNote.textContent = "Terrain spots aren't used above obstacles: spots are added inside legs wherever the treetops or roofs rise above the straight line.";
    }
    this.renderSurface(c);
    this.renderTable(c);
    this.renderBoundary(c);
  }

  private renderSurface(c: Computed): void {
    const on = this.store.plan.settings.heightMode === "obstacles";
    this.surface.hidden = !on;
    if (!on) { this.surface.replaceChildren(); return; }
    const r = c.surface ?? null;
    const rep = c.surfaceReport ?? null;
    const now = new Date().getFullYear();
    const pct = (x: number) => (x > 0 && x < 0.01 ? "under 1%" : `${Math.round(x * 100)}%`);
    const ft = (m: number) => `${Math.round(mToFt(m))} ft (${m.toFixed(1)} m)`;
    const state = h("div", { class: `hc-state ${rep?.state ?? "loading"}${rep?.blocked ? " blocked" : ""}`, id: "surface-state" },
      rep ? (rep.blocked ? `${rep.text}. Saving a flight file is blocked until this is resolved.` : rep.text) : "Obstacle heights: not worked out yet");
    const lines = h("ul", { class: "hc-missing" }, ...(rep?.blockLines ?? []).map((t) => h("li", {}, t)));
    const facts = h("ul", { class: "surface-facts" });
    if (r) {
      for (const src of r.sources) {
        facts.append(h("li", { class: src.kind === "assumed" ? "assumed" : "" }, `${sourceText(src, now)}: ${pct(src.share ?? 0)} of the looked-up points`));
      }
      const unknown = r.unknown - r.assumed;
      facts.append(h("li", { class: unknown > 0 ? "unknown" : "" }, unknown > 0
        ? `Unknown (no lidar): ${unknown.toLocaleString("en-US")} of ${r.samples.toLocaleString("en-US")} points. Unknown is never treated as clear.`
        : `Unknown: none of ${r.samples.toLocaleString("en-US")} looked-up points.`));
      if (r.assumed > 0) facts.append(h("li", { class: "assumed" }, `Assumed height used at ${r.assumed.toLocaleString("en-US")} points (your setting).`));
      if (r.maxGrowthM > 0) facts.append(h("li", {}, `Largest tree growth allowance: ${ft(r.maxGrowthM)}.`));
      if (r.added) facts.append(h("li", {}, `${r.added} spot${r.added === 1 ? "" : "s"} added inside legs to keep the clearance over rising treetops.`));
      facts.append(h("li", {}, r.cameraRaisedSpots ? `Camera check raised ${r.cameraRaisedSpots} spot${r.cameraRaisedSpots === 1 ? "" : "s"}.` : "No camera check heights in use."));
      if (r.flatLegs) facts.append(h("li", { class: "unknown" }, "Legs are flown level at their highest needed height (spot limit)."));
    }
    this.surface.replaceChildren(
      h("h4", {}, "Obstacle heights"),
      state, lines, facts,
      h("p", { class: "note surface-limits" }, SURFACE_LIMITS_TEXT),
    );
  }

  private renderTable(c: Computed): void {
    const r = c.route;
    this.tableSummary.textContent = `Spot heights (${r.length.toLocaleString("en-US")})`;
    if (!r.length) { this.tableWrap.replaceChildren(h("p", { class: "note" }, "No spots yet.")); return; }
    const tg = c.takeoffGroundM;
    const above = this.store.plan.settings.heightMode === "obstacles";
    const srcName = (id: string | null | undefined): string => {
      if (!id || id === UNKNOWN_SOURCE_ID) return "unknown";
      if (id === ASSUMED_SOURCE_ID) return "assumed";
      const src = c.surface?.sources.find((x) => x.id === id);
      if (src?.kind === "camera") return "camera";
      return src?.year != null ? `lidar ${src.year}` : "lidar";
    };
    const head = h("tr", {}, h("th", {}, "Spot"), h("th", { title: above ? "Height above the ground under the spot" : "Planned height above the ground under the spot" }, above ? "AGL" : "Target AGL"),
      h("th", { title: "Height above the takeoff point: what the drone flies (altM in the file)" }, "Above launch"),
      h("th", { title: "Ground height above sea level from the elevation tiles" }, "Ground MSL"),
      h("th", { title: "What 'above launch' was worked out from" }, "From"),
      above ? h("th", { title: "Highest treetop, roof or tower within the buffer, above sea level" }, "Surface MSL") : null,
      above ? h("th", { title: "Where that surface height came from" }, "Source") : null);
    const rows = r.slice(0, MAX_ROWS).map((w) => h("tr", {},
      h("td", {}, `${w.index + 1}${w.added === "terrain" ? " ⛰" : w.added === "climb" ? " ⇡" : w.added === "obstacle" ? " ▲" : ""}`),
      h("td", {}, `${w.aglM.toFixed(1)} m`),
      h("td", {}, `${w.altM.toFixed(1)} m`),
      h("td", { class: w.groundM == null ? "missing" : "" }, w.groundM == null ? "missing" : `${w.groundM.toFixed(1)} m`),
      h("td", { title: w.heightRef === "terrain" ? "ground here - ground at takeoff + target" : w.heightRef === "surface" ? "clearance above the highest surface within the buffer" : "target height, measured from the takeoff point" }, w.heightRef === "terrain" ? "ground" : w.heightRef === "surface" ? "obstacles" : "launch"),
      above ? h("td", { class: w.surfaceM == null ? "missing" : "" }, w.surfaceM == null ? "unknown" : `${w.surfaceM.toFixed(1)} m`) : null,
      above ? h("td", { class: srcName(w.surfaceSource) === "unknown" ? "missing" : srcName(w.surfaceSource) === "assumed" ? "assumed" : "" }, srcName(w.surfaceSource)) : null,
    ));
    const table = h("table", { class: "hc-table" }, h("thead", {}, head), h("tbody", {}, ...rows));
    const foot = h("p", { class: "note" },
      `Takeoff ground: ${tg == null ? "missing" : `${tg.toFixed(1)} m above sea level`}. ⛰ = terrain spot.${above ? " ▲ = spot added over rising treetops." : ""}`,
      r.length > MAX_ROWS ? ` First ${MAX_ROWS} of ${r.length.toLocaleString("en-US")} spots shown.` : "");
    this.tableWrap.replaceChildren(table, foot);
  }

  private renderBoundary(c: Computed): void {
    const b = this.store.plan.settings.reviewBoundary ?? null;
    this.bChk.checked = !!b;
    this.bFt.disabled = !b;
    this.pickBtn.disabled = !b;
    if (b && document.activeElement !== this.bFt) this.bFt.value = entryText("len", b.radiusM);
    if (!b && document.activeElement !== this.bFt) this.bFt.value = "";
    this.bUnit.textContent = entryUnit("len");
    this.bM.textContent = b ? `= ${b.radiusM.toFixed(2)} m (${mToFt(b.radiusM).toFixed(1)} ft)` : "";
    this.bCentre.textContent = b ? `Centre ${b.center.lat.toFixed(6)}, ${b.center.lon.toFixed(6)}` : "Off. Turn it on to check how far the route goes from a centre point.";
    const res = c.boundary;
    this.bResult.replaceChildren();
    if (b && res) {
      const out = res.outsideLegs.length > 0 || res.takeoffOutside;
      this.bResult.className = out ? "hc-boundary-out" : "";
      this.bResult.append(h("div", {}, `Furthest planned point: ${res.maxM.toFixed(2)} m (${mToFt(res.maxM).toFixed(1)} ft) from the centre. `,
        out ? `Outside the boundary on ${res.outsideLegs.length} leg${res.outsideLegs.length === 1 ? "" : "s"} (red on the map).` : "Inside the boundary."));
    }
    this.renderMap(c);
  }

  private renderMap(c: Computed): void {
    const map = this.view.map;
    const go = () => {
      const b = this.store.plan.settings.reviewBoundary ?? null;
      const res = c.boundary;
      const ring: FeatureCollection = { type: "FeatureCollection", features: [] };
      const out: FeatureCollection = { type: "FeatureCollection", features: [] };
      if (b) {
        const bad = !!res && (res.outsideLegs.length > 0 || res.takeoffOutside);
        ring.features.push({ type: "Feature", properties: { out: bad }, geometry: { type: "LineString", coordinates: circleRing(b.center, b.radiusM).map((q) => [q.lon, q.lat]) } });
        ring.features.push({ type: "Feature", properties: {}, geometry: { type: "Point", coordinates: [b.center.lon, b.center.lat] } });
        for (const l of res?.outsideLegs ?? []) for (const seg of l.outside) {
          out.features.push({ type: "Feature", properties: { leg: l.toIndex }, geometry: { type: "LineString", coordinates: seg.map((q) => [q.lon, q.lat]) } } as Feature);
        }
      }
      (map.getSource("boundary") as GeoJSONSource | undefined)?.setData(ring);
      (map.getSource("boundary-out") as GeoJSONSource | undefined)?.setData(out);
    };
    if (map.isStyleLoaded() && map.getSource("boundary")) go(); else void this.view.ready.then(go);
  }
}
