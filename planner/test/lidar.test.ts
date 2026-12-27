// The lidar client against fake servers (the real Planetary Computer can't be reached from the test machine).
import { describe, expect, it } from "vitest";
import {
  LidarClient, allowedUrl, fallbackTileUrl, npyTemplate, parseLidarItem, validLidarBox, validTileArgs,
  type FetchInit, type FetchLike, type ResponseLike,
} from "../src/core/lidar";
import { buildNpy } from "../src/core/npy";

const BOX = { west: -120.85, south: 38.9, east: -120.83, north: 38.91 };

function res(status: number, body: Uint8Array | string | object, headers: Record<string, string> = {}): ResponseLike {
  const bytes = body instanceof Uint8Array ? body : new TextEncoder().encode(typeof body === "string" ? body : JSON.stringify(body));
  return {
    ok: status >= 200 && status < 300, status,
    headers: { get: (n: string) => headers[n.toLowerCase()] ?? null },
    arrayBuffer: async () => bytes.slice().buffer,
    body: null,
  };
}

interface Call { url: string; init?: FetchInit }
function fake(handler: (url: string, init?: FetchInit) => ResponseLike | Promise<ResponseLike>): { fetch: FetchLike; calls: Call[] } {
  const calls: Call[] = [];
  return { calls, fetch: async (url, init) => { calls.push({ url, init }); return handler(url, init); } };
}

const feature = (id: string, extra: Record<string, unknown> = {}) => ({
  type: "Feature", id, bbox: [-120.9, 38.8, -120.7, 39.0],
  properties: { "3dep:usgs_id": `USGS_${id}`, start_datetime: "2017-11-01T00:00:00Z", end_datetime: "2018-03-01T00:00:00Z" },
  assets: { tilejson: { href: `https://planetarycomputer.microsoft.com/api/data/v1/item/tilejson.json?collection=3dep-lidar-hag&item=${id}&assets=data&colormap_name=viridis&rescale=0,40&format=png` } },
  ...extra,
});

/** A 4x4 tile with a mask band: the 2x2 block at top-left has a 30 m tree, one masked cell at bottom-right. */
function npyTile(): Uint8Array {
  const data = [30, 1, 0, 0, 2, 3, 0, 0, 0, 0, 5, 5, 0, 0, 5, 7];
  const mask = data.map((_, i) => (i === 15 ? 0 : 255));
  return buildNpy("<f4", [2, 4, 4], [...data, ...mask]);
}

describe("argument checks", () => {
  it("accepts a sensible box and tile, refuses others", () => {
    expect(validLidarBox(BOX)).toBeTruthy();
    expect(validLidarBox({ ...BOX, east: BOX.west })).toBeNull();
    expect(validLidarBox({ west: -122, south: 38, east: -120, north: 39 })).toBeNull();
    expect(validLidarBox("x")).toBeNull();
    expect(validTileArgs("USGS_LPC_A-1.b", 17, 21000, 50000)).toBeTruthy();
    expect(validTileArgs("../etc", 17, 1, 1)).toBeNull();
    expect(validTileArgs("A", 17, -1, 1)).toBeNull();
    expect(validTileArgs("A", 17, 2 ** 17, 1)).toBeNull();
    expect(validTileArgs("A", 5, 1, 1)).toBeNull();
    expect(validTileArgs("A", 17.5, 1, 1)).toBeNull();
  });

  it("allows only https on planetarycomputer.microsoft.com", () => {
    expect(allowedUrl("https://planetarycomputer.microsoft.com/api/stac/v1/search")).toBe(true);
    expect(allowedUrl("http://planetarycomputer.microsoft.com/x")).toBe(false);
    expect(allowedUrl("https://planetarycomputer.microsoft.com.evil.example/x")).toBe(false);
    expect(allowedUrl("https://user@planetarycomputer.microsoft.com/x")).toBe(false);
    expect(allowedUrl("https://example.com/x")).toBe(false);
  });
});

