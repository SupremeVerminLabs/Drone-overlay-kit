// DroneSurvey Planner: boots the screen and wires the parts together (pack 07 layout: header menus, drawing bar and
// layer picker over the map, summary + Mission/Shape/Checks tabs on the left, the height profile with playback below).
// The planner only plans. It never connects to a drone.
import "./ui/styles.css";
import type { Closeup } from "./core/closeup";
import type { LatLon, WaypointsItem, Warning } from "./core/types";
import type { OpenedFile } from "../electron/bridge";
import { defaultPlan, newItem, type MissionFileJson } from "./core/missionFile";
import { destination } from "./core/geo";
import { shapeExtentPoints } from "./core/shapes";
import { ELEVATION_SOURCE } from "./core/elevation";
import { Store, type Tool } from "./ui/state";
import { BASEMAPS, DEFAULT_BASEMAP, GEORGETOWN, MapView } from "./ui/map";
import { askGoogleKey, googleKey } from "./ui/googleKey";
import { Draw, type Preset } from "./ui/draw";
import { ModeChooser, type MissionMode } from "./ui/modes";
import { Panel } from "./ui/panel";
import { Summary } from "./ui/summary";
import { ProfileStrip } from "./ui/profile";
import { Terrain } from "./ui/terrain";
import { Airspace } from "./ui/airspace";
import { Obstacles } from "./ui/obstacles";
import { treeObstacles } from "./core/trees";
import { withMeasured } from "./core/measured";
import { computeMission, type Computed } from "./ui/compute";
import { appVersion, baseName, missionBytes, missionJson, pickFile, readOpened, saveAiCheckPack, saveKml, saveKmz, writeMission } from "./ui/files";
import { interopHeightAdvice, openExportDialog, pickImportFile, readInteropFile } from "./ui/interop";
import { FlightsPanel } from "./ui/flights";
import { looksLikeFlightLog } from "./core/flights/log";
import { typingInField } from "./ui/dom";
import type { ImportResult } from "./core/kml";
import { Playback } from "./ui/playback";
import { HeightsCard } from "./ui/heightsCard";
import { PowerLinesCard } from "./ui/powerLinesCard";
import { WireHints } from "./ui/wireHints";
import { SaveReview, reviewModel, type OpenedOriginal } from "./ui/saveReview";
import { overrideNote } from "./ui/compute";
import { pickTestPattern } from "./ui/testPatternPick";
import { hydrateIcons, icon } from "./ui/icons";
import { partOfIndex } from "./core/split";
import { ChecksPanel } from "./ui/checksPanel";
import type { Check } from "./core/checks";
import { countIssues } from "./core/checks";
import { fmtEntry, getUnits, setUnits, type UnitSystem } from "./ui/units";
import { Updater } from "./ui/updater";
import "./ui/surface.css";
import { SurfaceLoader } from "./ui/surface";
import { cameraImportText, importCameraPhotos } from "./ui/cameraImport";
import { planCameraCheck, surfaceProfile } from "./core/surface";
import { surfaceOptions, type SurfaceLoaderInfo } from "./core/surfaceReport";
import { cameraCheckMission, cameraCheckText } from "./core/cameraCheckFlight";
import { cameraSpec, isDroneKind } from "./core/camera";
import { droneLimitsText } from "./core/warnings";
import { bbox, distanceM, type BBox } from "./core/geo";
import { validArea } from "./core/areaDownloads";
import { openAreaDownloads } from "./ui/areaDownloads";
import { buildMissionFile } from "./core/missionFile";
import { SendDialog } from "./ui/sendPhone";
import { formatBytes, TRANSFER_MAX_BYTES } from "./core/transfer";
import { MissionExtras } from "./ui/missionExtras";
import { GeoTiffError, GroundModel, groundModelNameOf, readGeoTiff, withGroundModel } from "./core/geotiff";
import { groundGridFromCloud, LIDAR_GROUND_MAX_POINTS } from "./core/lidarGround";
import { parsePhoneProgress } from "./core/phoneProgress";
import { loadCloud } from "./ui/models/loadCloud";
import { polygonZone, zoneOverrideId, zoneOverrideNote, zoneRing } from "./core/zones";
import { importKml } from "./core/kml";
import { ModelsWorkspace } from "./ui/models/workspace";

const $ = <T extends HTMLElement>(id: string) => document.getElementById(id) as T;
const BASEMAP_KEY = "dsplanner.basemap";
const THEME_KEY = "dsplanner.theme";

hydrateIcons();
// Bright sun contrast (View menu), kept per computer.
const sunOn = (() => { try { return localStorage.getItem(THEME_KEY) === "sun"; } catch { return false; } })();
if (sunOn) document.documentElement.dataset.theme = "sun";

// ------------------------------------------------------------------ parts

const store = new Store();
const restored = store.restoreAutosave();
store.plan.settings.elevationSource = store.plan.settings.elevationSource || ELEVATION_SOURCE;

const view = new MapView($("map"), GEORGETOWN, 14);
const draw = new Draw(view, store, $("hint"));
const panel = new Panel($("panel"), store, $("mission-settings"), $("mission-more"));
const summary = new Summary($("summary"), $("warnings"));
const checksPanel = new ChecksPanel($("checks"));
const profileEl = $("profile");
const profileStrip = new ProfileStrip(profileEl);
const chooser = new ModeChooser($("map-wrap"));
const playback = new Playback($("playback"), view, $("playback-controls"), $("pb-readout"));
const heightsCard = new HeightsCard($("heights-host"), store, view, $("boundary-host"));
const powerLinesCard = new PowerLinesCard($("powerlines-host"), store);
const saveReview = new SaveReview($("app"));
const sendDialog = new SendDialog();
const extras = new MissionExtras($("extras-host"), store);
/** The .dsmission file as it was opened, to compare with before saving over it (null for a new or imported plan). */
let openedOriginal: OpenedOriginal | null = null;

let computed: Computed = computeMission(store.plan, null, []);

// ------------------------------------------------------------------ ground model (File › Load ground model…)

/** A lidar ground model the pilot loaded (core/geotiff.ts). Not saved in the file; settings.elevationSource names it. */
let groundModel: GroundModel | null = null;
/** The ground model an opened plan names when it isn't the one loaded now. */
let missingModel: string | null = null;
/** Ground heights: the loaded ground model where it covers, the online tiles elsewhere. */
function elevFn() { return withGroundModel(groundModel, terrain.cache.lookupFn()); }

/** Keeps settings.elevationSource true to what is used now, remembering a model an opened plan names but isn't loaded. */
function syncElevationSource(): void {
  const named = groundModelNameOf(store.plan.settings.elevationSource);
  missingModel = named && named !== groundModel?.name ? named : null;
  store.plan.settings.elevationSource = groundModel ? groundModel.sourceLabel : ELEVATION_SOURCE;
}

/** The open 3D view's "new data arrived" (Flight studio below), so ground heights arriving rebuild it too. */
let studioReload: (() => void) | undefined;
const terrain = new Terrain((loadedNew) => {
  summary.setTerrainStatus(terrain.statusText());
  studioReload?.();
  scheduleCompute(loadedNew ? 0 : 50, false);
});
const airspace = new Airspace(() => {
  view.renderAirspace(airspace.zones);
  summary.setAirspaceStatus(airspace.statusText(), airspace.status === "failed");
  scheduleCompute(0, false);
});

// Above-obstacles mode: USGS lidar heights above ground around the plan (only loads in that mode).
const surfaceLoader = new SurfaceLoader((loadedNew) => scheduleCompute(loadedNew ? 0 : 50, false));
// Lidar wire points near power line crossings, read only when the pilot asks (Power lines card). Display only.
const wireHints = new WireHints(() => scheduleCompute(0, false));
/** What compute needs from the lidar loader. */
function surfaceInfo(): SurfaceLoaderInfo {
  return {
    model: surfaceLoader.model, status: surfaceLoader.status, message: surfaceLoader.message,
    fallback: surfaceLoader.eptStatus, fallbackText: surfaceLoader.eptText(),
    isFresh: (pts) => surfaceLoader.isFresh(pts, store.plan.settings.surfaceBufferM),
    wireHint: (id, at) => wireHints.found(id, at),
  };
}

/** Corners of the 3D view's chosen area while it's open: power lines and towers load across it too. */
let studioArea: LatLon[] = [];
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
    // The facade route runs beside the wall (or round a tower), corridors cover a strip: 20 m more all round.
    else pts.push(...shapeExtentPoints(it, 20));
  }
  for (const p of store.plan.pois ?? []) pts.push(p);
  return pts;
}

