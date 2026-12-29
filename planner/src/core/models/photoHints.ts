// Photo hints (docs/PHOTO_HINTS.md): looks over full-size photos for things an inspector may want to check. The model is
// OWLv2, which finds things from a short description; it was not trained on defects, so every result is a hint to look
// at, never a finding. This file holds the sums (tiles, model input, reading the answer); nothing here touches a screen.

import { escapeXml } from "../kml";

export type HintKind = "crack" | "rust" | "part" | "plants" | "water";
export const HINT_LABEL: Record<HintKind, string> = {
  crack: "Possible crack", rust: "Possible rust", part: "Possible missing or loose part", plants: "Possible plants on a line", water: "Possible standing water",
};

/** The descriptions the model looks for (kind null: ordinary things, so a patch that looks more like a river than a puddle
 *  isn't flagged), already turned into its CLIP word numbers (49406 starts, 49407 ends, 0 pads to 16). */
export const PROMPTS: Array<{ kind: HintKind | null; text: string; ids: number[] }> = [
  { kind: "crack", text: "a crack in concrete", ids: [49406, 320, 10334, 530, 9637, 49407] },
  { kind: "crack", text: "a cracked wall", ids: [49406, 320, 19826, 2569, 49407] },
  { kind: "crack", text: "a crack in asphalt", ids: [49406, 320, 10334, 530, 30574, 49407] },
  { kind: "rust", text: "rust on metal", ids: [49406, 14212, 525, 4044, 49407] },
  { kind: "rust", text: "a rusty metal part", ids: [49406, 320, 22646, 4044, 1551, 49407] },
  { kind: "rust", text: "rust stains", ids: [49406, 14212, 32008, 49407] },
  { kind: "part", text: "a missing bolt", ids: [49406, 320, 3423, 13131, 49407] },
  { kind: "part", text: "a broken part", ids: [49406, 320, 5107, 1551, 49407] },
  { kind: "part", text: "a loose hanging cable", ids: [49406, 320, 9786, 4850, 7925, 49407] },
  { kind: "part", text: "a missing roof tile", ids: [49406, 320, 3423, 6449, 8227, 49407] },
  { kind: "part", text: "a broken insulator", ids: [49406, 320, 5107, 8805, 9291, 49407] },
  { kind: "plants", text: "vines growing on a power line", ids: [49406, 21268, 4425, 525, 320, 1807, 1148, 49407] },
  { kind: "plants", text: "tree branches touching a wire", ids: [49406, 2677, 15843, 14088, 320, 7794, 49407] },
  { kind: "plants", text: "plants growing on a utility pole", ids: [49406, 5829, 4425, 525, 320, 14941, 8170, 49407] },
  { kind: "water", text: "a puddle of water", ids: [49406, 320, 33545, 539, 1573, 49407] },
  { kind: "water", text: "standing water on a flat roof", ids: [49406, 2862, 1573, 525, 320, 6313, 6449, 49407] },
  { kind: null, text: "a tree", ids: [49406, 320, 2677, 49407] },
  { kind: null, text: "grass", ids: [49406, 5922, 49407] },
  { kind: null, text: "the sky", ids: [49406, 518, 2390, 49407] },
  { kind: null, text: "clouds", ids: [49406, 6244, 49407] },
  { kind: null, text: "a river", ids: [49406, 320, 2473, 49407] },
  { kind: null, text: "a lake", ids: [49406, 320, 2553, 49407] },
  { kind: null, text: "a road", ids: [49406, 320, 1759, 49407] },
  { kind: null, text: "a wall", ids: [49406, 320, 2569, 49407] },
  { kind: null, text: "a window", ids: [49406, 320, 4879, 49407] },
  { kind: null, text: "a roof", ids: [49406, 320, 6449, 49407] },
  { kind: null, text: "a house", ids: [49406, 320, 1212, 49407] },
  { kind: null, text: "a car", ids: [49406, 320, 1615, 49407] },
  { kind: null, text: "a steel tower", ids: [49406, 320, 4726, 4730, 49407] },
  { kind: null, text: "a power line", ids: [49406, 320, 1807, 1148, 49407] },
  { kind: null, text: "a pole", ids: [49406, 320, 8170, 49407] },
  { kind: null, text: "a pipe", ids: [49406, 320, 10459, 49407] },
  { kind: null, text: "a shadow", ids: [49406, 320, 7068, 49407] },
  { kind: null, text: "a person", ids: [49406, 320, 2533, 49407] },
  { kind: null, text: "a sign", ids: [49406, 320, 2292, 49407] },
  { kind: null, text: "a rock", ids: [49406, 320, 2172, 49407] },
];
const WORDS = 16;
export const promptIds = () => BigInt64Array.from(PROMPTS.flatMap((p) => Array.from({ length: WORDS }, (_, i) => BigInt(p.ids[i] ?? 0))));
export const promptMask = () => BigInt64Array.from(PROMPTS.flatMap((p) => Array.from({ length: WORDS }, (_, i) => (i < p.ids.length ? 1n : 0n))));

