// Height profile under the map (pack 07): the route's height above the takeoff, the sampled ground under it, the
// route spots (H = takeoff), legs with a height check in orange, hatched spans where no ground data was found (the
// ground trace is never joined across a gap, so a gap can't read as clear ground), a batch edit's proposed heights as a
// dashed line, and the check last located on the map as a band.
import type { ElevationFn, LatLon, RouteWaypoint } from "../core/types";
import { profile, type ProfileSample } from "../core/heights";
import type { Check, CheckLocation } from "../core/checks";
import { entryUnit, fmtShortDistance, toEntry } from "./units";
import type { SurfaceProfileSample } from "../core/surface";

/** Most spot labels on the distance axis before it switches to distances. */
const MAX_SPOT_LABELS = 24;

function css(name: string, fallback: string): string {
  const v = getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  return v || fallback;
}

/**
 * For each sample, the route spot that ends the leg it lies on (the next endpoint at or after it), so a leg can be
 * coloured. Exported for tests.
 */
/** Battery part colours, the same as the map's route line (ui/mapStyle.ts). */
export const PART_COLORS = ["#F4F5F5", "#9BC3D5", "#D4AE94", "#A9CDB8"];

export function legEnds(s: Pick<ProfileSample, "endpoint" | "spot">[]): number[] {
  const out = new Array<number>(s.length);
  let next = -2;
  for (let i = s.length - 1; i >= 0; i--) {
    if (s[i].endpoint && s[i].spot !== undefined) next = s[i].spot as number;
    out[i] = next;
  }
  return out;
}

export class ProfileStrip {
  private samples: ProfileSample[] = [];
  private proposal: ProfileSample[] | null = null;
  private canvas: HTMLCanvasElement;
  private note: HTMLElement;
  private noteWrap: HTMLElement | null;
  private groundKnown = false;
  private base = 0;
  private step = 10;
  private takeoff: LatLon | null = null;
  private elev: ElevationFn | null = null;
  private checkLegs = new Set<string>();
  private focus: CheckLocation | null = null;
  /** Above-obstacles mode: highest surface within the buffer along the route (null in ground mode). */
  private surface: SurfaceProfileSample[] | null = null;
  /** Distance from the profile's start (the takeoff) to the surface samples' start (the first spot). */
  private surfaceOffsetM = 0;
  /** Split by battery: route indexes where parts 2, 3… start (drawn as dashed dividers with "Part n"). */
  private partStarts: number[] = [];
  /** Start from spot (display only): legs before this route index are drawn dashed as flown; null = none. */
  private startAt: number | null = null;

  constructor(private readonly root: HTMLElement) {
    this.canvas = root.querySelector("canvas") as HTMLCanvasElement;
    this.note = root.querySelector(".profile-note") as HTMLElement;
    this.noteWrap = root.querySelector(".profile-note-wrap");
    new ResizeObserver(() => this.draw()).observe(this.canvas);
  }

  private sample(route: RouteWaypoint[]): ProfileSample[] {
    return route.length ? profile(route, this.takeoff, this.elev, this.step) : [];
  }

  update(route: RouteWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null, checks: Check[] = []): void {
    // Long routes: sample every 10 m but never more than about 3000 samples.
    let total = 0;
    for (let i = 1; i < route.length; i++) total += Math.hypot(route[i].lat - route[i - 1].lat, (route[i].lon - route[i - 1].lon) * Math.cos((route[i].lat * Math.PI) / 180)) * 111320;
    this.step = Math.max(10, total / 3000);
    this.takeoff = takeoff;
    this.elev = elev;
    this.samples = this.sample(route);
    const tg = takeoff && elev ? elev(takeoff) : null;
    this.groundKnown = this.samples.some((s) => s.groundM != null) && tg != null && Number.isFinite(tg);
    this.base = this.groundKnown ? (tg as number) : 0;
    this.checkLegs = new Set(checks
      .filter((c) => c.location?.kind === "leg" && c.level !== "info" && !c.id.startsWith("gap:"))
      .map((c) => `${c.location!.from}:${c.location!.to}`));
    this.draw();
  }

  /** A batch edit's proposed route (dashed), or null to clear it. */
  setProposal(route: RouteWaypoint[] | null): void {
    this.proposal = route && route.length ? this.sample(route) : null;
    this.root.querySelector<HTMLElement>("#lg-proposal")?.toggleAttribute("hidden", !this.proposal);
    this.draw();
  }

  /** Where each battery-split part after the first starts (route indexes); empty clears the dividers. */
  setParts(starts: number[]): void {
    if (starts.join() === this.partStarts.join()) return;
    this.partStarts = starts.slice();
    this.draw();
  }

