// DroneSurvey Planner: boots the screen and wires the parts together.
// The planner only plans. It never connects to a drone.
import "./ui/styles.css";
import type { LatLon, Warning } from "./core/types";
import type { OpenedFile } from "../electron/bridge";
import { defaultPlan } from "./core/missionFile";
import { bearingDeg, destination } from "./core/geo";
import { ELEVATION_SOURCE } from "./core/elevation";
import { Store, type Tool } from "./ui/state";
import { BASEMAPS, GEORGETOWN, MapView } from "./ui/map";
import { Draw, type Preset } from "./ui/draw";
import { ModeChooser, type MissionMode } from "./ui/modes";
import { Panel } from "./ui/panel";
import { Summary } from "./ui/summary";
import { ProfileStrip } from "./ui/profile";
import { Terrain } from "./ui/terrain";
import { Airspace } from "./ui/airspace";
import { Obstacles } from "./ui/obstacles";
import { computeMission, type Computed } from "./ui/compute";
import { appVersion, baseName, missionJson, pickFile, readOpened, saveKml, saveKmz, writeMission } from "./ui/files";
import { interopHeightAdvice, openExportDialog, pickImportFile, readInteropFile } from "./ui/interop";
import { typingInField } from "./ui/dom";
import type { ImportResult } from "./core/kml";
import { Playback } from "./ui/playback";
import { HeightsCard } from "./ui/heightsCard";
import { SaveReview, reviewModel, type OpenedOriginal } from "./ui/saveReview";
import { overrideNote } from "./ui/compute";
import { pickTestPattern } from "./ui/testPatternPick";
import { Updater } from "./ui/updater";

const $ = <T extends HTMLElement>(id: string) => document.getElementById(id) as T;
const BASEMAP_KEY = "dsplanner.basemap";

// ------------------------------------------------------------------ parts

const store = new Store();
const restored = store.restoreAutosave();
store.plan.settings.elevationSource = store.plan.settings.elevationSource || ELEVATION_SOURCE;

const view = new MapView($("map"), GEORGETOWN, 14);
const draw = new Draw(view, store, $("hint"));
const panel = new Panel($("panel"), store);
const summary = new Summary($("summary"), $("warnings"));
const profileEl = $("profile");
const profileStrip = new ProfileStrip(profileEl);
const chooser = new ModeChooser($("map-wrap"));
const playback = new Playback($("playback"), view);

const heightsHost = document.createElement("div");
$("side-scroll").insertBefore(heightsHost, $("warnings"));
const heightsCard = new HeightsCard(heightsHost, store, view);
const saveReview = new SaveReview($("map-wrap"));
/** The .dsmission file as it was opened, to compare with before saving over it (null for a new or imported plan). */
let openedOriginal: OpenedOriginal | null = null;

let computed: Computed = computeMission(store.plan, null, []);

const terrain = new Terrain((loadedNew) => {
  summary.setTerrainStatus(terrain.statusText());
  scheduleCompute(loadedNew ? 0 : 50, false);
});
const airspace = new Airspace(() => {
  view.renderAirspace(airspace.zones);
  summary.setAirspaceStatus(airspace.statusText(), airspace.status === "failed");
  scheduleCompute(0, false);
});

const obstacles = new Obstacles(() => {
  summary.setObstacleStatus(obstacles.statusText(), obstacles.status === "failed" || obstacles.status === "tooBig");
  scheduleCompute(0, false);
});

// ------------------------------------------------------------------ recompute

let computeTimer: number | undefined;
let fetchPending = false;

function scheduleCompute(delay = 150, fetchData = true): void {
  fetchPending ||= fetchData;
  clearTimeout(computeTimer);
  computeTimer = window.setTimeout(runCompute, delay);
}

/** Every point the plan covers, for loading ground heights and airspace. */
function planPoints(): LatLon[] {
  const pts: LatLon[] = [];
  if (store.plan.takeoff) pts.push(store.plan.takeoff);
  for (const w of computed.raw) pts.push(w);
  for (const it of store.plan.items) {
    if (it.type === "grid") pts.push(...it.polygon);
    else if (it.type === "waypoints") pts.push(...it.points);
    else if (it.type === "orbit") pts.push(it.center, ...[0, 90, 180, 270].map((b) => destination(it.center, b, it.radiusM + 20)));
    else if (it.type === "patrol") pts.push(...it.path);
    else {
      // The facade route runs beside the wall, distanceM away on the left (start → end).
      const along = bearingDeg(it.start, it.end), d = it.distanceM + 20;
      pts.push(it.start, it.end, destination(it.start, along - 90, d), destination(it.end, along - 90, d));
    }
  }
  return pts;
}

