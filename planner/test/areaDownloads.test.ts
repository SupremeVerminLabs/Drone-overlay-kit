// Area downloads against fake servers (the real USGS and AWS hosts can't be reached from the test machine).
import { describe, expect, it } from "vitest";
import {
  allowedUrl, copernicusTiles, coverOf, demOption, listAreaOptions, looksRight, optionId, parseTnmLidar, streamOption, tnmLidarUrl, validArea,
} from "../src/core/areaDownloads";
import type { FetchLike, ResponseLike } from "../src/core/lidar";

const AREA = { west: -122.30, south: 47.60, east: -122.29, north: 47.61 };

function res(status: number, body: Uint8Array | string, headers: Record<string, string> = {}, chunks?: Uint8Array[]): ResponseLike {
  const bytes = typeof body === "string" ? new TextEncoder().encode(body) : body;
  let i = 0;
  return {
    ok: status >= 200 && status < 300, status,
    headers: { get: (n: string) => headers[n.toLowerCase()] ?? null },
    arrayBuffer: async () => bytes.slice().buffer,
    body: chunks ? { getReader: () => ({ read: async () => (i < chunks.length ? { done: false, value: chunks[i++] } : { done: true }), cancel: async () => {} }) } : null,
  };
}

const tnmItem = (name: string, box: [number, number, number, number], extra: Record<string, unknown> = {}) => ({
  title: `USGS Lidar ${name}`, format: "LAZ", sizeInBytes: 123_456_789, publicationDate: "2021-06-01",
  downloadURL: `https://rockyweb.usgs.gov/vdelivery/Datasets/Staged/Elevation/LPC/Projects/WA/${name}.laz`,
  boundingBox: { minX: box[0], minY: box[1], maxX: box[2], maxY: box[3] }, ...extra,
});

describe("area checks", () => {
  it("takes sensible areas and refuses wide or broken ones", () => {
    expect(validArea(AREA)).toEqual(AREA);
    expect(validArea({ ...AREA, east: -121 })).toBeNull();
    expect(validArea({ ...AREA, east: AREA.west })).toBeNull();
    expect(validArea({ west: "x" })).toBeNull();
  });
  it("only downloads from the listed hosts over https", () => {
    expect(allowedUrl("https://rockyweb.usgs.gov/a.laz")).toBe(true);
    expect(allowedUrl("http://rockyweb.usgs.gov/a.laz")).toBe(false);
    expect(allowedUrl("https://evil.example/a.laz")).toBe(false);
    expect(allowedUrl("https://user:pw@rockyweb.usgs.gov/a.laz")).toBe(false);
  });
});

describe("USGS ground heights", () => {
  it("cuts the area at 1 m when it fits, coarser when it's big", () => {
    const o = demOption(AREA);
    const q = new URL(o.url).searchParams;
    expect(new URL(o.url).hostname).toBe("elevation.nationalmap.gov");
    expect(q.get("format")).toBe("tiff");
    expect(q.get("pixelType")).toBe("F32");
    const [w, h] = q.get("size")!.split(",").map(Number);
    expect(w).toBeGreaterThan(700); expect(w).toBeLessThan(800); // about 750 m wide
    expect(h).toBeGreaterThan(1050); expect(h).toBeLessThan(1150);
    expect(o.title).toContain("1 m");
    expect(o.bytes).toBe(w * h * 4 + 4096);
    const big = demOption({ west: -122.5, south: 47.5, east: -122.0, north: 48.0 });
    const [bw, bh] = new URL(big.url).searchParams.get("size")!.split(",").map(Number);
    expect(Math.max(bw, bh)).toBeLessThanOrEqual(4000);
    expect(big.title).not.toContain(" 1 m");
    expect(optionId(o.url)).toBe(o.id);
  });
});

describe("USGS lidar tiles", () => {
  it("keeps overlapping LAZ tiles on USGS hosts, most of the area first", () => {
    const json = { items: [
      tnmItem("small", [-122.30, 47.60, -122.295, 47.605]),
      tnmItem("whole", [-122.31, 47.59, -122.28, 47.62]),
      tnmItem("away", [-120, 45, -119.9, 45.1]),
      tnmItem("bad-host", [-122.31, 47.59, -122.28, 47.62], { downloadURL: "https://evil.example/x.laz" }),
      tnmItem("not-laz", [-122.31, 47.59, -122.28, 47.62], { downloadURL: "https://rockyweb.usgs.gov/x.zip" }),
    ] };
    const out = parseTnmLidar(json, AREA);
    expect(out.map((o) => o.fileName)).toEqual(["whole.laz", "small.laz"]);
    expect(out[0].cover).toBeCloseTo(1);
    expect(out[1].cover).toBeCloseTo(0.25);
    expect(out[0].bytes).toBe(123_456_789);
    expect(out[0].exact).toBe(true);
    expect(() => parseTnmLidar({ nope: 1 }, AREA)).toThrow();
  });
});

