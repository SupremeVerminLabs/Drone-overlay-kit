// Save review: shown before every mission save. Says which drone the file is for, how heights were worked out, the
// state of the ground data, the review boundary, the problems, and, for a file that was opened, everything a save
// would change compared with it (defaulting to a new file name, never a silent overwrite). When terrain follow is on
// but ground heights are missing, saving is blocked and the only way on is the explicit "relative to launch" choice.
import "./review.css";
import type { Plan, RouteWaypoint } from "../core/types";
import { compareMissionFiles, lostOnSave, type Difference } from "../core/interchange";
import { HeightsIncompleteError, SurfaceIncompleteError, tooManySpotsText, type MissionFileJson } from "../core/missionFile";
import { SURFACE_LIMITS_TEXT, sourceText } from "../core/surface";
import { surfaceSettings } from "../core/surfaceReport";
import { APP_MAX_WAYPOINTS } from "../core/types";
import { cameraSpec } from "../core/camera";
import type { Computed } from "./compute";
import { fmtHeight } from "./units";
import { btn, h } from "./dom";
import { icon } from "./icons";
import type { Check } from "../core/checks";
import { checkRow } from "./checksPanel";

/** A .dsmission file as it was opened, kept to compare against before saving over it. */
export interface OpenedOriginal {
  fileName: string;
  json: unknown;
  route: RouteWaypoint[];
}

export interface ReviewLine { level: "info" | "caution" | "danger"; text: string }

export interface ReviewModel {
  /** True when no flight file may be written (terrain follow on, heights missing or loading). */
  blocked: boolean;
  /** Set when the drone app would refuse the whole file (too many spots): nothing can be saved, not even launch-relative. */
  refused?: string;
  /** What is missing, one line each, when blocked. */
  blockLines: string[];
  lines: ReviewLine[];
  /** Differences from the opened file (empty when none was opened or nothing changes). */
  differences: Difference[];
  /** Things in the opened file that saving can't keep. */
  lost: string[];
  /** Suggested file name (no extension). */
  defaultName: string;
  /** The original file's name without extension, when one was opened. */
  originalName: string | null;
  /** True when saving should default to a new name (something differs from the opened file). */
  saveAsNew: boolean;
  /** The file a save would write (null when blocked). */
  file: MissionFileJson | null;
  /** Every problem and caution with its place on the map and what it means (height checks first). */
  checks: Check[];
  /** "North Bench.dsmission / Mavic Air 2 / Heights above ground". */
  crumbs: string[];
  /** Above-obstacles mode: the blocked message and button speak of obstacle heights, and the way on is ground mode. */
  aboveObstacles?: boolean;
  /** Batteries the mission needs (estimate), so a long mission never reads as a plain pass. */
  batteries?: number;
}

const DRONE_NAME = (d: Plan["drone"]) => cameraSpec(d).label;
const OTHER: Partial<Record<Plan["drone"], string>> = { MAVIC_AIR_2: "Mini 2", MINI_2: "Mavic Air 2" };

const stripExt = (n: string) => n.replace(/\.dsmission$/i, "");

/**
 * Everything the review shows, without the DOM. build() makes the file a save would write; it may throw
 * HeightsIncompleteError (terrain follow on, ground heights missing), which makes the review blocked.
 */