/** The model sees squares this many pixels wide. */
export const SIDE = 960;
/** Photo pixels per square: small enough to keep detail, big enough that a 12 MP photo takes 6 looks. */
export const TILE = 1600;

export interface Tile { x: number; y: number; side: number }
/** Square tiles covering a w by h photo, overlapping by at least a tenth so a problem on a seam is seen whole. */
export function tilesFor(w: number, h: number): Tile[] {
  const side = Math.min(TILE, Math.max(w, h));
  const starts = (len: number) => {
    const n = len <= side ? 1 : Math.ceil((len - side) / (side * 0.9)) + 1;
    return Array.from({ length: n }, (_, i) => (n === 1 ? 0 : Math.round(((len - side) * i) / (n - 1))));
  };
  return starts(h).flatMap((y) => starts(w).map((x) => ({ x, y, side })));
}

const MEAN = [0.48145466, 0.4578275, 0.40821073], STD = [0.26862954, 0.26130258, 0.27577711];
/** A SIDE by SIDE RGBA picture as the model's input (colour planes, CLIP's scaling). */
export function modelInput(rgba: Uint8Array | Uint8ClampedArray): Float32Array {
  const n = SIDE * SIDE, out = new Float32Array(n * 3);
  for (let c = 0; c < 3; c++) for (let i = 0; i < n; i++) out[c * n + i] = (rgba[i * 4 + c] / 255 - MEAN[c]) / STD[c];
  return out;
}

/** One hint: a box in 0..1 of the photo's width and height, and the model's own score (0..1). */
export interface Hit { kind: HintKind; score: number; box: [number, number, number, number] }

/** Below MIN_SCORE nothing is kept; the page starts by showing SHOW_SCORE and up (docs/PHOTO_HINTS.md has the trial). */
export const MIN_SCORE = 0.2, SHOW_SCORE = 0.35;

/** Reads the model's answer for one tile of a w by h photo. logits: patches x prompts; boxes: patches x (cx, cy, w, h). */
export function readTile(logits: Float32Array, boxes: Float32Array, t: Tile, w: number, h: number, min = MIN_SCORE): Hit[] {
  const q = PROMPTS.length, out: Hit[] = [];
  for (let p = 0; p * q < logits.length; p++) {
    let best = -Infinity, k = 0;
    for (let i = 0; i < q; i++) if (logits[p * q + i] > best) { best = logits[p * q + i]; k = i; }
    const kind = PROMPTS[k].kind, score = 1 / (1 + Math.exp(-best));
    if (!kind || !(score >= min)) continue;
    const [cx, cy, bw, bh] = boxes.subarray(p * 4, p * 4 + 4);
    const c = (v: number) => Math.min(1, Math.max(0, v));
    const box: Hit["box"] = [c((t.x + (cx - bw / 2) * t.side) / w), c((t.y + (cy - bh / 2) * t.side) / h), c((t.x + (cx + bw / 2) * t.side) / w), c((t.y + (cy + bh / 2) * t.side) / h)];
    // a box over nearly the whole tile says "something here", not where
    if (box[2] > box[0] && box[3] > box[1] && bw * bh < 0.8) out.push({ kind, score, box });
  }
  return out;
}

const area = (b: Hit["box"]) => (b[2] - b[0]) * (b[3] - b[1]);
/** Keeps the best of overlapping boxes of the same kind (the same thing seen twice, or in two tiles), best first. */
export function mergeHits(hits: Hit[], max = 12): Hit[] {
  const kept: Hit[] = [];
  for (const a of [...hits].sort((x, y) => y.score - x.score)) {
    const same = kept.some((b) => {
      const inter = Math.max(0, Math.min(a.box[2], b.box[2]) - Math.max(a.box[0], b.box[0])) * Math.max(0, Math.min(a.box[3], b.box[3]) - Math.max(a.box[1], b.box[1]));
      return b.kind === a.kind && inter > 0.5 * Math.min(area(a.box), area(b.box));
    });
    if (!same) kept.push(a);
    if (kept.length === max) break;
  }
  return kept;
}

