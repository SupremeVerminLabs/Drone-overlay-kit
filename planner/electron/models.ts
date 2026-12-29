// Windows side of Models (Woodlands phase 1): the project folder, photo picking and reading (by number, never by
// path), the processor job (core/models/processor.ts) talking to a local NodeODM node, unpacking its results into a
// new revision that becomes active only after it validates, and the save/copy dialogs for exports.
// Nothing here connects to a drone, and the processor address must be local (checked in core/models/processor.ts).
import { dialog, type BrowserWindow, type IpcMain } from "electron";
import { createReadStream, createWriteStream, promises as fs } from "node:fs";
import path from "node:path";
import os from "node:os";
import zlib from "node:zlib";
import { createHash } from "node:crypto";
import { Readable } from "node:stream";
import { pipeline } from "node:stream/promises";
import { BuildJob, checkProcessorUrl, type JobStatus, type ProcessorApi } from "../src/core/models/processor";
import { localDataStart, parseCentralDirectory, parseEocd, parseZip64Eocd, safeEntryPath, ZIP_TAIL_BYTES } from "../src/core/models/zip";
import { nextRevision, parseProject, pickPointCloud, type ModelsProject, type Revision } from "../src/core/models/project";
import { readLasHeader } from "../src/core/models/pointCloud";

const MAX_PHOTOS = 2000;
const MAX_PHOTO_BYTES = 60 * 1024 * 1024;
const MAX_CLOUD_BYTES = 1024 * 1024 * 1024;
const UPLOAD_BATCH = 5;

let win: BrowserWindow | null = null;
let projectDir: string | null = null;
let photoPaths: string[] = [];
let job: BuildJob | null = null;

const OPEN_KINDS = {
  cloud: { name: "Point clouds", extensions: ["las", "laz", "ply"], max: MAX_CLOUD_BYTES },
  ground: { name: "Ground (terrain GeoTIFF or lidar)", extensions: ["tif", "tiff", "las", "laz"], max: MAX_CLOUD_BYTES },
  control: { name: "Ground control (gcp_list.txt)", extensions: ["txt"], max: 5 * 1024 * 1024 },
  points: { name: "Surveyed points (points.txt or CSV)", extensions: ["txt", "csv"], max: 5 * 1024 * 1024 },
  pano: { name: "360 pictures (JPEG)", extensions: ["jpg", "jpeg"], max: 100 * 1024 * 1024 },
  report: { name: "Inspection report (HTML)", extensions: ["html", "htm"], max: 300 * 1024 * 1024 },
} as const;
const SAVE_KINDS = {
  png: { name: "Picture", ext: "png" },
  jpg: { name: "360 picture (JPEG)", ext: "jpg" },
  glb: { name: "3D model (glTF binary)", ext: "glb" },
  dsreview: { name: "DroneSurvey review copy", ext: "dsreview" },
  html: { name: "Report (HTML)", ext: "html" },
  dsmap: { name: "DroneSurvey phone map", ext: "dsmap" },
  kml: { name: "Google Earth file (KML)", ext: "kml" },
  txt: { name: "Points for the marker finder", ext: "txt" },
  dxf: { name: "CAD drawing (DXF)", ext: "dxf" },
} as const;

const sha256 = (b: Uint8Array) => createHash("sha256").update(b).digest("hex");
const sendStatus = (s: JobStatus) => win?.webContents.send("models:job-status", s);
const inside = (root: string, p: string) => { const r = path.relative(root, p); return !!r && !r.startsWith("..") && !path.isAbsolute(r); };

async function readProjectFile(): Promise<(ModelsProject & { photoPaths?: string[] }) | null> {
  if (!projectDir) return null;
  try {
    const text = await fs.readFile(path.join(projectDir, "project.json"), "utf8");
    return { ...parseProject(text), photoPaths: (JSON.parse(text) as { photoPaths?: string[] }).photoPaths };
  } catch { return null; }
}

