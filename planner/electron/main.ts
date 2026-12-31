// Windows side of DroneSurvey Planner. Opens one window, shows the planner page and handles file dialogs.
// The planner never talks to a drone: no USB, serial, Bluetooth or DJI code lives here.
import { app, BrowserWindow, dialog, ipcMain, Menu, shell } from "electron";
import { promises as fs } from "node:fs";
import path from "node:path";
import { runSmoke } from "./smoke";
import { faaObstacles } from "./dof";
import { osmBuildings, osmObstacles } from "./overpass";
import { lidarItems, lidarTile } from "./lidar";
import { checkForUpdate, downloadUpdate, installUpdate } from "./updater";
import { startSend, stopSend } from "./transfer";
import { registerModels } from "./models";
import { registerAreaDownloads } from "./areaDownloads";
import { registerPhotoHints } from "./photoHints";

const FILTERS = {
  mission: { name: "DroneSurvey mission", extensions: ["dsmission"] },
  kml: { name: "KML", extensions: ["kml"] },
  kmz: { name: "KMZ", extensions: ["kmz"] },
  csv: { name: "Litchi CSV", extensions: ["csv"] },
  zip: { name: "Zip archive", extensions: ["zip"] },
} as const;
type Kind = keyof typeof FILTERS;
const MAX_OPEN_BYTES = 60 * 1024 * 1024;
const EXTERNAL_HOSTS = new Set(["apps.nationalmap.gov", "docs.opendronemap.org", "www.docker.com", "b4ufly.faa.gov", "www.faa.gov", "faa.gov", "github.com", "faadronezone-access.faa.gov"]);

let win: BrowserWindow | null = null;
let pendingOpen: string | null = findMissionArg(process.argv);
let rendererReady = false;

function findMissionArg(argv: string[]): string | null {
  return argv.slice(1).find((a) => a.toLowerCase().endsWith(".dsmission")) ?? null;
}

async function readForRenderer(file: string) {
  const st = await fs.stat(file);
  if (st.size > MAX_OPEN_BYTES) throw new Error("That file is over 60 MB, which is too big for a mission or KML.");
  return { name: path.basename(file), data: new Uint8Array(await fs.readFile(file)) };
}

async function deliverOpen(file: string) {
  if (!win || !rendererReady) { pendingOpen = file; return; }
  try { win.webContents.send("planner:opened", await readForRenderer(file)); }
  catch (e) { dialog.showErrorBox("Couldn't open the file", String((e as Error).message ?? e)); }
}

function createWindow() {
  win = new BrowserWindow({
    width: 1400,
    height: 900,
    minWidth: 1000,
    minHeight: 640,
    title: "DroneSurvey Planner",
    backgroundColor: "#11151a",
    webPreferences: {
      preload: path.join(__dirname, "preload.cjs"),
      contextIsolation: true,
      sandbox: true,
      nodeIntegration: false,
      additionalArguments: [`--planner-version=${app.getVersion()}`],
    },
  });
  // Links and new windows never open inside the app.
  win.webContents.setWindowOpenHandler(() => ({ action: "deny" }));
  win.webContents.on("will-navigate", (e) => e.preventDefault());
  // USGS NAIP pictures are drawn on request and come back marked "don't keep", so every visit drew them again. They're
  // public domain and change once every few years: keep them in the browser's disk cache for 30 days.
  win.webContents.session.webRequest.onHeadersReceived(
    { urls: ["https://imagery.nationalmap.gov/arcgis/rest/services/*/ImageServer/exportImage*"] },
    (d, cb) => {
      if (d.statusCode !== 200) return cb({});
      const h = Object.fromEntries(Object.entries(d.responseHeaders ?? {}).filter(([k]) => !/^(cache-control|pragma|expires)$/i.test(k)));
      cb({ responseHeaders: { ...h, "Cache-Control": ["public, max-age=2592000"] } });
    },
  );
  void win.loadFile(path.join(__dirname, "..", "dist", "index.html"));
  if (process.env.PLANNER_SMOKE) win.webContents.once("did-finish-load", () => void runSmoke(win!, process.env.PLANNER_SMOKE!));
  win.on("closed", () => { win = null; rendererReady = false; stopSend(); });
}

