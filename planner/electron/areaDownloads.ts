// Area downloads (docs/AREA_DOWNLOADS.md): lists terrain and lidar files for an area, downloads the one the pilot
// picks into the planner's own folder (userData/area-downloads), and hands saved files back to the page by id, so
// they open again with no internet. The page never sends an address: it sends an id from the last list, and every
// address was built or checked in src/core/areaDownloads.ts.
import { app, net, type IpcMain, type WebContents } from "electron";
import { promises as fs, createWriteStream } from "node:fs";
import path from "node:path";
import {
  coverOf, demOption, listAreaOptions, streamOption, validArea,
  type AreaOption, type DownloadKind,
} from "../src/core/areaDownloads";
import type { FetchLike } from "../src/core/lidar";

export interface SavedArea extends AreaOption { file: string; savedBytes: number; savedAt: string }
export interface AreaListAnswer { options: Array<AreaOption & { saved: boolean }>; saved: SavedArea[]; errors: string[]; freeBytes: number | null }

const MAX_BYTES: Record<DownloadKind, number> = { terrain: 400 * 2 ** 20, lidar: 2 ** 30 };
const KINDS: ReadonlySet<string> = new Set(["terrain", "lidar"]);
const dir = () => path.join(app.getPath("userData"), "area-downloads");
const indexPath = () => path.join(dir(), "index.json");
const ua = () => `DroneSurveyPlanner/${app.getVersion()}`;
const fetchLike = ((url, init) => net.fetch(url, init)) as FetchLike;

/** What the last lists offered, by id (only these can be downloaded). */
const offered = new Map<string, AreaOption>();
const running = new Map<string, AbortController>();

async function readIndex(): Promise<SavedArea[]> {
  try {
    const list = JSON.parse(await fs.readFile(indexPath(), "utf8")) as SavedArea[];
    return Array.isArray(list) ? list.filter((s) => s && typeof s.id === "string" && /^[0-9a-f]{16}$/.test(s.id)) : [];
  } catch {
    return [];
  }
}

async function writeIndex(list: SavedArea[]): Promise<void> {
  await fs.mkdir(dir(), { recursive: true });
  const tmp = `${indexPath()}.tmp`;
  await fs.writeFile(tmp, JSON.stringify(list, null, 1));
  await fs.rename(tmp, indexPath());
}

/** The saved copy's path: the id plus the kind's extension, never a name from outside. */
const fileFor = (o: AreaOption) => path.join(dir(), `${o.id}.${o.kind === "lidar" ? "laz" : "tif"}`);

const kindsOf = (v: unknown): DownloadKind[] => (Array.isArray(v) ? v.filter((k): k is DownloadKind => typeof k === "string" && KINDS.has(k)) : []);

async function list(kindsArg: unknown, areaArg: unknown): Promise<AreaListAnswer> {
  const kinds = kindsOf(kindsArg), area = validArea(areaArg);
  const saved = (await readIndex()).filter((s) => kinds.includes(s.kind));
  const free = await fs.statfs?.(app.getPath("userData")).then((s) => s.bavail * s.bsize).catch(() => null) ?? null;
  if (!area || !kinds.length) return { options: [], saved: [], errors: ["The area is too big (wider than half a degree, about 55 km) or not set. Zoom in or pick a smaller mission."], freeBytes: free };
  const near = saved.filter((s) => coverOf(area, s.box) > 0);
  // Smoke runs never ask the servers (CI must not probe them); the USGS ground cut is built here, so it's still listed.
  if (process.env.PLANNER_SMOKE) return { options: kinds.includes("terrain") ? [{ ...demOption(area), saved: false }] : [], saved: near, errors: ["The smoke test doesn't ask the download servers."], freeBytes: free };
  const r = await listAreaOptions(fetchLike, kinds, area, ua());
  const have = new Set(saved.map((s) => s.id));
  for (const o of r.options) offered.set(o.id, o);
  while (offered.size > 500) offered.delete(offered.keys().next().value!);
  return { options: r.options.map((o) => ({ ...o, saved: have.has(o.id) })), saved: near.filter((s) => !r.options.some((o) => o.id === s.id)), errors: r.errors, freeBytes: free };
}

async function download(id: unknown, sender: WebContents): Promise<{ saved?: SavedArea; error?: string }> {
  if (typeof id !== "string") return { error: "Nothing to download." };
  const already = (await readIndex()).find((s) => s.id === id);
  if (already) return { saved: already };
  const o = offered.get(id);
  if (!o) return { error: "That file isn't in the list any more. Look again." };
  if (running.has(id)) return { error: "That file is already downloading." };
  const ctl = new AbortController();
  running.set(id, ctl);
  await fs.mkdir(dir(), { recursive: true });
  const final = fileFor(o), part = `${final}.part`;
  const out = createWriteStream(part);
  let last = 0;
  try {
    const bytes = await streamOption(fetchLike, o, {
      userAgent: ua(), signal: ctl.signal, maxBytes: MAX_BYTES[o.kind],
      write: (chunk) => new Promise<void>((res, rej) => out.write(chunk, (e) => (e ? rej(e) : res()))),
      onProgress: (done, total) => {
        const now = Date.now();
        if (now - last > 250 && !sender.isDestroyed()) { last = now; sender.send("downloads:progress", { id, done, total }); }
      },
    });
    await new Promise<void>((res, rej) => out.end((e?: Error | null) => (e ? rej(e) : res())));
    await fs.rename(part, final);
    const saved: SavedArea = { ...o, file: path.basename(final), savedBytes: bytes, savedAt: new Date().toISOString() };
    await writeIndex([...(await readIndex()).filter((s) => s.id !== id), saved]);
    return { saved };
  } catch (e) {
    out.destroy();
    await fs.rm(part, { force: true }).catch(() => undefined);
    const msg = ctl.signal.aborted ? "Stopped." : (e as Error)?.name === "AbortError" ? "No answer in time." : String((e as Error)?.message ?? e);
    return { error: /ENOSPC/.test(msg) ? "The PC's disk is full." : msg };
  } finally {
    running.delete(id);
  }
}

async function read(id: unknown): Promise<{ name: string; data: Uint8Array } | { error: string }> {
  const s = (await readIndex()).find((x) => x.id === id);
  if (!s) return { error: "That saved file isn't there any more." };
  try {
    return { name: s.fileName, data: new Uint8Array(await fs.readFile(fileFor(s))) };
  } catch {
    await writeIndex((await readIndex()).filter((x) => x.id !== s.id));
    return { error: "That saved file is missing from the planner's folder. Download it again." };
  }
}

async function remove(id: unknown): Promise<{ error?: string }> {
  const all = await readIndex(), s = all.find((x) => x.id === id);
  if (!s) return {};
  await fs.rm(fileFor(s), { force: true });
  await writeIndex(all.filter((x) => x.id !== s.id));
  return {};
}

export function registerAreaDownloads(ipc: IpcMain): void {
  ipc.handle("downloads:list", (_e, kinds: unknown, area: unknown) => list(kinds, area));
  ipc.handle("downloads:get", (e, id: unknown) => download(id, e.sender));
  ipc.handle("downloads:stop", (_e, id: unknown) => { if (typeof id === "string") running.get(id)?.abort(); });
  ipc.handle("downloads:read", (_e, id: unknown) => read(id));
  ipc.handle("downloads:remove", (_e, id: unknown) => remove(id));
}
