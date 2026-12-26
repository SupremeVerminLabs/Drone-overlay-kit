// "Start a mission": the chooser shown on New (and on start with an empty plan). Four ready-made mission types, each
// starting the right drawing tool with sensible settings, plus Blank. Plain DOM over the map; nothing here is required,
// the toolbar's Add buttons work the same with or without it.
import { h } from "./dom";

export type MissionMode = "scan" | "orbit" | "patrol" | "waypoints" | "test";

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
    id: "orbit", title: "Orbit a pin",
    text: "Circle a point at the same height above the ground all the way round, camera on the pin.",
    glyph: SVG('<circle cx="24" cy="24" r="16" stroke-dasharray="5 3"/><circle cx="24" cy="24" r="3" fill="currentColor"/><path d="M36 11l4 2-1 4"/>'),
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

export class ModeChooser {
  private readonly el: HTMLElement;
  /** A mission type was picked. */
  onPick: (mode: MissionMode) => void = () => {};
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
      b.addEventListener("click", () => { this.hide(); this.onPick(m.id); });
      grid.append(b);
    }
    const blank = h("button", { type: "button", class: "mode-blank", id: "mode-blank" }, "Blank (I'll add shapes myself)");
    blank.addEventListener("click", () => this.blank());
    const close = h("button", { type: "button", class: "icon mode-close", title: "Close (Esc)", "aria-label": "Close" }, "✕");
    close.addEventListener("click", () => this.blank());
    const dialog = h("div", { class: "mode-dialog", role: "dialog", "aria-modal": "true", "aria-labelledby": "mode-title" },
      close,
      h("h2", { id: "mode-title" }, "Start a mission"),
      h("p", { class: "note" }, "Pick what you want to fly. You can change every setting afterwards, and add more shapes with the drawing tools over the map."),
      grid,
      blank,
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
    this.el.hidden = false;
    this.el.querySelector<HTMLButtonElement>(".mode-card")?.focus();
  }

  hide(): void { this.el.hidden = true; }

  private blank(): void {
    this.hide();
    this.onBlank();
  }
}
