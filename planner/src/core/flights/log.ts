// Reads the phone's flight track (Menu › Records › Flight log › a flight › Save track: a Litchi V2 style CSV plus the kit's link
// columns, docs/FLIGHT_IMPORT.md) for the flight import: where the drone was, where the pilot stood and how good the radio
// link was at each moment. Columns are found by name, so other Litchi-style logs read too (link figures only if present).
import type { LatLon } from "../types";
import { parseCsv } from "../litchi";

export interface FlightPoint {
  /** Epoch milliseconds. */
  t: number;
  lat: number;
  lon: number;
  /** Above take-off, metres. */
  heightM: number | null;
  /** Above sea level, metres, when the phone knew the ground height at home. */
  altMslM: number | null;
  /** DJI's remote-to-drone and drone-to-remote link quality, 0 to 100. */
  up: number | null;
  down: number | null;
  videoMbps: number | null;
  interferenceDbm: number | null;
  interferenceMhz: number | null;
  noiseFloorDbm: number | null;
  warnings: string[];
  pilot: LatLon | null;
}

export interface FlightLog {
  name: string;
  drone: string;
  startMs: number;
  endMs: number;
  points: FlightPoint[];
  /** Where the remote was: the pilot's median phone fix, else the home point, else the first point. */
  pilot: LatLon;
  pilotFrom: "phone" | "home" | "first point";
  band: string | null;
  channel: number | null;
  /** Plain-English notes about what was missing. */
  notes: string[];
}

/** Most rows read (about 33 minutes at five a second). */
export const MAX_ROWS = 10_000;

const key = (c: string) => c.trim().toLowerCase().replace(/\s+/g, "");

/** True for a flight track rather than a waypoint mission: a mission CSV has no time or flying columns. */
export function looksLikeFlightLog(text: string): boolean {
  const first = key(text.replace(/^\uFEFF/, "").split(/\r?\n/, 1)[0] ?? "");
  return first.includes("latitude") && (first.includes("datetime(utc)") || first.includes("time(millisecond)")) &&
    (first.includes("isflying") || first.includes("uplinksignalquality") || first.includes("downlinksignalquality"));
}

export function parseFlightLog(text: string, name = "Flight"): FlightLog {
  const rows = parseCsv(text);
  if (rows.length < 2) throw new Error(`${name}: no track points in the file.`);
  const head = rows[0].map(key);
  const col = (...names: string[]) => { for (const n of names) { const i = head.indexOf(n); if (i >= 0) return i; } return -1; };
  const iLat = col("latitude"), iLon = col("longitude");
  if (iLat < 0 || iLon < 0) throw new Error(`${name}: no latitude and longitude columns, so it isn't a flight track.`);
  const iAltM = col("altitude(m)"), iAltFt = col("altitude(ft)", "altitude(feet)", "height_above_takeoff(feet)");
  const iMsl = col("altitudemsl(m)");
  const iUp = col("uplinksignalquality"), iDown = col("downlinksignalquality");
  const iUtc = col("datetime(utc)"), iMs = col("time(millisecond)");
  const iPLat = col("pilot_latitude"), iPLon = col("pilot_longitude");
  const iHLat = col("home_latitude"), iHLon = col("home_longitude");
  const iVid = col("videobitrate(mbps)"), iBand = col("linkband"), iCh = col("linkchannel");
  const iInt = col("interference(dbm)"), iIntF = col("interferencefreq(mhz)"), iFloor = col("noisefloor(dbm)"), iWarn = col("linkwarnings");
  const iDrone = col("planename", "dronetype");

  const num = (r: string[], i: number) => { if (i < 0) return null; const s = (r[i] ?? "").trim(); if (!s) return null; const v = Number(s); return Number.isFinite(v) ? v : null; };
  const str = (r: string[], i: number) => (i < 0 ? "" : (r[i] ?? "").trim());
  const utc = (s: string) => { const v = Date.parse(s.replace(" ", "T") + "Z"); return Number.isFinite(v) ? v : null; };

  const points: FlightPoint[] = [];
  const homes: LatLon[] = [];
  let band: string | null = null, channel: number | null = null, drone = "", t0: number | null = null, skipped = 0;
  const data = rows.slice(1, MAX_ROWS + 1);
  for (const r of data) {
    const lat = num(r, iLat), lon = num(r, iLon);
    if (lat == null || lon == null || Math.abs(lat) > 90 || Math.abs(lon) > 180 || (lat === 0 && lon === 0)) { skipped++; continue; }
    const at = utc(str(r, iUtc));
    const ms = num(r, iMs);
    if (t0 == null && at != null && ms != null) t0 = at - ms;
    const t = at ?? (ms != null ? (t0 ?? 0) + ms : null);
    if (t == null) { skipped++; continue; }
    const pLat = num(r, iPLat), pLon = num(r, iPLon), hLat = num(r, iHLat), hLon = num(r, iHLon);
    if (hLat != null && hLon != null && !(hLat === 0 && hLon === 0)) homes.push({ lat: hLat, lon: hLon });
    band ??= str(r, iBand) || null;
    channel ??= num(r, iCh);
    drone ||= str(r, iDrone);
    const ft = num(r, iAltFt);
    points.push({
      t, lat, lon,
      heightM: num(r, iAltM) ?? (ft != null ? ft * 0.3048 : null),
      altMslM: num(r, iMsl),
      up: num(r, iUp), down: num(r, iDown),
      videoMbps: num(r, iVid), interferenceDbm: num(r, iInt), interferenceMhz: num(r, iIntF), noiseFloorDbm: num(r, iFloor),
      warnings: str(r, iWarn).split(/\s+/).filter(Boolean),
      pilot: pLat != null && pLon != null && !(pLat === 0 && pLon === 0) ? { lat: pLat, lon: pLon } : null,
    });
  }
  if (!points.length) throw new Error(`${name}: no usable track points (positions or times missing).`);
  points.sort((a, b) => a.t - b.t);

  const notes: string[] = [];
  if (rows.length - 1 > MAX_ROWS) notes.push(`Only the first ${MAX_ROWS.toLocaleString("en-US")} points were read.`);
  if (skipped) notes.push(`${skipped} points without a position or time were skipped.`);
  const fixes = points.map((p) => p.pilot).filter((p): p is LatLon => p != null);
  let pilot: LatLon, pilotFrom: FlightLog["pilotFrom"];
  if (fixes.length) { pilot = median(fixes); pilotFrom = "phone"; }
  else if (homes.length) { pilot = median(homes); pilotFrom = "home"; notes.push("No pilot position in the file, so the home point stands in for where the remote was."); }
  else { pilot = { lat: points[0].lat, lon: points[0].lon }; pilotFrom = "first point"; notes.push("No pilot or home position in the file, so the first point stands in for where the remote was."); }
  if (!points.some((p) => p.up != null || p.down != null)) notes.push("The file has no link quality, so it can be drawn but not compared with the estimate.");
  return { name, drone: drone || "Drone", startMs: points[0].t, endMs: points[points.length - 1].t, points, pilot, pilotFrom, band, channel, notes };
}

