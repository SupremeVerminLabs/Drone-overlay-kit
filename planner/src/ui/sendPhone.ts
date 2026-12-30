// File › Send to phone (docs/MISSION_TRANSFER.md), laid out as Astra's pack 08 frames P03-P09 and P23: the code on the
// left, the method and its controls on the right, "On your phone" steps, and Change method / Save file / USB / Done
// along the bottom. After the same review as Save, it sends the exact .dsmission bytes to the DroneSurvey app by one of
// four methods, picked automatically with the reason shown (the pilot can switch under Change method):
//  - one QR code holding the whole mission (format DSQ1, no network at all),
//  - an animated series of numbered codes for bigger missions (DSQ1, no network at all),
//  - the same-Wi-Fi link: the Windows side shares the file on the PC's private addresses for 10 minutes,
//  - Save file / USB, with the steps.
// What each method means and when it's offered lives in core/qrSeries.ts; this file only draws and runs timers.
import "./sendPhone.css";
import type { SendStartResult } from "../../electron/bridge";
import { encodeQr, type QrCode } from "../core/qr";
import {
  chooseMethod, frameMs, loopLabel, loopSeconds, methodBlocked, methodHint, methodSummary, methodTitle, packMission, partLabel,
  rateLabel, seriesCodes, singleCode, LONG_LOOP_S, SERIES_RATES, type MethodOptions, type SendMethod,
} from "../core/qrSeries";
import { formatBytes, formatCountdown, matchCode, urlAddress } from "../core/transfer";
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
  /** The planning profile, e.g. "Mavic Air 2" (shown in the window's facts line). */
  drone?: string;
  /** The exact .dsmission bytes, as Save would write them. */
  data: Uint8Array;
  /** Save file: closes this window and saves the mission the usual way. */
  onSaveFile?: () => void;
}

const METHODS: SendMethod[] = ["single", "series", "wifi", "file"];
const METHOD_ICON: Record<SendMethod, string> = { single: "qr", series: "series", wifi: "wifi", file: "usb" };
/** The series cells drawn under the rate; a longer series shows each cell as a run of codes. */
const MAX_CELLS = 60;

const PHONE_STEPS = [
  "On the ground, open Missions › Scan from planner.",
  "Frame the whole square with the phone's rear camera, from about 2 ft.",
  "Wait for the file check: the phone shows the same match code as this window. Then review the mission. Nothing flies by itself.",
];

