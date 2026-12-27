// File › Send to phone (docs/MISSION_TRANSFER.md): after the same review as Save, this window sends the exact .dsmission
// bytes to the DroneSurvey app by one of four methods, picked automatically with the reason shown (the pilot can switch):
//  - one QR code holding the whole mission (format DSQ1, no network at all),
//  - an animated series of numbered codes for bigger missions (DSQ1, no network at all),
//  - the same-Wi-Fi link: the Windows side shares the file on the PC's private addresses for 10 minutes,
//  - Save file, with the steps.
// What each method means and when it's offered lives in core/qrSeries.ts; this file only draws and runs timers.
import "./sendPhone.css";
import type { SendStartResult } from "../../electron/bridge";
import { encodeQr, type QrCode } from "../core/qr";
import {
  chooseMethod, frameMs, methodBlocked, methodHint, methodLabel, nextRate, packMission, partLabel, rateLabel, seriesCodes, singleCode,
  SERIES_RATES, type MethodOptions, type SendMethod,
} from "../core/qrSeries";
import { formatBytes, formatCountdown, urlAddress } from "../core/transfer";
import { btn, h } from "./dom";
import { icon } from "./icons";

/** Size the codes are drawn at, in CSS pixels: big enough to scan from about 2 ft. */
const QR_CSS_PX = 380;

/** Draws a QR code on a canvas: black on white with the 4-module quiet zone, the same size on screen whatever the version. */
export function drawCode(canvas: HTMLCanvasElement, q: QrCode, cssPx = QR_CSS_PX): void {
  const n = q.size + 8;
  const dpr = window.devicePixelRatio || 1;
  const scale = Math.max(2, Math.ceil((cssPx * dpr) / n));
  canvas.width = canvas.height = n * scale;
  canvas.style.width = canvas.style.height = `${cssPx}px`;
  const g = canvas.getContext("2d");
  if (!g) return;
  g.fillStyle = "#fff";
  g.fillRect(0, 0, canvas.width, canvas.height);
  g.fillStyle = "#000";
  for (let y = 0; y < q.size; y++) for (let x = 0; x < q.size; x++) if (q.modules[y][x]) g.fillRect((x + 4) * scale, (y + 4) * scale, scale, scale);
}

/** Draws a QR code for text on a canvas. */
export function drawQr(canvas: HTMLCanvasElement, text: string, cssPx = QR_CSS_PX): void {
  drawCode(canvas, encodeQr(text), cssPx);
}

/** Shown when the Wi-Fi link is picked in a plain browser (npm run dev), where nothing can be shared on the network. */
export const SEND_NEEDS_APP = "The Wi-Fi link needs the Windows app (the page in a browser can't share files on your network). Use one code, a code series, or save the file and copy it to the phone.";

export interface SendRequest {
  /** The suggested file name (no extension). */
  fileName: string;
  /** Shown in the window. */
  missionName: string;
  /** Spots in the route. */
  spots: number;
  /** The exact .dsmission bytes, as Save would write them. */
  data: Uint8Array;
  /** Save file: closes this window and saves the mission the usual way. */
  onSaveFile?: () => void;
}

const METHODS: SendMethod[] = ["single", "series", "wifi", "file"];

export class SendDialog {
  private dlg: HTMLDialogElement | null = null;
  private timer: number | undefined;
  private sharing = false;
  private busy = false;
  /** Bumped on every switch, so a slow Wi-Fi start can't draw into a newer view. */
  private generation = 0;

  get visible(): boolean { return !!this.dlg?.open; }

  /** Packs the mission, picks the method and shows the window. */
  async open(req: SendRequest): Promise<void> {
    if (this.busy) return;
    this.busy = true;
    try {
      this.close();
      const pack = await packMission(req.fileName, req.data);
      const one = singleCode(pack);
      const codes = one ? [one] : seriesCodes(pack);
      const opts: MethodOptions = { single: !!one, parts: one ? 1 : codes.length, wifi: !!window.planner };
      this.show(req, codes, opts);
    } catch (e) {
      window.alert(`Couldn't get the mission ready to send: ${(e as Error).message}\n\nUse File › Save as…, copy the file to the phone, then Open mission.`);
    } finally {
      this.busy = false;
    }
  }

  /** Stops any sharing and closes the window. */
  close(): void {
    const d = this.dlg;
    this.generation++;
    this.stopTimer();
    this.stopSharing();
    if (d) {
      this.dlg = null;
      if (d.open) d.close();
      d.remove();
    }
  }

  private stopTimer(): void {
    if (this.timer !== undefined) { clearInterval(this.timer); this.timer = undefined; }
  }

  private stopSharing(): void {
    if (!this.sharing) return;
    this.sharing = false;
    void window.planner?.stopSending();
  }

