// FAA Digital Obstacle File (towers, stacks, wind turbines, tall buildings...). Downloaded here in the Windows side
// because aeronav.faa.gov sends no CORS headers, so the page can't fetch it. The national file is cached on disk for
// 7 days and, once read, kept in memory as compact arrays so later map-area queries are instant.
import { app, net } from "electron";
import { promises as fs } from "node:fs";
import path from "node:path";
import JSZip from "jszip";
import { dofColumns, parseDofCsv, splitCsvLine } from "../src/core/dofObstacles";
import type { BBox } from "../src/core/geo";
import type { Obstacle, ObstacleKind } from "../src/core/obstacleTypes";

export const DOF_URL = "https://aeronav.faa.gov/Obst_Data/DAILY_DOF_CSV.ZIP";
const MAX_AGE_DAYS = 7;
const MAX_ZIP_BYTES = 150 * 1024 * 1024;
const MAX_CSV_BYTES = 300 * 1024 * 1024;
const IDLE_TIMEOUT_MS = 30_000; // no bytes for this long = give up
const TOTAL_TIMEOUT_MS = 10 * 60_000;
const MAX_SPAN_DEG = 2;
const CHUNK_LINES = 20_000;
const DAY_MS = 86_400_000;

export interface DofResult { obstacles: Obstacle[]; ageDays: number | null; error?: string; note?: string }

const KINDS: ObstacleKind[] = ["powerline", "tower", "building", "wind", "aerialway", "other"];

/** The whole country, one entry per point obstacle, in parallel arrays (a few tens of MB instead of hundreds). */
interface Store {
  n: number;
  lat: Float64Array;
  lon: Float64Array;
  heightM: Float64Array;
  topMslM: Float64Array; // NaN = not given
  kind: Uint8Array;
  heightKnown: Uint8Array;
  id: string[];
  name: string[];
  /** Anything that isn't a single point (not expected from the DOF), kept as is. */
  other: Obstacle[];
  fileMtimeMs: number;
}

let store: Store | null = null;
let loading: Promise<Store> | null = null;
let lastNote: string | undefined;
let lastFailAt = 0;
let lastFailMsg = "";
const RETRY_AFTER_MS = 2 * 60_000; // after a failed download, wait before trying again

const dir = () => path.join(app.getPath("userData"), "faa-dof");
const zipPath = () => path.join(dir(), "DAILY_DOF_CSV.ZIP");
const ageDaysOf = (mtimeMs: number) => Math.max(0, Math.round(((Date.now() - mtimeMs) / DAY_MS) * 10) / 10);

/** Checks what the page sent. Returns a clean BBox or a plain-English reason. */
export function checkBBox(b: unknown): BBox | string {
  if (!b || typeof b !== "object") return "No map area given.";
  const { west, south, east, north } = b as Record<string, unknown>;
  const nums = [west, south, east, north];
  if (!nums.every((v) => typeof v === "number" && Number.isFinite(v))) return "The map area isn't valid.";
  const bb = { west: west as number, south: south as number, east: east as number, north: north as number };
  if (bb.south < -90 || bb.north > 90 || bb.west < -180 || bb.east > 180) return "The map area isn't valid.";
  if (!(bb.west < bb.east) || !(bb.south < bb.north)) return "The map area isn't valid.";
  if (bb.east - bb.west > MAX_SPAN_DEG || bb.north - bb.south > MAX_SPAN_DEG) {
    return "That area is too big to check for FAA obstacles. Zoom in to an area under about 2 degrees across.";
  }
  return bb;
}

async function statMtime(file: string): Promise<number | null> {
  try { return (await fs.stat(file)).mtimeMs; } catch { return null; }
}

