// Planner update check: which release is newest, where its files are, and the checksum lookup.
import { describe, it, expect } from "vitest";
import { checksumFor, compareVersions, expectedAssetUrl, newestRelease, parseVersion, pickUpdate, plainNotes } from "../src/core/update";

const R = "https://github.com/SupremeVerminLabs/Drone-overlay-kit/releases/download";
function rel(v: string, extra: Record<string, unknown> = {}) {
  const tag = `planner-v${v}`;
  return {
    tag_name: tag, draft: false, prerelease: false, published_at: "2026-12-25T07:18:00Z", body: `**What's new**\nThings in ${v}.`,
    assets: [
      { name: `DroneSurvey-Planner-Setup-${v}.exe`, size: 110_000_000, browser_download_url: `${R}/${tag}/DroneSurvey-Planner-Setup-${v}.exe` },
      { name: "SHA256SUMS.txt", size: 102, browser_download_url: `${R}/${tag}/SHA256SUMS.txt` },
    ],
    ...extra,
  };
}
// the drone app's rolling releases share the repository
const apk = { tag_name: "latest", draft: false, prerelease: false, assets: [{ name: "DroneSurvey-latest.apk", browser_download_url: `${R}/latest/DroneSurvey-latest.apk` }] };

describe("planner update check", () => {
  it("compares versions by number, not text", () => {
    expect(compareVersions(parseVersion("0.10.0")!, parseVersion("0.9.9")!)).toBeGreaterThan(0);
    expect(compareVersions(parseVersion("0.3.1")!, parseVersion("0.3.1")!)).toBe(0);
    expect(parseVersion("v0.3.1")).toBeNull();
    expect(parseVersion("0.3")).toBeNull();
  });

  it("finds the newest planner release among the drone app's, ignoring drafts and pre-releases", () => {
    const list = [apk, rel("0.3.0"), rel("0.3.1"), rel("0.4.0", { draft: true }), rel("0.5.0", { prerelease: true }), rel("0.1.0")];
    const n = newestRelease(list)!;
    expect(n.version).toBe("0.3.1");
    expect(n.installerUrl).toBe(expectedAssetUrl("planner-v0.3.1", "DroneSurvey-Planner-Setup-0.3.1.exe"));
    expect(n.sumsUrl).toBe(`${R}/planner-v0.3.1/SHA256SUMS.txt`);
    expect(n.notes).toBe("What's new\nThings in 0.3.1.");
    expect(n.installerBytes).toBe(110_000_000);
  });

  it("offers an update only when it is newer than the running version", () => {
    const list = [rel("0.3.0"), rel("0.3.1")];
    expect(pickUpdate(list, "0.3.0")?.version).toBe("0.3.1");
    expect(pickUpdate(list, "0.3.1")).toBeNull();
    expect(pickUpdate(list, "0.4.0")).toBeNull();
    expect(pickUpdate("not a list", "0.3.0")).toBeNull();
  });

  it("refuses a release whose files point anywhere but this repository's own downloads", () => {
    const bad = rel("0.9.0");
    (bad.assets[0] as Record<string, unknown>).browser_download_url = "https://example.com/DroneSurvey-Planner-Setup-0.9.0.exe";
    expect(newestRelease([rel("0.3.1"), bad])!.version).toBe("0.3.1");
    const noSums = rel("0.9.1");
    noSums.assets = noSums.assets.slice(0, 1);
    expect(newestRelease([rel("0.3.1"), noSums])!.version).toBe("0.3.1");
    const wrongTag = rel("0.9.2");
    (wrongTag as Record<string, unknown>).tag_name = "planner-v0.9.2-beta";
    expect(newestRelease([rel("0.3.1"), wrongTag])!.version).toBe("0.3.1");
  });

  it("reads the checksum line for the installer from SHA256SUMS.txt", () => {
    const hex = "5ef9c0fa4d02f10e7a56f9438cb9d50eb09e14bd9348df8323b52c3d3c478a57";
    expect(checksumFor(`${hex.toUpperCase()} *DroneSurvey-Planner-Setup-0.3.1.exe\r\n`, "DroneSurvey-Planner-Setup-0.3.1.exe")).toBe(hex);
    expect(checksumFor(`${hex}  DroneSurvey-Planner-Setup-0.3.1.exe`, "DroneSurvey-Planner-Setup-0.3.1.exe")).toBe(hex);
    expect(checksumFor(`${hex}  Other.exe`, "DroneSurvey-Planner-Setup-0.3.1.exe")).toBeNull();
    expect(checksumFor("abc  DroneSurvey-Planner-Setup-0.3.1.exe", "DroneSurvey-Planner-Setup-0.3.1.exe")).toBeNull();
  });

  it("shows release notes as plain text", () => {
    expect(plainNotes("## New\n**Bold** and `code` and [a link](https://x.y) <b>tag</b>")).toBe("New\nBold and code and a link tag");
    expect(plainNotes(undefined)).toBe("");
    expect(plainNotes("x".repeat(7000)).length).toBeLessThanOrEqual(6001);
  });
});
