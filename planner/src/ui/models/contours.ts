// File › Models › 7 Export › Contour lines: pick a surface and an interval, see the lines over a height shading, save
// them as DXF (CAD, QGIS) or KML (Google Earth). The sums live in core/models/contours.ts; this draws and wires.
import { btn, h } from "../dom";
import { cloudGrid, contoursDxf, contoursKml, fmtLevel, groundToGrid, intervalM, smooth, traceContours, type ContourResult, type HeightGrid, type HeightUnit } from "../../core/models/contours";
import { frameToLatLon, VERTICAL_TEXT, type GroundGrid, type ModelFrame } from "../../core/models/ground";
import type { PointCloud, VerticalRef } from "../../core/models/pointCloud";

export interface ContourHost {
  cloud: PointCloud;
  frame: ModelFrame;
  name: string;
  /** Step 5 ground, when its position was confirmed. */
  ground: { grid: GroundGrid; vertical: VerticalRef; name: string } | null;
  busy<T>(text: string, f: () => Promise<T>): Promise<T | undefined>;
  save(name: string, kind: "dxf" | "kml", data: Uint8Array): Promise<void>;
}

type Source = "top" | "ground-points" | "ground-step";
const INTERVALS: Array<[string, number, HeightUnit]> = [["1 ft", 1, "ft"], ["2 ft", 2, "ft"], ["5 ft", 5, "ft"], ["10 ft", 10, "ft"], ["0.25 m", 0.25, "m"], ["0.5 m", 0.5, "m"], ["1 m", 1, "m"], ["2 m", 2, "m"], ["5 m", 5, "m"]];
const SMOOTH: Array<[string, number]> = [["None", 0], ["Light", 1], ["Strong", 3]];
const PREVIEW_PX = 420;

type Drawn = { r: ContourResult; grid: HeightGrid; unit: HeightUnit; label: string; vertical: VerticalRef; sourceText: string };
/** Keeps the last choice, and the lines for the open model, while the workspace redraws. */
const pick = { source: "top" as Source, interval: 1, smooth: 1 };
let last: { cloud: PointCloud; drawn: Drawn | { error: string } } | null = null;

