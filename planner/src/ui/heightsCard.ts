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

    this.renderTable(c);
    this.renderBoundary(c);
  }

  private renderTable(c: Computed): void {
    const r = c.route;
    this.tableSummary.textContent = `Spot heights (${r.length.toLocaleString("en-US")})`;
    if (!r.length) { this.tableWrap.replaceChildren(h("p", { class: "note" }, "No spots yet.")); return; }
    const tg = c.takeoffGroundM;
    const head = h("tr", {}, h("th", {}, "Spot"), h("th", { title: "Planned height above the ground under the spot" }, "Target AGL"),
      h("th", { title: "Height above the takeoff point: what the drone flies (altM in the file)" }, "Above launch"),
      h("th", { title: "Ground height above sea level from the elevation tiles" }, "Ground MSL"),
      h("th", { title: "What 'above launch' was worked out from" }, "From"));
    const rows = r.slice(0, MAX_ROWS).map((w) => h("tr", {},
      h("td", {}, `${w.index + 1}${w.added === "terrain" ? " ⛰" : w.added === "climb" ? " ⇡" : ""}`),
      h("td", {}, `${w.aglM.toFixed(1)} m`),
      h("td", {}, `${w.altM.toFixed(1)} m`),
      h("td", { class: w.groundM == null ? "missing" : "" }, w.groundM == null ? "missing" : `${w.groundM.toFixed(1)} m`),
      h("td", { title: w.heightRef === "terrain" ? "ground here - ground at takeoff + target" : "target height, measured from the takeoff point" }, w.heightRef === "terrain" ? "ground" : "launch"),
    ));
    const table = h("table", { class: "hc-table" }, h("thead", {}, head), h("tbody", {}, ...rows));
    const foot = h("p", { class: "note" },
      `Takeoff ground: ${tg == null ? "missing" : `${tg.toFixed(1)} m above sea level`}. ⛰ = terrain spot.`,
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
