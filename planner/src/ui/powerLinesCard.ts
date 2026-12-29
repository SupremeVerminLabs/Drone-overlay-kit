// The Checks tab's "Power lines" card (docs/POWER_LINES.md): each power line or cable the route crosses, its top and
// lowest wire with where each came from, the clearance as planned, and the pilot's choice to fly over or under it.
// Flying under stays off until the pilot enters the lowest wire they measured. Every change goes through the store, so
// it recomputes and can be undone like any other setting.
import "./powerLines.css";
import type { LatLon } from "../core/types";
import type { CrossingReadout, PowerLinePlan, PowerLinePlanMode } from "../core/powerLines";
import { DEFAULT_UNDER_FLOOR_M, DEFAULT_UNDER_MARGIN_M, NESC_REFERENCE_TEXT, TOP_SOURCE_TEXT } from "../core/powerLines";
import type { Computed } from "./compute";
import type { Store } from "./state";
import { btn, h, tip } from "./dom";
import { entryText, entryUnit, fmtEntry, fromEntry } from "./units";
import { bubbleText, bubbleWhyText } from "../core/powerLineBubble";
import { wireHintText, type WireHints } from "./wireHints";

const legName = (r: CrossingReadout) => (r.fromIndex < 0 ? `Takeoff to spot ${r.toIndex + 1}` : `Spot ${r.fromIndex + 1} to ${r.toIndex + 1}`);

/** One line of the clearance readout for a crossing. */
export function clearanceText(r: CrossingReadout): string {
  if (r.reason) return `${legName(r)}: not planned. ${r.reason}`;
  if (r.clearanceM == null) return `${legName(r)}: the clearance can't be worked out (ground heights aren't loaded or a height isn't known), so it isn't shown as clear.`;
  const c = fmtEntry("len", Math.abs(r.clearanceM));
  if (r.plan === "under") {
    const agl = r.droneAglM != null ? `, ${fmtEntry("len", r.droneAglM)} above the ground` : "";
    return `${legName(r)}: under it, ${c} ${r.clearanceM >= 0 ? "below" : "ABOVE"} the lowest wire${agl}.`;
  }
  const where = r.clearanceM >= 0 ? `${c} above the top` : `${c} BELOW the top`;
  return `${legName(r)}: ${r.plan === "over" ? "over it, " : ""}${where}.`;
}

export class PowerLinesCard {
  private root = h("section", { class: "block", id: "powerlines-card", hidden: true });
  private key = "";
  /** A crossing row was clicked: show it on the map. */
  onLocate: (p: LatLon) => void = () => {};
  /** "Look for lidar wire points" was pressed. */
  onLookWires: () => void = () => {};
  /** The lidar wire hints, when the app has them (main.ts). */
  wireHints: WireHints | null = null;

  private last: Computed | null = null;

  constructor(host: HTMLElement, private readonly store: Store) {
    host.replaceChildren(this.root);
    // A redraw skipped while the pilot was typing happens once they leave the box.
    this.root.addEventListener("focusout", () => setTimeout(() => { if (this.last) this.update(this.last); }, 0));
  }

  private setPlan(id: string, mutate: (p: PowerLinePlan) => void, coalesce?: string): void {
    this.store.change((plan) => {
      const plans = (plan.settings.powerLinePlans ??= {});
      const cur: PowerLinePlan = plans[id] ? { ...plans[id] } : { mode: "warn" };
      mutate(cur);
      if (cur.mode === "warn" && cur.topAglM == null && cur.bottomAglM == null) delete plans[id];
      else plans[id] = cur;
      if (!Object.keys(plans).length) delete plan.settings.powerLinePlans;
    }, "panel", coalesce);
  }

