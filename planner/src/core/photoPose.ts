// Where and how a DJI photo was taken, read from the JPEG itself: the XMP packet DJI writes (position, height above the
// takeoff point, gimbal and drone angles) and the EXIF block (camera model, time, image size, 35 mm-equivalent focal
// length; the plain focal length alone isn't enough without the sensor size, so it isn't used).
// Pure TypeScript, no DOM; reads only the bytes up to the start of the image data.

export interface PhotoPose {
  lat: number;
  lon: number;
  /** Height above the takeoff point, metres (DJI RelativeAltitude, from the barometer). */
  relAltM: number;
  /** DJI AbsoluteAltitude, metres (GPS based, often off by tens of metres), or null. */
  absAltM: number | null;
  /** Compass direction the gimbal faces (for a nadir photo: the direction the top of the photo faces). NaN if missing. */
  gimbalYawDeg: number;
  /** Gimbal tilt, -90 = straight down. NaN if missing. */
  gimbalPitchDeg: number;
  flightYawDeg: number | null;
  /** EXIF DateTimeOriginal as "YYYY-MM-DDTHH:MM:SS" (camera local time, no zone), or null. */
  takenAt: string | null;
  /** Image size in pixels (JPEG frame size, else EXIF PixelX/YDimension; 0 when neither is there). */
  widthPx: number;
  heightPx: number;
  /** Focal length in pixels for this image size, from the 35 mm-equivalent focal length; null when not derivable. */
  fxPx: number | null;
  model: string | null;
}

/** Diagonal of a 35 mm film frame (36 x 24 mm), millimetres. */
const FILM_DIAGONAL_MM = 43.27;

function latin1(bytes: Uint8Array, start: number, end: number): string {
  let s = "";
  for (let i = start; i < end; i += 8192) s += String.fromCharCode(...bytes.subarray(i, Math.min(end, i + 8192)));
  return s;
}

/** A drone-dji value, written as an attribute (drone-dji:Name="+1.5") or an element (<drone-dji:Name>+1.5</...>). */
function xmpNumber(xmp: string, ...names: string[]): number | null {
  for (const name of names) {
    const m = new RegExp(`drone-dji:${name}\\s*=\\s*["']\\s*([+-]?[0-9.eE+-]+)\\s*["']`).exec(xmp)
      ?? new RegExp(`<drone-dji:${name}>\\s*([+-]?[0-9.eE+-]+)\\s*</drone-dji:${name}>`).exec(xmp);
    if (m) {
      const v = Number(m[1]);
      if (Number.isFinite(v)) return v;
    }
  }
  return null;
}

interface Exif {
  model: string | null;
  dateTimeOriginal: string | null;
  pixelX: number | null;
  pixelY: number | null;
  focal35: number | null;
}

/** Reads the few EXIF tags needed from a TIFF block (the APP1 body after "Exif\0\0"). Never throws on bad data. */
function readExif(b: Uint8Array, base: number, end: number): Exif {
  const out: Exif = { model: null, dateTimeOriginal: null, pixelX: null, pixelY: null, focal35: null };
  if (end - base < 8) return out;
  const le = b[base] === 0x49 && b[base + 1] === 0x49;
  if (!le && !(b[base] === 0x4d && b[base + 1] === 0x4d)) return out;
  const u16 = (o: number) => (o + 2 > end - base ? 0 : le ? b[base + o] | (b[base + o + 1] << 8) : (b[base + o] << 8) | b[base + o + 1]);
  const u32 = (o: number) => (o + 4 > end - base ? 0 : le
    ? (b[base + o] | (b[base + o + 1] << 8) | (b[base + o + 2] << 16)) + b[base + o + 3] * 16777216
    : b[base + o] * 16777216 + ((b[base + o + 1] << 16) | (b[base + o + 2] << 8) | b[base + o + 3]));
  const sizes: Record<number, number> = { 1: 1, 2: 1, 3: 2, 4: 4, 5: 8, 7: 1, 9: 4, 10: 8 };
  const entries = (ifd: number): Array<{ tag: number; type: number; count: number; at: number }> => {
    if (ifd <= 0 || ifd + 2 > end - base) return [];
    const n = Math.min(u16(ifd), 500);
    const list = [];
    for (let i = 0; i < n; i++) {
      const e = ifd + 2 + i * 12;
      if (e + 12 > end - base) break;
      const type = u16(e + 2), count = u32(e + 4);
      const bytes = (sizes[type] ?? 1) * count;
      list.push({ tag: u16(e), type, count, at: bytes <= 4 ? e + 8 : u32(e + 8) });
    }
    return list;
  };
  const ascii = (at: number, count: number) => {
    if (at < 0 || at + count > end - base) return null;
    let s = "";
    for (let i = 0; i < count; i++) { const c = b[base + at + i]; if (!c) break; s += String.fromCharCode(c); }
    return s.trim() || null;
  };
  const num = (e: { type: number; at: number }) => {
    if (e.type === 3) return u16(e.at);
    if (e.type === 4) return u32(e.at);
    if (e.type === 5) { const d = u32(e.at + 4); return d ? u32(e.at) / d : null; }
    return null;
  };
  let exifIfd = 0;
  for (const e of entries(u32(4))) {
    if (e.tag === 0x0110 && e.type === 2) out.model = ascii(e.at, e.count);
    if (e.tag === 0x8769) exifIfd = num(e) ?? 0;
  }
  for (const e of entries(exifIfd)) {
    if (e.tag === 0x9003 && e.type === 2) out.dateTimeOriginal = ascii(e.at, e.count);
    else if (e.tag === 0xa002) out.pixelX = num(e);
    else if (e.tag === 0xa003) out.pixelY = num(e);
    else if (e.tag === 0xa405) out.focal35 = num(e);
  }
  return out;
}

