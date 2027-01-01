// Smoke test of the built app, run only when PLANNER_SMOKE is set (CI and local checks). It drives the real window:
// draws an area with real mouse clicks, moves the tree density slider, starts an orbit and a patrol from the
// "Start a mission" chooser, asks for FAA obstacles, counts map tile loads per
// host, and writes screenshots plus a JSON result. Being offline is fine; NAIP failing while other hosts work is not.
import { app, BrowserWindow } from "electron";
import { promises as fs } from "node:fs";
import http from "node:http";
import { createHash } from "node:crypto";
import path from "node:path";
import { isNewerThanCurrent } from "../src/core/update";
import { nativeImage } from "electron";
import { MODEL, PROMPTS, SIDE } from "../src/core/models/photoHints";
import { buildJpeg, buildLas } from "../test/modelsFixtures";

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
const sha256 = (b: Uint8Array) => createHash("sha256").update(b).digest("hex");

/** Plain GET from the main process, as the phone does (the part after # is never sent). */
function httpGet(url: string): Promise<{ status: number; body: Buffer }> {
  return new Promise((resolve, reject) => {
    const req = http.get(url.split("#")[0], (res) => {
      const chunks: Buffer[] = [];
      res.on("data", (c: Buffer) => chunks.push(c));
      res.on("end", () => resolve({ status: res.statusCode ?? 0, body: Buffer.concat(chunks) }));
      res.on("error", reject);
    });
    req.setTimeout(10000, () => req.destroy(new Error("timeout")));
    req.on("error", reject);
  });
}

/** Fetches a Send to phone URL and checks the body against the SHA-256 and size in its fragment. */
async function fetchTransfer(url: string): Promise<{ status: number; size: number; shaOk: boolean; sizeOk: boolean; error?: string }> {
  const frag = new URLSearchParams(url.split("#")[1] ?? "");
  try {
    const r = await httpGet(url);
    return { status: r.status, size: r.body.length, shaOk: sha256(r.body) === frag.get("sha256"), sizeOk: String(r.body.length) === frag.get("size") };
  } catch (e) {
    return { status: 0, size: 0, shaOk: false, sizeOk: false, error: (e as Error).message };
  }
}

/** A real JPEG (decodable, for the blur score) of a checkerboard with the EXIF and DJI XMP segments of a test photo. */
function smokePhoto(seed: number, lat: number): Uint8Array {
  const w = 320, h = 240, px = Buffer.alloc(w * h * 4);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const v = (((x + seed * 7) >> 4) + (y >> 4)) % 2 ? 220 : 30, i = (y * w + x) * 4;
    px[i] = v; px[i + 1] = v; px[i + 2] = v; px[i + 3] = 255;
  }
  const jpeg = new Uint8Array(nativeImage.createFromBitmap(px, { width: w, height: h }).toJPEG(85));
  const meta = buildJpeg({ make: "DJI", model: "FC3170", time: `2026:12:27 10:0${seed}:00`, focal: 4.5, focal35: 24, w, h, gps: { lat, lon: -120.83 }, xmp: { GpsLatitude: lat, GpsLongitude: -120.83, RelativeAltitude: 60, GimbalPitchDegree: -90 } });
  // APP1 segments of the test photo (Exif then XMP) go right after the real JPEG's start marker.
  let o = 2, end = 2;
  while (meta[o] === 0xff && meta[o + 1] === 0xe1) { o += 2 + ((meta[o + 2] << 8) | meta[o + 3]); end = o; }
  const out = new Uint8Array(jpeg.length + end - 2);
  out.set(jpeg.subarray(0, 2)); out.set(meta.subarray(2, end), 2); out.set(jpeg.subarray(2), end);
  return out;
}

/** A tiny ONNX model with the photo hints model's inputs and outputs that always answers one rust box at 70%: it shows the
 *  runtime loads and answers in the packaged app without fetching the real model. */
function standInModel(): Buffer {
  const int = (n: number): Buffer => { const b: number[] = []; for (; n > 127; n = Math.floor(n / 128)) b.push((n % 128) | 128); b.push(n); return Buffer.from(b); };
  const num = (f: number, n: number) => Buffer.concat([int(f * 8), int(n)]);
  const msg = (f: number, ...parts: Array<Buffer | string>) => { const body = Buffer.concat(parts.map((p) => Buffer.from(p as string))); return Buffer.concat([int(f * 8 + 2), int(body.length), body]); };
  const value = (f: number, name: string, type: number, dims: number[]) => msg(f, msg(1, name), msg(2, msg(1, num(1, type), msg(2, ...dims.map((d) => msg(1, num(1, d)))))));
  const constant = (name: string, dims: number[], data: number[]) => msg(1, msg(2, name), msg(4, "Constant"),
    msg(5, msg(1, "value"), msg(5, ...dims.map((d) => num(1, d)), num(2, 1), msg(9, Buffer.from(Float32Array.from(data).buffer))), num(20, 4)));
  const q = PROMPTS.length, rust = PROMPTS.findIndex((p) => p.kind === "rust");
  const graph = msg(7, constant("logits", [1, 1, q], PROMPTS.map((_, i) => (i === rust ? 0.847 : -9))), constant("pred_boxes", [1, 1, 4], [0.5, 0.4, 0.4, 0.3]), msg(2, "standin"),
    value(11, "input_ids", 7, [q, 16]), value(11, "pixel_values", 1, [1, 3, SIDE, SIDE]), value(11, "attention_mask", 7, [q, 16]), value(12, "logits", 1, [1, 1, q]), value(12, "pred_boxes", 1, [1, 1, 4]));
  return Buffer.concat([num(1, 8), graph, msg(8, num(2, 17))]);
}

