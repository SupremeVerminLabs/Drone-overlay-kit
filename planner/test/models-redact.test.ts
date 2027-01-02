import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { blurredName, coverBoxes, decodeCenterFace, decodePlates, metadataForCopy, nms, tiles, tileTensor, toPicture, withMetadata, type Box } from "../src/core/models/redact";
import { buildJpeg } from "./modelsFixtures";

const box = (x1: number, y1: number, x2: number, y2: number, score = 0.9, kind: Box["kind"] = "face"): Box => ({ x1, y1, x2, y2, score, kind });

describe("blurring faces and number plates", () => {
  it("cuts a photo into overlapping tiles that cover it", () => {
    const t = tiles(4000, 3000, 1024, 128);
    expect(t.length).toBe(5 * 4);
    expect(t[0]).toEqual({ x: 0, y: 0, w: 1024, h: 1024 });
    expect(Math.max(...t.map((x) => x.x + x.w))).toBe(4000);
    expect(Math.max(...t.map((x) => x.y + x.h))).toBe(3000);
    expect(tiles(300, 200, 1024, 128)).toEqual([{ x: 0, y: 0, w: 300, h: 200 }]);
  });

  it("builds a channel-first tensor, scaled and padded", () => {
    const rgba = new Uint8Array([10, 20, 30, 255, 40, 50, 60, 255]); // 2 x 1
    const t = tileTensor(rgba, 2, { x: 0, y: 0, w: 2, h: 1 }, 4, 2, 2, 255, 114);
    expect(t.length).toBe(3 * 8);
    expect(t[0]).toBeCloseTo(10 / 255); expect(t[2]).toBeCloseTo(40 / 255); // red row, scaled 2x
    expect(t[8]).toBeCloseTo(20 / 255); // green plane
    expect(t[4]).toBeCloseTo(10 / 255); // second row from the same picture row
    const pad = tileTensor(rgba, 2, { x: 0, y: 0, w: 2, h: 1 }, 4, 4, 1, 255, 114);
    expect(pad[3 * 4]).toBeCloseTo(114 / 255);
  });

  it("reads CenterFace's maps into a face box", () => {
    const gh = 4, gw = 4, heat = new Float32Array(16), scale = new Float32Array(32), off = new Float32Array(32);
    heat[1 * 4 + 2] = 0.8; // row 1, column 2
    scale[1 * 4 + 2] = Math.log(5); scale[16 + 1 * 4 + 2] = Math.log(3); // 20 px tall, 12 px wide
    const [b] = decodeCenterFace(heat, scale, off, gh, gw, 16, 16);
    expect(b.kind).toBe("face");
    [4, 0, 16, 16].forEach((v, i) => expect([b.x1, b.y1, b.x2, b.y2][i]).toBeCloseTo(v, 4)); // centre (10, 6), clipped to the tile
    expect(decodeCenterFace(new Float32Array(16), scale, off, gh, gw, 16, 16)).toEqual([]);
  });

  it("reads the plate model's rows and moves boxes back onto the photo", () => {
    const rows = Float32Array.from([0, 10, 20, 50, 30, 0, 0.9, 0, 1, 1, 2, 2, 0, 0.1]);
    const p = decodePlates(rows);
    expect(p).toHaveLength(1);
    expect(toPicture(p, { x: 640, y: 100, w: 640, h: 640 }, 0.6)[0]).toMatchObject({ x1: 640 + 10 / 0.6, y1: 100 + 20 / 0.6, kind: "plate" });
  });

  it("keeps one of two boxes found twice where tiles overlap", () => {
    const kept = nms([box(0, 0, 10, 10, 0.5), box(1, 1, 11, 11, 0.9), box(50, 50, 60, 60), box(52, 52, 55, 55, 0.95), box(0, 0, 10, 10, 0.5, "plate")], 0.3);
    // The 0.95 box inside the 50-60 box wins and the bigger one is kept too (it isn't inside a better box).
    expect(kept.map((b) => `${b.kind} ${b.x1}`).sort()).toEqual(["face 1", "face 50", "face 52", "plate 0"]);
  });

  it("covers a box (and a margin) with flat blocks and leaves the rest", () => {
    const w = 40, h = 40, rgba = new Uint8Array(w * h * 4);
    for (let i = 0; i < w * h; i++) rgba.set([(i * 37) % 256, (i * 91) % 256, (i * 13) % 256, 255], i * 4);
    const before = rgba.slice();
    coverBoxes(rgba, w, h, [box(10, 10, 30, 30)]);
    const px = (x: number, y: number) => Array.from(rgba.subarray((y * w + x) * 4, (y * w + x) * 4 + 3));
    expect(px(0, 0)).toEqual(Array.from(before.subarray(0, 3))); // outside the margin: untouched
    expect(px(10, 10)).toEqual(px(11, 11)); // inside: one flat block
    expect(px(10, 10)).not.toEqual(Array.from(before.subarray((10 * w + 10) * 4, (10 * w + 10) * 4 + 3)));
  });

  it("carries EXIF and XMP over to the copy, without EXIF's preview picture", () => {
    const src = buildJpeg({ make: "DJI", model: "FC3170", gps: { lat: 38.9, lon: -120.8 }, xmp: { RelativeAltitude: 60 } });
    const blocks = metadataForCopy(src);
    expect(blocks.length).toBeGreaterThan(0);
    const fake = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0, 4, 0, 0, 0xff, 0xda, 1, 2, 0xff, 0xd9]);
    const out = withMetadata(fake, blocks);
    expect([out[0], out[1], out[2], out[3]]).toEqual([0xff, 0xd8, 0xff, 0xe1]); // EXIF first, the encoder's JFIF dropped
    expect(out.length).toBe(2 + blocks.reduce((s, b) => s + b.length, 0) + fake.length - 8);
    expect(String.fromCharCode(...out.subarray(6, 10))).toBe("Exif");
    expect(withMetadata(fake, [])).toBe(fake);
    expect(blurredName("DJI_0001.JPG")).toBe("DJI_0001-blurred.jpg");
  });

  it("blanks and unlinks an EXIF preview picture", () => {
    // Minimal EXIF: IFD0 with no entries pointing at IFD1, which holds a 4-byte "preview".
    const tiff = new Uint8Array([0x49, 0x49, 42, 0, 8, 0, 0, 0, /* IFD0 */ 0, 0, 14, 0, 0, 0, /* IFD1 */ 2, 0,
      0x01, 0x02, 4, 0, 1, 0, 0, 0, 44, 0, 0, 0, /* JPEGInterchangeFormat = 44 */
      0x02, 0x02, 4, 0, 1, 0, 0, 0, 4, 0, 0, 0, /* length 4 */ 0, 0, 0, 0, /* next */ 0xaa, 0xbb, 0xcc, 0xdd]);
    const payload = new Uint8Array([...new TextEncoder().encode("Exif\0\0"), ...tiff]);
    const seg = new Uint8Array([0xff, 0xe1, (payload.length + 2) >> 8, (payload.length + 2) & 255, ...payload]);
    const jpeg = new Uint8Array([0xff, 0xd8, ...seg, 0xff, 0xda, 0, 2]);
    const [out] = metadataForCopy(jpeg);
    const t = 10;
    expect(Array.from(out.subarray(t + 44, t + 48))).toEqual([0, 0, 0, 0]);
    expect(new DataView(out.buffer, out.byteOffset).getUint32(t + 10, true)).toBe(0); // IFD0 no longer links to IFD1
    expect(Array.from(jpeg.subarray(2 + t + 44, 2 + t + 48))).toEqual([0xaa, 0xbb, 0xcc, 0xdd]); // the original is left alone
  });

  it("leaves GPS and camera details out of the copies unless asked", () => {
    const pane = readFileSync(new URL("../src/ui/models/redact.ts", import.meta.url), "utf8");
    expect(pane).toContain("private keepMeta = false;");
    expect(pane).toContain("this.keepMeta ? withMetadata(r.jpeg, metadataForCopy(bytes)) : r.jpeg");
  });
});