ipcMain.handle("planner:open", async (_e, kinds: Kind[]) => {
  const list = (Array.isArray(kinds) ? kinds : []).filter((k): k is Kind => typeof k === "string" && Object.hasOwn(FILTERS, k));
  const filters = list.length > 1
    ? [{ name: "Supported files", extensions: list.flatMap((k) => [...FILTERS[k].extensions]) }, ...list.map((k) => ({ name: FILTERS[k].name, extensions: [...FILTERS[k].extensions] }))]
    : list.map((k) => ({ name: FILTERS[k].name, extensions: [...FILTERS[k].extensions] }));
  const r = await dialog.showOpenDialog(win!, { properties: ["openFile"], filters });
  if (r.canceled || r.filePaths.length === 0) return null;
  return readForRenderer(r.filePaths[0]);
});

// Camera check photos: the dialog picks many JPEGs; the page then reads them one at a time by number (never by path),
// so a hundred 10 MB photos aren't held in memory at once. Only files picked in the last dialog can be read.
const MAX_PHOTOS = 400;
const MAX_PHOTO_BYTES = 40 * 1024 * 1024;
let pickedPhotos: string[] = [];
ipcMain.handle("planner:open-photos", async (_e, title: unknown) => {
  if (process.env.PLANNER_SMOKE) { const d = path.join(process.env.PLANNER_SMOKE, "models-photos"); pickedPhotos = (await fs.readdir(d)).sort().map((n) => path.join(d, n)); return { names: pickedPhotos.map((f) => path.basename(f)), dropped: 0 }; }
  const r = await dialog.showOpenDialog(win!, { title: typeof title === "string" && title ? title.slice(0, 60) : "Camera check photos", properties: ["openFile", "multiSelections"], filters: [{ name: "Photos", extensions: ["jpg", "jpeg", "JPG", "JPEG"] }] });
  if (r.canceled || r.filePaths.length === 0) return null;
  pickedPhotos = r.filePaths.slice(0, MAX_PHOTOS);
  return { names: pickedPhotos.map((f) => path.basename(f)), dropped: Math.max(0, r.filePaths.length - MAX_PHOTOS) };
});
ipcMain.handle("planner:read-photo", async (_e, n: unknown) => {
  if (typeof n !== "number" || !Number.isInteger(n) || n < 0 || n >= pickedPhotos.length) return null;
  // a card pulled out or a file gone counts as a skipped photo, not a stuck pane
  const st = await fs.stat(pickedPhotos[n]).catch(() => null);
  if (!st || st.size > MAX_PHOTO_BYTES) return null;
  return fs.readFile(pickedPhotos[n]).then((b) => new Uint8Array(b), () => null);
});

