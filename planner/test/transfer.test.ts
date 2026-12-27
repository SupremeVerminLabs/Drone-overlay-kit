// Send to phone (docs/MISSION_TRANSFER.md): which addresses may be shared on, the file name in the URL, and the URL
// shape the phone accepts.
import { describe, it, expect } from "vitest";
import { formatBytes, formatCountdown, fromHex, isPrivateIPv4, isSha256Hex, isToken, parseIPv4, privateIPv4s, toHex, transferFileName, transferPath, transferUrl, urlAddress, TRANSFER_MAX_BYTES, TRANSFER_MS } from "../src/core/transfer";

const TOKEN = "0123456789abcdef0123456789abcdef";
const SHA = "ab".repeat(32);

describe("private IPv4 filter", () => {
  it("accepts only 10/8, 172.16/12 and 192.168/16", () => {
    for (const a of ["10.0.0.1", "10.255.255.254", "172.16.0.1", "172.31.255.1", "192.168.0.1", "192.168.137.1"]) expect(isPrivateIPv4(a)).toBe(true);
    for (const a of ["127.0.0.1", "169.254.10.2", "172.15.0.1", "172.32.0.1", "192.169.0.1", "8.8.8.8", "100.64.0.1", "0.0.0.0", "255.255.255.255"]) expect(isPrivateIPv4(a)).toBe(false);
  });

  it("refuses anything that isn't a plain dotted IPv4 literal", () => {
    for (const a of ["", "10.0.0", "10.0.0.1.2", "10.0.0.256", "010.0.0.1", "10.0.0.01", " 10.0.0.1", "10.0.0.1 ", "10.0.0.-1", "0x0a.0.0.1", "fe80::1", "::ffff:192.168.1.2", "localhost", "10.0.0.1:80"]) {
      expect(isPrivateIPv4(a)).toBe(false);
    }
    expect(parseIPv4("192.168.1.20")).toEqual([192, 168, 1, 20]);
    expect(parseIPv4("192.168.1")).toBeNull();
  });

  it("lists the PC's private IPv4 addresses, home networks first, without loopback, IPv6, public or duplicates", () => {
    const list = privateIPv4s({
      lo: [{ address: "127.0.0.1", family: "IPv4", internal: true }, { address: "::1", family: "IPv6", internal: true }],
      vEthernet: [{ address: "172.20.112.1", family: "IPv4", internal: false }],
      Ethernet: [{ address: "10.1.0.4", family: 4, internal: false }, { address: "fe80::1", family: "IPv6", internal: false }],
      "Wi-Fi": [{ address: "192.168.1.20", family: "IPv4", internal: false }, { address: "203.0.113.5", family: "IPv4", internal: false }],
      dup: [{ address: "192.168.1.20", family: "IPv4", internal: false }],
      gone: undefined,
    });
    expect(list).toEqual(["192.168.1.20", "10.1.0.4", "172.20.112.1"]);
    expect(privateIPv4s({ lo: [{ address: "127.0.0.1", family: "IPv4", internal: true }] })).toEqual([]);
  });
});

describe("file name in the URL", () => {
  it("keeps letters, digits, - and _ only", () => {
    expect(transferFileName("North Bench")).toBe("North-Bench");
    expect(transferFileName("North Bench (edited).dsmission")).toBe("North-Bench-edited");
    expect(transferFileName("../../etc/passwd")).toBe("etc-passwd");
    expect(transferFileName("Café Ridge #2")).toBe("Cafe-Ridge-2");
    expect(transferFileName("a/b\\c?d#e%20f")).toBe("a-b-c-d-e-20f");
    expect(transferFileName("survey_2026-12-26")).toBe("survey_2026-12-26");
  });

  it("falls back to 'mission' and stays 64 characters or fewer", () => {
    expect(transferFileName("")).toBe("mission");
    expect(transferFileName("   ")).toBe("mission");
    expect(transferFileName("山")).toBe("mission");
    expect(transferFileName(".dsmission")).toBe("mission");
    const long = transferFileName(`${"a".repeat(63)} b c d`);
    expect(long.length).toBeLessThanOrEqual(64);
    expect(long).toMatch(/^[A-Za-z0-9_-]+$/);
    expect(long.endsWith("-")).toBe(false);
  });
});

describe("transfer URL", () => {
  it("has the contract's shape", () => {
    const url = transferUrl({ host: "192.168.1.20", port: 51234, token: TOKEN, fileName: "North Bench", sha256: SHA, size: 48213 });
    expect(url).toBe(`http://192.168.1.20:51234/m/${TOKEN}/North-Bench.dsmission#v=1&sha256=${SHA}&size=48213`);
    expect(url).toMatch(/^http:\/\/(10|172|192)\.[0-9.]+:[0-9]+\/m\/[0-9a-f]{32}\/[A-Za-z0-9_-]{1,64}\.dsmission#v=1&sha256=[0-9a-f]{64}&size=[0-9]+$/);
    expect(urlAddress(url)).toBe("192.168.1.20:51234");
    expect(transferPath(TOKEN, "x y")).toBe(`/m/${TOKEN}/x-y.dsmission`);
  });

  it("refuses public addresses, bad ports, tokens and hashes", () => {
    const ok = { host: "10.0.0.2", port: 8080, token: TOKEN, fileName: "m", sha256: SHA, size: 1 };
    expect(() => transferUrl({ ...ok, host: "8.8.8.8" })).toThrow();
    expect(() => transferUrl({ ...ok, host: "127.0.0.1" })).toThrow();
    expect(() => transferUrl({ ...ok, port: 0 })).toThrow();
    expect(() => transferUrl({ ...ok, port: 70000 })).toThrow();
    expect(() => transferUrl({ ...ok, token: TOKEN.toUpperCase() })).toThrow();
    expect(() => transferUrl({ ...ok, token: TOKEN.slice(1) })).toThrow();
    expect(() => transferUrl({ ...ok, sha256: SHA.slice(2) })).toThrow();
    expect(() => transferUrl({ ...ok, size: -1 })).toThrow();
  });

  it("checks tokens and hashes", () => {
    expect(isToken(TOKEN)).toBe(true);
    expect(isToken("g".repeat(32))).toBe(false);
    expect(isSha256Hex(SHA)).toBe(true);
    expect(isSha256Hex(SHA.toUpperCase())).toBe(false);
  });
});

describe("helpers", () => {
  it("hex round trip", () => {
    const b = Uint8Array.from([0, 1, 15, 16, 127, 128, 254, 255]);
    expect(toHex(b)).toBe("00010f107f80feff");
    expect(Array.from(fromHex("00010f107f80feff"))).toEqual(Array.from(b));
    expect(Array.from(fromHex("ABcd"))).toEqual([0xab, 0xcd]);
    expect(() => fromHex("abc")).toThrow();
    expect(() => fromHex("zz")).toThrow();
  });

  it("countdown, size and the limits from the contract", () => {
    expect(TRANSFER_MS).toBe(600000);
    expect(TRANSFER_MAX_BYTES).toBe(5 * 1024 * 1024);
    expect(formatCountdown(600000)).toBe("10:00");
    expect(formatCountdown(59001)).toBe("1:00");
    expect(formatCountdown(1)).toBe("0:01");
    expect(formatCountdown(-5)).toBe("0:00");
    expect(formatBytes(900)).toBe("900 bytes");
    expect(formatBytes(48213)).toBe("47 KB");
    expect(formatBytes(1300000)).toBe("1.2 MB");
  });
});