function runCompute(): void {
  clearTimeout(computeTimer);
  const extra: Warning[] = [];
  if (terrain.status === "tooBig") extra.push({ level: "caution", text: "Area too large for terrain data at once: ground heights aren't loaded, so hills aren't accounted for. Make the area smaller or split it into several missions." });
  const zones = airspace.enabled ? airspace.zones : [];
  if (obstacles.status === "tooBig") extra.push({ level: "caution", text: "Known obstacles (power lines, towers, buildings) aren't checked: the plan covers too much ground to load them at once. Make the mission smaller or split it." });
  if (obstacles.status === "failed") extra.push({ level: "caution", text: "Known obstacles (power lines, towers, buildings) couldn't be loaded, so only the ground is checked. Look over the area yourself." });
  if (obstacles.status === "partial" && obstacles.missing.length) {
    const what = obstacles.missing.includes("OpenStreetMap") ? "OpenStreetMap (power lines, towers and tall buildings)" : "the FAA obstacle file (towers and other tall structures)";
    extra.push({ level: "caution", text: `Only some known obstacles are checked: ${what} couldn't be loaded. The planner tries again a minute after your next change. Look over the area yourself.` });
  }
  computed = computeMission(store.plan, terrain.cache.lookupFn(), zones, extra, obstacles.enabled ? obstacles.obstacles : [],
    { status: terrain.status, isFresh: (pts) => terrain.isFresh(pts) });
  heightsCard.update(computed);
  view.renderObstacles(obstacles.enabled ? obstacles.obstacles : [], computed.conflicts);
  view.renderRoute(computed.route, store.plan.takeoff, store.plan, store.hidden, store.selection.itemId);
  summary.update(computed);
  profileStrip.update(computed.route, store.plan.takeoff, terrain.cache.lookupFn());
  playback.update(computed.route, store.plan.takeoff, store.plan.drone, terrain.cache.lookupFn());
  panel.refreshPreview(); // aim previews use the ground heights that just loaded
  if (fetchPending) {
    fetchPending = false;
    const pts = planPoints();
    terrain.request(pts);
    airspace.request(pts);
    obstacles.request(pts);
  }
}

// ------------------------------------------------------------------ store events

const docTitle = $("doc-title");
const droneSel = $<HTMLSelectElement>("sel-drone");
let autosaveTimer: number | undefined;

function updateTitle(): void {
  const name = store.plan.name || "Untitled";
  docTitle.textContent = `${store.dirty ? "● " : ""}${name}`;
  docTitle.title = store.dirty ? "Unsaved changes (they are also kept automatically until you save)" : store.fileName ? `Saved as ${store.fileName}` : "";
  document.title = `${store.dirty ? "● " : ""}${name} — DroneSurvey Planner`;
}

function autosaveSoon(): void {
  clearTimeout(autosaveTimer);
  autosaveTimer = window.setTimeout(() => store.autosave(), 300);
}

store.on((kind, source) => {
  switch (kind) {
    case "plan":
      if (source === "file") chooser.hide(); // a file was opened or imported over the chooser
      // The review shows the file built from the plan as it was; any change makes it out of date, so close it.
      if (saveReview.visible) { saveReview.close(); toast("The plan changed, so the save review was closed. Save again to review the new version."); }
      view.renderPlan(store.plan, store.hidden, store.selection.itemId);
      draw.sync();
      if (source === "drag") panel.refresh(); else panel.update();
      droneSel.value = store.plan.drone;
      updateTitle();
      autosaveSoon();
      scheduleCompute(source === "drag" ? 150 : 100);
      break;
    case "selection":
    case "view":
      view.renderPlan(store.plan, store.hidden, store.selection.itemId);
      view.renderRoute(computed.route, store.plan.takeoff, store.plan, store.hidden, store.selection.itemId);
      draw.sync();
      panel.update();
      break;
    case "tool":
      draw.toolChanged();
      updateToolButtons();
      break;
    case "saved":
      updateTitle();
      autosaveSoon();
      break;
  }
});

panel.onAddPoints = (itemId) => draw.start({ kind: "waypoints", itemId });

/** The explicit choice when terrain follow can't be applied: terrain follow off, whole route recomputed. */
function planLaunchRelative(): void {
  store.change((p) => { p.settings.terrainFollow = false; }, "panel");
  runCompute();
  toast("Terrain follow is off: every height is now measured from the takeoff point, for the whole route. Hills between spots are not allowed for.", 8000);
}
summary.onWarningAction = (a) => { if (a === "launchRelative") planLaunchRelative(); };
heightsCard.onLaunchRelative = planLaunchRelative;
heightsCard.toast = (t) => toast(t);
panel.elevation = () => terrain.cache.lookupFn();

