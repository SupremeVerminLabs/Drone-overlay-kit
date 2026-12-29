// File › Models › 6 Change: lay an earlier (or later) model of the same site over the open one and show what rose and
// what dropped, with areas, volumes and a picture to save. The sums live in core/models/change.ts; this draws and wires.
import { btn, h } from "../dom";
import { changeHeadline, changePixels, changeProblem, compareModels, MAX_SHIFT_M, type ChangeOptions, type ChangeResult } from "../../core/models/change";
import { fmtArea, fmtLength, fmtVolume } from "../../core/measure";
import type { PointCloud } from "../../core/models/pointCloud";

export interface ChangeHost {
  /** The model open in step 4, its name, and its version in the project (null for a file). */
  open(): { cloud: PointCloud; label: string; revision: number | null; surveyed: boolean } | null;
  /** Other versions of the project that have a point cloud. */
  versions(): Array<{ n: number; when: string }>;
  readVersion(n: number): Promise<{ cloud: PointCloud; label: string }>;
  readFile(): Promise<{ cloud: PointCloud; label: string } | null>;
  busy<T>(text: string, f: () => Promise<T>): Promise<T | undefined>;
  savePng(name: string, png: Uint8Array): Promise<void>;
}

const LIMITS: Array<[number, string]> = [[0.15, "6 in (0.15 m)"], [0.3, "1 ft (0.3 m)"], [0.5, "1.6 ft (0.5 m)"], [1, "3.3 ft (1 m)"]];

export class ChangePane {
  private other: { cloud: PointCloud; label: string; earlier: boolean } | null = null;
  private opts: ChangeOptions = { thresholdM: 0.3, fitShift: true, level: true };
  private result: ChangeResult | { error: string } | null = null;
  /** Which open model the result is for, so opening another model starts over. */
  private forCloud: PointCloud | null = null;

  constructor(private host: ChangeHost) {}

  render(pane: HTMLElement): void {
    pane.append(h("h3", {}, "Change between two visits"));
    const open = this.host.open();
    if (!open) { pane.append(h("p", {}, "Open a model first (step 4).")); return; }
    if (this.forCloud !== open.cloud) { this.other = null; this.result = null; this.forCloud = open.cloud; }
    pane.append(h("p", {}, `Open now: ${open.label}. Pick a model of the same place from another visit to see what rose (growth, new piles, fill) and what dropped (felled trees, dug-out or hauled-away material).`));
    const versions = this.host.versions().filter((v) => v.n !== open.revision);
    pane.append(h("div", { class: "models-row" },
      ...versions.map((v) => { const b = btn(`Version ${v.n} · ${v.when}`, () => void this.pickVersion(v.n, open.revision), "small"); b.id = `change-version-${v.n}`; return b; }),
      (() => { const b = btn("Open another model file (LAS, LAZ, PLY)…", () => void this.pickFile()); b.id = "change-open-file"; return b; })()));
    if (!this.other) {
      pane.append(h("p", { class: "models-small" }, "Both need a map reference: build them with GPS photos or ground control, or open files that state a UTM zone. Fly both visits the same way for the fairest comparison."));
      return;
    }
    const o = this.other;
    const when = h("select", { id: "change-when" }, h("option", { value: "earlier", selected: o.earlier }, "before this one"), h("option", { value: "later", selected: !o.earlier }, "after this one"));
    when.addEventListener("change", () => { o.earlier = when.value === "earlier"; this.recompute(); });
    const limit = h("select", { id: "change-limit" }, ...LIMITS.map(([m, t]) => h("option", { value: m, selected: m === this.opts.thresholdM }, t)));
    limit.addEventListener("change", () => { this.opts.thresholdM = Number(limit.value); this.recompute(); });
    const fit = h("input", { type: "checkbox", id: "change-fit", checked: this.opts.fitShift });
    fit.addEventListener("change", () => { this.opts.fitShift = fit.checked; this.recompute(); });
    const level = h("input", { type: "checkbox", id: "change-level", checked: this.opts.level });
    level.addEventListener("change", () => { this.opts.level = level.checked; this.recompute(); });
    pane.append(h("div", { class: "models-row" }, h("label", { class: "models-field" }, `${o.label} was made`, when), h("label", { class: "models-field" }, "Count as changed beyond", limit)),
      h("label", { class: "models-check" }, fit, ` Line the two up sideways (up to ${Math.round(MAX_SHIFT_M * 3.28084)} ft)`),
      h("label", { class: "models-check" }, level, " Match their heights on the ground that didn't change"),
      h("p", { class: "models-small" }, open.surveyed
        ? "Both lining up and matching heights assume most of the area didn't change. With ground control on both visits you can turn them off and trust the heights as built."
        : "Models scaled from the photos' GPS are often a few feet apart sideways and many feet apart in height between visits, so leave both on. Both assume most of the area didn't change."));
    const r = this.result;
    if (!r) return;
    if ("error" in r) { pane.append(h("p", { class: "models-warn", id: "change-error" }, r.error)); return; }
    const key = (c: string, t: string) => h("span", {}, h("i", { style: `background:${c}` }), t);
    pane.append(h("div", { class: "change-split" },
      h("div", { class: "change-map-box" }, h("div", { class: "change-legend" }, key("#5b7bff", "rose"), key("#ff5a3c", "dropped"), key("#969696", "no change"), h("span", { class: "models-small" }, "North is up")), this.picture(r)),
      this.facts(r)));
  }