describe("parseLidarItem", () => {
  it("reads id, USGS id, year (end first), bbox and tilejson", () => {
    const it0 = parseLidarItem(feature("A"));
    expect(it0?.id).toBe("A");
    expect(it0?.usgsId).toBe("USGS_A");
    expect(it0?.year).toBe(2018);
    expect(it0?.bbox.join(",")).toBe("-120.9,38.8,-120.7,39");
    expect(it0?.tilejson).toContain("tilejson.json");
  });

  it("falls back to the start or datetime year, else null; drops a tilejson on another host", () => {
    expect(parseLidarItem(feature("B", { properties: { start_datetime: "2015-01-01T00:00:00Z" } }))?.year).toBe(2015);
    expect(parseLidarItem(feature("C", { properties: { datetime: "2012-06-01T00:00:00Z" } }))?.year).toBe(2012);
    expect(parseLidarItem(feature("D", { properties: {} }))?.year).toBeNull();
    expect(parseLidarItem(feature("E", { assets: { tilejson: { href: "https://evil.example/tj" } } }))?.tilejson).toBeNull();
    expect(parseLidarItem({ id: "F", bbox: [1, 2] })).toBeNull();
    expect(parseLidarItem({ id: "../x", bbox: [1, 2, 3, 4] })).toBeNull();
    expect(parseLidarItem({ id: "G", bbox: [-120.9, 38.8, 0, -120.7, 39.0, 100] })?.bbox.join(",")).toBe("-120.9,38.8,-120.7,39");
  });
});

describe("npyTemplate", () => {
  it("makes a heights template: .npy, no colouring, nearest neighbour", () => {
    const t = npyTemplate({ tiles: ["https://planetarycomputer.microsoft.com/api/data/v1/item/tiles/WebMercatorQuad/{z}/{x}/{y}@1x?collection=3dep-lidar-hag&item=A&assets=data&colormap_name=viridis&rescale=0,40&format=png"] });
    expect(t).toBe("https://planetarycomputer.microsoft.com/api/data/v1/item/tiles/WebMercatorQuad/{z}/{x}/{y}@1x.npy?collection=3dep-lidar-hag&item=A&assets=data&resampling=nearest");
    const t2 = npyTemplate({ tiles: ["https://planetarycomputer.microsoft.com/api/data/v1/item/tiles/WebMercatorQuad/{z}/{x}/{y}.png?item=A&resampling=bilinear"] });
    expect(t2).toBe("https://planetarycomputer.microsoft.com/api/data/v1/item/tiles/WebMercatorQuad/{z}/{x}/{y}@1x.npy?item=A&resampling=nearest");
  });

  it("refuses a template on another host or without {z}/{x}/{y}", () => {
    expect(npyTemplate({ tiles: ["https://evil.example/{z}/{x}/{y}.npy"] })).toBeNull();
    expect(npyTemplate({ tiles: ["https://planetarycomputer.microsoft.com/api/data/v1/item/tiles/1/2/3.npy"] })).toBeNull();
    expect(npyTemplate({})).toBeNull();
  });

  it("builds the fallback address", () => {
    expect(fallbackTileUrl("A_1", 17, 10, 20)).toBe("https://planetarycomputer.microsoft.com/api/data/v1/item/tiles/WebMercatorQuad/17/10/20@1x.npy?collection=3dep-lidar-hag&item=A_1&assets=data&resampling=nearest");
  });
});