/** DJI's link quality for a point: the weaker of the two directions, as the phone's own link warning uses. */
export function linkQuality(p: FlightPoint): number | null {
  if (p.up == null) return p.down;
  if (p.down == null) return p.up;
  return Math.min(p.up, p.down);
}

/** One point per [stepMs] (the first of each step), so a long flight doesn't slow the comparison. */
export function thin(points: FlightPoint[], stepMs = 1000): FlightPoint[] {
  const out: FlightPoint[] = [];
  let next = -Infinity;
  for (const p of points) if (p.t >= next) { out.push(p); next = p.t + stepMs; }
  return out;
}

function median(ps: LatLon[]): LatLon {
  const m = (v: number[]) => { const s = [...v].sort((a, b) => a - b); return s[Math.floor(s.length / 2)]; };
  return { lat: m(ps.map((p) => p.lat)), lon: m(ps.map((p) => p.lon)) };
}

/** A stretch of a flight where DJI itself warned about the link (interference, weak signal or a broken link). */
export interface DjiReport { startMs: number; endMs: number; at: LatLon; warnings: string[]; strongestDbm: number | null; mhz: number | null }

/** DJI's own link warnings, joined into stretches (a gap of more than 5 s starts a new one). Shown as reported, not judged. */
export function djiReports(f: FlightLog): DjiReport[] {
  const out: DjiReport[] = [];
  let run: FlightPoint[] = [];
  const close = () => {
    if (!run.length) return;
    const withDbm = run.filter((p) => p.interferenceDbm != null);
    const top = withDbm.length ? withDbm.reduce((a, b) => (b.interferenceDbm! > a.interferenceDbm! ? b : a)) : run[Math.floor(run.length / 2)];
    out.push({ startMs: run[0].t, endMs: run[run.length - 1].t, at: { lat: top.lat, lon: top.lon }, warnings: [...new Set(run.flatMap((p) => p.warnings))],
      strongestDbm: top.interferenceDbm, mhz: top.interferenceMhz });
    run = [];
  };
  for (const p of f.points) {
    const last = run[run.length - 1];
    if (last && p.t - last.t > 5000) close();
    if (p.warnings.length) run.push(p); else close();
  }
  close();
  return out;
}
