// Planner updates in the window: File › Check for updates… and the version label (View menu) open the update dialog,
// and an Update badge appears next to undo/redo in the header when a newer planner is out. Checking is automatic and read-only; downloading and installing each need a click, and the file is
// checked against the release's SHA-256 on the Windows side before it can be started (electron/updater.ts).
import "./updater.css";
import type { UpdateCheckResult } from "../../electron/bridge";
import { btn, h } from "./dom";

/** Seconds after start before the first (silent) check, so it doesn't compete with the map and terrain loading. */
const FIRST_CHECK_MS = 8000;

export class Updater {
  private last: UpdateCheckResult | null = null;
  private dlg: HTMLDialogElement | null = null;
  private progress: HTMLProgressElement | null = null;
  private state: "idle" | "downloading" | "downloaded" | "installing" = "idle";
  private told = false;

  /**
   * label: the version text (made clickable). badge: a hidden header button shown only when a newer version is out.
   * beforeInstall: saves the draft right before the planner closes for the installer.
   */
  constructor(private readonly label: HTMLElement, private readonly toast: (text: string, ms?: number) => void, private readonly beforeInstall: () => void = () => undefined, private readonly badge: HTMLElement | null = null) {
    const p = window.planner;
    label.classList.add("updater-link");
    label.setAttribute("role", "button");
    label.tabIndex = 0;
    label.title = p ? "Check for planner updates" : "Updates are checked in the Windows app";
    const open = () => void this.openDialog();
    label.addEventListener("click", open);
    label.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); open(); } });
    badge?.addEventListener("click", open);
    if (!p) return;
    p.onUpdateProgress((f) => { if (this.progress) { if (f < 0) this.progress.removeAttribute("value"); else this.progress.value = f; } });
    setTimeout(() => void this.check(true), FIRST_CHECK_MS);
  }

  /** The last check's answer, for the smoke check. */
  get result(): UpdateCheckResult | null { return this.last; }

  /** Asks the Windows side. quiet: no dialog; a newer version is shown on the label and in one toast. */
  async check(quiet = false): Promise<UpdateCheckResult | null> {
    const p = window.planner;
    if (!p) return null;
    const r = await p.checkForUpdate();
    this.last = r;
    this.label.dataset.updateNewest = r.newest?.version ?? "";
    this.label.dataset.updateError = r.error ?? "";
    if (r.available && r.newest) {
      this.label.classList.add("update-available");
      this.label.textContent = `v${r.current} · Update to ${r.newest.version}`;
      this.label.title = `Planner ${r.newest.version} is available. Click to see what's new.`;
      if (this.badge) {
        this.badge.hidden = false;
        const t = this.badge.querySelector<HTMLElement>("#update-badge-text") ?? this.badge;
        t.textContent = "Update";
        this.badge.title = `Planner ${r.newest.version} is available. Click to see what's new. Nothing downloads until you click Download.`;
      }
      if (quiet && !this.told) { this.told = true; this.toast(`Planner ${r.newest.version} is available. Click Update (next to undo and redo) or File › Check for updates… to see what's new.`, 9000); }
    } else if (this.badge && !r.error) {
      this.badge.hidden = true;
      this.label.classList.remove("update-available");
      this.label.textContent = `v${r.current}`;
    }
    return r;
  }

  private shell(title: string): { body: HTMLElement; foot: HTMLElement } {
    this.dlg?.close();
    this.dlg?.remove();
    const body = h("div", { class: "updater-body" });
    const foot = h("div", { class: "updater-foot" });
    const dlg = h("dialog", { id: "updater-dialog", class: "updater-dialog", "aria-label": title }, h("h2", {}, title), body, foot);
    dlg.addEventListener("cancel", (e) => { if (this.state === "downloading" || this.state === "installing") e.preventDefault(); });
    dlg.addEventListener("close", () => { if (this.dlg === dlg) { dlg.remove(); this.dlg = null; this.progress = null; } });
    document.body.append(dlg);
    this.dlg = dlg;
    dlg.showModal();
    return { body, foot };
  }

  private close(): void { this.dlg?.close(); }

  async openDialog(): Promise<void> {
    const p = window.planner;
    if (!p) { this.toast("Updates are checked in the Windows app."); return; }
    if (this.state === "downloading" || this.state === "downloaded") { this.showAvailable(); return; }
    const { body, foot } = this.shell("Planner updates");
    body.append(h("p", {}, "Checking for a newer planner…"));
    foot.append(btn("Close", () => this.close()));
    const r = await this.check();
    if (!this.dlg) return; // closed while checking
    if (!r || r.error) {
      body.replaceChildren(h("p", { class: "updater-error" }, r?.error ?? "Couldn't check for updates."));
      return;
    }
    if (!r.available || !r.newest) {
      const base = /^(\d+\.\d+\.\d+)-/.exec(r.current)?.[1];
      body.replaceChildren(h("p", {}, base
        ? `This is test build ${r.current}. The planner will offer regular release ${base} or newer when it is out; other test builds are on the release page.`
        : `You have the newest planner, version ${r.current}.`));
      return;
    }
    this.showAvailable();
  }

  private showAvailable(): void {
    const p = window.planner;
    const r = this.last;
    if (!p || !r?.newest) return;
    const u = r.newest;
    const date = u.publishedAt ? new Date(u.publishedAt).toLocaleDateString(undefined, { year: "numeric", month: "short", day: "numeric" }) : "";
    const size = u.installerBytes ? ` · ${(u.installerBytes / 1048576).toFixed(0)} MB` : "";
    const { body, foot } = this.shell(`Planner ${u.version} is available`);
    body.append(
      h("p", {}, `You have ${r.current}. ${date ? `Version ${u.version} came out ${date}${size}.` : ""}`),
      h("div", { class: "updater-notes", id: "updater-notes" }, u.notes || "No notes for this release."),
    );
    const status = h("p", { class: "updater-note", id: "updater-status" }, "Nothing is downloaded until you click Download.");
    body.append(status);
    const later = btn("Later", () => this.close());
    const page = btn("Release page", () => void p.openExternal(u.pageUrl), "", "Opens the release on GitHub in your browser");
    const action = btn(this.state === "downloaded" ? "Install now" : "Download", () => void go(), "primary");
    action.id = "updater-action";
    foot.append(page, later, action);
    if (this.state === "downloaded") status.textContent = "Downloaded and checked. Install now closes the planner and starts the installer. Your current plan is kept and opens again afterwards.";
    if (this.state === "downloading") { action.disabled = true; this.showProgress(body, status); }

    const go = async () => {
      if (this.state === "downloaded") {
        this.state = "installing";
        action.disabled = true; later.disabled = true;
        status.textContent = "Starting the installer. The planner will close.";
        this.beforeInstall();
        const res = await p.installUpdate(u.version);
        if (!res.ok) { this.state = "downloaded"; action.disabled = false; later.disabled = false; status.className = "updater-error"; status.textContent = res.error ?? "Couldn't start the installer."; }
        return;
      }
      this.state = "downloading";
      action.disabled = true;
      this.showProgress(body, status);
      const res = await p.downloadUpdate(u.version);
      if (!res.ok) {
        this.state = "idle";
        status.className = "updater-error";
        status.textContent = res.error ?? "The download failed.";
        action.disabled = false;
        action.textContent = "Try again";
        this.progress?.remove(); this.progress = null;
        return;
      }
      this.state = "downloaded";
      status.className = "updater-note";
      status.textContent = "Downloaded and checked against the release's SHA-256. Install now closes the planner and starts the installer. Your current plan is kept and opens again afterwards.";
      action.disabled = false;
      action.textContent = "Install now";
    };
  }

  private showProgress(body: HTMLElement, status: HTMLElement): void {
    status.className = "updater-note";
    status.textContent = "Downloading…";
    const bar = h("progress", { class: "updater-progress", max: 1 });
    bar.removeAttribute("value");
    body.insertBefore(bar, status);
    this.progress = bar;
  }
}
