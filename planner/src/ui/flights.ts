// File › Past flights…: flight tracks saved on the phone (Flight log › Save track), drawn on the map by how strong the
// radio link really was, with DJI's own link warnings. The 3D view's Signal range tab sets them against the estimate and
// tunes it ([setComparison] brings its results back here). Nothing here talks to a drone; the files are read only.
import "./flights.css";
import type { GeoJSONSource } from "maplibre-gl";
import type { MapView } from "./map";
import type { LatLon } from "../core/types";
import { btn, h } from "./dom";
import { fmtEntry } from "./units";
import { djiReports, parseFlightLog, linkQuality, thin, type FlightLog } from "../core/flights/log";
import type { Sample, Spot } from "../core/flights/calibrate";

export interface FlightsDeps {
  view: MapView;
  host: HTMLElement;
  pickCsv(): Promise<{ name: string; data: Uint8Array } | null>;
  /** Opens the 3D view, where the flights are set against the signal estimate. */
  open3d(): void;
  toast(text: string, ms?: number): void;
}

type ColourBy = "real" | "estimate" | "diff";
const SRC = "past-flights", SPOTS = "past-flight-spots", PILOTS = "past-flight-pilots";
const fmtTime = (ms: number) => new Date(ms).toLocaleString("en-US", { month: "short", day: "numeric", year: "numeric", hour: "numeric", minute: "2-digit" });
const mins = (ms: number) => `${Math.max(1, Math.round(ms / 60000))} min`;

export class FlightsPanel {
  private flights: FlightLog[] = [];
  private ss: Sample[] = [];
  private spots: Spot[] = [];
  private colourBy: ColourBy = "real";
  /** Called whenever the list of flights changes (the 3D view redraws them). */
  onChange: () => void = () => {};
  private readonly el: HTMLElement;
  private readonly body: HTMLElement;

  constructor(private readonly d: FlightsDeps) {
    this.body = h("div", { class: "fl-body" });
    const close = btn("✕", () => this.close(), "icon fl-close", "Close (the flights stay loaded)");
    close.setAttribute("aria-label", "Close");
    this.el = h("aside", { class: "fl-panel", id: "flights-panel", hidden: true, "aria-label": "Past flights" },
      h("header", {}, h("h2", {}, "Past flights"), close), this.body);
    d.host.append(this.el);
  }

  get visible(): boolean { return !this.el.hidden; }
  open(): void { this.el.hidden = false; this.render(); this.draw(); }
  close(): void { this.el.hidden = true; this.setLayers(false); }

  async pick(): Promise<void> {
    const f = await this.d.pickCsv();
    if (f) await this.add(f.name, new TextDecoder().decode(f.data));
  }

  /** Adds a flight track (from Add flight… or File › Open / Import of a track CSV). */
  async add(name: string, text: string): Promise<void> {
    let f: FlightLog;
    try { f = parseFlightLog(text, name); } catch (e) { window.alert((e as Error).message); return; }
    if (this.flights.some((x) => x.name === f.name && x.startMs === f.startMs)) { this.d.toast(`${name} is already loaded.`); this.open(); return; }
    this.flights.push(f);
    this.ss = []; this.spots = [];
    this.open();
    this.d.view.fitPoints([f.pilot, ...f.points.map((p) => ({ lat: p.lat, lon: p.lon }))], 18, 440);
    this.onChange();
  }

  get all(): FlightLog[] { return this.flights; }

  /** The 3D view's comparison: each sample with its estimate, and the possible interference it found. */
  setComparison(ss: Sample[], spots: Spot[]): void {
    this.ss = ss; this.spots = spots;
    if (!ss.length && this.colourBy !== "real") this.colourBy = "real";
    this.render(); this.draw();
  }

  private remove(f: FlightLog): void {
    this.flights = this.flights.filter((x) => x !== f);
    this.ss = []; this.spots = [];
    this.render(); this.draw(); this.onChange();
  }

