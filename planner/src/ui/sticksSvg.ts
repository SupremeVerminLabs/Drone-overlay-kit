// Draws a remote with both sticks where the plan would push them, and the gimbal wheel, as an SVG string.
// Simple own drawings, one per remote style, labelled by name; no maker's logos or product art. No DOM use here, so
// it can be tested and drawn anywhere.
import type { Controller, StickMode, StickPos, Sticks } from "../core/sticks";
import { MODE_LABELS, pushes } from "../core/sticks";

export interface SvgColors { text: string; muted: string; accent: string; body: string; line: string; well: string }

export const DEFAULT_COLORS: SvgColors = { text: "#ffffff", muted: "#a9bccb", accent: "#4fc3f7", body: "#1d2a35", line: "#6a879d", well: "#0f1820" };

const W = 320, H = 200;
const esc = (s: string) => s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
const f = (v: number) => (Math.round(v * 10) / 10).toString();

/** The outline of each remote style: body, antennas, phone holder. */
function bodyShape(style: Controller["style"], c: SvgColors): string {
  const body = `fill="${c.body}" stroke="${c.line}" stroke-width="2"`;
  const part = `fill="none" stroke="${c.line}" stroke-width="2"`;
  switch (style) {
    case "rcn1":   // wide, flat, phone held in a clamp that rises from the top
      return `<rect x="104" y="14" width="112" height="26" rx="5" ${part}/>`
        + `<rect x="30" y="44" width="260" height="118" rx="40" ${body}/>`
        + `<rect x="148" y="150" width="24" height="5" rx="2" fill="${c.line}"/>`;
    case "minise": // rounder, smaller, phone held in fold-down arms underneath
      return `<rect x="42" y="40" width="236" height="114" rx="52" ${body}/>`
        + `<path d="M92 154 v18 h136 v-18" ${part}/>`;
    case "mavic2": // two fold-out antennas on top, a small status screen, phone arms underneath
      return `<line x1="62" y1="44" x2="52" y2="10" stroke="${c.line}" stroke-width="6" stroke-linecap="round"/>`
        + `<line x1="258" y1="44" x2="268" y2="10" stroke="${c.line}" stroke-width="6" stroke-linecap="round"/>`
        + `<rect x="32" y="42" width="256" height="118" rx="30" ${body}/>`
        + `<rect x="136" y="60" width="48" height="22" rx="3" fill="${c.well}" stroke="${c.line}"/>`
        + `<path d="M84 160 v16 h152 v-16" ${part}/>`;
    case "p4":     // tall body, antennas on top, a tablet holder in the middle
      return `<line x1="70" y1="40" x2="70" y2="8" stroke="${c.line}" stroke-width="6" stroke-linecap="round"/>`
        + `<line x1="250" y1="40" x2="250" y2="8" stroke="${c.line}" stroke-width="6" stroke-linecap="round"/>`
        + `<rect x="28" y="38" width="264" height="132" rx="22" ${body}/>`
        + `<rect x="128" y="10" width="64" height="40" rx="4" ${part}/>`;
  }
}

function stick(cx: number, cy: number, p: StickPos, push: StickPos, label: string, c: SvgColors): string {
  const r = 32, reach = 24;
  const x = cx + p.x * reach, y = cy - p.y * reach;   // up on the stick = away from the pilot = up in the drawing
  const moved = push.x !== 0 || push.y !== 0;
  let s = `<circle cx="${cx}" cy="${cy}" r="${r}" fill="${c.well}" stroke="${c.line}" stroke-width="1.5"/>`
    + `<line x1="${cx - r + 6}" y1="${cy}" x2="${cx + r - 6}" y2="${cy}" stroke="${c.line}" stroke-width="1" opacity="0.6"/>`
    + `<line x1="${cx}" y1="${cy - r + 6}" x2="${cx}" y2="${cy + r - 6}" stroke="${c.line}" stroke-width="1" opacity="0.6"/>`;
  // An arrow at the rim for each way it is pushed: a small push barely moves the knob. From half way the knob itself covers it.
  const arrow = (turn: number) => `<path class="push" d="M${cx} ${cy - r + 1} l-8 10 h16 z" transform="rotate(${turn} ${cx} ${cy})" fill="${c.accent}" stroke="${c.well}"/>`;
  if (push.x && Math.abs(p.x) < 0.5) s += arrow(push.x > 0 ? 90 : 270);
  if (push.y && Math.abs(p.y) < 0.5) s += arrow(push.y > 0 ? 0 : 180);
  if (moved) s += `<line x1="${cx}" y1="${cy}" x2="${f(x)}" y2="${f(y)}" stroke="${c.accent}" stroke-width="3" stroke-linecap="round"/>`;
  s += `<circle cx="${f(x)}" cy="${f(y)}" r="9" fill="${moved ? c.accent : c.muted}" stroke="${c.text}" stroke-width="1.5"/>`;
  s += `<text x="${cx}" y="${cy + r + 16}" text-anchor="middle" font-size="11" font-weight="600" fill="${c.muted}">${esc(label)}</text>`;
  return s;
}

/** The gimbal wheel, lit and with an arrow while the camera tilts. */
function wheel(style: Controller["style"], sticks: Sticks, c: SvgColors): string {
  const [x, y] = style === "p4" ? [44, 46] : style === "mavic2" ? [46, 48] : style === "minise" ? [62, 46] : [52, 50];
  const moving = Math.abs(sticks.gimbalDegS) > 0.05;
  const col = moving ? c.accent : c.line;
  let s = `<rect x="${x}" y="${y - 7}" width="26" height="14" rx="7" fill="${c.well}" stroke="${col}" stroke-width="2"/>`;
  for (let i = 0; i < 4; i++) s += `<line x1="${x + 6 + i * 5}" y1="${y - 4}" x2="${x + 6 + i * 5}" y2="${y + 4}" stroke="${col}" stroke-width="1.5"/>`;
  if (moving) {
    const up = sticks.gimbalDegS > 0;
    s += `<path d="M${x + 13} ${up ? y - 22 : y + 22} l-6 ${up ? 8 : -8} h12 z" fill="${c.accent}"/>`;
  }
  return s;
}

/** The whole remote for these sticks. */
export function controllerSvg(ctrl: Controller, sticks: Sticks, mode: StickMode, c: SvgColors = DEFAULT_COLORS): string {
  const labels = MODE_LABELS[mode], push = pushes(sticks, mode);
  const [ly, lxL, lxR] = ctrl.style === "p4" ? [112, 92, 228] : [104, 98, 222];
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${W} ${H}" width="${W}" height="${H}" role="img"`
    + ` aria-label="${esc(`${ctrl.name}, mode ${mode}: sticks as the plan would push them`)}" font-family="Segoe UI, Roboto, sans-serif">`
    + bodyShape(ctrl.style, c)
    + wheel(ctrl.style, sticks, c)
    + stick(lxL, ly, sticks.left, push.left, labels.left, c)
    + stick(lxR, ly, sticks.right, push.right, labels.right, c)
    + `<text x="${W / 2}" y="${H - 4}" text-anchor="middle" font-size="12" font-weight="700" fill="${c.text}">${esc(`${ctrl.name} · Mode ${mode}`)}</text>`
    + `</svg>`;
}
