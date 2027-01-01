// "Start a mission": the chooser shown on New (and on start with an empty plan). Ready-made mission types, each
// starting the right drawing tool with sensible settings, plus Blank. Plain DOM over the map; nothing here is required,
// the toolbar's Add buttons work the same with or without it.
import "./modes.css";
import { bearingDeg } from "../core/geo";
import { APP_MAX_ALT_M, APP_MIN_ALT_M } from "../core/types";
import { btn, h } from "./dom";
import type { Preset } from "./draw";
import { entryText, entryUnit, fmtEntry, fromEntry } from "./units";

export type MissionMode = "scan" | "double" | "corridor" | "orbit" | "spiral" | "facade" | "patrol" | "waypoints" | "test";

interface ModeInfo { id: MissionMode; title: string; text: string; glyph: string }

// Small line drawings, 48 x 48, drawn with the current text colour. Constant strings, no user data.
const SVG = (body: string) =>
  `<svg viewBox="0 0 48 48" width="48" height="48" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${body}</svg>`;

export const MODES: ModeInfo[] = [
  {
    id: "scan", title: "Scan an area",
    text: "Map a field, hillside or site with a photo grid for 2D maps and 3D models.",
    glyph: SVG('<rect x="6" y="6" width="36" height="36" rx="3" stroke-dasharray="4 3"/><path d="M12 12v24h6V12h6v24h6V12h6v24"/>'),
  },
  {
    id: "double", title: "Double grid",
    text: "Two photo grids that cross at right angles, for better 3D models of buildings and rough ground.",
    glyph: SVG('<rect x="6" y="6" width="36" height="36" rx="3" stroke-dasharray="4 3"/><path d="M15 11v26M24 11v26M33 11v26M11 15h26M11 24h26M11 33h26"/>'),
  },
  {
    id: "corridor", title: "Corridor",
    text: "Photo passes side by side along a road, stream or power line.",
    glyph: SVG('<path d="M5 31l13-9 10 6 12-15M10 41l9-7 10 6 14-17"/><path d="M7 36l12-8 10 6 13-16" stroke-dasharray="3 4"/>'),
  },
  {
    id: "orbit", title: "Orbit a pin",
    text: "Circle a point at the same height above the ground all the way round, camera on the pin.",
    glyph: SVG('<circle cx="24" cy="24" r="16" stroke-dasharray="5 3"/><circle cx="24" cy="24" r="3" fill="currentColor"/><path d="M36 11l4 2-1 4"/>'),
  },
  {
    id: "spiral", title: "Tower spiral",
    text: "Climb in turns round a tower. First you set the radius and heights and check for guy wires.",
    glyph: SVG('<path d="M24 5v38M19 43h10"/><path d="M38 38c0 3-28 3-28-2s28-4 28-9-28-4-28-9 28-3 28-8"/>'),
  },
  {
    id: "facade", title: "Wall (facade)",
    text: "Rows of level photos up the side of a wall or building.",
    glyph: SVG('<path d="M8 42V8h32v34M4 42h40"/><path d="M14 35h20v-8H14v-8h20"/>'),
  },
  {
    id: "patrol", title: "Patrol an area",
    text: "Fly around an outline or along a path, as many laps as you like.",
    glyph: SVG('<path d="M10 14l14-6 14 8-2 18-16 6-10-12z"/><path d="M30 9l5 6-7 1"/>'),
  },
  {
    id: "waypoints", title: "Waypoint mission",
    text: "Fly to spots you pick, with height, facing and photo/hover at each.",
    glyph: SVG('<path d="M9 38l12-16 8 8 10-18"/><circle cx="9" cy="38" r="3.5" fill="currentColor"/><circle cx="21" cy="22" r="3.5" fill="currentColor"/><circle cx="29" cy="30" r="3.5" fill="currentColor"/><circle cx="39" cy="12" r="3.5" fill="currentColor"/>'),
  },
  {
    id: "test", title: "Test pattern",
    text: "A small check flight: centre, 40 ft north, centre, 40 ft east, centre, 150 ft up, slow, with a 100 ft review boundary.",
    glyph: SVG('<circle cx="24" cy="24" r="18" stroke-dasharray="4 3"/><path d="M24 24V11M24 24h13"/><circle cx="24" cy="24" r="3.5" fill="currentColor"/><circle cx="24" cy="11" r="2.5" fill="currentColor"/><circle cx="37" cy="24" r="2.5" fill="currentColor"/>'),
  },
];

/** What a choice starts: the drawing tool (main's TOOLS) and the hint's next step. */
export interface ModeStart { tool: "area" | "orbit" | "corridor" | "facade" | "patrol" | "waypoints"; next: string }

