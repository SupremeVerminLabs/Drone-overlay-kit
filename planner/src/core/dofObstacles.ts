// The FAA's Digital Obstacle File (DOF): every obstacle the FAA knows of in the US that is 200 ft or taller, or near an
// airport (towers, buildings, wind turbines, stacks, cranes, power line spans). Free, updated daily, no key needed.
// This reads the CSV edition (https://aeronav.faa.gov/Obst_Data/DAILY_DOF_CSV.ZIP, unzipped). Columns are found by
// their header names, not their positions, so small changes in the FAA's layout don't break it.
// The fixed-width .DAT edition is not read here: its exact column positions couldn't be confirmed.
import type { BBox } from "./geo";
import type { Obstacle, ObstacleKind } from "./obstacleTypes";

export const DOF_CSV_URL = "https://aeronav.faa.gov/Obst_Data/DAILY_DOF_CSV.ZIP";

const FT = 0.3048;

/** Where each column we use sits in a row (-1 when the file has no such column). */
export interface DofColumns {
  lat: number;
  lon: number;
  agl: number;
  amsl: number;
  type: number;
  /** One or two columns that together make the obstacle number. */
  oas: number[];
  quantity: number;
  verified: number;
  latHemi: number;
  lonHemi: number;
  header: string[];
}

/** Uppercase letters and digits only, so "Lat_Dec", "LAT DEC" and "latdec" all read as "LATDEC". */
const norm = (h: string) => h.toUpperCase().replace(/[^A-Z0-9]/g, "");

function findCol(names: string[], exact: string[], contains: string[], avoid: string[] = []): number {
  for (const e of exact) {
    const i = names.indexOf(e);
    if (i >= 0) return i;
  }
  for (const c of contains) {
    const i = names.findIndex((n) => n.includes(c) && !avoid.some((a) => n.includes(a)));
    if (i >= 0) return i;
  }
  return -1;
}

/** Works out the columns from a header row. Returns null when there's no latitude or longitude column. */
export function dofColumns(header: string[]): DofColumns | null {
  const n = header.map(norm);
  const lat = findCol(n, ["LATDEC", "LATITUDE", "LAT", "LATDD", "LATITUDEDECIMAL", "DECLAT", "Y"], ["LATDEC", "DECLAT", "LATITUDEDEC", "LATDD"]);
  const lon = findCol(n, ["LONDEC", "LONGDEC", "LONGITUDE", "LON", "LONG", "LONDD", "LONGITUDEDECIMAL", "DECLON", "X"], ["LONDEC", "LONGDEC", "DECLON", "LONGITUDEDEC", "LONDD"]);
  if (lat < 0 || lon < 0) return null;
  const agl = findCol(n, ["AGL", "AGLHT", "AGLFT"], ["AGL"]);
  const amsl = findCol(n, ["AMSL", "AMSLHT", "AMSLFT", "MSL"], ["AMSL", "MSL"]);
  const type = findCol(n, ["TYPE", "OBSTACLETYPE", "OBSTYPE", "TYPECODE"], ["TYPE"]);
  const quantity = findCol(n, ["QUANTITY", "QTY", "QUAN"], ["QUANTITY", "QTY"]);
  const verified = findCol(n, [], ["VERIF"]);
  const latHemi = findCol(n, [], ["LATHEM", "LATDIR", "LATNS"]);
  const lonHemi = findCol(n, [], ["LONHEM", "LONGHEM", "LONDIR", "LONEW"]);
  // The obstacle number: one column ("OAS" = "06-012345"), or split in two, e.g. a state code column and a number
  // column ("06" + "012345").
  let oas: number[] = [];
  const all = n.map((h, i) => (h.startsWith("OAS") || h.startsWith("ORS") ? i : -1)).filter((i) => i >= 0);
  const numIdx = all.find((i) => n[i].includes("NUM") || n[i].endsWith("NO"));
  const codeIdx = all.find((i) => i !== numIdx && /(CODE|CTRY|ST|STATE|PREFIX)$/.test(n[i]));
  if (numIdx != null && codeIdx != null) oas = [codeIdx, numIdx];
  else {
    const single = findCol(n, ["OAS", "OASNUMBER", "OASNUM", "OASNO", "ORS", "ORSNUMBER"], []);
    if (single >= 0) oas = [single];
    else if (all.length > 0) oas = [all[0]];
  }
  return { lat, lon, agl, amsl, type, oas, quantity, verified, latHemi, lonHemi, header };
}

