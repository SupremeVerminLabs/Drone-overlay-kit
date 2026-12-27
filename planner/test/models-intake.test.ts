import { describe, expect, it } from "vitest";
import { buildJpeg } from "./modelsFixtures";
import { opticsKey, readPhotoMeta } from "../src/core/models/photoMeta";
import { blurScore, flagBlurry, laplacianVariance, shrinkGray } from "../src/core/models/blur";
import { cameraPositions, flagPhotos, intakeBlockers, intakeWarnings, isIncluded, summarize, togglePhoto, type IntakePhoto } from "../src/core/models/intake";

const DJI = { make: "DJI", model: "FC3170", time: "2026:12:27 10:04:05", focal: 4.5, focal35: 24, w: 4000, h: 3000, orientation: 1 };

describe("photo metadata (EXIF + DJI XMP)", () => {
  it("reads camera, focal lengths, size, orientation, time and EXIF GPS", () => {
    const m = readPhotoMeta(buildJpeg({ ...DJI, gps: { lat: 38.9071, lon: -120.8384, alt: 812.5 } }));
    expect(m.make).toBe("DJI");
    expect(m.model).toBe("FC3170");
    expect(m.focalMm).toBeCloseTo(4.5, 3);
    expect(m.focal35Mm).toBe(24);
    expect([m.widthPx, m.heightPx]).toEqual([4000, 3000]);
    expect(m.orientation).toBe(1);
    expect(m.takenAt).toBe("2026-12-27T10:04:05");
    expect(m.lat).toBeCloseTo(38.9071, 4);
    expect(m.lon).toBeCloseTo(-120.8384, 4);
    expect(m.gpsAltM).toBeCloseTo(812.5, 2);
    expect(m.positionFrom).toBe("exif");
    expect(m.relAltM).toBeNull();
  });

  it("prefers DJI XMP position and reads relative/absolute altitude and gimbal angles", () => {
    const m = readPhotoMeta(buildJpeg({ ...DJI, gps: { lat: 10, lon: 10 }, xmp: { GpsLatitude: 38.9, GpsLongitude: -120.83, RelativeAltitude: 60.2, AbsoluteAltitude: 870.1, GimbalYawDegree: -12.5, GimbalPitchDegree: -90, GimbalRollDegree: 0 } }));
    expect(m.positionFrom).toBe("xmp");
    expect(m.lat).toBeCloseTo(38.9, 6);
    expect(m.lon).toBeCloseTo(-120.83, 6);
    expect(m.relAltM).toBeCloseTo(60.2, 6);
    expect(m.absAltM).toBeCloseTo(870.1, 6);
    expect(m.gimbalYawDeg).toBe(-12.5);
    expect(m.gimbalPitchDeg).toBe(-90);
  });

  it("reads southern/western EXIF GPS signs, a below-sea-level altitude, and digital zoom", () => {
    const m = readPhotoMeta(buildJpeg({ ...DJI, zoom: 2, gps: { lat: -33.5, lon: 151.25, alt: -3 } }));
    expect(m.lat).toBeCloseTo(-33.5, 4);
    expect(m.lon).toBeCloseTo(151.25, 4);
    expect(m.gpsAltM).toBeCloseTo(-3, 3);
    expect(m.digitalZoom).toBe(2);
  });

  it("copes with no EXIF and with files that aren't JPEGs", () => {
    const m = readPhotoMeta(buildJpeg({ noExif: true, w: 640, h: 480 }));
    expect([m.widthPx, m.heightPx]).toEqual([640, 480]);
    expect(m.lat).toBeNull();
    expect(readPhotoMeta(new Uint8Array([1, 2, 3, 4, 5])).widthPx).toBe(0);
  });

  it("groups optics by camera, focal length and size (orientation ignored)", () => {
    const a = readPhotoMeta(buildJpeg(DJI)), b = readPhotoMeta(buildJpeg({ ...DJI, w: 3000, h: 4000 })), c = readPhotoMeta(buildJpeg({ ...DJI, focal: 6.7 }));
    expect(opticsKey(a)).toBe(opticsKey(b));
    expect(opticsKey(a)).not.toBe(opticsKey(c));
  });
});

