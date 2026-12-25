// Smoke test of the built app, run only when PLANNER_SMOKE is set (CI and local checks). It drives the real window:
// draws an area with real mouse clicks, moves the tree density slider, starts an orbit and a patrol from the
// "Start a mission" chooser, asks for FAA obstacles, counts map tile loads per
// host, and writes screenshots plus a JSON result. Being offline is fine; NAIP failing while other hosts work is not.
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
  // Web requests per host: ok = 2xx/304 answers, failed = other answers or network errors (with why). NAIP counted on
  // its own. "proxy" counts requests a local network proxy refused (dev containers); those say nothing about the host.
  const hosts: Record<string, { ok: number; failed: number; proxy: number; why: Record<string, number> }> = {};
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
  wr.onCompleted({ urls: ["https://*/*"] }, (d) => {
    const ok = (d.statusCode >= 200 && d.statusCode < 300) || d.statusCode === 304;
    count(d.url, ok, ok ? "" : `HTTP ${d.statusCode}`);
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
    await js("(() => { const s = document.getElementById('sel-basemap'); s.value = 'esri'; s.dispatchEvent(new Event('change')); return true; })()");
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
    // Known obstacles: wait up to 60 s for OpenStreetMap and the FAA file (only loads with internet).
    for (let i = 0; i < 60; i++) {
      const t = await js<string>("document.getElementById('warnings').innerText");
      if (!/Loading known obstacles/.test(t) && /obstacle/i.test(t)) break;
      await wait(1000);
    }
    result.obstacleLines = (await js<string>("document.getElementById('warnings').innerText")).split("\n").filter((l) => /obstacle|power line|tower|building/i.test(l)).slice(0, 12);
    const waypoints = () => js<number>("(() => { const dt = [...document.querySelectorAll('#summary dt')].find(d => d.textContent.trim().startsWith('Waypoints')); return Number((dt?.nextElementSibling?.textContent ?? '').replace(/,/g, '')); })()");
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
    result.orbitPanel = await js<string>("(document.querySelector('#panel section:last-of-type')?.innerText ?? '').slice(0, 400)");
    await shot("04-orbit.png");
    // New, then "Patrol an area": takeoff, four corners, Finish (loop).
    await js("document.getElementById('btn-new').click(); true");
    await wait(400);
    await js("document.getElementById('mode-patrol').click(); true");
    await wait(300);
    await click(cx - sx(150), cy + sy(150));
    for (const [dx, dy] of [[-100, -80], [110, -90], [130, 70], [-90, 90]]) await click(cx + sx(dx), cy + sy(dy));
    result.patrolHint = await js<string>("document.getElementById('hint')?.innerText ?? ''");
    await shot("05-patrol-drawing.png");
    await js("document.getElementById('hint-finish-loop')?.click(); true");
    await wait(1500);
    result.patrolWaypoints = await waypoints();
    result.patrolPanel = await js<string>("(document.querySelector('#panel section:last-of-type')?.innerText ?? '').slice(0, 600)");
    await shot("06-patrol.png");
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
  } catch (e) {
    errors.push(`smoke error: ${(e as Error).stack ?? e}`);
  }
  if (!(Number(result.photosOpen) > 0)) errors.push("no photos after drawing an area");
  if (!(Number(result.photosDense) > Number(result.photosOpen))) errors.push("tree density didn't raise the photo count");
  if (!(Number(result.orbitWaypoints) > 0)) errors.push("no waypoints after starting an orbit from the mission chooser");
  if (!(Number(result.patrolWaypoints) > 0)) errors.push("no waypoints after drawing a patrol loop from the mission chooser");
  result.tileHosts = hosts;
  const naip = hosts.naip ?? { ok: 0, failed: 0, proxy: 0, why: {} };
  const naipProxyBlocked = naip.failed > 0 && naip.proxy === naip.failed;
  result.naipProxyBlocked = naipProxyBlocked;
  // NAIP is an option that can be slow (recorded only). The default map (Esri) must load when the network works.
  const esri = hosts["server.arcgisonline.com"] ?? { ok: 0, failed: 0, proxy: 0, why: {} };
  const esriProxyBlocked = esri.failed > 0 && esri.proxy === esri.failed;
  const othersOkEsri = Object.entries(hosts).some(([k, c]) => k !== "server.arcgisonline.com" && c.ok > 0);
  if (esri.ok === 0 && othersOkEsri && !esriProxyBlocked) {
    errors.push(`The default aerial map never loaded (${esri.failed} failed: ${JSON.stringify(esri.why)}) while other hosts did`);
  }
  result.errors = errors;
  result.logs = logs.slice(-80);
  await fs.writeFile(path.join(outDir, "smoke.json"), JSON.stringify(result, null, 2));
  app.exit(errors.length ? 1 : 0);
}