/** "2026:12:27 10:04:05" -> "2026-12-27T10:04:05". */
function exifTime(s: string | null): string | null {
  const m = s ? /^(\d{4}):(\d{2}):(\d{2})[ T](\d{2}):(\d{2}):(\d{2})/.exec(s) : null;
  return m ? `${m[1]}-${m[2]}-${m[3]}T${m[4]}:${m[5]}:${m[6]}` : null;
}

/**
 * Reads a DJI photo's pose. Returns null when the file isn't a JPEG or the position or the height above the takeoff
 * point is missing. Angles that are missing come back as NaN (gimbal) or null (drone yaw).
 */
export function photoPoseFromJpeg(bytes: Uint8Array): PhotoPose | null {
  if (bytes.length < 4 || bytes[0] !== 0xff || bytes[1] !== 0xd8) return null;
  let xmp: string | null = null;
  let exif: Exif | null = null;
  let sofW = 0, sofH = 0;
  let pos = 2;
  while (pos + 4 <= bytes.length) {
    if (bytes[pos] !== 0xff) break;
    const marker = bytes[pos + 1];
    if (marker === 0xff) { pos++; continue; }
    if (marker === 0xd8 || marker === 0x01 || (marker >= 0xd0 && marker <= 0xd7)) { pos += 2; continue; }
    if (marker === 0xd9 || marker === 0xda) break;
    const len = (bytes[pos + 2] << 8) | bytes[pos + 3];
    if (len < 2) break;
    const start = pos + 4, end = Math.min(bytes.length, pos + 2 + len);
    if (marker === 0xe1) {
      const head = latin1(bytes, start, Math.min(end, start + 40));
      if (head.startsWith("Exif\0\0")) exif ??= readExif(bytes, start + 6, end);
      else if (head.startsWith("http://ns.adobe.com/xap/1.0/\0")) xmp ??= latin1(bytes, start + 29, end);
    } else if ((marker >= 0xc0 && marker <= 0xc3) || (marker >= 0xc5 && marker <= 0xc7) || (marker >= 0xc9 && marker <= 0xcb) || (marker >= 0xcd && marker <= 0xcf)) {
      if (!sofW && end - start >= 5) { sofH = (bytes[start + 1] << 8) | bytes[start + 2]; sofW = (bytes[start + 3] << 8) | bytes[start + 4]; }
    }
    pos = end;
  }
  // Some tools move the XMP packet; look for it in the header bytes as a fallback.
  if (!xmp) {
    const text = latin1(bytes, 0, Math.min(bytes.length, pos, 1 << 20));
    const i = text.indexOf("<x:xmpmeta");
    const j = i >= 0 ? text.indexOf("</x:xmpmeta>", i) : -1;
    if (i >= 0) xmp = text.slice(i, j >= 0 ? j + 12 : undefined);
  }
  if (!xmp) return null;
  const lat = xmpNumber(xmp, "GpsLatitude", "GpsLatitudeDegree");
  const lon = xmpNumber(xmp, "GpsLongitude", "GpsLongtitude", "GpsLongitudeDegree");
  const relAltM = xmpNumber(xmp, "RelativeAltitude");
  if (lat == null || lon == null || relAltM == null || Math.abs(lat) > 90 || Math.abs(lon) > 180 || (lat === 0 && lon === 0)) return null;
  const widthPx = sofW || exif?.pixelX || 0, heightPx = sofH || exif?.pixelY || 0;
  const f35 = exif?.focal35 ?? null;
  const fxPx = f35 && f35 > 0 && widthPx > 0 && heightPx > 0 ? (f35 * Math.hypot(widthPx, heightPx)) / FILM_DIAGONAL_MM : null;
  return {
    lat, lon, relAltM,
    absAltM: xmpNumber(xmp, "AbsoluteAltitude"),
    gimbalYawDeg: xmpNumber(xmp, "GimbalYawDegree") ?? NaN,
    gimbalPitchDeg: xmpNumber(xmp, "GimbalPitchDegree") ?? NaN,
    flightYawDeg: xmpNumber(xmp, "FlightYawDegree"),
    takenAt: exifTime(exif?.dateTimeOriginal ?? null),
    widthPx, heightPx, fxPx,
    model: exif?.model ?? null,
  };
}
