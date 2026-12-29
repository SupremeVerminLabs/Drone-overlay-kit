import { contextBridge, ipcRenderer } from "electron";
import type { AnyFileKind, OpenedFile, PlannerBridge } from "./bridge";
import type { BBox } from "../src/core/geo";

const bridge: PlannerBridge = {
  version: (process.argv.find((a) => a.startsWith("--planner-version=")) ?? "").split("=")[1] ?? "0.0.0",
  openFile: (kinds: AnyFileKind[]) => ipcRenderer.invoke("planner:open", kinds),
  saveFile: (defaultName: string, kind: AnyFileKind, data: Uint8Array) => ipcRenderer.invoke("planner:save", defaultName, kind, data),
  onOpenFile: (cb: (file: OpenedFile) => void) => {
    ipcRenderer.on("planner:opened", (_e, file: OpenedFile) => cb(file));
    ipcRenderer.send("planner:ready");
  },
  openExternal: (url: string) => ipcRenderer.invoke("planner:external", url),
  faaObstacles: (bbox: BBox) => ipcRenderer.invoke("planner:dof", bbox),
  osmObstacles: (bbox: BBox) => ipcRenderer.invoke("planner:osm", bbox),
  osmBuildings: (bbox: BBox) => ipcRenderer.invoke("planner:osm-buildings", bbox),
  openPhotos: (title?: string) => ipcRenderer.invoke("planner:open-photos", title),
  readPhoto: (n: number) => ipcRenderer.invoke("planner:read-photo", n),
  redactAsset: (name) => ipcRenderer.invoke("planner:redact-asset", name),
  pickOutputFolder: () => ipcRenderer.invoke("planner:pick-output-folder"),
  writeToOutputFolder: (name, data) => ipcRenderer.invoke("planner:write-output", name, data),
  checkForUpdate: () => ipcRenderer.invoke("planner:update-check"),
  downloadUpdate: (version: string) => ipcRenderer.invoke("planner:update-download", version),
  installUpdate: (version: string) => ipcRenderer.invoke("planner:update-install", version),
  sendToPhone: (name: string, data: Uint8Array) => ipcRenderer.invoke("planner:send-start", name, data),
  stopSending: () => ipcRenderer.invoke("planner:send-stop"),
  onUpdateProgress: (cb: (fraction: number) => void) => { ipcRenderer.on("planner:update-progress", (_e, f: number) => cb(f)); },
  lidarItems: (bbox: BBox) => ipcRenderer.invoke("planner:lidar-items", bbox),
  lidarTile: (itemId: string, z: number, x: number, y: number) => ipcRenderer.invoke("planner:lidar-tile", itemId, z, x, y),
  hints: {
    ready: () => ipcRenderer.invoke("hints:ready"),
    get: () => ipcRenderer.invoke("hints:get"),
    look: (rgba) => ipcRenderer.invoke("hints:look", rgba),
    stop: () => ipcRenderer.invoke("hints:stop"),
    onProgress: (cb) => { ipcRenderer.on("hints:progress", (_e, f: number) => cb(f)); },
  },
  downloads: {
    list: (kinds, area) => ipcRenderer.invoke("downloads:list", kinds, area),
    get: (id) => ipcRenderer.invoke("downloads:get", id),
    stop: (id) => ipcRenderer.invoke("downloads:stop", id),
    read: (id) => ipcRenderer.invoke("downloads:read", id),
    remove: (id) => ipcRenderer.invoke("downloads:remove", id),
    onProgress: (cb) => { ipcRenderer.on("downloads:progress", (_e, p) => cb(p)); },
  },
  models: {
    project: (mode) => ipcRenderer.invoke("models:project", mode),
    saveProject: (text) => ipcRenderer.invoke("models:project-save", text),
    reloadProject: () => ipcRenderer.invoke("models:project-reload"),
    pickPhotos: () => ipcRenderer.invoke("models:pick-photos"),
    readPhoto: (n) => ipcRenderer.invoke("models:read-photo", n),
    photoCount: () => ipcRenderer.invoke("models:photo-count"),
    copyPhotos: () => ipcRenderer.invoke("models:copy-photos"),
    freeSpace: () => ipcRenderer.invoke("models:free-space"),
    processorInfo: (url) => ipcRenderer.invoke("models:proc-info", url),
    startBuild: (url, name, options, indexes, control) => ipcRenderer.invoke("models:proc-start", url, name, options, indexes, control),
    followBuild: (url, uuid) => ipcRenderer.invoke("models:proc-follow", url, uuid),
    cancelBuild: () => ipcRenderer.invoke("models:proc-cancel"),
    jobStatus: () => ipcRenderer.invoke("models:job-status"),
    onJobStatus: (cb) => { ipcRenderer.on("models:job-status", (_e, s) => cb(s)); },
    readResult: (rel) => ipcRenderer.invoke("models:read-result", rel),
    openFile: (kind) => ipcRenderer.invoke("models:open-file", kind),
    saveFile: (name, kind, data) => ipcRenderer.invoke("models:save-file", name, kind, data),
    exportAnalysis: (rev, files, sidecar) => ipcRenderer.invoke("models:export-analysis", rev, files, sidecar),
  },
};

contextBridge.exposeInMainWorld("planner", bridge);
