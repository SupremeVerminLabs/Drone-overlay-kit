import { tour } from "./tour.js";
import {
  teamNote,
  area,
  register,
  distance,
  changes,
  classify,
  describe,
} from "./field.js";
let frames = [],
  labels = [],
  line = [],
  measuring = false,
  groups = [],
  groupIndex = -1,
  alignment = null,
  replaying = false,
  playTimer,
  watcher,
  footprints = [],
  live = false,
  session = 0;
import { toUtm } from "../planner/src/core/utm";
import { analyze, survey } from "./math.js";
import { GroundModel, readGeoTiff } from "../planner/src/core/geotiff";
import { distanceM } from "../planner/src/core/geo";
import { halfFovTangents } from "../planner/src/core/camera";
const $ = (id) => document.getElementById(id),
  num = (id) => Number($(id).value),
  say = (s) => ($("status").textContent = s),
  plot = $("view"),
  ctx = plot.getContext("2d");
const modes = [
  "Relief",
  "Hillshade",
  "Sky view",
  "Openness",
  "Negative",
  "Elevation",
  "Change",
  "3D",
];
let w,
  h,
  z,
  dx,
  dy,
  geo,
  name,
  delta,
  old,
  pins = [],
  mode = 0,
  focus,
  metrics,
  route,
  show = false,
  box,
  cursor = null,
  timer;
let captures = [],
  coverage = null,
  mask = null,
  missing = [];
const tile = document.createElement("canvas");
function download(filename, content) {
  const a = document.createElement("a");
  a.href = URL.createObjectURL(new Blob([content]));
  a.download = filename;
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 5000);
}
function action(id, fn) {
  $(id).onclick = () => {
    try {
      fn();
    } catch (e) {
      say(e.message);
    }
  };
}
function file(id, fn) {
  $(id).onchange = async (e) => {
    const f = e.target.files[0];
    if (!f) return;
    try {
      await fn(f);
    } catch (err) {
      say(err.message);
    } finally {
      e.target.value = "";
    }
  };
}
const at = (k) => (geo ? geo.toLatLon(k % w, Math.floor(k / w)) : null);
const signed = (n) =>
  Number.isFinite(n) ? (n >= 0 ? "+" : "") + n.toFixed(2) + " m" : "—";
