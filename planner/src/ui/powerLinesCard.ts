// The Checks tab's "Power lines" card (docs/POWER_LINES.md): each power line or cable the route crosses, its top and
// lowest wire with where each came from, the clearance as planned, and the pilot's choice to fly over or under it.
// Flying under stays off until a lowest wire is entered. Only the pilot's own measurement plans normally; an estimate
// (typed, or the lowest lidar wire point) needs a deliberate bypass (a dialog with a tick and the word BYPASS typed),
// shown in red while it stands. An opened mission file never brings a bypass with it. "Treat lidar wire points as
// measured" (a mission default plus a choice per line, off by default) lets a lidar lowest wire with enough points plan
// under without the bypass; it's never read from an opened file either.
// Every change goes through the store, so it recomputes and can be undone like any other setting.
import "./powerLines.css";
import type { LatLon } from "../core/types";
import type { BottomSource, CrossingReadout, PowerLinePlan, PowerLinePlanMode } from "../core/powerLines";
import { BYPASS_WARNING_TEXT, DEFAULT_UNDER_FLOOR_M, DEFAULT_UNDER_MARGIN_M, MIN_LIDAR_MEASURED_POINTS, NESC_REFERENCE_TEXT, TOP_SOURCE_TEXT, bottomSourceOf, bottomTrustOf, lidarFacts, lidarMeasuredWanted, lidarRefusedText, underAllowed } from "../core/powerLines";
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
    const lidar = r.lidarMeasured ? ` Lowest wire from lidar wire points, treated as measured: ${lidarFacts(r)}.` : "";
    return `${legName(r)}: under it, ${c} ${r.clearanceM >= 0 ? "below" : "ABOVE"} the lowest wire${agl}.${lidar}`;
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
    const key = JSON.stringify([rs.map((r) => [r.obstacleId, r.at, r.plan, r.clearanceM, r.droneAglM, r.ok, r.reason, r.heights, r.bubble, wh?.result(r.obstacleId, r.at)]), s.powerLinePlans, s.powerLineLidarMeasured, s.powerLineUnderMarginM, s.powerLineUnderFloorM, entryUnit("len"), wh?.status, wh?.message]);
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
    const lidarDefault = s.powerLineLidarMeasured === true;
    for (const [id, g] of groups) {
      const plan = s.powerLinePlans?.[id];
      const mode: PowerLinePlanMode = plan?.mode ?? "warn";
      const trust = bottomTrustOf(plan, lidarDefault);
      const needsBypass = trust === "estimate";
      if (mode === "under") anyUnder = true;
      const h0 = g[0].heights;
      const top = g.reduce((m, r) => (r.heights.topAglM > m.heights.topAglM ? r : m), g[0]).heights;
      const facts = h("ul", { class: "pl-facts" },
        h("li", { class: top.topKnown ? "" : "assumed" }, `Top: ${fmtEntry("len", top.topAglM)} above the ground (${TOP_SOURCE_TEXT[top.topSource]})`
          + (top.topSource === "manual" ? `. The data says ${fmtEntry("len", top.dataTopAglM)} (${TOP_SOURCE_TEXT[top.dataTopSource]}).` : ".")),
        h0.bottomAglM != null
          ? h("li", { class: needsBypass ? "unknown" : "" }, `Lowest wire: ${fmtEntry("len", h0.bottomAglM)} above the ground (${bottomWords(h0.bottomSource, plan, trust)}).`)
          : h("li", { class: "unknown" }, `Lowest wire: ${NESC_REFERENCE_TEXT}`),
      );
      // The keep-out bubble (core/powerLineBubble.ts): what the route check holds the drone out of around this line.
      const tallest = g.reduce((m, r) => ((r.bubble.topMslM ?? -Infinity) > (m.bubble.topMslM ?? -Infinity) ? r : m), g[0]);
      const len = (m: number) => fmtEntry("len", m);
      const floorSrc = trust === "lidar-measured" ? "lidar-measured" as const : tallest.heights.bottomSource;
      facts.append(
        h("li", { class: "pl-bubble" }, bubbleText(tallest.bubble, tallest.heights.groundM, len, floorSrc)),
        h("li", { class: "note" }, bubbleWhyText(tallest.bubble, len, floorSrc)),
      );
      const rows = h("div", { class: "pl-rows" });
      const year = new Date().getFullYear();
      for (const r of g) {
        const row = btn(clearanceText(r), () => this.onLocate(r.at), `pl-row ${r.reason || !r.ok ? (r.plan === "warn" ? "caution" : "danger") : "ok"}`, "Show this crossing on the map");
        rows.append(row);
        // Lidar wire points: a hint in its own neutral style, never coloured as clear.
        const res = wh?.result(r.obstacleId, r.at);
        const hint = wireHintText(res, year, len, lidarMeasuredWanted(plan, lidarDefault));
        if (hint) {
          const p = h("p", { class: `note pl-wirehint${hint.caution ? " caution" : ""}` }, hint.text);
          if (res && res.kind === "found") {
            p.append(" ", btn("Use as estimated lowest wire", () => this.setPlan(id, (pl) => {
              pl.bottomAglM = res.lowestAglM; pl.bottomSource = "lidar"; pl.lidarSurvey = res.source; pl.lidarPoints = res.points;
              if (res.year != null) pl.lidarYear = res.year; else delete pl.lidarYear;
              delete pl.bypass;
              // An estimate can't leave a plan under the line without a new bypass.
              if (pl.mode === "under" && !underAllowed(pl, lidarDefault)) pl.mode = "warn";
            }), "secondary small", "Fill the lowest wire with this lidar find. Flying under on it needs a bypass, unless you treat lidar wire points as measured; measuring the wire on site always plans normally."));
          }
          rows.append(p);
        }
      }
      const name = `pl-mode-${id.replace(/[^a-z0-9]/gi, "-")}`;
      const askBypass = () => bypassDialog(g[0].name, plan?.bottomAglM, bottomSourceOf(plan) === "lidar",
        () => this.setPlan(id, (p) => { p.mode = "under"; p.bypass = { confirmedAt: new Date().toISOString() }; }),
        () => { this.key = ""; if (this.last) this.update(this.last); });
      const radio = (m: PowerLinePlanMode, label: string, disabled = false, why = "") => {
        const inp = h("input", { type: "radio", name, value: m, checked: mode === m, disabled });
        inp.addEventListener("change", () => {
          if (!inp.checked) return;
          if (m === "under" && !underAllowed(plan, lidarDefault)) {
            // An estimated lowest wire: the bypass dialog decides; Cancel puts the choice back.
            this.key = "";
            askBypass();
            return;
          }
          this.setPlan(id, (p) => { p.mode = m; });
        });
        return h("label", { class: `pl-choice${disabled ? " disabled" : ""}`, title: why || undefined }, inp, ` ${label}`);
      };
      const noBottom = plan?.bottomAglM == null;
      const choice = h("div", { class: "pl-choices", role: "radiogroup", "aria-label": `How to cross the ${g[0].name}` },
        radio("warn", "Warn only"),
        radio("over", "Fly over"),
        radio("under", needsBypass && !plan?.bypass ? "Fly under (bypass)" : "Fly under", noBottom && mode !== "under",
          noBottom ? "Enter the lowest wire at the crossing first." : needsBypass && !plan?.bypass ? "The lowest wire is an estimate: flying under needs a bypass." : ""),
      );
      // A standing bypass is always shown, in red, with a way to remove it.
      const src0 = bottomSourceOf(plan);
      const refused = lidarRefusedText(plan, lidarDefault);
      const bypassRow = mode === "under" && trust === "lidar-measured"
        ? h("p", { class: "note pl-lidarmeasured" }, `Under on lidar wire points treated as measured (${plan?.lidarSurvey ?? "survey not named"}, ${plan?.lidarYear ?? "year not given"}, ${plan?.lidarPoints} points). No bypass needed; the mission and the drone app's flight log mark it lidar-measured. Lidar can miss thin lower wires.`)
        : mode === "under" && plan?.bypass && needsBypass
        ? h("div", { class: "pl-bypass", role: "alert" },
          h("strong", {}, src0 === "lidar" ? "Under by bypass: lidar estimate of the wire height" : "Under by bypass: estimated wire height"),
          ` (you confirmed it ${new Date(plan.bypass.confirmedAt).toLocaleString()}). The real wire can be lower. `,
          btn("Remove bypass", () => this.setPlan(id, (p) => { delete p.bypass; if (p.mode === "under") p.mode = "warn"; }), "secondary small", "Back to Warn only"))
        : mode === "under" && needsBypass
          // Under on an estimate with no bypass: an opened file (a bypass is never kept from one) or a changed height.
          ? h("p", { class: "note caution" }, refused ? `Not planned under: ${refused} ` : "Not planned under: this lowest wire is an estimate and there's no bypass. A mission file never brings a bypass with it, so make your own or measure the wire on site. ",
            btn("Make a bypass", () => askBypass(), "secondary small", "Fly under this line on the estimated height"))
          : h("span");
      const num = (val: number | undefined, label: string, set: (p: PowerLinePlan, v: number | undefined) => void, k: string, help: string) => {
        const inp = h("input", { type: "number", min: 1, step: 1, value: val != null ? entryText("len", val) : "", placeholder: "not measured", "aria-label": label });
        inp.addEventListener("change", () => {
          const t = inp.value.trim();
          const v = t === "" ? undefined : Number(t);
          if (v !== undefined && (!Number.isFinite(v) || v <= 0)) return;
          this.setPlan(id, (p) => {
            set(p, v === undefined ? undefined : fromEntry("len", v));
            if (k === "bottom") {
              // A bypass was for one estimate: a new value needs a new one. A typed value isn't the lidar's any more.
              delete p.bypass;
              if (p.bottomAglM == null) delete p.bottomSource;
              else if (p.bottomSource === "lidar" || p.bottomSource == null) { p.bottomSource = p.bottomSource === "lidar" ? "estimate" : "manual"; }
              delete p.lidarSurvey; delete p.lidarYear; delete p.lidarPoints; delete p.lidarMeasured;
            }
            // Removing the lowest wire, or making it an estimate, can't leave a plan under the line.
            if (p.mode === "under" && !underAllowed(p, lidarDefault)) p.mode = "warn";
          }, `pl:${k}:${id}`);
        });
        return h("div", { class: "field half" }, h("label", {}, label, " ", tip(help)), h("div", { class: "box" }, inp, h("span", { class: "unit" }, unit)));
      };
      const inputs = h("div", { class: "form" },
        num(plan?.topAglM, "Measured top", (p, v) => { if (v == null) delete p.topAglM; else p.topAglM = v; }, "top",
          "The highest wire or tower at the crossing, above the ground. Replaces the map data for this line. Leave empty to use the data."),
        num(plan?.bottomAglM, "Lowest wire", (p, v) => { if (v == null) delete p.bottomAglM; else p.bottomAglM = v; }, "bottom",
          "The lowest wire at the crossing, above the ground. Measured on site (a laser rangefinder works), flying under plans normally; an estimate, or a lidar wire point, needs a bypass."),
      );
      // How the pilot knows the lowest wire: Measured / Estimate (Lidar shows when it came from the hint).
      if (plan?.bottomAglM != null) {
        const src = bottomSourceOf(plan) ?? "manual";
        const sel = h("select", { "aria-label": `How do you know the lowest wire of the ${g[0].name}?` },
          h("option", { value: "manual", selected: src === "manual" }, "Measured"),
          h("option", { value: "estimate", selected: src === "estimate" }, "Estimate"),
          ...(src === "lidar" ? [h("option", { value: "lidar", selected: true }, "Lidar")] : []),
        ) as HTMLSelectElement;
        sel.addEventListener("change", () => {
          const v = sel.value as BottomSource;
          if (v === src) return;
          this.setPlan(id, (p) => {
            p.bottomSource = v;
            delete p.bypass;
            if (v !== "lidar") { delete p.lidarSurvey; delete p.lidarYear; delete p.lidarPoints; delete p.lidarMeasured; }
            if (p.mode === "under" && !underAllowed(p, lidarDefault)) p.mode = "warn";
          });
        });
        inputs.append(h("div", { class: "field half" }, h("label", {}, "How do you know? ", tip("Measured: you measured it on site. Estimate: a guess or the code minimum. Lidar: the lowest lidar wire point, often above the real lowest wire. Flying under an estimate needs a bypass, unless it's lidar you treat as measured.")), h("div", { class: "box" }, sel)));
        if (src === "lidar") {
          // This line's own choice; "default" follows the mission setting below.
          const cur = plan.lidarMeasured === true ? "yes" : plan.lidarMeasured === false ? "no" : "default";
          const lsel = h("select", { "aria-label": `Treat the lidar wire points of the ${g[0].name} as measured?` },
            h("option", { value: "default", selected: cur === "default" }, `Default (${lidarDefault ? "on" : "off"})`),
            h("option", { value: "yes", selected: cur === "yes" }, "Measured"),
            h("option", { value: "no", selected: cur === "no" }, "Needs bypass"),
          ) as HTMLSelectElement;
          lsel.addEventListener("change", () => {
            this.setPlan(id, (p) => {
              if (lsel.value === "yes") p.lidarMeasured = true; else if (lsel.value === "no") p.lidarMeasured = false; else delete p.lidarMeasured;
              if (p.mode === "under" && !underAllowed(p, lidarDefault)) p.mode = "warn";
            });
          });
          inputs.append(h("div", { class: "field half" }, h("label", {}, "Lidar wire points ", tip(`Default follows "Treat lidar wire points as measured" below. Measured: flying under on this lidar find needs no bypass (it needs at least ${MIN_LIDAR_MEASURED_POINTS} wire points). The leg still shows the survey, its year and the point count, and the mission marks it lidar-measured. Your own measurement always counts as measured; a typed estimate always needs a bypass.`)), h("div", { class: "box" }, lsel)));
        }
      }
      kids.push(h("div", { class: "pl-line", "data-line": id },
        h("h4", {}, g[0].name, g.length > 1 ? ` (crossed ${g.length} times)` : ""),
        facts, rows, choice, bypassRow, inputs,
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
    // The mission default for lidar wire points; shown once any line uses one, or while it's on.
    const anyLidar = Object.values(s.powerLinePlans ?? {}).some((p) => bottomSourceOf(p) === "lidar");
    if (anyLidar || lidarDefault || wh) {
      const box = h("input", { type: "checkbox", checked: lidarDefault, "aria-label": "Treat lidar wire points as measured" }) as HTMLInputElement;
      box.addEventListener("change", () => {
        const on = box.checked;
        this.store.change((p) => {
          if (on) p.settings.powerLineLidarMeasured = true; else delete p.settings.powerLineLidarMeasured;
          // Turning it off can't leave a line under on lidar alone.
          for (const pl of Object.values(p.settings.powerLinePlans ?? {})) if (pl.mode === "under" && !underAllowed(pl, on)) pl.mode = "warn";
        }, "panel");
      });
      kids.push(h("div", { class: "pl-lidar-default" },
        h("label", { class: "pl-choice" }, box, " Treat lidar wire points as measured", " ", tip(`The default for every line in this mission whose lowest wire came from lidar wire points (each line can choose otherwise). On: flying under on a lidar find with at least ${MIN_LIDAR_MEASURED_POINTS} points needs no typed BYPASS. Off by default. Your own measurement always counts as measured; a typed estimate still needs a bypass, and the keep-out bubble is the same. A mission file never brings this setting with it.`)),
      ));
    }
    // Lidar wire points (docs/POWER_LINES.md): only on request, since it reads point clouds around every crossing.
    if (wh) {
      const busy = wh.status === "loading";
      const look = btn(busy ? `Reading lidar… (${wh.nodes} tiles)` : wh.status === "idle" ? "Look for lidar wire points" : "Look again for lidar wire points", () => this.onLookWires(), "secondary", "Read the USGS lidar point clouds around each crossing for points classified as wires. Nothing is planned from it unless you use a find as an estimated lowest wire, which still needs a bypass to fly under.");
      (look as HTMLButtonElement).disabled = busy;
      kids.push(h("div", { class: "pl-wires" }, look,
        wh.status === "failed" ? h("p", { class: "note caution" }, `The lidar wire points couldn't be read${wh.message ? `: ${wh.message}` : "."}`) : h("span"),
      ));
    }
    kids.push(h("p", { class: "note" }, "Planning aid only. Check every line on site before flying near it."));
    this.root.replaceChildren(...kids);
  }
}

/** Where the lowest wire came from, in plain words. */
function bottomWords(src: BottomSource | null, plan: PowerLinePlan | undefined, trust: ReturnType<typeof bottomTrustOf> = null): string {
  if (src === "estimate") return "your estimate, not measured";
  if (src === "lidar") return `lidar wire points, ${trust === "lidar-measured" ? "treated as measured" : "an estimate"}${plan?.lidarSurvey ? `, ${plan.lidarSurvey}` : ""}${plan?.lidarYear ? `, ${plan.lidarYear}` : ""}${plan?.lidarPoints != null ? `, ${plan.lidarPoints} point${plan.lidarPoints === 1 ? "" : "s"}` : ""}`;
  return "your measurement";
}

/**
 * The bypass dialog for flying under an estimated lowest wire (docs/POWER_LINES.md): the warning, a tick box and the word
 * BYPASS typed. Never one tap: Confirm stays off until both are set. Escape, Cancel or a click outside cancels.
 */
export function bypassDialog(lineName: string, bottomAglM: number | undefined, fromLidar: boolean, onConfirm: () => void, onCancel: () => void): HTMLElement {
  const tick = h("input", { type: "checkbox", id: "pl-bypass-tick" }) as HTMLInputElement;
  const word = h("input", { type: "text", id: "pl-bypass-word", autocomplete: "off", spellcheck: false, placeholder: "Type BYPASS", "aria-label": "Type BYPASS to confirm" }) as HTMLInputElement;
  const confirm = btn("Confirm bypass", () => { close(); onConfirm(); }, "danger", "Fly under this line on the estimated height") as HTMLButtonElement;
  confirm.disabled = true;
  const sync = () => { confirm.disabled = !(tick.checked && word.value.trim().toUpperCase() === "BYPASS"); };
  tick.addEventListener("change", sync);
  word.addEventListener("input", sync);
  const cancel = btn("Cancel", () => { close(); onCancel(); }, "secondary", "Keep Warn only");
  const dlg = h("div", { class: "pl-bypass-dialog", role: "alertdialog", "aria-modal": "true", "aria-labelledby": "pl-bypass-title" },
    h("h3", { id: "pl-bypass-title" }, `Fly under the ${lineName} on an estimate?`),
    h("p", { class: "pl-bypass-warn" }, (bottomAglM != null ? `${fromLidar ? "Lidar estimate of the lowest wire" : "Estimated lowest wire"}: ${fmtEntry("len", bottomAglM)} above the ground. ` : "") + BYPASS_WARNING_TEXT),
    h("label", { class: "pl-bypass-tickrow" }, tick, " I've looked at this line myself"),
    h("label", { class: "pl-bypass-wordrow" }, "Type BYPASS to confirm ", word),
    h("div", { class: "pl-bypass-actions" }, cancel, confirm),
  );
  const overlay = h("div", { class: "pl-bypass-overlay", id: "pl-bypass" }, dlg);
  const onKey = (e: KeyboardEvent) => { if (e.key === "Escape") { close(); onCancel(); } };
  function close() { overlay.remove(); document.removeEventListener("keydown", onKey); }
  overlay.addEventListener("mousedown", (e) => { if (e.target === overlay) { close(); onCancel(); } });
  document.addEventListener("keydown", onKey);
  document.body.append(overlay);
  setTimeout(() => tick.focus(), 0);
  return overlay;
}