/** Loaded obstacles (when that check is on) with the pilot's own heights, plus their trees: theirs are always checked. */
function knownObstacles() {
  return [...withMeasured(obstacles.enabled ? obstacles.obstacles : [], store.plan.measured), ...treeObstacles(store.plan.trees)];
}

function runCompute(): void {
  clearTimeout(computeTimer);
  // The file always names the ground heights in use now (an undo can bring back an older text).
  const src = groundModel ? groundModel.sourceLabel : groundModelNameOf(store.plan.settings.elevationSource) ? ELEVATION_SOURCE : null;
  if (src) store.plan.settings.elevationSource = src;
  const extra: Warning[] = [];
  if (terrain.status === "tooBig") extra.push({ level: "caution", text: "Area too large for terrain data at once: ground heights aren't loaded, so hills aren't accounted for. Make the area smaller or split it into several missions." });
  const zones = airspace.enabled ? airspace.zones : [];
  if (obstacles.status === "tooBig") extra.push({ level: "caution", text: "Known obstacles (power lines, towers, buildings) aren't checked: the plan covers too much ground to load them at once. Make the mission smaller or split it." });
  if (obstacles.status === "failed") extra.push({ level: "caution", text: "Known obstacles (power lines, towers, buildings) couldn't be loaded, so only the ground is checked. Look over the area yourself." });
  if (obstacles.status === "partial" && obstacles.missing.length) {
    const what = obstacles.missing.includes("OpenStreetMap") ? "OpenStreetMap (power lines, towers and tall buildings)" : "the FAA obstacle file (towers and other tall structures)";
    extra.push({ level: "caution", text: `Only some known obstacles are checked: ${what} couldn't be loaded. The planner tries again a minute after your next change. Look over the area yourself.` });
  }
  computed = computeMission(store.plan, elevFn(), zones, extra, knownObstacles(),
    { status: terrain.status, isFresh: (pts) => terrain.isFresh(pts), groundModel: groundModel ? { name: groundModel.name, covers: (p) => groundModel!.covers(p) } : undefined }, surfaceInfo());
  heightsCard.update(computed);
  view.renderObstacles(knownObstacles(), computed.conflicts);
  view.renderZones(store.plan.zones ?? [], new Set(computed.zoneConflicts.filter((c) => !c.overridden).map((c) => c.zoneId)));
  const later = computed.parts.slice(1);
  view.setPartTags(later.map((p) => ({ at: computed.route[p.from], text: p.name })).filter((t) => !!t.at));
  profileStrip.setParts(later.map((p) => p.from));
  extras.update(computed);
  view.renderRoute(computed.route, store.plan.takeoff, store.plan, store.hidden, store.selection.itemId, extras.startAt(computed));
  profileStrip.setStart(extras.startAt(computed));
  summary.update(computed);
  checksPanel.update(computed);
  powerLinesCard.update(computed);
  const issues = countIssues([...computed.heightChecks, ...computed.otherChecks]);
  $("checks-count").textContent = issues.total ? String(issues.total) : "";
  profileStrip.update(computed.route, store.plan.takeoff, elevFn(), computed.heightChecks);
  updateSurfaceProfile();
  updateProposal();
  updateChip();
  const climb = computed.safeStart?.climbM;
  view.setClimbTag(climb != null && store.plan.takeoff ? store.plan.takeoff : null, climb != null ? `Climb to ${fmtEntry("len", climb)}` : "");
  playback.update(computed.route, store.plan.takeoff, store.plan.drone, elevFn());
  panel.refreshPreview(); // aim previews use the ground heights that just loaded
  if (fetchPending) {
    fetchPending = false;
    const pts = planPoints();
    terrain.request(pts);
    surfaceLoader.request(pts, store.plan.settings.surfaceBufferM, store.plan.settings.heightMode === "obstacles");
    airspace.request(pts);
    obstacles.request([...pts, ...studioArea]);
  }
}

// ------------------------------------------------------------------ store events

const docTitle = $("doc-title");
const docState = $("doc-state");
const droneSel = $<HTMLSelectElement>("sel-drone");
let autosaveTimer: number | undefined;

function updateTitle(): void {
  const name = store.plan.name || "Untitled";
  docTitle.textContent = name;
  docState.textContent = store.dirty ? "Unsaved changes" : store.fileName ? `Saved as ${store.fileName}` : "";
  docState.title = store.dirty ? "Unsaved changes are also kept automatically until you save" : "";
  document.title = `${store.dirty ? "● " : ""}${name} — DroneSurvey Planner`;
  for (const id of ["btn-undo", "edit-undo"]) $<HTMLButtonElement>(id).disabled = !store.undoStack.canUndo;
  for (const id of ["btn-redo", "edit-redo"]) $<HTMLButtonElement>(id).disabled = !store.undoStack.canRedo;
}

function autosaveSoon(): void {
  clearTimeout(autosaveTimer);
  autosaveTimer = window.setTimeout(() => store.autosave(), 300);
}