  private show(req: SendRequest, codes: string[], opts: MethodOptions): void {
    const auto = chooseMethod(opts);
    const content = h("div", { class: "send-content", id: "send-content" });
    const reason = h("p", { class: "send-reason", id: "send-reason" });
    const closeBtn = btn("Close", () => this.close(), "primary", "Closes this window. A Wi-Fi link stops working.");
    closeBtn.id = "send-stop";
    const switches = new Map<SendMethod, HTMLButtonElement>();
    const row = h("div", { class: "send-methods", role: "group", "aria-label": "How to send" });

    const select = (m: SendMethod, isAuto: boolean) => {
      this.generation++;
      this.stopTimer();
      this.stopSharing();
      for (const [k, b] of switches) b.setAttribute("aria-pressed", String(k === m));
      reason.textContent = isAuto ? auto.reason : methodHint(m, opts.parts);
      closeBtn.replaceChildren("Close");
      content.dataset.method = m;
      if (m === "single") this.showSingle(content, codes[0]);
      else if (m === "series") this.showSeries(content, codes);
      else if (m === "wifi") void this.showWifi(content, req, closeBtn, this.generation);
      else this.showFile(content, req);
    };

    for (const m of METHODS) {
      const blocked = methodBlocked(m, opts);
      const b = btn(methodLabel(m, opts.parts), () => select(m, false), "send-method", blocked ?? methodHint(m, opts.parts));
      b.id = `send-method-${m}`;
      b.disabled = !!blocked;
      switches.set(m, b);
      row.append(b);
    }

    const body = h("div", { class: "send-body" },
      h("p", { class: "send-name" }, h("b", {}, req.missionName),
        h("span", { class: "send-size", id: "send-facts" }, ` · ${req.spots} spot${req.spots === 1 ? "" : "s"} · ${formatBytes(req.data.length)}`)),
      row,
      reason,
      content,
      h("p", { class: "send-note" }, "Sends the mission as it was reviewed. Later changes need a new send. Nothing flies by itself: the phone checks the file and shows its own review first."),
    );
    const dlg = h("dialog", { id: "send-dialog", class: "updater-dialog send-dialog", "aria-labelledby": "send-title" },
      h("h2", { id: "send-title" }, "Send to phone"), body, h("div", { class: "updater-foot" }, closeBtn));
    dlg.addEventListener("close", () => { if (this.dlg === dlg) this.close(); });
    document.body.append(dlg);
    this.dlg = dlg;
    select(auto.method, true);
    dlg.showModal();
    closeBtn.focus();
  }

  private showSingle(content: HTMLElement, text: string): void {
    const canvas = h("canvas", { id: "send-qr", class: "send-qr", role: "img", "aria-label": "QR code holding the mission" });
    drawQr(canvas, text);
    canvas.dataset.text = text;
    content.replaceChildren(
      h("div", { class: "send-qr-box" }, canvas),
      h("ul", { class: "send-help" },
        h("li", {}, "On the phone: DroneSurvey › Missions › Scan from planner, then point the camera at this code from about 2 ft."),
        h("li", {}, "No Wi-Fi or internet needed. The phone checks the file before it opens it."),
      ),
    );
  }

  private showSeries(content: HTMLElement, codes: string[]): void {
    const canvas = h("canvas", { id: "send-qr", class: "send-qr", role: "img", "aria-label": "QR code series holding the mission" });
    const part = h("span", { class: "send-part", id: "send-part" });
    const rate = h("span", { class: "send-rate", id: "send-rate" });
    const cache = new Map<number, QrCode>();
    let index = 0;
    let rateIx = 0;
    let paused = false;
    const draw = () => {
      let q = cache.get(index);
      if (!q) { q = encodeQr(codes[index]); cache.set(index, q); }
      drawCode(canvas, q);
      canvas.dataset.text = codes[index];
      canvas.dataset.part = String(index + 1);
      part.textContent = partLabel(index, codes.length);
    };
    const run = () => {
      this.stopTimer();
      rate.textContent = paused ? "Paused" : rateLabel(SERIES_RATES[rateIx]);
      if (paused) return;
      this.timer = window.setInterval(() => { index = (index + 1) % codes.length; draw(); }, frameMs(SERIES_RATES[rateIx]));
    };
    const pause = btn("Pause", () => {
      paused = !paused;
      pause.textContent = paused ? "Resume" : "Pause";
      run();
    }, "", "Holds the current code on screen.");
    pause.id = "send-pause";
    const slower = btn("Slower", () => {
      rateIx = nextRate(rateIx);
      slower.textContent = rateIx === SERIES_RATES.length - 1 ? "Normal speed" : "Slower";
      run();
    }, "", "Shows each code longer, for an older or slower phone camera.");
    slower.id = "send-slower";
    content.replaceChildren(
      h("div", { class: "send-qr-box" }, canvas),
      h("div", { class: "send-series-bar" }, part, h("span", { class: "send-dot" }, " · "), rate, h("span", { class: "send-grow" }), slower, pause),
      h("ul", { class: "send-help" },
        h("li", {}, "On the phone: DroneSurvey › Missions › Scan from planner, then hold the camera steady on the code from about 2 ft."),
        h("li", {}, `The codes loop until you close this window. The phone collects all ${codes.length} parts in any order and shows which are still missing.`),
        h("li", {}, "No Wi-Fi or internet needed. If the phone struggles, press Slower."),
      ),
    );
    draw();
    run();
  }

