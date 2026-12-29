// File › Models › Look for likely problems in photos (docs/PHOTO_HINTS.md): pick photos from the drone's card, let the
// model look them over, tick the hints worth keeping, put them on the map and in the inspection report. The sums live in
// core/models/photoHints.ts and the model runs in electron/hintsWorker.ts; this file draws and wires.
import { btn, h } from "../dom";
import { fmtHeight } from "../units";
import { readPhotoMeta, type PhotoMeta } from "../../core/models/photoMeta";
import { addToReport, HINT_LABEL, hintsReport, hintsSection, MODEL, mergeHits, MIN_SCORE, readTile, SHOW_SCORE, SIDE, tilesFor, type Hit } from "../../core/models/photoHints";

interface Looked { n: number; name: string; meta: PhotoMeta; jpeg: Blob; url: string; hits: Array<Hit & { keep: boolean }> }
export interface HintTag { at: { lat: number; lon: number }; text: string }

const SHRUNK = 1600;
const count = (n: number, one: string) => `${n} ${one}${n === 1 ? "" : "s"}`;

async function base64(b: Blob): Promise<string> {
  const bytes = new Uint8Array(await b.arrayBuffer());
  let s = "";
  for (let i = 0; i < bytes.length; i += 8192) s += String.fromCharCode(...bytes.subarray(i, i + 8192));
  return btoa(s);
}

export class PhotoHintsPane {
  private ready: boolean | null = null;
  private busy = "";
  private stopped = false;
  private onMap = false;
  private min = SHOW_SCORE;
  private photos: Looked[] = [];
  private summary: string[] = [];

  constructor(private rerender: () => void, private back: () => void, private showOnMap: (tags: HintTag[]) => void) {
    window.planner?.hints?.onProgress((f) => this.status(`Downloading the model… ${Math.round(f * 100)}%`));
  }

  render(pane: HTMLElement): void {
    const api = window.planner?.hints;
    pane.append(h("div", { class: "models-row" }, this.button("‹ Back", "hints-back", () => this.back(), !!this.busy, "small"), h("h3", { style: "margin:0" }, "Look for likely problems in photos")),
      h("p", {}, "Looks over full-size photos for likely cracks, rust, missing or loose parts, plants on lines and standing water. These are hints to review, not findings: the program is often wrong, and it misses things."));
    if (!api) { pane.append(h("p", { class: "models-warn" }, "This needs the Windows app (the page in a browser can't run the model).")); return; }
    if (this.busy) {
      pane.append(h("p", { class: "models-busy", id: "hints-busy", role: "status" }, this.busy), this.button("Stop", "hints-stop", () => { this.stopped = true; void api.stop(); }, false, ""));
      return;
    }
    if (this.ready === null) { void api.ready().then((r) => { this.ready = r; this.rerender(); }); return; }
    if (!this.ready) {
      pane.append(h("p", {}, `The first time, the planner downloads the model (${Math.round(MODEL.bytes / 1e6)} MB, OWLv2 by Google, free, Apache 2.0 licence) from huggingface.co. After that it works with no internet, and your photos never leave this PC.`),
        this.button("Download the model", "hints-get", () => void this.get(), false));
      return;
    }
    pane.append(this.button(this.photos.length || this.summary.length ? "Pick other photos…" : "Pick photos…", "hints-pick", () => void this.pick(), false, this.photos.length ? "" : "primary"),
      h("p", { class: "models-small" }, "Pick the original photos, straight from the drone's card. Each 12 MP photo takes about half a minute on a typical PC; the planner stays usable meanwhile."));
    if (this.summary.length) pane.append(h("div", { id: "hints-summary" }, ...this.summary.map((s) => h("p", { class: "models-summary" }, s))));
    if (!this.photos.length) return;
    const slider = h("input", { type: "range", id: "hints-min", min: MIN_SCORE * 100, max: 80, step: 5, value: Math.round(this.min * 100) });
    slider.addEventListener("change", () => { this.min = Number(slider.value) / 100; this.rerender(); document.getElementById("hints-min")?.focus(); });
    const shown = this.shown(), kept = shown.reduce((n, p) => n + p.hits.filter((x) => x.keep).length, 0);
    pane.append(
      h("label", { class: "models-field" }, `Show hints from ${Math.round(this.min * 100)}% confidence: ${count(shown.reduce((n, p) => n + p.hits.length, 0), "hint")} in ${count(shown.length, "photo")}`, slider),
      h("p", {}, "Look at each one and tick the hints worth keeping. Only ticked hints go in the report. On the map, each mark is where the drone was when it took the photo, not the spot itself."),
      h("div", { class: "models-row" },
        this.button("Show on the map", "hints-map", () => this.map(), !shown.some((p) => p.meta.lat != null)),
        ...(this.onMap ? [this.button("Take off the map", "hints-unmap", () => { this.unmap(); this.rerender(); }, false, "")] : []),
        this.button(`Add ${kept} to an inspection report…`, "hints-report", () => void this.report(true), !kept),
        this.button("Save as its own report…", "hints-save", () => void this.report(false), !kept, "")),
      ...shown.map((p) => this.card(p)));
  }

