import { describe, expect, it } from "vitest";
import { photoPoseFromJpeg } from "../src/core/photoPose";

// Builds a minimal JPEG: SOI, APP1 EXIF (TIFF with Model, ExifIFD: DateTimeOriginal, PixelX/Y, FocalLengthIn35mmFilm),
// APP1 XMP, SOF0, SOS, EOI. No real photo needed.
type Tag = { tag: number; type: number; count: number; value: number[] | string };

function tiff(le: boolean, ifd0: Tag[], exif: Tag[]): number[] {
  const out: number[] = [];
  const u16 = (v: number) => (le ? [v & 255, v >> 8] : [v >> 8, v & 255]);
  const u32 = (v: number) => (le ? [v & 255, (v >> 8) & 255, (v >> 16) & 255, v >>> 24] : [v >>> 24, (v >> 16) & 255, (v >> 8) & 255, v & 255]);
  out.push(...(le ? [0x49, 0x49] : [0x4d, 0x4d]), ...u16(42), ...u32(8));
  // Layout: IFD0 at 8, then its data, then Exif IFD, then its data.
  const write = (tags: Tag[], at: number): { bytes: number[]; size: number } => {
    const head: number[] = [...u16(tags.length)];
    const data: number[] = [];
    let dataAt = at + 2 + tags.length * 12 + 4;
    for (const t of tags) {
      const raw: number[] = typeof t.value === "string"
        ? [...t.value].map((c) => c.charCodeAt(0)).concat([0])
        : t.type === 3 ? t.value.flatMap(u16) : t.value.flatMap(u32);
      const count = typeof t.value === "string" ? raw.length : t.count;
      head.push(...u16(t.tag), ...u16(t.type), ...u32(count));
      if (raw.length <= 4) head.push(...raw, ...Array(4 - raw.length).fill(0));
      else { head.push(...u32(dataAt)); data.push(...raw); dataAt += raw.length; }
    }
    head.push(...u32(0));
    return { bytes: [...head, ...data], size: head.length + data.length };
  };
  const ifd0Len = 2 + (ifd0.length + 1) * 12 + 4 + ifd0.filter((t) => typeof t.value === "string").reduce((s, t) => s + (t.value as string).length + 1, 0);
  const exifAt = 8 + ifd0Len;
  const a = write([...ifd0, { tag: 0x8769, type: 4, count: 1, value: [exifAt] }], 8);
  const b = write(exif, exifAt);
  out.push(...a.bytes, ...b.bytes);
  return out;
}

function segment(marker: number, body: number[]): number[] {
  const len = body.length + 2;
  return [0xff, marker, len >> 8, len & 255, ...body];
}

function jpeg(opts: { xmp?: string; le?: boolean; withSof?: boolean; exif?: boolean } = {}): Uint8Array {
  const xmp = opts.xmp ?? `<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF><rdf:Description
    drone-dji:AbsoluteAltitude="+312.45" drone-dji:RelativeAltitude="+80.10"
    drone-dji:GpsLatitude="38.90512345" drone-dji:GpsLongtitude="-120.83801234"
    drone-dji:GimbalRollDegree="+0.00" drone-dji:GimbalYawDegree="+0.40" drone-dji:GimbalPitchDegree="-90.00"
    drone-dji:FlightYawDegree="+1.20"/></rdf:RDF></x:xmpmeta>`;
  const bytes: number[] = [0xff, 0xd8];
  if (opts.exif !== false) {
    const t = tiff(opts.le ?? true,
      [{ tag: 0x0110, type: 2, count: 0, value: "FC3170" }],
      [
        { tag: 0x9003, type: 2, count: 0, value: "2026:12:27 10:04:05" },
        { tag: 0xa002, type: 4, count: 1, value: [4000] },
        { tag: 0xa003, type: 4, count: 1, value: [3000] },
        { tag: 0xa405, type: 3, count: 1, value: [24] },
      ]);
    bytes.push(...segment(0xe1, [..."Exif\0\0"].map((c) => c.charCodeAt(0)).concat(t)));
  }
  bytes.push(...segment(0xe1, [..."http://ns.adobe.com/xap/1.0/\0" + xmp].map((c) => c.charCodeAt(0))));
  if (opts.withSof !== false) bytes.push(...segment(0xc0, [8, 3000 >> 8, 3000 & 255, 4000 >> 8, 4000 & 255, 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1]));
  bytes.push(0xff, 0xda, 0, 2, 0x12, 0x34, 0xff, 0xd9);
  return new Uint8Array(bytes);
}