  private render(): void {
    const kids: HTMLElement[] = [];
    kids.push(h("div", { class: "fl-row" },
      btn("Add flight…", () => void this.pick(), "outline", "Open a track saved on the phone: Menu › Records › Flight log › a flight › Save track (a _v2.csv file)"),
      this.flights.length ? btn("Remove all", () => { this.flights = []; this.ss = []; this.spots = []; this.render(); this.draw(); this.onChange(); }, "quiet") : null));
    if (!this.flights.length) {
      kids.push(h("p", { class: "note" }, "On the phone: Menu › Records › Flight log › a flight › Save track. Copy the _v2.csv file to this PC and add it here. Each flight is drawn on the map, coloured by how strong the radio link really was, and set against the signal estimate."));
      this.body.replaceChildren(...kids);
      return;
    }
    const list = h("ul", { class: "fl-list" });
    for (const f of this.flights) {
      const q = f.points.map(linkQuality).filter((v): v is number => v != null);
      const far = Math.max(...f.points.map((p) => distance(f.pilot, p)));
      const x = btn("✕", () => this.remove(f), "icon", `Remove ${f.name}`);
      list.append(h("li", {},
        h("div", { class: "fl-name" }, h("b", {}, fmtTime(f.startMs)), x),
        h("div", { class: "note" }, `${f.drone} · ${mins(f.endMs - f.startMs)} · out to ${fmtEntry("len", far)} · weakest link ${q.length ? Math.min(...q) : "not recorded"}${f.band ? ` · ${f.band}` : ""}`),
        h("div", { class: "note fl-src" }, `${f.name}. Remote position from ${f.pilotFrom === "phone" ? "the phone's GPS" : f.pilotFrom}.`),
        ...f.notes.map((n) => h("div", { class: "note fl-warn" }, n))));
    }
    kids.push(list);

    const sel = h("select", { id: "fl-colour", "aria-label": "Colour the flights by" });
    for (const [v, t] of [["real", "Real link quality"], ["estimate", "Estimate"], ["diff", "Real minus estimate"]] as const) {
      const o = h("option", { value: v }, t);
      if (!this.ss.length && v !== "real") o.disabled = true;
      sel.append(o);
    }
    sel.value = this.colourBy;
    sel.addEventListener("change", () => { this.colourBy = sel.value as ColourBy; this.draw(); this.render(); });
    kids.push(h("label", { class: "fl-row" }, "Colour by ", sel), this.legend());

    kids.push(this.djiBox());
    kids.push(h("h3", {}, "Against the estimate"));
    kids.push(h("p", { class: "note" }, this.ss.length
      ? "Compared in the 3D view: colour by Estimate or Real minus estimate to see where they differ."
      : "The 3D view's Signal range tab sets these flights against the signal estimate (ground, trees, buildings, towers, distance), tunes the estimate to them and marks possible interference."));
    kids.push(h("div", { class: "fl-row" }, btn("Compare in 3D view", () => this.d.open3d(), "primary", "Open the 3D view; its Signal range tab compares these flights with the estimate")));
    if (this.ss.length) kids.push(this.spotsBox());
    this.body.replaceChildren(...kids);
  }

  private djiBox(): HTMLElement {
    const box = h("section", { class: "fl-spots" }, h("h3", {}, "What DJI reported"));
    const rs = this.flights.flatMap((f) => djiReports(f).map((r) => ({ f, r })));
    if (!rs.length) {
      const any = this.flights.some((f) => f.points.some((p) => p.interferenceDbm != null || p.videoMbps != null));
      box.append(h("p", { class: "note" }, any ? "No link warnings from DJI on these flights." : "These files have no DJI link warnings or interference figures (older tracks, or the drone didn't send them)."));
      return box;
    }
    const ul = h("ul", { class: "fl-list" });
    for (const { r } of rs.slice(0, 12)) ul.append(h("li", {},
      h("div", { class: "fl-name" }, h("b", {}, r.warnings.map(warn).join(", ")), btn("Show", () => this.d.view.flyTo(r.at, 17), "quiet")),
      h("div", { class: "note" }, `${fmtTime(r.startMs)}, ${Math.max(1, Math.round((r.endMs - r.startMs) / 1000))} s${r.strongestDbm != null ? `. Strongest interference heard ${r.strongestDbm} dBm${r.mhz != null ? ` at ${Math.round(r.mhz)} MHz` : ""}` : ""}.`)));
    box.append(ul);
    return box;
  }

  private spotsBox(): HTMLElement {
    const box = h("section", { class: "fl-spots" }, h("h3", {}, "Possible interference"));
    if (!this.spots.length) {
      box.append(h("p", { class: "note" }, "None: the real link never stayed 20 or more points below the estimate for 3 seconds."));
      return box;
    }
    box.append(h("p", { class: "note" }, "Stretches where the real link stayed 20 or more points below the estimate for 3 seconds or longer. Look for Wi-Fi, cell towers, power lines or radio masts nearby. A wrong ground or tree height, or something between you and the drone, looks the same."));
    const ul = h("ul", { class: "fl-list" });
    for (const s of this.spots.slice(0, 12)) {
      const dji = [s.strongestInterferenceDbm != null && s.strongestInterferenceDbm > -85 ? `DJI heard ${s.strongestInterferenceDbm} dBm${s.interferenceMhz != null ? ` at ${Math.round(s.interferenceMhz)} MHz` : ""}` : null,
        s.warnings.length ? `DJI warned: ${s.warnings.map(warn).join(", ")}` : null].filter(Boolean).join(". ");
      ul.append(h("li", {},
        h("div", { class: "fl-name" }, h("b", {}, `${Math.round(s.worstDrop)} points below the estimate`), btn("Show", () => this.d.view.flyTo(s.at, 17), "quiet")),
        h("div", { class: "note" }, `${fmtTime(s.startMs)}, ${Math.max(1, Math.round((s.endMs - s.startMs) / 1000))} s, ${fmtEntry("len", s.distanceFromPilotM)} from you.${dji ? ` ${dji}.` : ""}`)));
    }
    box.append(ul);
    return box;
  }