function demo() {
  w = 400;
  h = 270;
  dx = dy = 1;
  z = new Float32Array(w * h);
  name = "Synthetic · Cedar Hollow";
  for (let y = 0; y < h; y++)
    for (let x = 0; x < w; x++) {
      const d = Math.hypot(x - 240, y - 145);
      z[y * w + x] =
        142 +
        x * 0.07 +
        12 * Math.sin(y / 65 + x / 70) +
        4 * Math.cos(y / 27 - x / 63) +
        0.09 * Math.sin(x * 86 + y * 93) +
        0.25 * Math.sin(x / 4) * Math.cos(y / 4) -
        3 * Math.exp(-((d / 4) ** 2)) +
        1.6 * Math.exp(-(((d - 9) / 3) ** 2)) +
        (Math.abs(y - 184 - 20 * Math.cos(x / 39) + x * 0.14) < 2 ? 1 : 0) +
        (Math.abs(Math.max(Math.abs(x - 151) - 32, Math.abs(y - 88) - 17)) < 1.4
          ? 1.9
          : 0) +
        (Math.abs(Math.max(Math.abs(x - 92) - 14, Math.abs(y - 130) - 11)) < 1.5
          ? 1.4
          : 0);
    }
}
async function terrain(f) {
  if (f.size > 90000000) throw Error("Use a smaller DEM crop.");
  const g = await readGeoTiff(new Uint8Array(await f.arrayBuffer()));
  if (g.dx <= 0 || g.dy >= 0 || Math.min(g.width, g.height) < 9)
    throw Error("Use a north-up DEM, at least 9 × 9.");
  const m = new GroundModel(f.name, g),
    stride = Math.ceil(Math.max(g.width, g.height) / 720);
  const W = Math.floor((g.width - 1) / stride) + 1,
    H = Math.floor((g.height - 1) / stride) + 1;
  if (Math.min(W, H) < 9 || !m.filled)
    throw Error("Crop to the area of interest.");
  return new GroundModel(f.name, {
    ...g,
    width: W,
    height: H,
    dx: g.dx * stride,
    dy: g.dy * stride,
    data: Float32Array.from(
      { length: W * H },
      (_, k) => g.data[Math.floor(k / W) * stride * g.width + (k % W) * stride],
    ),
  });
}
file("dem", async (f) => {
  const m = await terrain(f);
  if (
    !confirm(
      "Replace the current workspace? Save a project first to keep existing pins.",
    )
  )
    return;
  const g = m.grid;
  geo = m;
  name = f.name;
  w = g.width;
  h = g.height;
  z = g.data;
  dx = m.pixelM;
  dy = distanceM(m.toLatLon(0, 0), m.toLatLon(0, 1));
  old = delta = null;
  frames = [];
  labels = [];
  alignment = null;
  pins = [];
  $("date").value = "";
  start();
});
file("second", async (f) => {
  if (!geo) throw Error("Open a real base DEM first.");
  const m = await terrain(f),
    g = m.grid,
    a = geo.grid;
  if (
    g.width !== w ||
    g.height !== h ||
    g.crs.epsg !== a.crs.epsg ||
    ["dx", "dy", "originX", "originY"].some(
      (key) => Math.abs(g[key] - a[key]) > 1e-9,
    )
  )
    throw Error("Grid or CRS mismatch. Align both DEMs before comparing.");
  if (!confirm("Are vertical units, acquisition context and datum comparable?"))
    return;
  delta = z.map((v, k) => g.data[k] - v);
  $("compare").textContent = f.name + " minus base DEM · metres";
  changeStats();
  choose(6);
});
function inspect(k) {
  focus = k;
  featureInfo();
  cursor = null;
  stop();
  const p = at(k);
  $("read").textContent =
    (p
      ? p.lat.toFixed(6) + ", " + p.lon.toFixed(6)
      : "Demo · " + (k % w) + " / " + Math.floor(k / w)) +
    "    " +
    (Number.isFinite(z[k]) ? z[k].toFixed(1) + " m" : "gap");
  say(
    "Local difference " +
      signed(metrics.rel[k]) +
      (delta ? "    ·    Surface difference " + signed(delta[k]) : "") +
      "    ·    " +
      dx.toFixed(2) +
      " × " +
      dy.toFixed(2) +
      " m samples",
  );
  draw();
}
function start() {
  session++;
  stopLog();
  stopWatch();
  footprints = [];
  $("hud").textContent = "";
  line = [];
  measuring = false;
  $("measure").textContent = "Measure";
  $("mix").value = 0;
  lineStats();
  changeStats();
  fitStatus();
  resetAudit();
  stop();
  mode = 0;
  show = false;
  focus = Math.floor(h / 2) * w + Math.floor(w / 2);
  $("dataset").textContent = name;
  $("grid").textContent = "Preview grid";
  resetMedia();
  $("note").value = "";
  if (!delta)
    $("compare").textContent =
      "Second minus first. Use matching grids and vertical datums.";
  recompute();
  calculate();
  notes();
  inspect(metrics.hits[0] ?? focus);
}
function recompute() {
  const r = num("r");
  $("distance").textContent = (r * dx).toFixed(1) + " m east";
  metrics = analyze(z, w, h, dx, dy, r, Math.max(0.1, num("threshold")));
  $("hits").textContent = metrics.hits.length + " ranked leads";
  $("list").replaceChildren();
  metrics.hits.forEach((k, i) => {
    const b = document.createElement("button");
    b.textContent =
      String(i + 1).padStart(2, "0") +
      "　" +
      (metrics.rel[k] > 0 ? "Rise " : "Cut  ") +
      "　" +
      signed(metrics.rel[k]);
    b.onclick = () => inspect(k);
    $("list").append(b);
  });
  choose(mode);
  featureInfo();
}
let low, high;
function color() {
  $("angle").textContent = num("light") + "°";
  tile.width = w;
  tile.height = h;
  const c = tile.getContext("2d"),
    a = c.createImageData(w, h),
    l = (num("light") * Math.PI) / 180;
  low = Infinity;
  high = -Infinity;
  for (const v of z)
    if (Number.isFinite(v)) {
      low = Math.min(low, v);
      high = Math.max(high, v);
    }
  for (let k = 0; k < z.length; k++) {
    const x = k % w,
      v = z[k],
      gx = x > 0 && x < w - 1 ? (z[k + 1] - z[k - 1]) / (2 * dx) : 0,
      gy = (z[k + w] - z[k - w]) / (2 * dy);
    const shade =
      (0.68 + 0.72 * (gy * Math.cos(l) - gx * Math.sin(l))) /
      Math.hypot(1, gx, gy);
    let n = [
      metrics.rel[k],
      shade,
      metrics.sky[k],
      metrics.open[k],
      metrics.neg[k],
      (v - low) / Math.max(0.001, high - low),
      delta?.[k],
      (v - low) / Math.max(0.001, high - low),
    ][mode];
    if (!Number.isFinite(v) || !Number.isFinite(n)) continue;
    let col;
    if (mode === 0 || mode === 6) {
      const t = Math.min(1, Math.abs(n) / (mode === 0 ? 1.5 : 6)),
        end = n > 0 ? [255, 181, 84] : [40, 203, 248];
      col = [56, 81, 84].map(
        (b, i) =>
          b +
          (end[i] - b) * t +
          42 * ((Number.isFinite(shade) ? shade : 0.68) - 0.68),
      );
    } else {
      const t = Math.min(
        1,
        Math.max(
          0,
          mode === 2
            ? 1 - (1 - n) * 6
            : [3, 4].includes(mode)
              ? 0.5 + (n - Math.PI / 2) * 2
              : n,
        ),
      );
      col = [22 + 182 * t, 44 + 182 * t, 57 + 115 * t];
    }
    a.data.set([...col, 255], 4 * k);
  }
  c.putImageData(a, 0, 0);
}
function choose(i) {
  if (i === 6 && !delta)
    return say("Add an aligned second DEM to enable Change.");
  mode = i;
  Array.from($("tabs").children).forEach((b, j) =>
    b.classList.toggle("active", i === j),
  );
  $("key").textContent = [
    "Blue cuts · amber rises",
    "Directional light",
    "Light = open sky",
    "Light = exposed",
    "Light = enclosed",
    "Dark low · light high",
    "Blue losses · amber gains",
    "Oblique terrain · exaggerated height",
  ][i];
  color();
  draw();
}
modes.forEach((m, i) => {
  let b = document.createElement("button");
  b.textContent = m;
  b.onclick = () => choose(i);
  $("tabs").append(b);
});
function draw() {
  if (!metrics) return;
  const W = (plot.width = plot.clientWidth),
    H = (plot.height = plot.clientHeight);
  const s = Math.min(W / (w * dx), H / (h * dy)),
    a = w * s * dx,
    b = h * s * dy,
    L = (W - a) / 2,
    T = (H - b) / 2;
  box = { a, b, L, T };
  ctx.save();
  ctx.translate(L, T);
  if (mode === 7) {
    for (let y = 0; y < h; y++) {
      const factor = 0.68 + (0.32 * y) / h;
      for (let x = 0; x < w; x++) {
        const v = z[y * w + x];
        if (!Number.isFinite(v)) continue;
        const u = (v - low) / Math.max(high - low, 0.1),
          q = (((x - w / 2) * a) / w) * factor + a / 2,
          t = b * (0.32 + (0.65 * y) / h - 0.28 * u);
        ctx.fillStyle =
          "hsl(" + (184 - u * 90) + " 35% " + (24 + u * 40) + "%)";
        ctx.fillRect(q, t, a / w + 1, b / h + 3);
      }
    }
  } else {
    ctx.drawImage(tile, 0, 0, a, b);
    if (delta && num("mix") > 0 && mode !== 6) {
      ctx.save();
      ctx.globalAlpha = num("mix") / 100;
      ctx.drawImage(surface, 0, 0, a, b);
      ctx.restore();
    }
    if (old) {
      ctx.save();
      ctx.beginPath();
      ctx.rect(0, 0, a, b);
      ctx.clip();
      ctx.globalAlpha = num("opacity") / 100;
      if (alignment) {
        const { a: m, b: n, e, f } = alignment;
        ctx.transform(m, n, -n, m, e * a, f * a);
        ctx.drawImage(old, 0, 0, a, (a * old.height) / old.width);
      } else {
        ctx.translate(a * (0.5 + num("ox") / 100), b * (0.5 + num("oy") / 100));
        ctx.rotate((num("rot") * Math.PI) / 180);
        const A = (a * num("scale")) / 100,
          B = (A * old.height) / old.width;
        ctx.drawImage(old, -A / 2, -B / 2, A, B);
      }
      ctx.restore();
    }
    if ($("overlay").checked && mask) {
      ctx.drawImage(replaying ? partial : mask, 0, 0, a, b);
      const t = captures[+$("progress").value];
      for (const p of replaying
        ? captures.slice(0, num("progress") + 1)
        : captures) {
        ctx.fillStyle = p === t ? "white" : "#64afff";
        ctx.beginPath();
        ctx.arc(p.x * a, p.y * b, p === t ? 6 : 2, 0, Math.PI * 2);
        ctx.fill();
      }
      if (show && !replaying) {
        ctx.fillStyle = "#ffdb44";
        for (const [u, v] of missing) ctx.fillRect(u * a - 2, v * b - 2, 4, 4);
      }
    }
    if (show && route) {
      ctx.beginPath();
      for (const [x, y] of route.shots) ctx.lineTo(x * a, y * b);
      ctx.strokeStyle = "#98ffcac0";
      ctx.stroke();
    }
    function marker(k, stroke, r) {
      ctx.beginPath();
      ctx.arc(
        (((k % w) + 0.5) * a) / w,
        ((Math.floor(k / w) + 0.5) * b) / h,
        r,
        0,
        Math.PI * 2,
      );
      ctx.strokeStyle = stroke;
      ctx.lineWidth = 2;
      ctx.stroke();
    }
    if (line.length) {
      ctx.beginPath();
      for (const k of line)
        ctx.lineTo(
          (((k % w) + 0.5) * a) / w,
          ((Math.floor(k / w) + 0.5) * b) / h,
        );
      if (line.length > 2) {
        ctx.closePath();
        ctx.fillStyle = "#fde0702b";
        ctx.fill();
      }
      ctx.strokeStyle = "#ffe696";
      ctx.lineWidth = 2;
      ctx.stroke();
      for (const k of line) marker(k, "#ffe696", 4);
    }
    for (const k of metrics.hits) marker(k, "#ffde9666", 5);
    for (const p of pins) marker(p.k, "#9bffb4", 8);
    const y = ((Math.floor(focus / w) + 0.5) * b) / h;
    ctx.setLineDash([4, 6]);
    ctx.beginPath();
    ctx.moveTo(0, y);
    ctx.lineTo(a, y);
    ctx.strokeStyle = "#ffffff88";
    ctx.stroke();
    ctx.setLineDash([]);
    marker(focus, "white", 11);
    if (cursor != null) marker(cursor, "#ffcc32", 8);
  }
  ctx.restore();
  const c = $("profile").getContext("2d"),
    row = Math.floor(focus / w) * w;
  c.clearRect(0, 0, 1000, 100);
  c.strokeStyle = "#88e9c5";
  c.lineWidth = 2;
  c.beginPath();
  let pen = false;
  for (let x = 0; x < w; x++) {
    const v = z[row + x];
    if (!Number.isFinite(v)) {
      pen = false;
      continue;
    }
    c[pen ? "lineTo" : "moveTo"](
      (1000 * (x + 0.5)) / w,
      92 - (84 * (v - low)) / Math.max(0.01, high - low),
    );
    pen = true;
  }
  c.stroke();
  c.fillStyle = "#ffd887";
  c.fillRect((1000 * (((cursor ?? focus) % w) + 0.5)) / w, 0, 2, 100);
  $("transect").textContent =
    "W → E   ·   " +
    Math.round(w * dx) +
    " m   ·   DEM range " +
    low.toFixed(1) +
    " – " +
    high.toFixed(1) +
    " m";
}
plot.onclick = (e) => {
  if (mode === 7) return say("Select a plan view to place pins.");
  const { a, b, L, T } = box,
    x = Math.floor(((e.offsetX - L) * w) / a),
    y = Math.floor(((e.offsetY - T) * h) / b);
  if (x >= 0 && y >= 0 && x < w && y < h) {
    const k = y * w + x;
    if (measuring && Number.isFinite(z[k])) {
      line.push(k);
      lineStats();
    }
    inspect(k);
  }
};
function stop() {
  clearInterval(timer);
  timer = null;
  cursor = null;
  $("play").textContent = "▷ Trace profile";
}
action("play", () => {
  if (timer) {
    stop();
    draw();
    return;
  }
  let x = 0;
  $("play").textContent = "Ⅱ Stop";
  timer = setInterval(() => {
    cursor = Math.floor(focus / w) * w + x++;
    if (x >= w) stop();
    draw();
  }, 30);
});
let attachment = null;
function resetMedia() {
  attachment = null;
  $("attachment").textContent = "";
}
const allowedMedia = (value) =>
  typeof value === "string" &&
  /^data:(image\/(jpeg|png)|audio\/(mpeg|wav|x-wav|webm|ogg|mp4|x-m4a));base64,/.test(
    value,
  );