export function reviewModel(plan: Plan, c: Computed, opened: OpenedOriginal | null, baseName: string, build: () => MissionFileJson): ReviewModel {
  const lines: ReviewLine[] = [];
  lines.push({ level: "info", text: `This file is for the ${DRONE_NAME(plan.drone)}: photo spacing and overlap were worked out for its camera. The drone app warns if it's opened with a ${OTHER[plan.drone] ?? "different drone"} connected.` });

  const r = c.route;
  const lo = r.reduce((m, w) => Math.min(m, w.altM), Infinity);
  const hi = r.reduce((m, w) => Math.max(m, w.altM), -Infinity);
  const aglLo = r.reduce((m, w) => Math.min(m, w.aglM), Infinity);
  const aglHi = r.reduce((m, w) => Math.max(m, w.aglM), -Infinity);
  const span = (a: number, b: number) => (Math.abs(a - b) < 0.5 ? fmtHeight(a) : `${fmtHeight(a)} to ${fmtHeight(b)}`);
  let blocked = c.heights.blocked;
  let blockLines = c.heights.blockLines.slice();
  const above = plan.settings.heightMode === "obstacles";
  const sr = above ? c.surfaceReport ?? null : null;
  if (above && (!sr || sr.blocked)) {
    blocked = true;
    for (const l of sr?.blockLines.length ? sr.blockLines : [sr?.text ?? "The obstacle heights haven't been worked out yet."]) if (!blockLines.includes(l)) blockLines.push(l);
  }
  if (r.length && above) {
    const v = surfaceSettings(plan.settings);
    if (!blocked) lines.push({ level: "info", text: `Heights: above obstacles, ${fmtHeight(v.clearanceM)} over the highest treetop, roof or tower within ${fmtHeight(v.bufferM)} either side of the flight line, which is ${span(lo, hi)} above the takeoff point (${span(aglLo, aglHi)} above the ground under each spot). Shape heights aren't used.` });
    for (const src of c.surface?.sources ?? []) lines.push({ level: src.kind === "assumed" ? "caution" : "info", text: `Obstacle heights from ${sourceText(src)}: ${Math.round((src.share ?? 0) * 100)}% of the looked-up points.` });
    if (sr) lines.push({ level: sr.state === "ready" ? "info" : "caution", text: `${sr.text}.` });
    lines.push({ level: "caution", text: SURFACE_LIMITS_TEXT });
  } else if (r.length) {
    if (plan.settings.terrainFollow && !blocked) {
      lines.push({ level: "info", text: `Heights: set against the ground (terrain follow), ${span(aglLo, aglHi)} above the ground under each spot, which is ${span(lo, hi)} above the takeoff point. Ground from ${plan.settings.elevationSource || "the elevation tiles"}, takeoff ground ${c.takeoffGroundM == null ? "unknown" : `${Math.round(c.takeoffGroundM)} m above sea level`}.` });
    } else if (!plan.settings.terrainFollow) {
      lines.push({ level: "caution", text: `Heights: measured from the takeoff point only (terrain follow off), ${span(lo, hi)} above takeoff. The height above the ground will be less wherever the ground is higher than the takeoff point.` });
    }
  }
  lines.push({ level: c.heights.state === "ready" ? "info" : c.heights.state === "none" ? "info" : "caution", text: c.heights.text + "." });
  if (c.safeStart?.climbM != null) lines.push({ level: "info", text: `Safe start: spot 1 is straight above the takeoff at ${fmtHeight(c.safeStart.climbM)}. The drone climbs straight up to it before moving toward the next spot.` });
  else if (plan.settings.safeStartM == null && r.length && plan.takeoff) lines.push({ level: "caution", text: "Safe start is off: the drone heads for the first spot from wherever it is when the mission starts. Make sure it's above the trees first." });
  if (c.terrainSpots?.added) lines.push({ level: "info", text: `${c.terrainSpots.added} terrain spot${c.terrainSpots.added === 1 ? "" : "s"} added inside legs (tolerance ${Math.round(c.terrainSpots.toleranceM)} m).` });
  const partial = c.heights.gaps.partialLegs.length;
  if (partial) lines.push({ level: "caution", text: `${partial} leg${partial === 1 ? " has a stretch" : "s have stretches"} with no ground data between ${partial === 1 ? "its" : "their"} ends; the clearance there is unknown.` });

  if (c.boundary) {
    const b = c.boundary;
    const inside = !b.outsideLegs.length && !b.spotsOutside.length && !b.takeoffOutside;
    lines.push({
      level: inside ? "info" : "danger",
      text: `Review boundary ${b.radiusM.toFixed(2)} m (${Math.round(b.radiusM * 3.28084)} ft): furthest planned point ${b.maxM.toFixed(2)} m (${Math.round(b.maxM * 3.28084)} ft) from its centre, ${inside ? "inside" : `outside on ${b.outsideLegs.length} leg${b.outsideLegs.length === 1 ? "" : "s"}`}. A planning boundary can't keep the drone inside in flight.`,
    });
  }

  const danger = c.warnings.filter((w) => w.level === "danger");
  if (danger.length) {
    lines.push({ level: "danger", text: `${danger.length} problem${danger.length === 1 ? "" : "s"} in the Warnings list. The drone app may refuse parts of this mission.` });
    danger.slice(0, 4).forEach((w) => lines.push({ level: "danger", text: `• ${w.text}` }));
  }
  lines.push({ level: "info", text: "Ground and obstacle checks use sampled map data. They are not a guarantee of clearance and not an airspace approval." });

  let file: MissionFileJson | null = null;
  const refused = r.length > APP_MAX_WAYPOINTS ? tooManySpotsText(r.length) : undefined;
  if (!blocked && !refused) {
    try {
      file = build();
    } catch (e) {
      if (e instanceof HeightsIncompleteError) {
        blocked = true;
        if (!blockLines.length) blockLines = e instanceof SurfaceIncompleteError ? e.lines.slice() : [e.message];
      } else throw e;
    }
  }

  let differences: Difference[] = [];
  let lost: string[] = [];
  const originalName = opened ? stripExt(opened.fileName) : null;
  if (opened) {
    lost = lostOnSave(opened.json);
    if (file) differences = compareMissionFiles(opened.json, JSON.parse(JSON.stringify(file)));
  }
  const saveAsNew = !!opened && (differences.length > 0 || lost.length > 0);
  const defaultName = originalName ? (saveAsNew ? `${originalName} (edited)` : originalName) : baseName;
  const checks = [...c.heightChecks, ...c.otherChecks].filter((x) => x.level !== "info");
  const crumbs = [`${defaultName}.dsmission`, DRONE_NAME(plan.drone).replace(/^DJI /, ""), above ? "Heights above obstacles" : plan.settings.terrainFollow ? "Heights above ground" : "Heights above takeoff"];
  return { blocked, refused, blockLines, lines, differences, lost, defaultName, originalName, saveAsNew, file, checks, crumbs, aboveObstacles: above, batteries: c.est?.batteries };
}