/** Writes project.json atomically. The Windows side owns revisions, active and job; the page owns the rest. */
async function writeProjectFile(p: ModelsProject, own: Partial<Pick<ModelsProject, "revisions" | "active" | "job">> | null): Promise<void> {
  if (!projectDir) throw new Error("No project folder is open.");
  const disk = await readProjectFile();
  const merged = { ...p, revisions: own?.revisions ?? disk?.revisions ?? p.revisions, active: own && "active" in own ? own.active : disk ? disk.active : p.active, job: own && "job" in own ? own.job : disk ? disk.job : p.job, photoPaths };
  const tmp = path.join(projectDir, "project.json.tmp");
  await fs.writeFile(tmp, JSON.stringify(merged, null, 1));
  await fs.rename(tmp, path.join(projectDir, "project.json"));
}

async function smokeDir(): Promise<string> {
  const d = path.join(process.env.PLANNER_SMOKE ?? os.tmpdir(), "models-project");
  await fs.mkdir(d, { recursive: true });
  return d;
}

/** Project folder: new (an empty folder) or open (one with project.json). Returns the project text for "open". */
async function pickProject(mode: "new" | "open"): Promise<{ folder: string; text: string | null } | { error: string } | null> {
  let dir: string;
  if (process.env.PLANNER_SMOKE) dir = await smokeDir();
  else {
    const r = await dialog.showOpenDialog(win!, { title: mode === "new" ? "Choose an empty folder for the model project" : "Open a model project folder", properties: ["openDirectory", "createDirectory"] });
    if (r.canceled || !r.filePaths[0]) return null;
    dir = r.filePaths[0];
  }
  const hasProject = await fs.stat(path.join(dir, "project.json")).then(() => true, () => false);
  if (mode === "open" && !hasProject) return { error: "That folder has no project.json. Pick a model project folder, or start a new project." };
  if (mode === "new" && !process.env.PLANNER_SMOKE) {
    const entries = (await fs.readdir(dir)).filter((n) => !n.startsWith("."));
    if (hasProject) return { error: "That folder already has a model project. Use Open project instead." };
    if (entries.length) return { error: "Choose an empty folder: the project keeps its results and copies there." };
  }
  projectDir = dir;
  photoPaths = [];
  let text: string | null = null;
  if (mode === "open") {
    const raw = JSON.parse(await fs.readFile(path.join(dir, "project.json"), "utf8")) as { photoPaths?: unknown };
    photoPaths = Array.isArray(raw.photoPaths) ? raw.photoPaths.filter((p): p is string => typeof p === "string").slice(0, MAX_PHOTOS) : [];
    delete raw.photoPaths;
    text = JSON.stringify(raw);
  }
  return { folder: path.basename(dir), text };
}

async function pickPhotos(): Promise<{ names: string[]; bytes: number[]; dropped: number } | null> {
  let files: string[];
  if (process.env.PLANNER_SMOKE) {
    const d = path.join(await smokeDir(), "..", "models-photos");
    files = (await fs.readdir(d)).sort().map((n) => path.join(d, n));
  }
  else {
    const r = await dialog.showOpenDialog(win!, { title: "Photos for the model", properties: ["openFile", "multiSelections"], filters: [{ name: "Photos", extensions: ["jpg", "jpeg", "JPG", "JPEG"] }] });
    if (r.canceled || !r.filePaths.length) return null;
    files = r.filePaths;
  }
  const dropped = Math.max(0, files.length - MAX_PHOTOS);
  photoPaths = files.slice(0, MAX_PHOTOS);
  const bytes = await Promise.all(photoPaths.map((f) => fs.stat(f).then((s) => s.size, () => 0)));
  return { names: photoPaths.map((f) => path.basename(f)), bytes, dropped };
}

/** Copies the picked photos into the project's photos folder (so a memory card can be taken out). */
async function copyPhotos(): Promise<{ copied: number; error?: string }> {
  if (!projectDir) return { copied: 0, error: "No project folder is open." };
  const dest = path.join(projectDir, "photos");
  await fs.mkdir(dest, { recursive: true });
  let copied = 0;
  const out: string[] = [];
  for (const [i, f] of photoPaths.entries()) {
    if (inside(dest, f)) { out.push(f); continue; }
    const target = path.join(dest, `${String(i).padStart(4, "0")}-${path.basename(f)}`);
    try { await fs.copyFile(f, target); out.push(target); copied++; }
    catch (e) { return { copied, error: `Couldn't copy ${path.basename(f)} (${(e as Error).message}). The photos that were copied are kept.` }; }
  }
  photoPaths = out;
  return { copied };
}

