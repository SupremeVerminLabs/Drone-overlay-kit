// The stick view beside plan playback (Q6, Vermin Dec 31): the plan's drone's remote, with both sticks moving as the plan
// would push them and the gimbal wheel when the camera tilts. Purely visual: it never talks to a drone.
import type { DroneKind } from "../core/types";
import type { Timeline } from "../core/simulate";
import { controllerFor, MIN_MS, MIN_YAW_DEG_S, nextGimbalChange, sticksAt, type StickMode, type Sticks } from "../core/sticks";
import { controllerSvg, DEFAULT_COLORS, type SvgColors } from "./sticksSvg";
import { h } from "./dom";

const MODE_KEY = "ds.stickMode";

function clock(s: number): string {
  const t = Math.max(0, Math.round(s));
  return `${Math.floor(t / 60)}:${String(t % 60).padStart(2, "0")}`;
}
const ms = (v: number) => `${Math.abs(v) < 0.05 ? "0" : v.toFixed(1)} m/s`;

/** What the sticks are doing, in words, one line per stick. */
export function stickWords(s: Sticks): string[] {
  const parts: string[] = [];
  if (s.phase === "spot") parts.push("Sticks centred: hovering at a spot");
  else if (s.phase === "done") parts.push("Sticks centred: plan finished");
  else if (s.phase === "move") {
    const go: string[] = [];
    if (Math.abs(s.forwardMs) >= MIN_MS) go.push(`${s.forwardMs > 0 ? "forward" : "back"} ${ms(Math.abs(s.forwardMs))}`);
    if (Math.abs(s.rightMs) >= MIN_MS) go.push(`${s.rightMs > 0 ? "right" : "left"} ${ms(Math.abs(s.rightMs))}`);
    if (Math.abs(s.upMs) >= MIN_MS) go.push(`${s.upMs > 0 ? "up" : "down"} ${ms(Math.abs(s.upMs))}`);
    if (Math.abs(s.yawDegS) >= MIN_YAW_DEG_S) go.push(`turning ${s.yawDegS > 0 ? "right" : "left"} ${Math.round(Math.abs(s.yawDegS))}°/s`);
    parts.push(go.length ? go.join(" · ") : "Sticks centred");
  }
  return parts;
}

export class SticksView {
  private drone: DroneKind = "MAVIC_AIR_2";
  private mode: StickMode = 2;
  private readonly art: HTMLElement;
  private readonly words: HTMLElement;
  private readonly gimbal: HTMLElement;
  private readonly modeSel: HTMLSelectElement;
  private last: { tl: Timeline; t: number } | null = null;

  constructor(private readonly root: HTMLElement) {
    const saved = Number(localStorage.getItem(MODE_KEY));
    if (saved === 1 || saved === 2 || saved === 3) this.mode = saved;
    this.modeSel = h("select", { id: "sv-mode", title: "Stick mode: which stick does what", "aria-label": "Stick mode" });
    for (const m of [1, 2, 3] as const) this.modeSel.append(h("option", { value: m }, `Mode ${m}${m === 2 ? " (default)" : ""}`));
    this.modeSel.value = String(this.mode);
    this.modeSel.addEventListener("change", () => {
      const m = Number(this.modeSel.value);
      this.mode = m === 1 || m === 3 ? m : 2;
      localStorage.setItem(MODE_KEY, String(this.mode));
      if (this.last) this.render(this.last.tl, this.last.t);
    });
    this.art = h("div", { class: "sv-art", id: "sv-art" });
    this.words = h("div", { class: "sv-words", id: "sv-words" });
    this.gimbal = h("div", { class: "sv-gimbal", id: "sv-gimbal" });
    root.replaceChildren(
      h("div", { class: "sv-head" }, h("span", { class: "sv-title" }, "Sticks"), this.modeSel),
      this.art, this.words, this.gimbal,
      h("div", { class: "sv-note note" }, "Approximate: how the app's stick commands would look on the remote. Preview only, nothing is sent."),
    );
  }

  setDrone(drone: DroneKind): void { this.drone = drone; }

  show(on: boolean): void { this.root.hidden = !on; }

  private colors(): SvgColors {
    const cs = getComputedStyle(this.root);
    const v = (name: string, fallback: string) => cs.getPropertyValue(name).trim() || fallback;
    return { text: v("--text", DEFAULT_COLORS.text), muted: v("--muted", DEFAULT_COLORS.muted), accent: v("--accent", DEFAULT_COLORS.accent),
      body: v("--raised", DEFAULT_COLORS.body), line: v("--border", DEFAULT_COLORS.line), well: v("--base", DEFAULT_COLORS.well) };
  }

  render(tl: Timeline, t: number): void {
    this.last = { tl, t };
    if (this.root.hidden) return;
    const s = sticksAt(tl, t, this.mode);
    const ctrl = controllerFor(this.drone);
    this.art.innerHTML = controllerSvg(ctrl, s, this.mode, this.colors());
    this.root.dataset.left = `${s.left.x.toFixed(2)},${s.left.y.toFixed(2)}`;
    this.root.dataset.right = `${s.right.x.toFixed(2)},${s.right.y.toFixed(2)}`;
    this.words.textContent = stickWords(s).join(" ");
    const tilt = Math.abs(s.gimbalDegS) > 0.05 ? ` · tilting ${s.gimbalDegS > 0 ? "up" : "down"} (${ctrl.gimbalControl})` : "";
    const next = nextGimbalChange(tl, t);
    const ahead = next ? ` · next: ${Math.round(next.toDeg)}° at ${clock(next.atS)}` : "";
    this.gimbal.textContent = `Gimbal ${Math.round(s.gimbalDeg)}°${tilt}${ahead}`;
  }
}