  /** Start from spot: the route index the pilot picked (legs before it dashed), or null to clear. */
  setStart(i: number | null): void {
    if (i === this.startAt) return;
    this.startAt = i;
    this.draw();
  }

  /** The check last located on the map, shown as a band (null clears it). */
  setFocus(loc: CheckLocation | null): void {
    this.focus = loc;
    this.draw();
  }

  private setNote(text: string, warn = false): void {
    this.note.textContent = text;
    this.note.title = text;
    this.noteWrap?.classList.toggle("warn", warn);
  }

  /** Above-obstacles mode: the surface within the buffer (null clears it). offsetM: takeoff to the first spot. */
  setSurface(samples: SurfaceProfileSample[] | null, offsetM = 0): void {
    this.surface = samples && samples.length > 1 ? samples : null;
    this.surfaceOffsetM = offsetM;
    const runs = this.surface ? surfaceRuns(this.surface) : [];
    this.root.querySelector<HTMLElement>("#lg-surface")?.toggleAttribute("hidden", !this.surface);
    this.root.querySelector<HTMLElement>("#lg-unknown")?.toggleAttribute("hidden", !runs.some((r) => r.kind === "unknown"));
    this.root.querySelector<HTMLElement>("#lg-assumed")?.toggleAttribute("hidden", !runs.some((r) => r.kind === "assumed"));
    this.draw();
  }

  /**
   * The surface line (treetops, roofs within the buffer) under the drone line; stretches with no lidar hatched red and
   * labelled Unknown (never a colour that reads as OK); stretches using the pilot's assumed height dashed and labelled.
   */
  private drawSurface(ctx: CanvasRenderingContext2D, X: (d: number) => number, Y: (m: number) => number, rel: (m: number) => number, top: number, yBottom: number): void {
    const s = this.surface;
    if (!s || !this.groundKnown) return;
    const off = this.surfaceOffsetM;
    const surf = css("--surface-model", "#d7a8ff"), danger = css("--danger", "#ff6b6b");
    const x = (i: number) => X(s[i].distM + off);
    const runs = surfaceRuns(s);
    ctx.save();
    for (const r of runs) {
      if (r.kind === "unknown") {
        const x0 = r.from > 0 ? (x(r.from - 1) + x(r.from)) / 2 : x(r.from);
        const x1 = r.to + 1 < s.length ? (x(r.to) + x(r.to + 1)) / 2 : x(r.to);
        const bw = Math.max(3, x1 - x0), bh = yBottom - top;
        ctx.save();
        ctx.fillStyle = "rgba(255, 107, 107, 0.12)";
        ctx.fillRect(x0, top, bw, bh);
        ctx.beginPath();
        ctx.rect(x0, top, bw, bh);
        ctx.clip();
        ctx.beginPath();
        for (let xx = x0 - bh; xx < x0 + bw; xx += 6) { ctx.moveTo(xx, top); ctx.lineTo(xx + bh, yBottom); }
        ctx.strokeStyle = "rgba(255, 107, 107, 0.6)";
        ctx.lineWidth = 1.2;
        ctx.stroke();
        ctx.restore();
        if (bw > 64) {
          ctx.fillStyle = danger;
          ctx.textAlign = "center";
          ctx.fillText("Unknown", x0 + bw / 2, top + 14);
        }
        continue;
      }
      const a = Math.max(0, r.from - 1), b = r.to;
      // Join to the neighbour on the left only when it is known too, so a gap is never bridged.
      const start = a < r.from && s[a].surfaceM != null && !s[a].unknown ? a : r.from;
      ctx.beginPath();
      for (let i = start; i <= b; i++) {
        const yy = Y(rel(s[i].surfaceM as number));
        if (i === start) ctx.moveTo(x(i), yy); else ctx.lineTo(x(i), yy);
      }
      if (start === b) { ctx.moveTo(x(b) - 2, Y(rel(s[b].surfaceM as number))); ctx.lineTo(x(b) + 2, Y(rel(s[b].surfaceM as number))); }
      ctx.setLineDash(r.kind === "assumed" ? [6, 4] : []);
      ctx.strokeStyle = r.kind === "assumed" ? "rgba(255, 193, 92, 0.95)" : surf;
      ctx.lineWidth = 2;
      ctx.stroke();
      ctx.setLineDash([]);
      if (r.kind === "assumed" && x(b) - x(start) > 64) {
        ctx.fillStyle = css("--warning", "#FFC15C");
        ctx.textAlign = "center";
        ctx.fillText("Assumed", (x(start) + x(b)) / 2, Y(rel(s[start].surfaceM as number)) - 6);
      }
    }
    ctx.restore();
    const unknown = runs.some((r) => r.kind === "unknown");
    if (!this.proposal) {
      this.setNote(unknown
        ? "Red hatched spans have no lidar: the obstacle heights there are unknown, not clear."
        : "Purple: highest treetop or roof within the buffer (lidar). Thin wires and bare snags can be missed.", unknown);
    }
  }