// ------------------------------------------------------------------------------------------------- processor

function electronApi(base: string, uploads: number[], control: string | null): ProcessorApi {
  const call = async (method: "GET" | "POST", p: string, body?: FormData) => {
    const r = await fetch(`${base}${p}`, { method, body, signal: AbortSignal.timeout(method === "GET" ? 20_000 : 600_000) });
    const text = await r.text();
    if (!r.ok) throw new Error(`the processor said ${r.status}${text ? `: ${text.slice(0, 160)}` : ""}`);
    try { const j = JSON.parse(text); if (j && typeof j === "object" && "error" in j) throw new Error(String(j.error)); return j; }
    catch (e) { if (e instanceof SyntaxError) throw new Error("the processor's answer wasn't readable"); throw e; }
  };
  const form = (o: Record<string, string>) => { const f = new FormData(); for (const [k, v] of Object.entries(o)) f.append(k, v); return f; };
  const work = () => path.join(projectDir!, "work");
  return {
    info: () => call("GET", "/info"),
    init: async (name, options) => {
      const j = await call("POST", "/task/new/init", form({ name: name.slice(0, 80), options: JSON.stringify(options), skipPostProcessing: "true" }));
      if (typeof j?.uuid !== "string") throw new Error("the processor didn't give the job a number");
      return j.uuid;
    },
    upload: async (uuid, progress) => {
      const files = uploads.map((n) => photoPaths[n]).filter(Boolean);
      for (let i = 0; i < files.length; i += UPLOAD_BATCH) {
        const f = new FormData();
        for (const p of files.slice(i, i + UPLOAD_BATCH)) f.append("images", new Blob([(await fs.readFile(p)) as unknown as BlobPart]), path.basename(p));
        if (control && i + UPLOAD_BATCH >= files.length) f.append("images", new Blob([control]), "gcp_list.txt");
        await call("POST", `/task/new/upload/${encodeURIComponent(uuid)}`, f);
        progress(Math.min(1, (i + UPLOAD_BATCH) / files.length));
      }
    },
    commit: async (uuid) => { await call("POST", `/task/new/commit/${encodeURIComponent(uuid)}`); },
    taskInfo: (uuid) => call("GET", `/task/${encodeURIComponent(uuid)}/info`),
    cancel: async (uuid) => { await call("POST", "/task/cancel", form({ uuid })); },
    download: async (uuid, progress) => {
      await fs.mkdir(work(), { recursive: true });
      const r = await fetch(`${base}/task/${encodeURIComponent(uuid)}/download/all.zip`);
      if (!r.ok || !r.body) throw new Error(`the results download failed (${r.status})`);
      const total = Number(r.headers.get("content-length")) || 0;
      let got = 0;
      const src = Readable.fromWeb(r.body as unknown as import("node:stream/web").ReadableStream);
      src.on("data", (c: Buffer) => { got += c.length; if (total) progress(got / total); });
      await pipeline(src, createWriteStream(path.join(work(), `${uuid}.zip`)));
    },
    install: (uuid) => installResults(uuid),
    sleep: (ms) => new Promise((r) => setTimeout(r, ms)),
  };
}

