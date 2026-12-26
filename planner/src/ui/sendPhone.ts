// File › Send to phone: after the same review as Save, the Windows side shares the exact .dsmission bytes on the PC's
// private network addresses for 10 minutes, and this window shows the QR code the DroneSurvey app scans
// (docs/MISSION_TRANSFER.md). Closing the window, Stop sharing or the countdown running out stops sharing.
import "./sendPhone.css";
import type { SendStartResult } from "../../electron/bridge";
import { encodeQr } from "../core/qr";
import { formatBytes, formatCountdown, urlAddress } from "../core/transfer";
import { btn, h } from "./dom";
import { icon } from "./icons";

/** Draws a QR code for text on a canvas: black on white with the 4-module quiet zone, sharp at any zoom. */
export function drawQr(canvas: HTMLCanvasElement, text: string, cssPx = 300): void {
  const q = encodeQr(text);
  const n = q.size + 8;
  const scale = Math.max(2, Math.floor((cssPx * (window.devicePixelRatio || 1)) / n));
  canvas.width = canvas.height = n * scale;
  canvas.style.width = canvas.style.height = `${Math.round((n * scale) / (window.devicePixelRatio || 1))}px`;
  const g = canvas.getContext("2d");
  if (!g) return;
  g.fillStyle = "#fff";
  g.fillRect(0, 0, canvas.width, canvas.height);
  g.fillStyle = "#000";
  for (let y = 0; y < q.size; y++) for (let x = 0; x < q.size; x++) if (q.modules[y][x]) g.fillRect((x + 4) * scale, (y + 4) * scale, scale, scale);
}

/** Shown when the page runs in a plain browser (npm run dev), where nothing can be shared on the network. */
export const SEND_NEEDS_APP = "Sending to the phone needs the Windows app (the page in a browser can't share files on your network).\n\nUse File › Save as…, copy the file to the phone, then Open mission in the drone app.";

export class SendDialog {
  private dlg: HTMLDialogElement | null = null;
  private timer: number | undefined;
  private busy = false;

  get visible(): boolean { return !!this.dlg?.open; }

  /**
   * Starts sharing the mission file and shows its code. fileName: the suggested file name (no extension);
   * missionName: shown in the window. In a plain browser (npm run dev) there is no Windows side, so it only explains.
   */
  async open(fileName: string, missionName: string, data: Uint8Array): Promise<void> {
    const p = window.planner;
    if (!p) {
      window.alert(SEND_NEEDS_APP);
      return;
    }
    if (this.busy) return;
    this.busy = true;
    try {
      this.close();
      const r = await p.sendToPhone(fileName, data);
      if (r.error || r.urls.length === 0) {
        window.alert(r.error ?? "Couldn't start sharing. Save the mission and copy the file to the phone instead.");
        return;
      }
      this.show(missionName, r);
    } finally {
      this.busy = false;
    }
  }

  /** Stops sharing and closes the window. */
  close(): void {
    const d = this.dlg;
    this.stopTimer();
    if (d) {
      this.dlg = null;
      if (d.open) d.close();
      d.remove();
    }
    void window.planner?.stopSending();
  }

  private stopTimer(): void {
    if (this.timer !== undefined) { clearInterval(this.timer); this.timer = undefined; }
  }

  private show(missionName: string, r: SendStartResult): void {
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

    const stop = btn("Stop sharing", () => this.close(), "primary", "Stops sharing now. The code stops working.");
    stop.id = "send-stop";
    stop.prepend(icon("stop", 18));
    const help = h("ul", { class: "send-help" },
      h("li", {}, "On the phone: DroneSurvey › Missions › Scan from planner, then point the camera at this code."),
      h("li", {}, "The phone and this PC must be on the same Wi-Fi, or the phone on this PC's hotspot. Guest Wi-Fi often keeps devices apart."),
      h("li", {}, "Windows may ask whether the planner can use private networks. Allow it."),
      h("li", {}, "If it doesn't connect: File › Save as…, copy the file to the phone, then Open mission."),
    );
    const body = h("div", { class: "send-body" },
      h("p", { class: "send-name" }, h("b", {}, missionName), h("span", { class: "send-size" }, ` · ${formatBytes(r.size)}`)),
      picker,
      qrBox,
      where,
      status,
      help,
      h("p", { class: "send-note" }, "Sends the mission as it was reviewed. Later changes need a new send. Nothing flies by itself: the phone shows its own review first."),
    );
    const dlg = h("dialog", { id: "send-dialog", class: "updater-dialog send-dialog", "aria-labelledby": "send-title" },
      h("h2", { id: "send-title" }, "Send to phone"), body, h("div", { class: "updater-foot" }, stop));
    dlg.addEventListener("close", () => { if (this.dlg === dlg) this.close(); });
    document.body.append(dlg);
    this.dlg = dlg;
    setUrl(r.urls[0]);
    dlg.showModal();
    stop.focus();

    const tick = () => {
      const left = r.expiresAt - Date.now();
      countdown.textContent = formatCountdown(left);
      if (left > 0) return;
      this.stopTimer();
      void window.planner?.stopSending();
      qrBox.replaceChildren(h("p", { class: "send-expired" }, "Sharing stopped after 10 minutes, so this code no longer works. Send again for a new one."));
      picker?.remove();
      where.remove();
      status.remove();
      stop.textContent = "Close";
    };
    tick();
    this.timer = window.setInterval(tick, 1000);
  }
}
