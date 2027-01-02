// File › Models › Blur faces and number plates: makes blurred copies of drone photos to share, and blurs the overhead
// picture of a phone map when asked. The detectors run in redactWorker.ts; the sums live in core/models/redact.ts.
import { btn, h } from "../dom";
import { blurredName, metadataForCopy, withMetadata, type Box } from "../../core/models/redact";
import type { RedactIn, RedactOut } from "./redactWorker";

/** Said wherever blurring is offered, because the detectors miss some. */
export const REDACT_LIMITS = "The detectors were trained on street-level pictures. They find most faces and plates seen from low and to the side, but miss small, turned or partly hidden ones, rarely see anything from straight above, and can cover things that aren't faces or plates. Look through every copy before you share it.";

const ASSETS = ["ort-wasm-simd-threaded.wasm", "centerface.onnx", "plates.onnx"] as const;

async function asset(name: (typeof ASSETS)[number]): Promise<Uint8Array | null> {
  const fromApp = await window.planner?.redactAsset?.(name);
  if (fromApp) return fromApp;
  if (name.endsWith(".wasm")) return null; // in the dev server the runtime fetches its own wasm
  const r = await fetch(`./redact/${name}`); // the dev server, which serves public/redact
  if (!r.ok) throw new Error(`The planner's ${name} is missing; reinstall the planner.`);
  return new Uint8Array(await r.arrayBuffer());
}

/** One worker with both detectors loaded, kept for the session once started. */
export class Redactor {
  private static shared: Redactor | null = null;
  static get(): Redactor { return (Redactor.shared ??= new Redactor()); }

  private worker: Worker | null = null;
  private ready: Promise<void> | null = null;
  private waits = new Map<number, { ok: (m: Extract<RedactOut, { kind: "done" }>) => void; fail: (e: Error) => void }>();
  private next = 1;

  private start(): Promise<void> {
    return (this.ready ??= (async () => {
      const [wasm, face, plates] = await Promise.all(ASSETS.map(asset));
      const { default: W } = await import("./redactWorker?worker&inline");
      const w: Worker = new W();
      await new Promise<void>((resolve, reject) => {
        w.onmessage = (e: MessageEvent<RedactOut>) => {
          const m = e.data;
          if (m.kind === "ready") { resolve(); return; }
          if (m.kind === "error" && m.id == null) { reject(new Error(`The detectors didn't start: ${m.message}`)); return; }
          const wait = m.kind === "done" || m.kind === "error" ? this.waits.get(m.id!) : undefined;
          if (!wait) return;
          this.waits.delete(m.id!);
          if (m.kind === "done") wait.ok(m); else wait.fail(new Error(m.message));
        };
        w.onerror = (e) => reject(new Error(e.message || "The detectors stopped."));
        if (!face || !plates) { reject(new Error("The planner's detector files are missing; reinstall the planner.")); return; }
        const msg: RedactIn = { kind: "init", wasm: (wasm?.buffer as ArrayBuffer | undefined) ?? null, face, plates };
        w.postMessage(msg, wasm ? [wasm.buffer as ArrayBuffer] : []);
      });
      this.worker = w;
    })().catch((e) => { this.ready = null; throw e; }));
  }

  private ask(msg: RedactIn, transfer: Transferable[]): Promise<Extract<RedactOut, { kind: "done" }>> {
    return this.start().then(() => new Promise((ok, fail) => {
      this.waits.set((msg as { id: number }).id, { ok, fail });
      this.worker!.postMessage(msg, transfer);
    }));
  }

  /** A JPEG photo with faces and plates covered, re-encoded (no metadata; turned upright when asked), and what was covered. */
  async photo(bytes: Uint8Array, upright: boolean, quality = 0.92): Promise<{ jpeg: Uint8Array; boxes: Box[] }> {
    const copy = bytes.slice();
    const r = await this.ask({ kind: "jpeg", id: this.next++, bytes: copy, quality, turn: upright }, [copy.buffer]);
    return { jpeg: r.jpeg!, boxes: r.boxes };
  }

  /** An RGBA picture (such as an overhead picture) with faces and plates covered. */
  async picture(rgba: Uint8ClampedArray | Uint8Array, w: number, h: number): Promise<{ rgba: Uint8ClampedArray; boxes: Box[] }> {
    const copy = new Uint8ClampedArray(rgba);
    const r = await this.ask({ kind: "rgba", id: this.next++, rgba: copy, w, h }, [copy.buffer]);
    return { rgba: r.rgba!, boxes: r.boxes };
  }
}

const count = (boxes: Box[], kind: Box["kind"]) => boxes.filter((b) => b.kind === kind).length;
export const coveredText = (boxes: Box[]) => {
  const f = count(boxes, "face"), p = count(boxes, "plate");
  return f || p ? [f ? `${f} face${f === 1 ? "" : "s"}` : "", p ? `${p} plate${p === 1 ? "" : "s"}` : ""].filter(Boolean).join(" and ") : "nothing found";
};

interface Row { name: string; saved: string | null; boxes: Box[]; thumb: string | null; error: string | null }

export class RedactPane {
  private picked: { names: string[]; dropped: number } | null = null;
  private keepMeta = false; // copies are for sharing: where the photo was taken stays out unless asked for
  private rows: Row[] = [];
  private folder: string | null = null;
  private busy = "";
  private shown: number | null = null;

  constructor(private rerender: () => void, private back: () => void) {}

