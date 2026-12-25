// Mission summary (always visible) and the warnings list with the airspace disclaimer.
import type { Warning } from "../core/types";
import { DISCLAIMER } from "../core/airspace";
import { ELEVATION_SOURCE } from "../core/elevation";
import { BATTERY_BUDGET_SHARE } from "../core/estimate";
import type { Computed } from "./compute";
import { fmtDistance, fmtDuration, fmtHeight } from "./units";
import { btn, h, tip } from "./dom";

const B4UFLY = "https://www.faa.gov/uas/getting_started/b4ufly";

export class Summary {
  private stats: Record<string, HTMLElement> = {};
  private bar = h("div", { class: "bar-fill" });
  private barText = h("span", { class: "bar-text" });
  private warnBadge = h("button", { type: "button", class: "warn-badge" });
  private list = h("ul", { class: "warnings" });
  private terrainEl = h("div", { class: "status-line" });
  private airEl = h("div", { class: "status-line" });
  onWarningClick: (w: Warning) => void = () => {};
  /** Turn an obstacle override on (fly near it anyway) or off. */
  onObstacleOverride: (obstacleId: string, on: boolean) => void = () => {};
  /** A warning's own button (see Warning.action). */
  onWarningAction: (action: NonNullable<Warning["action"]>) => void = () => {};
  /** Raise a shape so it clears an obstacle. */
  onRaiseItem: (itemIndex: number, aglM: number) => void = () => {};
  private obstacleEl = h("div", { class: "status-line small" });

  constructor(summaryRoot: HTMLElement, warningsRoot: HTMLElement) {
    const grid = h("dl", { class: "summary-grid" });
    const add = (key: string, label: string, hint?: string) => {
      const dd = h("dd", {}, "–");
      this.stats[key] = dd;
      grid.append(h("dt", {}, label, hint ? tip(hint) : null), dd);
    };
    add("wps", "Waypoints");
    add("photos", "Photos");
    add("dist", "Distance");
    add("app", "Drone app time", "Flying it one reviewed leg at a time, as the drone app does today.");
    add("smooth", "Smooth flight time", "If the drone flew the whole route in one go at the planned speed, including climb, photos and the trip back.");
    add("high", "Highest point", "Highest spot above the takeoff point (what the drone's altimeter shows).");
    const battery = h("div", { class: "battery" },
      h("div", { class: "bar", title: `Share of one battery's planning budget (${Math.round(BATTERY_BUDGET_SHARE * 100)}% of rated flight time, keeping a ${Math.round((1 - BATTERY_BUDGET_SHARE) * 100)}% reserve)` }, this.bar),
      this.barText,
    );
    this.warnBadge.addEventListener("click", () => warningsRoot.scrollIntoView({ behavior: "smooth", block: "start" }));
    summaryRoot.replaceChildren(h("div", { class: "summary-head" }, h("h3", {}, "Mission summary"), this.warnBadge), grid, battery);

    const disclaimer = h("p", { class: "disclaimer" }, DISCLAIMER, " ");
    disclaimer.append(btn("Open B4UFLY info", () => void this.openB4ufly(), "link"));
    warningsRoot.replaceChildren(
      h("h3", {}, "Warnings"),
      this.list,
      this.airEl,
      this.obstacleEl,
      disclaimer,
      this.terrainEl,
      h("div", { class: "status-line small" }, `Ground heights: ${ELEVATION_SOURCE}`),
    );
  }

  private async openB4ufly(): Promise<void> {
    if (window.planner) await window.planner.openExternal(B4UFLY);
    else window.open(B4UFLY, "_blank", "noopener");
  }