/** Splits one CSV line into fields, honouring double quotes ("a,b" stays one field; "" inside quotes is one quote). */
export function splitCsvLine(line: string): string[] {
  const out: string[] = [];
  let cur = "";
  let q = false;
  for (let i = 0; i < line.length; i++) {
    const ch = line.charCodeAt(i);
    if (q) {
      if (ch === 34) {
        if (line.charCodeAt(i + 1) === 34) { cur += '"'; i++; } else q = false;
      } else cur += line[i];
    } else if (ch === 34) q = true;
    else if (ch === 44) { out.push(cur); cur = ""; }
    else cur += line[i];
  }
  out.push(cur);
  return out.map((s) => s.trim());
}

/**
 * Finds where field k starts and ends inside text[from, to), without making any new strings.
 * Writes [start, end) into pos and returns false when the line has fewer fields.
 */
function fieldBounds(text: string, from: number, to: number, k: number, pos: Int32Array): boolean {
  let field = 0;
  let start = from;
  let q = false;
  for (let i = from; i < to; i++) {
    const ch = text.charCodeAt(i);
    if (ch === 34) q = !q;
    else if (ch === 44 && !q) {
      if (field === k) { pos[0] = start; pos[1] = i; return true; }
      field++;
      start = i + 1;
    }
  }
  if (field === k) { pos[0] = start; pos[1] = to; return true; }
  return false;
}

/** Reads a plain decimal number (optionally signed, quoted or space padded) from text[s, e). NaN when it isn't one. */
function numberAt(text: string, s: number, e: number): number {
  while (s < e && (text.charCodeAt(s) === 32 || text.charCodeAt(s) === 34)) s++;
  while (e > s && (text.charCodeAt(e - 1) === 32 || text.charCodeAt(e - 1) === 34)) e--;
  if (s >= e) return NaN;
  let neg = false;
  let c = text.charCodeAt(s);
  if (c === 45 || c === 43) { neg = c === 45; s++; }
  let v = 0;
  let digits = 0;
  let scale = 0;
  for (let i = s; i < e; i++) {
    c = text.charCodeAt(i);
    if (c >= 48 && c <= 57) {
      v = v * 10 + (c - 48);
      digits++;
      if (scale > 0) scale *= 10;
    } else if (c === 46 && scale === 0) scale = 1;
    else return NaN;
  }
  if (digits === 0) return NaN;
  if (scale > 1) v /= scale;
  return neg ? -v : v;
}

/** First non-space, non-quote character of text[s, e), uppercased, or "". */
function firstCharAt(text: string, s: number, e: number): string {
  for (let i = s; i < e; i++) {
    const c = text.charCodeAt(i);
    if (c !== 32 && c !== 34) return text[i].toUpperCase();
  }
  return "";
}

interface KindName { kind: ObstacleKind; label: string }

