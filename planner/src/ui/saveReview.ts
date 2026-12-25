// Save review: shown before every mission save. Says which drone the file is for, how heights were worked out, the
// state of the ground data, the review boundary, the problems, and, for a file that was opened, everything a save
// would change compared with it (defaulting to a new file name, never a silent overwrite). When terrain follow is on
// but ground heights are missing, saving is blocked and the only way on is the explicit "relative to launch" choice.
import "./review.css";
import type { Plan, RouteWaypoint } from "../core/types";
import { compareMissionFiles, lostOnSave, type Difference } from "../core/interchange";
import { HeightsIncompleteError, tooManySpotsText, type MissionFileJson } from "../core/missionFile";
import { APP_MAX_WAYPOINTS } from "../core/types";
import type { Computed } from "./compute";
import { fmtHeight } from "./units";
import { btn, h } from "./dom";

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
}

const DRONE_NAME: Record<Plan["drone"], string> = { MAVIC_AIR_2: "DJI Mavic Air 2", MINI_2: "DJI Mini 2" };
const OTHER: Record<Plan["drone"], string> = { MAVIC_AIR_2: "Mini 2", MINI_2: "Mavic Air 2" };

const stripExt = (n: string) => n.replace(/\.dsmission$/i, "");

/**
 * Everything the review shows, without the DOM. build() makes the file a save would write; it may throw
 * HeightsIncompleteError (terrain follow on, ground heights missing), which makes the review blocked.
 */
export function reviewModel(plan: Plan, c: Computed, opened: OpenedOriginal | null, baseName: string, build: () => MissionFileJson): ReviewModel {
  const lines: ReviewLine[] = [];
  lines.push({ level: "info", text: `This file is for the ${DRONE_NAME[plan.drone]}: photo spacing and overlap were worked out for its camera. The drone app warns if it's opened with a ${OTHER[plan.drone]} connected.` });

  const r = c.route;
  const lo = r.reduce((m, w) => Math.min(m, w.altM), Infinity);
  const hi = r.reduce((m, w) => Math.max(m, w.altM), -Infinity);
  const aglLo = r.reduce((m, w) => Math.min(m, w.aglM), Infinity);
  const aglHi = r.reduce((m, w) => Math.max(m, w.aglM), -Infinity);
  const span = (a: number, b: number) => (Math.abs(a - b) < 0.5 ? fmtHeight(a) : `${fmtHeight(a)} to ${fmtHeight(b)}`);
  let blocked = c.heights.blocked;
  let blockLines = c.heights.blockLines.slice();
  if (r.length) {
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
        if (!blockLines.length) blockLines = [e.message];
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
  return { blocked, refused, blockLines, lines, differences, lost, defaultName, originalName, saveAsNew, file };
}

export interface ReviewHandlers {
  /** "Plan heights relative to launch instead": switch terrain follow off; the review is then rebuilt. */
  onLaunchRelative: () => void;
  /** Save with this suggested name (the save dialog still asks). */
  onSave: (file: MissionFileJson, defaultName: string) => void;
}

/** The review dialog over the map. */
export class SaveReview {
  private readonly el: HTMLElement;
  private readonly body: HTMLElement;
  private readonly buttons: HTMLElement;

  constructor(parent: HTMLElement) {
    this.body = h("div", { class: "review-body" });
    this.buttons = h("div", { class: "review-buttons" });
    const dialog = h("div", { class: "review-dialog", role: "dialog", "aria-modal": "true", "aria-labelledby": "review-title" },
      h("h2", { id: "review-title" }, "Review before saving"),
      this.body,
      this.buttons,
    );
    this.el = h("div", { class: "review-overlay", id: "save-review", hidden: true }, dialog);
    window.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && this.visible) { e.preventDefault(); e.stopImmediatePropagation(); this.close(); }
    }, true);
    parent.append(this.el);
  }

  get visible(): boolean { return !this.el.hidden; }
  close(): void { this.el.hidden = true; }

  show(m: ReviewModel, handlers: ReviewHandlers): void {
    const b = this.body;
    b.replaceChildren();
    if (m.refused) {
      b.append(h("div", { class: "review-block" }, h("b", {}, "Can't save this mission."), h("p", {}, m.refused)));
    } else if (m.blocked) {
      b.append(h("div", { class: "review-block" },
        h("b", {}, "Can't save a flight file yet: terrain follow is on, but the heights can't all be set against the ground."),
        h("ul", {}, ...m.blockLines.map((t) => h("li", {}, t))),
        h("p", {}, "Your draft is kept as it is. Wait for the ground heights to load, or choose to plan every height relative to the launch point instead. That turns terrain follow off and recomputes the whole route; nothing is converted spot by spot."),
      ));
    }
    b.append(h("ul", { class: "review-lines" }, ...m.lines.map((l) => h("li", { class: l.level }, l.text))));
    if (m.originalName) {
      if (m.differences.length || m.lost.length) {
        b.append(h("h3", {}, `Compared with "${m.originalName}" as it was opened`));
        b.append(h("ul", { class: "review-diff" }, ...m.differences.map((d) => h("li", {}, d.text))));
        if (m.lost.length) b.append(h("p", { class: "review-lost" }, "Would be lost: ", ...m.lost.map((t) => h("span", {}, t, " "))));
        b.append(h("p", { class: "note" }, "Saving over the original would replace the route the drone app flies. Save as a new file keeps the original as it is."));
      } else if (!m.blocked) {
        b.append(h("p", { class: "note" }, `Same route, settings and estimate as "${m.originalName}" as it was opened.`));
      }
    }
    this.buttons.replaceChildren();
    const cancel = btn("Cancel", () => this.close(), "", "Close without saving (Esc)");
    if (m.refused) {
      this.buttons.append(cancel);
    } else if (m.blocked) {
      this.buttons.append(
        btn("Plan heights relative to launch instead", () => handlers.onLaunchRelative(), "danger", "Turns terrain follow off and recomputes the whole route. Every height is then measured from the takeoff point; hills are not allowed for."),
        cancel,
      );
    } else if (m.file) {
      const file = m.file;
      const save = (name: string) => () => { this.close(); handlers.onSave(file, name); };
      if (m.saveAsNew && m.originalName) {
        this.buttons.append(
          btn("Save as a new file…", save(m.defaultName), "primary", `Suggests "${m.defaultName}" so the original stays as it was.`),
          btn("Save over the original…", save(m.originalName), "", "Suggests the original name; Windows asks before replacing it."),
          cancel,
        );
      } else {
        this.buttons.append(btn("Save…", save(m.defaultName), "primary"), cancel);
      }
    }
    this.el.hidden = false;
    this.buttons.querySelector<HTMLButtonElement>("button")?.focus();
  }
}
