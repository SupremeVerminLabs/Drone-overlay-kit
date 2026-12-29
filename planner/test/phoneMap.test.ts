// Phone map copy (core/models/phoneMap.ts): an RGBA orthophoto GeoTIFF written here (UTM, tiled, Deflate with the byte
// predictor, like ODM's) is shrunk, its corners placed, and the .dsmap reads back.
import { describe, it, expect } from "vitest";
import { readOrthophoto, readPhoneMap, writePhoneMap } from "../src/core/models/phoneMap";
import { toUtm } from "../src/core/utm";

async function deflate(data: Uint8Array): Promise<Uint8Array> {
  const s = new Blob([data as BlobPart]).stream().pipeThrough(new CompressionStream("deflate"));
  return new Uint8Array(await new Response(s).arrayBuffer());
}

/** Little-endian tiled RGBA (or RGB) TIFF, UTM zone 10N WGS 84, Deflate + horizontal predictor. */
async function rgbaTiff(w: number, h: number, tile: number, spp: 3 | 4, px: (c: number, r: number) => number[], origin: [number, number], size: number): Promise<Uint8Array> {
  const across = Math.ceil(w / tile), down = Math.ceil(h / tile);
  const blocks: Uint8Array[] = [];
  for (let ty = 0; ty < down; ty++) for (let tx = 0; tx < across; tx++) {
    const buf = new Uint8Array(tile * tile * spp);
    for (let r = 0; r < tile; r++) {
      const row = new Uint8Array(tile * spp);
      for (let c = 0; c < tile; c++) {
        const gx = tx * tile + c, gy = ty * tile + r;
        const v = gx < w && gy < h ? px(gx, gy) : [0, 0, 0, 0];
        for (let k = 0; k < spp; k++) row[c * spp + k] = v[k];
      }
      for (let k = row.length - 1; k >= spp; k--) row[k] = (row[k] - row[k - spp]) & 0xff;
      buf.set(row, r * tile * spp);
    }
    blocks.push(await deflate(buf));
  }
  const geo = [1, 1, 0, 3, 1024, 0, 1, 1, 1025, 0, 1, 1, 3072, 0, 1, 32610];
  const tags: [number, number, number[]][] = [
    [256, 4, [w]], [257, 4, [h]], [258, 3, Array(spp).fill(8)], [259, 3, [8]], [262, 3, [2]], [277, 3, [spp]], [284, 3, [1]], [317, 3, [2]],
    [322, 3, [tile]], [323, 3, [tile]], [324, 4, blocks.map(() => 0)], [325, 4, blocks.map((b) => b.length)],
    [33550, 12, [size, size, 0]], [33922, 12, [0, 0, 0, origin[0], origin[1], 0]], [34735, 3, geo],
  ];
  if (spp === 4) tags.push([338, 3, [2]]);
  tags.sort((a, b) => a[0] - b[0]);
  const sz = (t: number) => ({ 3: 2, 4: 4, 12: 8 }[t] as number);
  let at = 8 + 2 + tags.length * 12 + 4;
  const extra = tags.map(([, type, v]) => { const n = sz(type) * v.length; if (n <= 4) return -1; const a = at; at += n; return a; });
  const blockAt: number[] = [];
  for (const b of blocks) { blockAt.push(at); at += b.length; }
  const out = new Uint8Array(at), dv = new DataView(out.buffer);
  out.set([0x49, 0x49]); dv.setUint16(2, 42, true); dv.setUint32(4, 8, true); dv.setUint16(8, tags.length, true);
  const put = (o: number, type: number, x: number) => { if (type === 3) dv.setUint16(o, x, true); else if (type === 4) dv.setUint32(o, x, true); else dv.setFloat64(o, x, true); };
  tags.forEach(([tag, type, v0], i) => {
    const v = tag === 324 ? blockAt : v0;
    const o = 10 + i * 12;
    dv.setUint16(o, tag, true); dv.setUint16(o + 2, type, true); dv.setUint32(o + 4, v.length, true);
    if (extra[i] < 0) v.forEach((x, k) => put(o + 8 + k * sz(type), type, x));
    else { dv.setUint32(o + 8, extra[i], true); v.forEach((x, k) => put(extra[i] + k * sz(type), type, x)); }
  });
  blocks.forEach((b, i) => out.set(b, blockAt[i]));
  return out;
}

describe("phone map copy", () => {
  const centre = { lat: 38.9, lon: -122.6 };
  const u = toUtm(centre, 10, false);

  it("shrinks an RGBA orthophoto, keeps see-through edges and places its corners", async () => {
    // 300 x 200 px at 5 cm: left half red, right half green, the top 20 rows transparent
    const tif = await rgbaTiff(300, 200, 64, 4, (c, r) => (r < 20 ? [0, 0, 0, 0] : c < 150 ? [200, 10, 10, 255] : [10, 200, 10, 255]), [u.e, u.n], 0.05);
    const o = await readOrthophoto(tif, 100);
    expect([o.width, o.height]).toEqual([100, 67]);
    expect(o.metresPerPixel).toBeCloseTo(0.15, 6);
    const px = (c: number, r: number) => [...o.rgba.subarray((r * o.width + c) * 4, (r * o.width + c) * 4 + 4)];
    expect(px(10, 2)[3]).toBe(0);
    expect(px(10, 40)).toEqual([200, 10, 10, 255]);
    expect(px(90, 40)).toEqual([10, 200, 10, 255]);
    // top-left at the origin, 15 m wide, 10 m tall
    expect(o.corners[0].lat).toBeCloseTo(centre.lat, 6);
    expect(o.corners[0].lon).toBeCloseTo(centre.lon, 6);
    const dLon = (o.corners[1].lon - o.corners[0].lon) * 111_320 * Math.cos((centre.lat * Math.PI) / 180);
    const dLat = (o.corners[0].lat - o.corners[3].lat) * 110_950;
    expect(dLon).toBeCloseTo(15, 0);
    expect(dLat).toBeCloseTo(10, 0);
  });

  it("reads RGB without alpha as fully opaque", async () => {
    const tif = await rgbaTiff(40, 40, 16, 3, () => [1, 2, 3], [u.e, u.n], 1);
    const o = await readOrthophoto(tif, 4096);
    expect([o.width, o.height]).toEqual([40, 40]);
    expect([...o.rgba.subarray(0, 4)]).toEqual([1, 2, 3, 255]);
  });

  it("refuses a height model", async () => {
    const tif = await rgbaTiff(8, 8, 8, 3, () => [0, 0, 0], [u.e, u.n], 1);
    new DataView(tif.buffer).setUint16(10 + 5 * 12 + 8, 1, true); // samples per pixel → 1
    await expect(readOrthophoto(tif)).rejects.toThrow(/overhead picture/);
  });

  it("writes a .dsmap that reads back", async () => {
    const webp = new Uint8Array([...new TextEncoder().encode("RIFF"), 0, 0, 0, 0, ...new TextEncoder().encode("WEBPVP8 ")]);
    const ortho = { width: 10, height: 5, metresPerPixel: 0.123456, corners: [centre, centre, centre, centre] as [typeof centre, typeof centre, typeof centre, typeof centre] };
    const bytes = await writePhoneMap({ name: "Field", createdBy: "test", createdAt: "2026-12-29T00:00:00Z", source: "Overhead picture", date: null, ortho, webp });
    const j = await readPhoneMap(bytes);
    expect(j.name).toBe("Field");
    expect(j.metresPerPixel).toBe(0.123);
    expect(j.corners[2]).toEqual(centre);
  });
});
