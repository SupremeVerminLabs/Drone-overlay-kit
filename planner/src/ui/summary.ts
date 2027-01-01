// Mission summary (always on top of the left column, pack 07) and the Checks tab's warnings list with the airspace disclaimer.
import type { Warning } from "../core/types";
import { DISCLAIMER } from "../core/airspace";
import { ELEVATION_SOURCE } from "../core/elevation";
import { BATTERY_BUDGET_SHARE } from "../core/estimate";
import type { Computed } from "./compute";
import { fmtClockShort, fmtDistance, fmtDuration, fmtEntry, fmtShortDistance } from "./units";
import { countIssues } from "../core/checks";
import { icon } from "./icons";
import { btn, h } from "./dom";

const B4UFLY = "https://www.faa.gov/uas/getting_started/b4ufly";

export class Summary {
  private stats: Record<string, HTMLElement> = {};
  private flagBadge = h("button", { type: "button", class: "flag-badge", id: "flag-badge", title: "Show the checks" });
  private list = h("ul", { class: "warnings" });
  private terrainEl = h("div", { class: "status-line" });
  private airEl = h("div", { class: "status-line" });
  onWarningClick: (w: Warning) => void = () => {};
  /** The flags badge: open the Checks tab. */
  onBadgeClick: () => void = () => {};
  /** Turn an obstacle override on (fly near it anyway) or off. */
  onObstacleOverride: (obstacleId: string, on: boolean) => void = () => {};
  /** The pilot typed (or cleared) their reason for an override. */
  onOverrideReason: (obstacleId: string, text: string) => void = () => {};
  /** The saved reason for an override, or "". */
  overrideReason: (obstacleId: string) => string = () => "";
  /** A warning's own button (see Warning.action). */
  onWarningAction: (action: NonNullable<Warning["action"]>) => void = () => {};
  /** Raise a shape so it clears an obstacle. */
  onRaiseItem: (itemIndex: number, aglM: number) => void = () => {};
  private obstacleEl = h("div", { class: "status-line small" });
  /** Above-obstacles mode: where the obstacle heights came from and how much is unknown (hidden in ground mode). */
  private surfaceEl = h("p", { class: "sum-surface", id: "sum-surface", hidden: true });
  private surfaceStatusEl = h("div", { class: "status-line", id: "surface-status", hidden: true });

  constructor(summaryRoot: HTMLElement, warningsRoot: HTMLElement) {
    // Pack 07: spots, photos, distance, highest, app time, batteries, with a flags badge.
    const grid = h("dl", { class: "sum-grid" });
    const add = (key: string, label: string, hint?: string) => {
      const dd = h("dd", { id: `sum-${key}` }, "–");
      this.stats[key] = dd;
      grid.append(h("div", { title: hint ?? "" }, h("dt", {}, label), dd));
    };
    add("spots", "Spots", "Route spots the drone app flies to, one reviewed leg each (includes the first climb and any spots added inside long legs).");
    add("photos", "Photos");
    add("dist", "Distance", "Route length, takeoff to the last spot.");
    add("high", "Highest¹", "Highest spot above the planned takeoff point (what the drone's altimeter shows).");
    add("app", "App time", "The whole flight at the drone app's pace: out, route, stops and back to the takeoff.");
    add("batt", "Batteries", "Batteries needed, planning on 70% of each (a 30% reserve).");
    this.flagBadge.addEventListener("click", () => this.onBadgeClick());
    summaryRoot.replaceChildren(
      h("div", { class: "summary-head" }, h("h2", {}, "Mission summary"), this.flagBadge),
      grid,
      this.surfaceEl,
      h("p", { class: "sum-note" }, "¹ Height above planned takeoff"),
    );

    const disclaimer = h("p", { class: "disclaimer" }, DISCLAIMER, " ");
    disclaimer.append(btn("Open B4UFLY info", () => void this.openB4ufly(), "link"));
    warningsRoot.replaceChildren(
      h("h3", {}, "Other checks"),
      h("p", { class: "note" }, "Airspace, obstacles, limits and file checks. Rows with a spot show it on the map."),
      this.list,
      this.airEl,
      this.obstacleEl,
      disclaimer,
      this.terrainEl,
      this.surfaceStatusEl,
      h("div", { class: "status-line small" }, `Ground heights: ${ELEVATION_SOURCE}`),
    );
  }