  draw(): void {
    if (this.root.classList.contains("collapsed")) return;
    const c = this.canvas;
    const dpr = window.devicePixelRatio || 1;
    const w = c.clientWidth, hgt = c.clientHeight;
    if (w < 10 || hgt < 10) return;
    c.width = Math.round(w * dpr);
    c.height = Math.round(hgt * dpr);
    const ctx = c.getContext("2d");
    if (!ctx) return;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, hgt);
    const s = this.samples;
    const refEl = this.root.querySelector<HTMLElement>("#profile-ref");
    if (refEl) refEl.textContent = "Above takeoff";
    const gaps = this.groundKnown && s.some((p) => p.groundM == null);
    this.root.querySelector<HTMLElement>("#lg-nodata")?.toggleAttribute("hidden", !gaps);
    this.root.querySelector<HTMLElement>("#lg-check")?.toggleAttribute("hidden", this.checkLegs.size === 0);
    if (s.length < 2) {
      this.setNote("The height profile appears once the route has two or more spots.");
      return;
    }
    if (this.proposal) this.setNote("Dashed line shows the proposed heights. Apply to update the route.");
    else if (gaps) this.setNote("Hatched spans have no ground samples. Clearance is unknown.", true);
    else if (!this.groundKnown) this.setNote("Ground heights aren't loaded, so only the route's height above takeoff is shown. Nothing about the ground is checked here.", true);
    else this.setNote(`Sampled ground (every ${Math.round(this.step)} m) excludes trees, wires and buildings.`);

    const text = css("--text", "#fff"), divider = css("--divider", "#345166");
    const route = css("--preview", "#F4F5F5"), primary = css("--primary", "#B6A593"), warning = css("--warning", "#FFC15C");
    const groundFill = css("--ground", "#27493f"), groundEdge = css("--ground-edge", "#a7cbb9");

    const padL = 64, padR = 26, padT = 12, padB = 26;
    const maxD = s[s.length - 1].distM || 1;
    const rel = (m: number) => m - this.base;
    let lo = 0, hi = -Infinity;
    for (const p of [...s, ...(this.proposal ?? [])]) {
      hi = Math.max(hi, rel(p.droneM));
      if (p.groundM != null && this.groundKnown) { lo = Math.min(lo, rel(p.groundM)); hi = Math.max(hi, rel(p.groundM)); }
    }
    if (this.groundKnown) for (const p of this.surface ?? []) if (p.surfaceM != null) hi = Math.max(hi, rel(p.surfaceM));
    if (hi - lo < 10) hi = lo + 10;
    hi += (hi - lo) * 0.12;
    const X = (d: number) => padL + ((w - padL - padR) * d) / maxD;
    const Y = (m: number) => padT + ((hgt - padT - padB) * (hi - m)) / (hi - lo);
    const yBottom = Y(lo);
    const unit = entryUnit("len");
    const perM = toEntry("len", 1);

    // Height grid in the entry unit, dashed.
    ctx.font = "600 12px 'Segoe UI', system-ui, sans-serif";
    ctx.fillStyle = text;
    ctx.strokeStyle = divider;
    ctx.lineWidth = 1;
    const stepU = niceStep(((hi - lo) * perM) / 4);
    ctx.setLineDash([4, 5]);
    for (let u = Math.ceil((lo * perM) / stepU) * stepU; u <= hi * perM; u += stepU) {
      const y = Y(u / perM);
      ctx.beginPath(); ctx.moveTo(padL, y); ctx.lineTo(w - padR, y); ctx.stroke();
      ctx.textAlign = "right";
      ctx.fillText(`${Math.round(u)} ${unit}`, padL - 8, y + 4);
    }
    ctx.setLineDash([]);

    // Focus band: the check last located on the map.
    const endpointX = new Map<number, number>();
    for (const p of s) if (p.endpoint && p.spot !== undefined && !endpointX.has(p.spot)) endpointX.set(p.spot, X(p.distM));
    if (this.focus) {
      const a = endpointX.get(this.focus.from), b = endpointX.get(this.focus.to);
      if (a !== undefined && b !== undefined) {
        ctx.fillStyle = "rgba(182, 165, 147, 0.12)";
        const x0 = Math.min(a, b), x1 = Math.max(a, b);
        ctx.fillRect(x0 - 5, padT, Math.max(10, x1 - x0 + 10), yBottom - padT);
      }
    }

