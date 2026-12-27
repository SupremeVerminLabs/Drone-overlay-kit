// Models, build job (W04): the processor adapter. The planner doesn't build models itself; it hands the photos to an
// OpenDroneMap processing node (NodeODM) that the pilot runs on this PC or another computer on the home network, and
// brings the results back into the project folder. This file is the pure part: which addresses are allowed (local
// only), what a node's /info answer means, and the job's state machine. The Windows side (electron/models.ts) supplies
// the HTTP calls and the file work, and tests supply a fake node.
//
// NodeODM API v2 (docs/index.adoc in OpenDroneMap/NodeODM): GET /info; POST /task/new/init (name, options as a JSON
// string); POST /task/new/upload/{uuid} (multipart "images"); POST /task/new/commit/{uuid}; GET /task/{uuid}/info
// (status.code 10 queued, 20 running, 30 failed, 40 completed, 50 canceled; progress 0..100); POST /task/cancel (uuid);
// GET /task/{uuid}/download/all.zip.

export const DEFAULT_PROCESSOR_URL = "http://localhost:3000";

/** Plain steps to get a processor running (nothing is installed by the planner). */
export const NO_PROCESSOR_STEPS = [
  "The planner builds models with OpenDroneMap's free processing node (NodeODM). It isn't part of the planner and isn't installed for you.",
  "1. Install Docker Desktop for Windows from docker.com and start it.",
  "2. In a Command Prompt, run:  docker run -p 3000:3000 opendronemap/nodeodm",
  "3. Leave that window open, then press Check again here.",
  "A computer with 16 GB of memory or more is best; a few hundred photos can take hours.",
];