  private facts(r: ChangeResult): HTMLElement {
    const u = "real" as const;
    const rows: Array<[string, string]> = [
      ["Compared", `${fmtArea(r.sharedM2, u)} both models cover, in squares of ${fmtLength(r.cellM, u)}`],
      ["Rose", r.raisedM2 ? `${fmtArea(r.raisedM2, u)} · ${fmtVolume(r.raisedM3, u)} added · up to ${fmtLength(r.maxRiseM, u)}` : "nothing"],
      ["Dropped", r.loweredM2 ? `${fmtArea(r.loweredM2, u)} · ${fmtVolume(r.loweredM3, u)} gone · up to ${fmtLength(r.maxDropM, u)}` : "nothing"],
    ];
    if (this.opts.fitShift) rows.push(["Lined up", r.shift.x || r.shift.y ? `the later model moved ${fmtLength(Math.abs(r.shift.x), u)} ${r.shift.x >= 0 ? "east" : "west"}, ${fmtLength(Math.abs(r.shift.y), u)} ${r.shift.y >= 0 ? "north" : "south"}` : "already in line"]);
    if (this.opts.level) rows.push(["Heights matched", `the later model ${r.levelM >= 0 ? "lowered" : "raised"} by ${fmtLength(Math.abs(r.levelM), u)}`]);
    rows.push(["Mismatch where nothing changed", `about ${fmtLength(r.noiseM, u)}`]);
    const noisy = r.noiseM > r.thresholdM / 2;
    const save = btn("Save picture…", () => void this.save(r), "primary");
    save.id = "change-save";
    return h("div", { class: "models-side", id: "change-report" },
      h("p", { class: "models-quality-head", id: "change-headline" }, changeHeadline(r)),
      h("table", { class: "models-quality-table" }, ...rows.map(([k, v]) => h("tr", {}, h("th", {}, k), h("td", {}, v)))),
      noisy ? h("p", { class: "models-warn", id: "change-noisy" }, `The two models disagree by about ${fmtLength(r.noiseM, u)} even where nothing changed, so changes near the limit may be noise. Pick a bigger limit, or rebuild both with ground control.`) : null,
      h("p", { class: "models-small" }, "Empty where either model has no points. Thin bands along walls and tree edges are usually the two models not quite lining up. Volumes come from the top surface, so growth in tree crowns counts too, and they carry the models' scale error (see Measure on step 4)."),
      h("div", { class: "models-row" }, save));
  }