export interface ReviewHandlers {
  /** "save" (default) writes a file; "send" shares it with the phone by QR code (File › Send to phone). Same checks. */
  purpose?: "save" | "send";
  /** "Plan heights relative to launch instead": switch terrain follow off; the review is then rebuilt. */
  onLaunchRelative: () => void;
  /** Save with this suggested name (the save dialog still asks). */
  onSave: (file: MissionFileJson, defaultName: string) => void;
  /** A check row was clicked: the review closes and the map shows that place. */
  onLocate?: (c: Check) => void;
  /** Above-obstacles mode, blocked: "Measure heights from the ground instead"; the review is then rebuilt. */
  onGroundMode?: () => void;
}

/** The review dialog over the map (pack 07 P05): every check with its place and consequence, actions pinned. */
export class SaveReview {
  private readonly el: HTMLElement;
  private readonly crumbs: HTMLElement;
  private readonly body: HTMLElement;
  private readonly buttons: HTMLElement;
  private readonly footNote: HTMLElement;
  private readonly title: HTMLElement;
  /** Where keyboard focus was before the review opened; it goes back there on close. */
  private returnFocus: HTMLElement | null = null;

  constructor(parent: HTMLElement) {
    this.crumbs = h("p", { class: "review-crumbs" });
    this.body = h("div", { class: "review-body" });
    this.buttons = h("div", { class: "review-buttons" });
    this.footNote = h("span", { class: "review-foot-note" }, "Saves a plan to this PC only.");
    this.title = h("h2", { id: "review-title" }, "Review before saving");
    const close = h("button", { type: "button", class: "icon-btn review-close", title: "Back to map (Esc)", "aria-label": "Close" }, icon("close", 26));
    close.addEventListener("click", () => this.close());
    const dialog = h("div", { class: "review-dialog", role: "dialog", "aria-modal": "true", "aria-labelledby": "review-title" },
      h("div", { class: "review-head" }, this.title, close),
      this.crumbs,
      this.body,
      h("div", { class: "review-foot" }, this.footNote, this.buttons),
    );
    this.el = h("div", { class: "review-overlay", id: "save-review", hidden: true }, dialog);
    this.el.addEventListener("click", (e) => { if (e.target === this.el) this.close(); });
    window.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && this.visible) { e.preventDefault(); e.stopImmediatePropagation(); this.close(); }
    }, true);
    parent.append(this.el);
  }

  get visible(): boolean { return !this.el.hidden; }
  close(): void {
    if (this.el.hidden) return;
    this.el.hidden = true;
    const f = this.returnFocus;
    this.returnFocus = null;
    if (f && document.contains(f)) f.focus();
  }

  show(m: ReviewModel, handlers: ReviewHandlers): void {
    if (this.el.hidden) this.returnFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    const sending = handlers.purpose === "send";
    this.title.textContent = sending ? "Review before sending to the phone" : "Review before saving";
    this.footNote.textContent = sending ? "Shares the plan on your own network for 10 minutes." : "Saves a plan to this PC only.";
    this.crumbs.replaceChildren(...m.crumbs.flatMap((c, i) => (i ? [h("span", { class: "sep" }, "/"), h("span", {}, c)] : [h("span", {}, c)])));
    const b = this.body;
    b.replaceChildren();
    if (m.refused) {
      b.append(h("div", { class: "review-block" }, h("b", {}, sending ? "Can't send this mission." : "Can't save this mission."), h("p", {}, m.refused)));
    } else if (m.blocked && m.aboveObstacles) {
      b.append(h("div", { class: "review-block" },
        h("b", {}, "Can't save a flight file yet: heights are set above obstacles, but the obstacle heights aren't complete."),
        h("ul", {}, ...m.blockLines.map((t) => h("li", {}, t))),
        h("p", {}, "Your draft is kept as it is. Unknown is never treated as clear: wait for the lidar (and ground heights) to load, set an assumed obstacle height for places without lidar in Mission settings, or measure heights from the ground instead."),
      ));
    } else if (m.blocked) {
      b.append(h("div", { class: "review-block" },
        h("b", {}, `Can't ${sending ? "send" : "save"} a flight file yet: terrain follow is on, but the heights can't all be set against the ground.`),
        h("ul", {}, ...m.blockLines.map((t) => h("li", {}, t))),
        h("p", {}, "Your draft is kept as it is. Wait for the ground heights to load, or choose to plan every height relative to the launch point instead. That turns terrain follow off and recomputes the whole route; nothing is converted spot by spot."),
      ));
    }

    // Every check, each with its place; clicking one goes back to the map there.
    const n = m.checks.length;
    const heightN = m.checks.filter((c) => !c.warning).length;
    const many = (m.batteries ?? 0) > 1 ? ` · needs about ${m.batteries} batteries` : "";
    const label = n === 0 ? `No problems found${many}` : heightN === n ? `${n} height check${n === 1 ? "" : "s"}` : `${n} check${n === 1 ? "" : "s"}`;
    b.append(h("div", { class: "review-section-head" },
      h("h3", { class: n ? "warn" : "ok" }, label),
      n && handlers.onLocate ? h("span", { class: "note" }, "Select a check to return to the map") : null,
    ));
    if (n) {
      const list = h("div", { class: "review-checks" });
      for (const c of m.checks.slice(0, 200)) {
        const row = reviewRow(c, handlers.onLocate ? (x) => { this.close(); handlers.onLocate?.(x); } : null);
        list.append(row);
      }
      if (n > 200) list.append(h("p", { class: "note" }, `…and ${n - 200} more. Fix the first ones and review again.`));
      b.append(list);
    }

    // What the file is and how it was worked out.
    b.append(h("ul", { class: "review-lines" }, ...m.lines.map((l) => h("li", { class: l.level }, icon(l.level === "info" ? "info" : "triangle", 18), h("span", {}, l.text)))));
    if (m.originalName) {
      if (m.differences.length || m.lost.length) {
        b.append(h("h3", {}, `Compared with "${m.originalName}" as it was opened`));
        b.append(h("ul", { class: "review-diff" }, ...m.differences.map((d) => h("li", {}, d.text))));
        if (m.lost.length) b.append(h("p", { class: "review-lost" }, "Would be lost: ", ...m.lost.map((t) => h("span", {}, t, " "))));
        if (!sending) b.append(h("p", { class: "note" }, "Saving over the original would replace the route the drone app flies. Save as a new file keeps the original as it is."));
      } else if (!m.blocked) {
        b.append(h("p", { class: "note" }, `Same route, settings and estimate as "${m.originalName}" as it was opened.`));
      }
    }

    this.buttons.replaceChildren();
    const back = btn("Back to map", () => this.close(), "", sending ? "Close without sending (Esc)" : "Close without saving (Esc)");
    back.prepend(icon("left", 18));
    back.id = "review-back";
    const withChecks = n ? ` with ${n} check${n === 1 ? "" : "s"}` : "";
    if (m.refused) {
      this.buttons.append(back);
    } else if (m.blocked && m.aboveObstacles) {
      this.buttons.append(back);
      if (handlers.onGroundMode) {
        this.buttons.append(btn("Measure heights from the ground instead", () => handlers.onGroundMode?.(), "danger",
          "Switches back to heights above the ground under each spot (terrain follow) and recomputes the whole route. Trees, roofs and towers are then not allowed for."));
      }
    } else if (m.blocked) {
      this.buttons.append(
        back,
        btn("Plan heights relative to launch instead", () => handlers.onLaunchRelative(), "danger", "Turns terrain follow off and recomputes the whole route. Every height is then measured from the takeoff point; hills are not allowed for."),
      );
    } else if (m.file) {
      const file = m.file;
      const save = (name: string) => () => { this.close(); handlers.onSave(file, name); };
      if (sending) {
        const send = btn(`Send to phone${withChecks}…`, save(m.defaultName), "primary", "Shows the mission as a QR code (or a series of codes) for the DroneSurvey app, or a Wi-Fi link for bigger missions");
        send.prepend(icon("phone", 18));
        send.id = "review-send";
        this.buttons.append(back, send);
      } else if (m.saveAsNew && m.originalName) {
        const asNew = btn(`Save as a new file${withChecks}…`, save(m.defaultName), "primary", `Suggests "${m.defaultName}" so the original stays as it was.`);
        asNew.prepend(icon("save", 18));
        this.buttons.append(back, btn("Save over the original…", save(m.originalName), "", "Suggests the original name; Windows asks before replacing it."), asNew);
      } else {
        const one = btn(`Save${withChecks}`, save(m.defaultName), "primary", "Opens the save dialog for a .dsmission file");
        one.prepend(icon("save", 18));
        this.buttons.append(back, one);
      }
    }
    this.el.hidden = false;
    (this.buttons.querySelector<HTMLButtonElement>("button.primary") ?? this.buttons.querySelector<HTMLButtonElement>("button"))?.focus();
  }
}

/** A review row: where, what was found and what it means. */
function reviewRow(c: Check, onClick: ((c: Check) => void) | null): HTMLElement {
  const row = checkRow(c, onClick);
  row.classList.add("review-row");
  const text = row.querySelector(".ck-text");
  if (text) {
    text.replaceChildren(
      h("span", { class: "ck-title" }, c.title ? `${c.detail}` : c.detail),
      c.consequence ? h("span", { class: "ck-detail" }, c.consequence) : "",
    );
    text.before(h("span", { class: "ck-where" }, c.title ? `${c.where} · ${c.title}` : c.where));
  }
  return row;
}