  update(c: Computed): void {
    const s = this.stats;
    s.wps.textContent = c.route.length.toLocaleString("en-US");
    s.photos.textContent = c.est.photos.toLocaleString("en-US");
    s.dist.textContent = fmtDistance(c.est.distanceM);
    s.app.textContent = fmtDuration(c.est.appTimeS);
    s.smooth.textContent = fmtDuration(c.est.continuousTimeS);
    const high = c.route.reduce((m, w) => Math.max(m, w.altM), -Infinity);
    s.high.textContent = c.route.length ? `${fmtHeight(high)} above takeoff` : "–";

    const frac = c.route.length ? c.est.batteryFraction : 0;
    this.bar.style.width = `${Math.min(100, frac * 100)}%`;
    this.bar.className = `bar-fill ${frac > 1 ? "over" : frac > 0.8 ? "near" : "ok"}`;
    this.barText.textContent = c.route.length
      ? `${c.est.batteries} batter${c.est.batteries === 1 ? "y" : "ies"} · ${Math.round(frac * 100)}% of one battery`
      : "Batteries: –";

    this.terrainEl.textContent = c.heights.text;
    this.terrainEl.classList.toggle("bad", c.heights.state === "unavailable" || c.heights.state === "incomplete");

    const danger = c.warnings.filter((w) => w.level === "danger").length;
    const caution = c.warnings.filter((w) => w.level === "caution").length;
    this.warnBadge.textContent = danger ? `⚠ ${danger} problem${danger === 1 ? "" : "s"}` : caution ? `${caution} to check` : "✓ No problems found";
    this.warnBadge.className = `warn-badge ${danger ? "danger" : caution ? "caution" : "ok"}`;

    this.list.replaceChildren();
    if (c.warnings.length === 0) this.list.append(h("li", { class: "ok" }, "No warnings found. This is a planning check, not a guarantee: look over the site yourself."));
    for (const w of c.warnings) {
      const li = h("li", { class: `${w.level}${w.waypoint !== undefined ? " clickable" : ""}`, title: w.waypoint !== undefined ? "Click to show it on the map" : "" }, w.text);
      if (w.waypoint !== undefined) li.addEventListener("click", () => this.onWarningClick(w));
      if (w.action === "launchRelative") {
        const row = h("div", { class: "warn-actions" });
        row.append(btn("Plan heights relative to launch instead", () => this.onWarningAction("launchRelative"), "small",
          "Turns terrain follow off and recomputes the whole route: every height is then measured from the takeoff point, not the ground. Hills between spots are not allowed for."));
        row.addEventListener("click", (e) => e.stopPropagation());
        li.append(row);
      }
      const ow = w as Warning & { obstacleId?: string; raiseToM?: number; raiseRef?: "ground" | "takeoff"; itemIndex?: number };
      if (ow.obstacleId) {
        const row = h("div", { class: "warn-actions" });
        const stop = (fn: () => void) => () => { fn(); };
        if (w.level === "info") {
          row.append(btn("Undo override", stop(() => this.onObstacleOverride(ow.obstacleId!, false)), "small"));
        } else {
          const need = ow.raiseToM;
          if (need != null && ow.itemIndex !== undefined && need <= 120) {
            const m = Math.max(1, Math.ceil(need));
            const ref = ow.raiseRef === "takeoff" ? " above takeoff" : "";
            row.append(btn(`Raise shape to ${m} m (${Math.round(m * 3.28084)} ft)${ref}`, stop(() => this.onRaiseItem(ow.itemIndex!, m)), "small",
              ow.raiseRef === "takeoff"
                ? "Heights are measured from the takeoff point here (terrain follow off or ground heights missing). Sets this shape's height above takeoff so it clears the obstacle by the clearance you set."
                : "Sets this shape's height above the ground so the whole shape clears the obstacle by the clearance you set."));
          }
          row.append(btn("Override", stop(() => this.onObstacleOverride(ow.obstacleId!, true)), "small danger",
            "Fly near this obstacle anyway. Only do this if you've checked it yourself (it may be gone, lower, or you'll fly it by hand)."));
        }
        row.addEventListener("click", (e) => e.stopPropagation());
        li.append(row);
      }
      this.list.append(li);
    }
  }

  setTerrainStatus(text: string): void { this.terrainEl.textContent = text; }
  setObstacleStatus(text: string, failed: boolean): void {
    this.obstacleEl.textContent = text;
    this.obstacleEl.classList.toggle("bad", failed);
  }
  setAirspaceStatus(text: string, failed: boolean): void {
    this.airEl.textContent = text;
    this.airEl.classList.toggle("bad", failed);
  }
}
