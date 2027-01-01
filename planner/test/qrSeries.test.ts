// Send to phone without Wi-Fi (docs/MISSION_TRANSFER.md, format DSQ2): base45, packing the mission JSON into columns,
// the exact text of a code, cutting the stream into a series, the small-code rule (version 8) for every code, the automatic method pick,
// a full round trip (any order, inflate, hash, unpack), and how many codes a typical mission takes.
import { describe, it, expect } from "vitest";
import { randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";
import { encodeQr, isAlnum, versionFor } from "../src/core/qr";
import {
  base45, Body, chooseMethod, methodHint, nextRate, rateLabel, deflateRaw, dsqText, fromBase45, frameMs, inflateRaw, methodBlocked, methodLabel,
  loopLabel, loopSeconds, methodSummary, methodTitle, packJson, packMission, partLabel, seriesAllowed, seriesCodes, sha256Hex, singleCode,
  unpackCodes, unpackJson, SERIES_RATES, SERIES_VERSION, SINGLE_MAX_VERSION,
} from "../src/core/qrSeries";
import { buildMissionFile, defaultPlan, newItem, serializeMission } from "../src/core/missionFile";
import { generateRoute } from "../src/core/generate";
import { applyHeights } from "../src/core/heights";
import { estimate } from "../src/core/estimate";
import { fromLocal } from "../src/core/geo";
import type { GridItem } from "../src/core/types";

const sample = new Uint8Array(readFileSync(new URL("../../core/src/test/resources/missions/sample.dsmission", import.meta.url)));
const ID = Uint8Array.from([0xde, 0xad, 0xbe, 0xef]);
const minified = (b: Uint8Array) => JSON.stringify(JSON.parse(new TextDecoder().decode(b)));

/** A mapping grid of w x h metres as the planner saves it (synthetic place, rolling ground). */
function gridMission(w: number, h: number): Uint8Array {
  const C = { lat: 40.0, lon: -105.0 };
  const p = defaultPlan();
  p.settings.safeStartM = null;
  p.takeoff = { ...C };
  const it = newItem("grid", C, p.drone) as GridItem;
  it.polygon = [{ x: -w / 2, y: -h / 2 }, { x: w / 2, y: -h / 2 }, { x: w / 2, y: h / 2 }, { x: -w / 2, y: h / 2 }].map((q) => fromLocal(C, q));
  p.items.push(it);
  const r = applyHeights(generateRoute(p), C, (q) => 1600 + 20 * Math.sin(q.lat * 3000) + 10 * Math.cos(q.lon * 2000), true);
  return new TextEncoder().encode(serializeMission(buildMissionFile(p, r, estimate(r, C, p.drone, 3), "0.11.9", "2026-12-30T00:00:00Z", 1600)));
}

/** How many codes the DSQ1 planner (0.11.8 and older) needed: one code to version 25, else slices of 700 base64url characters. */
async function dsq1Codes(bytes: Uint8Array): Promise<number> {
  const blob = Buffer.from(await deflateRaw(bytes)).toString("base64url");
  const head = 5 + 4 + 1 + 64 + 1 + String(bytes.length).length + 1 + 5 + 1; // DSQ1:1/1:<sha>:<size>:<name>:
  return head + blob.length <= 997 ? 1 : Math.ceil(blob.length / 700);
}

describe("base45 (RFC 9285)", () => {
  it("matches the RFC's examples and decodes back for every length", () => {
    const enc = (t: string) => base45(new TextEncoder().encode(t));
    expect(enc("AB")).toBe("BB8");
    expect(enc("Hello!!")).toBe("%69 VD92EX0");
    expect(enc("base-45")).toBe("UJCLQE7W581");
    expect(new TextDecoder().decode(fromBase45("QED8WEX0"))).toBe("ietf!");
    for (let n = 0; n < 40; n++) {
      const b = Uint8Array.from({ length: n }, (_, i) => (i * 97 + n * 13) & 255);
      expect(Array.from(fromBase45(base45(b)))).toEqual(Array.from(b));
    }
    expect(base45(Uint8Array.from([255, 255]))).toBe("FGW");
  });

  it("refuses other characters, impossible lengths and groups over range", () => {
    expect(() => fromBase45("GGW")).toThrow(); // 65536
    expect(() => fromBase45("ABCD")).toThrow();
    expect(() => fromBase45("bb8")).toThrow();
    expect(() => fromBase45("Z6")).toThrow(); // 35 + 6*45 = 305 > 255
  });
});

describe("packing the mission JSON", () => {
  it("writes lists of like objects as columns and exact number steps, and unpacks to the same JSON", () => {
    const route = [{ lat: 38.9012, lon: -120.8401, h: null, a: [{ t: "photo" }] }, { lat: 38.9012345, lon: -120.8395, h: null, a: [] },
      { lat: 38.9016, lon: -120.8395, h: null, a: [{ t: "hover", s: 3 }] }];
    const packed = packJson({ name: "x", route }) as { route: { "~t": string[]; c: unknown[] } };
    expect(packed.route["~t"]).toEqual(["lat", "lon", "h", "a"]);
    expect(packed.route.c[0]).toEqual({ "~d": [7, 389012000, 345, 3655] });
    expect(packed.route.c[1]).toEqual({ "~d": [4, -1208401, 6, 0] });
    expect(packed.route.c[2]).toEqual([null, null, null]);
    expect(unpackJson(JSON.parse(JSON.stringify(packed)))).toEqual({ name: "x", route });
  });

  it("leaves short lists, mixed key orders and inexact numbers as they are", () => {
    expect(packJson([{ a: 1 }, { a: 2 }])).toEqual([{ a: 1 }, { a: 2 }]);
    expect(packJson([{ a: 1, b: 2 }, { b: 2, a: 1 }, { a: 1, b: 2 }])).toEqual([{ a: 1, b: 2 }, { b: 2, a: 1 }, { a: 1, b: 2 }]);
    const odd = [0.1 + 0.2, 1e-9, 5];
    expect(packJson(odd)).toEqual(odd); // a bare number list stays a list; columns only inside tables
    const t = packJson([{ v: 0.1 + 0.2 }, { v: 1 }, { v: 2 }]) as { c: unknown[] };
    expect(t.c[0]).toEqual([0.1 + 0.2, 1, 2]);
    for (const x of [0.1, 0.3, 61.2, -120.8401234, 1e-7, 123456.7, 0]) {
      const rows = [{ v: x }, { v: x + 1 }, { v: -x }];
      expect(JSON.stringify(unpackJson(packJson(rows)))).toBe(JSON.stringify(rows));
    }
  });

  it("refuses a table or number column that doesn't add up", () => {
    expect(() => unpackJson({ "~t": ["a", "b"], c: [[1, 2]] })).toThrow();
    expect(() => unpackJson({ "~t": ["a", "b"], c: [[1, 2], [1]] })).toThrow();
    expect(() => unpackJson({ "~d": [8, 1, 2] })).toThrow();
    expect(() => unpackJson({ "~d": [0, 1.5] })).toThrow();
  });
});

describe("the code text", () => {
  it("is DSQ2, base45 of part, total, id and slice, and a closing dot, all QR alphanumeric", () => {
    const t = dsqText(3, 12, ID, Uint8Array.from([1, 2, 3]));
    expect(t).toBe(`DSQ2${base45(Uint8Array.from([3, 12, 0xde, 0xad, 0xbe, 0xef, 1, 2, 3]))}.`);
    expect(isAlnum(t)).toBe(true);
  });

  it("refuses bad parts, ids and empty slices", () => {
    const one = Uint8Array.from([1]);
    expect(() => dsqText(0, 1, ID, one)).toThrow();
    expect(() => dsqText(2, 1, ID, one)).toThrow();
    expect(() => dsqText(1, 1, ID.slice(0, 3), one)).toThrow();
    expect(() => dsqText(1, 1, ID, new Uint8Array())).toThrow();
  });
});

describe("series and the small-code rule", () => {
  it("cuts the stream into even slices, numbered from 1, each code at most version 8", () => {
    const m = { id: ID, stream: new Uint8Array(randomBytes(5000)), name: "r", size: 5000 };
    const codes = seriesCodes(m);
    expect(codes.length).toBe(Math.ceil(5000 / 138)); // version 8 at level M: 221 characters, 138 bytes after the head
    expect(SERIES_VERSION).toBe(8);
    for (const c of codes) expect(versionFor(c)).toBeLessThanOrEqual(SERIES_VERSION);
    expect(singleCode(m)).toBeNull();
  });

  it("one code only when the whole mission fits a small code; the sample mission is a series", async () => {
    const m = await packMission("Bottle Hill.dsmission", sample);
    expect(singleCode(m)).toBeNull();
    const codes = seriesCodes(m);
    for (const c of codes) expect(encodeQr(c).version).toBeLessThanOrEqual(SERIES_VERSION);
    expect(SINGLE_MAX_VERSION).toBe(SERIES_VERSION);
    const tiny = { ...m, stream: new Uint8Array(randomBytes(130)) };
    const one = singleCode(tiny)!;
    expect(encodeQr(one).version).toBeLessThanOrEqual(SINGLE_MAX_VERSION);
    expect(singleCode({ ...m, stream: new Uint8Array(randomBytes(145)) })).toBeNull();
  });

  it("keeps a long series readable past 127 parts", () => {
    const m = { id: ID, stream: new Uint8Array(randomBytes(138 * 130)), name: "r", size: 1 };
    const codes = seriesCodes(m);
    expect(codes.length).toBeGreaterThan(127);
    for (const c of [codes[0], codes[codes.length - 1]]) expect(versionFor(c)).toBeLessThanOrEqual(SERIES_VERSION);
  });
});

describe("round trip", () => {
  it("packs the sample mission and gets the same JSON back from any order", async () => {
    const m = await packMission("Bottle Hill.dsmission", sample);
    expect(m.name).toBe("Bottle-Hill");
    expect(m.size).toBe(sample.length);
    const codes = seriesCodes(m, 8);
    expect(codes.length).toBeGreaterThan(2);
    const back = await unpackCodes([...codes].reverse().concat(codes[1]));
    expect(back.text).toBe(minified(sample));
    expect(back.name).toBe("Bottle-Hill");
  });

  it("a mapping grid goes packed and comes back as the same JSON", async () => {
    const g = gridMission(250, 200);
    const m = await packMission("Grid", g);
    const back = await unpackCodes(seriesCodes(m));
    expect(back.kind).toBe(Body.Packed);
    expect(back.text).toBe(minified(g));
  });

  it("a file that isn't JSON, or packs wrong, goes as text", async () => {
    const bytes = new Uint8Array(randomBytes(3000));
    const r = await unpackCodes(seriesCodes(await packMission("r", bytes)));
    expect(r.kind).toBe(Body.Text);
    const tricky = new TextEncoder().encode(JSON.stringify({ a: [{ "~d": [0, 1] }, { "~d": [0, 1] }, { "~d": [0, 1] }], b: { "~d": [0, 1, 2] } }));
    const t = await unpackCodes(seriesCodes(await packMission("t", tricky)));
    expect(t.kind).toBe(Body.Text);
    expect(t.text).toBe(minified(tricky));
  });

  it("refuses a changed part, a missing part and an inflate past the cap", async () => {
    const m = await packMission("Bottle Hill", gridMission(100, 100));
    const codes = seriesCodes(m, 10);
    await expect(unpackCodes(codes.slice(1))).rejects.toThrow(/Missing/);
    const bad = codes.map((c, i) => (i === 1 ? c.slice(0, 20) + (c[20] === "A" ? "B" : "A") + c.slice(21) : c));
    await expect(unpackCodes(bad)).rejects.toThrow();
    const zeros = await deflateRaw(new Uint8Array(100_000));
    await expect(inflateRaw(zeros, 50_000)).rejects.toThrow(/Too big/);
    expect((await inflateRaw(zeros)).length).toBe(100_000);
    expect(await sha256Hex(new Uint8Array())).toBe("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
  });
});

describe("how many codes a typical mission takes", () => {
  it.each([[100, 100, 3, 7], [250, 200, 6, 8], [500, 400, 17, 11]])("a %i x %i m grid: DSQ1 took %i big codes, now %i small ones", async (w, h, before, after) => {
    const g = gridMission(w, h);
    expect(await dsq1Codes(g)).toBe(before);
    const m = await packMission("Grid", g);
    const codes = singleCode(m) ? [singleCode(m)!] : seriesCodes(m);
    expect(codes.length).toBe(after);
    for (const c of codes) expect(encodeQr(c).version).toBeLessThanOrEqual(8);
  });
});

describe("method pick", () => {
  it("one code, then a series, then the Wi-Fi link, then a saved file", () => {
    expect(chooseMethod({ single: true, parts: 1, wifi: true }).method).toBe("single");
    const s = chooseMethod({ single: false, parts: 42, wifi: true });
    expect(s.method).toBe("series");
    expect(s.reason).toContain("42 codes");
    expect(chooseMethod({ single: false, parts: 120, wifi: false }).method).toBe("series");
    const w = chooseMethod({ single: false, parts: 121, wifi: true });
    expect(w.method).toBe("wifi");
    expect(w.reason).toContain("121");
    expect(chooseMethod({ single: false, parts: 500, wifi: false }).method).toBe("file");
  });

  it("says why a method can't be picked", () => {
    const big = { single: false, parts: 200, wifi: false };
    expect(methodBlocked("single", big)).toMatch(/one code/);
    expect(methodBlocked("series", big)).toMatch(/200 codes/);
    expect(methodBlocked("wifi", big)).toMatch(/Windows app/);
    expect(methodBlocked("file", big)).toBeNull();
    expect(methodBlocked("series", { single: true, parts: 1, wifi: true })).toMatch(/one code/);
    expect(seriesAllowed(1)).toBe(false);
    expect(seriesAllowed(120)).toBe(true);
    expect(seriesAllowed(121)).toBe(false);
  });

  it("labels and timing", () => {
    expect(methodLabel("series", 42)).toBe("Series of 42 codes");
    expect(methodLabel("wifi", 0)).toBe("Same Wi-Fi link");
    expect(partLabel(6, 42)).toBe("Part 7 of 42");
    expect(SERIES_RATES[0]).toBe(4);
    expect(frameMs(4)).toBe(250);
    expect(frameMs(1)).toBe(1000);
    expect([nextRate(0), nextRate(1), nextRate(2)]).toEqual([1, 2, 0]);
    expect(SERIES_RATES.map(rateLabel)).toEqual(["4 codes a second", "2 codes a second", "1 code a second"]);
    expect(methodHint("series", 9)).toContain("9 codes");
    expect(loopSeconds(42, 2)).toBe(21);
    expect(loopSeconds(41, 2)).toBe(21);
    expect(loopLabel(21)).toBe("21 s");
    expect(loopLabel(420)).toBe("About 7 minutes");
    expect(loopLabel(60)).toBe("60 s");
    expect(methodTitle("file")).toBe("Save file / USB");
    expect(methodSummary("series", { single: false, parts: 42, wifi: false })).toMatch(/^42 codes/);
    expect(methodSummary("wifi", { single: false, parts: 42, wifi: false })).toMatch(/Windows app/);
    expect(methodSummary("single", { single: false, parts: 42, wifi: true })).toMatch(/one code/);
    expect(methodHint("single", 1)).toMatch(/No Wi-Fi/);
  });
});
