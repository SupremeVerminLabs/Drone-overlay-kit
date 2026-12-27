import { describe, expect, it } from "vitest";
import { buildNpy, isHeightType, parseNpyHeader, parseNpyTile, poolMax2 } from "../src/core/npy";

describe("parseNpyHeader", () => {
  it("reads version 1 and 2 headers", () => {
    const a = parseNpyHeader(buildNpy("<f4", [2, 3, 4], new Float32Array(24)));
    expect(a.descr).toBe("<f4");
    expect(a.fortranOrder).toBe(false);
    expect(a.shape.join(",")).toBe("2,3,4");
    expect(a.dataOffset % 64).toBe(0);
    const b = parseNpyHeader(buildNpy("<i2", [5, 6], new Int16Array(30), 2));
    expect(b.shape.join(",")).toBe("5,6");
    expect(b.descr).toBe("<i2");
  });

  it("refuses things that aren't NumPy files", () => {
    expect(() => parseNpyHeader(new TextEncoder().encode("<html>404</html>"))).toThrow(/not a NumPy file/);
    const bad = buildNpy("<f4", [2, 2], new Float32Array(4));
    bad[6] = 9;
    expect(() => parseNpyHeader(bad)).toThrow(/version 9/);
    expect(() => parseNpyHeader(bad.subarray(0, 9))).toThrow(/not a NumPy file/);
  });
});

describe("parseNpyTile", () => {
  it("uses band 0 as data and the last band as the mask", () => {
    // 2 bands (data, mask) of 2x2: the masked cell and NaN become no data.
    const data = [1.5, 2.5, NaN, 4, /* mask */ 255, 0, 255, 255];
    const t = parseNpyTile(buildNpy("<f4", [2, 2, 2], data));
    expect(t.width).toBe(2);
    expect(t.height).toBe(2);
    expect(t.bands).toBe(2);
    expect(t.values[0]).toBe(1.5);
    expect(Number.isNaN(t.values[1])).toBe(true);
    expect(Number.isNaN(t.values[2])).toBe(true);
    expect(t.values[3]).toBe(4);
  });

  it("has no mask for (H, W) and (1, H, W)", () => {
    const a = parseNpyTile(buildNpy("<f4", [2, 2], [0, 1, 2, 3]));
    expect(Array.from(a.values).join(",")).toBe("0,1,2,3");
    const b = parseNpyTile(buildNpy("<f4", [1, 2, 2], [0, 0, 2, 3]));
    expect(Array.from(b.values).join(",")).toBe("0,0,2,3"); // 0 is a real height (ground), not a mask
  });

  it("treats -9999 and huge negatives as no data; reads float64, int16, uint8 and big-endian", () => {
    const f8 = parseNpyTile(buildNpy("<f8", [1, 3], [5, -9999, -3.4e38]));
    expect(f8.values[0]).toBe(5);
    expect(Number.isNaN(f8.values[1])).toBe(true);
    expect(Number.isNaN(f8.values[2])).toBe(true);
    const i2 = parseNpyTile(buildNpy("<i2", [2, 1, 2], [12, -3, 255, 0]));
    expect(i2.values[0]).toBe(12);
    expect(Number.isNaN(i2.values[1])).toBe(true);
    const u1 = parseNpyTile(buildNpy("|u1", [1, 2], [7, 200]));
    expect(u1.values[1]).toBe(200);
    const be = parseNpyTile(buildNpy(">f4", [1, 2], [1.25, 30]));
    expect(be.values[0]).toBe(1.25);
    expect(be.values[1]).toBe(30);
  });

  it("refuses Fortran order, odd shapes, unknown types and cut data", () => {
    const f = buildNpy("<f4", [2, 2], [1, 2, 3, 4]);
    const txt = new TextDecoder("latin1").decode(f);
    const fortran = new Uint8Array(f);
    const at = txt.indexOf("False");
    "True ".split("").forEach((ch, i) => { fortran[at + i] = ch.charCodeAt(0); });
    expect(() => parseNpyTile(fortran)).toThrow(/Fortran/);
    expect(() => parseNpyTile(buildNpy("<f4", [4], [1, 2, 3, 4]))).toThrow(/dimensions/);
    expect(() => parseNpyTile(buildNpy("<f4", [2, 2], [1, 2, 3, 4]).subarray(0, 140))).toThrow(/cut short/);
    const c8 = buildNpy("<f4", [1, 1], [1]);
    const t8 = new TextDecoder("latin1").decode(c8);
    const c = new Uint8Array(c8);
    const k = t8.indexOf("<f4");
    "<c8".split("").forEach((ch, i) => { c[k + i] = ch.charCodeAt(0); });
    expect(() => parseNpyTile(c)).toThrow(/isn't supported/);
  });

  it("tells height types from rendered colours", () => {
    expect(isHeightType("<f4")).toBe(true);
    expect(isHeightType("<f8")).toBe(true);
    expect(isHeightType("<i2")).toBe(true);
    expect(isHeightType("|u1")).toBe(false);
    expect(isHeightType("<u2")).toBe(false);
  });
});

describe("poolMax2", () => {
  it("keeps the highest of each 2x2 block and never lowers a height", () => {
    const v = new Float32Array([1, 2, 3, 0, 4, 5, 9, 0, 7, 1, 2, 2, 0, 3, 1, 8]);
    const p = poolMax2(v, 4, 4);
    expect(p.width).toBe(2);
    expect(Array.from(p.values).join(",")).toBe("5,9,7,8");
  });

  it("makes a block with any no-data cell no data, and handles odd sizes", () => {
    const v = new Float32Array([1, NaN, 3, 4, 5, 6]); // 3 x 2
    const p = poolMax2(v, 3, 2);
    expect(p.width).toBe(2);
    expect(p.height).toBe(1);
    expect(Number.isNaN(p.values[0])).toBe(true);
    expect(p.values[1]).toBe(6);
  });
});