/** Unpacks all.zip into results/rev-N (via a temporary folder), validates the point cloud, then switches the active revision. */
async function installResults(uuid: string): Promise<{ ok: true; revision: number } | { ok: false; error: string }> {
  const dir = projectDir!;
  const zipPath = path.join(dir, "work", `${uuid}.zip`);
  const proj = await readProjectFile();
  if (!proj) return { ok: false, error: "the project file couldn't be read" };
  const n = nextRevision(proj);
  const tmp = path.join(dir, "results", `rev-${n}.partial`);
  await fs.rm(tmp, { recursive: true, force: true });
  await fs.mkdir(tmp, { recursive: true });
  const fh = await fs.open(zipPath, "r");
  const files: string[] = [];
  try {
    const size = (await fh.stat()).size;
    const tailStart = Math.max(0, size - ZIP_TAIL_BYTES);
    const tail = Buffer.alloc(size - tailStart);
    await fh.read(tail, 0, tail.length, tailStart);
    let e = parseEocd(tail, tailStart);
    if ("zip64At" in e) { const rec = Buffer.alloc(56); await fh.read(rec, 0, 56, e.zip64At); e = parseZip64Eocd(rec); }
    if ("error" in e) throw new Error(`the results file: ${e.error}`);
    if (!("cdOffset" in e)) throw new Error("the results file's directory is damaged");
    const cd = Buffer.alloc(e.cdSize);
    await fh.read(cd, 0, e.cdSize, e.cdOffset);
    for (const entry of parseCentralDirectory(cd)) {
      const rel = safeEntryPath(entry.name);
      if (!rel || (entry.method !== 0 && entry.method !== 8)) continue;
      const lh = Buffer.alloc(30);
      await fh.read(lh, 0, 30, entry.localOffset);
      const start = localDataStart(lh, entry.localOffset);
      if (start == null) throw new Error(`the results file is damaged at ${rel}`);
      const out = path.join(tmp, rel);
      if (!inside(tmp, out)) continue;
      await fs.mkdir(path.dirname(out), { recursive: true });
      const src = entry.compSize ? createReadStream(zipPath, { start, end: start + entry.compSize - 1 }) : Readable.from([]);
      await (entry.method === 8 ? pipeline(src, zlib.createInflateRaw(), createWriteStream(out)) : pipeline(src, createWriteStream(out)));
      files.push(rel);
    }
  } catch (err) {
    await fs.rm(tmp, { recursive: true, force: true });
    return { ok: false, error: (err as Error).message };
  } finally { await fh.close(); }
  const cloud = pickPointCloud(files);
  if (!cloud) { await fs.rm(tmp, { recursive: true, force: true }); return { ok: false, error: "there's no point cloud in the results" }; }
  let points = 0;
  try {
    const head = Buffer.alloc(65536);
    const ch = await fs.open(path.join(tmp, cloud), "r");
    try { await ch.read(head, 0, head.length, 0); } finally { await ch.close(); }
    if (/\.(las|laz)$/i.test(cloud)) points = readLasHeader(new Uint8Array(head)).count;
    else { const m = /element vertex (\d+)/.exec(head.toString("latin1")); points = m ? Number(m[1]) : 0; }
    if (!points) throw new Error("the point cloud is empty");
  } catch (err) {
    await fs.rm(tmp, { recursive: true, force: true });
    return { ok: false, error: `the point cloud didn't read (${(err as Error).message})` };
  }
  const final = path.join(dir, "results", `rev-${n}`);
  await fs.rm(final, { recursive: true, force: true });
  await fs.rename(tmp, final);
  const rev: Revision = { n, createdAt: new Date().toISOString(), uuid, files, pointCloud: cloud, points };
  await writeProjectFile(proj, { revisions: [...proj.revisions, rev], active: n, job: null });
  await fs.rm(zipPath, { force: true });
  return { ok: true, revision: n };
}

async function freeBytes(): Promise<number | null> {
  if (!projectDir) return null;
  try { const s = await fs.statfs(projectDir); return s.bavail * s.bsize; } catch { return null; }
}