let lastSelected: string | null = store.selection.itemId;
store.on((kind, source) => {
  if (kind !== "preview" && kind !== "tool") clearFocus();
  switch (kind) {
    case "preview":
      updateProposal();
      updateChip();
      break;
    case "plan":
      if (source === "file") { chooser.hide(); extras.clearStart(); } // a file was opened or imported over the chooser
      // The review shows the file built from the plan as it was; any change makes it out of date, so close it.
      if (saveReview.visible) { saveReview.close(); toast("The plan changed, so the save review was closed. Save again to review the new version."); }
      view.renderPlan(store.plan, store.hidden, store.selection.itemId);
      draw.sync();
      if (source === "drag") panel.refresh(); else panel.update();
      showDrone();
      updateTitle();
      autosaveSoon();
      scheduleCompute(source === "drag" ? 150 : 100);
      break;
    case "selection":
    case "view":
      view.renderPlan(store.plan, store.hidden, store.selection.itemId);
      view.renderRoute(computed.route, store.plan.takeoff, store.plan, store.hidden, store.selection.itemId, extras.startAt(computed));
      draw.sync();
      panel.update();
      // A shape picked on the map (or several spots) brings up the Shape tab, unless the Checks tab is in use.
      if (kind === "selection" && currentTab !== "pane-checks") {
        const now = store.selection.itemId;
        if ((now && now !== lastSelected) || store.pointIds.length >= 2) setTab("pane-shape");
      }
      lastSelected = store.selection.itemId;
      updateChip();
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
panel.onAddInspectionSpots = (itemId) => draw.start({ kind: "inspection", itemId });

// ------------------------------------------------------------------ tabs, chips, locating checks

let currentTab = "pane-mission";
function setTab(pane: string): void {
  currentTab = pane;
  for (const t of document.querySelectorAll<HTMLButtonElement>(".tabs [role=tab]")) {
    const on = t.dataset.pane === pane;
    t.setAttribute("aria-selected", String(on));
    t.tabIndex = on ? 0 : -1;
    $(t.dataset.pane as string).hidden = !on;
  }
}
for (const t of document.querySelectorAll<HTMLButtonElement>(".tabs [role=tab]")) {
  t.addEventListener("click", () => setTab(t.dataset.pane as string));
  t.addEventListener("keydown", (e) => {
    if (e.key !== "ArrowRight" && e.key !== "ArrowLeft") return;
    const tabs = [...document.querySelectorAll<HTMLButtonElement>(".tabs [role=tab]")];
    const i = tabs.indexOf(t) + (e.key === "ArrowRight" ? 1 : -1);
    const n = tabs[(i + tabs.length) % tabs.length];
    setTab(n.dataset.pane as string);
    n.focus();
  });
}
setTab(currentTab);
summary.onBadgeClick = () => setTab("pane-checks");
docTitle.addEventListener("click", () => {
  setTab("pane-mission");
  const more = document.querySelector<HTMLDetailsElement>("#more-block");
  if (more) more.open = true;
  document.querySelector<HTMLInputElement>("#more-block input[type=text]")?.focus();
});

const chip = $("map-chip");
let focusChip: string | null = null;
/** The chip over the map: the selected spots (and whether a change preview is up), or the check last located. */
function updateChip(): void {
  const n = store.pointIds.length;
  chip.classList.toggle("warning", !!focusChip);
  if (focusChip) { chip.replaceChildren(focusChip); chip.hidden = false; return; }
  if (n >= 2) {
    chip.replaceChildren(`✓ ${n} spots selected${store.preview?.proposal ? " · Preview" : ""}`);
    chip.hidden = false;
    return;
  }
  // Otherwise (pack 08 frames P10, P11): the start the pilot picked, or the battery parts.
  const at = extras.startAt(computed);
  const parts = computed.parts;
  const spots = computed.route.length;
  if (at != null) chip.replaceChildren(icon("resume", 18), `Start at spot ${at + 1}${parts.length ? ` / Part ${partOfIndex(parts, at) + 1}` : ""} · Planner preview only`);
  else if (parts.length) chip.replaceChildren(icon("split", 18), `${parts.length} parts / 30% reserve / ${spots} spots`);
  else { chip.hidden = true; return; }
  chip.hidden = false;
}
extras.onStartChange = () => {
  const at = extras.startAt(computed);
  view.renderRoute(computed.route, store.plan.takeoff, store.plan, store.hidden, store.selection.itemId, at);
  profileStrip.setStart(at);
  updateChip();
};

function clearFocus(): void {
  if (!focusChip) return;
  focusChip = null;
  view.renderFocus(null);
  profileStrip.setFocus(null);
  checksPanel.select(null);
  updateChip();
}

/** A check row (Checks tab or save review) was picked: pan and zoom to its place and mark it on the map and profile. */
function locate(c: Check): void {
  if (!c.location) return;
  view.fitPoints(c.location.points);
  view.renderFocus(c.location.points);
  profileStrip.setFocus(c.location);
  focusChip = `⚠ ${c.title ? `${c.where} · ${c.title}` : c.where}`;
  updateChip();
}
checksPanel.onLocate = locate;
powerLinesCard.onLocate = (p) => { view.fitPoints([p]); view.renderFocus([p]); };
powerLinesCard.wireHints = wireHints;
powerLinesCard.onLookWires = () => wireHints.look(computed.powerLines ?? [], knownObstacles(), elevFn());
checksPanel.onReview = () => void save("mission");

/** The dashed proposal on the profile while a batch edit is previewed (nothing is applied). */
function updateProposal(): void {
  const pv = store.preview?.proposal;
  if (!pv) { profileStrip.setProposal(null); return; }
  const plan = JSON.parse(JSON.stringify(store.plan)) as typeof store.plan;
  const it = plan.items.find((x) => x.id === pv.itemId);
  if (!it || it.type !== "waypoints") { profileStrip.setProposal(null); return; }
  it.points = JSON.parse(JSON.stringify(pv.points));
  profileStrip.setProposal(computeMission(plan, elevFn(), [], [], [], undefined, surfaceInfo()).route);
}

/** Above-obstacles mode: the surface within the buffer under the profile's drone line (samples capped for long routes). */
function updateSurfaceProfile(): void {
  const p = store.plan;
  const r = computed.route;
  if (p.settings.heightMode !== "obstacles" || r.length < 2) { profileStrip.setSurface(null); return; }
  let total = 0;
  for (let i = 1; i < r.length; i++) total += distanceM(r[i - 1], r[i]);
  const opts = { ...surfaceOptions(p.settings), stepM: Math.max(4, total / 1500) };
  const samples = surfaceProfile(r, p.takeoff, elevFn(), surfaceLoader.model, opts);
  profileStrip.setSurface(samples, p.takeoff ? distanceM(p.takeoff, r[0]) : 0);
}

/** Back to heights above the ground under each spot (from above obstacles), whole route recomputed. */
function planGroundMode(): void {
  store.change((p) => { p.settings.heightMode = "ground"; p.settings.terrainFollow = true; }, "panel");
  runCompute();
  toast("Heights are measured from the ground again (terrain follow). Trees, roofs and towers are not allowed for.", 8000);
}

/**
 * "Plan a camera check flight": a separate mission, a circle of straight-down photos facing north high above the plan
 * (core/surface.ts planCameraCheck, core/cameraCheck.ts), saved through the usual save dialog. This plan isn't changed.
 */
async function saveCameraCheck(): Promise<void> {
  runCompute();
  const p = store.plan;
  if (!p.takeoff) { toast("Set the takeoff point first: the camera check is planned from it."); return; }
  const pts = computed.route.length ? computed.route.map((w) => ({ lat: w.lat, lon: w.lon })) : planPoints();
  const elev = elevFn();
  const check = planCameraCheck(pts, p.takeoff, elev, surfaceLoader.model, { ...surfaceOptions(p.settings), hfovDeg: cameraSpec(p.drone).diagonalFovDeg });
  if (!check) { toast("Draw the plan first: the camera check circles its middle."); return; }
  const mission = cameraCheckMission(p, check);
  const zones = airspace.enabled ? airspace.zones : [];
  const c = computeMission(mission, elev, zones, [], knownObstacles(), { status: terrain.status, isFresh: (q) => terrain.isFresh(q) });
  const problems = c.warnings.filter((w) => w.level === "danger").map((w) => w.text);
  const text = cameraCheckText(check, { minutes: c.est.flightTimeS / 60, problems });
  if (!window.confirm(["Plan a camera check flight", "", ...text, "", "Save it as its own mission file now?"].join("\n"))) return;
  try {
    const file = buildMissionFile(mission, c.route, c.est, appVersion(), new Date().toISOString(), c.takeoffGroundM);
    const saved = await writeMission(file, baseName(mission));
    if (saved) toast(`Saved ${saved}: the camera check flight. Copy it to the phone and fly it before the main mission; keep its photos together on this PC.`, 9000);
  } catch (e) {
    window.alert((e as Error).message);
  }
}
panel.onCameraCheck = () => void saveCameraCheck();

/** "Add camera check photos": matches the photos and raises heights where they saw something taller (ui/cameraImport.ts). */
async function addCameraPhotos(): Promise<void> {
  const p = store.plan;
  if (!p.takeoff) { toast("Set the takeoff point first: the photo heights are measured from it."); return; }
  const o = await importCameraPhotos(surfaceLoader.model, elevFn(), p.takeoff, (t) => toast(t, 4000));
  if (o.cancelled) return;
  runCompute();
  window.alert(["Camera check photos", "", ...cameraImportText(o)].join("\n"));
}
panel.onCameraPhotos = () => void addCameraPhotos();

/** The explicit choice when terrain follow can't be applied: terrain follow off, whole route recomputed. */
function planLaunchRelative(): void {
  store.change((p) => { p.settings.terrainFollow = false; if (p.settings.heightMode === "obstacles") p.settings.heightMode = "ground"; }, "panel");
  runCompute();
  toast("Terrain follow is off: every height is now measured from the takeoff point, for the whole route. Hills between spots are not allowed for.", 8000);
}
summary.onWarningAction = (a) => { if (a === "launchRelative") planLaunchRelative(); };
heightsCard.onLaunchRelative = planLaunchRelative;
heightsCard.toast = (t) => toast(t);
panel.elevation = () => elevFn();

summary.onObstacleOverride = (id, on) => {
  store.change((p) => {
    const list = new Set(p.settings.ignoredObstacles ?? []);
    if (on) list.add(id); else list.delete(id);
    p.settings.ignoredObstacles = [...list];
    // Remember the conflict the override was set for, so a later change asks for another look.
    const notes = { ...(p.settings.obstacleOverrideNotes ?? {}) };
    const c = computed.conflicts.find((x) => x.obstacleId === id);
    const zc = id.startsWith("zone:") ? computed.zoneConflicts.find((x) => zoneOverrideId(x.zoneId) === id) : undefined;
    const zone = zc && p.zones?.find((z) => z.id === zc.zoneId);
    if (on && c) notes[id] = overrideNote(c, computed.route, p);
    else if (on && zc && zone) notes[id] = zoneOverrideNote(zc, zone);
    else delete notes[id];
    p.settings.obstacleOverrideNotes = notes;
    if (!on && p.settings.overrideReasons?.[id] !== undefined) { const r = { ...p.settings.overrideReasons }; delete r[id]; p.settings.overrideReasons = r; }
  }, "panel");
  const what = id.startsWith("zone:") ? "zone" : "obstacle";
  toast(on ? `Override set: this ${what} no longer counts as a problem. It's saved in the mission file. You can add your reason under it for the phone.` : "Override removed.");
};
summary.overrideReason = (id) => store.plan.settings.overrideReasons?.[id] ?? "";
summary.onOverrideReason = (id, text) => {
  store.change((p) => {
    const r = { ...(p.settings.overrideReasons ?? {}) };
    const t = text.replace(/\s+/g, " ").trim().slice(0, 200);
    if (t) r[id] = t; else delete r[id];
    p.settings.overrideReasons = r;
  }, "panel");
};
summary.onRaiseItem = (itemIndex, aglM) => {
  store.change((p) => {
    const it = p.items[itemIndex];
    if (!it) return;
    it.aglM = Math.max(it.aglM, aglM);
    if (it.type === "waypoints") for (const pt of it.points) if (pt.aglM !== undefined && pt.aglM < aglM) pt.aglM = aglM;
    if (it.type === "facade") { it.minAglM = Math.max(it.minAglM, aglM); it.maxAglM = Math.max(it.maxAglM, it.minAglM); }
    if (it.type === "orbit" && it.endAglM !== undefined) it.endAglM = Math.max(it.endAglM, aglM);
    if (it.type === "inspection") for (const pt of it.points) pt.aglM = Math.max(pt.aglM, aglM);
  }, "panel");
};
summary.onWarningClick = (w) => {
  if (w.waypoint === undefined) return;
  const wp = computed.route[w.waypoint];
  if (!wp) return;
  const c = computed.otherChecks.find((x) => x.warning === w);
  if (c?.location) { locate(c); return; }
  view.flyTo(wp, 18);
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

// ------------------------------------------------------------------ menus

/** Header, drawing-bar and layer menus: a click on the button opens its list; outside, Esc or picking an item closes it. */
function closeMenus(except?: HTMLElement): void {
  for (const m of document.querySelectorAll<HTMLElement>(".menu")) {
    if (m === except) continue;
    const pop = m.querySelector<HTMLElement>(":scope > .menu-pop");
    if (pop && !pop.hidden) {
      pop.hidden = true;
      m.querySelector(":scope > .menu-btn")?.setAttribute("aria-expanded", "false");
    }
  }
}
for (const m of document.querySelectorAll<HTMLElement>(".menu")) {
  const b = m.querySelector<HTMLButtonElement>(":scope > .menu-btn");
  const pop = m.querySelector<HTMLElement>(":scope > .menu-pop");
  if (!b || !pop) continue;
  b.addEventListener("click", (e) => {
    e.stopPropagation();
    const open = pop.hidden;
    closeMenus(m);
    pop.hidden = !open;
    b.setAttribute("aria-expanded", String(open));
    if (open) pop.querySelector<HTMLElement>("button, input, select")?.focus();
  });
  pop.addEventListener("click", (e) => {
    e.stopPropagation();
    if ((e.target as HTMLElement).closest("button")) closeMenus();
  });
}
document.addEventListener("click", () => closeMenus());
window.addEventListener("keydown", (e) => {
  if (e.key === "Escape" && document.querySelector(".menu-pop:not([hidden])")) { e.preventDefault(); e.stopImmediatePropagation(); closeMenus(); }
}, true);

// ------------------------------------------------------------------ drawing bar

const TOOLS: Record<string, () => Tool> = {
  waypoints: () => ({ kind: "waypoints", itemId: null }),
  area: () => ({ kind: "area", corners: [] }),
  orbit: () => ({ kind: "orbit" }),
  patrol: () => ({ kind: "patrol", points: [] }),
  facade: () => ({ kind: "facade", start: null }),
  takeoff: () => ({ kind: "takeoff" }),
  tower: () => ({ kind: "tower" }),
  corridor: () => ({ kind: "corridor", points: [] }),
  panorama: () => ({ kind: "panorama" }),
  inspection: () => ({ kind: "inspection", itemId: null }),
  poi: () => ({ kind: "poi" }),
};
const toolButtons = [...document.querySelectorAll<HTMLButtonElement>("[data-tool]")];
for (const b of toolButtons) {
  b.addEventListener("click", () => {
    chooser.hide();
    const name = b.dataset.tool as string;
    if (store.tool.kind === name) { draw.cancel(); return; }
    if (name === "target") {
      if (!panel.startAim()) toast("Select a spots path first (click it on the map). Aim then picks what the camera looks at from its spots.");
      else { setTab("pane-shape"); const d = document.querySelector<HTMLDetailsElement>("details.aim"); if (d) d.open = true; }
      return;
    }
    draw.start(TOOLS[name]());
  });
}
// Zones menu on the drawing bar (pack 08 frame P17): the same drawing as the Mission tab's zone buttons.
for (const b of document.querySelectorAll<HTMLButtonElement>("[data-zone]")) {
  b.addEventListener("click", () => {
    const [kind, shape] = (b.dataset.zone as string).split(":");
    extras.onDrawZone(kind === "keepIn" ? "keepIn" : "noFly", shape === "circle" ? "circle" : "polygon");
  });
}
$("tool-test").addEventListener("click", () => { chooser.hide(); draw.cancel(); pickTestPattern(view, store, toast); });
function updateToolButtons(): void {
  for (const b of toolButtons) b.classList.toggle("active", b.dataset.tool === store.tool.kind);
}

/** The picker shows the plan's drone; its tip lists the limits the plan is held to. */
function showDrone(): void {
  droneSel.value = store.plan.drone;
  droneSel.parentElement!.title = `Drone this plan is for: speeds, flight time per battery and photo spacing follow it. Choosing one never connects to a drone.\n\n${droneLimitsText(store.plan.drone)}`;
}
showDrone();
droneSel.addEventListener("change", () => {
  const v = isDroneKind(droneSel.value) ? droneSel.value : "MAVIC_AIR_2";
  const spec = cameraSpec(v);
  store.change((p) => {
    p.drone = v;
    for (const it of p.items) if (it.type === "grid" && !spec.photoWidthOptions.includes(it.photoWidthPx)) it.photoWidthPx = spec.defaultPhotoWidthPx;
  }, "other");
});

// ------------------------------------------------------------------ map layers

const basemapSel = $<HTMLSelectElement>("sel-basemap");
const layerLabel = $("layer-label");
for (const b of BASEMAPS) basemapSel.append(new Option(b.label, b.id));
function showBasemapLabel(): void {
  const b = BASEMAPS.find((x) => x.id === basemapSel.value);
  layerLabel.textContent = b ? b.label.replace(/\s*\(.*\)\s*$/, "") : "Map";
  layerLabel.title = b?.label ?? "";
}
const savedBase = localStorage.getItem(BASEMAP_KEY);
let shownBase = DEFAULT_BASEMAP;
/** Shows a basemap; Google's asks for the pilot's key first and goes back to the last one if there's none or it fails. */
async function pickBasemap(id: string, ask: boolean): Promise<void> {
  if (id === "google") {
    if (!googleKey() && (!ask || !(await askGoogleKey()))) { basemapSel.value = shownBase; showBasemapLabel(); return; }
    const why = await view.useGoogle();
    if (why) { toast(why, 8000); basemapSel.value = shownBase; view.setBasemap(shownBase); showBasemapLabel(); return; }
  } else view.setBasemap(id);
  shownBase = id;
  basemapSel.value = id;
  showBasemapLabel();
  try { localStorage.setItem(BASEMAP_KEY, id); } catch { /* ignore */ }
}
if (savedBase && BASEMAPS.some((b) => b.id === savedBase)) void pickBasemap(savedBase, false);
showBasemapLabel();
basemapSel.addEventListener("change", () => void pickBasemap(basemapSel.value, true));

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
$("btn-search").addEventListener("click", () => view.toggleSearch());
view.onFit = () => view.fitPlan(store.plan);

// ------------------------------------------------------------------ view menu and profile header

const profToggle = $<HTMLInputElement>("tog-profile");
function setProfile(open: boolean): void {
  profileEl.classList.toggle("collapsed", !open);
  profToggle.checked = open;
  $("profile-toggle").setAttribute("aria-expanded", String(open));
  requestAnimationFrame(() => { view.map.resize(); profileStrip.draw(); });
}
profToggle.addEventListener("change", () => setProfile(profToggle.checked));
$("profile-toggle").addEventListener("click", () => setProfile(profileEl.classList.contains("collapsed")));

const sunToggle = $<HTMLInputElement>("tog-sun");
sunToggle.checked = sunOn;
sunToggle.addEventListener("change", () => {
  if (sunToggle.checked) document.documentElement.dataset.theme = "sun"; else delete document.documentElement.dataset.theme;
  try { localStorage.setItem(THEME_KEY, sunToggle.checked ? "sun" : "standard"); } catch { /* ignore */ }
  profileStrip.draw();
});

for (const r of document.querySelectorAll<HTMLInputElement>("input[name=units]")) {
  r.checked = r.value === getUnits();
  r.addEventListener("change", () => {
    if (!r.checked) return;
    setUnits(r.value as UnitSystem);
    panel.update(true);
    runCompute();
  });
}
$("view-fit").addEventListener("click", () => view.fitPlan(store.plan));

$("version").textContent = `v${appVersion()}`;
const updater = new Updater($("version"), toast, () => store.autosave(), $("update-badge"));
$("btn-updates").addEventListener("click", () => void updater.openDialog());
$("version").addEventListener("click", () => closeMenus());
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
chooser.onBlank = () => toast("Blank mission. Set the takeoff point, then draw a shape with the tools over the map.");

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
    // a flight track saved on the phone is a CSV too, but not a mission: it goes to Past flights
    if (file.name.toLowerCase().endsWith(".csv")) {
      const text = new TextDecoder().decode(file.data);
      if (looksLikeFlightLog(text)) { await flights.add(file.name, text); return; }
    }
    const opened = readInteropFile(file) ?? await readOpened(file);
    if (opened.kind === "mission") {
      if (importOnly) { window.alert("That's a mission file. Use Open to open it."); return; }
      if (!confirmDiscard()) return;
      store.replace(opened.plan, file.name, false);
      syncElevationSource();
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

/** Save (and, with purpose "send", File › Send to phone): the same checks and review either way. */
async function save(kind: "mission" | "kml" | "kmz", purpose: "save" | "send" = "save"): Promise<void> {
  runCompute(); // make sure the route matches the plan right now
  if (computed.route.length === 0) { toast("There's nothing to save yet: the route is empty. Add a shape first.", 6000); return; }
  try {
    if (kind === "mission") {
      if (!store.plan.takeoff) { window.alert("Set a takeoff point before saving: every height in the file is measured from it.\n\nUse Set takeoff in the toolbar, then click where you'll launch."); return; }
      openSaveReview(purpose);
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
function openSaveReview(purpose: "save" | "send" = "save"): void {
  runCompute();
  const builtFrom = store.snapshot();
  const m = reviewModel(store.plan, computed, openedOriginal, baseName(store.plan), () => missionJson(store.plan, computed));
  saveReview.show(m, {
    purpose,
    onLocate: locate,
    onLaunchRelative: () => { planLaunchRelative(); openSaveReview(purpose); },
    onGroundMode: () => { planGroundMode(); openSaveReview(purpose); },
    onSave: purpose === "send" ? (file, name) => sendMission(file, name) : (file, name) => void (async () => {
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

/** File › Send to phone: runs the save review first (a blocked save blocks the send), then shares the reviewed file. */
function sendToPhone(): void {
  void save("mission", "send");
}

/** Sends the exact bytes Save would write: one code, a code series, the Wi-Fi link or a saved file (docs/MISSION_TRANSFER.md). */
function sendMission(file: MissionFileJson, name: string): void {
  const bytes = missionBytes(file);
  if (bytes.length > TRANSFER_MAX_BYTES) {
    window.alert(`This mission is ${formatBytes(bytes.length)}, too big to send to the phone (it takes up to ${formatBytes(TRANSFER_MAX_BYTES)}).\n\nUse File › Save as…, copy the file to the phone, then Open mission.`);
    return;
  }
  void sendDialog.open({ fileName: name, missionName: store.plan.name.trim() || name, spots: file.route.length, drone: droneSel.selectedOptions[0]?.textContent ?? undefined, data: bytes, onSaveFile: () => void save("mission") });
}

$("btn-new").addEventListener("click", newMission);
$("btn-open").addEventListener("click", () => void openFile());
$("btn-import").addEventListener("click", () => void importFile());
$("btn-save").addEventListener("click", () => void save("mission"));
$("btn-saveas").addEventListener("click", () => void save("mission"));
$("btn-send").addEventListener("click", sendToPhone);
$("btn-kml").addEventListener("click", () => void save("kml"));
$("btn-kmz").addEventListener("click", () => void save("kmz"));
const exportDeps = {
  plan: () => store.plan,
  computed: () => { runCompute(); return computed; },
  saveNative: (kind: "mission" | "kml" | "kmz") => save(kind),
  launchRelative: planLaunchRelative,
  toast,
};
$("exp-all").addEventListener("click", () => openExportDialog(exportDeps));
$("exp-aicheck").addEventListener("click", () => void (async () => {
  runCompute();
  if (computed.route.length === 0) { window.alert("There's nothing to check yet: the route is empty. Add a shape first."); return; }
  try {
    const name = await saveAiCheckPack(store.plan, computed);
    if (name) toast(`Saved ${name}. Give the whole zip to an AI assistant that can browse the web, with PROMPT.md as the message. Its answer is advice: check the site yourself.`, 9000);
  } catch (e) {
    window.alert((e as Error).message);
  }
})());
$("exp-litchi").addEventListener("click", () => openExportDialog(exportDeps, "litchi"));
$("exp-wpml").addEventListener("click", () => openExportDialog(exportDeps, "wpml"));
$("exp-djifly").addEventListener("click", () => openExportDialog(exportDeps, "djifly"));

// Edit menu and the undo/redo buttons.
$("btn-undo").addEventListener("click", () => store.undo());
$("btn-redo").addEventListener("click", () => store.redo());
$("edit-undo").addEventListener("click", () => store.undo());
$("edit-redo").addEventListener("click", () => store.redo());
$("edit-select-all").addEventListener("click", () => { if (!store.selectAllPoints()) toast("Select a spots path first: its spots can then be selected together."); });
$("edit-select-none").addEventListener("click", () => store.clearPoints());
$("edit-batch").addEventListener("click", () => {
  if (store.pointIds.length < 2) { toast("Select two or more spots first: Shift+click a range or Ctrl+click separate spots, on the map or in the spot list."); return; }
  setTab("pane-shape");
  requestAnimationFrame(() => $("batch-offsetAgl")?.focus());
});
$("edit-delete").addEventListener("click", () => deleteSelection());
window.planner?.onOpenFile((f) => void handleOpened(f));

// ------------------------------------------------------------------ zones, ground model (Mission tab extras)

extras.groundModel = () => {
  if (!groundModel) return null;
  const pts = [...(store.plan.takeoff ? [store.plan.takeoff] : []), ...computed.route];
  const outside = (computed.outsideGroundModel?.spots.length ?? 0) + (computed.outsideGroundModel?.takeoff ? 1 : 0);
  return { name: groundModel.name, pixelM: groundModel.pixelM, filled: groundModel.filled, minM: groundModel.minM, maxM: groundModel.maxM, crsLabel: groundModel.grid.crs.label, outside, total: pts.length };
};
extras.missingModelName = () => missingModel;
extras.onDrawZone = (zoneKind, shape) => { chooser.hide(); draw.start({ kind: "zone", zoneKind, shape, corners: [] }); };
extras.onShowZone = (z) => view.fitPoints(zoneRing(z, 16), 18);
draw.onZoneAdded = () => { setTab("pane-mission"); requestAnimationFrame(() => $("zones-block")?.scrollIntoView({ block: "nearest" })); };

/** A hidden file box for the pickers that read a file's bytes in the page (no main-process help needed). */
function pickLocal(accept: string): Promise<File | null> {
  return new Promise((resolve) => {
    const input = document.createElement("input");
    input.type = "file";
    input.accept = accept;
    input.addEventListener("change", () => resolve(input.files?.[0] ?? null), { once: true });
    input.addEventListener("cancel", () => resolve(null), { once: true });
    input.click();
  });
}

async function loadGroundModel(): Promise<void> {
  const f = await pickLocal(".tif,.tiff,.las,.laz");
  if (f) await useGroundModel({ name: f.name, data: new Uint8Array(await f.arrayBuffer()) });
}

/** The area to download for: the mission (takeoff and route, 200 m round), else the map view. */
function downloadArea(): { area: BBox | null; label: string } {
  const pts = [...(store.plan.takeoff ? [store.plan.takeoff] : []), ...computed.route];
  const m = bbox(pts, 200);
  if (m) return { area: validArea(m), label: "the mission, with 200 m round it" };
  const b = view.map.getBounds();
  return { area: validArea({ west: b.getWest(), south: b.getSouth(), east: b.getEast(), north: b.getNorth() }), label: "the map view" };
}

function downloadGroundModel(): void {
  const { area, label } = downloadArea();
  void openAreaDownloads({ title: "Download ground heights for this area", kinds: ["terrain", "lidar"], area, areaLabel: label, use: useGroundModel });
}

async function useGroundModel(f: { name: string; data: Uint8Array }): Promise<void> {
  toast(`Reading ${f.name}…`, 20000);
  try {
    const lidar = /\.la[sz]$/i.test(f.name);
    const grid = lidar
      ? groundGridFromCloud(await loadCloud(f.name, f.data, (x) => toast(`Reading ${f.name}… ${Math.round(x * 100)}%`, 20000), LIDAR_GROUND_MAX_POINTS))
      : await readGeoTiff(f.data);
    const model = new GroundModel(f.name, grid);
    if (!(model.filled > 0)) { window.alert(`${f.name} has no ground heights in it (every pixel is "no data").`); return; }
    groundModel = model;
    view.renderGroundModel(model.outline());
    store.change((p) => { p.settings.elevationSource = model.sourceLabel; }, "other");
    missingModel = null;
    const pts = [...(store.plan.takeoff ? [store.plan.takeoff] : []), ...computed.route];
    const any = pts.some((p) => model.covers(p));
    if (!pts.length) view.fitPoints(model.outline(4), 16);
    toast(pts.length && !any
      ? `Loaded ${f.name}, but it doesn't cover this mission: the online tiles are still used everywhere. Its edge is the dashed line on the map.`
      : `Loaded ${f.name}${lidar ? ` (its ground points, in ${model.pixelM} m cells)` : ""}. Its heights are used where it covers (dashed edge on the map), the online tiles elsewhere.`, 8000);
    runCompute();
  } catch (e) {
    window.alert(e instanceof GeoTiffError ? `Couldn't load ${f.name}:\n${e.message}` : `Couldn't load ${f.name}:\n${(e as Error).message || String(e)}`);
  }
}

function removeGroundModel(): void {
  if (!groundModel) return;
  groundModel = null;
  view.renderGroundModel(null);
  store.change((p) => { p.settings.elevationSource = ELEVATION_SOURCE; }, "other");
  toast("Ground model removed: the online ground tiles are used everywhere.");
}

async function importZoneOutline(): Promise<void> {
  const f = await pickLocal(".kml");
  if (!f) return;
  try {
    const result = importKml(await f.text(), new DOMParser());
    const outlines = result.items.filter((it) => it.type === "grid" && it.polygon.length >= 3);
    if (!outlines.length) { window.alert(`No outlines (polygons) found in ${f.name}. Lines and points can't be zones.`); return; }
    const zones = outlines.map((it) => polygonZone(it.name || "Imported zone", "noFly", it.type === "grid" ? it.polygon : []));
    store.change((p) => { p.zones = [...(p.zones ?? []), ...zones]; }, "file");
    setTab("pane-mission");
    view.fitPoints(zones.flatMap((z) => z.polygon ?? []), 17);
    toast(`Added ${zones.length} no-fly zone${zones.length === 1 ? "" : "s"} from ${f.name}. Change any to keep-in in the Mission tab.`, 7000);
  } catch (e) {
    window.alert(`Couldn't read ${f.name}:\n${(e as Error).message}`);
  }
}

async function loadPhoneRecord(): Promise<void> {
  const f = await pickLocal(".dsprogress,.progress,.txt");
  if (!f) return;
  const rec = f.size > 5_000_000 ? null : parsePhoneProgress(await f.text());
  if (!rec) { window.alert(`${f.name} isn't a progress record from the DroneSurvey app.`); return; }
  const n = computed.route.length;
  if (rec.total !== n) {
    window.alert(`${f.name} is for a mission with ${rec.total} spots ("${rec.name}"), but this plan has ${n}. Open the mission you sent to the phone, then load the record again.`);
    return;
  }
  setTab("pane-mission");
  extras.usePhoneRecord(rec);
  const same = rec.name.replace(/\.dsmission$/i, "") === (store.plan.name ?? "").trim();
  toast(same ? `Loaded the phone's progress for ${rec.name}.` : `Loaded the phone's progress for "${rec.name}". This plan is named "${store.plan.name}": check it's the same mission.`, 7000);
}

extras.onLoadPhoneRecord = () => void loadPhoneRecord();
extras.onLoadGroundModel = () => void loadGroundModel();
extras.onDownloadGroundModel = downloadGroundModel;
extras.onRemoveGroundModel = removeGroundModel;
extras.onImportZone = () => void importZoneOutline();
$("btn-ground").addEventListener("click", () => void loadGroundModel());
$("btn-ground-download").addEventListener("click", downloadGroundModel);

/** Its rings are level only when every spot is measured from the ground under it, so the mission has to do that. */
function addCloseup(name: string, r: Closeup): string | null {
  const s = store.plan.settings;
  if (store.plan.items.length && (!s.terrainFollow || s.heightMode === "obstacles")) return "The open mission doesn't measure heights above the ground, which this route needs. Start a new mission (File › New mission), then make the route again.";
  const it = newItem("waypoints", r.points[0], store.plan.drone) as WaypointsItem;
  Object.assign(it, { name, points: r.points, aglM: r.points[0].aglM, speedMps: 2, gimbalPitchDeg: 0 });
  chooser.hide();
  store.change((p) => { p.settings.terrainFollow = true; p.settings.heightMode = "ground"; p.items.push(it); }, "map");
  store.select(it.id);
  view.fitPoints(r.points);
  return null;
}

/** Models › Check for missed photos: the repair is a new, unsaved mission; the one that was open is left as it is on disk. */
function openRepair(p: typeof store.plan): boolean {
  if (!confirmDiscard()) return false;
  store.replace(p, null, true);
  openedOriginal = null;
  chooser.hide();
  view.fitPlan(store.plan);
  toast("This is a new mission with only the photos to take again. Look at the Checks tab: the legs between them are new.", 9000);
  return true;
}

// File › Models… (Woodlands phase 1): post-processing in its own window; the mission on the map is untouched.
const models = new ModelsWorkspace({ missionName: () => ($("doc-title").textContent ?? "").trim().replace(/^Untitled$/, ""), version: appVersion(), downloadArea,
  drone: () => store.plan.drone,
  groundFor: async (points) => { await terrain.cache.prefetch(points); return elevFn() ?? (() => null); },
  addCloseup,
  flown: () => { runCompute(); return { plan: store.plan, raw: computed.raw, route: computed.route }; },
  openRepair,
  markerArea: () => { const b = bbox(computed.route); return b ? { area: b, label: "the open mission's route" } : null; },
  showHints: (tags) => { view.setHintTags(tags); if (tags.length) { chooser.hide(); view.fitPoints(tags.map((t) => t.at)); } } });
(window as unknown as { __plannerModels: ModelsWorkspace }).__plannerModels = models;
$("btn-models").addEventListener("click", () => models.open());

// File › Past flights…: phone flight tracks against the signal estimate (docs/FLIGHT_IMPORT.md).
const flights = new FlightsPanel({
  // in the map area, not map-wrap, so it never covers the Height profile below the map
  view, host: $("map-area"), toast,
  pickCsv: () => (window.planner ? window.planner.openFile(["csv"]) : pickImportFile()),
  open3d: () => $("btn-flight3d").click(),
});
(window as unknown as { __plannerFlights: FlightsPanel }).__plannerFlights = flights;
$("btn-flights").addEventListener("click", () => (flights.visible ? flights.close() : flights.open()));

// ------------------------------------------------------------------ keyboard

window.addEventListener("keydown", (e) => {
  const ctrl = e.ctrlKey || e.metaKey;
  const k = e.key.toLowerCase();
  if (ctrl && e.shiftKey && k === "p") { e.preventDefault(); sendToPhone(); return; }
  if (ctrl && k === "s") { e.preventDefault(); void save("mission"); return; }
  if (ctrl && k === "o") { e.preventDefault(); void openFile(); return; }
  if (ctrl && k === "n") { e.preventDefault(); newMission(); return; }
  if (typingInField()) return;
  if (ctrl && k === "z" && !e.shiftKey) { e.preventDefault(); store.undo(); return; }
  if (ctrl && (k === "y" || (k === "z" && e.shiftKey))) { e.preventDefault(); store.redo(); return; }
  if (e.key === "Delete" && store.tool.kind === "none" && store.selectedItem) { e.preventDefault(); deleteSelection(); }
});

// Esc with a batch edit filled in: drop the preview without applying it (before Esc clears the selection).
window.addEventListener("keydown", (e) => {
  if (e.key === "Escape" && !saveReview.visible && !sendDialog.visible && !chooser.visible && panel.clearDraft()) { e.preventDefault(); e.stopImmediatePropagation(); }
}, true);

/** Delete key and Edit > Delete selected: the selected spots (one undo step), else the selected shape. */
function deleteSelection(): void {
  const it = store.selectedItem;
  if (!it) return;
  const pt = store.selection.point;
  if (it.type === "waypoints" && store.pointIds.length > 0) {
    store.deleteSelectedPoints(); // every selected point, one undo step
  } else if (it.type === "waypoints" && pt !== null) {
    store.change((p) => { const x = p.items.find((y) => y.id === it.id); if (x?.type === "waypoints") x.points.splice(pt, 1); }, "other");
  } else if (it.type === "inspection" && pt !== null && it.points.length > 1) {
    // One inspection spot (the shape keeps at least one).
    store.change((p) => { const x = p.items.find((y) => y.id === it.id); if (x?.type === "inspection") x.points.splice(pt, 1); }, "other");
    store.select(it.id, null);
  } else {
    panel.deleteItem(it);
  }
}

window.addEventListener("beforeunload", () => store.autosave());

// ------------------------------------------------------------------ start

syncElevationSource(); // a restored plan made with a ground model that isn't loaded now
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

// BEGIN DroneSurvey Flight Studio v1
{
  const flightButton=document.createElement("button");
  flightButton.id="btn-flight3d";
  flightButton.type="button";
  flightButton.className="big";
  flightButton.textContent="3D view";
  flightButton.title="Open Flight studio";
  $("btn-save").before(flightButton);
  flightButton.onclick=async()=>{
    flightButton.disabled=true;
    try{
      const {openStudio}=await import("./flight3d/studio");
      const {fromLocal,toLocal,bearingDeg}=await import("./core/geo");
      const {makeTree}=await import("./core/trees");
      const {makeMeasured}=await import("./core/measured");
      const {toStructures}=await import("./flight3d/structures");
      const {loadBuildings}=await import("./ui/buildings");
      const {compilePath,poseAt}=await import("./flight3d/path");
      const {canopyNear}=await import("./flight3d/trees");
      const {mercator,unMercator,eptCorridorFits,sweepRows}=await import("./core/ept");
      const {MAX_SURFACE_FETCHES,surfaceBox,surfacePadM,tileRange}=await import("./core/surfaceLoad");
      const {MAX_TILES_PER_PREFETCH}=await import("./core/elevation");
      const {MAX_BUILDINGS_SPAN_DEG}=await import("./core/osmObstacles");
      runCompute();
      const plan=store.plan;
      // Trees set in the 3D view change the plan while it's open; anything else means "reopen before adding".
      const shape=(p:typeof plan)=>JSON.stringify({...p,trees:undefined,measured:undefined});
      const snapshot=shape(plan);
      const center=view.map.getCenter();
      // With no takeoff, a past flight being looked at (File › Past flights) centres the view where its pilot stood.
      const pilotAt=flights.visible?flights.all[0]?.pilot:undefined;
      const home=plan.takeoff??pilotAt??{lat:center.lat,lon:center.lng};
      const label=home.lat.toFixed(5)+", "+home.lon.toFixed(5);
      if(!plan.takeoff&&!pilotAt&&!confirm("Use map centre "+label+" as takeoff when adding this draft?"))return;
      const growth=surfaceOptions(plan.settings).growthMPerYear??0;
      const year=new Date().getFullYear();
      const elev=elevFn()??(()=>null);
      const s=plan.settings, above=s.heightMode==="obstacles";
      // Its own lidar loader: tree heights load in the 3D view whatever the plan's height mode, without touching
      // the mission's heights or status. Only locations are sent (src/core/lidar.ts).
      let studio:{reload():void}|undefined;
      // canopy: also reads the USGS point clouds round the plan for measured trees (vegetation class, survey date).
      const treeLidar=new SurfaceLoader(()=>{
        // A point-cloud read across the area can still pass the server's limits: then read along the plan again.
        if(eptArea&&treeLidar.eptStatus==="failed"&&lastLoad){eptFailedKey=eptArea;loadAround(...lastLoad);return}
        // Overlapping lidar collections can need more downloads than the tile count shows: then trees round the plan.
        if(tilesArea&&treeLidar.status==="tooBig"&&lastLoad){tilesFailedKey=tilesArea;loadAround(...lastLoad);return}
        studio?.reload();
      },{canopy:true});
      const basePts=computed.route.map(p=>({lat:p.lat,lon:p.lon}));
      // Building outlines from OpenStreetMap, once per area (heights come from the lidar, or the map's tags).
      let footprints:import("./core/osmObstacles").Footprint[]=[],outlineKey="",outlineText="Loading building outlines from OpenStreetMap…";
      const outlines=(pts:LatLon[])=>{
        const key=JSON.stringify(bbox(pts,150));
        if(key===outlineKey)return;
        outlineKey=key;
        void loadBuildings(pts).then(r=>{
          if(key!==outlineKey)return;
          footprints=r.footprints;
          outlineText=r.error?r.error+" Only known obstacles are drawn.":`${r.footprints.length} building outlines from OpenStreetMap.`;
          studio?.reload();
        });
      };
      const treeMargin=Math.max(30,s.surfaceBufferM??0);
      let lastLoad:[import("./flight3d/path").Pose[],{x0:number;y0:number;x1:number;y1:number}|undefined]|null=null,eptArea="",eptFailedKey="",tilesArea="",tilesFailedKey="",areaNote="";
      /**
       * What loading a 3D view area takes, with the plan's points (pts) too, since each loader reads one box round both
       * (a moved area can sit away from the plan): its corners, lidar tile count, whether buildings and point clouds fit one read.
       */
      const areaPlan=(b:{x0:number;y0:number;x1:number;y1:number},pts:LatLon[])=>{
        const corners=[[b.x0,b.y0],[b.x1,b.y0],[b.x1,b.y1],[b.x0,b.y1]].map(([x,y])=>fromLocal(home,{x,y})),wide=[...pts,...corners];
        const count=tileRange(surfaceBox(wide,treeMargin)!).count,bb=bbox(wide,150)!;
        const pad=surfacePadM(treeMargin),rows=sweepRows(b,pad*1.8).map(q=>fromLocal(home,q));
        return {key:JSON.stringify(b),corners,wide,tiles:{count,ok:count<=MAX_SURFACE_FETCHES},
          buildingsOk:bb.east-bb.west<=MAX_BUILDINGS_SPAN_DEG&&bb.north-bb.south<=MAX_BUILDINGS_SPAN_DEG,
          // Ground tiles for plan and area together; past the limit the map's own ground loader would stop, so the area loads alone.
          groundOk:tileRange(bbox(wide,150)!,terrain.cache.zoom).count<=MAX_TILES_PER_PREFETCH,
          rows,rowsFit:eptCorridorFits([...pts,...rows],pad),
          away:!(b.x0<=0&&b.x1>=0&&b.y0<=0&&b.y1>=0)};
      };
      const planPts=(path:import("./flight3d/path").Pose[])=>[home,...basePts,...path.map(p=>fromLocal(home,p))];
      function loadAround(path:import("./flight3d/path").Pose[],area?:{x0:number;y0:number;x1:number;y1:number}){
        lastLoad=[path,area];
        const pts=planPts(path),a=area?areaPlan(area,pts):null;
        const wide=a?a.wide:pts;
        // The plan's own ground tiles are already in memory from the map, so a far area can load on its own.
        terrain.request(a&&!a.groundOk?a.corners:wide);
        surfaceLoader.request(pts,s.surfaceBufferM,above);
        // Each loader takes the whole area only where one load can: past its limit it stays round the plan.
        const across=a?[...pts,...a.rows]:pts,rows=a&&eptFailedKey!==a.key&&eptCorridorFits(across,surfacePadM(treeMargin))?across:pts;
        eptArea=rows!==pts?a!.key:"";
        const tilesWide=!!a&&a.tiles.ok&&tilesFailedKey!==a.key;
        tilesArea=tilesWide?a!.key:"";
        treeLidar.request(tilesWide?wide:pts,treeMargin,true,rows);
        outlines(a&&!a.buildingsOk?pts:wide);
        studioArea=a?.corners??[];
        if(a)obstacles.request([...planPoints(),...a.corners]);
        areaNote=!a?"":[!tilesWide&&"The area needs more lidar tiles than load at once, so tree heights are round the plan only.",
          rows===pts&&"Measured trees are read along the plan only; farther out they're guessed from the height map."].filter(Boolean).join(" ");
      }
      studio=openStudio({
        drone:plan.drone,label:"Home  /  "+label,
        base:computed.route.map((p,i,route)=>poseAt(home,p,p.altM,p.headingDeg??bearingDeg(route[i-1]??home,p),p.gimbalPitchDeg)),
        zones:(plan.zones??[]).map(z=>{
          const ring=zoneRing(z);
          return ring.length?[...ring,ring[0]].map(q=>poseAt(home,q,(elev(q)??elev(home)??0)-(elev(home)??0)+1,0,0)):[];
        }),
        sample:pSample,
        at:(x,y)=>fromLocal(home,{x,y}),
        refresh:loadAround,
        describeArea:area=>{
          const a=areaPlan(area,planPts(lastLoad?.[0]??[])),km=((area.x1-area.x0)/1000).toFixed(1).replace(/\.0$/,"");
          return [`Load ground, trees, buildings and power lines for ${km} × ${km} km ${a.away?"away from":"round"} the plan?`,
            a.tiles.ok?`That's about ${a.tiles.count.toLocaleString("en-US")} USGS lidar height tiles to download, plus building outlines and power lines.`
              :`That needs ${a.tiles.count.toLocaleString("en-US")} lidar height tiles, more than the ${MAX_SURFACE_FETCHES} that load at once, so tree heights stay round the plan.`,
            a.buildingsOk?"":"Building outlines stay round the plan: OpenStreetMap is asked for about 5 km across at most.",
            // Real reads of 1 × 1 km (Portland, Boulder, Asheville surveys, Dec 2026) took 230 to 370 MB.
            a.rowsFit?`Measured trees come from USGS lidar point clouds: about ${Math.round(((area.x1-area.x0)/1000)**2*300)} MB more, which can take several minutes on slower internet.`
              :"Measured trees from the lidar point clouds stay along the plan (one point-cloud read is about 2 km across at most); farther out, trees are guessed from the lidar height map and still count in every check.",
          ].filter(Boolean).join("\n\n");
        },
        structures:()=>{
          // Like the route check: loaded obstacles with the pilot's heights, then outlines; draws only near the plan.
          const loaded=withMeasured(obstacles.enabled?obstacles.obstacles:[],store.plan.measured);
          return toStructures(loaded,footprints,p=>toLocal(home,p),pSample,store.plan.settings.obstacleClearanceM??15);
        },
        structureStatus:()=>outlineText+(obstacles.enabled?"":" The known obstacle check is off, so power lines and towers aren't drawn."),
        setHeight:(st,h)=>{
          const m=makeMeasured(st.id,st.kind,st.name.replace(/, height set by you$/,""),h,st.geometry);
          if(m)store.change(p=>{p.measured=[...(p.measured??[]).filter(o=>o.id!==m.id),m]},"panel");
        },
        clearHeight:id=>store.change(p=>{p.measured=(p.measured??[]).filter(o=>o.id!==id);if(!p.measured.length)delete p.measured},"panel"),
        myTrees:()=>(store.plan.trees??[]).map(t=>{
          const q=toLocal(home,t),g=elev(t),origin=elev(home);
          const ground=g!=null&&origin!=null?g-origin:0;
          return {...q,ground,top:ground+t.heightM,heightM:t.heightM,crownM:t.crownM,src:null,growthM:0,mine:t.id};
        }),
        setTree:(x,y,h,crown,id)=>{
          const t=makeTree(fromLocal(home,{x,y}),h,crown,id);
          if(t)store.change(p=>{p.trees=[...(p.trees??[]).filter(o=>o.id!==t.id),t]},"panel");
        },
        removeTree:id=>store.change(p=>{p.trees=(p.trees??[]).filter(o=>o.id!==id);if(!p.trees.length)delete p.trees},"panel"),
        source:id=>treeLidar.model.sources.get(id),
        cloudTrees:()=>{
          const c=treeLidar.canopy,origin=elev(home);
          if(!c||origin==null)return {trees:[],height:()=>NaN};
          const trees=c.tops.flatMap(t=>{
            const p=unMercator((t.i+0.5)*c.size,(t.j+0.5)*c.size),g=elev(p);
            if(g==null)return [];
            const src=treeLidar.canopySources[t.src];
            // Same growth allowance as the height map; the height is drawn on the 3D view's own ground.
            const growthM=src?.year!=null?growth*Math.max(0,year-src.year):0;
            const ground=g-origin,heightM=t.heightM+growthM;
            return [{...toLocal(home,p),ground,top:ground+heightM,heightM,crownM:t.crownM,src:src?.id??null,growthM,fill:t.fill,
              kind:t.veg?"measured" as const:"lidarObject" as const,date:src?.date??(src?.year!=null?String(src.year):null)}];
          });
          return {trees,height:t=>{
            const m=(q=>mercator(q.lat,q.lon))(fromLocal(home,t));
            return canopyNear(c,Math.floor(m.x/c.size),Math.floor(m.y/c.size),t.crownM);
          }};
        },
        treeStatus:()=>[({
          idle:"",loading:"Loading USGS lidar tree heights…",ready:"Heights from USGS 3DEP lidar.",
          partial:"Some lidar tiles didn't load: those trees are missing. Press Refresh ground to try again.",
          none:"No USGS lidar covers this area (US only), so no trees are drawn. Click the ground to add trees you measured.",
          offline:(treeLidar.message||"Lidar couldn't be reached.")+" Click the ground to add trees you measured.",
          tooBig:treeLidar.message+" Trees are drawn only where lidar loaded.",
        })[treeLidar.status],({
          idle:"",loading:`Reading USGS lidar point clouds for measured trees… ${treeLidar.eptNodes} tiles read.`,
          ready:treeLidar.canopy?.tops.length?"":"The lidar point clouds here show no trees 3 m or taller.",
          none:"No USGS lidar point cloud covers this area, so every tree here is a guess.",
          failed:"The lidar point clouds didn't load in full, so no trees are marked measured"+(treeLidar.eptMessage?` (${treeLidar.eptMessage.replace(/\.$/,"")}).`:"."),
        })[treeLidar.eptStatus],areaNote].filter(Boolean).join(" "),
        marginM:above?s.surfaceClearanceM??10:s.obstacleClearanceM??15,
        reachM:above?s.surfaceBufferM??10:s.obstacleBufferM??30,
        onClose:()=>{treeLidar.request([],undefined,false);studioArea=[];studioReload=undefined},
        // What the low-clearance list reads (src/core/clearanceReview.ts). Looking only: it never changes the plan or its checks.
        review:()=>{
          const st=store.plan.settings;
          treeLidar.model.raises=surfaceLoader.model.raises; // what a camera check flight saw counts here too
          return {home,elev,model:treeLidar.model,surface:surfaceOptions(st),obstacles:knownObstacles(),obstacleBufferM:st.obstacleBufferM??30,plans:st.powerLinePlans,
            obstaclesUnknown:path=>{
              if(!obstacles.enabled)return "The known obstacle check is off, so they aren't in this list.";
              if(obstacles.status==="partial")return `${obstacles.missing.join(" and ")} couldn't be loaded, so some may be missing from this list.`;
              if(obstacles.status==="failed")return "They couldn't be loaded, so they aren't in this list.";
              if(obstacles.status==="tooBig")return "The plan covers too much ground to load them at once, so they aren't in this list.";
              if(obstacles.status!=="ready")return "They haven't loaded yet, so they may be missing from this list.";
              const b=bbox([...planPoints(),...studioArea],500);
              return b&&path.every(p=>p.lat>=b.south&&p.lat<=b.north&&p.lon>=b.west&&p.lon<=b.east)?null
                :"Part of this path is outside the area they're loaded for. Pick a wider area under Route, area and ground.";
            }};
        },
        flights:()=>flights.all,
        toLocal:p=>toLocal(home,p),
        onCompared:(ss,spots)=>flights.setComparison(ss,spots),
        apply:(path,_pins,speed)=>{
          if(snapshot!==shape(store.plan))throw Error("Plan changed. Reopen 3D before adding.");
          const id=crypto.randomUUID();
          const item=compilePath(plan,home,path,speed,elevFn()??(()=>null),id);
          const draft=structuredClone(store.plan);draft.takeoff=home;draft.items.push(item);
          const {route}=computeMission(draft,elevFn(),[],[],[],undefined,surfaceInfo());
          if(!route.length||route.length>2000||route.some(p=>!Number.isFinite(p.altM)||p.altM<5||p.altM>120))
            throw Error("Check the full route against the 2,000 spot and 5–120 m limits.");
          store.change(p=>{p.takeoff=home;p.items.push(item)},"panel");
          store.select(id);
          setTimeout(()=>void save("mission"),0);
        }
      });
      // Ground heights arriving after the view opened rebuild it, like the lidar and building loads do.
      studioReload=()=>studio?.reload();
      function pSample(x:number,y:number){
        const pt=fromLocal(home,{x,y}),origin=elev(home),g=elev(pt);
        if(origin==null||g==null)return {ground:null,top:null};
        const t=treeLidar.model.topAt(pt,g,growth,year);
        return {ground:g-origin,top:t?t.topM-origin:null,src:t?.sourceId??null,growth:t?.growthM??0};
      }
    }catch(e){window.alert("Could not open Flight studio. "+(e as Error).message)}
    finally{flightButton.disabled=false}
  };
}
// END DroneSurvey Flight Studio v1

// Keep the project alive when switching between the two views.
let atlasDialog: HTMLDialogElement | undefined;
$("btn-atlas").onclick = () => {
  if (!atlasDialog) {
    const host = document.createElement("dialog");
    host.style.cssText = "height:100vh;width:100vw;max-width:none;max-height:none;margin:0;padding:0;border:none;background:#0d171d";
    const frame = document.createElement("iframe");
    frame.title = "Field Atlas";
    frame.src = "./atlas.html";
    frame.style.cssText = "display:block;width:100%;height:100%;border:0";
    host.append(frame);
    document.body.append(host);
    window.addEventListener("message", e => {
      if (e.source === frame.contentWindow && e.data === "atlas-close") host.close();
    });
    atlasDialog = host;
  }
  atlasDialog.showModal();
};