describe("LidarClient.items", () => {
  it("POSTs the search with the app's User-Agent and follows a next link (merge)", async () => {
    const f = fake((_url, init) => {
      const body = JSON.parse(init?.body ?? "{}");
      if (!body.token) {
        return res(200, { features: [feature("A")], links: [{ rel: "next", href: "https://planetarycomputer.microsoft.com/api/stac/v1/search", method: "POST", body: { token: "next:A" }, merge: true }] });
      }
      return res(200, { features: [feature("B"), feature("A")], links: [] });
    });
    const c = new LidarClient(f.fetch, "DroneSurveyPlanner/0.4.0");
    const r = await c.items(BOX);
    expect(r.error).toBeUndefined();
    expect(r.items.map((i) => i.id).join(",")).toBe("A,B");
    expect(f.calls).toHaveLength(2);
    expect(f.calls[0].init?.method).toBe("POST");
    expect(f.calls[0].init?.headers?.["User-Agent"]).toBe("DroneSurveyPlanner/0.4.0");
    const b0 = JSON.parse(f.calls[0].init?.body ?? "{}");
    expect(b0.collections.join(",")).toBe("3dep-lidar-hag");
    expect(b0.bbox.join(",")).toBe("-120.85,38.9,-120.83,38.91");
    expect(b0.limit).toBe(100);
    const b1 = JSON.parse(f.calls[1].init?.body ?? "{}");
    expect(b1.token).toBe("next:A");
    expect(b1.collections.join(",")).toBe("3dep-lidar-hag");
  });

  it("stops after a few pages and never follows a next link to another host", async () => {
    let n = 0;
    const loop = fake(() => res(200, { features: [feature(`P${n++}`)], links: [{ rel: "next", href: "https://planetarycomputer.microsoft.com/api/stac/v1/search?page=x" }] }));
    const r = await new LidarClient(loop.fetch, "UA").items(BOX);
    expect(loop.calls.length).toBe(4);
    expect(r.items.length).toBe(4);
    const away = fake(() => res(200, { features: [feature("A")], links: [{ rel: "next", href: "https://evil.example/next" }] }));
    await new LidarClient(away.fetch, "UA").items(BOX);
    expect(away.calls.length).toBe(1);
  });

  it("never throws: offline, HTTP errors, bad JSON and bad boxes come back as plain words", async () => {
    const off = await new LidarClient(async () => { throw new TypeError("Failed to fetch"); }, "UA").items(BOX);
    expect(off.items).toHaveLength(0);
    expect(off.error).toMatch(/couldn't be reached \(offline\?\)/);
    const http = await new LidarClient(fake(() => res(503, "busy")).fetch, "UA").items(BOX);
    expect(http.error).toMatch(/HTTP 503/);
    const bad = await new LidarClient(fake(() => res(200, "<html>")).fetch, "UA").items(BOX);
    expect(bad.error).toMatch(/couldn't read/);
    const big = await new LidarClient(fake(() => res(200, "{}", { "content-length": String(10 * 1024 * 1024) })).fetch, "UA").items(BOX);
    expect(big.error).toMatch(/larger than expected/);
    const box = await new LidarClient(fake(() => res(200, {})).fetch, "UA").items({ west: 0, south: 0, east: 5, north: 5 });
    expect(box.error).toMatch(/too big/);
  });

  it("times out a request that never answers", async () => {
    const hang: FetchLike = (_u, init) => new Promise((_r, rej) => init?.signal?.addEventListener("abort", () => rej(new Error("The operation was aborted"))));
    const r = await new LidarClient(hang, "UA", { timeoutMs: 30 }).items(BOX);
    expect(r.error).toMatch(/didn't answer in time/);
  });

  it("caps a streamed answer that is larger than allowed", async () => {
    const chunk = new Uint8Array(1024);
    const streaming: FetchLike = async () => ({
      ok: true, status: 200, headers: { get: () => null }, arrayBuffer: async () => new ArrayBuffer(0),
      body: { getReader: () => ({ read: async () => ({ done: false, value: chunk }), cancel: async () => {} }) },
    });
    const r = await new LidarClient(streaming, "UA", { maxBytes: 4096 }).items(BOX);
    expect(r.error).toMatch(/larger than expected/);
  });
});

describe("LidarClient.tile", () => {
  it("uses the item's TileJSON template (.npy, nearest) and halves the tile keeping the highest value", async () => {
    const f = fake((url) => {
      if (url.includes("/stac/")) return res(200, { features: [feature("A")] });
      if (url.includes("tilejson.json")) {
        expect(url).toContain("&tile_format=npy");
        return res(200, { tiles: ["https://planetarycomputer.microsoft.com/api/data/v1/item/tiles/WebMercatorQuad/{z}/{x}/{y}@1x?collection=3dep-lidar-hag&item=A&assets=data&colormap_name=viridis"] });
      }
      return res(200, npyTile());
    });
    const c = new LidarClient(f.fetch, "UA");
    await c.items(BOX);
    const t = await c.tile("A", 17, 21500, 50000);
    expect(t.error).toBeUndefined();
    expect(t.width).toBe(2);
    expect(t.height).toBe(2);
    expect(t.values?.[0]).toBe(30);
    expect(t.values?.[1]).toBe(0);
    expect(t.values?.[2]).toBe(0);
    expect(Number.isNaN(t.values?.[3] as number)).toBe(true); // the masked cell makes its block unknown
    const tileCall = f.calls.find((x) => x.url.includes("/17/21500/50000"));
    expect(tileCall?.url).toBe("https://planetarycomputer.microsoft.com/api/data/v1/item/tiles/WebMercatorQuad/17/21500/50000@1x.npy?collection=3dep-lidar-hag&item=A&assets=data&resampling=nearest");
    // The template is fetched once per item.
    await c.tile("A", 17, 21501, 50000);
    expect(f.calls.filter((x) => x.url.includes("tilejson.json"))).toHaveLength(1);
  });

  it("falls back to the data API address when the TileJSON fails", async () => {
    const f = fake((url) => {
      if (url.includes("/stac/")) return res(200, { features: [feature("A")] });
      if (url.includes("tilejson.json")) return res(500, "oops");
      return res(200, npyTile());
    });
    const c = new LidarClient(f.fetch, "UA");
    await c.items(BOX);
    const t = await c.tile("A", 17, 1, 2);
    expect(t.values?.[0]).toBe(30);
    expect(f.calls[f.calls.length - 1].url).toBe(fallbackTileUrl("A", 17, 1, 2));
  });

  it("calls 404, 204 and an all-no-data tile 'no lidar here', not an error", async () => {
    for (const status of [404, 204]) {
      const t = await new LidarClient(fake(() => res(status, "")).fetch, "UA").tile("A", 17, 1, 2);
      expect(t.empty).toBe(true);
      expect(t.error).toBeUndefined();
    }
    const nan = buildNpy("<f4", [1, 2, 2], [NaN, NaN, -9999, NaN]);
    const t = await new LidarClient(fake(() => res(200, nan)).fetch, "UA").tile("A", 17, 1, 2);
    expect(t.empty).toBe(true);
  });

  it("refuses a coloured picture, a damaged answer and bad arguments, without throwing", async () => {
    const rgba = buildNpy("|u1", [4, 2, 2], new Array(16).fill(200));
    const pic = await new LidarClient(fake(() => res(200, rgba)).fetch, "UA").tile("A", 17, 1, 2);
    expect(pic.error).toMatch(/couldn't read/);
    const dmg = await new LidarClient(fake(() => res(200, "not npy")).fetch, "UA").tile("A", 17, 1, 2);
    expect(dmg.error).toMatch(/couldn't read/);
    const off = await new LidarClient(async () => { throw new TypeError("net::ERR_INTERNET_DISCONNECTED"); }, "UA").tile("A", 17, 1, 2);
    expect(off.error).toMatch(/offline/);
    const arg = await new LidarClient(fake(() => res(200, "")).fetch, "UA").tile("A/../../x", 17, 1, 2);
    expect(arg.error).toMatch(/isn't valid/);
  });

  it("runs at most the set number of requests at once", async () => {
    let now = 0, peak = 0;
    const slow: FetchLike = async () => {
      now++; peak = Math.max(peak, now);
      await new Promise((r) => setTimeout(r, 10));
      now--;
      return res(404, "");
    };
    const c = new LidarClient(slow, "UA", { concurrency: 3 });
    await Promise.all(Array.from({ length: 12 }, (_, i) => c.tile("A", 17, i, 1)));
    expect(peak).toBe(3);
  });
});