/** Maps a DOF obstacle type ("TOWER", "T-L TWR", "BLDG", "WINDMILL", ...) to a kind and a plain label. */
export function dofKind(typeRaw: string): KindName {
  const t = typeRaw.trim().toUpperCase().replace(/\s+/g, " ");
  const known: Record<string, KindName> = {
    "TOWER": { kind: "tower", label: "Tower" },
    "T-L TWR": { kind: "tower", label: "Power line tower" },
    "TL TWR": { kind: "tower", label: "Power line tower" },
    "POLE": { kind: "tower", label: "Pole" },
    "ANTENNA": { kind: "tower", label: "Antenna" },
    "CTRL TWR": { kind: "tower", label: "Control tower" },
    "LGTHOUSE": { kind: "tower", label: "Lighthouse" },
    "LIGHTHOUSE": { kind: "tower", label: "Lighthouse" },
    "STACK": { kind: "other", label: "Smokestack" },
    "TANK": { kind: "other", label: "Tank" },
    "CRANE": { kind: "other", label: "Crane" },
    "BLDG": { kind: "building", label: "Building" },
    "BUILDING": { kind: "building", label: "Building" },
    "BLDG-TWR": { kind: "building", label: "Building with tower" },
    "WINDMILL": { kind: "wind", label: "Wind turbine" },
    "WIND TURBINE": { kind: "wind", label: "Wind turbine" },
    "CATENARY": { kind: "powerline", label: "Power line span" },
    "POWERLINE": { kind: "powerline", label: "Power line" },
    "ELEC SYS": { kind: "powerline", label: "Electrical structure" },
    "AMUSEMENT PARK": { kind: "other", label: "Amusement ride" },
  };
  if (known[t]) return known[t];
  if (t.includes("WIND")) return { kind: "wind", label: "Wind turbine" };
  if (t.includes("CATENARY") || t.includes("POWERLINE") || t.includes("POWER LINE")) return { kind: "powerline", label: "Power line" };
  if (t.includes("TRAM") || t.includes("AERIAL")) return { kind: "aerialway", label: "Aerial cable" };
  if (t.startsWith("BLDG") || t.includes("BUILDING")) return { kind: "building", label: "Building" };
  if (t.includes("TWR") || t.includes("TOWER") || t.includes("ANTENNA") || t.includes("MAST") || t.includes("POLE")) return { kind: "tower", label: "Tower" };
  const pretty = t ? t.charAt(0) + t.slice(1).toLowerCase() : "Obstacle";
  return { kind: "other", label: pretty };
}

/** Line start/end positions, skipping a leading byte-order mark and trailing carriage returns. */
function* lines(text: string): Generator<[number, number]> {
  let i = text.charCodeAt(0) === 0xfeff ? 1 : 0;
  const n = text.length;
  while (i < n) {
    let j = text.indexOf("\n", i);
    if (j < 0) j = n;
    let e = j;
    if (e > i && text.charCodeAt(e - 1) === 13) e--;
    yield [i, e];
    i = j + 1;
  }
}

/** Finds the header row (the first of the opening 20 lines that has latitude and longitude columns). */
function findHeader(text: string): { cols: DofColumns; bodyStart: number; headerLine: string } | null {
  let count = 0;
  let next = 0;
  for (const [s, e] of lines(text)) {
    const nl = text.indexOf("\n", e);
    next = nl < 0 ? text.length : nl + 1;
    if (e > s) {
      const line = text.slice(s, e);
      const cols = dofColumns(splitCsvLine(line));
      if (cols) return { cols, bodyStart: next, headerLine: line };
    }
    if (++count >= 20) break;
  }
  return null;
}

/**
 * Reads the FAA DOF CSV into obstacles. With a box, rows outside it are skipped before anything else in the row is
 * read, so the national file (about 600,000 rows) can be searched quickly. Heights are converted from feet to metres.
 * Ids look like "faa:06-012345" (the FAA's obstacle number). Rows with no position or no height are skipped.
 */