/** True for loopback, private (10/8, 172.16/12, 192.168/16), link-local and .local names: the processor must be local. */
export function isLocalHost(host: string): boolean {
  const h = host.replace(/^\[|\]$/g, "").toLowerCase();
  if (h === "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h === "::1") return true;
  if (/^f[cd][0-9a-f]{2}:/.test(h) || /^fe80:/.test(h)) return true;
  const m = /^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/.exec(h);
  if (!m) return false;
  const [a, b] = [Number(m[1]), Number(m[2])];
  if (m.slice(1).some((v) => Number(v) > 255)) return false;
  return a === 127 || a === 10 || (a === 172 && b >= 16 && b <= 31) || (a === 192 && b === 168) || (a === 169 && b === 254);
}

/** Checks and normalises the processor address the pilot typed. Returns the base URL (no trailing slash) or an error. */
export function checkProcessorUrl(text: string): { url: string } | { error: string } {
  let u: URL;
  try { u = new URL(text.trim() || DEFAULT_PROCESSOR_URL); } catch { return { error: "That isn't a web address. Use something like http://localhost:3000." }; }
  if (u.protocol !== "http:" && u.protocol !== "https:") return { error: "The processor address must start with http:// or https://." };
  if (u.username || u.password) return { error: "Leave names and passwords out of the processor address." };
  if (!isLocalHost(u.hostname)) return { error: "The processor must be on this PC or your home network (localhost or a private address like 192.168.x.x). Photos are never sent to the internet." };
  const path = u.pathname.replace(/\/+$/, "");
  return { url: `${u.protocol}//${u.host}${path}` };
}

export interface ProcessorInfo {
  engine: string;
  engineVersion: string;
  apiVersion: string;
  maxImages: number | null;
  queue: number;
  memoryBytes: number | null;
  cores: number | null;
}

/** Reads a /info answer, or null when it doesn't look like a NodeODM node. */
export function readInfo(j: unknown): ProcessorInfo | null {
  const o = j as Record<string, unknown> | null;
  if (!o || typeof o !== "object" || typeof o.version !== "string" || typeof o.engine !== "string") return null;
  const n = (v: unknown) => (typeof v === "number" && Number.isFinite(v) ? v : null);
  return {
    engine: o.engine, engineVersion: String(o.engineVersion ?? "?"), apiVersion: o.version,
    maxImages: n(o.maxImages) && n(o.maxImages)! > 0 ? n(o.maxImages) : null, queue: n(o.taskQueueCount) ?? 0,
    memoryBytes: n(o.totalMemory) ?? n(o.availableMemory), cores: n(o.cpuCores),
  };
}

/** What the pilot needs to know before starting: blockers stop the build, notes don't. */
export function capabilityCheck(info: ProcessorInfo, images: number, freeBytes: number | null, photoBytes: number): { blockers: string[]; notes: string[] } {
  const blockers: string[] = [], notes: string[] = [];
  if (info.engine !== "odm") notes.push(`This node runs "${info.engine}", not OpenDroneMap; results may differ from what the planner expects.`);
  if (!/^2\./.test(info.apiVersion)) notes.push(`The node's API version is ${info.apiVersion}; the planner was written for version 2.`);
  if (info.maxImages != null && images > info.maxImages) blockers.push(`This node takes at most ${info.maxImages} photos per job (${images} are included).`);
  const gb = info.memoryBytes != null ? info.memoryBytes / 2 ** 30 : null;
  if (gb != null && gb < 8) notes.push(`The node has ${gb.toFixed(1)} GB of memory. Large jobs may fail; try fewer photos or lower quality.`);
  if (info.queue > 0) notes.push(`${info.queue} job${info.queue === 1 ? " is" : "s are"} already waiting on this node.`);
  // Results (point cloud, mesh, rasters) plus the downloaded zip: about three times the photos, at least 2 GB.
  const need = Math.max(2 * 2 ** 30, photoBytes * 3);
  if (freeBytes != null && freeBytes < need) blockers.push(`The project folder's drive has ${(freeBytes / 2 ** 30).toFixed(1)} GB free; about ${(need / 2 ** 30).toFixed(1)} GB is needed for the results.`);
  return { blockers, notes };
}

// ------------------------------------------------------------------------------------------------- job state machine

export type JobState = "idle" | "checking" | "no-processor" | "uploading" | "queued" | "running" | "downloading" | "installing" | "done" | "failed" | "canceled";

export interface JobStatus {
  state: JobState;
  /** 0..100 within the current state. */
  progress: number;
  message: string;
  uuid: string | null;
  /** Set when done: the new revision's number. */
  revision: number | null;
}

/** The calls the job needs. The Windows side implements them with HTTP and files; tests use a fake node. */
export interface ProcessorApi {
  info(): Promise<unknown>;
  init(name: string, options: Array<{ name: string; value: string | boolean }>): Promise<string>;
  /** Sends the photos (and the control file, if any). progress: 0..1. */
  upload(uuid: string, progress: (f: number) => void): Promise<void>;
  commit(uuid: string): Promise<void>;
  taskInfo(uuid: string): Promise<unknown>;
  cancel(uuid: string): Promise<void>;
  /** Downloads all.zip into a work folder. progress: 0..1. */
  download(uuid: string, progress: (f: number) => void): Promise<void>;
  /** Unpacks and validates the download as a new revision; the active revision switches only when it validates. */
  install(uuid: string): Promise<{ ok: true; revision: number } | { ok: false; error: string }>;
  sleep(ms: number): Promise<void>;
}

export const STATUS_QUEUED = 10, STATUS_RUNNING = 20, STATUS_FAILED = 30, STATUS_COMPLETED = 40, STATUS_CANCELED = 50;

/** True when an error means nothing answered at the address (vs. a node that answered badly). */
export const isUnreachable = (e: unknown) => /ECONNREFUSED|ENOTFOUND|EHOSTUNREACH|ETIMEDOUT|fetch failed|timed out|aborted/i.test(String((e as Error)?.message ?? e));

/** Runs one build on a processor: check, send, wait, download, install. Cancel stops it at the next step. */
export class BuildJob {
  status: JobStatus = { state: "idle", progress: 0, message: "", uuid: null, revision: null };
  private canceled = false;

  constructor(private api: ProcessorApi, private onStatus: (s: JobStatus) => void, private pollMs = 5000) {}

  private set(p: Partial<JobStatus>): void {
    this.status = { ...this.status, ...p };
    this.onStatus({ ...this.status });
  }

  /** Asks the node about itself. Sets no-processor when nothing answers. */
  async check(): Promise<ProcessorInfo | null> {
    this.set({ state: "checking", progress: 0, message: "Looking for the processor…" });
    try {
      const info = readInfo(await this.api.info());
      if (!info) { this.set({ state: "no-processor", message: "Something answered at that address, but it isn't an OpenDroneMap processing node." }); return null; }
      this.set({ state: "idle", message: `Found ${info.engine} ${info.engineVersion}.` });
      return info;
    } catch (e) {
      this.set({ state: "no-processor", message: isUnreachable(e) ? "No processor found at that address." : `The processor didn't answer properly (${(e as Error).message}).` });
      return null;
    }
  }

  /** Requests a stop. A job already on the node is canceled there too. */
  async cancel(): Promise<void> {
    this.canceled = true;
    const id = this.status.uuid;
    if (id && ["uploading", "queued", "running"].includes(this.status.state)) {
      try { await this.api.cancel(id); } catch { /* the node may already be gone */ }
    }
  }

  private stopIfCanceled(): boolean {
    if (!this.canceled) return false;
    this.set({ state: "canceled", message: "Build canceled. Your photos and the last good model are unchanged." });
    return true;
  }

  /** Starts a new job. */
  async start(name: string, options: Array<{ name: string; value: string | boolean }>): Promise<JobStatus> {
    this.canceled = false;
    try {
      this.set({ state: "uploading", progress: 0, message: "Sending photos to the processor…", uuid: null, revision: null });
      const uuid = await this.api.init(name, options);
      this.set({ uuid });
      if (this.stopIfCanceled()) { await this.api.cancel(uuid).catch(() => undefined); return this.status; }
      await this.api.upload(uuid, (f) => this.set({ progress: Math.round(f * 100) }));
      if (this.stopIfCanceled()) { await this.api.cancel(uuid).catch(() => undefined); return this.status; }
      await this.api.commit(uuid);
      return await this.follow(uuid);
    } catch (e) {
      if (this.stopIfCanceled()) return this.status;
      this.set({ state: "failed", message: `The build stopped: ${(e as Error).message}. Your photos and the last good model are unchanged.` });
      return this.status;
    }
  }

  /** Follows a job already on the node (also after the planner restarts), then downloads and installs it. */
  async follow(uuid: string): Promise<JobStatus> {
    this.canceled = false;
    this.set({ uuid, state: "queued", progress: 0, message: "Waiting for the processor…" });
    try {
      for (;;) {
        if (this.stopIfCanceled()) return this.status;
        const t = (await this.api.taskInfo(uuid)) as { status?: { code?: number; errorMessage?: string }; progress?: number; imagesCount?: number };
        const code = t?.status?.code;
        if (code === STATUS_QUEUED) this.set({ state: "queued", progress: 0, message: "Waiting in the processor's queue…" });
        else if (code === STATUS_RUNNING) this.set({ state: "running", progress: Math.max(0, Math.min(100, Math.round(t.progress ?? 0))), message: `Building from ${t.imagesCount ?? "the"} photos…` });
        else if (code === STATUS_COMPLETED) break;
        else if (code === STATUS_FAILED) {
          this.set({ state: "failed", message: `The processor couldn't build a model${t.status?.errorMessage ? ` (${t.status.errorMessage})` : ""}. Often the photos don't overlap enough or show too little texture. Review the photos and try again; nothing was replaced.` });
          return this.status;
        } else if (code === STATUS_CANCELED) {
          this.set({ state: "canceled", message: "The job was canceled on the processor. Nothing was replaced." });
          return this.status;
        } else throw new Error("the processor's job status wasn't understood");
        await this.api.sleep(this.pollMs);
      }
      if (this.stopIfCanceled()) return this.status;
      this.set({ state: "downloading", progress: 0, message: "Bringing the results into the project folder…" });
      await this.api.download(uuid, (f) => this.set({ progress: Math.round(f * 100) }));
      if (this.stopIfCanceled()) return this.status;
      this.set({ state: "installing", progress: 0, message: "Checking the results…" });
      const r = await this.api.install(uuid);
      if (!r.ok) {
        this.set({ state: "failed", message: `The results didn't pass the check (${r.error}). The last good model is still the one in use.` });
        return this.status;
      }
      this.set({ state: "done", progress: 100, revision: r.revision, message: `Model ready (version ${r.revision}).` });
      return this.status;
    } catch (e) {
      if (this.stopIfCanceled()) return this.status;
      this.set({ state: "failed", message: `${isUnreachable(e) ? "The processor stopped answering" : "The build stopped"}: ${(e as Error).message}. The last good model is unchanged; you can follow the job again once the processor is back.` });
      return this.status;
    }
  }
}
