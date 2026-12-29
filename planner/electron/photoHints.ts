// Photo hints (docs/PHOTO_HINTS.md), Windows side: fetches the model once (one pinned address, checked by SHA-256) into
// the planner's own folder, then runs it in a separate process so the window stays usable. Photos never leave the PC.
import { app, net, utilityProcess, type IpcMain, type UtilityProcess } from "electron";
import { createHash } from "node:crypto";
import { createWriteStream, promises as fs } from "node:fs";
import path from "node:path";
import { MODEL, SIDE } from "../src/core/models/photoHints";
import type { HintAnswer } from "./bridge";

/** Smoke runs keep their stand-in model in their own folder. */
const file = () => path.join(process.env.PLANNER_SMOKE ?? app.getPath("userData"), "photo-hints", `${MODEL.sha256.slice(0, 16)}.onnx`);
const ready = () => fs.access(file()).then(() => true, () => false);

let getting: AbortController | null = null;

async function get(onProgress: (f: number) => void): Promise<{ error?: string }> {
  if (await ready()) return {};
  if (getting) return { error: "The model is already downloading." };
  const ctl = (getting = new AbortController());
  const part = `${file()}.part`;
  try {
    await fs.mkdir(path.dirname(part), { recursive: true });
    const r = await net.fetch(MODEL.url, { signal: ctl.signal });
    if (!r.ok || !r.body) throw new Error(`The server answered ${r.status}.`);
    const out = createWriteStream(part), hash = createHash("sha256"), reader = r.body.getReader();
    let failed: Error | null = null, done = 0, last = 0;
    out.on("error", (e) => { failed = e; });
    try {
      for (;;) {
        const { done: end, value } = await reader.read();
        if (end) break;
        done += value.length;
        if (done > MODEL.bytes) throw new Error("The server sent a different file.");
        hash.update(value);
        await new Promise<void>((res, rej) => out.write(value, (e) => (e ? rej(e) : res())));
        if (Date.now() - last > 250) { last = Date.now(); onProgress(done / MODEL.bytes); }
      }
    } finally {
      await new Promise<void>((res) => out.close(() => res()));
    }
    if (failed) throw failed;
    if (hash.digest("hex") !== MODEL.sha256) throw new Error("The file arrived damaged or isn't the one expected. Try again.");
    await fs.rename(part, file());
    return {};
  } catch (e) {
    await fs.rm(part, { force: true }).catch(() => undefined);
    const msg = String((e as Error)?.message ?? e);
    return { error: ctl.signal.aborted ? "Stopped." : /ENOSPC/.test(msg) ? "The PC's disk is full." : msg };
  } finally {
    getting = null;
  }
}

let proc: UtilityProcess | null = null;
let waiting: ((a: HintAnswer) => void) | null = null;

/** Runs the model on one square of a photo (SIDE x SIDE RGBA). One at a time; the page waits for each answer. */
async function look(rgba: unknown): Promise<HintAnswer> {
  if (!(rgba instanceof Uint8Array) || rgba.length !== SIDE * SIDE * 4) return { error: "Nothing to look at." };
  if (!(await ready())) return { error: "The model isn't on this PC yet." };
  if (waiting) return { error: "Still looking at the last one." };
  return new Promise((resolve) => {
    waiting = (a) => { waiting = null; resolve(a); };
    if (!proc) {
      const p = (proc = utilityProcess.fork(path.join(__dirname, "hintsWorker.cjs"), [file()], { serviceName: "Photo hints" }));
      p.on("message", (a: HintAnswer) => { if (proc === p) waiting?.(a); });
      p.on("exit", () => { if (proc === p) { proc = null; waiting?.({ error: "The model stopped (the PC may be short of memory)." }); } });
    }
    proc.postMessage(rgba);
  });
}

/** Ends the model's process, which gives its memory back (about 1 GB). */
function stop(): void {
  const p = proc;
  proc = null;
  p?.kill();
  waiting?.({ error: "Stopped." });
}

export function registerPhotoHints(ipc: IpcMain): void {
  ipc.handle("hints:ready", () => ready());
  ipc.handle("hints:get", (e) => get((f) => { if (!e.sender.isDestroyed()) e.sender.send("hints:progress", f); }));
  ipc.handle("hints:look", (_e, rgba: unknown) => look(rgba));
  ipc.handle("hints:stop", () => { getting?.abort(); stop(); });
}
