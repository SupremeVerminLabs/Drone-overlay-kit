// OpenStreetMap obstacles through the Overpass API, fetched here on the Windows side so the request carries a plain
// app name as its User-Agent (the public Overpass servers turn away requests that look like an unnamed browser
// script: CI saw HTTP 406). The page asks for an area; the query itself is built here from that area only.
import { app, net } from "electron";
import { overpassQuery } from "../src/core/osmObstacles";
import type { BBox } from "../src/core/geo";

const SERVERS = ["https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter"];
const MAX_SPAN_DEG = 0.3;
const TIMEOUT_MS = 40_000;
const MAX_BYTES = 40 * 1024 * 1024;

export interface OsmResult { json?: unknown; error?: string; server?: string }

function validBox(v: unknown): BBox | null {
  if (!v || typeof v !== "object") return null;
  const b = v as Record<string, unknown>;
  const n = (k: string) => (typeof b[k] === "number" && Number.isFinite(b[k]) ? (b[k] as number) : NaN);
  const bb = { west: n("west"), south: n("south"), east: n("east"), north: n("north") };
  if (Object.values(bb).some((x) => Number.isNaN(x))) return null;
  if (bb.west >= bb.east || bb.south >= bb.north || bb.south < -90 || bb.north > 90 || bb.west < -180 || bb.east > 180) return null;
  if (bb.east - bb.west > MAX_SPAN_DEG || bb.north - bb.south > MAX_SPAN_DEG) return null;
  return bb;
}

async function ask(server: string, query: string): Promise<unknown> {
  const ctl = new AbortController();
  const t = setTimeout(() => ctl.abort(), TIMEOUT_MS);
  try {
    const res = await net.fetch(server, {
      method: "POST",
      signal: ctl.signal,
      headers: {
        "Content-Type": "application/x-www-form-urlencoded",
        Accept: "application/json",
        "User-Agent": `DroneSurveyPlanner/${app.getVersion()}`,
      },
      body: `data=${encodeURIComponent(query)}`,
    });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const text = await res.text();
    if (text.length > MAX_BYTES) throw new Error("answer too large");
    return JSON.parse(text);
  } finally {
    clearTimeout(t);
  }
}

/** Obstacles near the plan from OpenStreetMap: tries the main Overpass server, then a mirror. Never throws. */
export async function osmObstacles(bbox: unknown): Promise<OsmResult> {
  const bb = validBox(bbox);
  if (!bb) return { error: "That area is too big or not valid for OpenStreetMap obstacles. Make the mission smaller." };
  const query = overpassQuery(bb);
  const why: string[] = [];
  for (const server of SERVERS) {
    try {
      return { json: await ask(server, query), server: new URL(server).hostname };
    } catch (e) {
      why.push(`${new URL(server).hostname}: ${(e as Error).message}`);
    }
  }
  return { error: `OpenStreetMap obstacles couldn't be loaded (${why.join("; ")}).` };
}
