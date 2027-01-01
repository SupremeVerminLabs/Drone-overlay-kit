// File › Models › Check for missed photos: pick the flight's photos, see which photo spots of the open mission have no photo
// file, and open a new mission that takes those again. The matching and the new mission live in core/missedPhotos.ts.
import { btn, h } from "../dom";
import { fmtShortDistance } from "../units";
import { readPhotoMeta } from "../../core/models/photoMeta";
import { missedReport, plannedPhotos, repairPlan, runsOf, takenPhoto, type MissedReport, type PlannedPhoto, type SpotState, type TakenPhoto } from "../../core/missedPhotos";
import type { LatLon, Plan, RawWaypoint, RouteWaypoint } from "../../core/types";

export interface MissedHost {
  /** The open mission and its route, worked out now. */
  flown(): { plan: Plan; raw: RawWaypoint[]; route: RouteWaypoint[] };
  /** Opens a repair as a new, unsaved mission, asking first when the open one has unsaved changes. False when the pilot says no. */
  openRepair(plan: Plan): boolean;
  /** Marks places on the map (none clears them). */
  showHints(tags: Array<{ at: LatLon; text: string }>): void;
}

const count = (n: number, one: string, many = `${one}s`) => `${n.toLocaleString("en-US")} ${n === 1 ? one : many}`;

export class MissedPhotosPane {
  private photos: TakenPhoto[] = [];
  private unreadable = 0;
  private leftOut = 0;
  private busy = "";
  private stopped = false;
  private onMap = false;
  /** The last answer, for the photos and mission it was worked out from. */
  private last: { key: string; report: MissedReport } | null = null;
  /** Runs of "can't tell" spots the pilot added, by first spot. */
  private added = new Set<number>();

  constructor(private rerender: () => void, private back: () => void, private close: () => void, private host: () => MissedHost) {}

  render(pane: HTMLElement): void {
    const api = window.planner, { plan, raw, route } = this.host().flown(), { spots, notChecked } = plannedPhotos(plan, raw, route);
    pane.append(h("div", { class: "models-row" }, this.button("‹ Back", "missed-back", () => this.back(), "small", !!this.busy), h("h3", { style: "margin:0" }, "Check for missed photos")),
      h("p", {}, "Open the mission that was flown, then pick the photos from that flight. Each photo is matched to a photo spot by where and when it was taken. Nothing is sent anywhere."),
      h("p", { class: "models-note-line", id: "missed-limits" }, "This checks that a photo file exists for each spot. It doesn't check that the photo is sharp or aimed right."));
    if (!api?.openPhotos || !api.readPhoto) { pane.append(h("p", { class: "models-warn" }, "This needs the Windows app (the page in a browser can't read photos from the card).")); return; }
    if (this.busy) {
      pane.append(h("p", { class: "models-busy", id: "missed-busy", role: "status" }, this.busy), this.button("Stop", "missed-stop", () => { this.stopped = true; }, ""));
      return;
    }
    pane.append(h("p", { class: "models-summary", id: "missed-mission" }, spots.length ? `Open mission: ${plan.name.trim() || "Untitled"}, ${count(spots.length, "photo spot")}.` : "The open mission has no photo spots that can be checked. Open the mission that was flown first."),
      ...(notChecked ? [h("p", { class: "models-small" }, `${count(notChecked, "photo")} of its panoramas, facades and inspection spots can't be checked: several are taken from one place.`)] : []));
    if (!spots.length) return;
    pane.append(h("div", { class: "models-row" }, this.button(this.photos.length ? "Add more photos" : "Pick photos", "missed-pick", () => void this.pick(), this.photos.length ? "" : "primary"),
      ...(this.photos.length || this.unreadable ? [this.button("Start over", "missed-clear", () => { this.clear(); this.rerender(); }, "")] : [])),
      h("p", { class: "models-small" }, "Pick the original photos from every flight of this mission, up to 400 at a time. Add the rest with Add more photos."));
    if (!this.photos.length && !this.unreadable) return;
    this.result(pane, plan, spots);
  }