export function contourCard(host: ContourHost): HTMLElement {
  const { cloud, frame } = host;
  const local = frame.scale === "local";
  const hasGroundPts = !!cloud.cls?.some((v) => v === 2);
  const sources: Array<[Source, string, boolean]> = [
    ["top", "Top surface (roofs and treetops included)", true],
    ["ground-points", "Points marked as ground", hasGroundPts],
    ["ground-step", host.ground ? `Ground from step 5 (${host.ground.name})` : "Ground from step 5", !!host.ground],
  ];
  if (!sources.find(([s, , ok]) => s === pick.source && ok)) pick.source = "top";
  const source = h("select", { id: "models-contour-source" }, ...sources.map(([s, t, ok]) => h("option", { value: s, disabled: !ok, selected: s === pick.source }, t)));
  const intervals = local ? INTERVALS.filter(([, , u]) => u === "m").map(([t, v, u]) => [t.replace(" m", " units"), v, u] as [string, number, HeightUnit]) : INTERVALS;
  if (!intervals[pick.interval]) pick.interval = 0;
  const interval = h("select", { id: "models-contour-interval" }, ...intervals.map(([t], i) => h("option", { value: i, selected: i === pick.interval }, t)));
  const smoothing = h("select", { id: "models-contour-smooth" }, ...SMOOTH.map(([t, n]) => h("option", { value: n, selected: n === pick.smooth }, t)));
  const out = h("div", { class: "contour-out" });
  let result: Drawn | null = null;

  const vref = (s: Source) => (s === "ground-step" ? host.ground!.vertical : frame.vertical);
  const draw = async () => {
    pick.source = source.value as Source; pick.interval = Number(interval.value); pick.smooth = Number(smoothing.value);
    const [label, v, unit] = intervals[pick.interval];
    await host.busy("Drawing contour lines…", async () => {
      const g = pick.source === "ground-step" ? groundToGrid(host.ground!.grid, frame.origin[2]) : cloudGrid(cloud, pick.source === "ground-points");
      if ("error" in g) { last = { cloud, drawn: g }; return; }
      const grid = smooth(g, pick.smooth);
      const r = traceContours(grid, intervalM(v, unit));
      last = { cloud, drawn: { r, grid, unit, label, vertical: vref(pick.source), sourceText: sources.find(([s]) => s === pick.source)![1] } };
    });
  };

  const show = () => {
    if (last?.cloud !== cloud) return;
    if ("error" in last.drawn) { out.replaceChildren(h("p", { class: "models-small" }, last.drawn.error)); return; }
    result = last.drawn;
    const { r, grid, unit, label } = result;
    const lvl = (m: number) => (local ? `${+m.toFixed(2)} units` : fmtLevel(m, unit));
    const lines: Array<HTMLElement | null> = [h("p", {}, r.lines.length
      ? `${r.lines.length.toLocaleString("en-US")} lines every ${label}, from ${lvl(Math.min(...r.lines.map((l) => l.level)))} to ${lvl(Math.max(...r.lines.map((l) => l.level)))}. Every fifth line is an index line. Heights averaged in ${local ? `${grid.cellM}-unit` : `${+(grid.cellM / 0.3048).toFixed(1)} ft`} squares.`
      : `No lines: the surface spans ${lvl(r.minZ)} to ${lvl(r.maxZ)}, under one ${label} step. Pick a smaller interval.`)];
    if (r.cut) lines.push(h("p", { class: "models-note-line" }, "Stopped at 20,000 lines. Pick a bigger interval or more smoothing."));
    out.replaceChildren(preview(grid, r), ...lines.filter(Boolean) as HTMLElement[],
      h("div", { class: "models-row" },
        btn("Save DXF…", () => void saveDxf(), "small"),
        (() => { const b = btn("Save KML…", () => void saveKml(), "small"); b.disabled = local || frame.crs?.kind !== "utm"; return b; })()));
  };

  const notes = () => {
    const r = result!;
    const placed = !local && frame.crs?.kind === "utm";
    return [
      `Contour lines from ${r.sourceText}, every ${r.label}${r.unit === "ft" ? ` (${+intervalM(1, "ft").toFixed(4)} m a foot)` : ""}.`,
      placed ? `x = easting, y = northing on ${frame.crs!.label}, metres.` : "x, y = the model's own frame (no map position).",
      local ? "Heights in model units (no real scale)." : `Heights: metres, reference ${VERTICAL_TEXT[r.vertical]}${frame.scale === "approximate" ? ", from photo GPS (can be metres off)" : ""}.`,
    ];
  };
  const saveDxf = async () => {
    const offset: [number, number] = !local && frame.crs?.kind === "utm" ? [frame.origin[0], frame.origin[1]] : [0, 0];
    await host.save(`${host.name} contours`, "dxf", new TextEncoder().encode(contoursDxf(result!.r, offset, notes())));
  };
  const saveKml = async () => {
    await host.save(`${host.name} contours`, "kml", new TextEncoder().encode(contoursKml(result!.r, (x, y) => frameToLatLon(frame, x, y), result!.unit, `${host.name} contours every ${result!.label}`)));
  };

  show();
  return h("div", { class: "models-card", id: "models-contours" }, h("h4", {}, "Contour lines"),
    h("p", {}, "Height lines for CAD (DXF) or Google Earth (KML). The top surface follows roofs and trees; use points marked as ground or the step 5 ground for the lie of the land. Lines stop at gaps in the model."),
    h("div", { class: "contour-grid" }, h("label", {}, "Surface"), source, h("label", {}, "Every"), interval, h("label", {}, "Smoothing"), smoothing),
    frame.scale === "approximate" ? h("p", { class: "models-small" }, "This model is scaled from the photos' GPS, so the heights can be several feet off. The lines' shape holds; build with ground control for heights you'll design on.") : null,
    btn("Draw lines", () => void draw(), "small"), out);
}

/** The grid shaded by height with the lines over it, north up. */
function preview(g: HeightGrid, r: ContourResult): HTMLCanvasElement {
  const s = PREVIEW_PX / Math.max(g.cols, g.rows);
  const cv = h("canvas", { class: "contour-preview", width: Math.max(1, Math.round(g.cols * s)), height: Math.max(1, Math.round(g.rows * s)) }) as HTMLCanvasElement;
  const ctx = cv.getContext("2d");
  if (!ctx) return cv;
  const img = new ImageData(g.cols, g.rows), span = Math.max(1e-6, r.maxZ - r.minZ);
  for (let row = 0; row < g.rows; row++) for (let c = 0; c < g.cols; c++) {
    const v = g.z[row * g.cols + c], k = ((g.rows - 1 - row) * g.cols + c) * 4;
    if (Number.isNaN(v)) continue;
    const t = (v - r.minZ) / span;
    img.data[k] = 70 + 150 * t; img.data[k + 1] = 95 + 130 * t; img.data[k + 2] = 70 + 110 * t; img.data[k + 3] = 255;
  }
  const tmp = new OffscreenCanvas(g.cols, g.rows);
  tmp.getContext("2d")!.putImageData(img, 0, 0);
  ctx.imageSmoothingEnabled = false;
  ctx.drawImage(tmp, 0, 0, cv.width, cv.height);
  const px = (x: number) => ((x - g.x0) / g.cellM) * s, py = (y: number) => cv.height - ((y - g.y0) / g.cellM) * s;
  for (const l of r.lines) {
    ctx.strokeStyle = l.index ? "#3a1d08" : "#8a4b1a";
    ctx.lineWidth = l.index ? 1.8 : 0.8;
    ctx.beginPath();
    l.pts.forEach(([x, y], i) => (i ? ctx.lineTo(px(x), py(y)) : ctx.moveTo(px(x), py(y))));
    ctx.stroke();
  }
  return cv;
}