/** Downloads the national zip to a temp file, then swaps it in. Throws a plain-English error. */
async function download(): Promise<void> {
  await fs.mkdir(dir(), { recursive: true });
  const tmp = `${zipPath()}.part`;
  const ctl = new AbortController();
  let idle: NodeJS.Timeout | undefined;
  const total = setTimeout(() => ctl.abort(), TOTAL_TIMEOUT_MS);
  const kick = () => { clearTimeout(idle); idle = setTimeout(() => ctl.abort(), IDLE_TIMEOUT_MS); };
  try {
    kick();
    let res: Response;
    try { res = await net.fetch(DOF_URL, { signal: ctl.signal, cache: "no-store" }); }
    catch { throw new Error("Couldn't download the FAA obstacle file (offline?)."); }
    if (!res.ok || !res.body) throw new Error(`Couldn't download the FAA obstacle file (the FAA site answered ${res.status}).`);
    const len = Number(res.headers.get("content-length") ?? 0);
    if (len > MAX_ZIP_BYTES) throw new Error("The FAA obstacle file is bigger than expected, so it wasn't downloaded.");
    const parts: Uint8Array[] = [];
    let got = 0;
    const reader = res.body.getReader();
    try {
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        kick();
        got += value.byteLength;
        if (got > MAX_ZIP_BYTES) throw new Error("The FAA obstacle file is bigger than expected, so it wasn't downloaded.");
        parts.push(value);
      }
    } catch (e) {
      if (ctl.signal.aborted) throw new Error("The FAA obstacle download stalled (slow or dropped connection).");
      if (e instanceof Error && e.message.startsWith("The FAA")) throw e;
      throw new Error("The FAA obstacle download broke off (connection dropped?).");
    }
    if (got < 1024) throw new Error("The FAA obstacle download came back empty.");
    await fs.writeFile(tmp, Buffer.concat(parts));
    await fs.rename(tmp, zipPath());
  } finally {
    clearTimeout(idle);
    clearTimeout(total);
    await fs.rm(tmp, { force: true }).catch(() => {});
  }
}

/** Reads the one CSV out of the zip, refusing to inflate more than MAX_CSV_BYTES. */
async function readCsv(file: string): Promise<string> {
  let zip: JSZip;
  try { zip = await JSZip.loadAsync(await fs.readFile(file)); }
  catch { throw new Error("The saved FAA obstacle file is damaged."); }
  const entry = Object.values(zip.files).find((f) => !f.dir && /\.csv$/i.test(f.name));
  if (!entry) throw new Error("The FAA obstacle file had no CSV inside.");
  return new Promise<string>((resolve, reject) => {
    const dec = new TextDecoder("utf-8");
    const out: string[] = [];
    let bytes = 0;
    let stopped = false;
    const stream = entry.nodeStream("nodebuffer");
    stream.on("data", (chunk: Buffer) => {
      if (stopped) return;
      bytes += chunk.byteLength;
      if (bytes > MAX_CSV_BYTES) {
        stopped = true;
        stream.pause();
        stream.removeAllListeners("data");
        reject(new Error("The FAA obstacle file unpacks to more than 300 MB, so it wasn't read."));
        return;
      }
      out.push(dec.decode(chunk, { stream: true }));
    });
    stream.on("error", () => { if (!stopped) { stopped = true; reject(new Error("The saved FAA obstacle file is damaged.")); } });
    stream.on("end", () => { if (!stopped) { stopped = true; out.push(dec.decode()); resolve(out.join("")); } });
  });
}

/** Parses the national CSV a slice of lines at a time (header repeated on each slice) into the compact store, so the
 *  ~600,000 full obstacle objects never exist at once. */
function buildStore(text: string, fileMtimeMs: number): Store {
  // The header is the first of the opening 20 lines with latitude and longitude columns (as the parser finds it).
  let header = "";
  let pos = 0;
  for (let k = 0; k < 20 && pos < text.length; k++) {
    const j = text.indexOf("\n", pos);
    const end = j < 0 ? text.length : j + 1;
    const line = text.slice(pos, end).replace(/^\uFEFF/, "").replace(/\r?\n$/, "");
    pos = end;
    if (line && dofColumns(splitCsvLine(line))) { header = line; break; }
  }
  if (!header) throw new Error("no header");
  let cap = 1 << 16;
  let lat = new Float64Array(cap), lon = new Float64Array(cap), heightM = new Float64Array(cap), topMslM = new Float64Array(cap);
  let kind = new Uint8Array(cap), heightKnown = new Uint8Array(cap);
  const id: string[] = [], name: string[] = [], other: Obstacle[] = [];
  const names = new Map<string, string>(); // the same few names repeat; keep one copy of each
  let n = 0;
  const grow = () => {
    cap *= 2;
    const g64 = (a: Float64Array) => { const b = new Float64Array(cap); b.set(a); return b; };
    const g8 = (a: Uint8Array) => { const b = new Uint8Array(cap); b.set(a); return b; };
    lat = g64(lat); lon = g64(lon); heightM = g64(heightM); topMslM = g64(topMslM); kind = g8(kind); heightKnown = g8(heightKnown);
  };
  const add = (o: Obstacle) => {
    if (o.geometry.type !== "point") { other.push(o); return; }
    if (n === cap) grow();
    lat[n] = o.geometry.p.lat;
    lon[n] = o.geometry.p.lon;
    heightM[n] = o.heightM;
    topMslM[n] = o.topMslM ?? NaN;
    kind[n] = Math.max(0, KINDS.indexOf(o.kind));
    heightKnown[n] = o.heightKnown ? 1 : 0;
    id.push(o.id);
    let nm = names.get(o.name);
    if (nm === undefined) { nm = o.name; names.set(nm, nm); }
    name.push(nm);
    n++;
  };
  while (pos < text.length) {
    let end = pos;
    for (let i = 0; i < CHUNK_LINES && end < text.length; i++) {
      const j = text.indexOf("\n", end);
      end = j < 0 ? text.length : j + 1;
    }
    for (const o of parseDofCsv(`${header}\n${text.slice(pos, end)}`)) add(o);
    pos = end;
  }
  return { n, lat, lon, heightM, topMslM, kind, heightKnown, id, name, other, fileMtimeMs };
}

