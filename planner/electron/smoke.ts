// Smoke test of the built app, run only when PLANNER_SMOKE is set (CI and local checks). It drives the real window:
// draws an area with real mouse clicks, moves the tree density slider, and writes screenshots plus a JSON result.
import { app, BrowserWindow } from "electron";
import { promises as fs } from "node:fs";
import path from "node:path";

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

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
    await js("window.confirm = (m) => { console.log('confirm: ' + m); return true; }; window.alert = (m) => console.log('alert: ' + m); localStorage.clear(); document.getElementById('btn-new')?.click(); true");
    await wait(500);
    const r = await js<{ x: number; y: number; w: number; h: number }>(
      "(() => { const b = document.getElementById('map').getBoundingClientRect(); return { x: b.x, y: b.y, w: b.width, h: b.height }; })()");
    const cx = Math.round(r.x + r.w / 2), cy = Math.round(r.y + r.h / 2);
    // zoom in two steps so the area is a realistic few hundred metres across
    for (let i = 0; i < 2; i++) { await js("document.querySelector('.maplibregl-ctrl-zoom-in')?.click(); true"); await wait(700); }
    // takeoff, then a 4-corner area
    await js("document.getElementById('tool-takeoff').click(); true");
    await click(cx - 150, cy + 150);
    await js("document.getElementById('tool-area').click(); true");
    for (const [dx, dy] of [[-120, -100], [120, -100], [120, 100], [-120, 100]]) await click(cx + dx, cy + dy);
    await js("[...document.querySelectorAll('#hint button')].find(b => b.textContent === 'Finish')?.click(); true");
    await wait(1500);
    const photos = () => js<number>("Number((document.querySelectorAll('#summary .summary-grid dd')[1]?.textContent ?? '').replace(/,/g, ''))");
    const summaryText = () => js<string>("document.getElementById('summary').innerText");
    result.summaryBefore = await summaryText();
    await shot("02-area.png");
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
  } catch (e) {
    errors.push(`smoke error: ${(e as Error).stack ?? e}`);
  }
  if (!(Number(result.photosOpen) > 0)) errors.push("no photos after drawing an area");
  if (!(Number(result.photosDense) > Number(result.photosOpen))) errors.push("tree density didn't raise the photo count");
  result.errors = errors;
  result.logs = logs.slice(-80);
  await fs.writeFile(path.join(outDir, "smoke.json"), JSON.stringify(result, null, 2));
  app.exit(errors.length ? 1 : 0);
}