describe("Copernicus tiles", () => {
  it("names tiles by their south-west corner", () => {
    expect(copernicusTiles(AREA).map((t) => t.name)).toEqual(["Copernicus_DSM_COG_10_N47_00_W123_00_DEM"]);
    expect(copernicusTiles({ west: 0.2, south: -0.5, east: 0.3, north: -0.4 })[0].name).toBe("Copernicus_DSM_COG_10_S01_00_E000_00_DEM");
    expect(copernicusTiles({ west: -0.1, south: 47.9, east: 0.1, north: 48.1 })).toHaveLength(4);
  });
  it("cover is the share of the area", () => {
    expect(coverOf(AREA, { west: -123, south: 47, east: -122, north: 48 })).toBe(1);
  });
});

describe("listing", () => {
  it("offers USGS ground, existing Copernicus tiles and lidar; reports what failed in words", async () => {
    const calls: string[] = [];
    const fetch: FetchLike = async (url, init) => {
      calls.push(`${init?.method} ${new URL(url).hostname}`);
      if (url.includes("copernicus")) return res(200, "", { "content-length": "31000000" });
      if (url.includes("tnmaccess")) return res(200, JSON.stringify({ items: [tnmItem("whole", [-122.31, 47.59, -122.28, 47.62])] }));
      return res(404, "");
    };
    const r = await listAreaOptions(fetch, ["terrain", "lidar"], AREA, "test");
    expect(r.errors).toEqual([]);
    expect(r.options.map((o) => o.source)).toEqual(["usgs-dem", "copernicus", "usgs-lidar"]);
    expect(r.options[1].bytes).toBe(31_000_000);
    expect(calls).toEqual(["HEAD copernicus-dem-30m.s3.amazonaws.com", "GET tnmaccess.nationalmap.gov"]);
    expect(new URL(tnmLidarUrl(AREA)).searchParams.get("datasets")).toBe("Lidar Point Cloud (LPC)");

    const down: FetchLike = async (url) => { if (url.includes("copernicus")) return res(404, ""); throw new Error("offline"); };
    const r2 = await listAreaOptions(down, ["terrain", "lidar"], AREA, "test");
    expect(r2.options.map((o) => o.source)).toEqual(["usgs-dem"]); // built here; downloading it says if it fails
    expect(r2.errors).toEqual(["USGS lidar couldn't be listed (offline)."]);
  });
});

describe("downloading", () => {
  const tif = new Uint8Array([0x49, 0x49, 42, 0, 1, 2, 3, 4]);
  const opt = { ...demOption(AREA), bytes: 8, exact: true };
  it("streams the file in pieces and checks it starts like a TIFF", async () => {
    const got: number[] = [], seen: Array<[number, number | null]> = [];
    const n = await streamOption(async () => res(200, tif, { "content-length": "8" }, [tif.slice(0, 5), tif.slice(5)]), opt,
      { userAgent: "t", maxBytes: 100, write: async (c) => { got.push(...c); }, onProgress: (d, t) => seen.push([d, t]) });
    expect(n).toBe(8);
    expect(got).toEqual([...tif]);
    expect(seen).toEqual([[5, 8], [8, 8]]);
  });
  it("refuses a page that isn't the file, a file that stops early, and one too big", async () => {
    const w = { userAgent: "t", maxBytes: 100, write: async () => {} };
    await expect(streamOption(async () => res(200, "<html>busy</html>"), opt, w)).rejects.toThrow(/didn't send a GeoTIFF/);
    await expect(streamOption(async () => res(200, tif.slice(0, 6), { "content-length": "8" }), opt, w)).rejects.toThrow(/stopped early/);
    await expect(streamOption(async () => res(200, tif, { "content-length": "800" }), opt, w)).rejects.toThrow(/more than/);
    await expect(streamOption(async () => res(500, ""), opt, w)).rejects.toThrow(/500/);
    await expect(streamOption(async () => res(200, tif), { ...opt, url: "https://evil.example/x.tif" }, w)).rejects.toThrow(/isn't one/);
  });
  it("knows a point cloud by its LASF start", () => {
    expect(looksRight("lidar", new TextEncoder().encode("LASF...."))).toBe(true);
    expect(looksRight("lidar", tif)).toBe(false);
    expect(looksRight("terrain", new Uint8Array([0x4d, 0x4d, 0, 42]))).toBe(true);
  });
});
