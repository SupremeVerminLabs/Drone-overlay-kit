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
};

contextBridge.exposeInMainWorld("planner", bridge);
