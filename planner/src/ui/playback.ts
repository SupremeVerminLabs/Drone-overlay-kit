// Playback in the height profile's header (pack 07): Play, playback rate and pace (app pace or smooth preview), a scrub
// bar under the header and live numbers in the profile's footer. Plays the route as the drone app would fly it (or at
// the planned speed), with a drone marker and the camera's ground footprint. Purely visual: it never talks to a drone.
import maplibregl from "maplibre-gl";
import type { DroneKind, ElevationFn, LatLon, RouteWaypoint } from "../core/types";
import { buildTimeline, cameraFootprint, stateAt, type Pace, type SimState, type Timeline } from "../core/simulate";
import { APP_SECONDS_PER_WAYPOINT, SECONDS_PER_PHOTO } from "../core/estimate";
import { APP_HORIZONTAL_MPS, APP_VERTICAL_MPS } from "../core/legTiming";
import { fromLocal } from "../core/geo";
import type { MapView } from "./map";
import { btn, h } from "./dom";
import { fmtClockShort, fmtEntry, fmtSpeed } from "./units";
import { icon } from "./icons";
import { SticksView } from "./sticksView";

const SPEEDS = [1, 2, 5, 10, 30, 60];

function clock(s: number): string {
  const t = Math.max(0, Math.round(s));
  const hh = Math.floor(t / 3600), mm = Math.floor((t % 3600) / 60), ss = t % 60;
  return hh ? `${hh}:${String(mm).padStart(2, "0")}:${String(ss).padStart(2, "0")}` : `${mm}:${String(ss).padStart(2, "0")}`;
}
const both = (m: number) => fmtEntry("len", m);

export class Playback {
  private route: RouteWaypoint[] = [];
  private takeoff: LatLon | null = null;
  private drone: DroneKind = "MAVIC_AIR_2";
  private elev: ElevationFn | null = null;
  private pace: Pace = "app";
  private tl: Timeline = buildTimeline([], null, "MAVIC_AIR_2", "app");
  private t = 0;
  private speed = 10;
  private playing = false;
  /** The marker and footprint show once the user has played or scrubbed, until Stop. */
  private shown = false;
  private lastFrame = 0;
  private raf = 0;
  private marker: maplibregl.Marker | null = null;
  private arrow: HTMLElement | null = null;
  /** The remote with its sticks moving, shown beside the map while the preview plays (Q6). */
  private sticks: SticksView | null = null;

  private playBtn: HTMLButtonElement;
  private scrub: HTMLInputElement;
  private readout: HTMLElement;
  private paceSel: HTMLSelectElement;

  constructor(private readonly root: HTMLElement, private readonly view: MapView, controls: HTMLElement = root, readout?: HTMLElement) {
    this.playBtn = btn("Play", () => this.toggle(), "outline", "Play the route on the map (a preview only: nothing is sent to a drone)");
    this.playBtn.id = "pb-play";
    const stop = btn("", () => this.stop(), "icon-btn boxed", "Stop and hide the preview");
    stop.append(icon("stop", 18));
    stop.setAttribute("aria-label", "Stop preview");
    stop.id = "pb-stop";
    this.scrub = h("input", { type: "range", min: 0, max: 1000, step: 1, value: 0, id: "pb-scrub", "aria-label": "Playback position" });
    this.scrub.addEventListener("input", () => {
      this.shown = true;
      this.t = (Number(this.scrub.value) / 1000) * this.tl.totalS;
      this.render();
    });
    const speedSel = h("select", { id: "pb-speed", title: "Playback rate", "aria-label": "Playback rate" });
    for (const s of SPEEDS) speedSel.append(h("option", { value: s }, `${s}×`));
    speedSel.value = String(this.speed);
    speedSel.addEventListener("change", () => { this.speed = Number(speedSel.value) || 1; });
    this.paceSel = h("select", { id: "pb-pace", title: "How the timing is worked out", "aria-label": "Pace" });
    this.paceSel.append(h("option", { value: "app" }, "App pace"), h("option", { value: "planned" }, "Smooth preview"));
    this.paceSel.addEventListener("change", () => {
      const frac = this.tl.totalS > 0 ? this.t / this.tl.totalS : 0;
      this.pace = this.paceSel.value === "planned" ? "planned" : "app";
      this.rebuild();
      this.t = frac * this.tl.totalS;
      this.render();
    });
    this.paceSel.title = `App pace: each leg at its planned speed up to ${fmtSpeed(APP_HORIZONTAL_MPS)} across and up to ${fmtSpeed(APP_VERTICAL_MPS)} up or down, with time to speed up and brake, then ${APP_SECONDS_PER_WAYPOINT} s at each stop plus hovers. Smooth preview: each leg at its planned speed, ${SECONDS_PER_PHOTO} s per photo plus hovers. Both end at the last spot.`;
    this.readout = readout ?? h("span", { class: "pb-readout", id: "pb-readout" });
    if (controls === root) {
      root.replaceChildren(h("div", { class: "pb-row" }, this.playBtn, stop, this.scrub, speedSel, this.paceSel), this.readout);
    } else {
      controls.replaceChildren(this.playBtn, stop, speedSel, this.paceSel);
      root.replaceChildren(this.scrub);
    }
    const sv = document.getElementById("stick-view");
    if (sv) this.sticks = new SticksView(sv);
    this.render();
  }

  /** New route (after any change). Keeps the playback position where it can. */
  update(route: RouteWaypoint[], takeoff: LatLon | null, drone: DroneKind, elev: ElevationFn | null): void {
    this.route = route;
    this.takeoff = takeoff;
    this.drone = drone;
    this.elev = elev;
    this.sticks?.setDrone(drone);
    this.rebuild();
    this.render();
  }

