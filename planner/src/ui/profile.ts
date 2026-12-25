// Height profile strip under the map: ground (brown), the drone's path, red marks where it passes within 10 m of the
// sampled ground, and grey hatching where no ground data was found (so a gap never reads as clear ground).
import type { ElevationFn, LatLon, RouteWaypoint } from "../core/types";
import { profile, type ProfileSample } from "../core/heights";
import { MIN_CLEARANCE_M } from "../core/warnings";
import { M_TO_FT, fmtDistance } from "./units";

export class ProfileStrip {
  private samples: ProfileSample[] = [];
  private canvas: HTMLCanvasElement;
  private note: HTMLElement;
  private groundKnown = false;
  private step = 10;

  constructor(private readonly root: HTMLElement) {
    this.canvas = root.querySelector("canvas") as HTMLCanvasElement;
    this.note = root.querySelector(".profile-note") as HTMLElement;
    new ResizeObserver(() => this.draw()).observe(this.canvas);
  }

  update(route: RouteWaypoint[], takeoff: LatLon | null, elev: ElevationFn | null): void {
    // Long routes: sample every 10 m but never more than about 3000 samples.
    let total = 0;
    for (let i = 1; i < route.length; i++) total += Math.hypot(route[i].lat - route[i - 1].lat, (route[i].lon - route[i - 1].lon) * Math.cos((route[i].lat * Math.PI) / 180)) * 111320;
    const step = Math.max(10, total / 3000);
    this.step = step;
    this.samples = route.length ? profile(route, takeoff, elev, step) : [];
    this.groundKnown = this.samples.some((s) => s.groundM != null) && !!takeoff && !!elev && elev(takeoff) != null;
    this.draw();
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
    if (s.length < 2) {
      this.note.textContent = "The height profile appears once the route has two or more spots.";
      return;
    }
    const gaps = s.filter((p) => p.groundM == null).length;
    this.note.textContent = this.groundKnown
      ? `Brown: ground (sampled every ${Math.round(this.step)} m). Yellow: drone. Dots: route spots. Red: within 10 m (33 ft) of the sampled ground.${gaps ? " Grey hatching: no ground data (unknown, not clear)." : ""} Trees, wires and buildings aren't in the ground data.`
      : "Ground heights aren't loaded, so only the drone's height above takeoff is shown. Nothing about the ground is checked here.";

    const padL = 56, padR = 46, padT = 8, padB = 18;
    const maxD = s[s.length - 1].distM || 1;
    let lo = Infinity, hi = -Infinity;
    for (const p of s) {
      lo = Math.min(lo, p.droneM, p.groundM ?? Infinity);
      hi = Math.max(hi, p.droneM, p.groundM ?? -Infinity);
    }
    if (hi - lo < 10) { hi += 5; lo -= 5; }
    const span = hi - lo;
    lo -= span * 0.08; hi += span * 0.08;
    const X = (d: number) => padL + ((w - padL - padR) * d) / maxD;
    const Y = (m: number) => padT + ((hgt - padT - padB) * (hi - m)) / (hi - lo);

    // Grid lines and labels: feet on the left, metres on the right.
    ctx.font = "11px system-ui, sans-serif";
    ctx.fillStyle = "#9aa7b4";
    ctx.strokeStyle = "rgba(255,255,255,0.08)";
    ctx.lineWidth = 1;
    const stepFt = niceStep(((hi - lo) * M_TO_FT) / 4);
    for (let ft = Math.ceil((lo * M_TO_FT) / stepFt) * stepFt; ft <= hi * M_TO_FT; ft += stepFt) {
      const y = Y(ft / M_TO_FT);
      ctx.beginPath(); ctx.moveTo(padL, y); ctx.lineTo(w - padR, y); ctx.stroke();
      ctx.textAlign = "right";
      ctx.fillText(`${Math.round(ft)} ft`, padL - 4, y + 4);
      ctx.textAlign = "left";
      ctx.fillText(`${Math.round(ft / M_TO_FT)} m`, w - padR + 4, y + 4);
    }
    ctx.textAlign = "right";
    ctx.fillText(fmtDistance(maxD), w - padR, hgt - 4);
    ctx.textAlign = "left";
    ctx.fillText("0", padL, hgt - 4);

    // Ground.
    if (this.groundKnown) {
      ctx.beginPath();
      let started = false;
      let lastX = padL;
      for (const p of s) {
        if (p.groundM == null) continue;
        const x = X(p.distM), y = Y(p.groundM);
        if (!started) { ctx.moveTo(x, hgt - padB); ctx.lineTo(x, y); started = true; } else ctx.lineTo(x, y);
        lastX = x;
      }
      if (started) {
        ctx.lineTo(lastX, hgt - padB);
        ctx.closePath();
        ctx.fillStyle = "rgba(141, 98, 60, 0.85)";
        ctx.fill();
      }
    }

    // Drone line.
    ctx.beginPath();
    s.forEach((p, i) => (i === 0 ? ctx.moveTo(X(p.distM), Y(p.droneM)) : ctx.lineTo(X(p.distM), Y(p.droneM))));
    ctx.strokeStyle = "#fdd835";
    ctx.lineWidth = 2;
    ctx.stroke();

    // No ground data: grey hatching from the bottom up to the drone line, so it can't be mistaken for clear ground.
    if (this.groundKnown) {
      const gap = (i: number) => s[i].groundM == null;
      ctx.save();
      ctx.fillStyle = "rgba(160,160,160,0.22)";
      ctx.strokeStyle = "rgba(200,200,200,0.45)";
      ctx.lineWidth = 1;
      for (let i = 0; i < s.length; i++) {
        if (!gap(i)) continue;
        let j = i;
        while (j + 1 < s.length && gap(j + 1)) j++;
        const x0 = X(s[Math.max(0, i - 1)].distM + (i > 0 ? (s[i].distM - s[i - 1].distM) / 2 : 0));
        const x1 = X(j + 1 < s.length ? s[j].distM + (s[j + 1].distM - s[j].distM) / 2 : s[j].distM);
        const w0 = Math.max(2, x1 - x0);
        ctx.fillRect(x0, padT, w0, hgt - padT - padB);
        ctx.beginPath();
        for (let x = x0 - (hgt - padT - padB); x < x0 + w0; x += 7) {
          const a = Math.max(x, x0), b = Math.min(x + (hgt - padT - padB), x0 + w0);
          ctx.moveTo(a, hgt - padB - (a - x)); ctx.lineTo(b, hgt - padB - (b - x));
        }
        ctx.stroke();
        i = j;
      }
      ctx.restore();
    }

    // Route spots (the ends of legs) on the drone line.
    ctx.fillStyle = "#fff8c4";
    for (const p of s) if (p.endpoint) ctx.fillRect(X(p.distM) - 1.5, Y(p.droneM) - 1.5, 3, 3);

    // Close to the ground (skip the takeoff climb at the very start).
    if (this.groundKnown) {
      ctx.fillStyle = "#ff3b30";
      for (let i = 1; i < s.length; i++) {
        const p = s[i];
        if (p.groundM == null) continue;
        if (p.droneM - p.groundM < MIN_CLEARANCE_M && p.distM > 15) {
          ctx.fillRect(X(p.distM) - 1.5, Y(p.droneM) - 6, 3, 12);
        }
      }
    }
  }
}

function niceStep(raw: number): number {
  if (!(raw > 0)) return 10;
  const p = 10 ** Math.floor(Math.log10(raw));
  const n = raw / p;
  return (n < 1.5 ? 1 : n < 3 ? 2 : n < 7 ? 5 : 10) * p;
}