async function startJob(url: unknown, name: unknown, options: unknown, indexes: unknown, control: unknown, follow: unknown): Promise<{ error?: string }> {
  const u = checkProcessorUrl(String(url ?? ""));
  if ("error" in u) return { error: u.error };
  if (!projectDir) return { error: "Open or start a model project first." };
  if (job && ["uploading", "queued", "running", "downloading", "installing"].includes(job.status.state)) return { error: "A build is already running." };
  const idx = Array.isArray(indexes) ? indexes.filter((n): n is number => Number.isInteger(n) && n >= 0 && n < photoPaths.length) : [];
  const opts = Array.isArray(options) ? options.filter((o) => o && typeof o.name === "string" && /^[a-z0-9-]{1,40}$/.test(o.name)).map((o) => ({ name: o.name as string, value: typeof o.value === "boolean" ? o.value : String(o.value).slice(0, 40) })) : [];
  // Record the job number as soon as the node gives one, so it can be followed after a restart; clear it when the job ends.
  let recorded = false;
  const onStatus = (st: JobStatus) => {
    sendStatus(st);
    if (st.uuid && !recorded && !["done", "failed", "canceled", "idle", "checking", "no-processor"].includes(st.state)) {
      recorded = true;
      void readProjectFile().then((p) => (p ? writeProjectFile(p, { job: { uuid: st.uuid!, startedAt: new Date().toISOString() } }) : undefined));
    }
    if (st.state === "canceled") void readProjectFile().then((p) => (p?.job ? writeProjectFile(p, { job: null }) : undefined));
  };
  job = new BuildJob(electronApi(u.url, idx, typeof control === "string" && control.length < 5_000_000 ? control : null), onStatus);
  if (typeof follow === "string" && /^[A-Za-z0-9-]{8,64}$/.test(follow)) { void job.follow(follow); return {}; }
  if (!idx.length) return { error: "No photos are included." };
  void job.start(String(name ?? "Model"), opts);
  return {};
}

async function readResult(rel: unknown): Promise<{ name: string; data: Uint8Array } | { error: string }> {
  if (!projectDir || typeof rel !== "string") return { error: "No project is open." };
  const root = path.join(projectDir, "results");
  const p = path.join(root, rel);
  if (!inside(root, p)) return { error: "That file isn't in the project's results." };
  const st = await fs.stat(p).catch(() => null);
  if (!st) return { error: "That result file is missing." };
  if (st.size > MAX_CLOUD_BYTES) return { error: `That file is ${(st.size / 2 ** 30).toFixed(1)} GB; the viewer opens up to 1 GB. Build again at lower quality, or open a thinned copy.` };
  return { name: path.basename(p), data: new Uint8Array(await fs.readFile(p)) };
}

async function openFile(kind: unknown): Promise<{ name: string; data: Uint8Array } | { error: string } | null> {
  if (typeof kind !== "string" || !Object.hasOwn(OPEN_KINDS, kind)) return { error: "Unknown file type." };
  const k = OPEN_KINDS[kind as keyof typeof OPEN_KINDS];
  const r = await dialog.showOpenDialog(win!, { properties: ["openFile"], filters: [{ name: k.name, extensions: [...k.extensions] }] });
  if (r.canceled || !r.filePaths[0]) return null;
  const st = await fs.stat(r.filePaths[0]);
  if (st.size > k.max) return { error: `That file is too big (${(st.size / 2 ** 20).toFixed(0)} MB; up to ${(k.max / 2 ** 20).toFixed(0)} MB).` };
  return { name: path.basename(r.filePaths[0]), data: new Uint8Array(await fs.readFile(r.filePaths[0])) };
}