/** Each choice's tool and the settings its shape gets. Tower spiral's settings come from the pilot (spiralPreset). */
export const MODE_STARTS: Record<Exclude<MissionMode, "test">, ModeStart & { preset: Preset | null }> = {
  scan: {
    tool: "area",
    next: "click the corners of the area to map",
    preset: (it, p) => {
      if (it.type === "grid") { it.aglM = 60; it.frontOverlapPct = 75; it.sideOverlapPct = 65; it.crosshatch = false; }
      p.settings.terrainFollow = true;
    },
  },
  double: {
    tool: "area",
    next: "click the corners of the area to map",
    preset: (it, p) => {
      if (it.type === "grid") { it.aglM = 60; it.frontOverlapPct = 75; it.sideOverlapPct = 65; it.crosshatch = true; }
      p.settings.terrainFollow = true;
    },
  },
  corridor: { tool: "corridor", next: "click along the road, stream or line to follow", preset: null },
  orbit: {
    tool: "orbit",
    next: "click the pin to circle around",
    // Terrain follow keeps every orbit spot the same height above the ground under it (constant AGL).
    preset: (it, p) => {
      if (it.type === "orbit") { it.autoGimbal = true; it.radiusM = 30; it.points = 16; }
      p.settings.terrainFollow = true;
    },
  },
  spiral: { tool: "orbit", next: "click the middle of the tower", preset: null },
  facade: { tool: "facade", next: "click one end of the wall, then the other", preset: null },
  patrol: {
    tool: "patrol",
    next: "click the corners or points to patrol",
    preset: (it) => { if (it.type === "patrol") { it.laps = 1; it.photoEveryM = 0; it.video = true; } },
  },
  waypoints: { tool: "waypoints", next: "click the map to add the spots to fly to", preset: null },
};

// ---------------------------------------------------------------------------------------------------------- tower spiral

export interface SpiralSetup { radiusM: number; lowM: number; topM: number }
export const SPIRAL_TURNS = 4, SPIRAL_PHOTOS_PER_TURN = 12;
const RADIUS_M = [2, 300] as const; // the Shape tab's radius slider

/** The pilot's own numbers for their tower, or what is still missing. There are no defaults: the planner can't know the tower. */
export function readSpiral(t: { radius: string; low: string; top: string; wires: boolean }): SpiralSetup | { problem: string } {
  const out: number[] = [];
  for (const [text, name, [lo, hi]] of [
    [t.radius, "the radius", RADIUS_M], [t.low, "the lowest height", [APP_MIN_ALT_M, APP_MAX_ALT_M]], [t.top, "the top height", [APP_MIN_ALT_M, APP_MAX_ALT_M]],
  ] as const) {
    const n = Number(text);
    if (!text.trim() || !Number.isFinite(n)) return { problem: `Set ${name}.` };
    let v = fromEntry("len", n);
    // The limits are whole metres: what the box shows for a limit counts as that limit.
    for (const limit of [lo, hi]) if (entryText("len", v) === entryText("len", limit)) v = limit;
    if (v < lo || v > hi) return { problem: `Set ${name} between ${fmtEntry("len", lo)} and ${fmtEntry("len", hi)}.` };
    out.push(v);
  }
  const [radiusM, lowM, topM] = out;
  if (topM <= lowM) return { problem: "The top height must be above the lowest height." };
  if (!t.wires) return { problem: "Look for guy wires, then tick the box." };
  return { radiusM, lowM, topM };
}

/** An orbit that climbs from lowM to topM with the camera level, facing the tower. Its name keeps the wire check in view until the pilot renames it. */
export const spiralPreset = (s: SpiralSetup): Preset => (it, p) => {
  if (it.type === "orbit") {
    Object.assign(it, { radiusM: s.radiusM, aglM: s.lowM, endAglM: s.topM, laps: SPIRAL_TURNS, points: SPIRAL_PHOTOS_PER_TURN, autoGimbal: false, gimbalPitchDeg: 0 });
    // Start (and, after whole turns, end) on the takeoff's side, so the legs out and back don't cross the tower.
    if (p.takeoff) it.startAngleDeg = Math.round(bearingDeg(it.center, p.takeoff)) % 360;
    it.name = `${it.name.replace(/^Orbit/, "Tower spiral")}: check guy wires, then rename`;
  }
  p.settings.terrainFollow = true;
};

export class ModeChooser {
  private readonly el: HTMLElement;
  private readonly cards: HTMLElement;
  private readonly spiral = h("form", { class: "mode-spiral", id: "mode-spiral-form", hidden: true });
  /** A mission type was picked. start is null for the test pattern, which has its own tool. */
  onPick: (mode: MissionMode, start: ModeStart | null, preset: Preset | null) => void = () => {};
  /** Blank, the close button or Esc. */
  onBlank: () => void = () => {};

