// The 3D view's "Low clearance" section: the review list (core/clearanceReview.ts) with a button per place that jumps
// there, and the height profile under it. For looking only: it reads the plan and never writes to it.
import { clearanceReview, placeAt, type ClearanceReview, type ReviewData, type ReviewSpot } from "../core/clearanceReview";
import type { LatLon } from "../core/types";
import { entryText, entryUnit, fmtEntry, fmtShortDistance, fromEntry } from "../ui/units";
import { PROFILE_KEY, profileSvg } from "./reviewProfile";

/** One row's words: what is there, a note on it, and the colour class. Unknown never gets a colour that reads as fine. */
export function spotText(s: ReviewSpot, bufferM: number): { title: string; note: string; cls: "warn3" | "bad3" } {
  const len = (m: number) => fmtEntry("len", m);
  if (!s.at) return { title: s.kind === "home" ? "Whole path: unknown" : "Power lines, towers and buildings: unknown", note: s.why ?? "", cls: "bad3" };
  const over = s.gapM == null ? "" : `${len(Math.abs(s.gapM))} ${s.gapM < 0 ? "below" : "above"}`, cls = s.gapM != null && s.gapM >= 0 ? "warn3" : "bad3";
  if (s.kind === "ground" || s.kind === "home") return s.gapM == null
    ? { title: `Ground height unknown for ${len(s.lengthM ?? 0)}`, note: "No clearance can be worked out here.", cls }
    : { title: `${over} bare ground`, note: "No lidar here, so treetops and roofs are unknown.", cls };
  if (s.kind === "surface") return s.gapM == null
    ? { title: `Treetops and roofs unknown for ${len(s.lengthM ?? 0)}`, note: `Lidar is missing for some or all of the ground within ${len(bufferM)} of the path.`, cls }
    : { title: `${over} the lidar surface`, note: `Highest treetop, roof or rising ground within ${len(bufferM)} of the path, along ${len(s.lengthM ?? 0)} of it.`, cls };
  const note = [
    s.gapM == null && "The ground height under it isn't known.",
    s.assumed && "Its height isn't in the map data, so one is assumed.",
    s.under && "You planned to fly under it; this is measured to its top.",
  ].filter(Boolean).join(" ");
  const name = s.name ?? "Obstacle";
  return { title: s.gapM == null ? `${name}: clearance unknown` : `${over} the top of: ${name}`, note, cls };
}

/** "2 low, 1 unknown." or, with nothing to list, words that don't promise the path is clear. */
export function summaryText(r: ClearanceReview): string {
  const unknown = r.spots.filter((s) => s.gapM == null).length, low = r.spots.length - unknown;
  if (!r.spots.length) return `Nothing closer than ${fmtEntry("len", r.thresholdM)} in the data loaded here. That isn't proof the path is clear.`;
  return `${low} low, ${unknown} unknown.`;
}

export interface ReviewHost {
  data(): ReviewData;
  /** The line drawn now, metres above home. */
  path(): Array<LatLon & { altM: number }>;
  /** What the list starts at, metres. */
  startM: number;
  jump(leg: number, t: number): void;
}