file("media", async (f) => {
  if (f.size > 3000000) throw Error("Attach up to 3 MB per lead.");
  const r = new FileReader();
  r.readAsDataURL(f);
  await new Promise((resolve, reject) => {
    r.onload = resolve;
    r.onerror = reject;
  });
  if (!allowedMedia(r.result))
    throw Error("Use JPEG, PNG, MP3, M4A, Ogg, WebM or WAV.");
  if (
    pins.reduce((n, p) => n + (p.media?.length || 0), 0) + r.result.length >
    12000000
  )
    throw Error("Save this project first. Media budget reached.");
  attachment = r.result;
  $("attachment").textContent = f.name;
});
file("cal", async (f) => {
  const p = JSON.parse(await f.text());
  if (
    p.model !== ["mini2", "air2-12", "air2-48"][$("cam").selectedIndex] ||
    !(p.nominal_width_per_m > 0 && p.nominal_width_per_m < 10) ||
    num("h") <= 0
  )
    throw Error("Check height, profile and camera mode.");
  $("width").value = (p.nominal_width_per_m * num("h")).toFixed(3);
  calculate();
  say(
    "Applied measured width at this height only. Clear the override before changing height or mode.",
  );
});
function notes() {
  $("notes").replaceChildren();
  pins.forEach((p, i) => {
    let b = document.createElement("button");
    b.textContent = i + 1 + " · " + p.note.slice(0, 30);
    b.onclick = () => {
      inspect(p.k);
      say(p.note);
    };
    $("notes").append(b);
    if (allowedMedia(p.media)) {
      const el = document.createElement(
        p.media.startsWith("data:image") ? "img" : "audio",
      );
      el.src = p.media;
      el.controls = true;
      el.style.width = "100%";
      $("notes").append(el);
    }
  });
}
action("pin", () => {
  if (!Number.isFinite(z[focus]) || mode === 7)
    throw Error("Choose valid terrain in plan view.");
  pins.push({
    k: focus,
    media: attachment,
    note: $("note").value.trim() || "Unverified lead",
    source: $("date").value,
    radius: num("r"),
    residual: metrics.rel[focus],
    time: new Date().toISOString(),
  });
  resetMedia();
  $("note").value = "";
  notes();
  draw();
});
action("clear", () => {
  pins.pop();
  notes();
  draw();
});
action("geo", () => {
  if (!geo || !pins.length)
    throw Error("Save leads on a real DEM before geographic export.");
  download(
    "leads.geojson",
    JSON.stringify({
      type: "FeatureCollection",
      features: pins.map((p) => {
        const q = at(p.k);
        return {
          type: "Feature",
          properties: { ...p, media: undefined, elevationM: z[p.k] },
          geometry: { type: "Point", coordinates: [q.lon, q.lat] },
        };
      }),
    }),
  );
});
action("report", () =>
  download(
    "field-notes.txt",
    [
      name,
      new Date().toISOString(),
      "Unverified terrain leads",
      ...pins.map((p) =>
        JSON.stringify({
          ...p,
          media: undefined,
          location: at(p.k),
          height: z[p.k],
        }),
      ),
    ].join("\n"),
  ),
);
action("png", () => {
  const link = document.createElement("a");
  link.href = plot.toDataURL();
  link.download = (geo ? "field" : "synthetic") + "-" + modes[mode] + ".png";
  link.click();
});
function calculate() {
  const id = $("cam").selectedIndex,
    px = id === 2 ? 8000 : 4000,
    width =
      num("width") ||
      2 * num("h") * halfFovTangents(id ? "MAVIC_AIR_2" : "MINI_2").tanH;
  route = survey(
    w * dx,
    h * dy,
    width,
    num("front"),
    num("side"),
    num("sec"),
    $("cross").checked,
  );
  $("estimate").textContent = route
    ? [
        width.toFixed(1) + " m footprint width",
        ((100 * width) / px).toFixed(2) + " cm/px nominal",
        route.shots.length + " shots",
        route.across.toFixed(1) + " m lines",
        route.along.toFixed(1) + " m spacing",
        route.speed.toFixed(1) + " m/s interval ceiling only",
        "Flat ground · no turns, clearance or battery checks",
      ].join(" · ")
    : "Check inputs or reduce area. Maximum 50,000 shots.";
  audit();
  draw();
}
action("grid", () => {
  show = !show;
  $("grid").textContent = show ? "Hide grid" : "Preview grid";
  if (mode === 7) choose(0);
  draw();
});
action("csv", () => {
  if (!geo || !route) throw Error("Use a real DEM and valid grid parameters.");
  download(
    "survey-estimate.csv",
    [
      "sequence,lat,lon,planning_only",
      ...route.shots.map(([x, y], i) => {
        const p = geo.toLatLon(x * w - 0.5, y * h - 0.5);
        return [i + 1, p.lat, p.lon, true].join(",");
      }),
    ].join("\n"),
  );
});
function mesh(ply) {
  const ids = new Int32Array(z.length),
    verts = [],
    faces = [];
  for (let i = 0; i < z.length; i++)
    if (Number.isFinite(z[i])) {
      ids[i] = verts.push(
        [(i % w) * dx, -Math.floor(i / w) * dy, z[i]]
          .map((n) => n.toFixed(3))
          .join(" "),
      );
      if (!ply && i >= w && i % w && ids[i - 1] && ids[i - w] && ids[i - w - 1])
        faces.push(
          "f " + [ids[i - w - 1], ids[i - 1], ids[i], ids[i - w]].join(" "),
        );
    }
  const head = ply
    ? "ply\nformat ascii 1.0\nelement vertex " +
      verts.length +
      "\nproperty float x\nproperty float y\nproperty float z\nend_header\n"
    : "# Local metres. First sample at 0,0. North positive Y.\n";
  download(
    (geo ? "terrain" : "synthetic") + (ply ? ".ply" : ".obj"),
    head +
      verts.map((v) => (ply ? "" : "v ") + v).join("\n") +
      "\n" +
      faces.join("\n"),
  );
}
action("ply", () => mesh(true));
action("obj", () => mesh(false));
const controls =
  "r threshold light opacity scale rot ox oy date h front side width sec".split(
    " ",
  );