/** A grey test picture as RGBA: a checkerboard (sharp) optionally box-blurred. */
function picture(w: number, h: number, blurRadius: number): Uint8Array {
  const g = new Float32Array(w * h);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) g[y * w + x] = ((x >> 3) + (y >> 3)) % 2 ? 230 : 25;
  let src = g;
  for (let pass = 0; pass < blurRadius; pass++) {
    const out = new Float32Array(w * h);
    for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
      let s = 0, n = 0;
      for (let dy = -1; dy <= 1; dy++) for (let dx = -1; dx <= 1; dx++) { const xx = x + dx, yy = y + dy; if (xx >= 0 && yy >= 0 && xx < w && yy < h) { s += src[yy * w + xx]; n++; } }
      out[y * w + x] = s / n;
    }
    src = out;
  }
  const rgba = new Uint8Array(w * h * 4);
  for (let i = 0; i < w * h; i++) rgba.set([src[i], src[i], src[i], 255], i * 4);
  return rgba;
}

describe("blur score", () => {
  it("is high for a sharp picture and much lower once blurred", () => {
    const sharp = blurScore(picture(128, 96, 0), 128, 96);
    const soft = blurScore(picture(128, 96, 4), 128, 96);
    expect(sharp).toBeGreaterThan(soft * 5);
    expect(laplacianVariance(new Float32Array(9).fill(100), 3, 3)).toBe(0);
  });

  it("shrinks big pictures before scoring", () => {
    const s = shrinkGray(new Float32Array(2000 * 1000), 2000, 1000, 512);
    expect(Math.max(s.w, s.h)).toBeLessThanOrEqual(512);
  });

  it("flags photos well under their group's median, and uses a floor in tiny groups", () => {
    expect(flagBlurry([100, 110, 95, 105, 20, null])).toEqual([false, false, false, false, true, false]);
    expect(flagBlurry([100, 5])).toEqual([false, true]);
  });
});

const photo = (index: number, sha: string, over: Partial<IntakePhoto> = {}, spec = {}): IntakePhoto => ({
  index, name: `DJI_${index}.JPG`, bytes: 1000, sha256: sha, meta: readPhotoMeta(buildJpeg({ ...DJI, gps: { lat: 38.9 + index * 1e-4, lon: -120.8 }, ...spec })), blur: 100, auto: null, duplicateOf: null, manual: null, ...over,
});

describe("photo intake", () => {
  it("flags duplicates by hash, blur within a group and unreadable files; exclusions are reversible", () => {
    const list = flagPhotos([photo(0, "a"), photo(1, "b"), photo(2, "a"), photo(3, "c", { blur: 10 }), photo(4, "d"), photo(5, "e"), { ...photo(6, "f"), meta: readPhotoMeta(new Uint8Array(4)) }]);
    expect(list.map((p) => p.auto)).toEqual([null, null, "duplicate", "blurry", null, null, "unreadable"]);
    expect(list[2].duplicateOf).toBe(0);
    expect(list.filter(isIncluded).length).toBe(4);
    togglePhoto(list[3]);
    expect(isIncluded(list[3])).toBe(true);
    expect(list[3].manual).toBe("include");
    togglePhoto(list[3]);
    expect(isIncluded(list[3])).toBe(false);
    expect(list[3].manual).toBeNull();
    togglePhoto(list[0]);
    expect(isIncluded(list[0])).toBe(false);
    togglePhoto(list[6]);
    expect(isIncluded(list[6])).toBe(false);
    const s = summarize(list);
    expect(s).toMatchObject({ total: 7, duplicates: 1, blurry: 1, unreadable: 1, leftOut: 1, included: 3, withGps: 3 });
  });

  it("separates camera groups, notices crops and missing GPS, and blocks tiny jobs", () => {
    const list = flagPhotos([
      photo(0, "a"), photo(1, "b"), photo(2, "c"), photo(3, "d"), photo(4, "e"),
      photo(5, "f", {}, { w: 1920, h: 1080 }), photo(6, "g", {}, { gps: undefined }),
    ]);
    const s = summarize(list);
    expect(s.groups.length).toBe(2);
    expect(s.cropChanged).toBe(true);
    expect(s.withoutGps).toBe(1);
    expect(intakeWarnings(s).join(" ")).toMatch(/2 different cameras/);
    expect(intakeWarnings(s).join(" ")).toMatch(/no GPS position/);
    expect(intakeBlockers(s)).toEqual([]);
    expect(intakeBlockers(summarize(list.slice(0, 2)))[0]).toMatch(/Only 2 photos/);
  });

  it("places cameras in metres around their middle", () => {
    const pos = cameraPositions([photo(0, "a"), photo(1, "b")]);
    expect(pos.length).toBe(2);
    expect(Math.abs(pos[0].y - pos[1].y)).toBeCloseTo(11.1, 0);
  });
});