  private picture(r: ChangeResult): HTMLCanvasElement {
    const cv = h("canvas", { class: "change-map", id: "change-canvas", width: r.cols, height: r.rows, "aria-label": `Change map, north up. ${changeHeadline(r)}` });
    cv.getContext("2d")?.putImageData(new ImageData(changePixels(r) as Uint8ClampedArray<ArrayBuffer>, r.cols, r.rows), 0, 0);
    return cv;
  }

  private async pickVersion(n: number, openN: number | null): Promise<void> {
    await this.host.busy("Opening the other model…", async () => {
      const m = await this.host.readVersion(n);
      this.other = { ...m, earlier: openN == null || n < openN };
      await this.computeNow();
    });
  }

  private async pickFile(): Promise<void> {
    await this.host.busy("Opening the other model…", async () => {
      const m = await this.host.readFile();
      if (!m) return;
      this.other = { ...m, earlier: true };
      await this.computeNow();
    });
  }

  private recompute(): void { void this.host.busy("Comparing the two models…", () => this.computeNow()); }

  private async computeNow(): Promise<void> {
    const open = this.host.open();
    if (!open || !this.other) return;
    await new Promise((r) => setTimeout(r, 0)); // let the busy line show before the sums hold the page
    const [earlier, later] = this.other.earlier ? [this.other.cloud, open.cloud] : [open.cloud, this.other.cloud];
    const problem = changeProblem(earlier, later);
    this.result = problem ? { error: problem } : compareModels(earlier, later, this.opts);
  }

  private async save(r: ChangeResult): Promise<void> {
    await this.host.busy("Making the picture…", async () => {
      const k = Math.max(1, Math.floor(1400 / Math.max(r.cols, r.rows)));
      const w = Math.max(640, r.cols * k), top = 50, foot = 96;
      const cv = new OffscreenCanvas(w, r.rows * k + top + foot), g = cv.getContext("2d")!;
      g.fillStyle = "#111418"; g.fillRect(0, 0, cv.width, cv.height);
      const map = new OffscreenCanvas(r.cols, r.rows);
      map.getContext("2d")!.putImageData(new ImageData(changePixels(r) as Uint8ClampedArray<ArrayBuffer>, r.cols, r.rows), 0, 0);
      g.imageSmoothingEnabled = false;
      g.drawImage(map, 0, top, r.cols * k, r.rows * k);
      g.fillStyle = "#eef"; g.font = "24px sans-serif";
      const open = this.host.open();
      g.fillText(`Change: ${this.other?.earlier ? `${this.other.label} to ${open?.label}` : `${open?.label} to ${this.other?.label}`}`, 16, 34);
      g.font = "16px sans-serif";
      const y = top + r.rows * k + 26;
      g.fillText(`${changeHeadline(r)} North is up. Limit ${fmtLength(r.thresholdM, "real")}.`, 16, y);
      g.fillText(`Rose: ${fmtVolume(r.raisedM3, "real")}. Dropped: ${fmtVolume(r.loweredM3, "real")}. Mismatch where nothing changed: about ${fmtLength(r.noiseM, "real")}.`, 16, y + 24);
      g.fillStyle = "#5b7bff"; g.fillRect(16, y + 40, 16, 16); g.fillStyle = "#ff5a3c"; g.fillRect(110, y + 40, 16, 16); g.fillStyle = "#969696"; g.fillRect(224, y + 40, 16, 16);
      g.fillStyle = "#eef"; g.fillText("rose", 38, y + 54); g.fillText("dropped", 132, y + 54); g.fillText("no change", 246, y + 54);
      await this.host.savePng("change-map", new Uint8Array(await (await cv.convertToBlob({ type: "image/png" })).arrayBuffer()));
    });
  }
}