summary.onObstacleOverride = (id, on) => {
  store.change((p) => {
    const list = new Set(p.settings.ignoredObstacles ?? []);
    if (on) list.add(id); else list.delete(id);
    p.settings.ignoredObstacles = [...list];
    // Remember the conflict the override was set for, so a later change asks for another look.
    const notes = { ...(p.settings.obstacleOverrideNotes ?? {}) };
    const c = computed.conflicts.find((x) => x.obstacleId === id);
    if (on && c) notes[id] = overrideNote(c, computed.route, p); else delete notes[id];
    p.settings.obstacleOverrideNotes = notes;
  }, "panel");
  toast(on ? "Override set: this obstacle no longer counts as a problem. It's saved in the mission file." : "Override removed.");
};
summary.onRaiseItem = (itemIndex, aglM) => {
  store.change((p) => {
    const it = p.items[itemIndex];
    if (!it) return;
    it.aglM = Math.max(it.aglM, aglM);
    if (it.type === "waypoints") for (const pt of it.points) if (pt.aglM !== undefined && pt.aglM < aglM) pt.aglM = aglM;
    if (it.type === "facade") { it.minAglM = Math.max(it.minAglM, aglM); it.maxAglM = Math.max(it.maxAglM, it.minAglM); }
  }, "panel");
};
summary.onWarningClick = (w) => {
  if (w.waypoint === undefined) return;
  const wp = computed.route[w.waypoint];
  if (!wp) return;
  view.flyTo(wp, 18);
  const it = store.plan.items[wp.item];
  if (it) store.select(it.id);
};

// ------------------------------------------------------------------ toast

const toastEl = $("toast");
let toastTimer: number | undefined;
function toast(text: string, ms = 5000): void {
  toastEl.textContent = text;
  toastEl.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = window.setTimeout(() => toastEl.classList.remove("show"), ms);
}

// ------------------------------------------------------------------ toolbar

const TOOLS: Record<string, () => Tool> = {
  waypoints: () => ({ kind: "waypoints", itemId: null }),
  area: () => ({ kind: "area", corners: [] }),
  orbit: () => ({ kind: "orbit" }),
  patrol: () => ({ kind: "patrol", points: [] }),
  facade: () => ({ kind: "facade", start: null }),
  takeoff: () => ({ kind: "takeoff" }),
};
const toolButtons = [...document.querySelectorAll<HTMLButtonElement>("[data-tool]")];
for (const b of toolButtons) {
  b.addEventListener("click", () => {
    chooser.hide();
    const name = b.dataset.tool as string;
    if (store.tool.kind === name) draw.cancel();
    else draw.start(TOOLS[name]());
  });
}
function updateToolButtons(): void {
  for (const b of toolButtons) b.classList.toggle("active", b.dataset.tool === store.tool.kind);
}

droneSel.value = store.plan.drone;
droneSel.addEventListener("change", () => {
  const v = droneSel.value === "MINI_2" ? "MINI_2" : "MAVIC_AIR_2";
  store.change((p) => {
    p.drone = v;
    for (const it of p.items) if (it.type === "grid" && v === "MINI_2") it.photoWidthPx = 4000;
  }, "other");
});

const basemapSel = $<HTMLSelectElement>("sel-basemap");
for (const b of BASEMAPS) basemapSel.append(new Option(b.label, b.id));
const savedBase = localStorage.getItem(BASEMAP_KEY);
if (savedBase && BASEMAPS.some((b) => b.id === savedBase)) { basemapSel.value = savedBase; view.setBasemap(savedBase); }
basemapSel.addEventListener("change", () => {
  view.setBasemap(basemapSel.value);
  try { localStorage.setItem(BASEMAP_KEY, basemapSel.value); } catch { /* ignore */ }
});

const airToggle = $<HTMLInputElement>("tog-airspace");
airToggle.addEventListener("change", () => {
  view.setAirspaceVisible(airToggle.checked);
  airspace.setEnabled(airToggle.checked, planPoints());
  scheduleCompute(0, false);
});

const obsToggle = $<HTMLInputElement>("tog-obstacles");
obsToggle.addEventListener("change", () => {
  view.setObstaclesVisible(obsToggle.checked);
  obstacles.setEnabled(obsToggle.checked, planPoints());
  scheduleCompute(0, false);
});

