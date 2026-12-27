import * as T from "three";
import { OrbitControls } from "three/examples/jsm/controls/OrbitControls.js";
export function tour({
  w,
  h,
  dx,
  dy,
  z,
  delta,
  focus,
  low,
  high,
  points,
  frames,
  name,
  download,
}) {
  const dialog = document.createElement("dialog");
  dialog.innerHTML = `<header><b>Terrain studio</b><small></small><i></i><button id="closeTour">Close</button></header><div id="scene"></div><footer><button id="orbitTour">Orbit lead</button><button id="addFrame">+ Frame</button><button id="undoFrame">Undo</button><button id="runTour">Play</button><button id="movie">Record</button><button id="repeat">Camera JSON</button><i></i><span>Base</span><input aria-label="Surface blend" id="blend" type="range" min="0" max="100" value="0" style="width:120px"><span>Second</span></footer><p id="hint"></p>`;
  const $ = (id) => dialog.querySelector("#" + id);
  const renderer = new T.WebGLRenderer({
    antialias: true,
    preserveDrawingBuffer: true,
  });
  document.body.append(dialog);
  dialog.showModal();
  dialog.querySelector("small").textContent = name;
  const scene = new T.Scene(),
    camera = new T.PerspectiveCamera(48, 1, 0.1, 1e6),
    root = $("scene");
  root.append(renderer.domElement);
  scene.background = new T.Color(0x0a1a24);
  const controls = new OrbitControls(camera, renderer.domElement);
  const positions = [],
    indices = [],
    colors = [],
    span = Math.max(w * dx, h * dy, high - low),
    mid = (high + low) / 2;
  function world(i) {
    return new T.Vector3(
      ((i % w) - w / 2) * dx,
      z[i] - mid,
      (Math.floor(i / w) - h / 2) * dy,
    );
  }
  for (let k = 0; k < z.length; k++) {
    const v = world(k);
    positions.push(v.x, Number.isFinite(v.y) ? v.y : 0, v.z);
    const t = (z[k] - low) / Math.max(1, high - low);
    colors.push(0.08 + 0.47 * t, 0.27 + 0.41 * t, 0.32 - 0.16 * t);
    if (
      k >= w &&
      k % w &&
      [k, k - 1, k - w, k - w - 1].every((i) => Number.isFinite(z[i]))
    )
      indices.push(k - w - 1, k - 1, k, k - w - 1, k, k - w);
  }
  const mesh = new T.BufferGeometry();
  mesh.setIndex(indices);
  mesh.setAttribute("position", new T.Float32BufferAttribute(positions, 3));
  mesh.setAttribute(
    "color",
    new T.Float32BufferAttribute(
      colors.map((v) => (Number.isFinite(v) ? v : 0)),
      3,
    ),
  );
  mesh.computeVertexNormals();
  const land = new T.Mesh(
    mesh,
    new T.MeshLambertMaterial({
      side: T.DoubleSide,
      vertexColors: true,
      flatShading: true,
    }),
  );
  land.frustumCulled = false;
  scene.add(land);
  const sun = new T.DirectionalLight(0xfff4cd, 2.4);
  sun.position.set(-1, 0.7, -0.45);
  scene.add(sun, new T.HemisphereLight(0xc4edff, 0x446071, 1.35));
  const target = Number.isFinite(z[focus]) ? world(focus) : new T.Vector3();
  const marker = new T.Mesh(
    new T.SphereGeometry(span * 0.006),
    new T.MeshBasicMaterial({ color: 0xffbf55 }),
  );
  marker.position.copy(target);
  scene.add(marker);
  if (points.length > 0) {
    const path = points
      .filter((p) => Number.isFinite(p.h) && Number.isFinite(p.home))
      .map(
        (p) =>
          new T.Vector3(
            (p.x - 0.5) * w * dx,
            p.home + p.h - mid,
            (p.y - 0.5) * h * dy,
          ),
      );
    if (path.length > 1)
      scene.add(
        new T.Points(
          new T.BufferGeometry().setFromPoints(path),
          new T.PointsMaterial({
            color: 0x47f8de,
            size: 5,
            sizeAttenuation: false,
          }),
        ),
      );
  }
  let task = null,
    raf,
    rec,
    chunks = [],
    dirty = true;
  const pose = () => [
    ...camera.position.toArray(),
    ...controls.target.toArray(),
  ];
  controls.target.copy(target);
  camera.position
    .copy(target)
    .add(new T.Vector3(0.4, 0.46, 0.55).multiplyScalar(span));
  controls.update();
  controls.addEventListener("change", () => (dirty = true));
  const resize = new ResizeObserver(() => {
    renderer.setSize(root.clientWidth, root.clientHeight);
    camera.aspect = root.clientWidth / root.clientHeight;
    camera.updateProjectionMatrix();
    dirty = true;
  });
  resize.observe(root);
  $("blend").disabled = !delta;
  $("blend").oninput = () => {
    const a = mesh.attributes.position;
    for (let i = 0; i < z.length; i++)
      a.setY(
        i,
        positions[i * 3 + 1] +
          (Number.isFinite(delta[i])
            ? (delta[i] * +$("blend").value) / 100
            : 0),
      );
    a.needsUpdate = true;
    mesh.computeVertexNormals();
    dirty = true;
  };
  const msg = () => {
    $("hint").textContent =
      frames.length +
      " keyframes · Drag to rotate, scroll to zoom, right-drag to pan. " +
      (delta
        ? "Missing second samples retain the base."
        : "Load an aligned surface for blending.") +
      " Preview only.";
  };
  msg();
  function play() {
    if (frames.length < 2) return;
    const curve = (offset) =>
      new T.CatmullRomCurve3(
        frames.map((p) => new T.Vector3(...p.slice(offset, offset + 3))),
      );
    task = {
      eye: curve(0),
      look: curve(3),
      start: performance.now(),
      duration: Math.min(60000, 2500 * (frames.length - 1)),
    };
    controls.enabled = false;
  }
  function stop() {
    task = null;
    controls.enabled = true;
    if (rec?.state === "recording") rec.stop();
    msg();
  }
  $("orbitTour").onclick = () => {
    stop();
    if (frames.length && !confirm("Replace saved frames with an orbit?"))
      return;
    frames.length = 0;
    for (let i = 0; i <= 8; i++) {
      let a = (i * Math.PI) / 4;
      frames.push([
        ...target
          .clone()
          .add(
            new T.Vector3(
              Math.cos(a) * 0.23,
              0.16,
              Math.sin(a) * 0.23,
            ).multiplyScalar(span),
          )
          .toArray(),
        ...target.toArray(),
      ]);
    }
    msg();
    play();
  };
  $("addFrame").onclick = () => {
    stop();
    frames.push(pose());
    msg();
  };
  $("undoFrame").onclick = () => {
    stop();
    frames.pop();
    msg();
  };
  $("runTour").onclick = () => {
    if (task) stop();
    else if (frames.length >= 2) play();
    else $("hint").textContent = "Add two frames or choose Orbit lead.";
  };
  $("repeat").onclick = () =>
    download(
      "camera-path.json",
      JSON.stringify({ name, w, h, dx, dy, mid, frames }),
    );
  $("movie").onclick = () => {
    if (rec?.state === "recording") {
      stop();
      return;
    }
    if (
      frames.length < 2 ||
      !window.MediaRecorder ||
      !MediaRecorder.isTypeSupported("video/webm")
    ) {
      $("hint").textContent =
        "Add two frames and use a browser supporting WebM.";
      return;
    }
    const stream = renderer.domElement.captureStream(25),
      parts = [];
    rec = new MediaRecorder(stream, { mimeType: "video/webm" });
    rec.ondataavailable = (e) => parts.push(e.data);
    rec.onstop = () => {
      stream.getTracks().forEach((t) => t.stop());
      download("terrain-tour.webm", new Blob(parts, { type: "video/webm" }));
      $("movie").textContent = "Record";
    };
    rec.start();
    $("movie").textContent = "Stop recording";
    play();
  };
  function tick(now) {
    raf = requestAnimationFrame(tick);
    if (task) {
      const f = Math.min(1, Math.max(0, (now - task.start) / task.duration)),
        t = f * f * (3 - 2 * f);
      camera.position.copy(task.eye.getPoint(t));
      controls.target.copy(task.look.getPoint(t));
      camera.lookAt(controls.target);
      dirty = true;
      if (f >= 1) stop();
    }
    if (dirty) {
      renderer.render(scene, camera);
      dirty = false;
    }
  }
  raf = requestAnimationFrame(tick);
  $("closeTour").onclick = () => dialog.close();
  dialog.onclose = () => {
    stop();
    cancelAnimationFrame(raf);
    resize.disconnect();
    controls.dispose();
    scene.traverse((o) => {
      o.geometry?.dispose();
      o.material?.dispose();
    });
    renderer.dispose();
    renderer.forceContextLoss();
    dialog.remove();
  };
}
