// The "Download for this area" window beside the planner's imports (docs/AREA_DOWNLOADS.md): lists what's saved on
// this PC for the area (opens with no internet) and what can be downloaded, with each file's size first. Picking a
// file hands its bytes to the same code the import uses.
import "./areaDownloads.css";
import { fmtBytes, type AreaOption, type DownloadKind } from "../core/areaDownloads";
import type { BBox } from "../core/geo";
import type { OpenedFile, SavedAreaFile } from "../../electron/bridge";
import { btn, h } from "./dom";

export interface AreaDownloadRequest {
  title: string;
  kinds: DownloadKind[];
  area: BBox | null;
  /** Where the area comes from, e.g. "the mission" or "the map view". */
  areaLabel: string;
  /** Gets the chosen file; the window is closed first. */
  use(file: OpenedFile): void | Promise<void>;
}

let progressHooked = false;
const progressCbs = new Map<string, (done: number, total: number | null) => void>();

export async function openAreaDownloads(req: AreaDownloadRequest): Promise<void> {
  const api = window.planner?.downloads;
  const body = h("div", { class: "interop-body dl-body" });
  const foot = h("div", { class: "interop-foot" });
  const dlg = h("dialog", { id: "dl-dialog", class: "interop-dialog dl-dialog", "aria-label": req.title }, h("h2", { text: req.title }), body, foot);
  const close = () => { dlg.close(); dlg.remove(); };
  dlg.addEventListener("close", () => dlg.remove());
  foot.append(btn("Close", close));
  document.body.append(dlg);
  dlg.showModal();
  if (!api) { body.append(h("p", {}, "Downloads need the Windows app (the page in a browser can't save files for later).")); return; }
  if (!req.area) { body.append(h("p", { id: "dl-no-area" }, "Set the area first: draw a shape, or open a model with a map position.")); return; }
  if (!progressHooked) { progressHooked = true; api.onProgress((p) => progressCbs.get(p.id)?.(p.done, p.total)); }

  const a = req.area;
  body.append(h("p", { class: "dl-area" }, `Area: ${req.areaLabel} (${a.south.toFixed(4)}, ${a.west.toFixed(4)} to ${a.north.toFixed(4)}, ${a.east.toFixed(4)}).`),
    h("p", { class: "dl-busy", id: "dl-busy" }, "Looking for files…"));
  const r = await api.list(req.kinds, a);
  if (!dlg.isConnected) return;
  body.querySelector("#dl-busy")?.remove();

  const take = async (id: string, name: string) => {
    const f = await api.read(id);
    if ("error" in f) { window.alert(f.error); return; }
    close();
    await req.use({ name, data: f.data });
  };

  const savedRow = (s: SavedAreaFile) => {
    const row = h("div", { class: "dl-row saved" },
      h("div", { class: "dl-text" }, h("b", {}, s.title), h("span", {}, `${s.detail} Saved on this PC, ${fmtBytes(s.savedBytes)}.`)),
      h("div", { class: "dl-acts" },
        btn("Use", () => void take(s.id, s.fileName), "primary small"),
        btn("Delete", async () => { await api.remove(s.id); row.remove(); }, "small danger", "Deletes the saved copy from this PC")));
    return row;
  };

  const optionRow = (o: AreaOption & { saved: boolean }) => {
    const size = o.bytes == null ? "size not known" : `${o.exact ? "" : "about "}${fmtBytes(o.bytes)}`;
    const status = h("span", { class: "dl-status" }, o.saved ? "Saved on this PC." : "");
    const bar = h("progress", { class: "dl-bar", max: 1, value: 0, hidden: true });
    const go = btn(o.saved ? "Use" : `Download (${size})`, () => void run(), "primary small");
    const stop = btn("Stop", () => void api.stop(o.id), "small");
    stop.hidden = true;
    const run = async () => {
      if (o.saved) { await take(o.id, o.fileName); return; }
      if (o.bytes != null && r.freeBytes != null && o.bytes > r.freeBytes * 0.9) { window.alert(`There isn't room on the PC for ${fmtBytes(o.bytes)} (${fmtBytes(r.freeBytes)} free).`); return; }
      go.disabled = true; stop.hidden = false; bar.hidden = false;
      progressCbs.set(o.id, (done, total) => {
        if (total) bar.value = done / total; else bar.removeAttribute("value");
        status.textContent = `${fmtBytes(done)}${total ? ` of ${fmtBytes(total)}` : ""}`;
      });
      const res = await api.get(o.id);
      progressCbs.delete(o.id);
      stop.hidden = true; bar.hidden = true; go.disabled = false;
      if (res.error || !res.saved) { status.textContent = `Not downloaded: ${res.error ?? "unknown problem"}`; status.classList.add("warn"); return; }
      o.saved = true;
      await take(o.id, res.saved.fileName);
    };
    return h("div", { class: "dl-row" },
      h("div", { class: "dl-text" }, h("b", {}, o.title), h("span", {}, o.detail), status, bar),
      h("div", { class: "dl-acts" }, go, stop));
  };

  if (r.saved.length) body.append(h("h3", {}, "Saved on this PC"), ...r.saved.map(savedRow));
  if (r.options.length) body.append(h("h3", {}, "Download"), ...r.options.map(optionRow));
  for (const e of r.errors) body.append(h("p", { class: "note warn dl-error" }, e));
  if (!r.saved.length && !r.options.length && !r.errors.length) body.append(h("p", {}, "Nothing found for this area."));
  const credits = [...new Set([...r.options, ...r.saved].map((o) => o.credit))];
  if (credits.length) body.append(h("p", { class: "dl-credit" }, `Files are saved in the planner's own folder and open again with no internet. Data: ${credits.join(" ")}`));
}
