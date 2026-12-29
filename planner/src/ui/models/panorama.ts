// File › Models › Stitch a 360 panorama: pick the photos of one panorama spot (the planner's 360 spot, or the source
// photos DJI Fly keeps for a Sphere), stitch them off the page's thread, look around, save a 360 JPEG. Also opens any
// 360 picture to look at. The sums live in core/models/panorama.ts; this file draws and wires.
import { btn, h } from "../dom";
import { readPhotoMeta } from "../../core/models/photoMeta";
import { stitchBlockers } from "../../core/models/panorama";
import { fitForViewer, PanoViewer } from "./panoViewer";
import type { PanoIn, PanoMsg } from "./panoWorker";

interface Result { jpeg: Uint8Array; name: string; lines: string[]; warn: string[] }

export class PanoramaPane {
  private picked: { names: string[]; photos: PanoIn[]; blockers: string[]; skipped: number } | null = null;
  private result: Result | null = null;
  private busy = "";
  private viewer: PanoViewer | null = null;
  private canvas: HTMLCanvasElement | null = null;
  private facing = "";

  constructor(private rerender: () => void, private back: () => void) {}

  render(pane: HTMLElement): void {
    const api = window.planner;
    pane.append(h("div", { class: "models-row" }, btn("‹ Back", () => this.back(), "small"), h("h3", { style: "margin:0" }, "360 panorama")));
    if (this.busy) pane.append(h("p", { class: "models-busy", id: "pano-busy", role: "status" }, this.busy));
    const pick = btn(this.picked ? "Pick other photos…" : "Pick the panorama's photos…", () => void this.pick(), this.picked ? "" : "primary");
    pick.id = "pano-pick"; pick.disabled = !!this.busy || !api?.openPhotos;
    const open = btn("Open a 360 picture…", () => void this.openPicture());
    open.id = "pano-open"; open.disabled = !!this.busy || !api?.models;
    pane.append(h("div", { class: "models-row" }, pick, open),
      h("p", { class: "models-small" }, "Pick every photo taken at one panorama spot, straight from the drone's card: the planner's 360 spot (25 photos), or the photos DJI Fly keeps for a Sphere (the card's PANORAMA folder). They need the drone's camera angles, which DJI photos carry."));
    if (!api?.openPhotos) pane.append(h("p", { class: "models-warn" }, "Stitching needs the Windows app (the page in a browser can't read photos from the PC)."));
    if (this.picked && !this.result) {
      const p = this.picked;
      pane.append(h("p", { class: "models-summary", id: "pano-picked" }, `${p.photos.length} photo${p.photos.length === 1 ? "" : "s"} ready${p.skipped ? ` · ${p.skipped} couldn't be read` : ""}`));
      for (const b of p.blockers) pane.append(h("p", { class: "models-warn" }, b));
      const go = btn("Stitch the 360 picture", () => this.stitch(), "primary");
      go.id = "pano-stitch"; go.disabled = !!this.busy || p.blockers.length > 0;
      pane.append(go, h("p", { class: "models-small" }, "Takes about half a minute for 25 photos. The planner stays usable meanwhile."));
    }
    if (this.result) this.renderResult(pane, this.result);
  }

  private renderResult(pane: HTMLElement, r: Result): void {
    if (!this.canvas) {
      this.canvas = h("canvas", { class: "models-canvas", id: "pano-canvas", "aria-label": "360 picture. Drag to look around, wheel to zoom, double-click to face north." });
      try {
        this.viewer = new PanoViewer(this.canvas);
        this.viewer.onView = (f) => { this.facing = f; const el = document.getElementById("pano-facing"); if (el) el.textContent = f; };
        void createImageBitmap(new Blob([r.jpeg as BlobPart], { type: "image/jpeg" })).then((bmp) => this.viewer?.setPicture(fitForViewer(bmp, this.viewer.maxSide)));
      } catch {
        this.viewer = null;
      }
    }
    const view = this.viewer ? this.canvas : h("img", { class: "models-canvas", src: URL.createObjectURL(new Blob([r.jpeg as BlobPart], { type: "image/jpeg" })), alt: "Stitched 360 picture, flat" });
    const save = btn("Save 360 picture (JPEG)…", () => void this.save(), "primary");
    save.id = "pano-save"; save.disabled = !!this.busy || !window.planner?.models;
    pane.append(h("div", { class: "models-split" },
      h("div", { class: "models-viewer" }, view),
      h("div", { class: "models-side", id: "pano-report" },
        h("p", { class: "models-summary" }, r.name),
        h("p", { class: "models-small", id: "pano-facing" }, this.viewer ? this.facing || "Facing north, level" : "WebGL isn't available, so the picture is shown flat."),
        ...r.lines.map((l) => h("p", {}, l)), ...r.warn.map((l) => h("p", { class: "models-note-line" }, l)),
        save,
        h("p", { class: "models-small" }, "Drag to look around, wheel to zoom, double-click to face north. The saved JPEG is tagged as a 360 photo, so Google Photos, Facebook and most 360 viewers open it as one. It carries no GPS position."))));
    this.viewer?.draw();
  }

  private status(text: string): void {
    this.busy = text;
    const el = document.getElementById("pano-busy");
    if (el) el.textContent = text; else this.rerender();
  }

  private async pick(): Promise<void> {
    const api = window.planner!;
    const picked = await api.openPhotos!("Panorama photos");
    if (!picked) return;
    this.reset();
    const photos: PanoIn[] = [], names: string[] = [], metas: Array<{ yaw: number | null; pitch: number | null; f35: number | null }> = [];
    let skipped = 0;
    for (let i = 0; i < picked.names.length; i++) {
      this.status(`Reading photos… ${i + 1} of ${picked.names.length}`);
      const bytes = await api.readPhoto!(i).catch(() => null);
      if (!bytes) { skipped++; continue; }
      const m = readPhotoMeta(bytes);
      metas.push({ yaw: m.gimbalYawDeg, pitch: m.gimbalPitchDeg, f35: m.focal35Mm });
      names.push(picked.names[i]);
      photos.push({ bytes, yaw: m.gimbalYawDeg ?? 0, pitch: m.gimbalPitchDeg ?? 0, roll: m.gimbalRollDeg ?? 0, f35: m.focal35Mm ?? 0, zoom: m.digitalZoom });
    }
    this.busy = "";
    this.picked = { names, photos, blockers: stitchBlockers(metas), skipped: skipped + picked.dropped };
    this.rerender();
  }

  private stitch(): void {
    const p = this.picked!;
    this.status("Starting…");
    void import("./panoWorker?worker&inline").then(({ default: PanoWorker }) => {
      const worker = new PanoWorker();
      worker.onmessage = (e: MessageEvent<PanoMsg>) => {
        const m = e.data;
        if (m.kind === "progress") { this.status(`${m.stage}… ${Math.round(m.f * 100)}%`); return; }
        worker.terminate();
        this.busy = "";
        if (m.kind === "error") { window.alert(m.message); this.rerender(); return; }
        const worstTurn = Math.max(...m.turnsDeg), gainSpread = Math.round((Math.max(...m.gains) / Math.min(...m.gains) - 1) * 100);
        const lines = [
          `${p.photos.length - m.unreadable} photos stitched into a ${m.w} × ${m.h} picture.`,
          Number.isFinite(m.missDeg.median)
            ? `Lining up: the drone's camera angles were up to ${worstTurn.toFixed(1)}° off, which would show as doubled edges. After lining up, overlaps agree to ${m.missDeg.median.toFixed(2)}° typically and ${m.missDeg.worst.toFixed(2)}° at worst.`
            : "Lining up: no overlap between photos could be compared, so the photos are placed from the drone's camera angles alone. Look for doubled edges.",
          m.pairsUsed > 0 && Number.isFinite(gainSpread)
            ? `Brightness evened out between photos (they differed by up to ${gainSpread}%).`
            : "Brightness not evened out: no overlap between photos could be compared.",
        ];
        const warn: string[] = [];
        if (m.filled > 0.005) warn.push(`${Math.round(m.filled * 100)}% of the picture (mostly the sky overhead) wasn't in any photo and is filled in with plain sky colour, not photographed.`);
        if (m.pairsTotal === 0) warn.push("No photos overlap each other. Were they all taken from one spot, turning round? Photos from different spots can't make a 360 picture.");
        if (m.pairsUsed < m.pairsTotal) warn.push(`${m.pairsTotal - m.pairsUsed} of ${m.pairsTotal} overlapping pairs couldn't be compared (too thin an overlap, or plain sky, water or a blank field there); those photos rest on their other neighbours and the drone's angles.`);
        if (m.missDeg.worst > 1) warn.push("At least one overlap still disagrees by over a degree: look for a soft doubled edge there, most likely on things close below the drone. The drone drifting between photos, or something moving, causes it.");
        if (m.unreadable) warn.push(`${m.unreadable} photo${m.unreadable === 1 ? "" : "s"} couldn't be opened and ${m.unreadable === 1 ? "was" : "were"} left out.`);
        this.result = { jpeg: m.jpeg, name: `Panorama from ${p.names[0]}`, lines, warn };
        this.rerender();
      };
      worker.onerror = () => { worker.terminate(); this.busy = ""; window.alert("The panorama couldn't be stitched (the PC may be short of memory)."); this.rerender(); };
      worker.postMessage({ photos: p.photos });
    });
  }

  private async openPicture(): Promise<void> {
    const r = await window.planner!.models!.openFile("pano");
    if (!r) return;
    if ("error" in r) { window.alert(r.error); return; }
    this.reset();
    this.result = { jpeg: r.data, name: r.name, lines: ["A 360 picture opened to look at."], warn: [] };
    this.rerender();
  }

  private async save(): Promise<void> {
    const r = this.result!;
    const name = (this.picked?.names[0] ?? "panorama").replace(/\.[^.]+$/, "") + "-360";
    const saved = await window.planner!.models!.saveFile(name, "jpg", r.jpeg);
    if (saved) window.alert(`Saved ${saved.name}.`);
  }

  private reset(): void {
    this.viewer?.dispose(); this.viewer = null; this.canvas = null; this.result = null; this.picked = null; this.facing = "";
  }
}