  private async openB4ufly(): Promise<void> {
    if (window.planner) await window.planner.openExternal(B4UFLY);
    else window.open(B4UFLY, "_blank", "noopener");
  }

  update(c: Computed): void {
    const s = this.stats;
    const n = c.route.length;
    s.spots.textContent = n.toLocaleString("en-US");
    s.photos.textContent = c.est.photos.toLocaleString("en-US");
    s.dist.textContent = n ? fmtShortDistance(c.est.distanceM) : "–";
    s.dist.title = fmtDistance(c.est.distanceM);
    const high = c.route.reduce((m, w) => Math.max(m, w.altM), -Infinity);
    s.high.textContent = n ? fmtEntry("len", high) : "–";
    // the same spot height read the other way, above the ground under each spot, so it isn't mistaken for the shape height
    const tg = c.takeoffGroundM;
    const aboveGround = tg == null ? null : c.route.reduce<number | null>((m, w) => (w.groundM == null ? m : Math.max(m ?? -Infinity, tg + w.altM - w.groundM)), null);
    s.high.title = n ? `Highest spot: ${fmtEntry("len", high)} above the takeoff point` + (aboveGround != null ? `; highest above the ground under a spot: ${fmtEntry("len", aboveGround)}.` : ".") : "";
    const b = c.est.breakdown;
    s.app.textContent = n ? fmtClockShort(c.est.roundTripS) : "–";
    s.app.title = n ? `Drone app pace: out ${fmtDuration(b.outS)} · route ${fmtDuration(b.routeS)} · stops ${fmtDuration(b.stopsS)} · back ${b.returnS > 0 ? fmtDuration(b.returnS) : "not counted (no takeoff set)"} · smooth preview ${fmtDuration(c.est.continuousTimeS)}` : "";
    const frac = n ? c.est.batteryFraction : 0;
    s.batt.textContent = n ? `${c.est.batteries} est.` : "–";
    s.batt.title = n ? `${Math.round(frac * 100)}% of one battery's planning budget (${Math.round(BATTERY_BUDGET_SHARE * 100)}% of rated flight time, keeping a ${Math.round((1 - BATTERY_BUDGET_SHARE) * 100)}% reserve)` : "";

    this.terrainEl.textContent = c.heights.text;
    this.terrainEl.classList.toggle("bad", c.heights.state === "unavailable" || c.heights.state === "incomplete");
    const sr = c.surfaceReport ?? null;
    for (const el of [this.surfaceEl, this.surfaceStatusEl]) {
      el.hidden = !sr;
      el.textContent = sr ? sr.text : "";
      el.classList.toggle("bad", !!sr && sr.state !== "ready" && sr.state !== "none");
    }

    const counts = countIssues([...c.heightChecks, ...c.otherChecks]);
    this.flagBadge.replaceChildren(
      icon(counts.total ? "triangle" : "check", 18),
      (counts.total ? `${counts.total} check${counts.total === 1 ? "" : "s"}` : "No problems found") +
        (n && c.est.batteries > 1 ? ` · ${c.est.batteries} batteries` : ""),
    );
    this.flagBadge.className = `flag-badge ${counts.danger ? "danger" : counts.caution ? "caution" : "ok"}`;
    this.flagBadge.title = counts.total ? `${counts.danger} problem${counts.danger === 1 ? "" : "s"} and ${counts.caution} to check. Click to see them.` : "No problems or cautions found. This is a planning check, not a guarantee.";

    const shown = c.warnings.filter((w) => w.kind !== "height");
    this.list.replaceChildren();
    if (shown.length === 0) this.list.append(h("li", { class: "ok" }, "No other warnings found. This is a planning check, not a guarantee: look over the site yourself."));
    for (const w of shown) {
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
          const why = h("input", { type: "text", class: "override-reason", maxlength: 200, value: this.overrideReason(ow.obstacleId),
            placeholder: "Your reason (optional, shown on the phone)", "aria-label": "Your reason for this override" }) as HTMLInputElement;
          why.addEventListener("change", () => this.onOverrideReason(ow.obstacleId!, why.value));
          row.append(why, btn("Undo override", stop(() => this.onObstacleOverride(ow.obstacleId!, false)), "small"));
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