  /** Photos with hints at or over the chosen confidence, and only those hints. The hints are the same objects, so ticks stay. */
  private shown(): Looked[] {
    return this.photos.map((p) => ({ ...p, hits: p.hits.filter((x) => x.score >= this.min) })).filter((p) => p.hits.length);
  }

  private card(p: Looked): HTMLElement {
    const boxes = p.hits.map((x, i) => h("div", { class: "hint-box", style: `left:${x.box[0] * 100}%;top:${x.box[1] * 100}%;width:${(x.box[2] - x.box[0]) * 100}%;height:${(x.box[3] - x.box[1]) * 100}%` }, h("span", {}, String(i + 1))));
    const rows = p.hits.map((x, i) => {
      const c = h("input", { type: "checkbox", checked: x.keep });
      c.addEventListener("change", () => { x.keep = c.checked; this.rerender(); });
      return h("label", { class: "models-check" }, c, ` ${i + 1}. ${HINT_LABEL[x.kind]}, confidence ${Math.round(x.score * 100)}%`);
    });
    return h("section", { class: "models-card hint-card" }, h("h4", {}, `P${p.n} · ${p.name}`),
      h("div", { class: "hint-pic" }, h("img", { src: p.url, alt: `${p.name} with ${count(p.hits.length, "hint")}` }), ...boxes),
      ...rows, ...(p.meta.lat == null ? [h("p", { class: "models-small" }, "No GPS position in this photo, so it isn't on the map.")] : []));
  }

  private button(text: string, id: string, f: () => void, disabled: boolean, cls = "primary"): HTMLButtonElement {
    const b = btn(text, f, cls);
    b.id = id; b.disabled = disabled;
    return b;
  }

  private status(text: string): void {
    this.busy = text;
    const el = document.getElementById("hints-busy");
    if (el) el.textContent = text; else this.rerender();
  }

  private async get(): Promise<void> {
    this.status("Downloading the model… 0%");
    const r = await window.planner!.hints!.get();
    this.busy = ""; this.ready = null;
    if (r.error && r.error !== "Stopped.") window.alert(`The model couldn't be downloaded: ${r.error}`);
    this.rerender();
  }