const perSecond = (rate: number) => rateLabel(rate).replace(" a second", " per second");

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
      this.show(req, codes, opts, matchCode(pack.sha256));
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

  /** Stops timers and sharing before another view is drawn. */
  private reset(): void {
    this.generation++;
    this.stopTimer();
    this.stopSharing();
  }

  private show(req: SendRequest, codes: string[], opts: MethodOptions, match: string): void {
    const auto = chooseMethod(opts);
    let current: SendMethod = auto.method;

    const facts = h("p", { class: "send-facts-line" },
      h("span", {}, `${req.fileName}.dsmission`),
      h("span", { class: "send-size", id: "send-facts" }, ` / ${req.spots} spot${req.spots === 1 ? "" : "s"} / ${formatBytes(req.data.length)}${req.drone ? ` / ${req.drone}` : ""}`),
      h("span", { class: "send-match", id: "send-match", title: "The phone shows the same six digits when it has this exact file. Different digits: it's another mission or another version." },
        " / Match code ", h("b", {}, match)));
    const x = h("button", { type: "button", class: "icon-btn send-x", "aria-label": "Close", title: "Close. A Wi-Fi link stops working." }, icon("close", 22));
    x.addEventListener("click", () => this.close());

    // The method view: code left, method right.
    const qrSide = h("div", { class: "send-left" });
    const eyebrow = h("div", { class: "send-eyebrow", id: "send-eyebrow" });
    const mTitle = h("h3", { class: "send-method-title", id: "send-method-title" });
    const reason = h("p", { class: "send-reason", id: "send-reason" });
    const content = h("div", { class: "send-content", id: "send-content" });
    const steps = h("div", { class: "send-steps" }, h("h4", {}, "On your phone"), h("ol", { class: "send-help" }, ...PHONE_STEPS.map((t) => h("li", {}, t))));
    const right = h("div", { class: "send-right" }, eyebrow, mTitle, reason, h("hr"), content, h("hr"), steps);
    const methodView = h("div", { class: "send-grid" }, qrSide, right);

    // Footer: Change method, Save file / USB, Done (Done also ends a Wi-Fi link).
    const change = h("button", { type: "button", id: "send-change" }, icon("arrows", 18), "Change method");
    const fileBtn = h("button", { type: "button", id: "send-method-file-foot" }, icon("usb", 18), "Save file / USB");
    const done = h("button", { type: "button", class: "primary send-done", id: "send-stop", title: "Closes this window. A Wi-Fi link stops working." }, icon("check", 18), "Done");
    done.addEventListener("click", () => this.close());
    const foot = h("div", { class: "updater-foot send-foot" }, change, fileBtn, h("span", { class: "send-grow" }), done);

    const body = h("div", { class: "send-body" });
    const select = (m: SendMethod, isAuto: boolean) => {
      this.reset();
      current = m;
      const isFile = m === "file";
      fileBtn.hidden = change.hidden = isFile;
      if (isFile) { this.showFile(body, req, () => openList()); return; }
      body.replaceChildren(methodView);
      eyebrow.textContent = isAuto ? "Transfer method · picked for you" : "Transfer method";
      mTitle.textContent = methodTitle(m);
      reason.textContent = isAuto ? auto.reason : methodHint(m, opts.parts);
      content.dataset.method = m;
      if (m === "single") this.showSingle(qrSide, content, codes[0], req.spots);
      else if (m === "series") this.showSeries(qrSide, content, codes);
      else void this.showWifi(qrSide, content, req, this.generation);
    };

    // Change method (frame P08): every method with why it is or isn't available. A click picks it.
    const openList = () => {
      this.reset();
      fileBtn.hidden = change.hidden = true;
      const rows = METHODS.map((m) => {
        const blocked = methodBlocked(m, opts);
        const tag = h("span", { class: `send-row-tag${!blocked && m === auto.method ? " on" : ""}` }, blocked ? "Unavailable" : m === auto.method ? "Picked for you" : "Choose");
        const row = h("button", { type: "button", class: `send-row${m === current ? " current" : ""}`, id: `send-method-${m}`, "aria-pressed": String(m === current) },
          h("span", { class: "send-row-icon" }, icon(METHOD_ICON[m], 26)),
          h("span", { class: "send-row-words" }, h("b", {}, methodTitle(m)), h("span", {}, methodSummary(m, opts))),
          tag, icon(blocked ? "hold" : "right", 18));
        row.disabled = !!blocked;
        if (blocked) row.title = blocked;
        row.addEventListener("click", () => select(m, false));
        return row;
      });
      const back = btn("Cancel", () => select(current, current === auto.method), "", "Back to the method you had");
      back.id = "send-list-cancel";
      body.replaceChildren(h("div", { class: "send-list" },
        h("h3", { class: "send-list-title" }, "Transfer method"),
        ...rows,
        h("p", { class: "send-note" }, "The Wi-Fi link starts only after you choose it. Every method sends the same file, exactly as reviewed."),
        h("div", { class: "send-list-foot" }, back)));
    };
    change.addEventListener("click", openList);
    fileBtn.addEventListener("click", () => select("file", false));

    const dlg = h("dialog", { id: "send-dialog", class: "updater-dialog send-dialog", "aria-labelledby": "send-title" },
      h("div", { class: "send-head" }, h("div", {}, h("h2", { id: "send-title" }, "Send to phone"), facts), x),
      body,
      h("p", { class: "send-note send-note-foot" }, "Sends the mission as it was reviewed; later changes need a new send. The phone checks the file and shows its own review before anything can fly."),
      foot);
    dlg.addEventListener("close", () => { if (this.dlg === dlg) this.close(); });
    document.body.append(dlg);
    this.dlg = dlg;
    select(auto.method, true);
    dlg.showModal();
    done.focus();
  }

  private qrCanvas(label: string): HTMLCanvasElement {
    return h("canvas", { id: "send-qr", class: "send-qr", role: "img", "aria-label": label });
  }

  private showSingle(left: HTMLElement, content: HTMLElement, text: string, spots: number): void {
    const canvas = this.qrCanvas("QR code holding the mission");
    drawQr(canvas, text);
    canvas.dataset.text = text;
    left.replaceChildren(h("div", { class: "send-qr-box" }, canvas), h("p", { class: "send-caption" }, "One code · No network needed"));
    content.replaceChildren(
      h("div", { class: "send-card ok" }, icon("qr", 22),
        h("div", {}, h("b", {}, "Offline transfer"), h("span", {}, `The code holds the whole mission: all ${spots} spot${spots === 1 ? "" : "s"} and its checks.`))),
      h("p", { class: "send-plain" }, "No connection to the phone is needed. Check the result on the phone before closing this window."),
    );
  }

  private showSeries(left: HTMLElement, content: HTMLElement, codes: string[]): void {
    const canvas = this.qrCanvas("QR code series holding the mission");
    const part = h("span", { class: "send-part", id: "send-part" });
    const state = h("span", { id: "send-state" }, "Repeats");
    left.replaceChildren(h("div", { class: "send-qr-box" }, canvas), h("p", { class: "send-caption" }, part, " · ", state));

    const cache = new Map<number, QrCode>();
    const n = codes.length;
    let index = 0;
    let rateIx = 1; // 2 codes a second to start (the frames' pace); Slower steps to 1, then up to 4
    let paused = false;
    const head = h("span", { class: "send-rate", id: "send-rate" });
    const loop = h("span", { class: "send-loop", id: "send-loop" });
    const perCell = Math.ceil(n / MAX_CELLS);
    const cells = Array.from({ length: Math.ceil(n / perCell) }, () => h("span", { class: "send-cell" }));
    const strip = h("div", { class: "send-strip", "aria-hidden": "true" }, ...cells);
    const draw = () => {
      let q = cache.get(index);
      if (!q) { q = encodeQr(codes[index]); cache.set(index, q); }
      drawCode(canvas, q);
      canvas.dataset.text = codes[index];
      canvas.dataset.part = String(index + 1);
      part.textContent = partLabel(index, n);
      const on = Math.floor(index / perCell);
      cells.forEach((c, k) => c.classList.toggle("on", k === on));
      if (paused) head.textContent = `Paused on part ${index + 1}`;
    };
    const longNote = h("div", { class: "send-card warn", id: "send-long" });
    const controls = h("div", { class: "send-controls" });
    const pauseBtn = h("button", { type: "button", class: "outline", id: "send-pause", title: "Holds the current code on screen" });
    const slower = h("button", { type: "button", id: "send-slower", title: "Shows each code longer, for an older or slower phone camera" });
    const prev = h("button", { type: "button", id: "send-prev", title: "Shows the code before" }, icon("left", 18), "Previous");
    const next = h("button", { type: "button", id: "send-next", title: "Shows the next code" }, icon("right", 18), "Next part");
    prev.addEventListener("click", () => { index = (index - 1 + n) % n; draw(); });
    next.addEventListener("click", () => { index = (index + 1) % n; draw(); });
    const run = () => {
      this.stopTimer();
      const rate = SERIES_RATES[rateIx];
      const secs = loopSeconds(n, rate);
      loop.textContent = `One loop / ${loopLabel(secs)}`;
      state.textContent = paused ? "Paused" : "Repeats";
      pauseBtn.replaceChildren(icon(paused ? "play" : "pause", 18), paused ? "Resume" : "Pause");
      const other = SERIES_RATES[(rateIx + 1) % SERIES_RATES.length];
      slower.replaceChildren(icon("clock", 18), `${other < rate ? "Slower" : "Faster"} · ${perSecond(other)}`);
      controls.replaceChildren(...(paused ? [pauseBtn, prev, next] : [pauseBtn, slower]));
      longNote.hidden = secs < LONG_LOOP_S;
      longNote.replaceChildren(icon("clock", 22), h("div", {},
        h("b", {}, `${loopLabel(secs)} per loop`),
        h("span", {}, `${n} parts at ${perSecond(rate)}. Missed parts come round again. The Same Wi-Fi link or a saved file is faster.`)));
      if (paused) { head.textContent = `Paused on part ${index + 1}`; return; }
      head.textContent = perSecond(rate);
      this.timer = window.setInterval(() => { index = (index + 1) % n; draw(); }, frameMs(rate));
    };
    pauseBtn.addEventListener("click", () => { paused = !paused; run(); });
    slower.addEventListener("click", () => { rateIx = (rateIx + 1) % SERIES_RATES.length; run(); });
    content.replaceChildren(
      h("div", { class: "send-series-head" }, head, loop),
      strip,
      controls,
      longNote,
      h("p", { class: "send-plain" }, `The codes loop until you close this window. The phone collects all ${n} parts in any order and shows which are missing.`),
    );
    draw();
    run();
  }

  private async showWifi(left: HTMLElement, content: HTMLElement, req: SendRequest, gen: number): Promise<void> {
    const p = window.planner;
    left.replaceChildren(h("div", { class: "send-qr-box empty" }));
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

    const canvas = this.qrCanvas("QR code for the DroneSurvey app");
    const where = h("p", { class: "send-caption", id: "send-where" });
    left.replaceChildren(h("div", { class: "send-qr-box" }, canvas), where);
    const countdown = h("span", { id: "send-countdown" });
    const setUrl = (url: string) => {
      drawQr(canvas, url);
      canvas.dataset.url = url;
      where.textContent = `From this PC at ${urlAddress(url)}`;
    };
    let picker: HTMLElement | null = null;
    if (r.urls.length > 1) {
      const sel = h("select", { id: "send-address", "aria-label": "PC network address for the code" });
      for (const u of r.urls) sel.append(new Option(urlAddress(u).replace(/:\d+$/, ""), u));
      sel.addEventListener("change", () => setUrl(sel.value));
      picker = h("label", { class: "send-picker" }, h("span", {}, "This PC has more than one network. Use the one the phone is on:"), sel);
    }
    const end = h("button", { type: "button", id: "send-end-link", class: "wide", title: "Stops sharing now. The code stops working." }, icon("wifi", 18), "End link");
    // Frame P07: the code is removed once the link ends; Create new link starts a fresh one.
    const expire = (why: string) => {
      this.stopTimer();
      this.stopSharing();
      left.replaceChildren(h("div", { class: "send-qr-box empty" }, h("span", { class: "send-expired-icon" }, icon("clock", 64)),
        h("b", { class: "send-expired-title" }, "Wi-Fi link closed"), h("span", {}, why)));
      const again = h("button", { type: "button", class: "primary wide", id: "send-new-link" }, icon("wifi", 18), "Create new link");
      again.addEventListener("click", () => { this.generation++; void this.showWifi(left, content, req, this.generation); });
      content.replaceChildren(h("p", { class: "send-warn-title" }, "New link required"),
        h("p", { class: "send-plain" }, "The code held a private address on this PC for this mission only."), again);
    };
    end.addEventListener("click", () => expire("You ended the link, so its code no longer works."));
    content.replaceChildren(
      h("p", { class: "send-live" }, "Sharing · Ends in ", countdown),
      h("p", { class: "send-plain" }, "The code holds this PC's private network address and a one-time key. Only this mission is shared, for 10 minutes; several phones can download it in that time."),
      ...(picker ? [picker] : []),
      end,
      h("ul", { class: "send-help small" },
        h("li", {}, "Phone and PC on the same Wi-Fi, or the phone on this PC's hotspot. Guest Wi-Fi often keeps devices apart."),
        h("li", {}, "Windows may ask whether the planner can use private networks. Allow it."),
      ),
    );
    setUrl(r.urls[0]);

    const tick = () => {
      const leftMs = r.expiresAt - Date.now();
      countdown.textContent = formatCountdown(leftMs);
      if (leftMs <= 0) expire("Sharing stopped after 10 minutes, so this code no longer works.");
    };
    tick();
    this.timer = window.setInterval(tick, 1000);
  }

  /** Save file / USB (frame P09): numbered steps, Change method and Save mission file. */
  private showFile(body: HTMLElement, req: SendRequest, onChange: () => void): void {
    const step = (n: number, title: string, text: string) =>
      h("li", { class: "send-step" }, h("span", { class: "send-step-n" }, String(n)), h("div", {}, h("b", {}, title), h("span", {}, text)));
    const change = h("button", { type: "button", id: "send-file-change" }, icon("arrows", 18), "Change method");
    change.addEventListener("click", onChange);
    const save = h("button", { type: "button", class: "primary", id: "send-save-file", title: "Saves the mission as a file" }, icon("save", 18), "Save mission file");
    save.addEventListener("click", () => { this.close(); req.onSaveFile?.(); });
    save.hidden = !req.onSaveFile;
    const content = h("div", { class: "send-content send-file", id: "send-content" });
    content.dataset.method = "file";
    content.append(
      h("h3", { class: "send-method-title" }, "Save file / USB"),
      h("ol", { class: "send-steps-big" },
        step(1, "Save the mission on this PC", "Choose a folder and keep the .dsmission ending."),
        step(2, "Connect the phone", "Use a USB data cable and choose File transfer on the phone, or use a memory card or your cloud storage."),
        step(3, "Copy the file to Downloads", "Wait for the copy to finish, then disconnect the cable."),
        step(4, "Open Missions on the phone", "Choose Import Windows plan and pick the file in Downloads."),
      ),
      h("p", { class: "send-plain" }, "Review the mission on the phone before using the route. The file shows where you fly, so share it with care."),
      h("div", { class: "send-list-foot" }, change, h("span", { class: "send-grow" }), save),
    );
    body.replaceChildren(content);
  }
}