function inBox(lat: number, lon: number, b: BBox) {
  return lat >= b.south && lat <= b.north && lon >= b.west && lon <= b.east;
}

function query(s: Store, b: BBox): Obstacle[] {
  const out: Obstacle[] = [];
  for (let i = 0; i < s.n; i++) {
    const la = s.lat[i], lo = s.lon[i];
    if (!inBox(la, lo, b)) continue;
    const o: Obstacle = {
      id: s.id[i], source: "faa", kind: KINDS[s.kind[i]], name: s.name[i],
      heightM: s.heightM[i], heightKnown: s.heightKnown[i] === 1, geometry: { type: "point", p: { lat: la, lon: lo } },
    };
    if (!Number.isNaN(s.topMslM[i])) o.topMslM = s.topMslM[i];
    out.push(o);
  }
  for (const o of s.other) {
    const pts = o.geometry.type === "line" ? o.geometry.pts : o.geometry.type === "polygon" ? o.geometry.ring : [o.geometry.p];
    if (pts.some((p) => inBox(p.lat, p.lon, b))) out.push(o);
  }
  return out;
}

/** Makes sure the store is loaded from a cached file no older than 7 days, downloading when needed. */
async function load(): Promise<Store> {
  const mtime = await statMtime(zipPath());
  const fresh = mtime !== null && Date.now() - mtime < MAX_AGE_DAYS * DAY_MS;
  if (store && fresh && store.fileMtimeMs === mtime) return store;
  lastNote = undefined;
  if (!fresh) {
    try {
      if (Date.now() - lastFailAt < RETRY_AFTER_MS && lastFailMsg) throw new Error(lastFailMsg);
      await download();
    } catch (e) {
      if (Date.now() - lastFailAt >= RETRY_AFTER_MS) { lastFailAt = Date.now(); lastFailMsg = (e as Error).message; }
      if (mtime === null) throw e;
      // Keep using the old copy and say how old it is.
      lastNote = `${(e as Error).message} Using the saved copy from ${ageDaysOf(mtime)} days ago.`;
      if (store && store.fileMtimeMs === mtime) return store;
    }
  }
  const m = await statMtime(zipPath());
  if (m === null) throw new Error("Couldn't download the FAA obstacle file (offline?).");
  const text = await readCsv(zipPath());
  let s: Store;
  try { s = buildStore(text, m); }
  catch { throw new Error("The FAA obstacle file couldn't be read (its layout may have changed)."); }
  if (s.n === 0 && s.other.length === 0) throw new Error("The FAA obstacle file had no obstacles in it (its layout may have changed).");
  store = s;
  return s;
}

/** FAA obstacles inside a map area. Never throws: problems come back as a plain-English error. */
export async function faaObstacles(bboxIn: unknown): Promise<DofResult> {
  const b = checkBBox(bboxIn);
  if (typeof b === "string") return { obstacles: [], ageDays: null, error: b };
  try {
    if (!loading) loading = load().finally(() => { loading = null; });
    const s = await loading;
    const r: DofResult = { obstacles: query(s, b), ageDays: ageDaysOf(s.fileMtimeMs) };
    if (lastNote) r.note = lastNote;
    return r;
  } catch (e) {
    const mtime = await statMtime(zipPath());
    const msg = e instanceof Error && e.message ? e.message : "Couldn't load the FAA obstacle file.";
    return { obstacles: [], ageDays: mtime === null ? null : ageDaysOf(mtime), error: msg };
  }
}
