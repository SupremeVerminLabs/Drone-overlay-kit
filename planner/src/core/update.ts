// Update check for the Windows planner: which planner release is newest, where its installer and checksum are, and
// what's new in it. Pure functions over the GitHub releases list; the Windows side (electron/updater.ts) fetches,
// downloads and checks the file. Planner releases are tagged planner-v<version> and are never marked "latest" (the
// drone app's rolling releases share the repository), so the whole list is read rather than /releases/latest.

export const REPO = "SupremeVerminLabs/Drone-overlay-kit";
export const RELEASES_API = `https://api.github.com/repos/${REPO}/releases?per_page=50`;
export const RELEASES_PAGE = `https://github.com/${REPO}/releases`;
const TAG_RE = /^planner-v(\d+)\.(\d+)\.(\d+)$/;
const NOTES_MAX = 6000;

export type Version = [number, number, number];

export interface UpdateInfo {
  version: string;
  tag: string;
  /** What's new, as plain text (the release notes with markdown marks taken out). */
  notes: string;
  publishedAt: string | null;
  installerName: string;
  installerUrl: string;
  installerBytes: number | null;
  sumsUrl: string;
  pageUrl: string;
}

/** "0.3.1" -> [0, 3, 1]; null for anything else. */
export function parseVersion(s: unknown): Version | null {
  if (typeof s !== "string") return null;
  const m = /^(\d+)\.(\d+)\.(\d+)$/.exec(s.trim());
  return m ? [Number(m[1]), Number(m[2]), Number(m[3])] : null;
}

/**
 * The running app's own version, which may be a test build such as "0.4.0-beta.2" (or carry "+build" metadata).
 * base is its x.y.z; prerelease is true for a test build. null for anything that isn't a version at all.
 */
export function parseCurrentVersion(s: unknown): { base: Version; prerelease: boolean } | null {
  if (typeof s !== "string") return null;
  const m = /^(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$/.exec(s.trim());
  return m ? { base: [Number(m[1]), Number(m[2]), Number(m[3])], prerelease: m[4] !== undefined } : null;
}

/**
 * Whether the stable release `newest` (x.y.z) should be offered to an app running `current`. Test builds are compared
 * by their x.y.z base, and count as just below it (as in semver), so 0.4.0-beta.2 is offered 0.4.0 or anything newer
 * but never an older stable such as 0.3.2. Pre-releases themselves are never offered (newestRelease skips them).
 * false when either version can't be read.
 */
export function isNewerThanCurrent(newest: string, current: string): boolean {
  const n = parseVersion(newest);
  const c = parseCurrentVersion(current);
  if (!n || !c) return false;
  const d = compareVersions(n, c.base);
  return d > 0 || (d === 0 && c.prerelease);
}

/** Negative when a is older than b, 0 when equal, positive when newer. */
export function compareVersions(a: Version, b: Version): number {
  for (let i = 0; i < 3; i++) if (a[i] !== b[i]) return a[i] - b[i];
  return 0;
}

/** The download address a planner asset must have: this repository's own release download for that tag. */
export function expectedAssetUrl(tag: string, name: string): string {
  return `https://github.com/${REPO}/releases/download/${tag}/${encodeURIComponent(name)}`;
}

/** Release notes as plain text: markdown bold, code and link marks taken out, trimmed to a sane length. */
export function plainNotes(body: unknown): string {
  if (typeof body !== "string") return "";
  const t = body
    .replace(/\r\n/g, "\n")
    .replace(/\[([^\]]+)\]\([^)]*\)/g, "$1")
    .replace(/\*\*([^*]+)\*\*/g, "$1")
    .replace(/`([^`]+)`/g, "$1")
    .replace(/^#{1,6}\s*/gm, "")
    .replace(/<[^>]*>/g, "")
    .trim();
  return t.length > NOTES_MAX ? `${t.slice(0, NOTES_MAX)}…` : t;
}

/**
 * The newest published planner release, whatever the current version. null when the list has none with both its
 * installer and SHA256SUMS.txt at this repository's own download addresses.
 */
export function newestRelease(releases: unknown): UpdateInfo | null {
  if (!Array.isArray(releases)) return null;
  let best: { v: Version; info: UpdateInfo } | null = null;
  for (const r of releases) {
    if (!r || typeof r !== "object") continue;
    const o = r as Record<string, unknown>;
    if (o.draft === true || o.prerelease === true) continue;
    const tag = typeof o.tag_name === "string" ? o.tag_name : "";
    const m = TAG_RE.exec(tag);
    if (!m) continue;
    const v: Version = [Number(m[1]), Number(m[2]), Number(m[3])];
    const version = v.join(".");
    const assets = Array.isArray(o.assets) ? (o.assets as Record<string, unknown>[]) : [];
    const installerName = `DroneSurvey-Planner-Setup-${version}.exe`;
    const inst = assets.find((a) => a && a.name === installerName);
    const sums = assets.find((a) => a && a.name === "SHA256SUMS.txt");
    if (!inst || !sums) continue;
    if (inst.browser_download_url !== expectedAssetUrl(tag, installerName)) continue;
    if (sums.browser_download_url !== expectedAssetUrl(tag, "SHA256SUMS.txt")) continue;
    const info: UpdateInfo = {
      version, tag, notes: plainNotes(o.body),
      publishedAt: typeof o.published_at === "string" ? o.published_at : null,
      installerName, installerUrl: expectedAssetUrl(tag, installerName),
      installerBytes: typeof inst.size === "number" && Number.isFinite(inst.size) ? inst.size : null,
      sumsUrl: expectedAssetUrl(tag, "SHA256SUMS.txt"),
      pageUrl: `${RELEASES_PAGE}/tag/${tag}`,
    };
    if (!best || compareVersions(v, best.v) > 0) best = { v, info };
  }
  return best?.info ?? null;
}

/** The release to offer: the newest one if it is newer than current, else null. */
export function pickUpdate(releases: unknown, current: string): UpdateInfo | null {
  const n = newestRelease(releases);
  return n && isNewerThanCurrent(n.version, current) ? n : null;
}

/** The SHA-256 for a file name in a SHA256SUMS.txt ("<hex>  name" or "<hex> *name"), lower case, or null. */
export function checksumFor(sums: string, name: string): string | null {
  for (const line of sums.split(/\r?\n/)) {
    const m = /^([0-9a-fA-F]{64})\s+\*?(.+?)\s*$/.exec(line);
    if (m && m[2] === name) return m[1].toLowerCase();
  }
  return null;
}