    if (this.groundKnown) {
      // Ground: one filled run per stretch with data; never joined across a gap.
      let run: ProfileSample[] = [];
      const flush = () => {
        if (run.length >= 2) {
          ctx.beginPath();
          ctx.moveTo(X(run[0].distM), yBottom);
          for (const p of run) ctx.lineTo(X(p.distM), Y(rel(p.groundM as number)));
          ctx.lineTo(X(run[run.length - 1].distM), yBottom);
          ctx.closePath();
          ctx.fillStyle = groundFill;
          ctx.fill();
          ctx.beginPath();
          run.forEach((p, i) => (i === 0 ? ctx.moveTo(X(p.distM), Y(rel(p.groundM as number))) : ctx.lineTo(X(p.distM), Y(rel(p.groundM as number)))));
          ctx.strokeStyle = groundEdge;
          ctx.lineWidth = 1.6;
          ctx.stroke();
        }
        run = [];
      };
      for (const p of s) { if (p.groundM == null) flush(); else run.push(p); }
      flush();

      // No ground data: amber hatching over the whole height, labelled.
      for (let i = 0; i < s.length; i++) {
        if (s[i].groundM != null) continue;
        let j = i;
        while (j + 1 < s.length && s[j + 1].groundM == null) j++;
        const x0 = X(i > 0 ? (s[i - 1].distM + s[i].distM) / 2 : s[i].distM);
        const x1 = X(j + 1 < s.length ? (s[j].distM + s[j + 1].distM) / 2 : s[j].distM);
        const bw = Math.max(3, x1 - x0), top = padT, bh = yBottom - padT;
        ctx.save();
        ctx.fillStyle = "rgba(255, 193, 92, 0.10)";
        ctx.fillRect(x0, top, bw, bh);
        ctx.beginPath();
        ctx.rect(x0, top, bw, bh);
        ctx.clip();
        ctx.beginPath();
        for (let x = x0 - bh; x < x0 + bw; x += 8) { ctx.moveTo(x, yBottom); ctx.lineTo(x + bh, top); }
        ctx.strokeStyle = "rgba(255, 193, 92, 0.45)";
        ctx.lineWidth = 1;
        ctx.stroke();
        ctx.restore();
        if (bw > 56) {
          ctx.fillStyle = warning;
          ctx.textAlign = "center";
          ctx.fillText("No data", x0 + bw / 2, yBottom - 20);
        }
        i = j;
      }
    }

    this.drawSurface(ctx, X, Y, rel, padT, yBottom);

    // Route, with legs that have a height check in orange, each battery part in its own colour (as on the map), and
    // with Start from spot the legs before the start dashed (planner display only).
    const ends = legEnds(s);
    const partOf = (spot: number) => this.partStarts.reduce((k, st) => (spot >= st ? k + 1 : k), 0);
    let from = s[0].spot ?? -1;
    ctx.lineWidth = 2.6;
    ctx.lineJoin = "round";
    for (let i = 1; i < s.length; i++) {
      const checked = this.checkLegs.has(`${from}:${ends[i]}`);
      const flown = this.startAt != null && ends[i] >= 0 && ends[i] < this.startAt;
      ctx.beginPath();
      ctx.moveTo(X(s[i - 1].distM), Y(rel(s[i - 1].droneM)));
      ctx.lineTo(X(s[i].distM), Y(rel(s[i].droneM)));
      const part = partOf(ends[i]) % PART_COLORS.length;
      ctx.strokeStyle = checked ? warning : part ? PART_COLORS[part] : route;
      ctx.setLineDash(flown ? [5, 5] : []);
      ctx.globalAlpha = flown ? 0.75 : 1;
      ctx.stroke();
      if (s[i].endpoint && s[i].spot !== undefined) from = s[i].spot as number;
    }
    ctx.setLineDash([]);
    ctx.globalAlpha = 1;

    // Proposed heights (batch edit preview): dashed, with a square at each spot.
    if (this.proposal && this.proposal.length > 1) {
      ctx.setLineDash([7, 5]);
      ctx.strokeStyle = primary;
      ctx.lineWidth = 2;
      ctx.beginPath();
      this.proposal.forEach((p, i) => (i === 0 ? ctx.moveTo(X(p.distM), Y(rel(p.droneM))) : ctx.lineTo(X(p.distM), Y(rel(p.droneM)))));
      ctx.stroke();
      ctx.setLineDash([]);
      for (const p of this.proposal) if (p.endpoint) ctx.strokeRect(X(p.distM) - 4, Y(rel(p.droneM)) - 4, 8, 8);
    }

