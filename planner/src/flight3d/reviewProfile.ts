// The height profile under the 3D view's review list, drawn from the samples the list was read from, so the two can't
// disagree. Bare ground and the lidar surface are separate lines; neither is joined across a place it isn't known.
import type { ClearanceReview } from "../core/clearanceReview";
import { surfaceRuns } from "../ui/profile";

const W = 1000, H = 100;

export function profileSvg(r: ClearanceReview): string {
  const s = r.samples, total = r.cumM[r.cumM.length - 1];
  if (s.length < 2 || !(total > 0)) return "";
  const hs = s.flatMap((p) => [p.groundM, p.surfaceM, p.droneM]).filter((v): v is number => v != null && Number.isFinite(v));
  const lo = Math.min(...hs), span = Math.max(10, Math.max(...hs) - lo) * 1.1;
  const X = (d: number) => ((d / total) * W).toFixed(1), Y = (h: number) => (H - 3 - ((h - lo) / span) * (H - 6)).toFixed(1);
  /** A line through the samples where v is known, broken wherever it isn't. */
  const line = (v: (i: number) => number | null, look: string) => {
    let d = "", pen = false;
    for (let i = 0; i < s.length; i++) {
      const h = v(i);
      if (h == null || !Number.isFinite(h)) { pen = false; continue; }
      d += `${pen ? "L" : "M"}${X(s[i].distM)} ${Y(h)}${pen ? "" : "h0"}`; // h0: a single known sample still shows as a dot
      pen = true;
    }
    return d && `<path d="${d}" fill="none" vector-effect="non-scaling-stroke" ${look}/>`;
  };
  const mid = (i: number, j: number) => (s[Math.max(0, i)].distM + s[Math.min(s.length - 1, j)].distM) / 2;
  const unknown = surfaceRuns(s.map((p) => ({ ...p, unknown: p.unknown || p.groundM == null }))).filter((u) => u.kind === "unknown")
    .map((u) => `<rect x="${X(mid(u.from - 1, u.from))}" width="${Math.max(3, Number(X(mid(u.to, u.to + 1))) - Number(X(mid(u.from - 1, u.from)))).toFixed(1)}" y="0" height="${H}" fill="#ff6b6b" opacity="0.28"/>`).join("");
  const isLow = (i: number) => { const top = Math.max(s[i].groundM ?? -Infinity, s[i].surfaceM ?? -Infinity); return Number.isFinite(top) && s[i].droneM - top < r.thresholdM; };
  return `<svg role="img" aria-label="Height profile along the path. Click it to jump there." viewBox="0 0 ${W} ${H}" preserveAspectRatio="none" style="display:block;width:100%;height:64px;background:#0a1621;border-radius:8px;cursor:pointer">`
    + unknown
    + line((i) => s[i].groundM, 'stroke="#b08a5a" stroke-width="2"')
    + line((i) => s[i].surfaceM, 'stroke="#5fbf60" stroke-width="1.5" stroke-linecap="round"')
    + line((i) => s[i].droneM, 'stroke="#57ffe0" stroke-width="2"')
    + line((i) => (isLow(i) ? s[i].droneM : null), 'stroke="#ff7a6b" stroke-width="4" stroke-linecap="round"')
    // Lines, towers and buildings on the list aren't in the lidar surface line, so each gets its own tick.
    + r.spots.filter((p) => p.at && (p.kind === "wire" || p.kind === "obstacle")).map((p) => {
      const c = r.cumM, x = X(c[p.at!.leg] + (c[p.at!.leg + 1] - c[p.at!.leg]) * p.at!.t);
      return `<path data-tick d="M${x} 0V${H}" stroke="#ffc04a" stroke-width="2" stroke-dasharray="3 3" vector-effect="non-scaling-stroke"/>`;
    }).join("")
    + `<line data-head x1="0" x2="0" y1="0" y2="${H}" stroke="#fff" vector-effect="non-scaling-stroke"/></svg>`;
}

/** What the profile's colours mean. */
export const PROFILE_KEY = `<p class="hint3"><span style="color:#57ffe0">━ Path</span>　<span style="color:#ff7a6b">━ Path, low</span>　<span style="color:#5fbf60">━ Lidar surface</span>　<span style="color:#b08a5a">━ Bare ground</span>　<span style="color:#ffc04a">┆ Listed line, tower or building</span>　<span style="color:#ff9c9c">■ Unknown</span></p>`;
