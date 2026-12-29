// The only things the page can ask the Windows side to do. Kept small on purpose (contextIsolation, sandbox).
import type { BBox } from "../src/core/geo";
import type { Obstacle } from "../src/core/obstacleTypes";
import type { UpdateInfo } from "../src/core/update";
import type { LidarItemsResult, LidarTileResult } from "../src/core/lidar";
import type { JobStatus, ProcessorInfo } from "../src/core/models/processor";
import type { AreaOption, DownloadKind } from "../src/core/areaDownloads";

export interface UpdateCheckResult { current: string; newest: UpdateInfo | null; available: boolean; error?: string }

/** Send to phone (docs/MISSION_TRANSFER.md): what the Windows side answers when sharing starts. */
export interface SendStartResult {
  /** One QR URL per private address of the PC (empty when there is none). */
  urls: string[];
  sha256: string;
  size: number;
  /** Epoch ms when sharing stops by itself (10 minutes). */
  expiresAt: number;
  /** Plain reason when nothing could be shared. */
  error?: string;
}

export type FileKind = "mission" | "kml" | "kmz";
/** Every kind the Windows dialogs know, including the interchange formats (Litchi CSV). */
export type AnyFileKind = FileKind | "csv" | "zip";

export interface OpenedFile { name: string; data: Uint8Array }

/** FAA Digital Obstacle File points in a map area. ageDays: how old the saved national file is (null = none yet). */
export interface FaaObstaclesResult {
  obstacles: Obstacle[];
  ageDays: number | null;
  /** Plain-English reason nothing could be loaded (offline, area too big...). */
  error?: string;
  /** Set when a fresh download failed and an older saved copy was used instead. */
  note?: string;
}

/** Models (Woodlands phase 1): project folder, photos by number, the local processor job and exports. */
export interface ModelsBridge {
  /** Picks a folder for a new project (must be empty) or an existing one (has project.json). null when cancelled. */
  project(mode: "new" | "open"): Promise<{ folder: string; text: string | null } | { error: string } | null>;
  /** Writes project.json (the Windows side keeps its own revisions, active revision and job fields). */
  saveProject(text: string): Promise<{ error?: string }>;
  /** project.json as it is on disk now (after a build installs a revision). */
  reloadProject(): Promise<string | null>;
  /** Picks photos (JPEG, up to 2000). They're read by number afterwards. */
  pickPhotos(): Promise<{ names: string[]; bytes: number[]; dropped: number } | null>;
  readPhoto(n: number): Promise<Uint8Array | null>;
  photoCount(): Promise<number>;
  copyPhotos(): Promise<{ copied: number; error?: string }>;
  freeSpace(): Promise<number | null>;
  processorInfo(url: string): Promise<{ info: ProcessorInfo } | { error: string; none?: boolean }>;
  startBuild(url: string, name: string, options: Array<{ name: string; value: string | boolean }>, indexes: number[], control: string | null): Promise<{ error?: string }>;
  followBuild(url: string, uuid: string): Promise<{ error?: string }>;
  cancelBuild(): Promise<void>;
  jobStatus(): Promise<JobStatus | null>;
  onJobStatus(cb: (s: JobStatus) => void): void;
  /** A file from the project's results folder ("rev-N/path"). */
  readResult(rel: string): Promise<OpenedFile | { error: string }>;
  openFile(kind: "cloud" | "ground" | "control" | "points" | "pano" | "report"): Promise<OpenedFile | { error: string } | null>;
  /** Saves and reads back; sha256 is of what's on disk. */
  saveFile(defaultName: string, kind: "png" | "jpg" | "glb" | "dsreview" | "dsmap" | "kml" | "txt" | "html" | "dxf", data: Uint8Array): Promise<{ name: string; sha256: string; bytes: number } | null>;
  exportAnalysis(revision: number, files: string[], sidecar: string): Promise<{ folder: string; copied: number; bytes: number } | { error: string } | null>;
}

/** Area downloads (docs/AREA_DOWNLOADS.md): terrain and lidar files for an area, saved on the PC. Never rejects. */
export interface SavedAreaFile extends AreaOption { file: string; savedBytes: number; savedAt: string }
export interface DownloadsBridge {
  /** What can be downloaded for the area, and what's already saved there (works with no internet). */
  list(kinds: DownloadKind[], area: BBox): Promise<{ options: Array<AreaOption & { saved: boolean }>; saved: SavedAreaFile[]; errors: string[]; freeBytes: number | null }>;
  /** Downloads an option from the last list (by id) into the planner's folder. */
  get(id: string): Promise<{ saved?: SavedAreaFile; error?: string }>;
  stop(id: string): Promise<void>;
  /** A saved file's bytes. */
  read(id: string): Promise<OpenedFile | { error: string }>;
  remove(id: string): Promise<{ error?: string }>;
  onProgress(cb: (p: { id: string; done: number; total: number | null }) => void): void;
}

