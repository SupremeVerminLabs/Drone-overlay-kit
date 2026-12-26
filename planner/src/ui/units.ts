// Unit conversion and display text. Every height the user sees is shown in both metres and feet.

export const M_TO_FT = 3.28084;
export const M2_PER_ACRE = 4046.8564224;
export const M_PER_MILE = 1609.344;
export const MPS_TO_MPH = 2.2369363;

export const mToFt = (m: number) => m * M_TO_FT;
export const ftToM = (ft: number) => ft / M_TO_FT;
export const mpsToMph = (v: number) => v * MPS_TO_MPH;
export const m2ToAcres = (a: number) => a / M2_PER_ACRE;

/** "60 m (197 ft)". */
export function fmtHeight(m: number): string {
  if (!Number.isFinite(m)) return "–";
  return `${Math.round(m)} m (${Math.round(mToFt(m))} ft)`;
}

/** "3.0 m/s (6.7 mph)". */
export function fmtSpeed(mps: number): string {
  return `${mps.toFixed(1)} m/s (${mpsToMph(mps).toFixed(1)} mph)`;
}

/** Imperial then metric: "0.62 mi · 1.00 km" for long distances, "820 ft · 250 m" for short ones. */
export function fmtDistance(m: number): string {
  if (!Number.isFinite(m)) return "–";
  const ft = mToFt(m);
  const imp = ft >= 1000 ? `${(m / M_PER_MILE).toFixed(2)} mi` : `${Math.round(ft)} ft`;
  const met = m >= 1000 ? `${(m / 1000).toFixed(2)} km` : `${Math.round(m)} m`;
  return `${imp} · ${met}`;
}

/** "2.47 acres · 10,000 m²". */
export function fmtArea(m2: number): string {
  if (!Number.isFinite(m2)) return "–";
  const ac = m2ToAcres(m2);
  const acText = ac >= 100 ? ac.toFixed(0) : ac >= 10 ? ac.toFixed(1) : ac.toFixed(2);
  return `${acText} acre${acText === "1.00" ? "" : "s"} · ${Math.round(m2).toLocaleString("en-US")} m²`;
}

/** Ground size of one pixel: "1.8 cm/px (0.69 in/px)". */
export function fmtGsd(cmPerPx: number): string {
  if (!Number.isFinite(cmPerPx)) return "–";
  return `${cmPerPx.toFixed(1)} cm/px (${(cmPerPx / 2.54).toFixed(2)} in/px)`;
}

/** Short length both ways, for spacings: "12.3 m (40 ft)". */
export function fmtLength(m: number): string {
  if (!Number.isFinite(m)) return "–";
  return `${m < 10 ? m.toFixed(1) : Math.round(m)} m (${Math.round(mToFt(m))} ft)`;
}

/** "1 h 05 min", "12 min 30 s", "45 s". */
export function fmtDuration(s: number): string {
  if (!Number.isFinite(s) || s < 0) return "–";
  const total = Math.round(s);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const sec = total % 60;
  if (h > 0) return `${h} h ${String(m).padStart(2, "0")} min`;
  if (m > 0) return `${m} min ${String(sec).padStart(2, "0")} s`;
  return `${sec} s`;
}

/** Tree density slider label: Open / Light / Medium / Dense / Very dense. */
export function treeDensityLabel(pct: number): string {
  const p = Math.min(100, Math.max(0, pct));
  if (p < 10) return "Open";
  if (p < 35) return "Light";
  if (p < 65) return "Medium";
  if (p < 90) return "Dense";
  return "Very dense";
}

/** Reads "38.906, -120.838" (or with spaces only). null when it isn't a valid lat/lon pair. */
export function parseLatLon(text: string): { lat: number; lon: number } | null {
  const parts = text.trim().split(/[\s,;]+/).filter(Boolean);
  if (parts.length !== 2) return null;
  const lat = Number(parts[0]);
  const lon = Number(parts[1]);
  if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) return null;
  return { lat, lon };
}

// ---------------------------------------------------------------------------------------------------------------
// Entry units: the number boxes show heights and lengths in feet or metres and speeds in mph or m/s. The plan itself
// always stores metres and m/s; only what is typed and shown changes. Kept per computer (View > Units).
// ---------------------------------------------------------------------------------------------------------------

export type UnitSystem = "imperial" | "metric";
const UNITS_KEY = "dsplanner.units";
let system: UnitSystem = (() => {
  try { return globalThis.localStorage?.getItem(UNITS_KEY) === "metric" ? "metric" : "imperial"; } catch { return "imperial"; }
})();

export const getUnits = (): UnitSystem => system;
export function setUnits(u: UnitSystem): void {
  system = u;
  try { globalThis.localStorage?.setItem(UNITS_KEY, u); } catch { /* ignore */ }
}

/** What the number boxes measure in. */
export type EntryKind = "len" | "speed";
export function entryUnit(k: EntryKind, u: UnitSystem = system): string {
  if (k === "len") return u === "imperial" ? "ft" : "m";
  return u === "imperial" ? "mph" : "m/s";
}
/** Metres (or m/s) → the number shown in the box. */
export function toEntry(k: EntryKind, v: number, u: UnitSystem = system): number {
  if (u === "metric") return v;
  return k === "len" ? mToFt(v) : mpsToMph(v);
}
/** The number typed in the box → metres (or m/s). */
export function fromEntry(k: EntryKind, v: number, u: UnitSystem = system): number {
  if (u === "metric") return v;
  return k === "len" ? ftToM(v) : v / MPS_TO_MPH;
}
/** The box's text: whole feet and mph, metres to 0.1 below 100, m/s to 0.1. */
export function entryText(k: EntryKind, v: number, u: UnitSystem = system): string {
  const x = toEntry(k, v, u);
  if (!Number.isFinite(x)) return "";
  if (u === "imperial") return k === "speed" ? String(Math.round(x * 10) / 10) : String(Math.round(x));
  return String(k === "speed" || Math.abs(x) < 100 ? Math.round(x * 10) / 10 : Math.round(x));
}
/** Short text in the entry unit: "164 ft", "50 m", "6.7 mph". */
export function fmtEntry(k: EntryKind, v: number, u: UnitSystem = system): string {
  return `${entryText(k, v, u)} ${entryUnit(k, u)}`;
}
/** The other unit, for a small note under a box: "= 50 m". */
export function fmtOther(k: EntryKind, v: number, u: UnitSystem = system): string {
  return `= ${fmtEntry(k, v, u === "imperial" ? "metric" : "imperial")}`;
}
/** Short distance in the display units: "0.72 mi", "820 ft", "1.20 km", "250 m". */
export function fmtShortDistance(m: number, u: UnitSystem = system): string {
  if (!Number.isFinite(m)) return "–";
  if (u === "imperial") { const f = mToFt(m); return f >= 1000 ? `${(m / M_PER_MILE).toFixed(2)} mi` : `${Math.round(f)} ft`; }
  return m >= 1000 ? `${(m / 1000).toFixed(2)} km` : `${Math.round(m)} m`;
}
/** "23m 12s", "1h 05m", "45s". */
export function fmtClockShort(s: number): string {
  if (!Number.isFinite(s) || s < 0) return "–";
  const t = Math.round(s), h = Math.floor(t / 3600), m = Math.floor((t % 3600) / 60), sec = t % 60;
  if (h) return `${h}h ${String(m).padStart(2, "0")}m`;
  if (m) return `${m}m ${String(sec).padStart(2, "0")}s`;
  return `${sec}s`;
}