const profToggle = $<HTMLInputElement>("tog-profile");
function setProfile(open: boolean): void {
  profileEl.classList.toggle("collapsed", !open);
  profToggle.checked = open;
  $("profile-toggle").textContent = open ? "Height profile ▾" : "Height profile ▴";
  requestAnimationFrame(() => { view.map.resize(); profileStrip.draw(); });
}
profToggle.addEventListener("change", () => setProfile(profToggle.checked));
$("profile-toggle").addEventListener("click", () => setProfile(profileEl.classList.contains("collapsed")));

$("version").textContent = `v${appVersion()}`;
const updater = new Updater($("version"), toast, () => store.autosave());
(window as unknown as { __plannerUpdater?: Updater }).__plannerUpdater = updater; // for the smoke check

// ------------------------------------------------------------------ mission modes

/** What each "Start a mission" choice does: the tool it starts, the settings its shape gets, and the hint's next step. */
const MODES: Record<Exclude<MissionMode, "test">, { tool: () => Tool; preset: Preset | null; next: string }> = {
  scan: {
    tool: TOOLS.area,
    next: "click the corners of the area to map",
    preset: (it, p) => {
      if (it.type === "grid") { it.aglM = 60; it.frontOverlapPct = 75; it.sideOverlapPct = 65; it.crosshatch = false; }
      p.settings.terrainFollow = true;
    },
  },
  orbit: {
    tool: TOOLS.orbit,
    next: "click the pin to circle around",
    // Terrain follow keeps every orbit spot the same height above the ground under it (constant AGL).
    preset: (it, p) => {
      if (it.type === "orbit") { it.autoGimbal = true; it.radiusM = 30; it.points = 16; }
      p.settings.terrainFollow = true;
    },
  },
  patrol: {
    tool: TOOLS.patrol,
    next: "click the corners or points to patrol",
    preset: (it) => { if (it.type === "patrol") { it.laps = 1; it.photoEveryM = 0; it.video = true; } },
  },
  waypoints: { tool: TOOLS.waypoints, next: "click the map to add the spots to fly to", preset: null },
};

chooser.onPick = (mode) => {
  if (mode === "test") { draw.cancel(); pickTestPattern(view, store, toast); return; }
  const m = MODES[mode];
  draw.startMode(m.tool(), m.preset, m.next);
};
chooser.onBlank = () => toast("Blank mission. Set the takeoff point, then add a shape from the toolbar.");

// ------------------------------------------------------------------ files

function confirmDiscard(): boolean {
  return !store.dirty || window.confirm("This mission has unsaved changes. Throw them away?");
}

function newMission(): void {
  if (!confirmDiscard()) return;
  const p = defaultPlan();
  p.drone = store.plan.drone;
  store.replace(p, null, false);
  openedOriginal = null;
  chooser.show();
}

function addImported(result: ImportResult, fileName: string): void {
  if (result.items.length === 0 && !result.takeoff) {
    window.alert([`Nothing to import from ${fileName}.`, ...result.notes].join("\n"));
    return;
  }
  store.change((p) => {
    p.items.push(...result.items);
    if (!p.takeoff && result.takeoff) p.takeoff = result.takeoff;
  }, "file");
  if (result.items[0]) store.select(result.items[0].id);
  view.fitPlan(store.plan);
  result.notes.push(...interopHeightAdvice(result, store.plan.settings.terrainFollow));
  const msg = `Added ${result.items.length} shape${result.items.length === 1 ? "" : "s"} from ${fileName}.`;
  if (result.notes.length) window.alert([msg, "", ...result.notes].join("\n"));
  else toast(msg);
}

async function handleOpened(file: OpenedFile, importOnly = false): Promise<void> {
  try {
    const opened = readInteropFile(file) ?? await readOpened(file);
    if (opened.kind === "mission") {
      if (importOnly) { window.alert("That's a mission file. Use Open to open it."); return; }
      if (!confirmDiscard()) return;
      store.replace(opened.plan, file.name, false);
      const o = opened as { json?: unknown; route?: OpenedOriginal["route"] };
      openedOriginal = o.json !== undefined ? { fileName: file.name, json: o.json, route: o.route ?? [] } : null;
      view.fitPlan(store.plan);
      toast(`Opened ${file.name}.`);
    } else {
      addImported(opened.result, file.name);
    }
  } catch (e) {
    window.alert(`Couldn't open ${file.name}:\n${(e as Error).message}`);
  }
}

async function openFile(): Promise<void> {
  const f = await pickFile(["mission", "kml", "kmz"]);
  if (f) await handleOpened(f);
}