async function imageFrom(src) {
  if (!/^data:image\/(jpeg|png|webp);base64,/.test(src))
    throw Error("Use PNG, JPEG or WebP.");
  const im = new Image();
  im.src = src;
  await im.decode();
  return im;
}
file("old", async (f) => {
  if (f.size > 16000000) throw Error("Use an image below 16 MB.");
  const reader = new FileReader();
  reader.readAsDataURL(f);
  await new Promise((resolve, reject) => {
    reader.onload = resolve;
    reader.onerror = reject;
  });
  old = await imageFrom(reader.result);
  alignment = null;
  fitStatus();
  if (mode === 7) choose(0);
  draw();
});
action("save", () => {
  const g = geo ? { ...geo.grid, data: undefined } : null;
  download(
    "survey.atlas.json",
    JSON.stringify({
      version: 1,
      frames,
      labels,
      alignment,
      w,
      h,
      name,
      g,
      dx,
      dy,
      z: Array.from(z),
      delta: delta && Array.from(delta),
      pins,
      image: old?.src,
      settings: Object.fromEntries(controls.map((id) => [id, $(id).value])),
      cam: $("cam").selectedIndex,
      cross: $("cross").checked,
      comparison: $("compare").textContent,
    }),
  );
});
file("load", async (f) => {
  if (f.size > 70000000) throw Error("Project too large.");
  const d = JSON.parse(await f.text()),
    n = d.w * d.h;
  const valid = (v) =>
    Array.isArray(v) &&
    v.length === n &&
    v.every((q) => q === null || Number.isFinite(q));
  if (
    d.version !== 1 ||
    ![d.w, d.h].every((v) => Number.isInteger(v) && v >= 9 && v <= 720) ||
    ![d.dx, d.dy].every((v) => Number.isFinite(v) && v > 0) ||
    !valid(d.z) ||
    !d.z.some(Number.isFinite) ||
    (d.delta && !valid(d.delta)) ||
    !d.settings ||
    !Array.isArray(d.pins) ||
    !d.pins.every(
      (p) =>
        Number.isInteger(p.k) &&
        p.k >= 0 &&
        p.k < n &&
        typeof p.note === "string",
    )
  )
    throw Error("Invalid project.");
  const arr = (v) => Float32Array.from(v, (q) => q ?? NaN),
    zz = arr(d.z),
    gg = d.g
      ? new GroundModel(d.name, { ...d.g, width: d.w, height: d.h, data: zz })
      : null;
  if (
    gg &&
    ![gg.toLatLon(0, 0), gg.toLatLon(d.w - 1, d.h - 1)].every(
      (p) => Math.abs(p.lat) <= 90 && Math.abs(p.lon) <= 180,
    )
  )
    throw Error("Invalid coordinates");
  const im = d.image ? await imageFrom(d.image) : null;
  if (!confirm("Replace the current workspace with this project?")) return;
  w = d.w;
  h = d.h;
  dx = d.dx;
  dy = d.dy;
  name = d.name;
  geo = gg;
  z = zz;
  delta = d.delta ? arr(d.delta) : null;
  pins = d.pins;
  old = im;
  frames = Array.isArray(d.frames)
    ? d.frames
        .filter(
          (p) => Array.isArray(p) && p.length === 6 && p.every(Number.isFinite),
        )
        .slice(0, 500)
    : [];
  labels = Array.isArray(d.labels)
    ? d.labels.filter(
        (p) =>
          p &&
          Array.isArray(p.feature) &&
          p.feature.length === 5 &&
          p.feature.every(Number.isFinite) &&
          typeof p.label === "string",
      )
    : [];
  alignment =
    d.alignment &&
    ["a", "b", "e", "f", "rms"].every((k) => Number.isFinite(d.alignment[k]))
      ? d.alignment
      : null;
  controls.forEach((id) => ($(id).value = d.settings[id] ?? ""));
  $("cam").selectedIndex = d.cam;
  $("cross").checked = d.cross;
  $("compare").textContent = d.comparison;
  start();
});
for (const id of controls.concat(["cam", "cross"]))
  $(id).onchange = () => {
    if (["threshold", "r"].includes(id)) {
      recompute();
      inspect(focus);
    } else if (id === "light") choose(mode);
    else calculate();
  };
