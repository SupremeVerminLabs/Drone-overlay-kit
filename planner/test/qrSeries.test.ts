// Send to phone without Wi-Fi (docs/MISSION_TRANSFER.md, format DSQ1): the exact text of a code, cutting the blob into a
// series, the version-25 rule for one code, the automatic method pick, and a full round trip (inflate back, hash).
import { describe, it, expect } from "vitest";
import { createHash, randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";
import { inflateRawSync } from "node:zlib";
import { byteCapacityM, encodeQr } from "../src/core/qr";
import {
  base64url, chooseMethod, methodHint, nextRate, rateLabel, chunkBlob, deflateRaw, dsqText, fitsSingle, fromBase64url, frameMs, inflateRaw, methodBlocked, methodLabel,
  loopLabel, loopSeconds, methodSummary, methodTitle, packMission, partLabel, seriesAllowed, seriesCodes, sha256Hex, singleCode, unpackCodes, DSQ_MAX_BYTES, SERIES_CHUNK, SERIES_MAX_PARTS,
  SERIES_RATES, SINGLE_MAX_VERSION,
} from "../src/core/qrSeries";

const SHA = "ab".repeat(32);
const sample = new Uint8Array(readFileSync(new URL("../../core/src/test/resources/missions/sample.dsmission", import.meta.url)));
const shaOf = (b: Uint8Array) => createHash("sha256").update(b).digest("hex");

describe("base64url", () => {
  it("matches Node's base64url (no padding) for every tail length, and decodes back", () => {
    for (let n = 0; n < 70; n++) {
      const b = Uint8Array.from({ length: n }, (_, i) => (i * 37 + n * 11) & 255);
      const e = base64url(b);
      expect(e).toBe(Buffer.from(b).toString("base64url"));
      expect(e).not.toContain("=");
      expect(Array.from(fromBase64url(e))).toEqual(Array.from(b));
    }
  });

  it("refuses other characters and impossible lengths", () => {
    expect(() => fromBase64url("ab+c")).toThrow();
    expect(() => fromBase64url("abcd=")).toThrow();
    expect(() => fromBase64url("abcde")).toThrow();
  });
});

describe("the code text", () => {
  it("has the exact DSQ1 shape", () => {
    const t = dsqText(3, 12, { sha256: SHA, size: 48213, name: "North-Bench" }, "xZbd-_09");
    expect(t).toBe(`DSQ1:3/12:${SHA}:48213:North-Bench:xZbd-_09`);
    expect(dsqText(1, 1, { sha256: SHA, size: 1, name: "m" }, "A")).toBe(`DSQ1:1/1:${SHA}:1:m:A`);
  });

  it("refuses bad parts, hashes, sizes, names and chunks", () => {
    const m = { sha256: SHA, size: 10, name: "m" };
    expect(() => dsqText(0, 1, m, "A")).toThrow();
    expect(() => dsqText(2, 1, m, "A")).toThrow();
    expect(() => dsqText(1, 1, { ...m, sha256: SHA.toUpperCase() }, "A")).toThrow();
    expect(() => dsqText(1, 1, { ...m, size: 0 }, "A")).toThrow();
    expect(() => dsqText(1, 1, { ...m, name: "a b" }, "A")).toThrow();
    expect(() => dsqText(1, 1, { ...m, name: "x".repeat(65) }, "A")).toThrow();
    expect(() => dsqText(1, 1, m, "")).toThrow();
    expect(() => dsqText(1, 1, m, "a=")).toThrow();
  });
});

describe("chunking", () => {
  it("cuts the blob into equal slices with a shorter last one", () => {
    const blob = "A".repeat(700 * 3 + 5);
    const c = chunkBlob(blob);
    expect(c.map((s) => s.length)).toEqual([700, 700, 700, 5]);
    expect(c.join("")).toBe(blob);
    expect(chunkBlob("A".repeat(1400)).map((s) => s.length)).toEqual([700, 700]);
    expect(() => chunkBlob("")).toThrow();
    expect(SERIES_CHUNK).toBe(700);
  });

  it("numbers the series from 1 and repeats the mission's details in every code", () => {
    const m = { sha256: SHA, size: 9999, name: "Ridge", blob: "B".repeat(1500) };
    const codes = seriesCodes(m);
    expect(codes).toHaveLength(3);
    expect(codes[0]).toBe(`DSQ1:1/3:${SHA}:9999:Ridge:${"B".repeat(700)}`);
    expect(codes[2]).toBe(`DSQ1:3/3:${SHA}:9999:Ridge:${"B".repeat(100)}`);
  });

  it("every series code fits a QR code a phone can read", () => {
    const m = { sha256: SHA, size: DSQ_MAX_BYTES, name: "x".repeat(64), blob: "C".repeat(700 * SERIES_MAX_PARTS) };
    const codes = seriesCodes(m);
    expect(codes).toHaveLength(120);
    for (const c of [codes[0], codes[119]]) expect(encodeQr(c).version).toBeLessThanOrEqual(SINGLE_MAX_VERSION);
  });
});

describe("one code: the version 25 rule", () => {
  it("fits when the whole text fits version 25 at level M (997 bytes)", () => {
    expect(byteCapacityM(25)).toBe(997);
    expect(fitsSingle("x".repeat(997))).toBe(true);
    expect(fitsSingle("x".repeat(998))).toBe(false);
    const head = dsqText(1, 1, { sha256: SHA, size: 1, name: "m" }, "A").length - 1;
    const fits = { sha256: SHA, size: 1, name: "m", blob: "A".repeat(997 - head) };
    expect(singleCode(fits)?.length).toBe(997);
    expect(encodeQr(singleCode(fits)!).version).toBe(25);
    expect(singleCode({ ...fits, blob: fits.blob + "A" })).toBeNull();
  });
});

describe("round trip", () => {
  it("packs the sample mission and gets the exact bytes back from a series in any order", async () => {
    const m = await packMission("Bottle Hill.dsmission", sample);
    expect(m.name).toBe("Bottle-Hill");
    expect(m.size).toBe(sample.length);
    expect(m.sha256).toBe(shaOf(sample));
    expect(Array.from(inflateRawSync(Buffer.from(m.blob, "base64url")))).toEqual(Array.from(sample)); // zlib agrees it's raw DEFLATE
    const codes = seriesCodes(m, 300);
    expect(codes.length).toBeGreaterThan(2);
    const shuffled = [...codes].reverse().concat(codes[1]); // any order, with a repeat
    expect(Array.from(await unpackCodes(shuffled))).toEqual(Array.from(sample));
  });

  it("a small mission goes in one code and comes back", async () => {
    const small = new TextEncoder().encode(JSON.stringify({ format: "dronesurvey-mission", version: 1, name: "Tiny", route: [{ lat: 38.9, lon: -120.8, altM: 40 }] }));
    const m = await packMission("Tiny", small);
    const one = singleCode(m)!;
    expect(one.startsWith(`DSQ1:1/1:${shaOf(small)}:${small.length}:Tiny:`)).toBe(true);
    expect(Array.from(await unpackCodes([one]))).toEqual(Array.from(small));
  });

  it("random (incompressible) data survives too", async () => {
    const bytes = new Uint8Array(randomBytes(5000));
    const m = await packMission("r", bytes);
    expect(singleCode(m)).toBeNull();
    expect(Array.from(await unpackCodes(seriesCodes(m)))).toEqual(Array.from(bytes));
  });

  it("refuses a changed part, a missing part and an inflate past the cap", async () => {
    const m = await packMission("Bottle Hill", sample);
    const codes = seriesCodes(m, 300);
    await expect(unpackCodes(codes.slice(1))).rejects.toThrow(/Missing/);
    const bad = codes.map((c, i) => (i === 1 ? c.replace(/:([A-Za-z0-9_-])([A-Za-z0-9_-]*)$/, (_s, a: string, b: string) => `:${a === "A" ? "B" : "A"}${b}`) : c));
    await expect(unpackCodes(bad)).rejects.toThrow();
    const zeros = await deflateRaw(new Uint8Array(100_000));
    await expect(inflateRaw(zeros, 50_000)).rejects.toThrow(/Too big/);
    expect((await inflateRaw(zeros)).length).toBe(100_000);
  });

  it("hashes like Node's crypto", async () => {
    expect(await sha256Hex(sample)).toBe(shaOf(sample));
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