    // Spots: dots on the route; a spot ending a checked leg in orange.
    const checkedEnds = new Set([...this.checkLegs].map((k) => Number(k.split(":")[1])));
    const dots = s.filter((p) => p.endpoint), isChecked = (p: ProfileSample) => p.spot !== undefined && checkedEnds.has(p.spot);
    // a big grid's spots sit closer than their dots: smaller ones there, so the route line still shows. Checked ones stay full size, on top.
    const r = Math.max(1.2, Math.min(4.5, 0.3 * (X(s[s.length - 1].distM) - X(0)) / Math.max(1, dots.length)));
    for (const on of [false, true]) for (const p of dots) {
      if (isChecked(p) !== on) continue;
      ctx.beginPath();
      ctx.arc(X(p.distM), Y(rel(p.droneM)), on ? 4.5 : r, 0, Math.PI * 2);
      ctx.fillStyle = on ? warning : primary;
      ctx.fill();
    }

    // Split by battery: a dashed divider and "Part n" where each later part starts.
    if (this.partStarts.length) {
      ctx.save();
      ctx.setLineDash([3, 4]);
      ctx.strokeStyle = text;
      ctx.lineWidth = 1;
      ctx.textAlign = "left";
      ctx.fillStyle = text;
      this.partStarts.forEach((start, k) => {
        const x = endpointX.get(start);
        if (x === undefined) return;
        ctx.beginPath(); ctx.moveTo(x, padT); ctx.lineTo(x, yBottom); ctx.stroke();
        ctx.fillText(`Part ${k + 2}`, x + 4, padT + 12);
      });
      ctx.restore();
    }

    // Start from spot: a solid divider labelled with the spot the pilot picked.
    if (this.startAt != null) {
      const x = endpointX.get(this.startAt);
      if (x !== undefined) {
        ctx.save();
        ctx.strokeStyle = primary;
        ctx.fillStyle = primary;
        ctx.lineWidth = 1.5;
        ctx.beginPath(); ctx.moveTo(x, padT); ctx.lineTo(x, yBottom); ctx.stroke();
        ctx.textAlign = "right";
        ctx.fillText(`Start ${this.startAt + 1}`, x - 4, padT + 12);
        ctx.restore();
      }
    }

    // Distance axis: spot labels (H = takeoff) when there are few, else distances.
    ctx.fillStyle = text;
    const spots = s.filter((p) => p.endpoint && p.spot !== undefined);
    if (spots.length <= MAX_SPOT_LABELS) {
      ctx.textAlign = "center";
      let lastX = -Infinity;
      for (const p of spots) {
        const x = X(p.distM);
        if (x - lastX < 18) continue;
        ctx.fillText(p.spot === -1 ? "H" : String((p.spot as number) + 1), x, hgt - 7);
        lastX = x;
      }
    } else {
      const n = 4;
      for (let k = 0; k <= n; k++) {
        const d = (maxD * k) / n;
        ctx.textAlign = k === 0 ? "left" : k === n ? "right" : "center";
        ctx.fillText(fmtShortDistance(d), X(d), hgt - 7);
      }
    }
  }
}

export interface SurfaceDrawRun { from: number; to: number; kind: "known" | "assumed" | "unknown" }

/** Runs of surface samples by kind (known, assumed, unknown), for drawing. Exported for tests. */
export function surfaceRuns(s: Pick<SurfaceProfileSample, "surfaceM" | "unknown" | "assumed">[]): SurfaceDrawRun[] {
  const out: SurfaceDrawRun[] = [];
  const kind = (p: (typeof s)[number]) => (p.unknown || p.surfaceM == null ? "unknown" : p.assumed ? "assumed" : "known");
  for (let i = 0; i < s.length; i++) {
    const k = kind(s[i]);
    const last = out[out.length - 1];
    if (last && last.kind === k && last.to === i - 1) last.to = i; else out.push({ from: i, to: i, kind: k });
  }
  return out;
}

function niceStep(raw: number): number {
  if (!(raw > 0)) return 10;
  const p = 10 ** Math.floor(Math.log10(raw));
  const n = raw / p;
  return (n < 1.5 ? 1 : n < 3 ? 2 : n < 7 ? 5 : 10) * p;
}