for (const id of ["scale", "opacity", "rot", "ox", "oy"]) $(id).oninput = draw;
for (const id of ["h", "cam"])
  $(id).oninput = () => {
    $("width").value = "";
  };
const surface = document.createElement("canvas");
demo();
delta = z.map((_, k) => {
  let x = k % w,
    y = Math.floor(k / w);
  return Math.max(
    0,
    11 +
      6 * Math.sin(x / 28) +
      5 * Math.cos(y / 14) +
      2 * Math.sin(k * 65) -
      17 * Math.exp(-((x - 160) ** 2 + (y - 95) ** 2) / 1200),
  );
});
$("compare").textContent =
  "Illustrative canopy minus synthetic ground. Blend to reveal the underlying features.";
start();
new ResizeObserver(draw).observe($("map"));

function resetAudit() {
  captures = [];
  mask = coverage = null;
  missing = [];
  $("sample").textContent = "";
  $("progress").max = 0;
  $("audit").textContent =
    "Import field records for estimated coverage. Re-import after restoring a project.";
}
function audit() {
  if (!coverage) return;
  missing = (route?.shots ?? []).filter(
    ([u, v]) =>
      coverage[4 * (Math.floor(v * h) * w + Math.floor(u * w)) + 3] === 0,
  );
  $("audit").textContent =
    captures.length +
    " capture locations · " +
    missing.length +
    " grid shots outside footprint masks. Show grid for yellow dots. Approximate only. Import logs separately after opening a project.";
}
function review() {
  const p = captures[num("progress")];
  const previous = captures[num("progress") - 1];
  let track = "—",
    speed = "—";
  if (p && previous) {
    const east = (p.x - previous.x) * w * dx,
      north = (previous.y - p.y) * h * dy,
      dt = (Date.parse(p.t) - Date.parse(previous.t)) / 1000;
    if (dt > 0 && dt < 60 && Math.hypot(east, north) > 1) {
      track =
        Math.round((360 + (Math.atan2(east, north) * 180) / Math.PI) % 360) +
        "°";
      speed = (Math.hypot(east, north) / dt).toFixed(1) + " m/s";
    }
  }
  $("hud").textContent = p
    ? "LOG  " +
      (num("progress") + 1) +
      "/" +
      captures.length +
      "   H " +
      (p.h ?? "—") +
      " m   TRK " +
      track +
      "   AVG " +
      speed +
      "   TILT " +
      (p.pitch ?? "—") +
      "°"
    : "";
  if (replaying) progressMask(p?.t);
  $("sample").textContent = p
    ? String(p.t || "Capture") +
      " · " +
      (p.h ?? "—") +
      " m above home · camera " +
      (p.yaw ?? "—") +
      "° / " +
      (p.pitch ?? "—") +
      "°"
    : "No capture coordinates";
  draw();
}
$("progress").oninput = review;
$("overlay").onchange = draw;
file("log", async (f) => {
  stopWatch();
  await importLog(f);
});
async function importLog(f, tag = session) {
  const oldCapture = captures.length;
  if (!geo || f.size > 25000000)
    throw Error("Open a real DEM and use a log under 25 MB.");
  const data = JSON.parse(await f.text());
  if (tag !== session) return;
  if (!Array.isArray(data.features))
    throw Error("Use a Survey log GeoJSON export.");
  const g = geo.grid,
    c = g.crs;
  function pixel([lon, lat]) {
    if (
      !Number.isFinite(lat) ||
      !Number.isFinite(lon) ||
      Math.abs(lat) > 85 ||
      Math.abs(lon) > 180
    )
      throw Error("Bad coordinates.");
    const { e, n } =
      c.kind === "utm"
        ? toUtm({ lat, lon }, c.zone, c.south, c.ellipsoid)
        : { e: lon, n: lat };
    return [(e - g.originX) / g.dx + 0.5, (n - g.originY) / g.dy + 0.5];
  }
  const layer = document.createElement("canvas");
  layer.width = w;
  layer.height = h;
  const brush = layer.getContext("2d");
  brush.fillStyle = "#28ffab";
  const pts = [],
    rings = [];
  for (const entry of data.features) {
    const { type, coordinates } = entry.geometry ?? {},
      p = entry.properties ?? {};
    if (type === "Point") {
      const [x, y] = pixel(coordinates);
      if (x >= 0 && y >= 0 && x < w && y < h)
        pts.push({
          x: x / w,
          y: y / h,
          t: p.time_utc,
          h: p.height_above_takeoff_m,
          home:
            Number.isFinite(p.ground_at_home_m) &&
            Number.isFinite(p.takeoff_above_ground_m)
              ? p.ground_at_home_m + p.takeoff_above_ground_m
              : null,
          yaw: p.camera_heading_deg,
          pitch: p.gimbal_pitch_deg,
        });
    }
    if (type === "Polygon" && p.feature === "footprint" && !p.clipped) {
      brush.beginPath();
      const ring = coordinates[0].map(pixel);
      rings.push({ ring, t: p.time_utc });
      for (const q of ring) brush.lineTo(...q);
      brush.closePath();
      brush.fill();
    }
  }
  stopLog();
  footprints = rings;
  captures = pts.sort((a, b) => String(a.t).localeCompare(String(b.t)));
  coverage = brush.getImageData(0, 0, w, h).data;
  brush.globalCompositeOperation = "destination-in";
  brush.fillStyle = "rgba(0,0,0,.27)";
  brush.fillRect(0, 0, w, h);
  mask = layer;
  $("progress").max = Math.max(0, pts.length - 1);
  $("progress").value = live ? Math.max(0, pts.length - 1) : 0;
  audit();
  review();
}
action("miss", () => {
  if (!coverage || !route)
    throw Error("Load a survey log and preview a valid grid.");
  download(
    "uncovered.geojson",
    JSON.stringify({
      type: "FeatureCollection",
      features: missing.map(([u, v]) => {
        const p = geo.toLatLon(u * w - 0.5, v * h - 0.5);
        return {
          type: "Feature",
          properties: { status: "unverified coverage gap" },
          geometry: { type: "Point", coordinates: [p.lon, p.lat] },
        };
      }),
    }),
  );
});
action("kml", () => {
  if (!geo || !pins.length) throw Error("Save a lead on a real DEM first.");
  const escape = (s) =>
    s.replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll(">", "&gt;");
  download(
    "leads.kml",
    '<kml xmlns="http://www.opengis.net/kml/2.2"><Document>' +
      pins
        .map((p, i) => {
          const q = at(p.k);
          return (
            "<Placemark><name>Lead " +
            (i + 1) +
            "</name><description>" +
            escape(p.note) +
            "</description><Point><coordinates>" +
            q.lon +
            "," +
            q.lat +
            "</coordinates></Point></Placemark>"
          );
        })
        .join("") +
      "</Document></kml>",
  );
});

