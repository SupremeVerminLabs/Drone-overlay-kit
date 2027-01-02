import { CanvasTexture, SRGBColorSpace, TextureLoader, type Texture } from "three";
import { LAYERS, layerUrl, QUICK_TILES, tileCover, type LayerKey } from "./layers";
import { askGoogleKey, googleKey } from "../ui/googleKey";
import type { Google3d } from "./google3d";
import type { LatLon } from "../core/types";
import "./studio.css";
import { mountReview } from "./review";
import type { ReviewData } from "../core/clearanceReview";
import { World, type Sample } from "./scene";
import { axis, advance, clamp, moved, smooth, turn, type Pose } from "./path";
import type { DroneKind } from "../core/types";
import { bareTop, clearanceOf, findTrees, mergeTrees, pathGap, shownAt, withMine, MAX_TREES_COUNTED, MAX_TREES_SHOWN, type Tree } from "./trees";
import { crownFromHeight } from "../core/trees";
import { SURFACE_STEP_M } from "../core/surface";
import { inside, notOnWires, structureGap, type Structure, type XY } from "./structures";
import { describe as measureLines, type P3, type Tool } from "../core/measure";
import { along, bestSpot, blocked, direction, groundAt, sightGrid, viewFrom, EYE_M, type Blocker, type SightGrid, type Spot } from "./sight";
import {
  DRONE_RANGE_M, modelFor, estimate, estimateFile, marginOf, parseModel, pilotNoiseOf, producersNear, qualityOf, sheet, sourcesFrom,
  type Band, type Cause, type Estimate, type Quality, type SignalModel,
} from "./signal";
import { calibrationFile, estimator, fullDbOf, knobsOf, modelWith, TUNE } from "./pastFlights";
import { calibrate, DEFAULT_FULL_DB, fit as fitOf, interferenceSpots, samples, type Calibration, type Sample as FlightSample, type Spot as FlightSpot } from "../core/flights/calibrate";
import { linkQuality, type FlightLog } from "../core/flights/log";
interface Options {
  label: string;
  drone: DroneKind;
  base: Pose[];
  seed?: Pose[];
  sample: Sample;
  /** Latitude and longitude of a local point; without it (demo terrain) there are no ground pictures. */
  at?: (x: number, y: number) => LatLon;
  zones?: Pose[][];
  /** Loads ground, trees and structures round the path, and across the whole chosen area (local metres) when given. */
  refresh?: (path: Pose[], area?: Box) => void;
  /** Plain words on what loading this area takes (downloads, limits), asked before a large one. */
  describeArea?: (area: Box) => string;
  apply: (path: Pose[], pins: Pose[], speed: number, gain: number) => void;
  /** The pilot's own trees, local metres. */
  myTrees?: () => Tree[];
  /** Saves a tree of the pilot's (id: replaces that one). */
  setTree?: (x: number, y: number, heightM: number, crownM: number, id?: string) => void;
  removeTree?: (id: string) => void;
  /** A surface source's words and year, by id. */
  source?: (id: string) => { label: string; year: number | null } | undefined;
  /** One line on how the tree heights are loading (or why they aren't). */
  treeStatus?: () => string;
  /**
   * Trees from a lidar point cloud (spot and height measured; kind "measured" where the survey classed vegetation), and
   * the point cloud's tallest canopy within a tree's crown (NaN where the point cloud doesn't cover it).
   */
  cloudTrees?: () => { trees: Tree[]; height(t: Tree): number };
  /** Crowns turn amber when the line passes less than this above them (metres). */
  marginM?: number;
  /** The line counts as passing a tree within this far of its crown (metres). */
  reachM?: number;
  onClose?: () => void;
  /** What the low-clearance list reads; without it (demo terrain) the section isn't shown. */
  review?: () => ReviewData;
  /** Buildings, power lines and towers to draw, local metres. */
  structures?: () => Structure[];
  /** One line on how building outlines are loading (or why they aren't). */
  structureStatus?: () => string;
  /** Saves the pilot's height for a structure; clearHeight goes back to the data's. */
  setHeight?: (s: Structure, heightM: number) => void;
  clearHeight?: (id: string) => void;
  /** Flights loaded in File › Past flights, and the local point of a latitude and longitude, to compare them here. */
  flights?: () => FlightLog[];
  toLocal?: (p: LatLon) => { x: number; y: number };
  /** The comparison, handed back so the map can colour the flights by it. */
  onCompared?: (ss: FlightSample[], spots: FlightSpot[]) => void;
}
type Box = { x0: number; y0: number; x1: number; y1: number };
/** Area sizes (metres across) asked about before loading: a few hundred lidar tiles and a wide building read. */
const ASK_AREA_M = 1000;
/** How far from home a moved area's middle may go: further, its downloads no longer load alongside the plan's. */
const MAX_MOVE_M = 5000;
const ft = (m: number) => Math.round(m * 3.28084);
/** The app flies at most this far above home. */
const MAX_ABOVE_HOME_M = 120;
/** Milliseconds from opening the 3D view to each first load, read by the CI smoke run (electron/smoke.ts). */
export interface LoadTimes { ground?: number; picture?: number; sharp?: number; trees?: number; buildings?: number }
export function openStudio(o: Options): { reload(): void } | undefined {
  const opened = performance.now(), loadTimes: LoadTimes = {};
  (window as unknown as { studioLoadTimes?: LoadTimes }).studioLoadTimes = loadTimes;
  const GOOGLE = "google3d";
  const mark = (k: keyof LoadTimes) => { loadTimes[k] ??= Math.round(performance.now() - opened); };
  if (document.getElementById("flight3d")) return;
  const demo = !!o.seed,
    d = document.createElement("dialog");
  d.id = "flight3d";
  d.innerHTML = `
  <header><svg width="32" height="32" viewBox="0 0 32 32" fill="none" stroke="#B6A593" stroke-width="2"><path d="M2 13 16 5l14 8-14 8zM2 19l14 8 14-8M16 21v6"/><circle cx="16" cy="13" r="2"/></svg>
  <b>Flight studio</b><small id="context3"></small><i></i><span id="pad3"></span><button id="help3">Controls</button><button id="close3" aria-label="Close studio">✕</button></header>
  <section><div id="stage3">
  <div class="tools3"><button id="overview3">Overview</button><button id="camera3">Camera</button><button id="fit3">Fit route</button></div>
  <div id="inset3">SIMULATED CAMERA</div><div id="mlabel3" hidden></div><div id="aim3" hidden>＋</div>
  <div id="guide3" hidden><b>Fly the virtual camera</b>
  <p>W / S &nbsp; Forward / back<br>A / D &nbsp; Strafe &nbsp; · &nbsp; R / F &nbsp; Rise / fall<br>Q / E &nbsp; Turn &nbsp; · &nbsp; ↑ / ↓ &nbsp; Tilt<br>Shift &nbsp; Fast travel &nbsp; · &nbsp; Space &nbsp; Pin</p>
  <b>Standard gamepad</b><p>Press a button, then release to activate.<br>Left stick &nbsp; Turn / altitude<br>Right stick &nbsp; Strafe / travel<br>LB / RB &nbsp; Tilt down / up &nbsp; · &nbsp; RT &nbsp; Fast<br>A &nbsp; Pin &nbsp; · &nbsp; B &nbsp; Undo &nbsp; · &nbsp; X &nbsp; Record &nbsp; · &nbsp; Y &nbsp; View</p>
  Drag to orbit, right-drag to pan, scroll to zoom toward the mouse. The view follows the drone as you fly. Click a tree, building, line or tower for its height. Double-click to add a pin there at your current height. Record samples travel and angle changes. Select a pin, adjust and press Update to revise it. Click the view to resume keyboard flight.</div>
  <div class="hud3"><small id="land3"></small><div id="read3"></div><div id="coords3"></div><span style="color:#d9c8b7">━ Smoothed</span>　<span style="color:#ffbf69">━ Pins</span>　<span style="color:#9bc3d5">━ Plan</span>　<span style="color:#ff9384">━ Zones</span>　<span style="color:#ff5fd2">━ Hidden from you</span><br><span style="color:#5fbf60">▲ Clear</span>　<span style="color:#ffc04a">▲ Close</span>　<span style="color:#ff5b4a">▲ Line below top</span>　<span style="color:#3f8f55">▲</span> Not near the line　<span style="color:#ffd07a">━ Camera view</span></div>
  </div>
  <aside><div class="tabs3" role="tablist"><button role="tab" id="tabflight3" aria-selected="true">Flight</button><button role="tab" id="tabsignal3" aria-selected="false">Signal range</button></div>
  <div id="panesignal3" role="tabpanel" hidden><small>SIGNAL RANGE · ESTIMATE</small>
  <p id="sigsum3"></p><p id="sigweak3"></p>
  <label for="sigh3">Sheet height above home<strong id="sighOut3"></strong></label><input id="sigh3" type="range" min="5" max="120" step="5" value="60">
  <label><input type="checkbox" checked id="sigsheet3"> Show where the link reaches at that height</label>
  <div class="row3"><label>Band <select id="sigband3"><option value="">Best of 2.4 and 5.8 GHz</option><option value="2.4">2.4 GHz only</option><option value="5.8">5.8 GHz only</option></select></label>
  <label>Rules <select id="sigregion3"><option value="FCC">FCC (US), ${DRONE_RANGE_M[o.drone].FCC / 1000} km</option><option value="CE">CE (Europe), ${DRONE_RANGE_M[o.drone].CE / 1000} km</option></select></label></div>
  <p class="hint3"><span style="color:#3fd17a">■ Good</span> 10 dB or more spare　<span style="color:#ffc04a">■ May drop</span>　<span style="color:#ff4a5b">■ Likely lost</span></p>
  <small>INTERFERENCE NEAR THE PATH</small><div id="sigsrc3"></div>
  <p class="hint3"><span style="color:#c38bff">◆ Radio or cell tower</span>　<span style="color:#ff8a3d">◆ Power line</span>　<span style="color:#4dc3ff">◆ Busy area (wifi)</span></p>
  <div class="row3"><button id="sigsave3">Save estimate…</button><button id="sigopen3">Open calibration…</button><button id="sigreset3" hidden>Default model</button></div>
  <p id="sigmodel3" class="hint3"></p>
  <details class="sec3" data-sec="flights" open><summary>Past flights · real against estimate</summary><p id="flsum3"></p>
  <div class="row3"><button id="flcompare3">Compare past flights</button><button id="fltune3" hidden>Tune to them</button><button id="flsave3" hidden>Save calibration…</button></div>
  <p id="flres3"></p><div id="flspots3"></div></details>
  <details class="more3"><summary>How the estimate works</summary><p class="hint3">An estimate, not a measurement. Free space is scaled so DJI's published range (unobstructed, no interference) is the edge, then it takes off what the ground, buildings and towers block (knife-edge diffraction), the trees (over or through the crowns, whichever loses less) and a rough guess at interference: buildings stand in for wifi, and radio towers and power lines are from the map. It doesn't know about other drones, your phone or local wifi, and a calibration from your flights makes it better.</p></details></div>
  <div id="paneflight3" role="tabpanel"><details name="fsec3" class="sec3 first3" data-sec="flight" open><summary>Virtual flight</summary><div class="row3"><button class="primary3" id="pin3">＋ Drop pin</button><button id="rec3">● Record</button></div>
  <div id="adjust3"></div>
  <label><input type="checkbox" id="photo3"> Take photo at pin</label>
  <div class="row3"><b id="count3"></b><i></i><button id="undo3">Undo</button><button id="clear3">Clear</button></div>
  <div id="list3"></div>
  <div class="row3"><button id="update3">Update pin</button><button id="delete3">Delete</button></div>
  </details><details name="fsec3" class="sec3" data-sec="ground" open><summary>Route, area and ground</summary><div id="path3"></div>
  <label id="arearow3">Area <select id="area3"><option value="0">Round the plan</option><option value="1000">1 × 1 km</option><option value="2000">2 × 2 km</option><option value="3000">3 × 3 km</option></select></label>
  <div class="row3" id="moverow3" hidden><button id="move3">Move area</button><button id="moveback3" hidden>Back round the plan</button></div>
  <label id="layerrow3">Ground picture <select id="layer3"><option value="">Plain</option></select></label>
  <div class="row3"><button id="refresh3">Refresh ground</button><label><input type="checkbox" checked id="trees3"> Trees</label><label><input type="checkbox" checked id="built3"> Buildings and lines</label></div></details>
  <details name="fsec3" class="sec3" id="treeinfo3" data-sec="heights" open><summary>Heights</summary><p id="treestat3"></p><p id="builtstat3"></p><div id="treeconf3"></div><p class="hint3">Click a tree, building, power line or tower to see its height and how far above it the line passes, and to set its height by hand. Click open ground to add a tree.</p><details class="more3"><summary>What the colours mean</summary><p class="hint3">Brown trunks: measured, from lidar point clouds the survey classed as trees, always shown. Grey trunks: guessed from 3 m+ bumps in the lidar height map, which can also be bushes, poles, walls or wires. Tan trunks: measured lidar tops the survey doesn't name. The slider only changes what's drawn: line of sight, signal range and the clearance check count every tree, shown or not, and the route check always uses every lidar height.</p><p class="hint3">Pink see-through boxes are power line keep-out bubbles: public data can't tell how high the wires hang, so each reaches the ground and stretches past the wires for wind swing, GPS error and compass trouble.</p></details></details>
  <div id="tree3" hidden></div>
  <details name="fsec3" class="sec3" id="sight3" data-sec="sight" open><summary>Line of sight</summary><p id="sightstat3"></p><p id="spot3"></p>
  <div class="row3"><button id="spotgo3" hidden>Look from there</button><button id="spothome3" hidden>Back to launch</button></div>
  <details class="more3"><summary>What it counts</summary><p class="hint3">Counts the ground, trees (crowns as solid), buildings and towers drawn here, with your heights where you set them. Power line wires are too thin to hide the drone, so they aren't counted. Eyes ${EYE_M} m above the ground.</p></details></details>
  <details name="fsec3" class="sec3" id="review3" data-sec="review" open><summary>Low clearance</summary></details>
  <details name="fsec3" class="sec3" id="measure3" data-sec="measure" open><summary>Measure</summary><div class="row3"><button data-tool="distance">Distance</button><button data-tool="height">Height</button><button data-tool="area">Area</button><button data-tool="volume">Pile volume</button></div>
  <p class="hint3" id="mhint3"></p><div id="mresult3" role="status"></div>
  <div class="row3"><button id="mfinish3">Finish</button><button id="mundo3">Undo point</button><button id="mclear3">Clear</button></div></details>
  </div><div id="message3" role="status"></div>
  </aside></section>
  <footer><button id="play3">▶ Play</button><select aria-label="Playback rate" id="rate3"><option>1×</option><option selected>4×</option><option>12×</option></select><input type="range" aria-label="Path time" id="time3" min="0" max="1000" value="0"><span id="stat3"></span><button id="export3" class="primary3">${demo ? "Export rehearsal" : "Add & review export"} ↗</button></footer>`;
  document.body.append(d);
  d.showModal();
  const el = (id: string) => d.querySelector<HTMLElement>("#" + id + "3")!;
  const field = (id: string) => el(id) as HTMLInputElement;
  const disable = (id: string, off: boolean) => ((el(id) as HTMLButtonElement).disabled = off);
  const note = (s: string) => (el("message").textContent = s);
  el("context").textContent = o.label;
  // The Flight tab shows one section at a time (Vermin, Jan 1: no scrolling to see a single module); opening another
  // folds the last. The one open last time opens again. Other folded sections stay folded the next time.
  const openSec = localStorage.getItem("flight3d.open") ?? "flight";
  for (const sec of d.querySelectorAll<HTMLDetailsElement>("details[data-sec]")) {
    if (sec.getAttribute("name") === "fsec3") {
      sec.open = sec.dataset.sec === openSec;
      sec.addEventListener("toggle", () => { if (sec.open) localStorage.setItem("flight3d.open", sec.dataset.sec!); });
      continue;
    }
    const key = "flight3d.fold." + sec.dataset.sec;
    if (localStorage.getItem(key) === "1") sec.open = false;
    sec.addEventListener("toggle", () => localStorage.setItem(key, sec.open ? "0" : "1"));
  }
  if (![...d.querySelectorAll<HTMLDetailsElement>('details[name="fsec3"]')].some((x) => x.open)) d.querySelector<HTMLDetailsElement>('details[name="fsec3"]')!.open = true;
  const stage = el("stage");
  stage.tabIndex = -1;
  let world: World;
  try {
    world = new World(stage, o.drone);
    (window as unknown as { studioLookAtHouses?: () => unknown }).studioLookAtHouses = () => world.lookAtHouses();
  } catch (e) {
    d.remove();
    throw e;
  }
  let pins: Pose[] = o.seed?.map((p) => ({ ...p })) ?? [],
    active = pins.length - 1,
    pose: Pose = { ...(pins[active] ?? o.base.at(-1) ?? { x: 0, y: 0, h: 55, yaw: 0, pitch: -30 }) },
    curve: Pose[] = [],
    track: Pose[] = [],
    times: number[] = [],
    duration = 0,
    t = 0,
    gain = 0.8,
    speed = 2.5,
    playing = false,
    fpv = false,
    recording = false,
    dirty = false,
    frame = 0;
  const keys = new Set<string>(),
    history: Pose[][] = [];
  const text = (id: string, s: string) => (el(id).textContent = s);
  const slider = (
    group: string,
    id: string,
    name: string,
    min: number,
    max: number,
    step: number,
    v: number,
    unit: string,
    change: (n: number) => void,
  ) => {
    el(group).insertAdjacentHTML(
      "beforeend",
      `<label for="${id}3">${name}<strong id="${id}Out3"></strong></label><input id="${id}3" type="range" min="${min}" max="${max}" step="${step}" value="${v}">`,
    );
    field(id).oninput = () => {
      const n = +field(id).value;
      text(id + "Out", n + unit);
      change(n);
    };
    text(id + "Out", v + unit);
  };
  function hud() {
    for (const k of ["h", "yaw", "pitch"] as const) {
      const v = pose[k].toFixed(1);
      field(k).value = v;
      text(k + "Out", v + (k === "h" ? " m" : "°"));
    }
    const sample = o.sample(pose.x, pose.y);
    const margin = sample.top ?? sample.ground;
    text(
      "coords",
      `E ${pose.x.toFixed(1)}　N ${pose.y.toFixed(1)} m　·　${margin == null ? "No height data" : (pose.h - margin).toFixed(1) + " m over " + (sample.top != null ? "surface" : "ground")}`,
    );
    el("coords").style.color = margin != null && pose.h <= margin ? "#ff8875" : "#C7CBCC";
    const eye = eyeAt();
    const by = eye && grid ? blocked(grid, eye, pose) : null;
    if (by) el("coords").append(`　·　Hidden from you by ${BY[by]}`);
    const pilot = signalOn && grid && cached ? controller() : null;
    if (pilot && grid && cached) {
      const m = marginOf(estimate(model, grid, cached.src, pilot, pose, cached.noise), band());
      el("coords").append(`　·　Link ${QUALITY[qualityOf(model, m)]} (${dB(m)})`);
    }
    text(
      "read",
      `${pose.h.toFixed(1)} m ↑　${Math.round(pose.yaw) % 360}° HDG　${Math.round(pose.pitch)}° TILT`,
    );
    world.dirty = true;
  }
  for (const k of ["h", "yaw", "pitch"] as const) {
    slider(
      "adjust",
      k,
      { h: "Height above home", yaw: "Heading", pitch: "Camera tilt" }[k],
      k === "h" ? 5 : k === "yaw" ? 0 : -90,
      k === "h" ? 120 : k === "yaw" ? 359.9 : 0,
      0.1,
      pose[k],
      "",
      (n) => {
        pause();
        pose = { ...pose, [k]: n };
        hud();
      },
    );
  }
  slider("path", "gain", "Smoothing", 0, 100, 1, 80, "%", (n) => {
    gain = n / 100;
    rebuild();
  });
  slider("path", "speed", "Mission speed", 0.5, 3, 0.1, speed, " m/s", (n) => {
    speed = n;
    rebuild();
  });
  let shown = "",
    google: Google3d | undefined,
    googleWait = false;
  const credits = document.createElement("div");
  credits.className = "gcredit3";
  credits.hidden = true;
  stage.append(credits);
  /** Google Photorealistic 3D Tiles in place of the terrain and its picture, with the pilot's own key. */
  async function showGoogle() {
    if (google || googleWait || !o.at) return;
    googleWait = true;
    try {
      const key = googleKey() || (await askGoogleKey());
      if (!key || !d.isConnected) {
        if (d.isConnected) {
          field("layer").value = "aerial";
          field("layer").dispatchEvent(new Event("change"));
        }
        return;
      }
      note("Loading Google 3D…");
      const { Google3d } = await import("./google3d");
      if (!d.isConnected || field("layer").value !== GOOGLE) return;
      shown = "";
      world.drape(null);
      let told = 0;
      google = new Google3d(o.at(0, 0), key, () => {
        world.dirty = true;
        mark("picture");
        const now = performance.now();
        if (now - told > 1000) (told = now), (credits.textContent = "Google · " + (google?.credits() ?? ""));
      }, (why) => note(why));
      world.tiles = google;
      world.scene.add(google.group);
      world.land.visible = world.grid.visible = false;
      credits.textContent = "Google";
      credits.hidden = false;
      // Google's mesh already has the houses and trees: the drawn ones would sit on top of them. Both tick back on.
      for (const f of ["trees", "built"]) if (field(f).checked) (field(f).checked = false), field(f).dispatchEvent(new Event("change"));
      note("Google 3D is for looking only: line of sight, tree heights and the route checks still use USGS lidar and OpenStreetMap.");
      world.dirty = true;
    } finally {
      googleWait = false;
    }
  }
  function hideGoogle() {
    if (!google) return;
    google.dispose();
    google = world.tiles = undefined;
    world.land.visible = world.grid.visible = true;
    credits.hidden = true;
    for (const f of ["trees", "built"]) if (!field(f).checked) (field(f).checked = true), field(f).dispatchEvent(new Event("change"));
    note("");
    world.dirty = true;
  }
  /**
   * Loads the chosen ground picture for the terrain's current box, once per box and choice. A large aerial photo takes
   * USGS a while to draw, so a small one comes first and the sharp one replaces it.
   */
  function picture() {
    const key = field("layer").value as LayerKey | typeof GOOGLE | "";
    if (key === GOOGLE) return void showGoogle();
    hideGoogle();
    const b = world.extent();
    const sw = o.at?.(b.x0, b.y0), ne = o.at?.(b.x1, b.y1);
    const url = key && sw && ne ? layerUrl(key, sw, ne) : "";
    if (url === shown) return;
    shown = url;
    world.drape(null);
    if (!key || !url || !sw || !ne) return;
    note("Loading ground picture…");
    const done = key.startsWith("lidar") ? "USGS 3DEP bare-earth shading: trees and roofs removed. US only." : "";
    let sharp = false;
    const lay = (tex: Texture, best: boolean) => {
      if (url !== shown || !d.isConnected || (sharp && !best)) return tex.dispose();
      sharp ||= best;
      tex.colorSpace = SRGBColorSpace;
      tex.anisotropy = 8;
      world.drape(tex, key === "aerial");
      mark("picture");
      if (best) mark("sharp");
      note(best ? done : "Sharper photo loading…");
    };
    new TextureLoader().load(url, (tex) => lay(tex, true), undefined, () => {
      if (url !== shown) return;
      if (world.hasPicture) return note("The sharper photo didn't load, so this one is less detailed. Press Refresh ground to try again.");
      shown = "";
      note("That ground picture didn't load (no internet, or no cover here). Pick it again to retry.");
    });
    if (key === "aerial") void quickAerial(sw, ne).then((tex) => tex && lay(tex, false));
  }
  /** USGS's ready-made imagery tiles stitched into one picture of the box: blurrier than NAIP, but there in a moment. */
  async function quickAerial(sw: LatLon, ne: LatLon): Promise<Texture | null> {
    const c = tileCover(sw, ne), canvas = document.createElement("canvas"), g = canvas.getContext("2d");
    canvas.width = Math.max(1, Math.round(c.crop.width));
    canvas.height = Math.max(1, Math.round(c.crop.height));
    if (!g) return null;
    const jobs: Promise<boolean>[] = [];
    for (let x = c.x0; x <= c.x1; x++)
      for (let y = c.y0; y <= c.y1; y++) {
        const img = new Image();
        img.crossOrigin = "anonymous";
        img.src = QUICK_TILES(c.z, x, y);
        jobs.push(img.decode().then(() => (g.drawImage(img, (x - c.x0) * 256 - c.crop.left, (y - c.y0) * 256 - c.crop.top), true), () => false));
      }
    return (await Promise.all(jobs)).some(Boolean) ? new CanvasTexture(canvas) : null;
  }
  let found: Tree[] = [];
  // Least confidence a guessed tree needs to be shown (and counted). Low by default: hiding a real tree is the risk.
  const CONF_KEY = "flight3d.treeConfidence";
  let least = Math.min(100, Math.max(0, Number(localStorage.getItem(CONF_KEY) ?? 25) || 0));
  slider("treeconf", "conf", "Show guessed trees at least this sure ", 0, 100, 5, least, "%", (n) => {
    least = n;
    localStorage.setItem(CONF_KEY, String(n));
    replant();
  });
  function ground() {
    const info = world.build(o.sample);
    const b = world.extent();
    const built = o.structures?.() ?? [];
    const roofs = built.filter((s) => s.shape === "polygon").map((s) => s.pts);
    // Roofs read as tall points in the lidar: a "tree" inside a building outline is the building.
    // Wires and towers read as tall points too: a "tree" in a power line's corridor or at a tower is the line itself
    // (drawing only; the surface heights and route checks still use all of the lidar).
    // Outlines bucketed by 50 m cell, so a large area's many trees each test only the few roofs near them.
    const CELL = 50, near = new Map<string, XY[][]>();
    for (const r of roofs) {
      const xs = r.map((p) => p.x), ys = r.map((p) => p.y);
      for (let i = Math.floor(Math.min(...xs) / CELL); i <= Math.floor(Math.max(...xs) / CELL); i++)
        for (let j = Math.floor(Math.min(...ys) / CELL); j <= Math.floor(Math.max(...ys) / CELL); j++) {
          const k = `${i},${j}`;
          near.get(k)?.push(r) ?? near.set(k, [r]);
        }
    }
    const notRoof = (t: Tree) => !near.get(`${Math.floor(t.x / CELL)},${Math.floor(t.y / CELL)}`)?.some((r) => inside(t, r));
    // Never coarser than 3/4 of the lidar height map's 4 m cells, so a large area still reads every cell for treetops.
    const guesses = notOnWires(findTrees(o.sample, b, Math.max(2, Math.min(SURFACE_STEP_M * 0.75, (b.x1 - b.x0) / 300))).filter(notRoof), built);
    // Point-cloud trees the survey classed as vegetation stay even under a line or over a roof edge: they're measured.
    const cloud = o.cloudTrees?.() ?? { trees: [], height: () => NaN };
    const inBox = (t: Tree) => t.x >= b.x0 && t.x <= b.x1 && t.y >= b.y0 && t.y <= b.y1;
    const tops = cloud.trees.filter(inBox), objects = notOnWires(tops.filter((t) => t.kind !== "measured" && notRoof(t)), built);
    found = mergeTrees([...tops.filter((t) => t.kind === "measured"), ...objects], guesses, cloud.height);
    world.raise(built);
    if (info.coverage > 0) mark("ground");
    if (found.length) mark("trees");
    if (built.some((s) => s.shape === "polygon")) mark("buildings");
    text("builtstat", o.structureStatus?.() ?? "");
    hud();
    landInfo = `${demo ? "SYNTHETIC" : "GROUND"} · ${info.coverage}% GRID`;
    replant();
    picture();
  }
  let landInfo = "",
    capped = false;
  /** Every tree, hidden or not: line of sight, signal range and the clearance check count all of them. */
  let allTrees: Tree[] = [];
  let treeLine = "";
  /**
   * The found trees at the confidence setting with the pilot's own on top, coloured against the current line. The
   * setting only changes what's drawn, so a real tree scored low can never make the line look clear or in view.
   */
  function replant() {
    const shown = shownAt(found, least / 100), mine = o.myTrees?.() ?? [];
    allTrees = withMine(found, mine);
    // A large area can find more trees than draw smoothly: the tallest are drawn, and every one still counts.
    capped = shown.length > MAX_TREES_SHOWN;
    world.plant(withMine(capped ? [...shown].sort((a, b) => b.heightM - a.heightM).slice(0, MAX_TREES_SHOWN) : shown, mine));
    const n = (k: Tree["kind"], list: Tree[]) => list.filter((t) => (t.kind ?? "guess") === k).length;
    text("land", `${landInfo} · ${shown.length ? shown.length + " TREES" : "NO TREE HEIGHTS"}`);
    const parts = [
      n("measured", found) && `${n("measured", found)} measured`,
      n("lidarObject", found) && `${n("lidarObject", shown)} of ${n("lidarObject", found)} lidar tops of unknown kind`,
      n("guess", found) && `${n("guess", shown)} of ${n("guess", found)} guessed`,
    ].filter(Boolean);
    treeLine = [o.treeStatus?.(), parts.length ? `Trees shown: ${parts.join(", ")}.` : found.length ? "" : "No tree heights here.",
      capped && `Only the tallest ${MAX_TREES_SHOWN.toLocaleString("en-US")} of ${shown.length.toLocaleString("en-US")} are drawn; the rest still count.`,
      found.length >= MAX_TREES_COUNTED && `That's the most one view counts (tallest first), so some shorter trees aren't in line of sight or signal here; pick a smaller area for those. The route check still uses every lidar height.`].filter(Boolean).join(" ");
    regrid();
    shadeTrees();
  }
  // ---- Line of sight from where the pilot stands (launch unless they look from the suggested spot) ----
  const SEARCH_M = 150;
  const BY: Record<Blocker, string> = { hill: "the ground", tree: "trees", building: "buildings", tower: "towers" };
  let grid: SightGrid | null = null,
    stand = { x: 0, y: 0 },
    spot: Spot | null = null,
    searching = 0;
  /** One height grid over the terrain box and the search area round launch, from the ground, trees and structures. */
  function regrid() {
    const b = world.extent(),
      box = { x0: Math.min(b.x0, -SEARCH_M - 10), y0: Math.min(b.y0, -SEARCH_M - 10), x1: Math.max(b.x1, SEARCH_M + 10), y1: Math.max(b.y1, SEARCH_M + 10) };
    grid = sightGrid(o.sample, box, Math.max(2, (box.x1 - box.x0) / 400), allTrees, world.structures);
  }
  function eyeAt() {
    const g = grid && groundAt(grid, stand.x, stand.y);
    return g == null ? null : { ...stand, h: g + EYE_M };
  }
  function sight() {
    clearTimeout(searching);
    const eye = eyeAt(),
      path = line();
    const atLaunch = !stand.x && !stand.y,
      from = atLaunch ? "launch" : "the suggested spot";
    el("spothome").hidden = atLaunch;
    el("spotgo").hidden = true;
    text("spot", "");
    if (!grid || !path.length) {
      world.drawSight([], null, null);
      return text("sightstat", "");
    }
    if (!eye) {
      world.drawSight([], null, null);
      return text("sightstat", `No ground height where you stand yet, so line of sight from ${from} can't be worked out.`);
    }
    const lengthM = along(path, 1e9).at(-1)?.d ?? 0;
    const v = viewFrom(grid, eye, along(path, Math.max(5, lengthM / 600)));
    const pct = Math.round(v.share * 100);
    if (!v.hidden.length) text("sightstat", `From ${from} you can see the whole flight.`);
    else {
      const longest = v.hidden.reduce((a, b) => (b.to - b.from > a.to - a.from ? b : a));
      const kinds = [...new Set(v.hidden.map((h) => BY[h.by]))].join(" and ");
      text("sightstat", `From ${from}, ${pct}% of the flight is in view. It goes out of sight in ${v.hidden.length} place${v.hidden.length === 1 ? "" : "s"}, behind ${kinds}; the longest is ${Math.round(longest.to - longest.from)} m. Shaded pink on the line.`);
    }
    world.drawSight(v.hidden.map((h) => h.pts), eye, spot && (spot.x !== stand.x || spot.y !== stand.y) ? { x: spot.x, y: spot.y, h: spot.ground + EYE_M } : null);
    // Looking for a better spot takes a moment, so wait until the line stops changing.
    searching = window.setTimeout(() => {
      if (!grid) return;
      // Search on a coarser line, then give both figures on the same fine line as the summary above.
      const fine = along(path, Math.max(5, lengthM / 600)),
        share = (x: number, y: number) => viewFrom(grid!, { x, y, h: (groundAt(grid!, x, y) ?? 0) + EYE_M }, fine).share;
      const found = bestSpot(grid, { x: 0, y: 0 }, along(path, Math.max(10, lengthM / 150)), SEARCH_M, 10);
      const launch = share(0, 0);
      if (found) found.share = share(found.x, found.y);
      spot = found && found.share > launch + 0.02 ? found : null;
      if (!spot) {
        text("spot", v.hidden.length ? `Nowhere within ${SEARCH_M} m of launch sees more of it.` : "");
      } else {
        const where = o.at ? ` (${o.at(spot.x, spot.y).lat.toFixed(5)}, ${o.at(spot.x, spot.y).lon.toFixed(5)})` : "";
        const here = spot.x === stand.x && spot.y === stand.y;
        const pctAt = `${Math.round(spot.share * 100)}% of the flight`;
        text("spot", here
          ? `You're looking from the spot ${direction(spot.x, spot.y)} of launch${where}, which sees ${pctAt} (${Math.round(launch * 100)}% from launch). Check you can stand there and keep the drone in view.`
          : `A better spot ${direction(spot.x, spot.y)} of launch${where} sees ${pctAt}, against ${Math.round(launch * 100)}% from launch. It has a green post. Check you can stand there and keep the drone in view.`);
        el("spotgo").hidden = here;
      }
      world.drawSight(v.hidden.map((h) => h.pts), eye, spot && (spot.x !== stand.x || spot.y !== stand.y) ? { x: spot.x, y: spot.y, h: spot.ground + EYE_M } : null);
    }, 400);
  }
  // ---- Signal range: how much of the radio link is left, along the line and on a level sheet ----
  let modelNote = "Using the calibration you opened.",
    fullDb = DEFAULT_FULL_DB;
  const builtIn = modelFor(o.drone);
  let model: SignalModel = builtIn,
    signalOn = false,
    working = 0,
    pathRows: Array<{ p: ReturnType<typeof along>[number]; e: Estimate }> = [],
    cached: { src: ReturnType<typeof sourcesFrom>; noise: ReturnType<typeof pilotNoiseOf> } | null = null;
  const QUALITY: Record<Quality, string> = { good: "good", weak: "may drop", lost: "likely lost" };
  const CAUSE: Record<Cause, string> = { distance: "distance", hill: "the ground", building: "buildings", tower: "towers", tree: "trees", interference: "interference" };
  const band = () => (field("sigband").value || undefined) as Band | undefined;
  const controller = () => {
    const g = grid && groundAt(grid, stand.x, stand.y);
    return g == null ? null : { ...stand, h: g + model.controllerM };
  };
  const dB = (v: number) => (v >= 0 ? `${Math.round(v)} dB spare` : `${Math.round(-v)} dB short`);
  function signal() {
    clearTimeout(working);
    if (!signalOn) {
      cached = null;
      return world.drawSignal(null, () => "good", [], []);
    }
    working = window.setTimeout(signalNow, 250);
  }
  function signalNow() {
    const pilot = controller(), path = line();
    if (!grid || !pilot) {
      world.drawSignal(null, () => "good", [], []);
      pathRows = [];
      return text("sigsum", grid ? "No ground height where you stand yet, so the link can't be estimated." : "");
    }
    const src = sourcesFrom(world.structures), noise = pilotNoiseOf(model, src, pilot), b = band();
    cached = { src, noise };
    const lengthM = along(path, 1e9).at(-1)?.d ?? 0;
    const pts = path.length ? along(path, Math.max(5, lengthM / 400)) : [];
    pathRows = pts.map((p) => ({ p, e: estimate(model, grid!, src, pilot, p, noise) }));
    const q = (r: (typeof pathRows)[number]) => qualityOf(model, marginOf(r.e, b));
    // The line by quality, in runs; each run starts where the last ended so the colours meet.
    const runs: Array<{ pts: Array<{ x: number; y: number; h: number }>; q: Quality }> = [];
    pathRows.forEach((r, i) => {
      const k = q(r), last = runs.at(-1);
      if (last && last.q === k) last.pts.push(r.p);
      else runs.push({ q: k, pts: i ? [pathRows[i - 1].p, r.p] : [r.p] });
    });
    const from = !stand.x && !stand.y ? "launch" : "the suggested spot";
    if (pathRows.length) {
      const share = (k: Quality) => Math.round((pathRows.filter((r) => q(r) === k).length / pathRows.length) * 100);
      const worst = pathRows.reduce((a, r) => (marginOf(r.e, b) < marginOf(a.e, b) ? r : a));
      const wb = b ?? worst.e.best, w = worst.e.bands[wb];
      text("sigsum", `From ${from}, the link should be good for ${share("good")}% of the flight, may drop for ${share("weak")}% and is likely lost for ${share("lost")}%.`);
      text("sigweak", `Weakest ${Math.round(worst.p.d)} m along, ${Math.round(worst.e.distM)} m from you: ${dB(w.marginDb)} on ${wb} GHz (${QUALITY[q(worst)]}), mostly from ${CAUSE[w.cause]}.`);
    } else {
      text("sigsum", `The sheet shows where the link should reach from ${from}.`);
      text("sigweak", "");
    }
    const near = producersNear(model, src, pts);
    const list = el("sigsrc");
    list.replaceChildren();
    for (const p of near.slice(0, 8)) {
      const li = document.createElement("p");
      li.textContent = p.kind === "wifi" ? `${p.name}, ${Math.round(p.atM)} m along` : `${p.name}, ${Math.round(p.nearestM)} m from the path at ${Math.round(p.atM)} m along`;
      list.append(li);
    }
    if (!near.length) list.textContent = world.structures.length ? "None found near the path in the map data." : "No map data drawn yet (buildings, towers, power lines).";
    else if (near.length > 8) list.append(`and ${near.length - 8} more.`);
    const h = +field("sigh").value,
      box = world.extent(),
      sh = field("sigsheet").checked ? sheet(model, grid, src, pilot, h, box, 70, b) : null;
    const at = (x: number, y: number) => (grid && groundAt(grid, x, y)) ?? 0;
    world.drawSignal(sh, (v) => qualityOf(model, v), runs, near.map((p) => ({ x: p.x, y: p.y, h: at(p.x, p.y), kind: p.kind })));
    text("sigmodel", model === builtIn ? "Using the built-in model." : modelNote);
    el("sigreset").hidden = model === builtIn;
    hud();
  }
  function showTab(sig: boolean) {
    signalOn = sig;
    // The pink hidden-from-you line would sit on top of the red "likely lost" line.
    world.sight.visible = !sig;
    el("panesignal").hidden = !sig;
    el("paneflight").hidden = sig;
    el("tabsignal").setAttribute("aria-selected", String(sig));
    el("tabflight").setAttribute("aria-selected", String(!sig));
    signal();
  }
  el("tabflight").onclick = () => showTab(false);
  el("tabsignal").onclick = () => showTab(true);
  field("sigh").oninput = () => {
    text("sighOut", field("sigh").value + " m");
    signal();
  };
  for (const id of ["sigsheet", "sigband"]) field(id).onchange = signal;
  field("sigregion").onchange = () => {
    model = { ...model, region: field("sigregion").value as SignalModel["region"] };
    signal();
  };
  el("sigsave").onclick = () => {
    const pilot = controller();
    if (!pilot || !pathRows.length) return note("Nothing to save yet: the estimate needs a flight line and ground where you stand.");
    const at = o.at ?? ((x: number, y: number) => ({ lat: y, lon: x }));
    const data = estimateFile(model, o.drone, pilot, at(pilot.x, pilot.y), pathRows, at);
    const a = document.createElement("a");
    a.href = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: "application/json" }));
    a.download = "signal-estimate.json";
    a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 5000);
    note(o.at ? "Saved the signal estimate along the line." : "Saved. Demo terrain has no map position, so lat/lon hold local metres.");
  };
  el("sigopen").onclick = () => {
    const input = document.createElement("input");
    input.type = "file";
    input.accept = ".json";
    input.onchange = async () => {
      const f = input.files?.[0];
      if (!f) return;
      try {
        const t = await f.text();
        model = parseModel(t, builtIn);
        fullDb = fullDbOf(t);
        modelNote = "Using the calibration you opened.";
        field("sigregion").value = model.region;
        note(`Opened the calibration in ${f.name}.`);
        signal();
      } catch (e) {
        note(`That calibration couldn't be used: ${(e as Error).message}`);
      }
    };
    input.click();
  };
  el("sigreset").onclick = () => {
    model = builtIn;
    fullDb = DEFAULT_FULL_DB;
    field("sigregion").value = model.region;
    signal();
  };
  // ---- Past flights (File › Past flights): the real link against this estimate, tuning it, possible interference ----
  let tuned: { cal: Calibration; before: SignalModel; flights: FlightLog[] } | null = null,
    flightsOn = false,
    widened = false;
  const pts = (v: number) => `${v >= 0 ? "+" : ""}${Math.round(v)}`;
  const flightQ = (v: number | null): Quality | null => (v == null ? null : v >= 80 ? "good" : v >= 40 ? "weak" : "lost");
  function pastFlights(): { fs: FlightLog[]; est: ReturnType<typeof estimator> } | null {
    const fs = o.flights?.() ?? [];
    el("fltune").hidden = el("flsave").hidden = true;
    if (!fs.length) { text("flsum", "No past flights loaded. On the map, File › Past flights adds the tracks saved on the phone."); return null; }
    if (!grid || !o.toLocal) { text("flsum", "Ground heights aren't loaded here yet, so the flights can't be compared."); return null; }
    return { fs, est: estimator(model, grid, sourcesFrom(world.structures), o.toLocal) };
  }
  function compareFlights() {
    const got = pastFlights();
    el("flspots").replaceChildren();
    text("flres", "");
    if (!got) { world.drawFlown([], []); o.onCompared?.([], []); return; }
    const { fs, est } = got, toLocal = o.toLocal!;
    const ss = samples(fs, est, knobsOf(model, fullDb)), done = ss.filter((s) => s.estimate != null), f0 = fitOf(ss);
    const spots = interferenceSpots(ss);
    if (done.length < ss.length / 2 && !widened) {
      // once per press: grow the view (and its ground and trees) to take in the flights; the reload compares again
      widened = true;
      const flown = fs.flatMap((f) => f.points.filter((_, i) => i % 25 === 0).map((p) => ({ ...toLocal(p), h: p.heightM ?? 0 }) as Pose));
      world.fit([...o.base, ...pins, pose, ...flown]);
      o.refresh?.([...line(), ...flown], area());
      ground();
      draw();
    }
    text("flsum", !ss.length ? "These flights have no link quality to compare." : !done.length
      ? "None of the flights is inside this 3D view's ground yet. Its ground is loading for them; press Compare again once it's drawn."
      : `${done.length} of ${ss.length} points compared${done.length < ss.length ? " (the rest are outside this 3D view's ground)" : ""}. The real link was ${Math.abs(f0.meanError) < 1 ? "about as estimated" : `${Math.abs(Math.round(f0.meanError))} points ${f0.meanError > 0 ? "better" : "worse"} than the estimate`} on average, typically within ${Math.round(f0.typicalError)} (DJI's 0 to 100).`);
    el("fltune").hidden = done.length < 30;
    // the real tracks, in runs of one quality, at the height the drone reported
    const runs: Array<{ pts: Array<{ x: number; y: number; h: number }>; q: Quality | null }> = [];
    for (const f of fs) {
      let prev: { x: number; y: number; h: number } | null = null, t = -Infinity;
      for (const p of f.points) {
        if (p.t < t + 1000 || p.heightM == null) continue;
        t = p.t;
        const at = { ...toLocal(p), h: p.heightM }, q = flightQ(linkQuality(p)), last = runs.at(-1);
        if (last && prev && last.q === q) last.pts.push(at); else runs.push({ q, pts: prev ? [prev, at] : [at] });
        prev = at;
      }
    }
    world.drawFlown(runs, spots.map((s) => ({ ...toLocal(s.at), h: fs.find((f) => f.name === s.flight)?.points.find((p) => p.t >= s.startMs)?.heightM ?? 0 })));
    const list = el("flspots");
    for (const s of spots.slice(0, 8)) {
      const li = document.createElement("p");
      // DJI's figure only when it stood out from the usual noise (about -95 dBm) or DJI warned
      const dji = s.warnings.length ? ` DJI warned: ${s.warnings.map((w) => w.toLowerCase().replace(/_/g, " ")).join(", ")}.` : s.strongestInterferenceDbm != null && s.strongestInterferenceDbm > -85 ? ` DJI heard ${s.strongestInterferenceDbm} dBm.` : "";
      li.textContent = `Possible interference: ${Math.round(s.worstDrop)} points below the estimate for ${Math.max(1, Math.round((s.endMs - s.startMs) / 1000))} s, ${Math.round(s.distanceFromPilotM)} m from you.${dji}`;
      list.append(li);
    }
    o.onCompared?.(ss, spots);
  }
  el("flcompare").onclick = () => { flightsOn = true; widened = false; compareFlights(); };
  el("fltune").onclick = () => {
    const got = pastFlights();
    if (!got) return;
    text("flres", "Tuning…");
    setTimeout(() => {
      const before = model, cal = calibrate(got.fs, got.est, knobsOf(model, fullDb), TUNE);
      if (cal.after.n < 30) { text("flres", "Too few points inside this 3D view's ground to tune on."); return; }
      model = modelWith(before, cal.knobs);
      fullDb = cal.knobs.fullDb;
      modelNote = "Using the model tuned to your past flights.";
      tuned = { cal, before, flights: got.fs };
      signal();
      compareFlights();
      el("flsave").hidden = false;
      const moved = cal.moved.map((m) => `${m.label} ${Math.round(m.from * 10) / 10} → ${Math.round(m.to * 10) / 10} ${m.unit}`).join("; ");
      text("flres", `Typical error ${Math.round(cal.before.typicalError)} → ${Math.round(cal.after.typicalError)} points, average ${pts(cal.before.meanError)} → ${pts(cal.after.meanError)}. ${moved ? `Changed: ${moved}.` : "Nothing needed changing."}${cal.leftOut ? ` ${cal.leftOut} points in possible interference were left out.` : ""} It now fits these flights better; it still can't see what will be different next time.`);
    }, 30);
  };
  el("flsave").onclick = () => {
    if (!tuned) return;
    const a = document.createElement("a");
    a.href = URL.createObjectURL(new Blob([JSON.stringify(calibrationFile(tuned.before, tuned.cal, tuned.flights), null, 2)], { type: "application/json" }));
    a.download = "signal-calibration.json";
    a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 5000);
    note("Saved the calibration. Open calibration… reads it in the 3D view.");
  };
  if (o.flights?.().length) setTimeout(() => showTab(true), 0);
  {
    // The sheet starts at the line's typical height.
    const hs = o.base.map((p) => p.h).sort((a, b) => a - b), mid = hs[Math.floor(hs.length / 2)] ?? 60;
    field("sigh").value = String(Math.min(120, Math.max(5, Math.round(mid / 5) * 5)));
    text("sighOut", field("sigh").value + " m");
  }
  const gapOf = (t: Tree) => pathGap(t, pins.length ? curve : o.base, o.reachM ?? 10);
  const line = () => (pins.length ? curve : o.base);
  function shadeTrees() {
    sight();
    signal();
    const margin = o.marginM ?? 10;
    world.shade(world.trees.map((t) => clearanceOf(gapOf(t), margin)));
    // Hidden trees still count: say how many of them the line passes too close to or below.
    const drawn = new Set(world.trees), near = allTrees.filter((t) => !drawn.has(t) && ["close", "below"].includes(clearanceOf(gapOf(t), margin))).length;
    text("treestat", treeLine + (near ? ` The line passes too close to or below ${near} hidden tree${near === 1 ? "" : "s"}.${capped ? "" : " Move the slider left to see them."}` : ""));
    world.shadeBuilt(world.structures.map((s) => clearanceOf(structureGap(s, line(), o.reachM ?? 10), o.marginM ?? 10)));
    review?.refresh();
  }
  const SOURCE_NOTES: Record<Structure["source"], string> = {
    you: "Height set by you. The planner checks the route against it.",
    lidar: "Roof height measured from USGS lidar: usually within about 1 m, but a building put up or changed since the lidar was flown won't match.",
    map: "Height from OpenStreetMap's height tag, entered by volunteers: often right, sometimes rough.",
    floors: "Height worked out from the floor count on OpenStreetMap (3 m a floor plus the roof), so only rough.",
    faa: "Top height from the FAA obstacle file, which is surveyed: usually within a few metres.",
    assumed: "Height not in the map data, so the planner assumes one on the high side.",
  };
  /** The card for a building, power line or tower: height, where it came from, the gap to the line, and a way to set it. */
  function showStructure(st: Structure) {
    const box = el("tree"),
      add = (s: string, cls = "") => {
        const p = document.createElement("p");
        p.textContent = s;
        if (cls) p.className = cls;
        box.append(p);
      };
    box.replaceChildren();
    box.hidden = false;
    const title = document.createElement("b");
    title.textContent = st.name;
    box.append(title);
    const top = Math.max(...st.grounds) + st.heightM;
    add(`About ${st.heightM.toFixed(1)} m (${ft(st.heightM)} ft) tall · top ${top.toFixed(1)} m above home`);
    const gap = structureGap(st, line(), o.reachM ?? 10),
      margin = o.marginM ?? 10;
    if (gap == null) add("The flight line doesn't pass near it.");
    else if (gap >= margin) add(`The line passes ${gap.toFixed(1)} m above its top.`, "ok3");
    else {
      const need = Math.ceil(top + margin);
      add(gap >= 0 ? `The line passes only ${gap.toFixed(1)} m above its top.` : `The line is ${(-gap).toFixed(1)} m below its top.`, gap >= 0 ? "warn3" : "bad3");
      add(need <= MAX_ABOVE_HOME_M
        ? `To keep ${margin} m over it, fly that part at ${need} m above home or more, or move the line.`
        : `Keeping ${margin} m over it would take ${need} m above home, over the ${MAX_ABOVE_HOME_M} m limit, so move the line away from it.`);
    }
    let note = SOURCE_NOTES[st.source];
    if (st.source === "lidar" && st.src) {
      const s = o.source?.(st.src);
      if (s) note = `Roof height from ${s.label}${s.year != null ? ` (${s.year})` : ""}: usually within about 1 m, but a building put up or changed since then won't match.`;
    }
    if (st.kind === "powerline" && st.source !== "you") note += " Wires sag between poles, so the real wire is usually lower than drawn mid-span. Lidar rarely catches thin wires, so this height isn't measured.";
    add(note, "hint3");
    if (st.checkedM != null) add(`The route check uses ${st.checkedM.toFixed(0)} m from the map for it. Set the height below to use your own.`, "hint3");
    if (!o.setHeight) return;
    const row = document.createElement("div");
    row.className = "row3";
    const input = document.createElement("input");
    input.type = "number";
    input.min = "1";
    input.max = "600";
    input.step = "0.5";
    input.value = st.heightM.toFixed(1);
    input.setAttribute("aria-label", "Height in metres");
    const label = document.createElement("label");
    label.append(st.kind === "powerline" ? "Top wire height (m) " : "Height (m) ", input);
    const set = document.createElement("button");
    set.textContent = "Set height";
    set.onclick = () => {
      const h = +input.value;
      if (!(h >= 1 && h <= 600)) return note3("Enter a height from 1 to 600 m.");
      o.setHeight!(st, h);
      ground();
      const again = world.structures.find((x) => x.id === st.id);
      if (again) showStructure(again);
      note3("Saved with the plan. The route check uses your height for it.");
    };
    row.append(label, set);
    if (st.source === "you" && o.clearHeight) {
      const back = document.createElement("button");
      back.textContent = "Use data height";
      back.onclick = () => {
        o.clearHeight!(st.id);
        ground();
        box.hidden = true;
      };
      row.append(back);
    }
    box.append(row);
  }
  const note3 = (s: string) => note(s);
  /** What the 3D view knows about one tree (or, with no tree, one point on the ground), and a way to set its height. */
  function showTree(t: Tree | null, at?: { x: number; y: number }) {
    const box = el("tree"),
      line = (s: string, cls = "") => {
        const p = document.createElement("p");
        p.textContent = s;
        if (cls) p.className = cls;
        box.append(p);
      };
    box.replaceChildren();
    box.hidden = false;
    const title = document.createElement("b");
    title.textContent = t ? (t.mine ? "Your tree" : t.kind === "measured" ? "Measured tree" : t.kind === "lidarObject" ? `Lidar top, maybe a tree (${pct(t)} sure)` : `Guessed tree (${pct(t)} sure)`) : "Ground point";
    box.append(title);
    const s = at ? o.sample(at.x, at.y) : null;
    if (t) {
      line(`About ${t.heightM.toFixed(1)} m (${ft(t.heightM)} ft) tall · top ${t.top.toFixed(1)} m above home`);
      const gap = gapOf(t),
        margin = o.marginM ?? 10;
      if (gap == null) line("The flight line doesn't pass near this tree.");
      else if (gap >= margin) line(`The line passes ${gap.toFixed(1)} m above its top.`, "ok3");
      else {
        const need = Math.ceil(t.top + margin);
        line(gap >= 0 ? `The line passes only ${gap.toFixed(1)} m above its top.` : `The line is ${(-gap).toFixed(1)} m below its top.`, gap >= 0 ? "warn3" : "bad3");
        line(need <= MAX_ABOVE_HOME_M
          ? `To keep ${margin} m over it, fly that part at ${need} m above home or more, or move the line.`
          : `Keeping ${margin} m over it would take ${need} m above home, over the ${MAX_ABOVE_HOME_M} m limit, so move the line away from it.`);
      }
      line(accuracy(t), "hint3");
    } else if (s) {
      if (s.ground == null) line("No ground height here yet.");
      else if (s.top != null && s.top - s.ground >= 1) line(`Something ${(s.top - s.ground).toFixed(1)} m tall here (a roof, bush or small tree).`);
      else line(s.top == null ? "No tree heights here." : "Open ground.");
    }
    if (!o.setTree || (!t && s?.ground == null)) return;
    const row = document.createElement("div");
    row.className = "row3";
    const input = document.createElement("input");
    input.type = "number";
    input.min = "1";
    input.max = "130";
    input.step = "0.5";
    input.value = (t ? t.heightM : s?.top != null && s.ground != null && s.top - s.ground >= 3 ? s.top - s.ground : 15).toFixed(1);
    input.setAttribute("aria-label", "Tree height in metres");
    const label = document.createElement("label");
    label.append("Height (m) ", input);
    const set = document.createElement("button");
    set.textContent = t ? "Set height" : "Add tree here";
    set.onclick = () => {
      const h = +input.value;
      if (!(h >= 1 && h <= 130)) return note("Enter a height from 1 to 130 m.");
      const x = t?.x ?? at!.x,
        y = t?.y ?? at!.y;
      o.setTree!(x, y, h, t?.crownM ?? crownFromHeight(h), t?.mine);
      replant();
      const mine = world.trees.find((m) => m.mine && Math.hypot(m.x - x, m.y - y) < 0.5);
      showTree(mine ?? null, { x, y });
      note("Saved with the plan. The route check warns if the line passes too close to it.");
    };
    row.append(label, set);
    if (t?.mine && o.removeTree) {
      const del = document.createElement("button");
      del.textContent = "Remove";
      del.onclick = () => {
        o.removeTree!(t.mine!);
        replant();
        box.hidden = true;
      };
      row.append(del);
    }
    box.append(row);
  }
  function pct(t: Tree) {
    return `${Math.round(100 * (t.confidence ?? 0))}%`;
  }
  function accuracy(t: Tree): string {
    if (t.mine) return "Height set by you. The planner checks the route against it.";
    if (t.kind === "measured" || t.kind === "lidarObject") {
      const src = t.src ? o.source?.(t.src) : undefined;
      const when = t.date ? `flown ${t.date}` : src?.year != null ? `flown ${src.year}` : "date not known";
      const grew = t.growthM > 0 ? ` ${t.growthM.toFixed(1)} m is added for growth since then (${(t.heightM - t.growthM).toFixed(1)} m measured).` : "";
      const what = t.kind === "measured"
        ? "The survey classed these points as trees."
        : `The survey doesn't class trees, so this could be a pole, wall or roof edge: its crown shape makes it ${pct(t)} likely a tree.`;
      return `Spot and height from a USGS lidar point cloud (${when}): highest return minus the ground under it, on 2 m cells.${grew} ${what} Lidar usually puts a treetop 0.5 to 1 m low (the laser misses the tip), and trees cut or grown since the survey won't match.`;
    }
    if (t.contradicted) return `Guessed from the lidar height map, but the lidar point cloud here shows nothing 3 m tall, so it's probably not there (${pct(t)} sure). ${guessNote(t)}`;
    return `Guessed: a ${t.heightM.toFixed(1)} m bump in the lidar height map, which can be a tree, bush, pole, wall or wire. ${pct(t)} sure from its crown shape and height. ${guessNote(t)}`;
  }
  function guessNote(t: Tree): string {
    const src = t.src ? o.source?.(t.src) : undefined;
    if (!src) return demo ? "Practice terrain: made-up heights." : "Source not known. Treat this height as rough.";
    const age = src.year != null ? new Date().getFullYear() - src.year : null;
    const grew = t.growthM > 0 ? ` ${t.growthM.toFixed(1)} m added for growth since then.` : "";
    return `From ${src.label}${age != null ? `, ${age} years old` : ""}.${grew} Lidar heights are usually within 1 to 2 m, but often a little low because the laser can miss the very tip. The top above home can be off by 3 m or more where the ground model (about 10 m detail) is rough.`;
  }
  function fit() {
    world.fit([...o.base, ...pins, pose]);
    ground();
    draw();
  }
  function draw() {
    world.drawPath(o.base, pins, curve, active, o.sample, o.zones ?? []);
  }
  function pause() {
    playing = false;
    text("play", "▶ Play");
  }
  function clock() {
    field("time").value = String(duration ? (t / duration) * 1000 : 0);
    text("stat", `${t.toFixed(1)} / ${duration.toFixed(1)} s　·　${track.length} spots`);
  }
  function rebuild() {
    pause();
    t = 0;
    curve = [];
    note(
      demo
        ? "Synthetic terrain · JSON rehearsal only."
        : "Rehearsal excludes stops. Extra spots can add pauses. Check final heights and timing in review.",
    );
    try {
      curve = smooth(pins, gain);
    } catch (e) {
      note((e as Error).message);
    }
    track = pins.length ? curve : o.base;
    times = [0];
    duration = 0;
    for (let i = 1; i < track.length; i++) {
      const a = track[i - 1],
        b = track[i];
      duration += Math.max(
        0.05,
        Math.hypot(a.x - b.x, a.y - b.y, a.h - b.h) / speed,
        Math.abs(turn(a.yaw, b.yaw)) / 45,
        Math.abs(a.pitch - b.pitch) / 30,
      );
      times.push(duration);
    }
    clock();
    draw();
    shadeTrees();
    hud();
    text("count", pins.length + " pins");
    el("list").replaceChildren();
    if (!pins.length) text("list", "Fly with WASD or a controller. Press Space to pin a shot.");
    pins.forEach((p, i) => {
      const b = document.createElement("button");
      b.classList.toggle("on3", active === i);
      b.textContent = `${String(i + 1).padStart(2, "0")}　${p.h.toFixed(1)} m　${Math.round(p.yaw) % 360}°　${Math.round(p.pitch)}° ${p.photo ? " ◉" : ""}`;
      b.onclick = () => select(i);
      el("list").append(b);
    });
    const list = el("list"),
      sel = list.children[active] as HTMLElement;
    if (sel) list.scrollTop = sel.offsetTop - list.clientHeight / 2;
    for (const id of ["update", "delete"]) disable(id, active < 0 || recording);
    disable("undo", !history.length || recording);
    disable("clear", !pins.length || recording);
    disable("export", curve.length < 2 || recording);
    disable("play", !duration || recording);
    field("time").disabled = !duration || recording;
    text("rec", recording ? "■ Stop" : "● Record");
    el("rec").classList.toggle("live3", recording);
  }
  function select(i: number) {
    if (recording || !pins[i]) return;
    active = i;
    pose = { ...pins[i] };
    field("photo").checked = !!pose.photo;
    rebuild();
    stage.focus();
  }
  function saveUndo() {
    history.push(pins.slice());
    if (history.length > 60) history.shift();
    dirty = true;
  }
  function drop() {
    if (pins.length >= 2000) {
      recording = false;
      rebuild();
      note("Pin limit reached.");
      return;
    }
    saveUndo();
    pins.push({ ...pose, photo: field("photo").checked });
    active = pins.length - 1;
    rebuild();
  }
  function record() {
    recording = !recording;
    if (
      !pins.length ||
      moved(pins[pins.length - 1], pose, 0.02) ||
      Math.abs(turn(pins.at(-1)!.yaw, pose.yaw)) > 0.05 ||
      Math.abs(pins.at(-1)!.pitch - pose.pitch) > 0.05
    )
      drop();
    else rebuild();
  }
  function undo() {
    if (!recording && history.length) {
      pins = history.pop()!;
      active = pins.length - 1;
      if (active >= 0) select(active);
      else rebuild();
    }
  }
  function view(v: boolean) {
    fpv = v;
    world.dirty = true;
    el("overview").classList.toggle("on3", !v);
    el("camera").classList.toggle("on3", v);
    el("aim").hidden = !v;
    el("inset").hidden = v;
  }
  function seek(at: number) {
    if (!duration) return;
    t = clamp(at, 0, duration);
    let i = 1;
    while (i < times.length - 1 && times[i] < t) i++;
    const a = track[i - 1],
      b = track[i],
      u = (t - times[i - 1]) / (times[i] - times[i - 1]);
    review?.mark(i - 1, u);
    const mix = (k: keyof Omit<Pose, "photo">) => a[k] + (b[k] - a[k]) * u;
    pose = {
      x: mix("x"),
      y: mix("y"),
      h: mix("h"),
      pitch: mix("pitch"),
      yaw: (360 + a.yaw + turn(a.yaw, b.yaw) * u) % 360,
    };
    hud();
    clock();
  }
  let reload = 0;
  /** The chosen area's box, or undefined when the view is just round the plan. */
  const area = () => (world.areaM ? world.extent() : undefined);
  function refresh() {
    o.refresh?.([...pins, pose], area());
    ground();
    clearTimeout(reload);
    reload = window.setTimeout(() => {
      ground();
      draw();
    }, 2200);
  }
  function close(force = false) {
    if (!force && dirty && !confirm("Discard this flight draft?")) return;
    cancelAnimationFrame(frame);
    clearTimeout(reload);
    clearTimeout(searching);
    observer.disconnect();
    window.removeEventListener("blur", blur);
    google?.dispose();
    world.dispose();
    d.close();
    d.remove();
    o.onClose?.();
  }
  const actions: Record<string, () => void> = {
    pin: drop,
    rec: record,
    undo,
    overview: () => view(false),
    camera: () => view(true),
    fit: () => {
      view(false);
      fit();
      // A moved area keeps its ground; only the camera turns to the route.
      if (world.areaAt) {
        const ps = [{ x: 0, y: 0 }, ...o.base, ...pins, pose], xs = ps.map((p) => p.x), ys = ps.map((p) => p.y);
        world.follow((Math.min(...xs) + Math.max(...xs)) / 2 - world.areaAt.x, (Math.min(...ys) + Math.max(...ys)) / 2 - world.areaAt.y, 0);
      }
    },
    refresh,
    spotgo: () => {
      if (spot) stand = { x: spot.x, y: spot.y };
      sight();
      signal();
      hud();
    },
    spothome: () => {
      stand = { x: 0, y: 0 };
      sight();
      signal();
      hud();
    },
    help: () => {
      el("guide").hidden = !el("guide").hidden;
    },
    close: () => close(),
    update: () => {
      saveUndo();
      pins[active] = { ...pose, photo: field("photo").checked };
      rebuild();
    },
    delete: () => {
      saveUndo();
      pins.splice(active, 1);
      active = Math.min(active, pins.length - 1);
      rebuild();
    },
    clear: () => {
      saveUndo();
      pins = [];
      active = -1;
      rebuild();
    },
    play: () => {
      if (playing) pause();
      else {
        if (t >= duration) t = 0;
        playing = true;
        text("play", "Ⅱ Pause");
      }
    },
    export: () => {
      pause();
      try {
        o.apply(curve, pins, speed, gain);
        if (!demo) close(true);
        else {
          dirty = false;
          note("Rehearsal exported · local coordinates only.");
        }
      } catch (e) {
        note((e as Error).message);
      }
    },
  };
  for (const [id, fn] of Object.entries(actions))
    el(id).onclick = () => {
      stage.focus();
      fn();
    };
  if (o.at) {
    for (const [key, l] of Object.entries(LAYERS)) field("layer").append(new Option(l.label, key));
    field("layer").append(new Option("Google 3D, houses and trees (your own key)", GOOGLE));
    let saved = "aerial";
    try {
      saved = localStorage.getItem("flight3d.layer") ?? saved;
    } catch {}
    field("layer").value = saved in LAYERS || saved === "" || (saved === GOOGLE && googleKey()) ? saved : "aerial";
    field("layer").onchange = () => {
      try {
        localStorage.setItem("flight3d.layer", field("layer").value);
      } catch {}
      picture();
      stage.focus();
    };
  } else el("layerrow").hidden = true;
  /** Clicking the ground puts the area's middle there (Move area). */
  let moving = false;
  function showMove() {
    el("moverow").hidden = !world.areaM;
    el("moveback").hidden = !world.areaAt;
    text("move", moving ? "Click the ground…" : "Move area");
    if (moving) note("Click the ground where the area's middle should go. Press Move area again to stop.");
  }
  function moveArea(at: { x: number; y: number } | null) {
    const far = at ? Math.hypot(at.x, at.y) / MAX_MOVE_M : 0;
    world.areaAt = at && far > 1 ? { x: at.x / far, y: at.y / far } : at;
    moving = false;
    note(far > 1 ? `The area's middle can be at most ${MAX_MOVE_M / 1000} km from home, so it stopped there.` : "");
    showMove();
    fit();
    refresh();
    stage.focus();
  }
  el("move").onclick = () => {
    moving = !moving;
    if (!moving) note("");
    showMove();
  };
  el("moveback").onclick = () => moveArea(null);
  {
    const pick = field("area");
    pick.onchange = () => {
      const was = world.areaM,
        m = Number(pick.value);
      world.areaM = m;
      if (!m) world.areaAt = null;
      world.fit([...o.base, ...pins, pose]);
      if (m >= ASK_AREA_M && m > was && !confirm(o.describeArea?.(world.extent()) ?? `Load ground, trees, buildings and lines for ${m / 1000} × ${m / 1000} km?`)) {
        world.areaM = was;
        pick.value = String(was);
        fit();
        return;
      }
      moving = false;
      showMove();
      fit();
      refresh();
      stage.focus();
    };
  }
  field("built").onchange = () => {
    world.built.visible = field("built").checked;
    world.bubbles.visible = field("built").checked;
    world.dirty = true;
  };
  field("trees").onchange = () => {
    world.canopy.visible = field("trees").checked;
    world.dirty = true;
  };
  field("time").oninput = () => {
    pause();
    seek((+field("time").value / 1000) * duration);
  };
  d.oncancel = (e) => {
    e.preventDefault();
    close();
  };
  function inInset(e: MouseEvent) {
    const box = stage.getBoundingClientRect(),
      w = Math.min(246, box.width * 0.35);
    return e.clientX > box.right - w - 18 && e.clientY < box.top + 18 + w / world.lens.aspect;
  }
  // Measuring: clicks on the overview add points (snapped to whatever is under the mouse) instead of picking things.
  const MEASURE: Record<Tool, string> = {
    distance: "Click two spots.",
    height: "Click the top, then the bottom (or the other way round).",
    area: "Click the corners, then press Finish.",
    volume: "Click around the pile where it meets the ground, then press Finish.",
  };
  const measure: { tool: Tool | null; pts: P3[]; done: boolean } = { tool: null, pts: [], done: false };
  let markAt: P3 | null = null;
  const mButtons = Array.from(el("measure").querySelectorAll<HTMLButtonElement>("button[data-tool]"));
  function showMeasure() {
    const m = measure, two = m.tool === "distance" || m.tool === "height";
    if (two && m.pts.length >= 2) m.done = true;
    mButtons.forEach((b) => b.classList.toggle("on3", b.dataset.tool === m.tool));
    stage.classList.toggle("measuring3", !!m.tool);
    el("mfinish").hidden = two || !m.tool;
    disable("mfinish", m.done || m.pts.length < 3);
    disable("mundo", !m.pts.length);
    disable("mclear", !m.pts.length);
    text("mhint", m.tool ? MEASURE[m.tool] + " Clicks land on the ground, a tree or a building, whichever is nearest." : "Pick a tool, then click in the overview.");
    let lines: string[] = [];
    if (m.tool && m.done) {
      // a pile is measured as the lidar saw it: the growth allowance is only for clearance, and would inflate a pile's volume
      const top = (x: number, y: number) => bareTop(o.sample(x, y));
      lines = measureLines(m.tool, m.pts, "real", { surface: top, cellM: 1 });
      if (lines.length)
        lines.push(demo ? "Practice terrain: made-up heights." : "From the heights the planner loaded: lidar heights are usually within 1 to 2 m, and the ground model has about 10 m detail, so this is good for planning, not for billing. For a pile you'll sell or pay on, build a photo model under Models and measure it there.");
    } else if (m.tool && m.pts.length) lines = [`${m.pts.length} point${m.pts.length === 1 ? "" : "s"} so far.`];
    el("mresult").replaceChildren(...lines.map((t, i) => {
      const p = document.createElement("p");
      p.textContent = t;
      if (i === lines.length - 1 && m.done) p.className = "hint3";
      return p;
    }));
    world.drawMarks(m.pts, m.done && (m.tool === "area" || m.tool === "volume"), m.tool === "height");
    const label = m.done ? lines[0]?.split(": ")[1]?.replace(/\.$/, "") : undefined;
    text("mlabel", label ?? "");
    markAt = label && m.pts.length ? { x: m.pts.reduce((s, p) => s + p.x, 0) / m.pts.length, y: m.pts.reduce((s, p) => s + p.y, 0) / m.pts.length, z: Math.max(...m.pts.map((p) => p.z)) } : null;
  }
  mButtons.forEach((b) => (b.onclick = () => {
    const t = b.dataset.tool as Tool;
    Object.assign(measure, { tool: measure.tool === t ? null : t, pts: [], done: false });
    if (measure.tool) view(false);
    showMeasure();
    stage.focus();
  }));
  el("mfinish").onclick = () => {
    measure.done = true;
    showMeasure();
  };
  el("mundo").onclick = () => {
    measure.pts.pop();
    measure.done = false;
    showMeasure();
  };
  el("mclear").onclick = () => {
    measure.pts = [];
    measure.done = false;
    showMeasure();
  };
  showMeasure();
  // A drag (orbit or pan) also ends in a click: only a click that stayed put picks anything.
  let downAt = { x: 0, y: 0 };
  stage.addEventListener("pointerdown", (e) => (downAt = { x: e.clientX, y: e.clientY }), true);
  const dragged = (e: MouseEvent) => Math.hypot(e.clientX - downAt.x, e.clientY - downAt.y) > 5;
  stage.onclick = (e) => {
    if (e.target === world.renderer.domElement) {
      if (dragged(e)) return stage.focus();
      stage.focus();
      if (!fpv && !inInset(e) && moving) {
        const p = world.spot(e);
        if (p) moveArea(p);
      } else if (!fpv && !inInset(e) && measure.tool) {
        const p = world.spot(e);
        if (!p) return;
        if (measure.done) Object.assign(measure, { pts: [], done: false }); // a click after a finished measurement starts a new one
        measure.pts.push(p);
        showMeasure();
      } else if (!fpv && !inInset(e)) {
        // Whatever is nearest under the mouse wins, so a tree behind a building can't be picked through it.
        const h = world.hit(e);
        if (!h) return;
        if ("pin" in h) select(h.pin);
        else if ("tree" in h) showTree(world.trees[h.tree]);
        else if ("built" in h) showStructure(world.structures[h.built]);
        else showTree(null, h.ground);
      }
    }
  };
  stage.ondblclick = (e) => {
    // While measuring, quick clicks are corners, not a pin.
    if (!measure.tool && !fpv && !inInset(e) && !dragged(e) && e.target === world.renderer.domElement && world.pick(e, false) == null) {
      const p = world.pick(e, true);
      if (p && typeof p !== "number") {
        pose = { ...pose, ...p };
        drop();
      }
    }
  };
  d.onkeydown = (e) => {
    e.stopPropagation();
    if (e.ctrlKey || e.metaKey || e.altKey) return;
    // Typing in a field (a tree's height, the layer list) types; it doesn't fly.
    const tgt = e.target;
    if ((tgt instanceof HTMLInputElement && tgt.type !== "range" && tgt.type !== "checkbox") || tgt instanceof HTMLSelectElement || tgt instanceof HTMLTextAreaElement) return;
    if (e.target !== stage && (e.code.startsWith("Arrow") || e.code === "Space")) return;
    if (!/^(Key[WASDQERF]|Arrow(Up|Down|Left|Right)|Shift(Left|Right)|Space)$/.test(e.code)) return;
    e.preventDefault();
    if (e.code === "Space" && !e.repeat) drop();
    keys.add(e.code);
  };
  d.onkeyup = (e) => {
    keys.delete(e.code);
    e.stopPropagation();
  };
  let last = performance.now(),
    padId = "",
    armed = false,
    prev: boolean[] = [];
  function blur() {
    keys.clear();
    armed = false;
    prev = [];
    pause();
    if (recording) record();
  }
  window.addEventListener("blur", blur);
  function tick(now: number) {
    frame = requestAnimationFrame(tick);
    const dt = Math.min(0.075, (now - last) / 1000);
    last = now;
    if (document.hasFocus() && !document.hidden) {
      let pad: Gamepad | undefined;
      try {
        pad = Array.from(navigator.getGamepads?.() ?? []).find(
          (p): p is Gamepad => !!p?.connected && p.mapping === "standard",
        );
      } catch {}
      const id = pad ? pad.index + pad.id : "";
      if (id !== padId) {
        prev = [];
        armed = false;
        padId = id;
      }
      const btn = pad?.buttons.map((b) => b.pressed) ?? [];
      const stick = (i: number) => axis(pad?.axes[i] ?? 0);
      if (pad && !armed && !btn.some(Boolean) && [0, 1, 2, 3].every((i) => !stick(i))) armed = true;
      const label = pad ? (armed ? "● Controller ready" : "Release controls") : "Keyboard · WASD";
      if (el("pad").textContent !== label) text("pad", label);
      if (armed)
        [drop, undo, record, () => view(!fpv)].forEach((fn, i) => {
          if (btn[i] && !prev[i]) fn();
        });
      prev = btn;
      const k = (s: string) => +keys.has(s),
        a = (i: number) => (armed ? stick(i) : 0);
      const u = {
        forward: k("KeyW") - k("KeyS") - a(3),
        right: k("KeyD") - k("KeyA") + a(2),
        up: clamp(k("KeyR") - k("KeyF") - a(1), -1, 1),
        yaw: clamp(k("KeyE") + k("ArrowRight") - k("KeyQ") - k("ArrowLeft") + a(0), -1, 1),
        pitch: clamp(
          k("ArrowUp") - k("ArrowDown") + (armed ? Number(!!btn[5]) - Number(!!btn[4]) : 0),
          -1,
          1,
        ),
      };
      if (Object.values(u).some(Boolean)) {
        if (playing) pause();
        const was = pose;
        pose = advance(pose, u, dt, !!(k("ShiftLeft") || k("ShiftRight") || (armed && btn[7])));
        // The overview camera follows the drone, so flying never leaves it off screen.
        if (!fpv) world.follow(pose.x - was.x, pose.y - was.y, pose.h - was.h);
        hud();
        if (recording && moved(pins[pins.length - 1], pose)) drop();
      }
      if (playing) {
        const was = pose;
        seek(t + dt * parseFloat(field("rate").value));
        if (!fpv) world.follow(pose.x - was.x, pose.y - was.y, pose.h - was.h);
        if (t >= duration) pause();
      }
    }
    if (world.dirty) world.render(pose, fpv);
    const lab = el("mlabel"),
      at = markAt && !fpv ? world.screenOf(markAt) : null;
    lab.hidden = !at;
    if (at) lab.style.transform = `translate(${Math.round(at.left + 12)}px, ${Math.round(at.top - 28)}px)`;
  }
  const review = o.review && o.at ? mountReview(el("review") as HTMLDetailsElement, {
    data: o.review,
    path: () => line().map((p) => ({ ...o.at!(p.x, p.y), altM: p.h })),
    startM: o.marginM ?? 10,
    jump: (leg, u) => {
      if (recording) return note("Stop recording first, then pick a place from the list.");
      pause();
      view(false);
      if (duration) seek(times[leg] + (times[leg + 1] - times[leg]) * u);
      else if (track[0]) (pose = { ...track[0] }), hud();
      world.lookAt(pose);
    },
  }) : undefined;
  el("review").hidden = !review;
  const observer = new ResizeObserver(() => (world.dirty = true));
  observer.observe(stage);
  view(false);
  fit();
  rebuild();
  // Opening loads exactly as Refresh ground does: the ground (and its picture) start at once, not after a wait.
  if (o.refresh) refresh();
  stage.focus();
  frame = requestAnimationFrame(tick);
  let later = 0;
  /** New surface data arrived: rebuild the ground and trees (at most every 1.5 s). */
  return {
    reload() {
      if (later || !d.isConnected) return;
      later = window.setTimeout(() => {
        later = 0;
        if (!d.isConnected) return;
        ground();
        draw();
        if (flightsOn) compareFlights();
      }, 1500);
    },
  };
}
