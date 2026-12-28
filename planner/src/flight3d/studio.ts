import { SRGBColorSpace, TextureLoader } from "three";
import { LAYERS, layerUrl, type LayerKey } from "./layers";
import type { LatLon } from "../core/types";
import "./studio.css";
import { World, type Sample } from "./scene";
import { axis, advance, clamp, moved, smooth, turn, type Pose } from "./path";
import type { DroneKind } from "../core/types";
interface Options {
  label: string;
  drone: DroneKind;
  base: Pose[];
  seed?: Pose[];
  sample: Sample;
  /** Latitude and longitude of a local point; without it (demo terrain) there are no ground pictures. */
  at?: (x: number, y: number) => LatLon;
  zones?: Pose[][];
  refresh?: (path: Pose[]) => void;
  apply: (path: Pose[], pins: Pose[], speed: number, gain: number) => void;
}
export function openStudio(o: Options) {
  if (document.getElementById("flight3d")) return;
  const demo = !!o.seed,
    d = document.createElement("dialog");
  d.id = "flight3d";
  d.innerHTML = `
  <header><svg width="32" height="32" viewBox="0 0 32 32" fill="none" stroke="#65f4d5" stroke-width="2"><path d="M2 13 16 5l14 8-14 8zM2 19l14 8 14-8M16 21v6"/><circle cx="16" cy="13" r="2"/></svg>
  <b>Flight studio</b><small id="context3"></small><i></i><span id="pad3"></span><button id="help3">Controls</button><button id="close3" aria-label="Close studio">✕</button></header>
  <section><div id="stage3">
  <div class="tools3"><button id="overview3">Overview</button><button id="camera3">Camera</button><button id="fit3">Fit route</button></div>
  <div id="inset3">SIMULATED CAMERA</div><div id="aim3" hidden>＋</div>
  <div id="guide3" hidden><b>Fly the virtual camera</b>
  <p>W / S &nbsp; Forward / back<br>A / D &nbsp; Strafe &nbsp; · &nbsp; R / F &nbsp; Rise / fall<br>Q / E &nbsp; Turn &nbsp; · &nbsp; ↑ / ↓ &nbsp; Tilt<br>Shift &nbsp; Fast travel &nbsp; · &nbsp; Space &nbsp; Pin</p>
  <b>Standard gamepad</b><p>Press a button, then release to activate.<br>Left stick &nbsp; Turn / altitude<br>Right stick &nbsp; Strafe / travel<br>LB / RB &nbsp; Tilt down / up &nbsp; · &nbsp; RT &nbsp; Fast<br>A &nbsp; Pin &nbsp; · &nbsp; B &nbsp; Undo &nbsp; · &nbsp; X &nbsp; Record &nbsp; · &nbsp; Y &nbsp; View</p>
  Drag to orbit, right-drag to pan, scroll to zoom. Double-click ground to add a pin at your current height. Record samples travel and angle changes. Select a pin, adjust and press Update to revise it. Click the view to resume keyboard flight.</div>
  <div class="hud3"><small id="land3"></small><div id="read3"></div><div id="coords3"></div><span class="key3">━ Smoothed</span>　<span style="color:#ffbf69">━ Pins</span>　<span style="color:#8abaff">━ Plan</span>　<span style="color:#ff9384">━ Zones</span></div>
  </div>
  <aside><small>VIRTUAL FLIGHT</small><div class="row3"><button class="primary3" id="pin3">＋ Drop pin</button><button id="rec3">● Record</button></div>
  <div id="adjust3"></div>
  <label><input type="checkbox" id="photo3"> Take photo at pin</label>
  <div class="row3"><b id="count3"></b><i></i><button id="undo3">Undo</button><button id="clear3">Clear</button></div>
  <div id="list3"></div>
  <div class="row3"><button id="update3">Update pin</button><button id="delete3">Delete</button></div>
  <hr><div id="path3"></div>
  <label id="layerrow3">Ground picture <select id="layer3"><option value="">Plain</option></select></label>
  <div class="row3"><button id="refresh3">Refresh ground</button><label><input type="checkbox" checked id="trees3"> Surface</label></div>
  <div id="message3" role="status"></div>
  </aside></section>
  <footer><button id="play3">▶ Play</button><select aria-label="Playback rate" id="rate3"><option>1×</option><option selected>4×</option><option>12×</option></select><input type="range" aria-label="Path time" id="time3" min="0" max="1000" value="0"><span id="stat3"></span><button id="export3" class="primary3">${demo ? "Export rehearsal" : "Add & review export"} ↗</button></footer>`;
  document.body.append(d);
  d.showModal();
  const el = (id: string) => d.querySelector<HTMLElement>("#" + id + "3")!;
  const field = (id: string) => el(id) as HTMLInputElement;
  const disable = (id: string, off: boolean) => ((el(id) as HTMLButtonElement).disabled = off);
  const note = (s: string) => (el("message").textContent = s);
  el("context").textContent = o.label;
  const stage = el("stage");
  stage.tabIndex = -1;
  let world: World;
  try {
    world = new World(stage, o.drone);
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
    el("coords").style.color = margin != null && pose.h <= margin ? "#ff8875" : "#bdd2df";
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
  let shown = "";
  /** Loads the chosen ground picture for the terrain's current box, once per box and choice. */
  function picture() {
    const key = field("layer").value as LayerKey | "";
    const b = world.extent();
    const url = key && o.at ? layerUrl(key, o.at(b.x0, b.y0), o.at(b.x1, b.y1)) : "";
    if (url === shown) return;
    shown = url;
    world.drape(null);
    if (!url) return;
    note("Loading ground picture…");
    new TextureLoader().load(
      url,
      (tex) => {
        if (url !== shown || !d.isConnected) return tex.dispose();
        tex.colorSpace = SRGBColorSpace;
        tex.anisotropy = 8;
        world.drape(tex);
        note(key.startsWith("lidar") ? "USGS 3DEP bare-earth shading: trees and roofs removed. US only." : "");
      },
      undefined,
      () => {
        if (url !== shown) return;
        shown = "";
        note("That ground picture didn't load (no internet, or no cover here). Pick it again to retry.");
      },
    );
  }
  function ground() {
    const info = world.build(o.sample);
    hud();
    text(
      "land",
      `${demo ? "SYNTHETIC" : "GROUND"} · ${info.coverage}% GRID · ${info.trees ? info.trees + " SURFACE SAMPLES" : "NO SURFACE DATA"}`,
    );
    picture();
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
  function refresh() {
    o.refresh?.([...pins, pose]);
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
    observer.disconnect();
    window.removeEventListener("blur", blur);
    world.dispose();
    d.close();
    d.remove();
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
    },
    refresh,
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
    let saved = "aerial";
    try {
      saved = localStorage.getItem("flight3d.layer") ?? saved;
    } catch {}
    field("layer").value = saved in LAYERS || saved === "" ? saved : "aerial";
    field("layer").onchange = () => {
      try {
        localStorage.setItem("flight3d.layer", field("layer").value);
      } catch {}
      picture();
      stage.focus();
    };
  } else el("layerrow").hidden = true;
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
  stage.onclick = (e) => {
    if (e.target === world.renderer.domElement) {
      stage.focus();
      if (!fpv && !inInset(e)) {
        const i = world.pick(e, false);
        if (typeof i === "number") select(i);
      }
    }
  };
  stage.ondblclick = (e) => {
    if (!fpv && !inInset(e) && e.target === world.renderer.domElement && world.pick(e, false) == null) {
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
        pose = advance(pose, u, dt, !!(k("ShiftLeft") || k("ShiftRight") || (armed && btn[7])));
        hud();
        if (recording && moved(pins[pins.length - 1], pose)) drop();
      }
      if (playing) {
        seek(t + dt * parseFloat(field("rate").value));
        if (t >= duration) pause();
      }
    }
    if (world.dirty) world.render(pose, fpv);
  }
  const observer = new ResizeObserver(() => (world.dirty = true));
  observer.observe(stage);
  view(false);
  fit();
  rebuild();
  if (o.refresh) {
    o.refresh([...pins, pose]);
    reload = window.setTimeout(() => {
      ground();
      draw();
    }, 2500);
  }
  stage.focus();
  frame = requestAnimationFrame(tick);
}