describe("photoPoseFromJpeg", () => {
  it("reads DJI XMP attributes (with the GpsLongtitude spelling) and EXIF", () => {
    const p = photoPoseFromJpeg(jpeg());
    expect(p).not.toBeNull();
    expect(p!.lat).toBeCloseTo(38.90512345, 8);
    expect(p!.lon).toBeCloseTo(-120.83801234, 8);
    expect(p!.relAltM).toBeCloseTo(80.1, 6);
    expect(p!.absAltM).toBeCloseTo(312.45, 6);
    expect(p!.gimbalYawDeg).toBeCloseTo(0.4, 6);
    expect(p!.gimbalPitchDeg).toBeCloseTo(-90, 6);
    expect(p!.flightYawDeg).toBeCloseTo(1.2, 6);
    expect(p!.model).toBe("FC3170");
    expect(p!.takenAt).toBe("2026-12-27T10:04:05");
    expect(p!.widthPx).toBe(4000);
    expect(p!.heightPx).toBe(3000);
    // 24 mm equivalent on a 4000 x 3000 image: 24 * 5000 / 43.27.
    expect(p!.fxPx!).toBeCloseTo((24 * 5000) / 43.27, 3);
  });

  it("reads big-endian EXIF and XMP written as elements", () => {
    const xmp = `<x:xmpmeta><rdf:RDF><rdf:Description><drone-dji:GpsLatitude>+38.5</drone-dji:GpsLatitude>
      <drone-dji:GpsLongitude>-120.25</drone-dji:GpsLongitude><drone-dji:RelativeAltitude>+60.0</drone-dji:RelativeAltitude>
      <drone-dji:GimbalYawDegree>-179.9</drone-dji:GimbalYawDegree><drone-dji:GimbalPitchDegree>-89.9</drone-dji:GimbalPitchDegree>
      </rdf:Description></rdf:RDF></x:xmpmeta>`;
    const p = photoPoseFromJpeg(jpeg({ xmp, le: false }));
    expect(p!.lat).toBe(38.5);
    expect(p!.lon).toBe(-120.25);
    expect(p!.relAltM).toBe(60);
    expect(p!.gimbalYawDeg).toBeCloseTo(-179.9, 6);
    expect(p!.absAltM).toBeNull();
    expect(p!.flightYawDeg).toBeNull();
    expect(p!.model).toBe("FC3170");
    expect(p!.fxPx).not.toBeNull();
  });

  it("falls back to the EXIF size without a frame header, and leaves fx null without a 35 mm focal length", () => {
    const p = photoPoseFromJpeg(jpeg({ withSof: false }));
    expect(p!.widthPx).toBe(4000);
    const q = photoPoseFromJpeg(jpeg({ exif: false }));
    expect(q!.widthPx).toBe(4000);
    expect(q!.fxPx).toBeNull();
    expect(q!.takenAt).toBeNull();
    expect(q!.model).toBeNull();
  });

  it("returns null without position or relative altitude, or for non-JPEG bytes", () => {
    expect(photoPoseFromJpeg(jpeg({ xmp: `<x:xmpmeta drone-dji:GpsLatitude="1.5" drone-dji:GpsLongitude="2.5"/>` }))).toBeNull();
    expect(photoPoseFromJpeg(jpeg({ xmp: `<x:xmpmeta drone-dji:RelativeAltitude="+10" drone-dji:GpsLongitude="2.5"/>` }))).toBeNull();
    expect(photoPoseFromJpeg(new Uint8Array([1, 2, 3, 4]))).toBeNull();
    expect(photoPoseFromJpeg(new Uint8Array([0xff, 0xd8, 0xff, 0xd9]))).toBeNull();
  });

  it("marks missing gimbal angles as NaN", () => {
    const p = photoPoseFromJpeg(jpeg({ xmp: `<x:xmpmeta drone-dji:RelativeAltitude="+10" drone-dji:GpsLatitude="1.5" drone-dji:GpsLongitude="2.5"/>` }));
    expect(Number.isNaN(p!.gimbalPitchDeg)).toBe(true);
    expect(Number.isNaN(p!.gimbalYawDeg)).toBe(true);
  });
});