async function importFile(): Promise<void> {
  const f = await pickImportFile();
  if (f) await handleOpened(f, true);
}

async function save(kind: "mission" | "kml" | "kmz"): Promise<void> {
  runCompute(); // make sure the route matches the plan right now
  if (computed.route.length === 0) { window.alert("There's nothing to save yet: the route is empty. Add a shape first."); return; }
  try {
    if (kind === "mission") {
      if (!store.plan.takeoff) { window.alert("Set a takeoff point before saving: every height in the file is measured from it.\n\nUse Set takeoff in the toolbar, then click where you'll launch."); return; }
      openSaveReview();
    } else {
      const name = kind === "kml" ? await saveKml(store.plan, computed) : await saveKmz(store.plan, computed);
      if (name) toast(`Exported ${name}.`);
    }
  } catch (e) {
    window.alert((e as Error).message);
  }
}

/**
 * The save review: drone, heights, ground data, boundary, problems and (for an opened file) every difference from it.
 * Blocked while terrain follow can't be applied; the only way on then is the explicit "relative to launch" choice.
 */
function openSaveReview(): void {
  runCompute();
  const builtFrom = store.snapshot();
  const m = reviewModel(store.plan, computed, openedOriginal, baseName(store.plan), () => missionJson(store.plan, computed));
  saveReview.show(m, {
    onLaunchRelative: () => { planLaunchRelative(); openSaveReview(); },
    onSave: (file, name) => void (async () => {
      try {
        const saved = await writeMission(file, name);
        if (!saved) return;
        store.markSaved(saved, builtFrom);
        openedOriginal = { fileName: saved, json: JSON.parse(JSON.stringify(file)), route: computed.route };
        toast(`Saved ${saved}. Copy it to the phone and open it in the drone app.`);
      } catch (e) {
        window.alert((e as Error).message);
      }
    })(),
  });
}

$("btn-new").addEventListener("click", newMission);
$("btn-open").addEventListener("click", () => void openFile());
$("btn-import").addEventListener("click", () => void importFile());
$("btn-save").addEventListener("click", () => void save("mission"));
$("btn-kml").addEventListener("click", () => void save("kml"));
$("btn-kmz").addEventListener("click", () => void save("kmz"));
$("btn-export").addEventListener("click", () => openExportDialog({
  plan: () => store.plan,
  computed: () => { runCompute(); return computed; },
  saveNative: (kind) => save(kind),
  launchRelative: planLaunchRelative,
  toast,
}));
window.planner?.onOpenFile((f) => void handleOpened(f));

// ------------------------------------------------------------------ keyboard

window.addEventListener("keydown", (e) => {
  const ctrl = e.ctrlKey || e.metaKey;
  const k = e.key.toLowerCase();
  if (ctrl && k === "s") { e.preventDefault(); void save("mission"); return; }
  if (ctrl && k === "o") { e.preventDefault(); void openFile(); return; }
  if (ctrl && k === "n") { e.preventDefault(); newMission(); return; }
  if (typingInField()) return;
  if (ctrl && k === "z" && !e.shiftKey) { e.preventDefault(); store.undo(); return; }
  if (ctrl && (k === "y" || (k === "z" && e.shiftKey))) { e.preventDefault(); store.redo(); return; }
  if (e.key === "Delete" && store.tool.kind === "none") {
    const it = store.selectedItem;
    if (!it) return;
    e.preventDefault();
    const pt = store.selection.point;
    if (it.type === "waypoints" && store.pointIds.length > 0) {
      store.deleteSelectedPoints(); // every selected point, one undo step
    } else if (it.type === "waypoints" && pt !== null) {
      store.change((p) => { const x = p.items.find((y) => y.id === it.id); if (x?.type === "waypoints") x.points.splice(pt, 1); }, "other");
    } else {
      panel.deleteItem(it);
    }
  }
});

window.addEventListener("beforeunload", () => store.autosave());

// ------------------------------------------------------------------ start

updateTitle();
updateToolButtons();
draw.toolChanged();
panel.update(true);
view.renderPlan(store.plan, store.hidden, store.selection.itemId);
summary.setTerrainStatus(terrain.statusText());
summary.setAirspaceStatus(airspace.statusText(), false);
if (restored && (store.plan.items.length || store.plan.takeoff)) {
  view.fitPlan(store.plan);
  toast("Your last mission was brought back.");
}
if (store.plan.items.length === 0) chooser.show();
runCompute();
fetchPending = true;
scheduleCompute(0, true);