/** Photo hints (docs/PHOTO_HINTS.md): one model, run on this PC. Never rejects. */
export type HintAnswer = { logits: Float32Array; boxes: Float32Array } | { error: string };
export interface HintsBridge {
  /** Whether the model is on this PC. */
  ready(): Promise<boolean>;
  /** Downloads the model (one pinned file, checked by SHA-256). Only on the user's click. */
  get(): Promise<{ error?: string }>;
  /** Runs the model on one square of a photo (SIDE x SIDE RGBA), one at a time. */
  look(rgba: Uint8Array): Promise<HintAnswer>;
  /** Stops a download or a look, and ends the model's process. */
  stop(): Promise<void>;
  onProgress(cb: (fraction: number) => void): void;
}

export interface PlannerBridge {
  hints?: HintsBridge;
  models?: ModelsBridge;
  downloads?: DownloadsBridge;
  version: string;
  /** Shows Windows' open dialog. Kinds pick the file filters. null when cancelled. */
  openFile(kinds: AnyFileKind[]): Promise<OpenedFile | null>;
  /** Shows Windows' save dialog and writes the bytes. Returns the chosen file name, or null when cancelled. */
  saveFile(defaultName: string, kind: AnyFileKind, data: Uint8Array): Promise<string | null>;
  /** A .dsmission file the user double-clicked in Explorer (on start, or while the app is open). */
  onOpenFile(cb: (file: OpenedFile) => void): void;
  /** Opens an https link in the user's browser (allow-listed hosts only). */
  openExternal(url: string): Promise<void>;
  /** FAA obstacles (towers, stacks, turbines...) in an area up to 2 degrees across. Downloads the national file on first
   *  use and when it's over 7 days old; never rejects (problems come back in error). */
  faaObstacles(bbox: BBox): Promise<FaaObstaclesResult>;
  /** OpenStreetMap obstacles (raw Overpass JSON) for an area, fetched on the Windows side. */
  osmObstacles(bbox: BBox): Promise<{ json?: unknown; error?: string; server?: string }>;
  /** Every building outline in a small area (the 3D view). */
  osmBuildings?(bbox: BBox): Promise<{ json?: unknown; error?: string; server?: string }>;
  /** Reads the planner releases on GitHub. Never rejects. */
  checkForUpdate(): Promise<UpdateCheckResult>;
  /** Downloads the newer installer from the last check and checks its SHA-256. Only on the user's click. */
  downloadUpdate(version: string): Promise<{ ok: boolean; version?: string; error?: string }>;
  /** Starts the downloaded, checked installer and closes the planner. Only on the user's click. */
  installUpdate(version: string): Promise<{ ok: boolean; error?: string }>;
  /** Shows a dialog to pick photos (JPEG, up to 400; title defaults to camera check). null when cancelled. */
  openPhotos?(title?: string): Promise<{ names: string[]; dropped: number } | null>;
  /** Bytes of photo n from the last openPhotos dialog, or null (too big, or no such photo). */
  readPhoto?(n: number): Promise<Uint8Array | null>;
  /** A file the app ships for blurring faces and plates (the two detectors and the runtime's wasm), or null. */
  redactAsset?(name: "centerface.onnx" | "plates.onnx" | "ort-wasm-simd-threaded.wasm"): Promise<Uint8Array | null>;
  /** Picks a folder to write blurred copies into. null when cancelled. */
  pickOutputFolder?(): Promise<{ folder: string } | null>;
  /** Writes one file into the folder picked last, never over an existing file (adds " (2)" and so on). */
  writeToOutputFolder?(name: string, data: Uint8Array): Promise<{ name: string } | { error: string }>;
  /** Shares these .dsmission bytes on the PC's private network addresses for 10 minutes (one path, random token).
   *  Replaces any send already running. Never rejects; problems come back in error. */
  sendToPhone(name: string, data: Uint8Array): Promise<SendStartResult>;
  /** Stops sharing (no-op when nothing is shared). */
  stopSending(): Promise<void>;
  /** Download progress, 0..1 (-1 when the size isn't known). */
  onUpdateProgress(cb: (fraction: number) => void): void;
  /** USGS 3DEP lidar collections over an area (Planetary Computer), fetched on the Windows side. Never rejects. */
  lidarItems?(bbox: BBox): Promise<LidarItemsResult>;
  /** One web-map tile of lidar heights above ground (metres, NaN = no data) for one collection. Never rejects. */
  lidarTile?(itemId: string, z: number, x: number, y: number): Promise<LidarTileResult>;
}

declare global {
  interface Window { planner?: PlannerBridge }
}