  update(c: Computed): void {
    this.last = c;
    const rs = c.powerLines ?? [];
    const s = this.store.plan.settings;
    const wh = this.wireHints;
    const key = JSON.stringify([rs.map((r) => [r.obstacleId, r.at, r.plan, r.clearanceM, r.droneAglM, r.ok, r.reason, r.heights, r.bubble, wh?.result(r.obstacleId, r.at)]), s.powerLinePlans, s.powerLineUnderMarginM, s.powerLineUnderFloorM, entryUnit("len"), wh?.status, wh?.message]);
    if (key === this.key) return;
    // Don't rebuild under the pilot's cursor; the next change after they leave the box redraws it.
    if (this.root.contains(document.activeElement) && (document.activeElement as HTMLElement).tagName === "INPUT" && (document.activeElement as HTMLInputElement).type === "number") return;
    this.key = key;
    this.root.hidden = rs.length === 0;
    if (!rs.length) { this.root.replaceChildren(); return; }

    const groups = new Map<string, CrossingReadout[]>();
    for (const r of rs) { const g = groups.get(r.obstacleId); if (g) g.push(r); else groups.set(r.obstacleId, [r]); }
    const unit = entryUnit("len");
    const kids: HTMLElement[] = [
      h("h3", {}, "Power lines"),
      h("p", { class: "note" }, "Each power line or cable the route crosses. Choose to fly over or under it instead of only getting a warning: plain spots are added either side and every check runs again. Heights come from map data, lidar or your own measurement; thin wires and newer lines can be missing from the data."),
    ];
    let anyUnder = false;
    for (const [id, g] of groups) {
      const plan = s.powerLinePlans?.[id];
      const mode: PowerLinePlanMode = plan?.mode ?? "warn";
      if (mode === "under") anyUnder = true;
      const h0 = g[0].heights;
      const top = g.reduce((m, r) => (r.heights.topAglM > m.heights.topAglM ? r : m), g[0]).heights;
      const facts = h("ul", { class: "pl-facts" },
        h("li", { class: top.topKnown ? "" : "assumed" }, `Top: ${fmtEntry("len", top.topAglM)} above the ground (${TOP_SOURCE_TEXT[top.topSource]})`
          + (top.topSource === "manual" ? `. The data says ${fmtEntry("len", top.dataTopAglM)} (${TOP_SOURCE_TEXT[top.dataTopSource]}).` : ".")),
        h0.bottomAglM != null
          ? h("li", {}, `Lowest wire: ${fmtEntry("len", h0.bottomAglM)} above the ground (your measurement).`)
          : h("li", { class: "unknown" }, `Lowest wire: ${NESC_REFERENCE_TEXT}`),
      );
      // The keep-out bubble (core/powerLineBubble.ts): what the route check holds the drone out of around this line.
      const tallest = g.reduce((m, r) => ((r.bubble.topMslM ?? -Infinity) > (m.bubble.topMslM ?? -Infinity) ? r : m), g[0]);
      facts.append(
        h("li", { class: "pl-bubble" }, bubbleText(tallest.bubble, tallest.heights.groundM)),
        h("li", { class: "note" }, bubbleWhyText(tallest.bubble)),
      );
      const rows = h("div", { class: "pl-rows" });
      const year = new Date().getFullYear();
      for (const r of g) {
        const row = btn(clearanceText(r), () => this.onLocate(r.at), `pl-row ${r.reason || !r.ok ? (r.plan === "warn" ? "caution" : "danger") : "ok"}`, "Show this crossing on the map");
        rows.append(row);
        // Lidar wire points: a hint in its own neutral style, never coloured as clear.
        const hint = wireHintText(wh?.result(r.obstacleId, r.at), year);
        if (hint) rows.append(h("p", { class: `note pl-wirehint${hint.caution ? " caution" : ""}` }, hint.text));
      }
      const name = `pl-mode-${id.replace(/[^a-z0-9]/gi, "-")}`;
      const radio = (m: PowerLinePlanMode, label: string, disabled = false, why = "") => {
        const inp = h("input", { type: "radio", name, value: m, checked: mode === m, disabled });
        inp.addEventListener("change", () => { if (inp.checked) this.setPlan(id, (p) => { p.mode = m; }); });
        return h("label", { class: `pl-choice${disabled ? " disabled" : ""}`, title: why || undefined }, inp, ` ${label}`);
      };
      const noBottom = plan?.bottomAglM == null;
      const choice = h("div", { class: "pl-choices", role: "radiogroup", "aria-label": `How to cross the ${g[0].name}` },
        radio("warn", "Warn only"),
        radio("over", "Fly over"),
        radio("under", "Fly under", noBottom && mode !== "under", noBottom ? "Enter the lowest wire you measured at the crossing first." : ""),
      );
      const num = (val: number | undefined, label: string, set: (p: PowerLinePlan, v: number | undefined) => void, k: string, help: string) => {
        const inp = h("input", { type: "number", min: 1, step: 1, value: val != null ? entryText("len", val) : "", placeholder: "not measured", "aria-label": label });
        inp.addEventListener("change", () => {
          const t = inp.value.trim();
          const v = t === "" ? undefined : Number(t);
          if (v !== undefined && (!Number.isFinite(v) || v <= 0)) return;
          this.setPlan(id, (p) => {
            set(p, v === undefined ? undefined : fromEntry("len", v));
            // Removing the lowest wire can't leave a plan under the line.
            if (p.bottomAglM == null && p.mode === "under") p.mode = "warn";
          }, `pl:${k}:${id}`);
        });
        return h("div", { class: "field half" }, h("label", {}, label, " ", tip(help)), h("div", { class: "box" }, inp, h("span", { class: "unit" }, unit)));
      };
      const inputs = h("div", { class: "form" },
        num(plan?.topAglM, "Measured top", (p, v) => { if (v == null) delete p.topAglM; else p.topAglM = v; }, "top",
          "The highest wire or tower at the crossing, above the ground. Replaces the map data for this line. Leave empty to use the data."),
        num(plan?.bottomAglM, "Lowest wire", (p, v) => { if (v == null) delete p.bottomAglM; else p.bottomAglM = v; }, "bottom",
          "The lowest wire at the crossing, above the ground, measured on site (a laser rangefinder works). Flying under the line needs it."),
      );
      kids.push(h("div", { class: "pl-line", "data-line": id },
        h("h4", {}, g[0].name, g.length > 1 ? ` (crossed ${g.length} times)` : ""),
        facts, rows, choice, inputs,
      ));
    }
    if (anyUnder) {
      const margin = s.powerLineUnderMarginM ?? DEFAULT_UNDER_MARGIN_M;
      const floor = s.powerLineUnderFloorM ?? DEFAULT_UNDER_FLOOR_M;
      const box = (v: number, label: string, help: string, set: (s2: typeof s, m: number) => void, k: string) => {
        const inp = h("input", { type: "number", min: 1, step: 1, value: entryText("len", v), "aria-label": label });
        inp.addEventListener("change", () => {
          const x = Number(inp.value);
          if (!Number.isFinite(x) || x <= 0) return;
          this.store.change((p) => set(p.settings, Math.min(30, Math.max(2, fromEntry("len", x)))), "panel", k);
        });
        return h("div", { class: "field half" }, h("label", {}, label, " ", tip(help)), h("div", { class: "box" }, inp, h("span", { class: "unit" }, unit)));
      };
      kids.push(h("div", { class: "pl-margins" },
        h("h4", {}, "Flying under a line"),
        h("div", { class: "form" },
          box(margin, "Below the lowest wire", "How far below the lowest wire the drone flies. Default 16 ft (5 m).", (st, m) => { st.powerLineUnderMarginM = m; }, "pl:margin"),
          box(floor, "Above the ground", "The least height above the highest ground along the stretch under the line. Default 16 ft (5 m).", (st, m) => { st.powerLineUnderFloorM = m; }, "pl:floor"),
        ),
        h("p", { class: "note" }, "The drone comes down only once it's over the spot before the line, and climbs again only once it's over the spot after it. GPS height can drift a few feet: keep the margins generous, and watch the drone."),
      ));
    }
    // Lidar wire points (docs/POWER_LINES.md): only on request, since it reads point clouds around every crossing.
    if (wh) {
      const busy = wh.status === "loading";
      const look = btn(busy ? `Reading lidar… (${wh.nodes} tiles)` : wh.status === "idle" ? "Look for lidar wire points" : "Look again for lidar wire points", () => this.onLookWires(), "secondary", "Read the USGS lidar point clouds around each crossing for points classified as wires. A hint only: nothing is planned from it.");
      (look as HTMLButtonElement).disabled = busy;
      kids.push(h("div", { class: "pl-wires" }, look,
        wh.status === "failed" ? h("p", { class: "note caution" }, `The lidar wire points couldn't be read${wh.message ? `: ${wh.message}` : "."}`) : h("span"),
      ));
    }
    kids.push(h("p", { class: "note" }, "Planning aid only. Check every line on site before flying near it."));
    this.root.replaceChildren(...kids);
  }
}