/** Saves bytes and reads them back: the answer carries the SHA-256 of what's on disk, so the page can confirm it. */
async function saveFile(defaultName: unknown, kind: unknown, data: unknown): Promise<{ name: string; sha256: string; bytes: number } | null> {
  if (typeof kind !== "string" || !Object.hasOwn(SAVE_KINDS, kind) || !(data instanceof Uint8Array)) throw new Error("Nothing to save");
  const k = SAVE_KINDS[kind as keyof typeof SAVE_KINDS];
  const safe = String(defaultName || "model").replace(/[\\/:*?"<>|]+/g, "-").slice(0, 120);
  let file: string;
  if (process.env.PLANNER_SMOKE) file = path.join(await smokeDir(), `${safe}.${k.ext}`);
  else {
    const r = await dialog.showSaveDialog(win!, { defaultPath: safe.endsWith(`.${k.ext}`) ? safe : `${safe}.${k.ext}`, filters: [{ name: k.name, extensions: [k.ext] }] });
    if (r.canceled || !r.filePath) return null;
    file = r.filePath;
  }
  await fs.writeFile(file, Buffer.from(data));
  const back = new Uint8Array(await fs.readFile(file));
  return { name: path.basename(file), sha256: sha256(back), bytes: back.length };
}

/** Copies chosen result files (paths in the active revision) and the provenance sidecar into a folder the pilot picks. */
async function exportAnalysis(rev: unknown, files: unknown, sidecar: unknown): Promise<{ folder: string; copied: number; bytes: number } | { error: string } | null> {
  if (!projectDir || typeof rev !== "number" || !Array.isArray(files) || typeof sidecar !== "string") return { error: "Nothing to export." };
  const root = path.join(projectDir, "results", `rev-${rev}`);
  const r = await dialog.showOpenDialog(win!, { title: "Folder for the analysis files", properties: ["openDirectory", "createDirectory"] });
  if (r.canceled || !r.filePaths[0]) return null;
  const dest = r.filePaths[0];
  let copied = 0, bytes = 0;
  const sizes = new Map<string, number>();
  for (const f of files) {
    if (typeof f !== "string") continue;
    const src = path.join(root, f);
    if (!inside(root, src)) continue;
    const name = f.replace(/[\\/]/g, "_");
    await fs.copyFile(src, path.join(dest, name));
    const st = await fs.stat(path.join(dest, name));
    sizes.set(name, st.size);
    bytes += st.size; copied++;
  }
  // The sidecar records each copied file's size as written.
  let text = sidecar;
  try {
    const j = JSON.parse(sidecar) as { products?: Array<{ file: string; bytes: number }> };
    for (const p of j.products ?? []) p.bytes = sizes.get(p.file) ?? 0;
    text = JSON.stringify(j, null, 2);
  } catch { /* keep the page's text */ }
  await fs.writeFile(path.join(dest, "provenance.json"), text);
  return { folder: path.basename(dest), copied, bytes };
}

export function registerModels(ipc: IpcMain, getWin: () => BrowserWindow | null): void {
  const w = () => { win = getWin(); };
  ipc.handle("models:project", (_e, mode: unknown) => { w(); return pickProject(mode === "open" ? "open" : "new"); });
  ipc.handle("models:project-save", async (_e, text: unknown) => {
    if (typeof text !== "string" || text.length > 50_000_000) return { error: "Nothing to save." };
    try { await writeProjectFile(parseProject(text), null); return {}; } catch (e) { return { error: (e as Error).message }; }
  });
  ipc.handle("models:project-reload", async () => { const p = await readProjectFile(); if (!p) return null; const { photoPaths: _p, ...rest } = p; return JSON.stringify(rest); });
  ipc.handle("models:pick-photos", () => { w(); return pickPhotos(); });
  ipc.handle("models:read-photo", async (_e, n: unknown) => {
    if (typeof n !== "number" || !Number.isInteger(n) || n < 0 || n >= photoPaths.length) return null;
    const st = await fs.stat(photoPaths[n]).catch(() => null);
    if (!st || st.size > MAX_PHOTO_BYTES) return null;
    return new Uint8Array(await fs.readFile(photoPaths[n]));
  });
  ipc.handle("models:photo-count", () => photoPaths.length);
  ipc.handle("models:copy-photos", () => copyPhotos());
  ipc.handle("models:free-space", () => freeBytes());
  ipc.handle("models:proc-info", async (_e, url: unknown) => {
    const u = checkProcessorUrl(String(url ?? ""));
    if ("error" in u) return { error: u.error };
    const probe = new BuildJob(electronApi(u.url, [], null), () => undefined);
    const info = await probe.check();
    return info ? { info } : { error: probe.status.message, none: probe.status.state === "no-processor" };
  });
  ipc.handle("models:proc-start", (_e, url, name, options, indexes, control) => { w(); return startJob(url, name, options, indexes, control, null); });
  ipc.handle("models:proc-follow", (_e, url, uuid) => { w(); return startJob(url, "", [], [], null, uuid); });
  ipc.handle("models:proc-cancel", async () => { await job?.cancel(); });
  ipc.handle("models:job-status", () => job?.status ?? null);
  ipc.handle("models:read-result", (_e, rel: unknown) => readResult(rel));
  ipc.handle("models:open-file", (_e, kind: unknown) => { w(); return openFile(kind); });
  ipc.handle("models:save-file", (_e, name, kind, data) => { w(); return saveFile(name, kind, data); });
  ipc.handle("models:export-analysis", (_e, rev, files, sidecar) => { w(); return exportAnalysis(rev, files, sidecar); });
}