export function parseDofCsv(text: string, box?: BBox): Obstacle[] {
  const h = findHeader(text);
  if (!h) return [];
  const c = h.cols;
  const out: Obstacle[] = [];
  const pos = new Int32Array(2);
  const n = text.length;
  let i = h.bodyStart;
  while (i < n) {
    let j = text.indexOf("\n", i);
    if (j < 0) j = n;
    let e = j;
    if (e > i && text.charCodeAt(e - 1) === 13) e--;
    const s = i;
    i = j + 1;
    if (e <= s) continue;
    if (!fieldBounds(text, s, e, c.lat, pos)) continue;
    let lat = numberAt(text, pos[0], pos[1]);
    if (!fieldBounds(text, s, e, c.lon, pos)) continue;
    let lon = numberAt(text, pos[0], pos[1]);
    if (!Number.isFinite(lat) || !Number.isFinite(lon)) continue;
    // Some files give positive numbers plus a hemisphere letter.
    if (c.lonHemi >= 0 && lon > 0 && fieldBounds(text, s, e, c.lonHemi, pos) && firstCharAt(text, pos[0], pos[1]) === "W") lon = -lon;
    if (c.latHemi >= 0 && lat > 0 && fieldBounds(text, s, e, c.latHemi, pos) && firstCharAt(text, pos[0], pos[1]) === "S") lat = -lat;
    if (box && (lat < box.south || lat > box.north || lon < box.west || lon > box.east)) continue;
    if (Math.abs(lat) > 90 || Math.abs(lon) > 180) continue;
    const ob = rowToObstacle(splitCsvLine(text.slice(s, e)), c, lat, lon);
    if (ob) out.push(ob);
  }
  return out;
}

function rowToObstacle(f: string[], c: DofColumns, lat: number, lon: number): Obstacle | null {
  const get = (k: number) => (k >= 0 && k < f.length ? f[k] : "");
  const aglFt = Number(get(c.agl));
  const amslFt = Number(get(c.amsl));
  if (get(c.agl) === "" || !Number.isFinite(aglFt) || aglFt < 0) return null;
  const { kind, label } = dofKind(get(c.type));
  const qty = Number(get(c.quantity));
  const oasParts = c.oas.map(get).filter((p) => p !== "");
  const oas = oasParts.join("-");
  const id = oas ? `faa:${oas}` : `faa:${lat.toFixed(6)},${lon.toFixed(6)}`;
  const verified = get(c.verified).toUpperCase();
  const notes = ["FAA"];
  if (verified.startsWith("U")) notes.push("unverified");
  const group = Number.isFinite(qty) && qty > 1 ? ` (group of ${Math.round(qty)})` : "";
  const name = `${label}${group}, ${Math.round(aglFt)} ft (${notes.join(", ")})`;
  const ob: Obstacle = { id, source: "faa", kind, name, heightM: aglFt * FT, heightKnown: true, geometry: { type: "point", p: { lat, lon } } };
  if (get(c.amsl) !== "" && Number.isFinite(amslFt) && amslFt > 0) ob.topMslM = amslFt * FT;
  return ob;
}

/**
 * For a live-data check: the header row, the first two data rows, and which column each value was read from.
 * Lets a person see at a glance whether the FAA changed its layout.
 */
export function dofHeaderReport(text: string): string[] {
  const h = findHeader(text);
  if (!h) {
    const first = [...lines(text)].slice(0, 3).map(([s, e]) => text.slice(s, e));
    return [...first, "No latitude/longitude columns found in the first 20 lines."];
  }
  const out = [h.headerLine];
  let i = h.bodyStart;
  while (out.length < 3 && i < text.length) {
    let j = text.indexOf("\n", i);
    if (j < 0) j = text.length;
    const line = text.slice(i, j).replace(/\r$/, "");
    if (line.trim() !== "") out.push(line);
    i = j + 1;
  }
  const c = h.cols;
  const name = (k: number) => (k >= 0 ? c.header[k] : "(none)");
  out.push(`Columns used: lat=${name(c.lat)} lon=${name(c.lon)} agl=${name(c.agl)} amsl=${name(c.amsl)} type=${name(c.type)} id=${c.oas.map(name).join("+") || "(none)"} quantity=${name(c.quantity)} verified=${name(c.verified)}`);
  return out;
}