if (self !== top) {
  $("back").textContent = "Back to planner";
  $("back").onclick = (e) => {
    e.preventDefault();
    parent.postMessage("atlas-close", "*");
  };
}
function describeHere() {
  return describe(metrics.rel, w, focus, Math.max(0.1, num("threshold")));
}
function featureInfo() {
  const d = describeHere(),
    label = classify(
      d?.feature,
      labels.filter((l) => l.k !== focus),
    );
  $("shape").textContent = d?.kind ?? "Terrain sample";
  $("shapeInfo").textContent = d
    ? d.n +
      " samples · " +
      (d.n * dx * dy).toFixed(1) +
      " m² footprint · " +
      signed(metrics.rel[focus]) +
      " local"
    : "Click a highlighted rise or cut to inspect.";
  $("learn").textContent =
    labels.length +
    " labels · " +
    (label ? "Resembles " + label + " · unverified" : "No supported match");
}
action("train", () => {
  const d = describeHere();
  if (!d) throw Error("Select an anomaly above the threshold.");
  labels = labels.filter((l) => l.k !== focus);
  labels.push({ k: focus, label: $("category").value, feature: d.feature });
  featureInfo();
});
action("forget", () => {
  labels.pop();
  featureInfo();
});
function lineStats() {
  let length = 0;
  for (let i = 1; i < line.length; i++)
    length += distance(w, dx, dy, line[i - 1], line[i]);
  const a = line[0],
    b = line.at(-1);
  $("lineInfo").textContent =
    line.length < 2
      ? measuring
        ? "Click two or more terrain points. Three or more close a boundary for area."
        : "Select a feature for a tour or start measuring."
      : length.toFixed(1) +
        " m path · " +
        signed(z[b] - z[a]) +
        " end rise" +
        (line.length > 2
          ? " · " + area(w, dx, dy, line).toFixed(1) + " m² enclosed"
          : "");
}
action("measure", () => {
  if (mode === 7) choose(0);
  measuring = !measuring;
  $("measure").textContent = measuring ? "Finish" : "Measure";
  lineStats();
});
action("resetLine", () => {
  line = [];
  lineStats();
  draw();
});
function changeStats() {
  groupIndex = -1;
  groups = [];
  $("mix").disabled = !delta;
  if (!delta) {
    $("diffInfo").textContent = "Add a matching DEM below to detect changes.";
    return;
  }
  const c = surface.getContext("2d");
  surface.width = w;
  surface.height = h;
  const pixels = c.createImageData(w, h);
  let min = Infinity,
    max = -Infinity;
  for (let k = 0; k < z.length; k++) {
    const v = z[k] + delta[k];
    if (Number.isFinite(v)) {
      min = Math.min(min, v);
      max = Math.max(max, v);
    }
  }
  for (let k = 0; k < z.length; k++) {
    const v = z[k] + delta[k];
    if (!Number.isFinite(v)) continue;
    const u = (v - min) / Math.max(0.01, max - min);
    pixels.data.set([35 + 118 * u, 77 + 119 * u, 76 + 27 * u, 255], 4 * k);
  }
  c.putImageData(pixels, 0, 0);
  groups = changes(delta, w, h, dx, dy, Math.max(0.1, num("cutoff")));
  $("diffInfo").textContent =
    groups.length +
    " patches of ≥4 cells. Volume is a grid estimate." +
    (geo ? "" : " Simulated canopy heights.");
}
$("cutoff").onchange = changeStats;
$("mix").oninput = () => {
  if (mode === 6 || mode === 7) choose(0);
  draw();
};
action("nextChange", () => {
  if (!groups.length) throw Error("No patches above this threshold.");
  const g = groups[++groupIndex % groups.length];
  choose(6);
  inspect(g.k);
  say(
    "Patch " +
      ((groupIndex % groups.length) + 1) +
      " · " +
      g.area.toFixed(1) +
      " m² · mean " +
      signed(g.mean) +
      " · " +
      g.volume.toFixed(1) +
      " m³",
  );
});
action("changeSave", () => {
  if (!groups.length) throw Error("No patches to export.");
  download(
    (geo ? "review" : "synthetic") + "-changes.csv",
    [
      "peak_row,peak_col,lat,lon,area_m2,mean_delta_m,signed_m3",
      ...groups.map((g) => {
        const p = at(g.k);
        return [
          Math.floor(g.k / w),
          g.k % w,
          p?.lat,
          p?.lon,
          g.area,
          g.mean,
          g.volume,
        ].join(",");
      }),
    ].join("\n"),
  );
});
action("tour", () =>
  tour({
    w,
    h,
    dx,
    dy,
    low,
    high,
    z,
    focus,
    delta,
    frames,
    name,
    download,
    points: captures,
  }),
);
function fitStatus() {
  $("fitInfo").textContent = alignment
    ? "Fitted · RMS " +
      (alignment.rms * w * dx).toFixed(2) +
      " m on selected landmarks. Check independent landmarks."
    : "Use corresponding landmarks to fit scale, rotation and offset.";
  for (const id of ["rot", "ox", "oy", "scale"]) $(id).disabled = !!alignment;
}
action("unfit", () => {
  alignment = null;
  fitStatus();
  draw();
});
action("fit", () => {
  if (!old) throw Error("Load a historical image first.");
  const d = document.createElement("dialog");
  d.innerHTML =
    '<header><b>Match landmarks</b><i></i><button>Undo pair</button><button>Fit overlay</button><button>Cancel</button></header><p></p><div id="matches"><canvas></canvas><canvas></canvas></div>';
  document.body.append(d);
  d.showModal();
  const [left, right] = d.querySelectorAll("canvas"),
    pairs = [],
    msg = d.querySelector("p");
  let first;
  function repaint() {
    msg.textContent =
      pairs.length +
      " pairs · " +
      (first
        ? "Click the corresponding point on the right."
        : "Click a landmark on the left. Choose three or more spread across the area.");
    for (const c of [left, right]) {
      const isLeft = c === left,
        scale = isLeft ? old.height / old.width : (h * dy) / (w * dx);
      c.width = 800;
      c.height = Math.min(1400, Math.round(scale * 800));
      c.style.maxHeight = "100%";
      const ctx = c.getContext("2d");
      ctx.drawImage(isLeft ? old : tile, 0, 0, c.width, c.height);
      ctx.fillStyle = "#ffb733";
      ctx.font = "bold 20px sans-serif";
      const pts = pairs.map((p) => p.slice(isLeft ? 0 : 2));
      if (first && isLeft) pts.push(first);
      pts.forEach(([x, y], i) => {
        ctx.beginPath();
        ctx.arc(x * c.width, (y / scale) * c.height, 6, 0, 7);
        ctx.fill();
        ctx.fillText(String(i + 1), x * c.width + 8, (y / scale) * c.height);
      });
      c.onclick = (e) => {
        if (isLeft !== !first) return;
        const p = [
          e.offsetX / c.clientWidth,
          (e.offsetY / c.clientHeight) * scale,
        ];
        if (isLeft) first = p;
        else {
          pairs.push([...first, ...p]);
          first = null;
        }
        repaint();
      };
    }
  }
  const [undo, fit, close] = d.querySelectorAll("button");
  undo.onclick = () => {
    if (first) first = null;
    else pairs.pop();
    repaint();
  };
  fit.onclick = () => {
    try {
      if (pairs.length < 3) throw Error("Use at least three pairs.");
      alignment = register(pairs);
      fitStatus();
      d.close();
      draw();
    } catch (e) {
      msg.textContent = e.message;
    }
  };
  close.onclick = () => d.close();
  d.onclose = () => d.remove();
  repaint();
});
const partial = document.createElement("canvas");
function progressMask(t) {
  partial.width = w;
  partial.height = h;
  const c = partial.getContext("2d");
  c.fillStyle = "#28ffab44";
  for (const f of footprints)
    if (Date.parse(f.t) <= Date.parse(t)) {
      c.beginPath();
      for (const p of f.ring) c.lineTo(...p);
      c.closePath();
      c.fill();
    }
}
function stopLog() {
  clearInterval(playTimer);
  replaying = false;
  $("replay").textContent = "Play log";
}
action("replay", () => {
  if (!captures.length) throw Error("Import survey captures first.");
  if (replaying) {
    stopLog();
    draw();
    return;
  }
  stopWatch();
  replaying = true;
  $("replay").textContent = "Stop";
  $("progress").value = 0;
  review();
  playTimer = setInterval(() => {
    if (num("progress") + 1 >= captures.length) {
      stopLog();
      draw();
      return;
    }
    $("progress").value = num("progress") + 1;
    review();
  }, 500);
});
function stopWatch() {
  clearInterval(watcher);
  live = false;
  $("watch").textContent = "Follow file";
  $("stream").textContent =
    "Review local GeoJSON snapshots. No aircraft connection.";
}
$("watch").onclick = async () => {
  if (live) {
    session++;
    stopWatch();
    return;
  }
  if (!geo || !window.showOpenFilePicker)
    return say(
      "Use desktop Chromium with a loaded DEM or import a log manually.",
    );
  const tag = ++session;
  try {
    const [handle] = await window.showOpenFilePicker();
    if (session !== tag) return;
    live = true;
    stopLog();
    $("watch").textContent = "Stop updates";
    let stamp = -1,
      busy = false;
    async function update() {
      if (busy || session !== tag) return;
      busy = true;
      try {
        const f = await handle.getFile();
        if (f.lastModified !== stamp && tag === session) {
          await importLog(f, tag);
          stamp = f.lastModified;
          if (session === tag)
            $("stream").textContent =
              "Local file · refreshed " + new Date().toLocaleTimeString();
        }
      } catch (e) {
        if (session === tag)
          $("stream").textContent = "Stale file · " + e.message;
      } finally {
        busy = false;
      }
    }
    watcher = setInterval(update, 2500);
    update();
  } catch (e) {
    stopWatch();
    say(e.message);
  }
};
file("merge", async (f) => {
  if (!geo || f.size > 5000000)
    throw Error("Load a real DEM first. Maximum 5 MB GeoJSON.");
  const collection = JSON.parse(await f.text()),
    used = new Set(pins.map((p) => p.k)),
    incoming = [];
  const g = geo.grid,
    c = g.crs;
  for (const item of collection.features) {
    if (item.geometry?.type !== "Point") continue;
    const [lon, lat] = item.geometry.coordinates;
    if (
      !Number.isFinite(lat) ||
      !Number.isFinite(lon) ||
      Math.abs(lat) > 85 ||
      Math.abs(lon) > 180
    )
      continue;
    const { e, n } =
      c.kind === "utm"
        ? toUtm({ lat, lon }, c.zone, c.south, c.ellipsoid)
        : { e: lon, n: lat };
    const x = Math.round((e - g.originX) / g.dx),
      y = Math.round((n - g.originY) / g.dy),
      k = y * w + x;
    if (
      x < 0 ||
      x >= w ||
      y < 0 ||
      y >= h ||
      used.has(k) ||
      !Number.isFinite(z[k])
    )
      continue;
    used.add(k);
    incoming.push({
      k,
      note: teamNote(item.properties),
      source: f.name,
      time: new Date().toISOString(),
      residual: metrics.rel[k],
    });
  }
  if (incoming.length > 2000)
    throw Error("Split this collection into smaller areas.");
  pins.push(...incoming);
  notes();
  draw();
  say(
    incoming.length +
      " leads added. Duplicate, missing and outside cells skipped.",
  );
});

import { showSplats } from "./splats.js";
file("splats", async (f) => {
  if (f.size > 128000000 || !f.name.toLowerCase().endsWith(".splat"))
    throw Error("Select a .splat file under 128 MB.");
  showSplats(await f.arrayBuffer());
});