  render(pane: HTMLElement): void {
    const api = window.planner;
    const can = !!api?.openPhotos && !!api.writeToOutputFolder;
    pane.append(h("div", { class: "models-row" }, btn("‹ Back", () => this.back(), "small"), h("h3", { style: "margin:0" }, "Blur faces and number plates")),
      h("p", {}, "Makes blurred copies of drone photos for sharing: faces and number plates are covered with coarse blocks. It runs on this PC, nothing is sent anywhere, and the original photos stay as they are."),
      h("p", { class: "models-note-line", id: "redact-limits" }, REDACT_LIMITS));
    if (!can) { pane.append(h("p", { class: "models-warn" }, "Blurring photos needs the Windows app (the page in a browser can't read or write photos on the PC).")); return; }
    if (this.busy) pane.append(h("p", { class: "models-busy", id: "redact-busy", role: "status" }, this.busy));
    const pick = btn(this.picked ? "Pick other photos…" : "Pick photos…", () => void this.pick(), this.picked ? "" : "primary");
    pick.id = "redact-pick"; pick.disabled = !!this.busy;
    pane.append(h("div", { class: "models-row" }, pick));
    if (!this.picked) return;
    const meta = h("input", { type: "checkbox", id: "redact-keep-meta", checked: this.keepMeta });
    meta.addEventListener("change", () => { this.keepMeta = meta.checked; });
    const go = btn("Blur and save copies…", () => void this.run(), "primary");
    go.id = "redact-go"; go.disabled = !!this.busy;
    pane.append(h("p", { class: "models-summary", id: "redact-picked" }, `${this.picked.names.length} photo${this.picked.names.length === 1 ? "" : "s"} picked${this.picked.dropped ? ` (${this.picked.dropped} more left out: up to 400 at a time)` : ""}.`),
      h("label", { class: "models-check" }, meta, " Keep GPS and camera details in the copies", h("span", { class: "models-small" }, " (off: a copy doesn't say where, when or with what it was taken. Turn it on for mapping tools. The small preview picture inside each photo is always removed, since it would still show faces)")),
      h("div", { class: "models-row" }, go, h("span", { class: "models-small" }, "Copies are named like DJI_0001-blurred.jpg in a folder you pick; nothing is written over.")));
    if (this.rows.length) this.renderRows(pane);
  }

  private renderRows(pane: HTMLElement): void {
    const done = this.rows.filter((r) => r.saved), found = done.filter((r) => r.boxes.length);
    const faces = done.reduce((s, r) => s + count(r.boxes, "face"), 0), plates = done.reduce((s, r) => s + count(r.boxes, "plate"), 0);
    pane.append(h("p", { id: "redact-summary" }, `${done.length} cop${done.length === 1 ? "y" : "ies"} saved${this.folder ? ` in ${this.folder}` : ""}: ${faces} face${faces === 1 ? "" : "s"} and ${plates} plate${plates === 1 ? "" : "s"} covered in ${found.length} photo${found.length === 1 ? "" : "s"}; nothing found in ${done.length - found.length}.`));
    const table = h("table", { class: "models-quality-table", id: "redact-table" }, h("tr", {}, h("th", {}, "Photo"), h("th", {}, "Covered"), h("th", {}, "Copy"), h("th", {}, "")));
    this.rows.forEach((r, i) => {
      const look = r.thumb ? btn(this.shown === i ? "Hide" : "Look", () => { this.shown = this.shown === i ? null : i; this.rerender(); }, "small") : null;
      table.append(h("tr", {}, h("td", {}, r.name), h("td", {}, r.error ? "" : coveredText(r.boxes)), h("td", { class: r.error ? "models-warn" : "" }, r.error ?? r.saved ?? "…"), h("td", {}, look)));
      if (this.shown === i && r.thumb) table.append(h("tr", {}, h("td", { colspan: 4 }, h("img", { src: r.thumb, class: "redact-thumb", alt: `Blurred copy of ${r.name}` }))));
    });
    pane.append(table);
  }

  private async pick(): Promise<void> {
    const p = await window.planner!.openPhotos!("Photos to blur");
    if (!p) return;
    this.picked = p; this.rows = []; this.shown = null;
    this.rerender();
  }

  private async run(): Promise<void> {
    const api = window.planner!, p = this.picked!;
    const f = await api.pickOutputFolder!();
    if (!f) return;
    this.folder = f.folder;
    this.rows = p.names.map((name) => ({ name, saved: null, boxes: [], thumb: null, error: null }));
    const redactor = Redactor.get();
    try {
      for (let i = 0; i < p.names.length; i++) {
        const row = this.rows[i];
        this.busy = i ? `Photo ${i + 1} of ${p.names.length}…` : "Loading the detectors, then photo 1…";
        this.rerender();
        try {
          const bytes = await api.readPhoto!(i);
          if (!bytes) throw new Error("couldn't be read (over 40 MB?)");
          const r = await redactor.photo(bytes, !this.keepMeta);
          const out = this.keepMeta ? withMetadata(r.jpeg, metadataForCopy(bytes)) : r.jpeg;
          const w = await api.writeToOutputFolder!(blurredName(row.name), out);
          if ("error" in w) throw new Error(w.error);
          row.saved = w.name; row.boxes = r.boxes;
          if (r.boxes.length) row.thumb = await thumbnail(r.jpeg);
        } catch (e) { row.error = `Not saved: ${(e as Error).message}`; }
      }
    } catch (e) { window.alert((e as Error).message); }
    finally { this.busy = ""; this.rerender(); }
  }
}

async function thumbnail(jpeg: Uint8Array): Promise<string> {
  const bmp = await createImageBitmap(new Blob([jpeg as BlobPart], { type: "image/jpeg" }), { resizeWidth: 960, resizeQuality: "medium" });
  const cv = new OffscreenCanvas(bmp.width, bmp.height);
  cv.getContext("2d")!.drawImage(bmp, 0, 0);
  const blob = await cv.convertToBlob({ type: "image/jpeg", quality: 0.8 });
  return URL.createObjectURL(blob);
}
