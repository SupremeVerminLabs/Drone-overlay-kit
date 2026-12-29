// Blurring faces and number plates before photos or a map are shared. Pure, no DOM, no model runtime: this file
// cuts a picture into tiles for the two detectors, reads their outputs back into boxes, merges boxes found twice where
// tiles overlap, and covers each box with coarse blocks. The detectors run in ui/models/redactWorker.ts:
//  - faces: CenterFace (MIT, Star-Clouds/CenterFace, as shipped by ORB-HD/deface), any size divisible by 32;
//  - plates: open-image-models' yolo-v9-t-384-license-plates-end2end (MIT, ankandrew), 384 x 384, letterboxed.
// Both were trained on street-level pictures, so they find faces and plates seen from low and to the side much better
// than from straight above, and they miss some. The UI says so every time.

export interface Box { x1: number; y1: number; x2: number; y2: number; score: number; kind: "face" | "plate" }
export interface Tile { x: number; y: number; w: number; h: number }

export const FACE_TILE = 1024;
export const PLATE_INPUT = 384;
/** Plates are found on 640 px tiles shrunk to the model's 384 px. */
export const PLATE_TILE = 640;
export const FACE_THRESHOLD = 0.2; // deface's default
export const PLATE_THRESHOLD = 0.35;

/** Tiles of at most `size` px covering the picture, overlapping by `overlap` px so nothing is cut in half unseen. */
export function tiles(w: number, h: number, size: number, overlap: number): Tile[] {
  const starts = (len: number) => {
    if (len <= size) return [0];
    const n = Math.ceil((len - overlap) / (size - overlap));
    const step = (len - size) / (n - 1);
    return Array.from({ length: n }, (_, i) => Math.round(i * step));
  };
  const out: Tile[] = [];
  for (const y of starts(h)) for (const x of starts(w)) out.push({ x, y, w: Math.min(size, w - x), h: Math.min(size, h - y) });
  return out;
}

/** CHW float32 RGB of one tile, scaled to outW x outH (nearest pixel), values 0-255 or 0-1, padded with `pad`. */
export function tileTensor(rgba: Uint8ClampedArray | Uint8Array, imgW: number, t: Tile, outW: number, outH: number, scale: number, unit: 255 | 1, pad = 0): Float32Array {
  const out = new Float32Array(3 * outW * outH).fill(pad / unit);
  const plane = outW * outH, sw = Math.min(outW, Math.round(t.w * scale)), sh = Math.min(outH, Math.round(t.h * scale));
  for (let y = 0; y < sh; y++) {
    const sy = t.y + Math.min(t.h - 1, Math.floor(y / scale));
    for (let x = 0; x < sw; x++) {
      const sx = t.x + Math.min(t.w - 1, Math.floor(x / scale)), i = (sy * imgW + sx) * 4, o = y * outW + x;
      out[o] = rgba[i] / unit; out[plane + o] = rgba[i + 1] / unit; out[2 * plane + o] = rgba[i + 2] / unit;
    }
  }
  return out;
}

/** CenterFace's four outputs (heatmap, scale, offset at a quarter of the input size) to boxes in tile pixels. */
export function decodeCenterFace(heat: Float32Array, scale: Float32Array, offset: Float32Array, gh: number, gw: number, inW: number, inH: number, threshold = FACE_THRESHOLD): Box[] {
  const boxes: Box[] = [], plane = gh * gw;
  for (let r = 0; r < gh; r++) for (let c = 0; c < gw; c++) {
    const k = r * gw + c, s = heat[k];
    if (s <= threshold) continue;
    const s0 = Math.exp(scale[k]) * 4, s1 = Math.exp(scale[plane + k]) * 4;
    const o0 = offset[k], o1 = offset[plane + k];
    const x1 = Math.min(Math.max(0, (c + o1 + 0.5) * 4 - s1 / 2), inW), y1 = Math.min(Math.max(0, (r + o0 + 0.5) * 4 - s0 / 2), inH);
    boxes.push({ x1, y1, x2: Math.min(x1 + s1, inW), y2: Math.min(y1 + s0, inH), score: s, kind: "face" });
  }
  return nms(boxes, 0.3);
}