  private rebuild(): void {
    this.tl = buildTimeline(this.route, this.takeoff, this.drone, this.pace);
    this.t = Math.min(this.t, this.tl.totalS);
    // Both times show while the pace list is open.
    const other = buildTimeline(this.route, this.takeoff, this.drone, this.pace === "app" ? "planned" : "app");
    const app = this.pace === "app" ? this.tl.totalS : other.totalS, smooth = this.pace === "app" ? other.totalS : this.tl.totalS;
    const [a, b] = [...this.paceSel.options];
    if (a) a.textContent = this.route.length ? `App pace · ${fmtClockShort(app)}` : "App pace";
    if (b) b.textContent = this.route.length ? `Smooth preview · ${fmtClockShort(smooth)}` : "Smooth preview";
  }

  private toggle(): void {
    if (this.tl.totalS <= 0) return;
    if (this.playing) { this.pause(); return; }
    if (this.t >= this.tl.totalS) this.t = 0;
    this.playing = true;
    this.shown = true;
    this.lastFrame = performance.now();
    this.raf = requestAnimationFrame((now) => this.frame(now));
    this.render();
  }

  private pause(): void {
    this.playing = false;
    cancelAnimationFrame(this.raf);
    this.render();
  }

  private stop(): void {
    this.playing = false;
    cancelAnimationFrame(this.raf);
    this.t = 0;
    this.shown = false;
    this.render();
  }

  private frame(now: number): void {
    if (!this.playing) return;
    const dt = Math.min(0.25, (now - this.lastFrame) / 1000); // a stalled frame doesn't jump far
    this.lastFrame = now;
    this.t += dt * this.speed;
    if (this.t >= this.tl.totalS) { this.t = this.tl.totalS; this.playing = false; }
    this.render();
    if (this.playing) this.raf = requestAnimationFrame((n) => this.frame(n));
  }

  private render(): void {
    const tl = this.tl;
    const empty = tl.totalS <= 0;
    this.playBtn.disabled = empty;
    this.scrub.disabled = empty;
    this.playBtn.replaceChildren(icon(this.playing ? "hold" : "play", 18), this.playing ? "Pause" : "Play");
    if (document.activeElement !== this.scrub) this.scrub.value = String(empty ? 0 : Math.round((this.t / tl.totalS) * 1000));
    if (empty) {
      this.readout.textContent = "Preview only · add a shape to play it";
      this.hideMap();
      this.sticks?.show(false);
      return;
    }
    const s = stateAt(tl, this.t);
    this.root.dataset.t = s.t.toFixed(2);
    this.root.dataset.lat = s.pos.lat.toFixed(7);
    this.root.dataset.lon = s.pos.lon.toFixed(7);
    this.root.dataset.alt = s.altM.toFixed(2);
    this.readout.replaceChildren(...this.readoutParts(s));
    if (this.shown) this.showMap(s); else this.hideMap();
    this.sticks?.show(this.shown);
    if (this.shown) this.sticks?.render(tl, this.t);
  }

  private ground(p: LatLon): number | null {
    const g = this.elev ? this.elev(p) : null;
    return g != null && Number.isFinite(g) ? g : null;
  }

  /** Height above the ground under the drone, or null when the ground isn't known. */
  private agl(s: SimState): number | null {
    const tg = this.takeoff ? this.ground(this.takeoff) : null;
    const g = this.ground(s.pos);
    return tg != null && g != null ? tg + s.altM - g : null;
  }

  private readoutParts(s: SimState): (string | Node)[] {
    const clockText = `${clock(s.t)} / ${clock(s.totalS)}`;
    if (!this.shown) return [h("span", { class: "note" }, "Preview only"), " · ", clockText];
    const total = this.tl.spots;
    const where = s.phase === "done" ? `Finished at spot ${total}` : s.phase === "spot" ? `At spot ${s.spot + 1} of ${total}` : `To spot ${s.spot + 1} of ${total}`;
    const agl = this.agl(s);
    const batt = s.batteryUsed * 100;
    const parts: (string | Node)[] = [
      where, " · ",
      agl != null ? `${both(agl)} above ground` : `${both(s.altM)} above launch`, " · ",
      h("span", { class: batt > 100 ? "bad" : "" }, `battery ${Math.round(batt)}%`),
    ];
    if (s.hoverLeftS > 0) parts.push(" · ", `hovering ${Math.ceil(s.hoverLeftS)} s`);
    parts.push(" · ", h("span", { class: "note" }, "Preview only"), " · ", clockText, ` (${clock(s.remainingS)} left)`);
    return parts;
  }

  private showMap(s: SimState): void {
    if (!this.marker) {
      const el = h("div", { class: "sim-drone", title: "Playback position (preview only)" });
      this.arrow = h("div", { class: "sim-arrow" });
      el.append(this.arrow);
      this.marker = new maplibregl.Marker({ element: el, rotationAlignment: "map" }).setLngLat([s.pos.lon, s.pos.lat]).addTo(this.view.map);
    }
    this.marker.setLngLat([s.pos.lon, s.pos.lat]);
    this.marker.setRotation(s.headingDeg);
    const agl = this.agl(s) ?? s.altM;
    const fp = cameraFootprint(agl, s.gimbalPitchDeg, s.headingDeg, this.drone, Math.max(100, agl * 6));
    this.view.renderSim(fp.corners.map((c) => fromLocal(s.pos, c)), fp.clipped);
  }

  private hideMap(): void {
    if (this.marker) { this.marker.remove(); this.marker = null; this.arrow = null; }
    this.view.renderSim(null);
  }
}
