// Planner updates, on the Windows side. Checks the planner releases on GitHub, downloads a newer installer only when the
// user asks, checks its SHA-256 against the release's SHA256SUMS.txt, and starts it only when the user asks again. The
// page never hands over a download address: every address comes from the last check here, and only this repository's
// own release downloads are accepted (src/core/update.ts). Nothing is downloaded or installed on its own.
import { app, net, type WebContents } from "electron";
import { createHash } from "node:crypto";
import { createWriteStream, promises as fs } from "node:fs";
import path from "node:path";
import { spawn } from "node:child_process";
import { checksumFor, newestRelease, parseVersion, compareVersions, RELEASES_API, type UpdateInfo } from "../src/core/update";

const CHECK_TIMEOUT_MS = 20_000;
const DOWNLOAD_TIMEOUT_MS = 15 * 60_000;
const MAX_INSTALLER_BYTES = 400 * 1024 * 1024;

export interface UpdateCheck {
  current: string;
  /** The newest planner release found, newer or not (null when none was found). */
  newest: UpdateInfo | null;
  /** True when newest is newer than the running version. */
  available: boolean;
  error?: string;
}

export interface UpdateDownload { ok: boolean; version?: string; error?: string }
export interface UpdateInstall { ok: boolean; error?: string }

let lastCheck: UpdateCheck | null = null;
let downloaded: { version: string; file: string; sha256: string } | null = null;
let downloading = false;

const ua = () => `DroneSurveyPlanner/${app.getVersion()}`;

async function fetchWithTimeout(url: string, ms: number, accept: string): Promise<Response> {
  const ctl = new AbortController();
  const t = setTimeout(() => ctl.abort(), ms);
  try {
    return await net.fetch(url, { signal: ctl.signal, headers: { Accept: accept, "User-Agent": ua() } });
  } finally {
    clearTimeout(t);
  }
}

function plainError(e: unknown, what: string): string {
  const m = (e as Error)?.name === "AbortError" ? "it took too long" : String((e as Error)?.message ?? e);
  return `Couldn't ${what} (${m.slice(0, 160)}). Check the internet connection and try again.`;
}

/** Reads the planner releases and says whether a newer one is out. Never rejects. */
export async function checkForUpdate(): Promise<UpdateCheck> {
  const current = app.getVersion();
  try {
    const res = await fetchWithTimeout(RELEASES_API, CHECK_TIMEOUT_MS, "application/vnd.github+json");
    if (res.status === 403 || res.status === 429) return (lastCheck = { current, newest: null, available: false, error: "GitHub is limiting update checks right now. Try again in an hour." });
    if (!res.ok) return (lastCheck = { current, newest: null, available: false, error: `GitHub answered ${res.status} to the update check. Try again later.` });
    const newest = newestRelease(await res.json());
    const cur = parseVersion(current);
    const available = !!newest && !!cur && compareVersions(parseVersion(newest.version)!, cur) > 0;
    return (lastCheck = { current, newest, available });
  } catch (e) {
    return (lastCheck = { current, newest: null, available: false, error: plainError(e, "check for updates") });
  }
}

async function folder(): Promise<string> {
  const dir = path.join(app.getPath("temp"), "DroneSurveyPlannerUpdate");
  await fs.mkdir(dir, { recursive: true });
  return dir;
}

/**
 * Downloads the installer for `version`, which must be the newer release from the last check, and checks its SHA-256.
 * Sends progress to the page as planner:update-progress (0..1, or -1 when the size isn't known). Never rejects.
 */
export async function downloadUpdate(version: unknown, sender: WebContents): Promise<UpdateDownload> {
  const u = lastCheck?.available ? lastCheck.newest : null;
  if (!u || version !== u.version) return { ok: false, error: "Check for updates again first." };
  if (downloading) return { ok: false, error: "The download is already running." };
  if (downloaded?.version === u.version) return { ok: true, version: u.version };
  downloading = true;
  const dir = await folder();
  const file = path.join(dir, u.installerName);
  const part = `${file}.part`;
  try {
    // The checksum first: without it the installer can't be trusted, so there's no point fetching it.
    const sumsRes = await fetchWithTimeout(u.sumsUrl, CHECK_TIMEOUT_MS, "text/plain, */*");
    if (!sumsRes.ok) throw new Error(`the checksum file answered ${sumsRes.status}`);
    const want = checksumFor(await sumsRes.text(), u.installerName);
    if (!want) throw new Error("the release's checksum file doesn't list the installer");

    const res = await fetchWithTimeout(u.installerUrl, DOWNLOAD_TIMEOUT_MS, "application/octet-stream, */*");
    if (!res.ok || !res.body) throw new Error(`the download answered ${res.status}`);
    const total = Number(res.headers.get("content-length")) || u.installerBytes || 0;
    if (total > MAX_INSTALLER_BYTES) throw new Error("the installer is far larger than expected");
    const hash = createHash("sha256");
    const out = createWriteStream(part);
    const reader = res.body.getReader();
    let got = 0, lastSent = 0;
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      got += value.byteLength;
      if (got > MAX_INSTALLER_BYTES) throw new Error("the installer is far larger than expected");
      hash.update(value);
      if (!out.write(value)) await new Promise<void>((r) => out.once("drain", () => r()));
      const now = Date.now();
      if (now - lastSent > 250 && !sender.isDestroyed()) { lastSent = now; sender.send("planner:update-progress", total ? got / total : -1); }
    }
    await new Promise<void>((resolve, reject) => out.end((err?: Error | null) => (err ? reject(err) : resolve())));
    const sha = hash.digest("hex");
    if (sha !== want) throw new Error("the downloaded file doesn't match the release's checksum, so it was deleted");
    await fs.rm(file, { force: true });
    await fs.rename(part, file);
    downloaded = { version: u.version, file, sha256: sha };
    if (!sender.isDestroyed()) sender.send("planner:update-progress", 1);
    return { ok: true, version: u.version };
  } catch (e) {
    await fs.rm(part, { force: true }).catch(() => undefined);
    return { ok: false, error: plainError(e, "download the update") };
  } finally {
    downloading = false;
  }
}

/** Starts the downloaded, checked installer and closes the planner so it can replace the files. Never rejects. */
export async function installUpdate(version: unknown): Promise<UpdateInstall> {
  const d = downloaded;
  if (!d || version !== d.version) return { ok: false, error: "Download the update first." };
  if (process.platform !== "win32" || !app.isPackaged) return { ok: false, error: "Updates install only in the installed Windows app." };
  try {
    // Check the file once more right before starting it, in case it changed on disk since the download.
    const sha = createHash("sha256").update(await fs.readFile(d.file)).digest("hex");
    if (sha !== d.sha256) { downloaded = null; await fs.rm(d.file, { force: true }); return { ok: false, error: "The downloaded installer changed on disk, so it was deleted. Download it again." }; }
    const child = spawn(d.file, [], { detached: true, stdio: "ignore", windowsHide: false });
    child.unref();
    setTimeout(() => app.quit(), 500);
    return { ok: true };
  } catch (e) {
    return { ok: false, error: plainError(e, "start the installer") };
  }
}
