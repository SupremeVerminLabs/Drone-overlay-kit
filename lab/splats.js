// Common 32-byte .splat layout. Local display only. Sort back-to-front,
// then project each 3D covariance onto a 2D elliptical Gaussian.
export function decodeSplats(raw) {
  if (!raw.byteLength || raw.byteLength % 32 || raw.byteLength > 128000000)
    throw Error("Use a 32-byte uncompressed .splat file under 128 MB.");
  const src = new DataView(raw),
    points = [];
  const step = Math.ceil(raw.byteLength / 32 / 40000);
  for (let offset = 0; offset < raw.byteLength; offset += step * 32) {
    const f = (i) => src.getFloat32(offset + 4 * i, true),
      byte = (i) => src.getUint8(offset + i);
    const xyz = [f(0), f(1), f(2)],
      scales = [f(3), f(4), f(5)];
    if (
      !xyz.every((v) => Number.isFinite(v) && Math.abs(v) < 1e10) ||
      !scales.every((v) => v > 0 && v < 1e8) ||
      !byte(27)
    )
      continue;
    const q = [28, 29, 30, 31].map((i) => (byte(i) - 128) / 128),
      norm = Math.hypot(...q);
    if (!norm) continue;
    const [w, x, y, z] = q.map((t) => t / norm);
    const axes = [
      [1 - 2 * (y * y + z * z), 2 * (x * y + z * w), 2 * (x * z - y * w)],
      [2 * (x * y - z * w), 1 - 2 * (x * x + z * z), 2 * (y * z + x * w)],
      [2 * (x * z + y * w), 2 * (y * z - x * w), 1 - 2 * (x * x + y * y)],
    ].map((a, i) => a.map((v) => v * scales[i]));
    points.push({
      xyz,
      axes,
      color: [24, 25, 26].map(byte).join(","),
      alpha: byte(27) / 255,
    });
  }
  if (!points.length) throw Error("No valid splats.");
  return points;
}
export function showSplats(raw) {
  const p = decodeSplats(raw);
  const median = (arr) => arr.sort((a, b) => a - b)[Math.floor(arr.length / 2)];
  const mid = [0, 1, 2].map((i) => median(p.map((x) => x.xyz[i])));
  for (const s of p) s.xyz = s.xyz.map((x, i) => x - mid[i]);
  const span = Math.max(
    0.001,
    median(p.map((s) => Math.hypot(...s.xyz))) * 1.8,
  );
  const d = document.createElement("dialog");
  d.innerHTML =
    '<header><b>Gaussian preview</b><small></small><i></i>Drag to turn · scroll to zoom <button>Close</button></header><canvas style="height:calc(94vh - 85px);touch-action:none"></canvas>';
  document.body.append(d);
  d.showModal();
  d.querySelector("button").onclick = () => d.close();
  d.querySelector("small").textContent = p.length + " displayed · orthographic";
  const c = d.querySelector("canvas"),
    ctx = c.getContext("2d");
  let yaw = 0,
    pitch = 0,
    zoom = 1,
    drag = false,
    raf;
  function draw() {
    const W = (c.width = c.clientWidth),
      H = (c.height = c.clientHeight);
    ctx.fillStyle = "#08141b";
    ctx.fillRect(0, 0, W, H);
    const scale = (zoom * 0.48 * Math.min(W, H)) / span,
      ca = Math.cos(yaw),
      sa = Math.sin(yaw),
      cb = Math.cos(pitch),
      sb = Math.sin(pitch);
    const project = ([x, y, z]) => [
      (ca * x + sa * z) * scale,
      (cb * y - sb * (ca * z - sa * x)) * scale,
      sb * y + cb * (ca * z - sa * x),
    ];
    for (const s of p) s.v = project(s.xyz);
    p.sort((a, b) => b.v[2] - a.v[2]);
    for (let i = 0; i < p.length; i += drag ? Math.ceil(p.length / 5000) : 1) {
      const s = p[i],
        x = W / 2 + s.v[0],
        y = H / 2 + s.v[1];
      let a = 0.25,
        b = 0,
        e = 0.25;
      for (const axis of s.axes) {
        const [u, v] = project(axis);
        a += u * u;
        b += u * v;
        e += v * v;
      }
      const m = Math.hypot(a - e, 2 * b),
        r = 3 * Math.sqrt((a + e + m) / 2),
        t = 3 * Math.sqrt(Math.max(0.25, (a + e - m) / 2));
      if (x < -r || y < -r || x > W + r || y > H + r) continue;
      ctx.save();
      ctx.translate(x, y);
      ctx.rotate(0.5 * Math.atan2(2 * b, a - e));
      ctx.scale(r, t);
      const g = ctx.createRadialGradient(0, 0, 0, 0, 0, 1);
      for (const j of [0, 0.2, 0.4, 0.6, 0.8, 1])
        g.addColorStop(
          j,
          "rgba(" +
            s.color +
            "," +
            (j === 1 ? 0 : s.alpha * Math.exp(-4.5 * j * j)) +
            ")",
        );
      ctx.fillStyle = g;
      ctx.fillRect(-1, -1, 2, 2);
      ctx.restore();
    }
  }
  function request() {
    cancelAnimationFrame(raf);
    raf = requestAnimationFrame(draw);
  }
  c.onpointerdown = (e) => {
    drag = true;
    c.setPointerCapture(e.pointerId);
  };
  c.onpointermove = (e) => {
    if (drag) {
      yaw += e.movementX / 150;
      pitch += e.movementY / 150;
      request();
    }
  };
  c.onlostpointercapture = () => {
    drag = false;
    request();
  };
  c.onwheel = (e) => {
    e.preventDefault();
    zoom = Math.max(0.1, Math.min(30, zoom * Math.exp(-e.deltaY * 0.001)));
    request();
  };
  const observer = new ResizeObserver(request);
  observer.observe(c);
  d.onclose = () => {
    observer.disconnect();
    cancelAnimationFrame(raf);
    d.remove();
  };
  request();
}
