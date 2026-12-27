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
  openPhotos: () => ipcRenderer.invoke("planner:open-photos"),
  readPhoto: (n: number) => ipcRenderer.invoke("planner:read-photo", n),
  checkForUpdate: () => ipcRenderer.invoke("planner:update-check"),
  downloadUpdate: (version: string) => ipcRenderer.invoke("planner:update-download", version),
  installUpdate: (version: string) => ipcRenderer.invoke("planner:update-install", version),
  sendToPhone: (name: string, data: Uint8Array) => ipcRenderer.invoke("planner:send-start", name, data),
  stopSending: () => ipcRenderer.invoke("planner:send-stop"),
  onUpdateProgress: (cb: (fraction: number) => void) => { ipcRenderer.on("planner:update-progress", (_e, f: number) => cb(f)); },
  lidarItems: (bbox: BBox) => ipcRenderer.invoke("planner:lidar-items", bbox),
  lidarTile: (itemId: string, z: number, x: number, y: number) => ipcRenderer.invoke("planner:lidar-tile", itemId, z, x, y),
};

contextBridge.exposeInMainWorld("planner", bridge);