  private async pick(): Promise<void> {
    const api = window.planner!;
    const picked = await api.openPhotos!("Photos to look over");
    if (!picked) return;
    for (const p of this.photos) URL.revokeObjectURL(p.url);
    this.photos = []; this.summary = []; this.stopped = false;
    this.unmap();
    let done = 0, unread = 0, error = "";
    const started = Date.now();
    for (let i = 0; i < picked.names.length && !this.stopped && !error; i++) {
      const left = done ? ` · about ${Math.max(1, Math.round(((Date.now() - started) / done) * (picked.names.length - i) / 60000))} min left` : "";
      this.status(`Looking at photo ${i + 1} of ${picked.names.length}${left}`);
      const bytes = await api.readPhoto!(i).catch(() => null);
      const bmp = bytes && (await createImageBitmap(new Blob([bytes as BlobPart], { type: "image/jpeg" })).catch(() => null));
      if (!bytes || !bmp) { unread++; continue; }
      try {
        const hits = await this.look(bmp);
        done++;
        if (hits.length) {
          const k = Math.min(1, SHRUNK / Math.max(bmp.width, bmp.height)), small = new OffscreenCanvas(Math.round(bmp.width * k), Math.round(bmp.height * k));
          small.getContext("2d")!.drawImage(bmp, 0, 0, small.width, small.height);
          const jpeg = await small.convertToBlob({ type: "image/jpeg", quality: 0.8 });
          this.photos.push({ n: i + 1, name: picked.names[i], meta: readPhotoMeta(bytes), jpeg, url: URL.createObjectURL(jpeg), hits: hits.map((x) => ({ ...x, keep: false })) });
        }
      } catch (e) { error = (e as Error).message; } finally { bmp.close(); }
    }
    void api.hints!.stop();
    this.busy = "";
    if (error && !this.stopped) window.alert(error);
    const notLooked = picked.names.length - done - unread;
    this.summary = [
      `Looked at ${count(done, "photo")}.${this.photos.length ? "" : " No hints."}`,
      "A photo without hints hasn't been cleared. Look through the photos yourself too.",
      ...(notLooked ? [`${count(notLooked, "photo")} not looked at.`] : []),
      ...(unread ? [`${count(unread, "photo")} couldn't be read.`] : []),
      ...(picked.dropped ? [`${count(picked.dropped, "photo")} left out: pick up to ${picked.names.length} at a time.`] : []),
    ];
    this.rerender();
  }

  /** The hints in one picture: every square goes through the model at its own size, then repeats are dropped. */
  private async look(bmp: ImageBitmap): Promise<Hit[]> {
    const canvas = new OffscreenCanvas(SIDE, SIDE), g = canvas.getContext("2d", { willReadFrequently: true })!;
    g.imageSmoothingQuality = "high";
    const hits: Hit[] = [];
    for (const t of tilesFor(bmp.width, bmp.height)) {
      g.fillStyle = "#808080";
      g.fillRect(0, 0, SIDE, SIDE);
      g.drawImage(bmp, t.x, t.y, t.side, t.side, 0, 0, SIDE, SIDE);
      const a = await window.planner!.hints!.look(new Uint8Array(g.getImageData(0, 0, SIDE, SIDE).data.buffer));
      if ("error" in a) throw new Error(a.error);
      hits.push(...readTile(a.logits, a.boxes, t, bmp.width, bmp.height));
    }
    return mergeHits(hits);
  }

  private unmap(): void { this.onMap = false; this.showOnMap([]); }

  private map(): void {
    this.onMap = true;
    this.showOnMap(this.shown().flatMap((p) => (p.meta.lat != null && p.meta.lon != null
      ? [{ at: { lat: p.meta.lat, lon: p.meta.lon }, text: `P${p.n} ${[...new Set(p.hits.map((x) => x.kind))].join(", ")}?` }] : [])));
  }

  private async report(existing: boolean): Promise<void> {
    const api = window.planner!.models!;
    const section = hintsSection(await Promise.all(this.shown().filter((p) => p.hits.some((x) => x.keep)).map(async (p) => ({
      name: p.name, takenAt: p.meta.takenAt, at: p.meta.lat != null && p.meta.lon != null ? { lat: p.meta.lat, lon: p.meta.lon } : null,
      height: p.meta.relAltM != null ? `${fmtHeight(p.meta.relAltM)} above take-off` : null, jpeg: await base64(p.jpeg), hits: p.hits.filter((x) => x.keep),
    }))));
    let html: string | null, name = "Photo hints";
    if (existing) {
      const f = await api.openFile("report");
      if (!f) return;
      if ("error" in f) { window.alert(f.error); return; }
      html = addToReport(new TextDecoder().decode(f.data), section);
      if (!html) { window.alert("That isn't an inspection report from the DroneSurvey app. In the app, share the report from the inspection screen, then pick that file here."); return; }
      name = `${f.name.replace(/\.html?$/i, "")} with photo hints`;
    } else html = hintsReport(section);
    const saved = await api.saveFile(name, "html", new TextEncoder().encode(html));
    if (saved) window.alert(`Saved ${saved.name}.`);
  }
}