  private async showWifi(content: HTMLElement, req: SendRequest, closeBtn: HTMLButtonElement, gen: number): Promise<void> {
    const p = window.planner;
    if (!p) { content.replaceChildren(h("p", { class: "send-expired" }, SEND_NEEDS_APP)); return; }
    content.replaceChildren(h("p", { class: "send-status" }, "Starting the Wi-Fi link…"));
    this.sharing = true;
    let r: SendStartResult;
    try {
      r = await p.sendToPhone(req.fileName, req.data);
    } catch (e) {
      r = { urls: [], sha256: "", size: 0, expiresAt: 0, error: (e as Error).message };
    }
    if (gen !== this.generation || !this.dlg) {
      // switched away or closed while it started: make sure nothing stays shared
      if (!this.sharing) void p.stopSending();
      return;
    }
    if (r.error || r.urls.length === 0) {
      this.stopSharing();
      content.replaceChildren(h("p", { class: "send-expired" }, r.error ?? "Couldn't start sharing. Use a code, or save the mission and copy the file to the phone."));
      return;
    }
    closeBtn.replaceChildren(icon("stop", 18), "Stop sharing");

    const canvas = h("canvas", { id: "send-qr", class: "send-qr", role: "img", "aria-label": "QR code for the DroneSurvey app" });
    const qrBox = h("div", { class: "send-qr-box" }, canvas);
    const where = h("p", { class: "send-where", id: "send-where" });
    const countdown = h("span", { id: "send-countdown" });
    const status = h("p", { class: "send-status" }, "Sharing for ", countdown, " more. Several phones can download it in that time.");
    const setUrl = (url: string) => {
      drawQr(canvas, url);
      canvas.dataset.url = url;
      where.textContent = `The phone downloads it from this PC at ${urlAddress(url)}.`;
    };
    let picker: HTMLElement | null = null;
    if (r.urls.length > 1) {
      const sel = h("select", { id: "send-address", "aria-label": "PC network address for the code" });
      for (const u of r.urls) sel.append(new Option(urlAddress(u).replace(/:\d+$/, ""), u));
      sel.addEventListener("change", () => setUrl(sel.value));
      picker = h("label", { class: "send-picker" }, h("span", {}, "This PC has more than one network. Use the one the phone is on:"), sel);
    }
    const help = h("ul", { class: "send-help" },
      h("li", {}, "On the phone: DroneSurvey › Missions › Scan from planner, then point the camera at this code."),
      h("li", {}, "Phone and PC on the same Wi-Fi, or the phone on this PC's hotspot. Guest Wi-Fi often keeps devices apart."),
      h("li", {}, "Windows may ask whether the planner can use private networks. Allow it."),
    );
    content.replaceChildren(...(picker ? [picker] : []), qrBox, where, status, help);
    setUrl(r.urls[0]);

    const tick = () => {
      const left = r.expiresAt - Date.now();
      countdown.textContent = formatCountdown(left);
      if (left > 0) return;
      this.stopTimer();
      this.stopSharing();
      qrBox.replaceChildren(h("p", { class: "send-expired" }, "Sharing stopped after 10 minutes, so this code no longer works. Pick Same Wi-Fi link again for a new one."));
      picker?.remove();
      where.remove();
      status.remove();
      closeBtn.replaceChildren("Close");
    };
    tick();
    this.timer = window.setInterval(tick, 1000);
  }

  private showFile(content: HTMLElement, req: SendRequest): void {
    const steps = h("ol", { class: "send-help" },
      h("li", {}, "Save the mission file on this PC."),
      h("li", {}, "Copy it to the phone: USB cable, a memory card, or your cloud storage."),
      h("li", {}, "On the phone: DroneSurvey › Missions › Import Windows plan, and pick the file."),
    );
    if (!req.onSaveFile) { content.replaceChildren(steps); return; }
    const save = btn("Save file…", () => { this.close(); req.onSaveFile?.(); }, "primary", "Saves the mission as a file.");
    save.id = "send-save-file";
    content.replaceChildren(steps, save);
  }
}
