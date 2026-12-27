// Models, photo intake (W02): what a photo says about itself, read from the JPEG's EXIF block and DJI's XMP packet.
// Camera make and model, focal length (real and 35 mm equivalent), image size, orientation, time, GPS position, the
// relative (takeoff) and absolute altitudes, and gimbal angles. Pure TypeScript, no DOM, never throws on bad data;
// reads only the header segments before the image data. Missing values come back as null.

export interface PhotoMeta {
  make: string | null;
  model: string | null;
  /** Real focal length, mm. */
  focalMm: number | null;
  /** 35 mm-equivalent focal length, mm. */
  focal35Mm: number | null;
  /** Image size in pixels as stored (JPEG frame size, else EXIF pixel dimensions); 0 when unknown. */
  widthPx: number;
  heightPx: number;
  /** EXIF orientation 1..8 (1 = upright); null when missing. */
  orientation: number | null;
  /** EXIF digital zoom ratio (1 or 0 = none). Over 1 means the camera cropped the picture. */
  digitalZoom: number | null;
  /** DateTimeOriginal as "YYYY-MM-DDTHH:MM:SS" (camera local time, no zone). */
  takenAt: string | null;
  lat: number | null;
  lon: number | null;
  /** EXIF GPS altitude, metres (sign from the reference byte); its height reference isn't stated by the file. */
  gpsAltM: number | null;
  /** DJI RelativeAltitude: metres above the takeoff point (never an absolute elevation). */
  relAltM: number | null;
  /** DJI AbsoluteAltitude, metres (GPS based). */
  absAltM: number | null;
  gimbalYawDeg: number | null;
  gimbalPitchDeg: number | null;
  gimbalRollDeg: number | null;
  /** Where the position came from: DJI XMP, EXIF GPS, or nowhere. */
  positionFrom: "xmp" | "exif" | null;
}

export const EMPTY_META: PhotoMeta = {
  make: null, model: null, focalMm: null, focal35Mm: null, widthPx: 0, heightPx: 0, orientation: null, digitalZoom: null,
  takenAt: null, lat: null, lon: null, gpsAltM: null, relAltM: null, absAltM: null, gimbalYawDeg: null, gimbalPitchDeg: null,
  gimbalRollDeg: null, positionFrom: null,
};

function latin1(b: Uint8Array, start: number, end: number): string {
  let s = "";
  for (let i = start; i < end; i += 8192) s += String.fromCharCode(...b.subarray(i, Math.min(end, i + 8192)));
  return s;
}

/** A DJI XMP number written as an attribute (drone-dji:Name="+1.5") or an element. */
export function xmpValue(xmp: string, ns: string, ...names: string[]): number | null {
  for (const name of names) {
    const m = new RegExp(`${ns}:${name}\\s*=\\s*["']\\s*([+-]?[0-9.eE+-]+)\\s*["']`).exec(xmp)
      ?? new RegExp(`<${ns}:${name}>\\s*([+-]?[0-9.eE+-]+)\\s*</${ns}:${name}>`).exec(xmp);
    if (m) { const v = Number(m[1]); if (Number.isFinite(v)) return v; }
  }
  return null;
}

function xmpText(xmp: string, ns: string, name: string): string | null {
  const m = new RegExp(`${ns}:${name}\\s*=\\s*["']([^"']{1,80})["']`).exec(xmp) ?? new RegExp(`<${ns}:${name}>([^<]{1,80})</${ns}:${name}>`).exec(xmp);
  return m ? m[1].trim() || null : null;
}

interface Exif {
  make: string | null; model: string | null; orientation: number | null; time: string | null; focal: number | null;
  focal35: number | null; px: number | null; py: number | null; zoom: number | null; lat: number | null; lon: number | null; alt: number | null;
}