// Blur faces and number plates: the detectors ship in dist/redact, the runtime in dist/assets; blurred copies go into a folder the pilot picks,
// next to nothing they didn't choose, and never over an existing file (the originals stay as they are).
const REDACT_ASSETS = new Set(["centerface.onnx", "plates.onnx", "ort-wasm-simd-threaded.wasm"]);
ipcMain.handle("planner:redact-asset", async (_e, name: unknown) => {
  if (typeof name !== "string" || !REDACT_ASSETS.has(name)) return null;
  try {
    const dist = path.join(__dirname, "..", "dist");
    // The runtime's wasm is the one the build put in assets/ (with a hash in its name); the models ship in redact/.
    const file = name.endsWith(".wasm")
      ? (await fs.readdir(path.join(dist, "assets"))).find((f) => /^ort-wasm-simd-threaded-[\w-]+\.wasm$/.test(f))
      : name;
    if (!file) return null;
    return new Uint8Array(await fs.readFile(path.join(dist, name.endsWith(".wasm") ? "assets" : "redact", file)));
  } catch { return null; }
});
let outputFolder: string | null = null;
ipcMain.handle("planner:pick-output-folder", async () => {
  const r = await dialog.showOpenDialog(win!, { title: "Folder for the blurred copies", properties: ["openDirectory", "createDirectory"] });
  if (r.canceled || !r.filePaths[0]) return null;
  outputFolder = r.filePaths[0];
  return { folder: outputFolder };
});
ipcMain.handle("planner:write-output", async (_e, name: unknown, data: unknown) => {
  if (!outputFolder) return { error: "Pick a folder first." };
  if (typeof name !== "string" || !(data instanceof Uint8Array)) return { error: "Nothing to write." };
  const safe = path.basename(name).replace(/[\\/:*?"<>|]+/g, "-").slice(0, 120) || "photo.jpg";
  const ext = path.extname(safe), stem = safe.slice(0, safe.length - ext.length);
  for (let n = 1; n < 1000; n++) {
    const file = path.join(outputFolder, n === 1 ? safe : `${stem} (${n})${ext}`);
    try {
      await fs.writeFile(file, Buffer.from(data), { flag: "wx" }); // wx: fails if the file is already there
      return { name: path.basename(file) };
    } catch (err) {
      if ((err as NodeJS.ErrnoException).code !== "EEXIST") return { error: (err as Error).message };
    }
  }
  return { error: "Too many files with that name in the folder." };
});

ipcMain.handle("planner:save", async (_e, defaultName: string, kind: Kind, data: Uint8Array) => {
  if (typeof kind !== "string" || !Object.hasOwn(FILTERS, kind)) throw new Error("Unknown file type");
  if (!(data instanceof Uint8Array)) throw new Error("Nothing to save");
  if (typeof defaultName !== "string") defaultName = "mission";
  const ext = FILTERS[kind].extensions[0];
  const safe = String(defaultName || "mission").replace(/[\\/:*?"<>|]+/g, "-").slice(0, 120);
  const r = await dialog.showSaveDialog(win!, { defaultPath: safe.endsWith(`.${ext}`) ? safe : `${safe}.${ext}`, filters: [{ name: FILTERS[kind].name, extensions: [ext] }] });
  if (r.canceled || !r.filePath) return null;
  await fs.writeFile(r.filePath, Buffer.from(data));
  return path.basename(r.filePath);
});

ipcMain.handle("planner:external", async (_e, url: string) => {
  try {
    const u = new URL(url);
    if (u.protocol === "https:" && EXTERNAL_HOSTS.has(u.hostname)) await shell.openExternal(u.toString());
  } catch { /* ignore bad links */ }
});

// FAA obstacles: fetched here because aeronav.faa.gov sends no CORS headers. The bbox is checked in dof.ts.
ipcMain.handle("planner:dof", (_e, bbox: unknown) => faaObstacles(bbox));
ipcMain.handle("planner:osm", (_e, bbox: unknown) => osmObstacles(bbox));
ipcMain.handle("planner:osm-buildings", (_e, bbox: unknown) => osmBuildings(bbox));
// USGS lidar (Planetary Computer): arguments are checked and every address is allow-listed in src/core/lidar.ts.
// Smoke runs never ask the lidar server (CI must not probe it); they get the "couldn't be reached" answer instead.
const SMOKE_NO_LIDAR = "the smoke test doesn't ask the lidar server";
ipcMain.handle("planner:lidar-items", (_e, bbox: unknown) => (process.env.PLANNER_SMOKE ? { items: [], error: `USGS lidar couldn't be listed: ${SMOKE_NO_LIDAR}.` } : lidarItems(bbox)));
ipcMain.handle("planner:lidar-tile", (_e, itemId: unknown, z: unknown, x: unknown, y: unknown) => (process.env.PLANNER_SMOKE ? { error: `A lidar tile couldn't be loaded: ${SMOKE_NO_LIDAR}.` } : lidarTile(itemId, z, x, y)));

// Updates: check, download (only on the user's click) and install (only on a second click). See updater.ts.
ipcMain.handle("planner:update-check", () => checkForUpdate());
ipcMain.handle("planner:update-download", (e, version: unknown) => downloadUpdate(version, e.sender));
ipcMain.handle("planner:update-install", (_e, version: unknown) => installUpdate(version));

// Send to phone: share the open mission on the local network for 10 minutes (transfer.ts, docs/MISSION_TRANSFER.md).
ipcMain.handle("planner:send-start", (_e, name: unknown, data: unknown) => startSend(name, data));
ipcMain.handle("planner:send-stop", () => { stopSend(); });

// Models (Woodlands phase 1): project folder, photos, the local processor job and exports. See models.ts.
registerModels(ipcMain, () => win);
// Area downloads: terrain and lidar files for an area, saved under userData (areaDownloads.ts, docs/AREA_DOWNLOADS.md).
registerAreaDownloads(ipcMain);
// Photo hints: the model file and its process (photoHints.ts, docs/PHOTO_HINTS.md).
registerPhotoHints(ipcMain);

ipcMain.on("planner:ready", () => {
  rendererReady = true;
  if (pendingOpen) { const f = pendingOpen; pendingOpen = null; void deliverOpen(f); }
});

if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on("second-instance", (_e, argv) => {
    if (win) { if (win.isMinimized()) win.restore(); win.focus(); }
    const f = findMissionArg(argv);
    if (f) void deliverOpen(f);
  });
  app.whenReady().then(() => {
    Menu.setApplicationMenu(null);
    createWindow();
  });
  app.on("window-all-closed", () => app.quit());
  app.on("will-quit", () => stopSend());
}