/** Fills the section. refresh: the path or the data changed. mark: the drone is at this place on the path. */
export function mountReview(box: HTMLDetailsElement, host: ReviewHost): { refresh(): void; mark(leg: number, t: number): void } {
  let thresholdM = host.startM, last: ClearanceReview | null = null, stale = true, timer = 0, watch = 0, here = { leg: 0, t: 0 };
  const p = (cls: string, text = "") => Object.assign(document.createElement("p"), { className: cls, textContent: text });
  const input = Object.assign(document.createElement("input"), { type: "number", min: "0", step: "1", value: entryText("len", thresholdM) });
  const label = document.createElement("label");
  label.append("List places closer than ", input, ` ${entryUnit("len")}`);
  const about = p("hint3", "For looking only: it never changes, hides or accepts a mission check, and a place that isn't listed isn't proven clear.");
  const more = document.createElement("details");
  more.className = "more3";
  more.append(Object.assign(document.createElement("summary"), { textContent: "What it covers and the colours" }), p("hint3", "The path from its first spot on, not the climb from launch. Treetops and roofs are read from lidar, which can be years old and misses thin wires; bare ground is a separate layer. Power lines and towers come from the map data and your own heights, measured to their tops."));
  more.insertAdjacentHTML("beforeend", PROFILE_KEY);
  const sum = p(""), list = document.createElement("div"), chart = document.createElement("div");
  sum.setAttribute("role", "status");
  list.style.cssText = "max-height:clamp(96px,calc(100vh - 672px),340px);overflow:auto" // fits a 1366 x 768 screen without the panel scrolling;
  about.style.margin = sum.style.margin = "5px 0";
  box.append(label, about, sum, chart, list, more);

  function run() {
    if (!stale || !box.open || !box.isConnected) return;
    stale = false;
    const path = host.path(), d = host.data(), scroll = list.scrollTop;
    follow(path);
    list.replaceChildren();
    chart.replaceChildren();
    last = path.length ? clearanceReview(path, thresholdM, d) : null;
    if (!last) return void (sum.textContent = "No path to review yet.");
    const r = last;
    sum.textContent = summaryText(r);
    chart.innerHTML = profileSvg(r); // numbers and fixed words only
    for (const s of r.spots) {
      const t = spotText(s, d.surface.bufferM ?? 0), row = document.createElement(s.at ? "button" : "div");
      row.style.cssText = "display:block;width:100%;text-align:left;margin:4px 0";
      const where = s.at ? ` · at ${fmtShortDistance(r.cumM[s.at.leg] + (r.cumM[s.at.leg + 1] - r.cumM[s.at.leg]) * s.at.t)}` : "";
      const title = Object.assign(document.createElement("span"), { className: t.cls, textContent: t.title });
      const note = Object.assign(document.createElement("small"), { textContent: t.note });
      note.style.cssText = "text-transform:none;letter-spacing:0;font-weight:400";
      row.append(title, where, note);
      if (s.at) { const at = s.at; row.onclick = () => host.jump(at.leg, at.t); }
      list.append(row);
    }
    list.scrollTop = scroll;
    head();
  }
  /** Known obstacles can finish loading without the 3D view being told, so an open list looks for that every 2 s. */
  function follow(path: LatLon[]) {
    const key = () => { const d = host.data(); return `${d.obstacles.length} ${d.obstaclesUnknown(path)}`; };
    const was = key();
    clearInterval(watch);
    watch = window.setInterval(() => {
      if (!box.open || !box.isConnected) { clearInterval(watch); stale = true; } else if (key() !== was) refresh();
    }, 2000);
  }
  /** Moves the profile's cursor to where the drone is. */
  function head() {
    const c = last?.cumM, mark = chart.querySelector("[data-head]");
    if (!c || !mark || here.leg + 1 >= c.length) return;
    const x = String(((c[here.leg] + (c[here.leg + 1] - c[here.leg]) * here.t) / (c[c.length - 1] || 1)) * 1000);
    mark.setAttribute("x1", x);
    mark.setAttribute("x2", x);
  }
  const refresh = () => {
    stale = true;
    clearTimeout(timer);
    timer = window.setTimeout(run, 200);
  };
  input.onchange = () => {
    const m = fromEntry("len", input.valueAsNumber);
    if (m >= 0) thresholdM = m;
    input.value = entryText("len", thresholdM);
    refresh();
  };
  box.addEventListener("toggle", run);
  chart.onclick = (e) => {
    const b = chart.firstElementChild?.getBoundingClientRect();
    if (!last || last.cumM.length < 2 || !b?.width) return;
    const at = placeAt(last.cumM, ((e.clientX - b.left) / b.width) * last.cumM[last.cumM.length - 1]);
    host.jump(at.leg, at.t);
  };
  return {
    refresh,
    mark(leg, t) {
      here = { leg, t };
      head();
    },
  };
}