/** Reads the EXIF tags we use from a TIFF block (APP1 body after "Exif\0\0"). */
export function readExifBlock(b: Uint8Array, base: number, end: number): Exif {
  const out: Exif = { make: null, model: null, orientation: null, time: null, focal: null, focal35: null, px: null, py: null, zoom: null, lat: null, lon: null, alt: null };
  const len = end - base;
  if (len < 8) return out;
  const le = b[base] === 0x49 && b[base + 1] === 0x49;
  if (!le && !(b[base] === 0x4d && b[base + 1] === 0x4d)) return out;
  const u8 = (o: number) => (o < 0 || o >= len ? 0 : b[base + o]);
  const u16 = (o: number) => (o + 2 > len || o < 0 ? 0 : le ? u8(o) | (u8(o + 1) << 8) : (u8(o) << 8) | u8(o + 1));
  const u32 = (o: number) => (o + 4 > len || o < 0 ? 0 : le
    ? (u8(o) | (u8(o + 1) << 8) | (u8(o + 2) << 16)) + u8(o + 3) * 16777216
    : u8(o) * 16777216 + ((u8(o + 1) << 16) | (u8(o + 2) << 8) | u8(o + 3)));
  const sizes: Record<number, number> = { 1: 1, 2: 1, 3: 2, 4: 4, 5: 8, 7: 1, 9: 4, 10: 8 };
  type E = { tag: number; type: number; count: number; at: number };
  const entries = (ifd: number): E[] => {
    if (ifd <= 0 || ifd + 2 > len) return [];
    const n = Math.min(u16(ifd), 500), list: E[] = [];
    for (let i = 0; i < n; i++) {
      const e = ifd + 2 + i * 12;
      if (e + 12 > len) break;
      const type = u16(e + 2), count = u32(e + 4);
      list.push({ tag: u16(e), type, count, at: (sizes[type] ?? 1) * count <= 4 ? e + 8 : u32(e + 8) });
    }
    return list;
  };
  const ascii = (e: E) => {
    if (e.type !== 2 || e.at + e.count > len) return null;
    let s = "";
    for (let i = 0; i < e.count; i++) { const c = u8(e.at + i); if (!c) break; s += String.fromCharCode(c); }
    return s.trim() || null;
  };
  const rational = (at: number, signed: boolean) => {
    let n = u32(at), d = u32(at + 4);
    if (signed) { n = n | 0; d = d | 0; }
    return d ? n / d : null;
  };
  const num = (e: E, k = 0): number | null => {
    if (e.type === 3) return u16(e.at + k * 2);
    if (e.type === 4) return u32(e.at + k * 4);
    if (e.type === 9) return u32(e.at + k * 4) | 0;
    if (e.type === 5 || e.type === 10) return rational(e.at + k * 8, e.type === 10);
    if (e.type === 1 || e.type === 7) return u8(e.at + k);
    return null;
  };
  let exifIfd = 0, gpsIfd = 0;
  for (const e of entries(u32(4))) {
    if (e.tag === 0x010f) out.make = ascii(e);
    else if (e.tag === 0x0110) out.model = ascii(e);
    else if (e.tag === 0x0112) out.orientation = num(e);
    else if (e.tag === 0x8769) exifIfd = num(e) ?? 0;
    else if (e.tag === 0x8825) gpsIfd = num(e) ?? 0;
  }
  for (const e of entries(exifIfd)) {
    if (e.tag === 0x9003) out.time = ascii(e);
    else if (e.tag === 0x920a) out.focal = num(e);
    else if (e.tag === 0xa405) out.focal35 = num(e);
    else if (e.tag === 0xa002) out.px = num(e);
    else if (e.tag === 0xa003) out.py = num(e);
    else if (e.tag === 0xa404) out.zoom = num(e);
  }
  let latRef = "N", lonRef = "E", altRef = 0, lat: number | null = null, lon: number | null = null, alt: number | null = null;
  const dms = (e: E) => {
    if (e.type !== 5 || e.count < 3) return null;
    const d = num(e, 0), m = num(e, 1), s = num(e, 2);
    return d == null || m == null || s == null ? null : d + m / 60 + s / 3600;
  };
  for (const e of entries(gpsIfd)) {
    if (e.tag === 1) latRef = String.fromCharCode(u8(e.at)) || "N";
    else if (e.tag === 2) lat = dms(e);
    else if (e.tag === 3) lonRef = String.fromCharCode(u8(e.at)) || "E";
    else if (e.tag === 4) lon = dms(e);
    else if (e.tag === 5) altRef = u8(e.at);
    else if (e.tag === 6) alt = num(e);
  }
  if (lat != null && lon != null) {
    out.lat = latRef === "S" ? -lat : lat;
    out.lon = lonRef === "W" ? -lon : lon;
  }
  if (alt != null) out.alt = altRef === 1 ? -alt : alt;
  return out;
}

const exifTime = (s: string | null) => {
  const m = s ? /^(\d{4}):(\d{2}):(\d{2})[ T](\d{2}):(\d{2}):(\d{2})/.exec(s) : null;
  return m ? `${m[1]}-${m[2]}-${m[3]}T${m[4]}:${m[5]}:${m[6]}` : null;
};
const validPos = (lat: number | null, lon: number | null) =>
  lat != null && lon != null && Number.isFinite(lat) && Number.isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180 && !(lat === 0 && lon === 0);