/** The plate model's end-to-end rows [batch, x1, y1, x2, y2, class, score] to boxes in letterboxed-input pixels. */
export function decodePlates(rows: Float32Array, threshold = PLATE_THRESHOLD): Box[] {
  const out: Box[] = [];
  for (let i = 0; i + 6 < rows.length; i += 7) if (rows[i + 6] >= threshold) out.push({ x1: rows[i + 1], y1: rows[i + 2], x2: rows[i + 3], y2: rows[i + 4], score: rows[i + 6], kind: "plate" });
  return out;
}

/** Moves boxes found in a tile (at `scale` px per picture px) back onto the whole picture. */
export const toPicture = (b: Box[], t: Tile, scale: number): Box[] =>
  b.map((x) => ({ ...x, x1: t.x + x.x1 / scale, y1: t.y + x.y1 / scale, x2: t.x + x.x2 / scale, y2: t.y + x.y2 / scale }));

const iou = (a: Box, b: Box) => {
  const w = Math.min(a.x2, b.x2) - Math.max(a.x1, b.x1), h = Math.min(a.y2, b.y2) - Math.max(a.y1, b.y1);
  if (w <= 0 || h <= 0) return 0;
  const i = w * h;
  return i / ((a.x2 - a.x1) * (a.y2 - a.y1) + (b.x2 - b.x1) * (b.y2 - b.y1) - i);
};

/** Keeps the best of boxes that overlap more than `limit` (and a box sitting inside a better one). */
export function nms(boxes: Box[], limit: number): Box[] {
  const keep: Box[] = [];
  for (const b of [...boxes].sort((p, q) => q.score - p.score)) {
    const inside = (k: Box) => b.x1 >= k.x1 && b.y1 >= k.y1 && b.x2 <= k.x2 && b.y2 <= k.y2;
    if (!keep.some((k) => k.kind === b.kind && (iou(k, b) > limit || inside(k)))) keep.push(b);
  }
  return keep;
}

/**
 * Covers each box, grown by a fifth on every side, with blocks of its average colour: a face ends up as about four by
 * four blocks and a plate as four across, which can't be read back. Changes rgba in place.
 */
export function coverBoxes(rgba: Uint8ClampedArray | Uint8Array, w: number, h: number, boxes: Box[]): void {
  for (const b of boxes) {
    const gx = (b.x2 - b.x1) * 0.2, gy = (b.y2 - b.y1) * 0.2;
    const x1 = Math.max(0, Math.floor(b.x1 - gx)), y1 = Math.max(0, Math.floor(b.y1 - gy));
    const x2 = Math.min(w, Math.ceil(b.x2 + gx)), y2 = Math.min(h, Math.ceil(b.y2 + gy));
    const block = Math.max(2, Math.ceil(Math.max(x2 - x1, y2 - y1) / 4));
    for (let by = y1; by < y2; by += block) for (let bx = x1; bx < x2; bx += block) {
      const ex = Math.min(x2, bx + block), ey = Math.min(y2, by + block);
      let r = 0, g = 0, bl = 0, n = 0;
      for (let y = by; y < ey; y++) for (let x = bx; x < ex; x++) { const i = (y * w + x) * 4; r += rgba[i]; g += rgba[i + 1]; bl += rgba[i + 2]; n++; }
      r /= n; g /= n; bl /= n;
      for (let y = by; y < ey; y++) for (let x = bx; x < ex; x++) { const i = (y * w + x) * 4; rgba[i] = r; rgba[i + 1] = g; rgba[i + 2] = bl; }
    }
  }
}

