// The Checks tab's "Height checks" (pack 07 P04): one row per ground-data gap or low-clearance leg, each naming its
// place on the route. Clicking a row pans and zooms the map there and marks it on the profile. The rows come from
// core/checks.ts heightChecks, the same list the save review shows.
import type { Check } from "../core/checks";
import type { Computed } from "./compute";
import { btn, h } from "./dom";
import { icon } from "./icons";

/** Most rows drawn; the rest are counted (a big grid can have hundreds of low legs). */
const MAX_ROWS = 60;

/** One clickable check row, shared with the save review. */
export function checkRow(c: Check, onClick: ((c: Check) => void) | null, selected = false): HTMLElement {
  const title = c.title ? `${c.where} · ${c.title}` : c.where;
  const text = h("span", { class: "ck-text" }, h("span", { class: "ck-title" }, title), h("span", { class: "ck-detail" }, c.detail));
  const kids: (Node | string)[] = [h("span", { class: "ck-icon" }, icon(c.level === "info" ? "info" : "triangle", 18)), text];
  if (onClick && c.location) kids.push(h("span", { class: "ck-go" }, icon("right", 18)));
  const row = h(onClick && c.location ? "button" : "div", {
    class: `check-row ${c.level}${selected ? " sel" : ""}${onClick && c.location ? "" : " static"}`,
    "data-check": c.id,
    title: onClick && c.location ? `${c.consequence} Click to show it on the map.` : c.consequence,
  }, ...kids);
  if (onClick && c.location) {
    (row as HTMLButtonElement).type = "button";
    row.addEventListener("click", () => onClick(c));
  }
  return row;
}

export class ChecksPanel {
  private list = h("div", { class: "check-list", id: "height-checks" });
  private intro = h("p", { class: "note" }, "Select a row to locate it on the map.");
  private selected: string | null = null;
  private last: Computed | null = null;
  /** A row was clicked: show its place on the map. */
  onLocate: (c: Check) => void = () => {};
  /** "Review all checks": the save review. */
  onReview: () => void = () => {};

  constructor(root: HTMLElement) {
    const review = btn("Review all checks", () => this.onReview(), "outline wide", "Every check with its place and what it means, before saving");
    review.prepend(icon("list", 18));
    review.id = "btn-review-checks";
    root.replaceChildren(h("section", { class: "block", id: "checks-block" },
      h("h2", {}, "Height checks"),
      this.intro,
      this.list,
      review,
    ));
  }

  /** The row that was last located, kept highlighted. */
  select(id: string | null): void {
    this.selected = id;
    if (this.last) this.update(this.last);
  }

  update(c: Computed): void {
    this.last = c;
    const rows = c.heightChecks;
    this.list.replaceChildren();
    if (!rows.length) {
      const why = c.route.length === 0 ? "Add a shape to see height checks."
        : c.heights.state === "loading" ? "Ground heights are loading."
          : c.heights.state === "unavailable" || c.takeoffGroundM == null ? "Ground heights aren't loaded, so clearance can't be checked yet."
            : "No gaps in the ground data, and every leg clears the sampled ground by at least 33 ft (10 m). Trees, wires and buildings aren't in the data.";
      // a pass only once there is a route and its heights were checked; otherwise a neutral line with no tick
      const passed = c.route.length > 0 && c.heights.state !== "loading" && c.heights.state !== "unavailable" && c.takeoffGroundM != null;
      this.list.append(passed ? h("div", { class: "check-ok" }, icon("check", 18), why) : h("div", { class: "check-empty" }, why));
      this.intro.hidden = true;
      return;
    }
    this.intro.hidden = false;
    for (const r of rows.slice(0, MAX_ROWS)) this.list.append(checkRow(r, (x) => { this.selected = x.id; this.onLocate(x); this.update(c); }, r.id === this.selected));
    if (rows.length > MAX_ROWS) this.list.append(h("div", { class: "check-more" }, `…and ${rows.length - MAX_ROWS} more. Review all checks lists every one.`));
  }
}