  private result(pane: HTMLElement, plan: Plan, spots: PlannedPhoto[]): void {
    const r = this.report(spots), n = (s: SpotState) => r.states.filter((x) => x === s).length;
    const notes = [
      this.leftOut ? `${count(this.leftOut, "photo")} picked but left out (400 at a time). Pick them with Add more photos.` : "",
      this.unreadable ? `${count(this.unreadable, "file")} couldn't be read.` : "",
      r.noPosition ? `${count(r.noPosition, "photo has", "photos have")} no position.` : "",
      r.noTime ? `${count(r.noTime, "photo has", "photos have")} no time.` : "",
      r.usable > r.fit && !r.problem ? `${count(r.usable - r.fit, "photo doesn't", "photos don't")} belong to this route.` : "",
    ].filter(Boolean);
    if (r.problem) { pane.append(h("p", { class: "models-warn", id: "missed-summary" }, r.problem), ...notes.map((t) => h("p", {}, t))); return; }
    const missing = runsOf(spots, r.states, "missing"), unsure = runsOf(spots, r.states, "unsure");
    pane.append(h("p", { class: "models-summary", id: "missed-summary" }, `${count(n("photo"), "spot has", "spots have")} a photo file. ${count(n("missing"), "has", "have")} none. ${count(n("unsure"), "spot", "spots")} can't be told.`),
      h("p", { class: "models-small" }, `${count(r.photos, "photo")} looked at.${r.typicalOffM == null ? "" : ` Half of them sit within ${fmtShortDistance(r.typicalOffM)} of their spot.`}`),
      ...notes.map((t) => h("p", {}, t)));
    if (!missing.length && !unsure.length) return;
    if (missing.length) pane.append(h("h4", {}, "No photo file found"),
      h("div", { class: "models-checks", id: "missed-missing" }, ...missing.map((run) => h("div", {}, runText(spots, run)))),
      h("p", {}, "The photo may have been taken and not copied. Look on the drone's card and in other folders before you fly again."));
    if (unsure.length) pane.append(h("h4", {}, "Can't tell"),
      h("p", {}, "Photos near these spots could belong to more than one of them: they sit too far off for spots this close, share a second with another photo, were taken out of order, or have no position or time. Look at the photos yourself, and tick the spots you want to take again."),
      h("div", { class: "models-checks", id: "missed-unsure" }, ...unsure.map((run) => {
        const box = h("input", { type: "checkbox", checked: this.added.has(run[0]) });
        box.addEventListener("change", () => { if (box.checked) this.added.add(run[0]); else this.added.delete(run[0]); this.rerender(); });
        return h("label", { class: "models-check" }, box, runText(spots, run));
      })));
    const all = [...missing, ...unsure.filter((run) => this.added.has(run[0]))];
    const chosen = all.flatMap(([a, b]) => Array.from({ length: b - a + 1 }, (_, k) => a + k));
    pane.append(h("div", { class: "models-row" },
      this.button("Show on the map", "missed-map", () => this.map(spots, missing, unsure), ""),
      ...(this.onMap ? [this.button("Take off the map", "missed-unmap", () => { this.unmap(); this.rerender(); }, "")] : []),
      this.button(`Make a mission for ${count(chosen.length, "photo")}`, "missed-repair", () => this.repair(plan, spots, chosen), "primary", !chosen.length)),
      h("p", { class: "models-small" }, "It opens as a new mission, with the photo spot before and after each gap so the new photos overlap the old ones. Your file stays as it is. Anything you accepted for the first route, such as an obstacle or flying under a power line, isn't carried over: go through the checks again."));
  }

  private report(spots: PlannedPhoto[]): MissedReport {
    // A file that couldn't be read may be any spot's photo, like one with no position and no time.
    const taken = [...this.photos, ...Array.from({ length: this.unreadable }, () => ({ name: "", lat: null, lon: null, takenAt: null }))];
    const key = JSON.stringify([taken.length, spots]);
    if (this.last?.key !== key) { this.last = { key, report: missedReport(spots, taken) }; this.added.clear(); }
    return this.last.report;
  }

  private repair(plan: Plan, spots: PlannedPhoto[], chosen: number[]): void {
    if (!this.host().openRepair(repairPlan(plan, spots, chosen))) return;
    this.clear();
    this.back();
    this.close();
  }

  private map(spots: PlannedPhoto[], missing: Array<[number, number]>, unsure: Array<[number, number]>): void {
    this.onMap = true;
    const tag = (word: string) => (run: [number, number]) => ({ at: spots[run[0]], text: `${word}: ${range(spots, run)}` });
    this.host().showHints([...missing.map(tag("No photo")), ...unsure.map(tag("Can't tell"))]);
    this.close();
  }

  private unmap(): void { if (this.onMap) this.host().showHints([]); this.onMap = false; }

  private clear(): void { this.photos = []; this.unreadable = 0; this.leftOut = 0; this.last = null; this.added.clear(); this.unmap(); }

  private button(text: string, id: string, f: () => void, cls: string, disabled = false): HTMLButtonElement {
    const b = btn(text, f, cls);
    b.id = id; b.disabled = disabled;
    return b;
  }

  private async pick(): Promise<void> {
    const api = window.planner!, picked = await api.openPhotos!("Photos from the flight");
    if (!picked) return;
    this.stopped = false;
    const read: TakenPhoto[] = [];
    let bad = 0;
    for (let i = 0; i < picked.names.length && !this.stopped; i++) {
      this.busy = `Reading photo ${i + 1} of ${picked.names.length}`;
      const el = document.getElementById("missed-busy");
      if (el) el.textContent = this.busy; else this.rerender();
      const bytes = await api.readPhoto!(i).catch(() => null);
      const meta = bytes && readPhotoMeta(bytes);
      if (meta && (meta.widthPx || meta.takenAt)) read.push(takenPhoto(picked.names[i], meta)); else bad++;
    }
    this.busy = "";
    // Half a card would read as missed photos, so a stopped pick adds nothing.
    if (!this.stopped) { this.photos.push(...read); this.unreadable += bad; this.leftOut = picked.dropped; this.last = null; }
    this.rerender();
  }
}

const range = (spots: PlannedPhoto[], [a, b]: [number, number]) => (a === b ? `${spots[a].index + 1}` : `${spots[a].index + 1} to ${spots[b].index + 1}`);
const runText = (spots: PlannedPhoto[], run: [number, number]) => `${run[0] === run[1] ? "Spot" : "Spots"} ${range(spots, run)}${run[0] === run[1] ? "" : ` (${run[1] - run[0] + 1} photos)`}`;