  constructor(parent: HTMLElement) {
    const grid = h("div", { class: "mode-grid" });
    for (const m of MODES) {
      const icon = h("span", { class: "mode-icon" });
      icon.innerHTML = m.glyph; // constant markup from MODES above
      const b = h("button", { type: "button", class: "mode-card", id: `mode-${m.id}` },
        icon,
        h("span", { class: "mode-text" }, h("b", {}, m.title), h("span", {}, m.text)),
      );
      b.addEventListener("click", () => {
        if (m.id === "spiral") { this.askSpiral(); return; }
        const start = m.id === "test" ? null : MODE_STARTS[m.id];
        this.hide();
        this.onPick(m.id, start, start?.preset ?? null);
      });
      grid.append(b);
    }
    const blank = h("button", { type: "button", class: "mode-blank", id: "mode-blank" }, "Blank (I'll add shapes myself)");
    blank.addEventListener("click", () => this.blank());
    const close = h("button", { type: "button", class: "icon mode-close", title: "Close (Esc)", "aria-label": "Close" }, "✕");
    close.addEventListener("click", () => this.blank());
    this.cards = h("div", {},
      h("p", { class: "note" }, "Pick what you want to fly. You can change every setting afterwards, and add more shapes with the drawing tools over the map. New missions follow the ground (terrain follow); the Mission tab can turn that off."),
      grid,
      blank,
    );
    const dialog = h("div", { class: "mode-dialog", role: "dialog", "aria-modal": "true", "aria-labelledby": "mode-title" },
      close,
      h("h2", { id: "mode-title" }, "Start a mission"),
      this.cards,
      this.spiral,
    );
    this.el = h("div", { class: "mode-chooser", id: "mode-chooser", hidden: true }, dialog);
    // A click on the dimmed map around the dialog closes it like Blank.
    this.el.addEventListener("click", (e) => { if (e.target === this.el) this.blank(); });
    window.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && this.visible) { e.preventDefault(); e.stopImmediatePropagation(); this.blank(); }
    }, true);
    parent.append(this.el);
  }

  get visible(): boolean { return !this.el.hidden; }

  show(): void {
    this.showCards();
    this.el.hidden = false;
    this.el.querySelector<HTMLButtonElement>(".mode-card")?.focus();
  }

  hide(): void { this.el.hidden = true; }

  private showCards(): void {
    this.spiral.hidden = true;
    this.cards.hidden = false;
  }

  /** Tower spiral: nothing can be drawn until the pilot has set their own radius and heights and looked for guy wires. */
  private askSpiral(): void {
    const box = (id: string, label: string, note: string) => {
      const input = h("input", { type: "number", id, step: "any", min: 0, autocomplete: "off", "aria-describedby": `${id}-note` });
      const field = h("div", { class: "field" }, h("label", { for: id }, label),
        h("div", { class: "box" }, input, h("span", { class: "unit" }, entryUnit("len"))), h("p", { class: "note", id: `${id}-note` }, note));
      return { input, field };
    };
    const radius = box("spiral-radius", "Radius", "From the middle of the tower to the drone. Allow for the tower's width, its arms and its wires.");
    const low = box("spiral-low", "Lowest height", "Where the climb starts, above the ground under the drone.");
    const top = box("spiral-top", "Top height", "Where the climb ends, above the ground under the drone.");
    const wires = h("input", { type: "checkbox", id: "spiral-wires" });
    const status = h("p", { class: "mode-spiral-status", id: "spiral-status", role: "status" });
    const go = h("button", { type: "submit", class: "primary", id: "spiral-go" }, "Place it on the map");
    const read = () => readSpiral({ radius: radius.input.value, low: low.input.value, top: top.input.value, wires: wires.checked });
    const check = () => {
      const r = read();
      go.disabled = "problem" in r;
      status.textContent = "problem" in r ? r.problem : "Next, click the middle of the tower. Then go through the Checks tab and look at the site yourself.";
    };
    this.spiral.oninput = check;
    this.spiral.onsubmit = (e) => {
      e.preventDefault();
      const r = read();
      if ("problem" in r) return;
      this.hide();
      this.onPick("spiral", MODE_STARTS.spiral, spiralPreset(r));
    };
    this.spiral.replaceChildren(
      h("h3", {}, "Tower spiral: set it for your tower"),
      h("p", { class: "note" }, `Flies ${SPIRAL_TURNS} turns with ${SPIRAL_PHOTOS_PER_TURN} photos each, camera level and facing the tower, starting on the takeoff's side. The Shape tab can change all of it.`),
      h("div", { class: "mode-spiral-fields" }, radius.field, low.field, top.field),
      h("label", { class: "mode-spiral-wires" }, wires, h("span", {}, "I have looked for guy wires and other wires around this tower and set the radius with them in mind. The planner's checks can miss thin wires.")),
      status,
      h("div", { class: "mode-spiral-actions" }, btn("Back", () => { this.showCards(); document.getElementById("mode-spiral")?.focus(); }), go),
    );
    check();
    this.cards.hidden = true;
    this.spiral.hidden = false;
    radius.input.focus();
  }

  private blank(): void {
    this.hide();
    this.onBlank();
  }
}