  private legend(): HTMLElement {
    const [lo, hi] = this.colourBy === "diff" ? ["40 worse", "as estimated or better"] : ["0 (lost)", "100 (full)"];
    return h("div", { class: `fl-legend ${this.colourBy === "diff" ? "diff" : ""}` }, h("span", {}, lo), h("i", {}), h("span", {}, hi));
  }

  // ---- map

  private draw(): void {
    if (!this.visible) return;
    const map = this.d.view.map;
    const est = new Map<string, Sample>();
    for (const s of this.ss) est.set(`${s.flight}|${s.p.t}`, s);
    const features: GeoJSON.Feature[] = [];
    for (const f of this.flights) {
      const ps = thin(f.points, 1000);
      for (let i = 1; i < ps.length; i++) {
        const a = ps[i - 1], b = ps[i];
        const s = est.get(`${f.name}|${a.t}`);
        const v = this.colourBy === "real" ? linkQuality(a) : this.colourBy === "estimate" ? s?.estimate ?? null : s && s.estimate != null ? Math.min(0, Math.max(-40, s.measured - s.estimate)) : null;
        features.push({ type: "Feature", properties: { v: v ?? -999 }, geometry: { type: "LineString", coordinates: [[a.lon, a.lat], [b.lon, b.lat]] } });
      }
    }
    const spots: GeoJSON.Feature[] = this.spots.map((s) => ({ type: "Feature", properties: { drop: Math.round(s.worstDrop) }, geometry: { type: "Point", coordinates: [s.at.lon, s.at.lat] } }));
    const pilots: GeoJSON.Feature[] = this.flights.map((f) => ({ type: "Feature", properties: {}, geometry: { type: "Point", coordinates: [f.pilot.lon, f.pilot.lat] } }));
    const set = (id: string, fs: GeoJSON.Feature[]) => {
      const data: GeoJSON.FeatureCollection = { type: "FeatureCollection", features: fs };
      const src = map.getSource(id) as GeoJSONSource | undefined;
      if (src) src.setData(data); else map.addSource(id, { type: "geojson", data });
    };
    const go = () => {
      set(SRC, features); set(SPOTS, spots); set(PILOTS, pilots);
      const colour = this.colourBy === "diff"
        ? ["case", ["==", ["get", "v"], -999], "#7A8183", ["interpolate", ["linear"], ["get", "v"], -40, "#FF6460", -20, "#FFC15C", -5, "#86A29D", 0, "#86A29D"]]
        : ["case", ["==", ["get", "v"], -999], "#7A8183", ["interpolate", ["linear"], ["get", "v"], 0, "#FF6460", 40, "#FF6460", 60, "#FFC15C", 80, "#B9C1BD", 95, "#86A29D"]];
      if (!map.getLayer(SRC)) {
        map.addLayer({ id: SRC + "-casing", type: "line", source: SRC, paint: { "line-color": "#06141d", "line-width": 7 }, layout: { "line-cap": "round", "line-join": "round" } });
        map.addLayer({ id: SRC, type: "line", source: SRC, paint: { "line-width": 4 }, layout: { "line-cap": "round", "line-join": "round" } });
        map.addLayer({ id: SPOTS, type: "circle", source: SPOTS, paint: { "circle-radius": 9, "circle-color": "rgba(255,59,59,0.25)", "circle-stroke-color": "#FF6460", "circle-stroke-width": 2.5 } });
        map.addLayer({ id: PILOTS, type: "circle", source: PILOTS, paint: { "circle-radius": 6, "circle-color": "#ffffff", "circle-stroke-color": "#06141d", "circle-stroke-width": 2 } });
      }
      map.setPaintProperty(SRC, "line-color", colour as never);
      this.setLayers(true);
    };
    if (map.isStyleLoaded()) go(); else map.once("idle", go);
  }

  private setLayers(on: boolean): void {
    const map = this.d.view.map;
    for (const id of [SRC + "-casing", SRC, SPOTS, PILOTS]) if (map.getLayer(id)) map.setLayoutProperty(id, "visibility", on ? "visible" : "none");
  }
}

function distance(a: LatLon, b: LatLon): number {
  const k = Math.PI / 180, x = (b.lon - a.lon) * k * Math.cos(((a.lat + b.lat) / 2) * k), y = (b.lat - a.lat) * k;
  return Math.hypot(x, y) * 6371008.8;
}
const warn = (w: string) => w.toLowerCase().replace(/_/g, " ");