/** The model file: OWLv2 base (Google, Apache-2.0), 8-bit ONNX copy, pinned to one version and checked by its SHA-256. */
export const MODEL = {
  url: "https://huggingface.co/Xenova/owlv2-base-patch16-ensemble/resolve/358216f0f0e3fff310fdd486cdd2ebab4ac44bf7/onnx/model_quantized.onnx",
  bytes: 155_312_754,
  sha256: "af8d6a041e4114b06eafabb03047350c7b8f136670a3f8afc7e73c5a74c2b24b",
};

/** A photo with hints a person ticked for the report. jpeg is a shrunken copy as base64. */
export interface ReportPhoto { name: string; takenAt: string | null; at: { lat: number; lon: number } | null; height: string | null; jpeg: string; hits: Hit[] }

const NOTE = "A computer program marked these places and a person picked them for this report. They are hints to look at, not findings: the program is often wrong and misses things, so what isn't marked hasn't been cleared.";
const pct = (v: number) => `${(v * 100).toFixed(2)}%`;
const row = (k: string, v: string) => `<tr><th>${k}</th><td>${v}</td></tr>`;

/** The report's hints section, in the style of the phone app's inspection report (core Inspection.kt); it carries its own style. */
export function hintsSection(photos: ReportPhoto[]): string {
  const items = photos.map((p) => {
    const boxes = p.hits.map((x, i) => `<div class="hbox" style="left:${pct(x.box[0])};top:${pct(x.box[1])};width:${pct(x.box[2] - x.box[0])};height:${pct(x.box[3] - x.box[1])}"><span>${i + 1}</span></div>`).join("");
    const where = p.at ? `${p.at.lat.toFixed(6)}, ${p.at.lon.toFixed(6)} (where the drone was, not the spot itself) · <a href="https://www.openstreetmap.org/?mlat=${p.at.lat.toFixed(6)}&amp;mlon=${p.at.lon.toFixed(6)}#map=19/${p.at.lat.toFixed(6)}/${p.at.lon.toFixed(6)}">Open in OpenStreetMap</a>` : "The photo has no GPS position";
    return `<section class="item"><h3>${escapeXml(p.name)}</h3><div class="pic"><img alt="${escapeXml(p.name)}" src="data:image/jpeg;base64,${p.jpeg}">${boxes}</div><table>`
      + p.hits.map((x, i) => row(`Hint ${i + 1}`, `${HINT_LABEL[x.kind]}, confidence ${Math.round(x.score * 100)}%`)).join("")
      + (p.takenAt ? row("Taken", escapeXml(p.takenAt.replace("T", " "))) : "") + row("Where", where) + (p.height ? row("Drone", escapeXml(p.height)) : "") + "</table></section>";
  }).join("");
  return `<section class="hints"><style>.hints{break-inside:auto!important;page-break-inside:auto!important}.hints .item{break-inside:avoid;margin:20px 0}.hints h3{font-size:16px;margin:0 0 8px}.hints .pic{position:relative;display:inline-block;max-width:100%}.hints img{display:block;max-width:100%}.hbox{position:absolute;border:2px dashed #ffb300;box-sizing:border-box}.hbox span{position:absolute;left:0;top:0;background:#ffb300;color:#000;font:bold 13px sans-serif;padding:0 5px}.hints th{text-align:left;padding-right:12px;vertical-align:top}</style>`
    + `<h2>Hints to review</h2><p>${NOTE}</p>${items}</section>`;
}

/** The phone's inspection report with the hints before its footer; null when the file isn't one. */
export function addToReport(report: string, section: string): string | null {
  const at = report.lastIndexOf("<footer>Made with DroneSurvey");
  return at < 0 ? null : report.slice(0, at) + section + report.slice(at);
}

/** A report with only the hints, for when there's no inspection report from the phone. */
export function hintsReport(section: string): string {
  return `<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>Photo hints</title><style>body{font-family:system-ui,sans-serif;color:#1c1c1c;max-width:880px;margin:0 auto;padding:16px;line-height:1.4}footer{color:#555;font-size:13px}</style></head><body><header><h1>Photo hints</h1></header>${section}<footer>Made with DroneSurvey Planner.</footer></body></html>\n`;
}