/** Reads a photo's metadata. A file that isn't a JPEG gives EMPTY_META with size 0. */
export function readPhotoMeta(bytes: Uint8Array): PhotoMeta {
  const out: PhotoMeta = { ...EMPTY_META };
  if (bytes.length < 4 || bytes[0] !== 0xff || bytes[1] !== 0xd8) return out;
  let xmp: string | null = null, exif: Exif | null = null, sofW = 0, sofH = 0, pos = 2;
  while (pos + 4 <= bytes.length) {
    if (bytes[pos] !== 0xff) break;
    const marker = bytes[pos + 1];
    if (marker === 0xff) { pos++; continue; }
    if (marker === 0xd8 || marker === 0x01 || (marker >= 0xd0 && marker <= 0xd7)) { pos += 2; continue; }
    if (marker === 0xd9 || marker === 0xda) break;
    const seg = (bytes[pos + 2] << 8) | bytes[pos + 3];
    if (seg < 2) break;
    const start = pos + 4, end = Math.min(bytes.length, pos + 2 + seg);
    if (marker === 0xe1) {
      const head = latin1(bytes, start, Math.min(end, start + 32));
      if (head.startsWith("Exif\0\0")) exif ??= readExifBlock(bytes, start + 6, end);
      else if (head.startsWith("http://ns.adobe.com/xap/1.0/\0")) xmp ??= latin1(bytes, start + 29, end);
    } else if ((marker >= 0xc0 && marker <= 0xc3) || (marker >= 0xc5 && marker <= 0xc7) || (marker >= 0xc9 && marker <= 0xcb) || (marker >= 0xcd && marker <= 0xcf)) {
      if (!sofW && end - start >= 5) { sofH = (bytes[start + 1] << 8) | bytes[start + 2]; sofW = (bytes[start + 3] << 8) | bytes[start + 4]; }
    }
    pos = end;
  }
  if (exif) {
    out.make = exif.make; out.model = exif.model;
    out.orientation = exif.orientation && exif.orientation >= 1 && exif.orientation <= 8 ? exif.orientation : null;
    out.takenAt = exifTime(exif.time);
    out.focalMm = exif.focal && exif.focal > 0 ? exif.focal : null;
    out.focal35Mm = exif.focal35 && exif.focal35 > 0 ? exif.focal35 : null;
    out.digitalZoom = exif.zoom;
    if (validPos(exif.lat, exif.lon)) { out.lat = exif.lat; out.lon = exif.lon; out.positionFrom = "exif"; }
    out.gpsAltM = exif.alt;
  }
  out.widthPx = sofW || exif?.px || 0;
  out.heightPx = sofH || exif?.py || 0;
  if (xmp) {
    const lat = xmpValue(xmp, "drone-dji", "GpsLatitude", "GpsLatitudeDegree");
    const lon = xmpValue(xmp, "drone-dji", "GpsLongitude", "GpsLongtitude", "GpsLongitudeDegree");
    if (validPos(lat, lon)) { out.lat = lat; out.lon = lon; out.positionFrom = "xmp"; }
    out.relAltM = xmpValue(xmp, "drone-dji", "RelativeAltitude");
    out.absAltM = xmpValue(xmp, "drone-dji", "AbsoluteAltitude");
    out.gimbalYawDeg = xmpValue(xmp, "drone-dji", "GimbalYawDegree");
    out.gimbalPitchDeg = xmpValue(xmp, "drone-dji", "GimbalPitchDegree");
    out.gimbalRollDeg = xmpValue(xmp, "drone-dji", "GimbalRollDegree");
    out.make ??= xmpText(xmp, "tiff", "Make");
    out.model ??= xmpText(xmp, "tiff", "Model");
  }
  return out;
}

/** Same optics: make, model, focal length and image size. Photos from different optics are processed as separate groups. */
export function opticsKey(m: PhotoMeta): string {
  const f = m.focalMm != null ? m.focalMm.toFixed(2) : "?";
  const [w, h] = m.widthPx >= m.heightPx ? [m.widthPx, m.heightPx] : [m.heightPx, m.widthPx];
  return `${m.make ?? "?"}|${m.model ?? "?"}|${f}mm|${w}x${h}`;
}

/** Plain label for an optics group: "DJI FC3170, 4.5 mm, 4000 x 3000". */
export function opticsLabel(m: PhotoMeta): string {
  const cam = [m.make, m.model].filter(Boolean).join(" ") || "Unknown camera";
  const f = m.focalMm != null ? `, ${m.focalMm.toFixed(1)} mm` : "";
  const size = m.widthPx && m.heightPx ? `, ${m.widthPx} x ${m.heightPx}` : "";
  return `${cam}${f}${size}`;
}