export async function runSmoke(win: BrowserWindow, outDir: string): Promise<void> {
  const errors: string[] = [];
  const logs: string[] = [];
  win.webContents.on("console-message", (e) => {
    const line = `[${e.level}] ${e.message}`;
    logs.push(line);
    // Tiles and airspace can't load without internet; those failures are fine.
    if (e.level === "error" && !/Failed to fetch|NetworkError|ERR_|AJAXError|net::|tile|Load failed/i.test(e.message)) errors.push(line);
  });
  win.webContents.on("render-process-gone", (_e, d) => errors.push(`renderer gone: ${d.reason}`));
  // Web requests per host: ok = 2xx/304 answers, failed = other answers or network errors (with why). NAIP counted on
  // its own. "proxy" counts requests a local network proxy refused (dev containers); those say nothing about the host.
  const hosts: Record<string, { ok: number; failed: number; proxy: number; why: Record<string, number>; ms?: number[] }> = {};
  // How long each answered request took (first byte sent to last byte in), per host, for the tile speed line in CI.
  const started = new Map<number, number>();
  const took = (key: string, id: number, end: number) => {
    const t0 = started.get(id);
    started.delete(id);
    if (t0 !== undefined) (hosts[key].ms ??= []).push(Math.round(end - t0));
  };
  const keyOf = (url: string) => {
    try { const h = new URL(url).hostname; return h === "imagery.nationalmap.gov" && url.includes("/exportImage") ? "naip" : h; } catch { return ""; }
  };
  const count = (url: string, ok: boolean, why = "") => {
    let host: string;
    try { host = new URL(url).hostname; } catch { return; }
    if (!host) return;
    const key = host === "imagery.nationalmap.gov" && url.includes("/exportImage") ? "naip" : host;
    const c = (hosts[key] ??= { ok: 0, failed: 0, proxy: 0, why: {} });
    if (ok) { c.ok++; return; }
    c.failed++;
    if (/ERR_TUNNEL_CONNECTION_FAILED|ERR_PROXY/.test(why)) c.proxy++;
    if (why) c.why[why] = (c.why[why] ?? 0) + 1;
  };
  const wr = win.webContents.session.webRequest;
  wr.onSendHeaders({ urls: ["https://*/*"] }, (d) => { started.set(d.id, d.timestamp); });
  wr.onCompleted({ urls: ["https://*/*"] }, (d) => {
    const ok = (d.statusCode >= 200 && d.statusCode < 300) || d.statusCode === 304;
    count(d.url, ok, ok ? "" : `HTTP ${d.statusCode}`);
    const k = keyOf(d.url);
    if (k && hosts[k] && !d.fromCache) took(k, d.id, d.timestamp);
  });
  wr.onErrorOccurred({ urls: ["https://*/*"] }, (d) => { if (d.error !== "net::ERR_ABORTED") count(d.url, false, d.error); });
  const js = <T>(code: string) => win.webContents.executeJavaScript(code) as Promise<T>;
  const shot = async (name: string) => fs.writeFile(path.join(outDir, name), (await win.webContents.capturePage()).toPNG());
  const click = async (x: number, y: number, count = 1) => {
    win.webContents.sendInputEvent({ type: "mouseMove", x, y });
    win.webContents.sendInputEvent({ type: "mouseDown", x, y, button: "left", clickCount: count });
    win.webContents.sendInputEvent({ type: "mouseUp", x, y, button: "left", clickCount: count });
    await wait(250);
  };
  const result: Record<string, unknown> = {};
  try {
    await fs.mkdir(outDir, { recursive: true });
    await wait(5000);
    await shot("01-start.png");
    result.title = await js<string>("document.title");
    result.mapCanvas = await js<boolean>("!!document.querySelector('#map canvas')");
    // the default basemap is NAIP; pick it explicitly in case an earlier run saved another choice
    result.basemapOptions = await js<string[]>("[...document.querySelectorAll('#sel-basemap option')].map(o => o.value)");
    await js("(() => { const s = document.getElementById('sel-basemap'); s.value = 'naip'; s.dispatchEvent(new Event('change')); return true; })()");
    await js("window.confirm = (m) => { console.log('confirm: ' + m); return true; }; window.alert = (m) => console.log('alert: ' + m); localStorage.clear(); document.getElementById('btn-new')?.click(); true");
    await wait(500);
    // New opens the "Start a mission" chooser; Blank closes it and leaves the toolbar tools to do the rest.
    result.chooserOnNew = await js<boolean>("!!document.getElementById('mode-chooser') && !document.getElementById('mode-chooser').hidden");
    await shot("01b-chooser.png");
    await js("document.getElementById('mode-blank')?.click(); true");
    await wait(300);
    const r = await js<{ x: number; y: number; w: number; h: number }>(
      "(() => { const b = document.getElementById('map').getBoundingClientRect(); return { x: b.x, y: b.y, w: b.width, h: b.height }; })()");
    const cx = Math.round(r.x + r.w / 2), cy = Math.round(r.y + r.h / 2);
    // Offsets scale with the map's size: CI's Windows screen is small, and fixed offsets hit the hint bar or panels.
    const ox = Math.round(Math.min(120, r.w * 0.14)), oy = Math.round(Math.min(100, r.h * 0.14));
    const sx = (k: number) => Math.round(k * ox / 120), sy = (k: number) => Math.round(k * oy / 100);
    result.mapRect = r;
    // zoom in two steps so the area is a realistic few hundred metres across
    for (let i = 0; i < 2; i++) { await js("document.querySelector('.maplibregl-ctrl-zoom-in')?.click(); true"); await wait(700); }
    // takeoff, then a 4-corner area
    await js("document.getElementById('tool-takeoff').click(); true");
    await click(cx - sx(150), cy + sy(150));
    await js("document.getElementById('tool-area').click(); true");
    for (const [dx, dy] of [[-120, -100], [120, -100], [120, 100], [-120, 100]]) await click(cx + sx(dx), cy + sy(dy));
    result.areaHint = await js<string>("document.getElementById('hint')?.innerText ?? ''");
    await js("[...document.querySelectorAll('#hint button')].find(b => b.textContent === 'Finish')?.click(); true");
    await wait(1500);
    const photos = () => js<number>("Number((document.getElementById('sum-photos')?.textContent ?? '').replace(/,/g, ''))");
    const summaryText = () => js<string>("document.getElementById('summary').innerText");
    result.summaryBefore = await summaryText();
    await shot("02-area.png");
    // Pack 07 Mission tab: height reference first, first climb (164 ft by default) with its switch, end of route.
    await js("document.getElementById('tab-mission')?.click(); true");
    await wait(300);
    result.missionTab = await js<{ visible: boolean; safeStart: boolean; text: string; climbTag: string }>("(() => ({ visible: !document.getElementById('pane-mission').hidden, safeStart: !!document.getElementById('chk-safe-start')?.checked, text: (document.getElementById('mission-block')?.innerText ?? '').slice(0, 400), climbTag: document.getElementById('climb-tag')?.innerText ?? '' }))()");
    await shot("02b-mission-tab.png");
    // Area downloads (docs/AREA_DOWNLOADS.md): the ground model block's Download button opens the list for the mission area.
    try {
      await js("document.getElementById('btn-download-ground')?.scrollIntoView({ block: 'center' }); document.getElementById('btn-download-ground')?.click(); true");
      for (let t = 0; t < 40 && !(await js<boolean>("!!document.getElementById('dl-dialog')?.open && !document.getElementById('dl-busy')")); t++) await wait(250);
      result.downloadDialog = await js<string>("(document.getElementById('dl-dialog')?.innerText ?? '').slice(0, 600)");
      await shot("02e-download-ground.png");
      await js("document.getElementById('dl-dialog')?.close(); true");
    } catch (e) { result.downloadDialogError = String(e); }
    // Your zones: a no-fly circle drawn over the area is checked against the route; split by battery cuts it in parts.
    try {
      await js("[...document.querySelectorAll('#zones-block button')].find(b => b.textContent === 'No-fly circle')?.click(); true");
      await wait(200);
      result.zoneHint = await js<string>("document.getElementById('hint')?.innerText ?? ''");
      await click(cx + sx(40), cy + sy(30));
      await click(cx + sx(90), cy + sy(40));
      await wait(1200);
      result.zoneRows = await js<number>("document.querySelectorAll('#zone-list .zone-row').length");
      result.zoneTags = await js<number>("document.querySelectorAll('.zone-tag').length");
      result.zoneWarning = (await js<string>("document.getElementById('warnings').innerText")).split("\n").filter((l) => /no-fly zone/.test(l)).slice(0, 2);
      await js("document.getElementById('chk-split')?.click(); true");
      await wait(600);
      await js("(() => { const m = document.getElementById('split-minutes'); if (!m) return false; m.value = '2'; m.dispatchEvent(new Event('change', { bubbles: true })); return true; })()");
      await wait(1500);
      result.splitParts = await js<number>("document.querySelectorAll('#part-list li').length");
      result.partTags = await js<number>("document.querySelectorAll('.part-tag').length");
      await shot("02c-zones-split.png");
      // Start from spot (pack 08, planner display only): pick Part 2, the chip says so, then back to the whole route.
      const pickStart = (k: number) => js<boolean>(`(() => { const s = document.getElementById('start-pick'); if (!s || s.options.length <= ${k}) return false; s.value = s.options[${k}].value; s.dispatchEvent(new Event('change', { bubbles: true })); return true; })()`);
      if (await pickStart(2)) {
        await wait(500);
        result.startChip = await js<string>("document.getElementById('map-chip')?.hidden ? '' : (document.getElementById('map-chip')?.textContent ?? '')");
        result.startSummary = await js<string>("document.getElementById('start-summary')?.textContent ?? ''");
        await shot("02d-start-from-spot.png");
        await pickStart(0);
        await wait(300);
      }
    } catch (e) {
      errors.push(`zones/split smoke: ${(e as Error).message}`);
    }
    await js("document.getElementById('tab-shape')?.click(); true");
    await wait(200);
    const setTrees = (v: number) => js<boolean>(`(() => { const s = [...document.querySelectorAll('#panel input[type=range]')].find(i => i.closest('.tree')); if (!s) return false; s.value = '${v}'; s.dispatchEvent(new Event('input', { bubbles: true })); s.dispatchEvent(new Event('change', { bubbles: true })); return true; })()`);
    result.treeSliderFound = await setTrees(0);
    await wait(800);
    result.photosOpen = await photos();
    result.summaryOpen = await summaryText();
    await setTrees(100);
    await wait(1200);
    result.photosDense = await photos();
    result.summaryDense = await summaryText();
    await shot("03-dense-trees.png");
    result.warnings = await js<string>("document.getElementById('warnings').innerText");
    // Known obstacles: wait up to 60 s for OpenStreetMap and the FAA file (only loads with internet).
    for (let i = 0; i < 60; i++) {
      const t = await js<string>("document.getElementById('warnings').innerText");
      if (!/Loading known obstacles/.test(t) && /obstacle/i.test(t)) break;
      await wait(1000);
    }
    result.obstacleLines = (await js<string>("document.getElementById('warnings').innerText")).split("\n").filter((l) => /obstacle|power line|tower|building/i.test(l)).slice(0, 12);
    const waypoints = () => js<number>("Number((document.getElementById('sum-spots')?.textContent ?? '').replace(/,/g, ''))");
    // New, then "Orbit a pin": the hint asks for the takeoff first, then the pin.
    await js("document.getElementById('btn-new').click(); true");
    await wait(400);
    result.orbitChooserShown = await js<boolean>("!document.getElementById('mode-chooser').hidden");
    await js("document.getElementById('mode-orbit').click(); true");
    await wait(300);
    result.orbitHintTakeoff = await js<string>("document.getElementById('hint').innerText");
    await click(cx - sx(150), cy + sy(150));
    result.orbitHintPin = await js<string>("document.getElementById('hint').innerText");
    await click(cx + 20, cy - 20);
    await wait(1500);
    result.orbitWaypoints = await waypoints();
    result.orbitPanel = await js<string>("(document.getElementById('shape-block')?.innerText ?? '').slice(0, 400)");
    await shot("04-orbit.png");
    // New, then "Patrol an area": takeoff, four corners, Finish (loop).
    await js("document.getElementById('btn-new').click(); true");
    await wait(400);
    await js("document.getElementById('mode-patrol').click(); true");
    await wait(300);
    await click(cx - sx(150), cy + sy(150));
    await wait(300);
    // Keep the corners below the hint bar: on a small screen it wraps and covers the top of the map, and a click on
    // its Finish (loop) button ended the patrol early on CI's Windows runner.
    const hb = await js<number>("document.getElementById('hint')?.getBoundingClientRect().bottom ?? 0");
    const top = Math.max(cy - sy(80), Math.round(hb) + 16), bottom = Math.min(cy + sy(90), Math.round(r.y + r.h) - 24);
    result.patrolBand = { top, bottom, hintBottom: hb };
    for (const [x, y] of [[cx - sx(100), top], [cx + sx(110), top], [cx + sx(130), bottom], [cx - sx(90), bottom]]) { await click(x, y); await wait(250); }
    // On a small screen a click can still land on a handle; add more points until there are at least 3.
    const patrolCount = async () => Number(((await js<string>("document.getElementById('hint')?.innerText ?? ''")).match(/(\d+) (?:points|so far)/) ?? [])[1] ?? 0);
    for (const [x, y] of [[cx, bottom - 10], [cx - sx(60), Math.round((top + bottom) / 2)], [cx + sx(40), bottom - 20]]) { if ((await patrolCount()) >= 3) break; await click(x, y); await wait(300); }
    result.patrolHint = await js<string>("document.getElementById('hint')?.innerText ?? ''");
    await shot("05-patrol-drawing.png");
    await js("document.getElementById('hint-finish-loop')?.click(); true");
    await wait(1500);
    result.patrolWaypoints = await waypoints();
    result.patrolPanel = await js<string>("(document.getElementById('shape-block')?.innerText ?? '').slice(0, 600)");
    await shot("06-patrol.png");
    // New, then "Waypoint mission": takeoff, four points, Done. Then Ctrl+click two markers, batch-raise them 10 m,
    // check only those two changed, aim at a target (preview only), and play the route for about 2 s.
    try {
      await js("document.getElementById('btn-new').click(); true");
      await wait(400);
      await js("document.getElementById('mode-waypoints').click(); true");
      await wait(300);
      await click(cx - sx(150), cy + sy(150));
      for (const [dx, dy] of [[-100, -60], [0, -90], [100, -40], [60, 60]]) await click(cx + sx(dx), cy + sy(dy));
      await js("[...document.querySelectorAll('#hint button')].find(b => b.textContent === 'Done')?.click(); true");
      await wait(1200);
      const heights = () => js<string[]>("[...document.querySelectorAll('.points-table tbody tr')].map(r => r.children[1]?.textContent ?? '')");
      result.wpPoints = await js<number>("document.querySelectorAll('.h-wp').length");
      await js("document.getElementById('tab-mission')?.click(); true");
      await wait(300);
      await shot("06b-mission-settings.png");
      // Clear the selection the drawing left, then Ctrl+click markers 2 and 3.
      await js("document.querySelector('.points-table') && [...document.querySelectorAll('#panel button')].find(b => b.textContent === 'None')?.click(); true");
      await wait(200);
      const marks = await js<{ x: number; y: number }[]>("[...document.querySelectorAll('.h-wp')].map(e => { const b = e.getBoundingClientRect(); return { x: Math.round(b.x + b.width / 2), y: Math.round(b.y + b.height / 2) }; })");
      for (const m of marks.slice(1, 3)) {
        win.webContents.sendInputEvent({ type: "mouseMove", x: m.x, y: m.y });
        win.webContents.sendInputEvent({ type: "mouseDown", x: m.x, y: m.y, button: "left", clickCount: 1, modifiers: ["control"] });
        win.webContents.sendInputEvent({ type: "mouseUp", x: m.x, y: m.y, button: "left", clickCount: 1, modifiers: ["control"] });
        await wait(300);
      }
      result.wpSelectedMarkers = await js<number>("document.querySelectorAll('.h-wp.msel').length");
      result.wpSelectedText = await js<string>("document.getElementById('points-selected')?.textContent ?? ''");
      const before = await heights();
      result.wpHeightsBefore = before;
      await js("(() => { const i = document.getElementById('batch-offsetAgl'); if (!i) return false; i.value = '10'; i.dispatchEvent(new Event('input', { bubbles: true })); return true; })()");
      await wait(300);
      result.wpBatchPreview = await js<string>("document.getElementById('batch-preview')?.innerText ?? ''");
      result.wpPreviewMarkers = await js<number>("document.querySelectorAll('.h-wp.pv').length");
      await js("document.getElementById('batch-apply')?.scrollIntoView({ block: 'end' }); true");
      await wait(400);
      await shot("07-batch-preview.png");
      result.wpBatchCard = await js<{ count: string; rows: number; proposal: boolean; chip: string }>("(() => ({ count: document.getElementById('batch-count')?.textContent ?? '', rows: document.querySelectorAll('#batch-preview .cp-rows li').length, proposal: !document.getElementById('lg-proposal')?.hidden, chip: document.getElementById('map-chip')?.hidden ? '' : document.getElementById('map-chip')?.textContent ?? '' }))()");
      await js("document.getElementById('batch-apply')?.click(); true");
      await wait(600);
      const after = await heights();
      result.wpHeightsAfter = after;
      const changed = before.map((b, i) => (b !== after[i] ? i : -1)).filter((i) => i >= 0);
      result.wpChangedRows = changed;
      // +10 in the entry unit (feet by default); the table shows the same unit.
      const up10 = (b: string, a: string) => Math.abs(parseInt(a, 10) - parseInt(b, 10) - 10) <= 1 && a.replace(/[\d\s-]/g, "") === b.replace(/[\d\s-]/g, "");
      result.wpBatchOk = changed.length === 2 && changed[0] === 1 && changed[1] === 2 && up10(before[1], after[1]) && up10(before[2], after[2]);
      await shot("08-batch-applied.png");
      // Esc drops a preview without applying it: fill the field again, press Esc, nothing changes.
      await js("(() => { const i = document.getElementById('batch-offsetAgl'); if (!i) return false; i.value = '50'; i.dispatchEvent(new Event('input', { bubbles: true })); return true; })()");
      await wait(300);
      result.escPreviewBefore = await js<boolean>("!document.getElementById('lg-proposal')?.hidden");
      await js("document.activeElement?.blur(); true");
      win.webContents.sendInputEvent({ type: "keyDown", keyCode: "Escape" });
      win.webContents.sendInputEvent({ type: "keyUp", keyCode: "Escape" });
      await wait(400);
      result.escCleared = await js<{ field: string; proposal: boolean; heights: string[] }>("(() => ({ field: document.getElementById('batch-offsetAgl')?.value ?? '(gone)', proposal: !document.getElementById('lg-proposal')?.hidden, heights: [...document.querySelectorAll('.points-table tbody tr')].map(r => r.children[1]?.textContent ?? '') }))()");
      // Aim at a target: pick it on the map; the preview lists the selected points (nothing is applied).
      await js("(() => { const d = document.querySelector('details.aim'); if (d) d.open = true; document.getElementById('aim-pick')?.click(); return true; })()");
      await wait(200);
      await click(cx + sx(10), cy + sy(10));
      await wait(500);
      result.aimPreview = (await js<string>("document.getElementById('aim-preview')?.innerText ?? ''")).slice(0, 400);
      result.aimLayout = await js<unknown>("(() => { const e = document.getElementById('aim-preview'); const d = document.querySelector('details.aim'); e?.scrollIntoView({ block: 'center' }); return { open: d?.open, rect: e?.getBoundingClientRect().toJSON(), scroll: document.getElementById('side-scroll').scrollTop, sh: document.getElementById('side-scroll').scrollHeight }; })()");
      await wait(400);
      await shot("09-aim-preview.png");
      // Playback: ×10 for about 2 s; the drone must move (with the safe start it first climbs straight up, so height counts).
      await js("(() => { const s = document.getElementById('pb-speed'); s.value = '10'; s.dispatchEvent(new Event('change')); return true; })()");
      const pos = () => js<{ t: string; lat: string; lon: string; alt: string }>("(() => { const d = document.getElementById('playback').dataset; return { t: d.t ?? '', lat: d.lat ?? '', lon: d.lon ?? '', alt: d.alt ?? '' }; })()");
      const p0 = await pos();
      await js("document.getElementById('pb-play')?.click(); true");
      await wait(2000);
      const p1 = await pos();
      result.playback = { before: p0, after: p1, marker: await js<boolean>("!!document.querySelector('.sim-drone')"), readout: await js<string>("document.getElementById('pb-readout')?.innerText ?? ''") };
      result.playbackMoved = p0.lat !== p1.lat || p0.lon !== p1.lon || p0.alt !== p1.alt;
      await shot("10-playback.png");
      await js("document.getElementById('pb-play')?.click(); true"); // pause
      // Stick view (Q6): the remote with its sticks shows while the preview is up. Picture it for two remotes; the names
      // match planner.yml's 5[0-9]-studio-*.png so the pictures are printed in the log too.
      result.stickView = await js<unknown>("(() => { const e = document.getElementById('stick-view'); return { shown: !!e && !e.hidden, left: e?.dataset.left ?? '', right: e?.dataset.right ?? '', words: document.getElementById('sv-words')?.innerText ?? '', gimbal: document.getElementById('sv-gimbal')?.innerText ?? '' }; })()");
      const stickShot = async (name: string) => {
        const r = await js<{ x: number; y: number; width: number; height: number } | null>("(() => { const e = document.getElementById('stick-view'); if (!e || e.hidden) return null; const b = e.getBoundingClientRect(); return { x: Math.floor(b.x), y: Math.floor(b.y), width: Math.ceil(b.width), height: Math.ceil(b.height) }; })()");
        if (r) await fs.writeFile(path.join(outDir, name), (await win.webContents.capturePage(r)).toPNG());
      };
      const setDrone = (d: string) => js<string>(`(() => { const s = document.getElementById('sel-drone'); const was = s.value; s.value = ${JSON.stringify(d)}; s.dispatchEvent(new Event('change')); return was; })()`);
      const droneWas = await setDrone("MAVIC_AIR_2");
      await wait(500);
      await stickShot("58-studio-sticks-air2.png");
      await setDrone("PHANTOM_4_PRO_V2");
      await wait(500);
      await stickShot("59-studio-sticks-p4.png");
      await setDrone(droneWas);
      await wait(400);
      // Stop the preview so the stick view leaves the map: on Windows' smaller window it covers the spots later steps click.
      await js("document.getElementById('pb-stop')?.click(); true");
      await wait(200);
      result.stickViewHiddenAfterStop = await js<boolean>("!!document.getElementById('stick-view')?.hidden");
      // Shift+drag a box around every path marker: all of them become selected.
      const all = await js<{ x: number; y: number }[]>("[...document.querySelectorAll('.h-wp')].map(e => { const b = e.getBoundingClientRect(); return { x: Math.round(b.x + b.width / 2), y: Math.round(b.y + b.height / 2) }; })");
      if (all.length) {
        const x0 = Math.min(...all.map((m) => m.x)) - 30, y0 = Math.min(...all.map((m) => m.y)) - 30;
        const x1 = Math.max(...all.map((m) => m.x)) + 30, y1 = Math.max(...all.map((m) => m.y)) + 30;
        win.webContents.sendInputEvent({ type: "mouseMove", x: x0, y: y0, modifiers: ["shift"] });
        win.webContents.sendInputEvent({ type: "mouseDown", x: x0, y: y0, button: "left", clickCount: 1, modifiers: ["shift"] });
        for (let k = 1; k <= 5; k++) {
          win.webContents.sendInputEvent({ type: "mouseMove", x: Math.round(x0 + ((x1 - x0) * k) / 5), y: Math.round(y0 + ((y1 - y0) * k) / 5), modifiers: ["shift", "leftbuttondown"] });
          await wait(40);
        }
        win.webContents.sendInputEvent({ type: "mouseUp", x: x1, y: y1, button: "left", clickCount: 1, modifiers: ["shift"] });
        await wait(400);
      }
      result.boxSelected = await js<number>("document.querySelectorAll('.h-wp.msel').length");
      await shot("11-box-select.png");
      // One point on its own: its On arrival card has the Stop here switch (fluid flight flies through points with nothing to do).
      win.webContents.sendInputEvent({ type: "keyDown", keyCode: "Escape" });
      win.webContents.sendInputEvent({ type: "keyUp", keyCode: "Escape" });
      await wait(200);
      if (all[2]) {
        win.webContents.sendInputEvent({ type: "mouseMove", x: all[2].x, y: all[2].y });
        win.webContents.sendInputEvent({ type: "mouseDown", x: all[2].x, y: all[2].y, button: "left", clickCount: 1 });
        win.webContents.sendInputEvent({ type: "mouseUp", x: all[2].x, y: all[2].y, button: "left", clickCount: 1 });
        await wait(500);
      }
      result.stopHere = await js<boolean>("(() => { const l = [...document.querySelectorAll('#panel label')].find(e => e.textContent?.includes('Stop here')); l?.scrollIntoView({ block: 'center' }); return !!l; })()");
      await wait(300);
      await shot("14-stop-here.png");
    } catch (e) {
      errors.push(`waypoint batch/playback smoke: ${(e as Error).message}`);
    }
    // Export…: five labelled formats; Litchi and DJI WPML open a preview with the loss report (nothing is saved here).
    try {
      await js("document.getElementById('exp-all')?.click(); true");
      await wait(300);
      result.exportFormats = await js<string[]>("[...document.querySelectorAll('#interop-dialog .interop-format')].map(l => l.querySelector('b')?.textContent + ' | ' + l.querySelector('.interop-tag')?.textContent)");
      await js("(() => { const r = document.getElementById('interop-fmt-litchi'); r.checked = true; r.dispatchEvent(new Event('change')); [...document.querySelectorAll('#interop-dialog button')].find(b => b.textContent === 'Next')?.click(); return true; })()");
      await wait(500);
      result.litchiBanner = await js<string>("document.querySelector('#interop-dialog .interop-banner')?.textContent ?? ''");
      result.litchiSampleHead = (await js<string>("document.querySelector('#interop-dialog .interop-sample')?.textContent ?? ''")).split("\n")[0].slice(0, 60);
      result.litchiReportLines = await js<number>("document.querySelectorAll('#interop-dialog .interop-report li').length");
      await shot("11-litchi-preview.png");
      await js("[...document.querySelectorAll('#interop-dialog button')].find(b => b.textContent === 'Back')?.click(); true");
      await wait(300);
      await js("(() => { const r = document.getElementById('interop-fmt-wpml'); r.checked = true; r.dispatchEvent(new Event('change')); [...document.querySelectorAll('#interop-dialog button')].find(b => b.textContent === 'Next')?.click(); return true; })()");
      await wait(800);
      result.wpmlBanner = await js<string>("document.querySelector('#interop-dialog .interop-banner')?.textContent ?? ''");
      await shot("12-wpml-preview.png");
      await js("[...document.querySelectorAll('#interop-dialog button')].find(b => b.textContent === 'Back')?.click(); true");
      await wait(300);
      await js("(() => { const r = document.getElementById('interop-fmt-djifly'); r.checked = true; r.dispatchEvent(new Event('change')); [...document.querySelectorAll('#interop-dialog button')].find(b => b.textContent === 'Next')?.click(); return true; })()");
      await wait(800);
      result.djiFlyBanner = await js<string>("document.querySelector('#interop-dialog .interop-banner')?.textContent ?? ''");
      result.djiFlyDrones = await js<number>("document.querySelectorAll('#djifly-drone option').length");
      if (!String(result.djiFlyBanner).startsWith("DJI Fly waypoint file, untested")) errors.push(`DJI Fly export preview: banner "${result.djiFlyBanner}"`);
      await shot("13-djifly-preview.png");
      await js("[...document.querySelectorAll('#interop-dialog button')].find(b => b.textContent === 'Cancel')?.click(); true");
      await wait(200);
      result.exportDialogClosed = await js<boolean>("!document.getElementById('interop-dialog')");
    } catch (e) {
      errors.push(`export dialog smoke: ${(e as Error).message}`);
    }
    // More shapes: a panorama (25 turn-and-shoot photos), a point of interest pin, and a corridor along a drawn line.
    try {
      await js("document.getElementById('btn-new').click(); true");
      await wait(400);
      await js("document.getElementById('mode-blank')?.click(); true");
      await wait(300);
      await js("document.getElementById('tool-takeoff').click(); true");
      await click(cx - sx(150), cy + sy(150));
      await js("document.getElementById('tool-panorama').click(); true");
      await wait(200);
      result.panoHint = await js<string>("document.getElementById('hint')?.innerText ?? ''");
      await click(cx, cy);
      await wait(1500);
      result.panoSpots = await waypoints();
      result.panoPanel = await js<string>("(document.getElementById('shape-block')?.innerText ?? '').slice(0, 600)");
      await shot("12b-panorama.png");
      await js("document.getElementById('tool-poi').click(); true");
      await wait(200);
      await click(cx + sx(80), cy - sy(40));
      await wait(600);
      result.poiPins = await js<number>("document.querySelectorAll('.h-poi').length");
      await js("document.getElementById('tool-corridor').click(); true");
      await wait(200);
      await click(cx - sx(100), cy + sy(60));
      await click(cx + sx(100), cy + sy(70));
      await js("[...document.querySelectorAll('#hint button')].find(b => b.textContent === 'Finish')?.click(); true");
      await wait(1500);
      result.corridorPanel = await js<string>("(document.getElementById('shape-block')?.innerText ?? '').slice(0, 600)");
      result.moreShapesSpots = await waypoints();
      await shot("12c-corridor.png");
    } catch (e) {
      errors.push(`more shapes smoke: ${(e as Error).message}`);
    }
    // Test pattern from the chooser (takeoff, then the pattern's centre), its review boundary, the Heights card and the
    // save review: blocked while terrain follow has no ground heights (offline here), then the explicit launch choice.
    // Done at a made-up spot (40.0000, -105.0000) with ground-height tiles refused, so it runs the offline case.
    let blockTerrain = true;
    wr.onBeforeRequest({ urls: ["https://s3.amazonaws.com/elevation-tiles-prod/*"] }, (_d, cb) => cb({ cancel: blockTerrain }));
    try {
      await js("document.getElementById('btn-new').click(); true");
      await wait(400);
      await js("(() => { const i = document.querySelector('.search-ctrl input'); i.value = '40.0000, -105.0000'; i.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true })); return true; })()");
      await wait(7000); // the map flies there
      await js("document.getElementById('mode-test').click(); true");
      await wait(300);
      result.testToast = await js<string>("document.getElementById('toast').innerText");
      await click(cx + sx(20), cy - sy(20)); // the centre; with no takeoff yet it is the takeoff too
      await wait(1800);
      result.testWaypoints = await waypoints();
      result.testBoundary = await js<string>("document.getElementById('boundary-result')?.innerText ?? ''");
      const mb = /Furthest planned point: ([\d.]+) m/.exec(String(result.testBoundary));
      result.testBoundaryMaxM = mb ? Number(mb[1]) : null;
      result.testHeightsState = await js<string>("document.querySelector('#heights-card .hc-state')?.innerText ?? ''");
      result.testWarnings = (await js<string>("document.getElementById('warnings').innerText")).split("\n").filter((l) => /boundary|Terrain follow|ground/i.test(l)).slice(0, 6);
      await js("(() => { const d = document.querySelector('#heights-card details'); if (d) d.open = true; document.getElementById('heights-card')?.scrollIntoView({ block: 'start' }); return true; })()");
      for (let i = 0; i < 2; i++) { await js("document.querySelector('.maplibregl-ctrl-zoom-in')?.click(); true"); await wait(700); }
      await shot("10-test-pattern.png");
      // Pack 07 Checks tab: each row names its place; clicking one marks it on the map.
      await js("document.getElementById('tab-checks')?.click(); true");
      await wait(300);
      result.checksRows = await js<string[]>("[...document.querySelectorAll('#height-checks .check-row')].map(r => r.querySelector('.ck-title')?.textContent ?? '')");
      await js("document.querySelector('#height-checks button.check-row')?.click(); true");
      await wait(900);
      result.checksLocate = await js<{ chip: string; sel: number }>("(() => ({ chip: document.getElementById('map-chip')?.hidden ? '' : (document.getElementById('map-chip')?.textContent ?? ''), sel: document.querySelectorAll('#height-checks .check-row.sel').length }))()");
      await shot("10b-checks.png");
      await js("document.getElementById('btn-save').click(); true");
      await wait(700);
      result.reviewShown = await js<boolean>("!!document.getElementById('save-review') && !document.getElementById('save-review').hidden");
      result.reviewBlocked = await js<boolean>("!!document.querySelector('#save-review .review-block')");
      result.reviewText = (await js<string>("document.getElementById('save-review')?.innerText ?? ''")).slice(0, 1600);
      await shot("11-save-review-blocked.png");
      await js("[...document.querySelectorAll('#save-review button')].find(b => /relative to launch/.test(b.textContent))?.click(); true");
      await wait(900);
      result.reviewAfterLaunch = (await js<string>("document.getElementById('save-review')?.innerText ?? ''")).slice(0, 1200);
      result.reviewButtonsAfterLaunch = await js<string[]>("[...document.querySelectorAll('#save-review .review-buttons button')].map(b => b.textContent)");
      await shot("12-save-review-launch.png");
      // A review row goes back to the map at its place.
      result.reviewRows = await js<number>("document.querySelectorAll('#save-review .review-row').length");
      await js("document.querySelector('#save-review button.review-row')?.click(); true");
      await wait(900);
      result.reviewLocate = await js<{ closed: boolean; chip: string }>("(() => ({ closed: document.getElementById('save-review').hidden, chip: document.getElementById('map-chip')?.hidden ? '' : (document.getElementById('map-chip')?.textContent ?? '') }))()");
      await shot("12b-review-locate.png");
      await js("document.getElementById('review-back')?.click(); true");
      await wait(300);
      result.reviewClosed = await js<boolean>("document.getElementById('save-review').hidden");
      // File › Send to phone: the same review, then the QR window; fetch the mission back from the code's URL.
      await js("document.getElementById('btn-send').click(); true");
      await wait(700);
      result.sendReview = await js<{ shown: boolean; title: string; buttons: string[] }>("(() => ({ shown: !document.getElementById('save-review').hidden, title: document.getElementById('review-title')?.textContent ?? '', buttons: [...document.querySelectorAll('#save-review .review-buttons button')].map(b => b.textContent) }))()");
      await js("document.getElementById('review-send')?.click(); true");
      for (let i = 0; i < 20 && !(await js<boolean>("!!document.getElementById('send-dialog')?.open")); i++) await wait(250);
      // the mission in the code itself (format DSQ2, one code or a series), no network needed
      const sendState = "(() => { const d = document.getElementById('send-dialog'); const c = document.getElementById('send-qr'); return { open: !!d && d.open, method: document.getElementById('send-content')?.dataset.method ?? '', code: c?.dataset.text ?? '', qrPx: c?.width ?? 0, reason: document.getElementById('send-reason')?.textContent ?? '', facts: document.getElementById('send-facts')?.textContent ?? '', part: document.getElementById('send-part')?.textContent ?? '' }; })()";
      type SendState = { open: boolean; method: string; code: string; qrPx: number; reason: string; facts: string; part: string };
      const s1 = await js<SendState>(sendState);
      // sample for up to 3 s: a 2-code series alternates every 250 ms, so one fixed wait can land on the same code again
      let s2 = s1;
      for (let i = 0; i < 20 && s2.part === s1.part; i++) { await wait(150); s2 = await js<SendState>(sendState); }
      result.sendCodes = { ...s1, partLater: s2.part, codeLater: s2.code.slice(0, 12) };
      await shot("12c-send-to-phone-codes.png");
      // the pilot can still switch to the Wi-Fi link
      await js("document.getElementById('send-change')?.click(); true");
      await wait(200);
      await js("document.getElementById('send-method-wifi')?.click(); true");
      for (let i = 0; i < 20 && !(await js<boolean>("!!document.getElementById('send-countdown')")); i++) await wait(250);
      result.sendDialog = await js<{ open: boolean; url: string; qrPx: number; countdown: string; picker: boolean; text: string }>("(() => { const d = document.getElementById('send-dialog'); const c = document.getElementById('send-qr'); return { open: !!d && d.open, url: c?.dataset.url ?? '', qrPx: c?.width ?? 0, countdown: document.getElementById('send-countdown')?.textContent ?? '', picker: !!document.getElementById('send-address'), text: (d?.innerText ?? '').slice(0, 900) }; })()");
      await shot("12d-send-to-phone-wifi.png");
      const sendUrl = (result.sendDialog as { url: string }).url;
      if (sendUrl) result.sendFetch = await fetchTransfer(sendUrl);
      await js("document.getElementById('send-stop')?.click(); true");
      await wait(400);
      result.sendClosed = await js<boolean>("!document.getElementById('send-dialog')");
      if (sendUrl) result.sendAfterStop = await fetchTransfer(sendUrl);
      result.testHeightsAfterLaunch = await js<string>("document.querySelector('#heights-card .note')?.innerText ?? ''");
      await shot("13-heights-launch-relative.png");
      // Bright sun contrast (View menu).
      await js("document.getElementById('tog-sun')?.click(); true");
      await wait(400);
      result.sunTheme = await js<string>("document.documentElement.dataset.theme ?? ''");
      await shot("14-bright-sun.png");
      await js("document.getElementById('tog-sun')?.click(); true");
      await wait(200);
      // Above obstacles (lidar): smoke runs never ask the lidar server, so the obstacle heights stay unavailable and the
      // save review must be blocked, with the way back to ground heights offered.
      try {
        result.lidarBridge = await js<unknown>("window.planner?.lidarItems ? window.planner.lidarItems({ west: -120.84, south: 38.90, east: -120.83, north: 38.91 }) : 'missing'");
        await js("document.querySelector('.tabs [role=tab][data-pane=pane-mission]')?.click(); true");
        await js("(() => { const s = document.getElementById('sel-height-from'); s.value = 'obstacles'; s.dispatchEvent(new Event('change')); return true; })()");
        await wait(2500);
        result.aboveObstacles = await js<unknown>(`(() => ({
          fieldsShown: [...document.querySelectorAll('#mission-block .surface-only')].filter(e => !e.hidden).length,
          cameraButton: !!document.getElementById('btn-camera-check') && !document.getElementById('btn-camera-check').closest('[hidden]'),
          card: document.getElementById('surface-card')?.hidden === false,
          state: document.getElementById('surface-state')?.innerText ?? '',
          summary: document.getElementById('sum-surface')?.innerText ?? '',
          limits: (document.getElementById('mission-block')?.innerText ?? '').includes('Thin wires'),
        }))()`);
        await shot("15-above-obstacles.png");
        await js("document.getElementById('btn-save').click(); true");
        await wait(700);
        result.aboveReview = (await js<string>("document.getElementById('save-review')?.innerText ?? ''")).slice(0, 1200);
        result.aboveReviewButtons = await js<string[]>("[...document.querySelectorAll('#save-review .review-buttons button')].map(b => b.textContent)");
        await shot("16-above-obstacles-review.png");
        await js("[...document.querySelectorAll('#save-review button')].find(b => /from the ground instead/.test(b.textContent))?.click(); true");
        await wait(700);
        result.aboveBackToGround = await js<string>("document.getElementById('sel-height-from')?.value ?? ''");
        await js("document.getElementById('review-back')?.click(); true");
        await wait(300);
      } catch (e) {
        errors.push(`above-obstacles smoke: ${(e as Error).message}`);
      }
      // leave an empty plan behind, so the next local run doesn't open at this made-up spot
      await js("document.getElementById('btn-new').click(); true");
      await wait(300);
      await js("document.getElementById('mode-blank')?.click(); true");
    } catch (e) {
      errors.push(`test pattern smoke: ${(e as Error).message}`);
    }
    blockTerrain = false;
    if (result.testWaypoints !== 5) errors.push(`the test pattern made ${String(result.testWaypoints)} spots (expected 5)`);
    if (typeof result.testBoundaryMaxM !== "number" || Math.abs(result.testBoundaryMaxM - 12.19) > 0.06) errors.push(`test pattern boundary max ${String(result.testBoundaryMaxM)} m (expected about 12.19)`);
    if (result.reviewShown !== true) errors.push("the save review didn't open");
    if (result.reviewBlocked !== true) errors.push("the save review wasn't blocked with terrain follow on and no ground heights");
    if (!(result.reviewButtonsAfterLaunch as string[] | undefined)?.some((b) => /^Save/.test(b))) errors.push("after 'relative to launch' the save review offered no Save");
    {
      const ao = result.aboveObstacles as { fieldsShown?: number; cameraButton?: boolean; card?: boolean; summary?: string; limits?: boolean } | undefined;
      const lb = result.lidarBridge as { items?: unknown[]; error?: string } | string | undefined;
      if (typeof lb !== "object" || !lb || !Array.isArray(lb.items) || !/smoke test/.test(String(lb.error))) errors.push(`lidar bridge answered ${JSON.stringify(lb)}`);
      if (!ao || !ao.fieldsShown || !ao.cameraButton || !ao.card || !/^Obstacle heights/.test(ao.summary ?? "") || !ao.limits) errors.push(`above-obstacles controls missing: ${JSON.stringify(ao)}`);
      if (!/obstacle heights aren't complete/.test(String(result.aboveReview))) errors.push("the save review wasn't blocked above obstacles with no lidar");
      if ((result.aboveReviewButtons as string[] | undefined)?.some((b) => /^Save/.test(b))) errors.push("the save review offered Save above obstacles with no lidar");
      if (result.aboveBackToGround !== "ground") errors.push(`'measure from the ground instead' left the mode at ${String(result.aboveBackToGround)}`);
    }
    // FAA obstacles around Georgetown CA, through the Windows side. Offline is fine; it must answer cleanly.
    const t0 = Date.now();
    const faa = await js<{ count: number; ageDays: number | null; error?: string; note?: string; sample?: unknown; threw?: string }>(`(async () => {
      if (!window.planner?.faaObstacles) return { count: -1, ageDays: null, threw: "bridge missing" };
      const timeout = new Promise((r) => setTimeout(() => r({ obstacles: [], ageDays: null, error: "smoke: no answer in 120 s" }), 120000));
      try {
        const r = await Promise.race([window.planner.faaObstacles({ west: -120.88, south: 38.88, east: -120.80, north: 38.94 }), timeout]);
        return { count: r.obstacles.length, ageDays: r.ageDays, error: r.error, note: r.note, sample: r.obstacles.slice(0, 2) };
      } catch (e) { return { count: -1, ageDays: null, threw: String(e) }; }
    })()`);
    result.faaObstacles = { ...faa, ms: Date.now() - t0 };
    if (faa.threw) errors.push(`faaObstacles threw: ${faa.threw}`);
    else if (typeof faa.error !== "undefined" && typeof faa.error !== "string") errors.push("faaObstacles error isn't text");
    const bad = await js<{ count: number; error?: string }>("window.planner.faaObstacles({ west: -125, south: 30, east: -110, north: 45 }).then(r => ({ count: r.obstacles.length, error: r.error }))");
    result.faaTooBig = bad;
    // OpenStreetMap obstacles for the same area, through the Windows side (count only; errors recorded, never fatal).
    result.osmObstacles = await js<unknown>("window.planner.osmObstacles({ west: -120.88, south: 38.88, east: -120.80, north: 38.94 }).then(r => ({ server: r.server, error: r.error, elements: r.json && Array.isArray(r.json.elements) ? r.json.elements.length : null }))");
    if (bad.count !== 0 || !bad.error) errors.push("faaObstacles accepted an area over 2 degrees");
    // Update check, through the Windows side, against the real GitHub releases. Offline is fine; it must answer
    // cleanly, and when it reaches GitHub it must find a planner release with its installer and checksum.
    const upd = await js<{ current?: string; newest?: string | null; available?: boolean; error?: string; notes?: number; threw?: string }>(`(async () => {
      try {
        const u = window.__plannerUpdater;
        if (!u) return { threw: "updater missing" };
        const r = await Promise.race([u.check(), new Promise((res) => setTimeout(() => res({ current: "?", newest: null, available: false, error: "smoke: no answer in 60 s" }), 60000))]);
        const label = document.getElementById("version");
        return { current: r.current, newest: r.newest ? r.newest.version : null, available: r.available, error: r.error, notes: r.newest ? r.newest.notes.length : 0, label: label ? label.textContent : null };
      } catch (e) { return { threw: String(e) }; }
    })()`);
    result.updateCheck = upd;
    if (upd.threw) errors.push(`update check threw: ${upd.threw}`);
    else if (!upd.error && !upd.newest) errors.push("the update check reached GitHub but found no planner release with an installer and checksum");
    else if (upd.current !== app.getVersion()) errors.push(`update check reported version ${String(upd.current)}`);
    else if (upd.available && !isNewerThanCurrent(String(upd.newest), app.getVersion())) errors.push(`the update check offered ${String(upd.newest)} to ${app.getVersion()}`);
    // Send to phone through the Windows side: share made-up bytes, fetch them back, check the SHA-256, stop.
    try {
      const bytes = new TextEncoder().encode(JSON.stringify({ smoke: "send to phone", at: Date.now() }));
      const sent = await js<{ urls: string[]; sha256: string; size: number; expiresAt: number; error?: string }>(`window.planner.sendToPhone("Smoke test (send)", new Uint8Array([${Array.from(bytes).join(",")}]))`);
      const bridge: Record<string, unknown> = { urls: sent.urls, error: sent.error, shaMatchesBytes: sent.sha256 === sha256(bytes), size: sent.size, minutes: Math.round((sent.expiresAt - Date.now()) / 60000) };
      if (sent.urls.length) {
        const url = sent.urls[0];
        bridge.urlShape = /^http:\/\/(10|172|192)\.[0-9.]+:[0-9]+\/m\/[0-9a-f]{32}\/Smoke-test-send\.dsmission#v=1&sha256=[0-9a-f]{64}&size=[0-9]+$/.test(url);
        bridge.fetch = await fetchTransfer(url);
        const other = url.replace(/\/m\/[0-9a-f]{32}\//, `/m/${"0".repeat(32)}/`);
        bridge.wrongToken = (await fetchTransfer(other)).status;
        await js("window.planner.stopSending()");
        bridge.afterStop = await fetchTransfer(url);
      }
      result.sendBridge = bridge;
    } catch (e) {
      errors.push(`send to phone (bridge) threw: ${(e as Error).message}`);
    }
    // In the pack 07 header the updater lives in File › Check for updates… (opens the window) and an Update badge next to undo/redo
    // that shows only when a newer planner is out.
    result.updateHeader = await js<{ item: boolean; badgeShown: boolean; opened: boolean }>(`(() => {
      document.getElementById("btn-file").click();
      const item = document.getElementById("btn-updates");
      const badge = document.getElementById("update-badge");
      return { item: !!item && item.offsetParent !== null, badgeShown: !!badge && !badge.hidden, opened: false };
    })()`);
    await new Promise((r) => setTimeout(r, 300));
    await shot("29-file-menu-updates.png");
    const viaMenu = await js<boolean>(`(async () => {
      document.getElementById("btn-updates").click();
      await new Promise((r) => setTimeout(r, 300));
      const d = document.getElementById("updater-dialog");
      const open = !!d && d.open;
      d?.close();
      return open;
    })()`);
    (result.updateHeader as { opened: boolean }).opened = viaMenu;
    if (!(result.updateHeader as { item: boolean }).item) errors.push("File › Check for updates… isn't in the File menu");
    if (!viaMenu) errors.push("File › Check for updates… didn't open the update window");
    if ((result.updateHeader as { badgeShown: boolean }).badgeShown !== !!upd.available) errors.push("the header update badge doesn't match the update check");
    // The update window as it looks when a newer version is out (made-up release, shown only; nothing downloads).
    result.updaterDialog = await js<unknown>(`(() => {
      const u = window.__plannerUpdater;
      u.last = { current: "0.3.0", available: true, newest: { version: "0.3.9", tag: "planner-v0.3.9", notes: "Updates built in\\n\\n- Example notes for the smoke check.", publishedAt: "2026-12-26T00:00:00Z", installerName: "x.exe", installerUrl: "", installerBytes: 110000000, sumsUrl: "", pageUrl: "" } };
      u.showAvailable();
      const b = document.getElementById("update-badge"); // shown here only for the picture
      if (b) { b.hidden = false; document.getElementById("update-badge-text").textContent = "Update"; }
      const d = document.getElementById("updater-dialog");
      return { open: !!d && d.open, action: document.getElementById("updater-action")?.textContent, notes: document.getElementById("updater-notes")?.textContent };
    })()`);
    await new Promise((r) => setTimeout(r, 500));
    await shot("30-updater.png");
    await js<unknown>(`(() => { document.getElementById("updater-dialog")?.close(); const b = document.getElementById("update-badge"); if (b) b.hidden = true; window.__plannerUpdater.last = null; return true; })()`);
    if (!(result.updaterDialog as { open?: boolean })?.open) errors.push("the update window didn't open");
    // Models (Woodlands phase 1): open File › Models…, start a project, take in three generated photos (one a duplicate),
    // then check for a processor (none runs on CI, so the plain "no processor found" state must show).
    {
      const photoDir = path.join(outDir, "models-photos");
      await fs.mkdir(photoDir, { recursive: true });
      const a = smokePhoto(0, 38.9071), b = smokePhoto(3, 38.9073);
      await fs.writeFile(path.join(photoDir, "SMOKE_000.JPG"), a);
      await fs.writeFile(path.join(photoDir, "SMOKE_001.JPG"), b);
      await fs.writeFile(path.join(photoDir, "SMOKE_002.JPG"), a);
      const until = async (code: string, ms = 15000) => { for (let t = 0; t < ms; t += 250) { if (await js<boolean>(code)) return true; await wait(250); } return false; };
      result.modelsMenu = await js<boolean>("!!document.getElementById('btn-models')");
      await js("document.getElementById('btn-models').click(), true");
      result.modelsOpen = await until("!!document.getElementById('models-dialog')?.open && !!document.getElementById('models-new')");
      await js("document.getElementById('models-new').click(), true");
      await until("!!document.getElementById('models-add-photos')");
      await js("document.getElementById('models-add-photos').click(), true");
      const rowsOk = await until("document.querySelectorAll('#models-photo-table tbody tr').length === 3");
      result.modelsPhotos = await js<unknown>(`(() => ({ rows: document.querySelectorAll('#models-photo-table tbody tr').length, summary: document.getElementById('models-photo-summary')?.innerText ?? '', positions: !!document.getElementById('models-positions'), sharpness: [...document.querySelectorAll('#models-photo-table tbody tr')].map(r => r.children[6]?.textContent) }))()`);
      await shot("40-models-photos.png");
      if (rowsOk) {
        await js("document.querySelector('.models-step[data-step=build]').click(), true");
        await until("!!document.getElementById('models-proc-check')");
        await js("document.getElementById('models-proc-check').click(), true");
        await until("!!document.getElementById('models-no-processor') || !!document.getElementById('models-proc-found')", 30000);
        result.modelsBuild = await js<unknown>(`(() => ({ none: !!document.getElementById('models-no-processor'), found: !!document.getElementById('models-proc-found'), text: (document.getElementById('models-build')?.innerText ?? '').slice(0, 500), start: document.getElementById('models-start')?.disabled }))()`);
        await shot("41-models-build.png");
        // Model quality: put a finished build with OpenDroneMap's report in the project, reopen it, and read the verdict.
        const projDir = path.join(outDir, "models-project");
        await fs.mkdir(path.join(projDir, "results", "rev-1", "odm_report"), { recursive: true });
        await fs.writeFile(path.join(projDir, "results", "rev-1", "odm_report", "stats.json"), JSON.stringify({
          processing_statistics: { area: 41250.7 },
          reconstruction_statistics: { components: 1, has_gps: true, has_gcp: false, initial_shots_count: 142, reconstructed_shots_count: 141, average_track_length: 4.14, reprojection_error_pixels: 0.87 },
          gps_errors: { average_error: 2.31 }, gcp_errors: {}, "3d_errors": { ce90: 0.034, le90: 0.071 },
          odm_processing_statistics: { total_time_human: "40m 12s", average_gsd: 1.84 },
        }));
        const pj = JSON.parse(await fs.readFile(path.join(projDir, "project.json"), "utf8"));
        pj.revisions = [{ n: 1, createdAt: new Date().toISOString(), uuid: "smoke-quality", files: ["odm_report/stats.json", "odm_georeferencing/odm_georeferenced_model.laz"], pointCloud: "odm_georeferencing/odm_georeferenced_model.laz", points: 1000 }];
        pj.active = 1;
        // the close-up route's model: a flat-roofed building, 12 by 8 m and 9 m tall, on open ground near Georgetown
        const pts: Array<{ x: number; y: number; z: number; r: number; g: number; b: number }> = [], add = (x: number, y: number, z: number, c: number) => pts.push({ x: 687000 + x, y: 4308000 + y, z: 800 + z, r: c, g: c, b: c });
        for (let x = -50; x <= 50; x += 1) for (let y = -50; y <= 50; y += 1) add(x, y, 0, 90);
        for (let x = -6; x <= 6; x += 0.25) { for (let y = -4; y <= 4; y += 0.25) add(x, y, 9, 220); for (let z = 0; z <= 9; z += 0.25) { add(x, -4, z, 160); add(x, 4, z, 160); } }
        pj.revisions[0].pointCloud = "building.las";
        await fs.writeFile(path.join(projDir, "results", "rev-1", "building.las"), buildLas(pts, { epsg: 32610 }));
        await fs.writeFile(path.join(projDir, "project.json"), JSON.stringify(pj));
        // Models has no way back to its start screen, so a reload gives a fresh one with Open project.
        await js("document.getElementById('models-dialog')?.close(), true");
        win.webContents.reload();
        await until("!!document.getElementById('btn-models')", 30000);
        await wait(1000);
        await js("document.getElementById('btn-models').click(), true");
        await until("!!document.getElementById('models-open')");
        await js("document.getElementById('models-open').click(), true");
        await until("!!document.querySelector('.models-step[data-step=build]')");
        await js("document.querySelector('.models-step[data-step=build]').click(), true");
        await until("!!document.querySelector('#models-quality-1 .models-quality-head')");
        result.modelsQuality = await js<string>("document.getElementById('models-quality-1')?.innerText ?? ''");
        await js("document.getElementById('models-quality-1')?.scrollIntoView(), true");
        await shot("42-models-quality.png");
        await js("document.querySelector('.models-step[data-step=view]').click(), true");
        await until("!!document.getElementById('models-open-active')");
        await js("document.getElementById('models-open-active').click(), true");
        await until("!!document.getElementById('models-closeup-make')");
        // the outline, as Measure › Area leaves it; level ground, so the check doesn't need the internet
        await js(`(() => { const m = window.__plannerModels, o = m.cloud.origin; window.__alerts = []; window.alert = (t) => { window.__alerts.push(t); };
          m.host.groundFor = async () => () => 800;
          m.measure = { tool: "area", done: true, pts: [[-9, -7], [9, -7], [9, 7], [-9, 7]].map(([x, y]) => ({ x: 687000 + x - o[0], y: 4308000 + y - o[1], z: 800 - o[2] })) }; m.render(); return true; })()`);
        await wait(600);
        await js("document.getElementById('models-closeup').scrollIntoView({ block: 'center' }), true");
        await shot("45-closeup-panel.png");
        await js("document.getElementById('models-closeup-make').click(), true");
        await until("(window.__alerts ?? []).length > 0", 30000);
        await wait(1500);
        result.closeup = await js<unknown>("({ alerts: window.__alerts, open: document.getElementById('models-dialog').open })");
        await shot("46-closeup-route.png");
      }
      // Photo hints: the two photos through a stand-in model, one hint ticked, the report saved, the marks on the map.
      await fs.mkdir(path.join(outDir, "photo-hints"), { recursive: true });
      await fs.writeFile(path.join(outDir, "photo-hints", `${MODEL.sha256.slice(0, 16)}.onnx`), standInModel());
      await js("document.getElementById('models-dialog')?.close(), true");
      win.webContents.reload();
      await until("!!document.getElementById('btn-models')", 30000);
      await wait(1000);
      await js("window.alert = (t) => { window.__alerts = [...(window.__alerts ?? []), t]; }, document.getElementById('btn-models').click(), true");
      await until("!!document.getElementById('models-hints')");
      await js("document.getElementById('models-hints').click(), true");
      await until("!!document.getElementById('hints-pick')");
      await js("document.getElementById('hints-pick').click(), true");
      await until("document.querySelectorAll('.hint-box').length === 3", 60000);
      await js("document.querySelector('.hint-card input')?.click(), true");
      await shot("43-photo-hints.png");
      await js("document.getElementById('hints-save')?.click(), true");
      await until("(window.__alerts ?? []).length > 0");
      result.photoHints = await js<unknown>("(() => ({ text: (document.getElementById('models-hints')?.innerText ?? '').slice(0, 900), boxes: document.querySelectorAll('.hint-box').length, alerts: window.__alerts ?? [] }))()");
      await js("document.getElementById('hints-map')?.click(), true");
      await wait(1500);
      result.photoHintsTags = await js<number>("[...document.querySelectorAll('.part-tag')].filter((e) => /^P\\d rust\\?$/.test(e.textContent)).length");
      await shot("44-photo-hints-map.png");
      result.photoHintsReport = await fs.readFile(path.join(outDir, "models-project", "Photo hints.html"), "utf8").then((t) => ({ items: t.split('class="item"').length - 1, rust: /Possible rust, confidence 70%/.test(t), findings: /not findings/.test(t) }), (e) => String(e));
      result.modelsProjectFile = await fs.stat(path.join(outDir, "models-project", "project.json")).then(() => true, () => false);
      await js("document.getElementById('models-dialog')?.close(), true");
    }
    // Flight studio side panel, both tabs, top and bottom. Pictures only (printed in the CI log), so nothing here fails the
    // run; every step gives up after 30 s, since a busy software-GL renderer can leave a call unanswered.
    const within = <T>(p: Promise<T>, what: string) =>
      Promise.race([p, new Promise<never>((_, no) => setTimeout(() => no(new Error(`timed out: ${what}`)), 30_000))]);
    try {
      // A common laptop screen from here on (Vermin, Jan 1: no scrolling to see a single module). The side panel shows
      // pages, not a scroll bar (sidePages.ts): per tab, its page count and the sections split across a page edge
      // (recorded and pictured). A pane that scrolls again fails the run.
      win.setContentSize(1366, 768);
      await wait(800);
      const sideFit = `(async () => { const out = {};
        for (const t of ['tab-mission', 'tab-shape', 'tab-checks']) {
          document.getElementById(t)?.click(); await new Promise((r) => setTimeout(r, 200));
          const p = document.querySelector('#side-scroll > .pane:not([hidden])');
          const name = (el) => el.id || (el.querySelector('h2,h3,summary')?.textContent ?? el.className).trim().slice(0, 40);
          const split = [...p.querySelectorAll('.block, .card')].filter((el) => el.getClientRects().length > 1 && !el.parentElement.closest('.block, .card')).map(name);
          out[t] = { pages: Math.round(p.scrollWidth / p.clientWidth), scrolls: p.scrollHeight - p.clientHeight > 1, split };
        }
        document.getElementById('tab-mission')?.click(); return out; })()`;
      result.sideFit1366 = await within(js<Record<string, { pages: number; scrolls: boolean; split: string[] }>>(sideFit), "side fit");
      console.log("side panel pages at 1366x768", JSON.stringify(result.sideFit1366));
      for (const [t, f] of Object.entries(result.sideFit1366 as Record<string, { scrolls: boolean }>)) if (f.scrolls) errors.push(`side panel ${t} scrolls at 1366x768 (it should turn pages)`);
      await wait(400);
      await shot("02f-side-1366x768.png");
      await within(js("document.querySelector('#side-pages .sp-next')?.click(); true"), "side page 2");
      await wait(300);
      await shot("02g-side-mission-page2.png");
      await within(js("document.getElementById('tab-shape')?.click(); true"), "side shape");
      await wait(300);
      await shot("02h-side-shape.png");
      await within(js("document.getElementById('tab-checks')?.click(); true"), "side checks");
      await wait(300);
      await shot("02i-side-checks.png");
      await within(js("document.getElementById('tab-mission')?.click(); true"), "side mission");
      // a native confirm (no takeoff yet: "Use map centre … as takeoff?") would block the page, so answer it here
      await within(js("window.confirm = () => true; window.alert = (m) => console.log('alert: ' + m); document.getElementById('btn-flight3d')?.click(); true"), "studio open click");
      // How long the ground, its aerial picture, trees and buildings take to show from opening (the view's own marks).
      const opened = Date.now();
      for (let i = 0; i < 120; i++) {
        await wait(500);
        const t = await js<Record<string, number> | null>("window.studioLoadTimes ?? null").catch(() => null);
        if ((t?.sharp !== undefined && t?.trees !== undefined && t?.buildings !== undefined) || Date.now() - opened > 60_000) break;
      }
      result.studioLoad = await js("window.studioLoadTimes ?? null").catch(() => null);
      result.studioOpen = await within(js<boolean>("!!document.querySelector('#flight3d aside')"), "studio open check");
      if (result.studioOpen) {
        await within(shot("50-studio-flight-top.png"), "50-studio-flight-top.png");
        // each Flight tab section open on its own (they fold each other), and how far it runs past the panel
        result.studioFit1366 = await within(js<Record<string, number>>(`(async () => { const out = {}; const a = document.querySelector('#flight3d aside');
          for (const d of document.querySelectorAll('#flight3d details[name="fsec3"]')) { d.open = true; await new Promise((r) => setTimeout(r, 150)); out[d.dataset.sec] = Math.max(0, a.scrollHeight - a.clientHeight); }
          document.querySelector('#flight3d details[data-sec="flight"]').open = true; return out; })()`), "studio fit");
        console.log("studio section overflow at 1366x768", JSON.stringify(result.studioFit1366));
        await within(js("(() => { const a = document.querySelector('#flight3d aside'); a.scrollTop = a.scrollHeight; return true; })()"), "studio");
        await wait(400);
        await within(shot("51-studio-flight-bottom.png"), "51-studio-flight-bottom.png");
        result.studioPanelHeight = await within(js<number>("document.querySelector('#flight3d aside').scrollHeight"), "studio");
        await within(js("document.getElementById('tabsignal3')?.click(); document.querySelector('#flight3d aside').scrollTop = 0; true"), "studio");
        await wait(800);
        await within(shot("52-studio-signal.png"), "52-studio-signal.png");
        result.studioSignalHeight = await within(js<number>("document.querySelector('#flight3d aside').scrollHeight"), "studio");
        // Houses with their roof shapes (core/roofs.ts), close up, with the aerial photo on the roofs.
        await within(js("document.getElementById('tabflight3')?.click(); true"), "studio");
        result.studioHouses = await within(js("window.studioLookAtHouses?.() ?? null"), "studio houses");
        console.log("studio houses", JSON.stringify(result.studioHouses));
        await wait(2500);
        await within(shot("53-studio-houses.png"), "53-studio-houses.png");
        await within(js("document.getElementById('close3')?.click(); true"), "studio");
        await wait(500);
      }
    } catch (e) {
      result.studioError = String(e);
    }
  } catch (e) {
    errors.push(`smoke error: ${(e as Error).stack ?? e}`);
  }
  // Send to phone: the review, then the mission as codes (no network needed, so checked on every runner).
  const sr = result.sendReview as { shown?: boolean; title?: string; buttons?: string[] } | undefined;
  if (!sr?.shown || !/sending/.test(sr.title ?? "") || !sr.buttons?.some((b) => /^Send to phone/.test(b))) errors.push(`File › Send to phone didn't open the review with a Send button: ${JSON.stringify(sr)}`);
  const sc = result.sendCodes as { open?: boolean; method?: string; code?: string; qrPx?: number; reason?: string; facts?: string; part?: string; partLater?: string } | undefined;
  if (!sc?.open || !(sc.method === "single" || sc.method === "series") || !/^DSQ2[0-9A-Z $%*+\-./:]+\.$/.test(sc.code ?? "")
    || !(Number(sc.qrPx) > 100) || !/code/.test(sc.reason ?? "") || !/\d+ spots?/.test(sc.facts ?? "")) errors.push(`the Send to phone window didn't show the mission as codes: ${JSON.stringify(sc)}`);
  else if (sc.method === "series" && (!/^Part \d+ of \d+$/.test(sc.part ?? "") || sc.part === sc.partLater)) errors.push(`the code series didn't move on: ${JSON.stringify(sc)}`);
  // Send to phone. A runner without a private IPv4 address can't share; that's recorded, not a failure.
  const sb = result.sendBridge as { urls?: string[]; error?: string; shaMatchesBytes?: boolean; minutes?: number; urlShape?: boolean; fetch?: { status: number; shaOk: boolean; sizeOk: boolean }; wrongToken?: number; afterStop?: { status: number } } | undefined;
  if (sb?.urls?.length) {
    if (!sb.shaMatchesBytes) errors.push("send to phone: the SHA-256 from the Windows side doesn't match the bytes sent");
    if (sb.minutes !== 10) errors.push(`send to phone: sharing lasts ${String(sb.minutes)} minutes (expected 10)`);
    if (!sb.urlShape) errors.push(`send to phone: URL doesn't have the contract's shape: ${sb.urls[0]}`);
    if (sb.fetch?.status !== 200 || !sb.fetch.shaOk || !sb.fetch.sizeOk) errors.push(`send to phone: fetching the mission back failed: ${JSON.stringify(sb.fetch)}`);
    if (sb.wrongToken !== 404) errors.push(`send to phone: a wrong token got ${String(sb.wrongToken)} (expected 404)`);
    if (sb.afterStop?.status !== 0) errors.push(`send to phone: still served after Stop: ${JSON.stringify(sb.afterStop)}`);
    const sd = result.sendDialog as { open?: boolean; url?: string; qrPx?: number; countdown?: string } | undefined;
    if (!sd?.open || !sd.url || !(Number(sd.qrPx) > 100) || !/^(10:00|9:5\d)$/.test(sd.countdown ?? "")) errors.push(`the Send to phone window: ${JSON.stringify(sd)}`);
    const sf = result.sendFetch as { status?: number; shaOk?: boolean; sizeOk?: boolean } | undefined;
    if (sf?.status !== 200 || !sf.shaOk || !sf.sizeOk) errors.push(`send to phone: the mission from the window's code didn't download intact: ${JSON.stringify(sf)}`);
    if (result.sendClosed !== true || (result.sendAfterStop as { status?: number } | undefined)?.status !== 0) errors.push("Stop sharing didn't close the window and stop the server");
  } else if (sb && !sb.error) {
    errors.push("send to phone: no URLs and no reason");
  }
  const ph = result.photoHints as { boxes?: number } | undefined, pr = result.photoHintsReport as { items?: number; rust?: boolean; findings?: boolean } | undefined;
  if (ph?.boxes !== 3 || result.photoHintsTags !== 3 || pr?.items !== 1 || !pr.rust || !pr.findings) errors.push(`photo hints: ${JSON.stringify({ ph, tags: result.photoHintsTags, pr })}`);
  if (!/Close-up route added[^]*photos in \d rings/.test(String((result.closeup as { alerts?: string[] } | undefined)?.alerts?.[0]))) errors.push(`close-up route: ${JSON.stringify(result.closeup)}`);
  const mp = result.modelsPhotos as { rows?: number; summary?: string; positions?: boolean } | undefined;
  if (!result.modelsMenu || !result.modelsOpen) errors.push(`File › Models… didn't open the Models window: ${JSON.stringify({ menu: result.modelsMenu, open: result.modelsOpen })}`);
  else if (mp?.rows !== 3 || !/3 picked · 2 included · 1 duplicate/.test(mp.summary ?? "") || !mp.positions) errors.push(`Models photo intake: ${JSON.stringify(mp)}`);
  else {
    const mb = result.modelsBuild as { none?: boolean; found?: boolean; start?: boolean } | undefined;
    if (!mb || !(mb.none || mb.found) || (mb.none && mb.start !== true)) errors.push(`Models processor check: ${JSON.stringify(mb)}`);
    if (!result.modelsProjectFile) errors.push("Models didn't write project.json");
    if (!/Good\. Good enough for counting things/.test(String(result.modelsQuality ?? ""))) errors.push(`Models quality check: ${JSON.stringify(result.modelsQuality)}`);
  }
  if (!(Number(result.photosOpen) > 0)) errors.push("no photos after drawing an area");
  if (result.zoneRows !== 1 || result.zoneTags !== 1) errors.push(`drawing a no-fly circle made ${String(result.zoneRows)} zone rows and ${String(result.zoneTags)} labels (expected 1 each)`);
  if (!(Array.isArray(result.zoneWarning) && result.zoneWarning.length > 0)) errors.push("a no-fly circle over the area didn't show a no-fly zone warning");
  if (!(Number(result.splitParts) > 1) || Number(result.partTags) !== Number(result.splitParts) - 1) errors.push(`split by battery at 2 min gave ${String(result.splitParts)} parts and ${String(result.partTags)} part labels`);
  else if (!/^Start at spot \d+ \/ Part 2/.test(String(result.startChip ?? "")) || !/^Spot \d+ \/ Part 2$/.test(String(result.startSummary ?? ""))) errors.push(`Start from spot (Part 2): chip ${JSON.stringify(result.startChip)}, summary ${JSON.stringify(result.startSummary)}`);
  if (!(Number(result.photosDense) > Number(result.photosOpen))) errors.push("tree density didn't raise the photo count");
  if (!(Number(result.orbitWaypoints) > 0)) errors.push("no waypoints after starting an orbit from the mission chooser");
  if (!(Number(result.patrolWaypoints) > 0)) errors.push("no waypoints after drawing a patrol loop from the mission chooser");
  if (!(Number(result.panoSpots) >= 25) || !/Photos\s*25/.test(String(result.panoPanel ?? ""))) errors.push(`panorama: ${String(result.panoSpots)} spots, panel ${JSON.stringify(result.panoPanel)}`);
  if (result.poiPins !== 1) errors.push(`point of interest tool made ${String(result.poiPins)} pins`);
  if (!/Corridor/.test(String(result.corridorPanel ?? "")) || !(Number(result.moreShapesSpots) > Number(result.panoSpots))) errors.push(`corridor: panel ${JSON.stringify(result.corridorPanel)}, spots ${String(result.moreShapesSpots)}`);
  result.tileHosts = hosts;
  const naip = hosts.naip ?? { ok: 0, failed: 0, proxy: 0, why: {} };
  const naipProxyBlocked = naip.failed > 0 && naip.proxy === naip.failed;
  result.naipProxyBlocked = naipProxyBlocked;
  // The default aerial map (USGS quick imagery below zoom 15, NAIP from 15, since 0.11.17) must load some pictures when the
  // network works; single slow NAIP tiles are fine.
  const quick = hosts["basemap.nationalmap.gov"] ?? { ok: 0, failed: 0, proxy: 0, why: {} };
  const aerialKeys = ["naip", "basemap.nationalmap.gov"];
  const othersOk = Object.entries(hosts).some(([k, c]) => !aerialKeys.includes(k) && c.ok > 0);
  if (naip.ok + quick.ok === 0 && othersOk && !naipProxyBlocked) {
    errors.push(`The default aerial map never loaded (NAIP ${naip.failed} failed: ${JSON.stringify(naip.why)}; USGS quick ${quick.failed} failed) while other hosts did`);
  }
  if (result.wpSelectedMarkers !== 2) errors.push(`Ctrl+click on two path markers selected ${String(result.wpSelectedMarkers)} points`);
  if (result.wpBatchOk !== true) errors.push(`batch raise +10 m changed rows ${JSON.stringify(result.wpChangedRows)} (expected only 2nd and 3rd)`);
  if (result.playbackMoved !== true) errors.push("the playback marker didn't move after pressing Play");
  const mt = result.missionTab as { visible?: boolean; safeStart?: boolean; text?: string; climbTag?: string } | undefined;
  if (!mt?.visible || !mt.safeStart || !/First climb/.test(mt.text ?? "") || !/Height reference/.test(mt.text ?? "")) errors.push(`Mission tab: ${JSON.stringify(mt)}`);
  if (!/^Climb to \d+ ft$/.test(mt?.climbTag ?? "")) errors.push(`no "Climb to … ft" tag over the takeoff: ${JSON.stringify(mt?.climbTag)}`);
  const bc = result.wpBatchCard as { count?: string; rows?: number; proposal?: boolean; chip?: string } | undefined;
  if (bc?.count !== "2 of 2" || bc.rows !== 2 || !bc.proposal || !/2 spots selected · Preview/.test(bc.chip ?? "")) errors.push(`batch change preview: ${JSON.stringify(bc)}`);
  const esc = result.escCleared as { field?: string; proposal?: boolean; heights?: string[] } | undefined;
  if (result.escPreviewBefore !== true || esc?.field !== "" || esc.proposal || JSON.stringify(esc.heights) !== JSON.stringify(result.wpHeightsAfter)) errors.push(`Esc didn't drop the batch preview cleanly: ${JSON.stringify(esc)}`);
  if (!(result.checksRows as string[] | undefined)?.length) errors.push("the Checks tab listed no height checks with ground heights refused");
  const cl = result.checksLocate as { chip?: string; sel?: number } | undefined;
  if (!cl?.chip || cl.sel !== 1) errors.push(`clicking a height check didn't mark it on the map: ${JSON.stringify(cl)}`);
  const rl = result.reviewLocate as { closed?: boolean; chip?: string } | undefined;
  if (!(Number(result.reviewRows) > 0) || !rl?.closed || !rl.chip) errors.push(`save review rows: ${String(result.reviewRows)}, locate ${JSON.stringify(rl)}`);
  if (result.sunTheme !== "sun") errors.push("the bright sun toggle didn't switch the theme");
  if (result.boxSelected !== result.wpPoints) errors.push(`Shift+drag box selected ${String(result.boxSelected)} of ${String(result.wpPoints)} path points`);
  result.errors = errors;
  result.logs = logs.slice(-80);
  await fs.writeFile(path.join(outDir, "smoke.json"), JSON.stringify(result, null, 2));
  app.exit(errors.length ? 1 : 0);
}