/**
 * The EXIF and XMP blocks (APP1) of a JPEG, ready to put into a re-encoded copy, with EXIF's small preview picture
 * blanked and unlinked, because it would still show the faces. Other blocks (DJI's larger previews in APP2, maker
 * notes in their own blocks) are left out. Returns [] when the JPEG has none or can't be read.
 */
export function metadataForCopy(jpeg: Uint8Array): Uint8Array[] {
  if (jpeg[0] !== 0xff || jpeg[1] !== 0xd8) return [];
  const out: Uint8Array[] = [];
  let p = 2;
  while (p + 4 <= jpeg.length && jpeg[p] === 0xff) {
    const marker = jpeg[p + 1], len = (jpeg[p + 2] << 8) | jpeg[p + 3];
    if (marker === 0xda || marker === 0xd9 || len < 2 || p + 2 + len > jpeg.length) break;
    if (marker === 0xe1) {
      const seg = jpeg.slice(p, p + 2 + len);
      if (ascii(seg, 4, 6) === "Exif\0\0") { if (dropExifPreview(seg, 10)) out.push(seg); }
      else if (ascii(seg, 4, 29) === "http://ns.adobe.com/xap/1.0/") out.push(seg);
    }
    p += 2 + len;
  }
  return out;
}

const ascii = (b: Uint8Array, at: number, n: number) => String.fromCharCode(...b.subarray(at, at + n));

/** Blanks and unlinks IFD1 (EXIF's preview picture) of the TIFF block starting at `t`. False when it can't be read. */
function dropExifPreview(seg: Uint8Array, t: number): boolean {
  const dv = new DataView(seg.buffer, seg.byteOffset, seg.byteLength), le = seg[t] === 0x49;
  if (!le && seg[t] !== 0x4d) return false;
  const u16 = (o: number) => dv.getUint16(t + o, le), u32 = (o: number) => dv.getUint32(t + o, le);
  const fits = (o: number, n: number) => o >= 0 && t + o + n <= seg.length;
  const ifd0 = u32(4);
  if (!fits(ifd0, 2)) return false;
  const nextAt = ifd0 + 2 + u16(ifd0) * 12;
  if (!fits(nextAt, 4)) return false;
  const ifd1 = u32(nextAt);
  if (ifd1 && fits(ifd1, 2)) {
    const n = u16(ifd1);
    let off = 0, size = 0;
    for (let i = 0; i < n && fits(ifd1 + 2 + i * 12, 12); i++) {
      const e = ifd1 + 2 + i * 12, tag = u16(e);
      if (tag === 0x0201) off = u32(e + 8);
      if (tag === 0x0202) size = u32(e + 8);
      if (tag === 0x0111) off = off || u32(e + 8); // strip offsets, for an uncompressed preview
    }
    if (off && size && fits(off, size)) seg.fill(0, t + off, t + off + size);
    else if (off) return false; // a preview we can't size: leave the whole EXIF block out rather than keep it
  }
  dv.setUint32(t + nextAt, 0, le);
  return true;
}

/** A JPEG with these blocks put back right after its start marker. */
export function withMetadata(jpeg: Uint8Array, blocks: Uint8Array[]): Uint8Array {
  if (!blocks.length) return jpeg;
  // Drop the encoder's own JFIF block so the EXIF block comes first, as cameras write it.
  let p = 2;
  if (jpeg[2] === 0xff && jpeg[3] === 0xe0) p = 4 + ((jpeg[4] << 8) | jpeg[5]);
  const size = 2 + blocks.reduce((s, b) => s + b.length, 0) + (jpeg.length - p);
  const out = new Uint8Array(size);
  out.set([0xff, 0xd8]);
  let at = 2;
  for (const b of blocks) { out.set(b, at); at += b.length; }
  out.set(jpeg.subarray(p), at);
  return out;
}

/** "photo.JPG" -> "photo-blurred.jpg". */
export const blurredName = (name: string) => `${name.replace(/\.(jpe?g)$/i, "")}-blurred.jpg`;
