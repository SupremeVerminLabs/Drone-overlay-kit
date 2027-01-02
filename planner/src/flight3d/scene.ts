import * as T from "three";
import { OrbitControls } from "three/examples/jsm/controls/OrbitControls.js";
import { halfFovTangents } from "../core/camera";
import type { DroneKind } from "../core/types";
import type { Pose } from "./path";
import type { Clearance, SurfacePoint, Tree } from "./trees";
import type { Structure } from "./structures";
import { roofFaces } from "../core/roofs";
import { footprintRuns } from "./toolsFootprint";
import { EYE_M } from "./sight";
import type { Quality, Sheet } from "./signal";

const vec = (p: Pose) => new T.Vector3(p.x, p.h, -p.y);
function clear(group: T.Group) {
  group.traverse((o) => {
    if (o instanceof T.Mesh || o instanceof T.Line || o instanceof T.Points || o instanceof T.InstancedMesh) {
      o.geometry.dispose();
      o.material.dispose();
    }
  });
  group.clear();
}
function line(parent: T.Group, points: T.Vector3[], color: number, opacity = 1) {
  const mesh = new T.Line(
    new T.BufferGeometry().setFromPoints(points),
    new T.LineBasicMaterial({ color, transparent: true, opacity }),
  );
  parent.add(mesh);
  return mesh;
}
function ribbon(parent: T.Group, path: Pose[], color: number, r: number) {
  const segments: T.Vector3[] = [];
  for (let i = 1; i < path.length; i++) {
    const a = vec(path[i - 1]),
      b = vec(path[i]);
    if (a.distanceTo(b) < 0.01) continue;
    for (const side of [new T.Vector3(0, r, 0), new T.Vector3(r, 0, 0), new T.Vector3(0, 0, r)]) {
      const v = a.clone().sub(side),
        w = a.clone().add(side),
        x = b.clone().sub(side),
        y = b.clone().add(side);
      segments.push(v, w, x, x, w, y);
    }
  }
  parent.add(
    new T.Mesh(
      new T.BufferGeometry().setFromPoints(segments),
      new T.MeshBasicMaterial({ color, side: T.DoubleSide }),
    ),
  );
}
/**
 * One triangle-list geometry (positions only: the materials are flat-shaded or unlit) from many parts, and which part
 * index each vertex came from. The parts are disposed.
 */
function merge(parts: Array<{ geo: T.BufferGeometry; idx: number }>): { geo: T.BufferGeometry; idxOf: Uint32Array } {
  const flat = parts.map(({ geo, idx }) => {
    const g = geo.index ? geo.toNonIndexed() : geo;
    if (g !== geo) geo.dispose();
    return { pos: g.getAttribute("position").array as ArrayLike<number>, g, idx };
  });
  const n = flat.reduce((a, f) => a + f.pos.length / 3, 0),
    pos = new Float32Array(n * 3),
    idxOf = new Uint32Array(n);
  let v = 0;
  for (const f of flat) {
    pos.set(f.pos, v * 3);
    idxOf.fill(f.idx, v, v + f.pos.length / 3);
    v += f.pos.length / 3;
    f.g.dispose();
  }
  const geo = new T.BufferGeometry();
  geo.setAttribute("position", new T.BufferAttribute(pos, 3));
  return { geo, idxOf };
}
export type Sample = (x: number, y: number) => SurfacePoint;
/** Crown colours by how far the flight line passes above the top. */
export const TREE_COLORS: Record<Clearance, number> = { clear: 0x5fbf60, close: 0xffc04a, below: 0xff5b4a, none: 0x3f8f55 };
/** Buildings, power lines and towers: the same warning colours, and grey when the line isn't near. */
export const STRUCTURE_COLORS: Record<Clearance, number> = { ...TREE_COLORS, clear: 0x8fd0ff, none: 0xa9b4bd };
/** Line of sight colours: hidden stretches, where the pilot stands, the suggested spot. */
export const SIGHT_COLORS = { hidden: 0xff5fd2, stand: 0xffffff, spot: 0xd9ff4d };
/** Signal range colours: by how much spare signal is left, and the interference producers. */
export const SIGNAL_COLORS: Record<Quality, number> & { radio: number; power: number; wifi: number } = {
  good: 0x3fd17a, weak: 0xffc04a, lost: 0xff4a5b, radio: 0xc38bff, power: 0xff8a3d, wifi: 0x4dc3ff,
};
export class World {
  scene = new T.Scene();
  camera = new T.PerspectiveCamera(44, 1, 0.2, 50000);
  lens = new T.PerspectiveCamera(60, 1, 0.2, 50000);
  renderer = new T.WebGLRenderer({ antialias: true, alpha: false });
  orbit: OrbitControls;
  land = new T.Group();
  routes = new T.Group();
  /** A measurement: its lines and corner dots, drawn over everything. */
  marks = new T.Group();
  marker = new T.Group();
  grid = new T.Group();
  aim = new T.Group();
  /** What the camera sees of the ground from the drone's place (toolsFootprint.ts), redrawn when either changes. */
  private foot = new T.Group();
  private footOf?: Pose;
  private sample?: Sample;
  canopy = new T.Group();
  /** Line of sight: hidden stretches of the line, where the pilot stands and the suggested spot. */
  sight = new T.Group();
  /** Signal range: the coloured sheet, the path by link quality, and interference producers. */
  signal = new T.Group();
  /** Past flights (File › Past flights): the real track coloured by the link the drone reported. */
  flown = new T.Group();
  dots: T.Mesh[] = [];
  crowns?: T.InstancedMesh;
  trees: Tree[] = [];
  built = new T.Group();
  /** Power line keep-out bubbles (core/powerLineBubble.ts): see-through boxes, kept apart from built so they aren't picked or shaded. */
  bubbles = new T.Group();
  private bubbleLook = new T.MeshBasicMaterial({ color: 0xff6fd8, transparent: true, opacity: 0.1, side: T.DoubleSide, depthWrite: false });
  structures: Structure[] = [];
  /** All structures share one mesh coloured per vertex (thousands of buildings as separate meshes was most of a frame). */
  private builtLook = new T.MeshStandardMaterial({ vertexColors: true, flatShading: true, side: T.DoubleSide });
  private builtColors = Object.fromEntries(Object.entries(STRUCTURE_COLORS).map(([k, c]) => [k, new T.Color(c)])) as Record<Clearance, T.Color>;
  terrain?: T.Mesh;
  private picture: T.Texture | null = null;
  /** The ground picture is an aerial photo, so it's laid on the roofs too (walls keep their clearance colours). */
  private photo = false;
  /** Roof tops over the buildings, textured with the aerial photo: the real roof, seen from above like a satellite map. */
  private roofs?: T.Mesh;
  private roofLook = new T.MeshBasicMaterial({ side: T.DoubleSide, polygonOffset: true, polygonOffsetFactor: -2, polygonOffsetUnits: -2 });
  /** A 3D tiles mesh (Google Photorealistic 3D Tiles, flight3d/google3d.ts), drawn in place of the terrain while shown. */
  tiles?: { group: T.Object3D; update(cameras: T.Camera[], renderer: T.WebGLRenderer): void };
  origin = new T.Vector3();
  size = 360;
  /** The pilot's chosen area, metres across (0: just round the plan). fit() keeps at least this much ground. */
  areaM = 0;
  /** Where the pilot moved the chosen area's middle (local metres east, north); null keeps it round the plan. */
  areaAt: { x: number; y: number } | null = null;
  dirty = true;
  constructor(
    readonly root: HTMLElement,
    private readonly drone: DroneKind,
  ) {
    const { tanH, tanV } = halfFovTangents(drone);
    this.lens.fov = (2 * Math.atan(tanV) * 180) / Math.PI;
    this.lens.aspect = tanH / tanV;
    this.lens.updateProjectionMatrix();
    this.scene.background = new T.Color(0x121415);
    this.scene.fog = new T.FogExp2(0x1b1d1f, 0.00065);
    this.renderer.setPixelRatio(Math.min(devicePixelRatio, 1.7));
    this.renderer.autoClear = false;
    root.prepend(this.renderer.domElement);
    this.orbit = new OrbitControls(this.camera, this.renderer.domElement);
    this.orbit.maxPolarAngle = Math.PI * 0.485;
    this.orbit.minDistance = 12;
    this.orbit.zoomToCursor = true; // scroll zooms toward what's under the mouse, not the middle of the plan
    this.orbit.addEventListener("change", () => (this.dirty = true));
    this.scene.add(this.land, this.grid, this.canopy, this.built, this.bubbles, this.routes, this.sight, this.signal, this.flown, this.marks, this.marker, this.aim, this.foot);
    const sun = new T.DirectionalLight(0xfff5dc, 2.05);
    sun.position.set(-0.8, 1, 0.4);
    this.scene.add(sun, new T.HemisphereLight(0xd4faff, 0x507480, 1.38));
    const droneMesh = new T.Mesh(new T.OctahedronGeometry(2.6), new T.MeshBasicMaterial({ color: 0xffffff }));
    this.marker.add(droneMesh);
    const corners = [
      [-1, -1],
      [1, -1],
      [1, 1],
      [-1, 1],
    ].map(([x, y]) => new T.Vector3(x * tanH * 21, y * tanV * 21, -21));
    line(this.aim, [...corners, corners[0]], 0xffd07a);
    for (const c of corners) line(this.aim, [new T.Vector3(), c], 0xffd07a, 0.82);
  }
  fit(path: Pose[]) {
    const box = new T.Box3().setFromPoints([new T.Vector3(), ...path.map(vec)]);
    box.getCenter(this.origin);
    const span = box.getSize(new T.Vector3());
    // extent() is size * 1.6 across
    this.size = Math.max(265, Math.max(span.x, span.z, span.y) * 1.6, this.areaM / 1.6);
    // A moved area is exactly the chosen size, wherever the plan is.
    if (this.areaM && this.areaAt) {
      this.origin.set(this.areaAt.x, this.origin.y, -this.areaAt.y);
      this.size = Math.max(265, this.areaM / 1.6);
    }
    this.reset();
  }
  /** Moves the overview camera and its orbit centre by the drone's move (local metres east, north, up). */
  follow(dx: number, dy: number, dh: number) {
    const d = new T.Vector3(dx, dh, -dy);
    this.camera.position.add(d);
    this.orbit.target.add(d);
    this.orbit.update();
    this.dirty = true;
  }
  /** Brings the overview camera close to one place on the path, from the same side as the overview. */
  lookAt(p: { x: number; y: number; h: number }) {
    this.orbit.target.set(p.x, p.h, -p.y);
    this.camera.position.set(p.x + 33, p.h + 42, -p.y + 75);
    this.orbit.update();
    this.dirty = true;
  }
  /** Close up on the house with the most pitched-roof neighbours within 50 m, else on any building; with what each
   *  building's roof came to (the CI smoke run's houses picture and log line). */
  lookAtHouses(): { aimed: boolean; roofs: unknown[] } {
    const polys = this.structures.filter((st) => st.shape === "polygon");
    const mid = (st: Structure) => ({ x: st.pts.reduce((m, p) => m + p.x, 0) / st.pts.length, y: st.pts.reduce((m, p) => m + p.y, 0) / st.pts.length, g: st.grounds[0] ?? 0 });
    const roofs = polys.slice(0, 40).map((st) => ({ h: Math.round(st.heightM * 10) / 10, src: st.source, ...st.roof, angle: undefined, eaveM: undefined, ridgeM: undefined }));
    const pitched = polys.filter((st) => st.roof && st.roof.shape !== "flat");
    const homes = (pitched.length ? pitched : polys).map(mid);
    if (!homes.length) return { aimed: false, roofs };
    const near = (a: { x: number; y: number }) => homes.filter((b) => Math.hypot(a.x - b.x, a.y - b.y) < 50).length;
    const h = homes.reduce((a, b) => (near(b) > near(a) ? b : a));
    this.orbit.target.set(h.x, h.g + 3, -h.y);
    this.camera.position.set(h.x + 32, h.g + 28, -h.y + 32);
    this.orbit.update();
    this.dirty = true;
    return { aimed: true, roofs };
  }
  reset() {
    this.orbit.target.copy(this.origin);
    this.camera.position.copy(this.origin).addScaledVector(new T.Vector3(0.37, 0.68, 0.83), this.size);
    this.camera.far = Math.max(50000, this.size * 5);
    // Thinner haze on a large area, so its far side doesn't fade out; the plan-sized view keeps its look.
    (this.scene.fog as T.FogExp2).density = Math.min(0.00065, 0.24 / this.size);
    this.camera.updateProjectionMatrix();
    this.orbit.update();
    this.dirty = true;
  }
  /** The box the terrain covers, in local metres (x east, y north). */
  extent() {
    const half = this.size * 0.8;
    return { x0: this.origin.x - half, y0: -this.origin.z - half, x1: this.origin.x + half, y1: -this.origin.z + half };
  }
  get hasPicture(): boolean { return !!this.picture; }
  /** Lays a picture of extent() over the terrain (and the roofs, for an aerial photo); null goes back to plain height colours. */
  drape(picture: T.Texture | null, photo = false) {
    if (this.picture !== picture) this.picture?.dispose();
    this.picture = picture;
    this.photo = photo && !!picture;
    this.paint();
  }
  private paint() {
    if (!this.terrain) return;
    (this.terrain.material as T.Material).dispose();
    this.terrain.material = this.picture
      ? new T.MeshBasicMaterial({ map: this.picture, side: T.DoubleSide })
      : new T.MeshStandardMaterial({ vertexColors: true, side: T.DoubleSide, flatShading: true });
    this.roofLook.map = this.photo ? this.picture : null;
    this.roofLook.needsUpdate = true;
    if (this.roofs) this.roofs.visible = this.photo;
    this.dirty = true;
  }
  build(sample: Sample) {
    this.sample = sample;
    this.footOf = undefined;
    clear(this.land);
    clear(this.grid);
    clear(this.canopy);
    const width = this.size * 1.6,
      n = Math.min(360, Math.max(108, Math.ceil(width / 10))), // about 10 m a cell on a large area
      step = width / n;
    const vertices: number[] = [],
      colors: number[] = [],
      faces: number[] = [],
      known: boolean[] = [];
    const heights: number[] = [];
    for (let row = 0; row <= n; row++)
      for (let col = 0; col <= n; col++) {
        const x = this.origin.x + (col - n / 2) * step,
          z = this.origin.z + (row - n / 2) * step;
        const { ground } = sample(x, -z);
        const h = ground ?? 0;
        const i = known.length;
        known.push(ground != null);
        heights.push(h);
        vertices.push(x, h, z);
        if (row && col) {
          const a = i - n - 2,
            b = i - n - 1,
            c = i - 1;
          if (known[a] && known[b] && known[c] && known[i]) faces.push(a, c, b, c, i, b);
        }
      }
    // a loop, not Math.min(...): a large area has too many heights to spread into one call
    const low = heights.reduce((a, h) => Math.min(a, h), Infinity),
      span = Math.max(20, heights.reduce((a, h) => Math.max(a, h), -Infinity) - low);
    for (const h of heights) {
      const c = new T.Color(0x2b3836).lerp(new T.Color(0x8f9e86), (h - low) / span);
      colors.push(c.r, c.g, c.b);
    }
    const geo = new T.BufferGeometry();
    geo.setAttribute("position", new T.Float32BufferAttribute(vertices, 3));
    geo.setAttribute("color", new T.Float32BufferAttribute(colors, 3));
    const uv: number[] = [];
    for (let row = 0; row <= n; row++) for (let col = 0; col <= n; col++) uv.push(col / n, 1 - row / n); // row 0 is north
    geo.setAttribute("uv", new T.Float32BufferAttribute(uv, 2));
    geo.setIndex(faces);
    geo.computeVertexNormals();
    this.terrain = new T.Mesh(geo, new T.MeshStandardMaterial());
    this.paint();
    this.land.add(this.terrain);
    // Break contour lines at every missing cell.
    const contours: T.Vector3[] = [];
    for (let j = 0; j < faces.length; j += 3) {
      const ids = faces.slice(j, j + 3),
        hs = ids.map((i) => heights[i]);
      const interval = Math.max(5, Math.ceil(span / 25));
      for (let y = Math.ceil(Math.min(...hs) / interval) * interval; y < Math.max(...hs); y += interval) {
        for (let k = 0; k < 3; k++) {
          const i = ids[k],
            b = ids[(k + 1) % 3],
            a = heights[i],
            d = heights[b];
          if (a <= y === d <= y) continue;
          contours.push(
            new T.Vector3()
              .fromArray(vertices, i * 3)
              .lerp(new T.Vector3().fromArray(vertices, b * 3), (y - a) / (d - a))
              .add(new T.Vector3(0, 0.14, 0)),
          );
        }
      }
    }
    this.land.add(
      new T.LineSegments(
        new T.BufferGeometry().setFromPoints(contours),
        new T.LineBasicMaterial({ color: 0xb5dbc1, opacity: 0.28, transparent: true }),
      ),
    );
    const grid = new T.GridHelper(width, 36, 0x7a8183, 0x42474a);
    grid.position.set(this.origin.x, Math.min(-2, low - 1), this.origin.z);
    this.grid.add(grid);
    this.dirty = true;
    return { coverage: Math.floor((100 * known.filter(Boolean).length) / known.length) };
  }
  /** Each tree as a trunk and a cone crown at its height. Trunks: white the pilot's, brown measured, tan lidar tops, grey guessed. */
  plant(trees: Tree[]) {
    clear(this.canopy);
    this.trees = trees;
    this.crowns = undefined;
    if (!trees.length) return;
    // Unit shapes, scaled per tree: crown cone over the top 70% of the height, trunk below it. No end caps (the crown's
    // underside and the trunk's ends are hidden from above): 20 triangles a tree instead of 40.
    const crownGeo = new T.ConeGeometry(1, 1, 8, 1, true).translate(0, 0.5, 0);
    const trunkGeo = new T.CylinderGeometry(0.5, 0.5, 1, 6, 1, true).translate(0, 0.5, 0);
    const crowns = new T.InstancedMesh(crownGeo, new T.MeshStandardMaterial({ flatShading: true }), trees.length);
    const trunks = new T.InstancedMesh(trunkGeo, new T.MeshStandardMaterial(), trees.length);
    const m = new T.Matrix4(),
      brown = new T.Color(0x6b4a2f),
      tan = new T.Color(0xc8a46e),
      grey = new T.Color(0x9aa3ab),
      white = new T.Color(0xf2f2f2);
    trees.forEach((t, i) => {
      const z = -t.y,
        crownH = t.heightM * 0.7,
        trunkH = t.heightM - crownH;
      m.makeScale(t.crownM, crownH, t.crownM).setPosition(t.x, t.ground + trunkH, z);
      crowns.setMatrixAt(i, m);
      m.makeScale(Math.max(0.3, t.crownM * 0.12), trunkH, Math.max(0.3, t.crownM * 0.12)).setPosition(t.x, t.ground, z);
      trunks.setMatrixAt(i, m);
      trunks.setColorAt(i, t.mine ? white : t.kind === "measured" ? brown : t.kind === "lidarObject" ? tan : grey);
      crowns.setColorAt(i, new T.Color(TREE_COLORS.none));
    });
    this.crowns = crowns;
    this.canopy.add(crowns, trunks);
    this.dirty = true;
  }
  /**
   * Buildings as blocks from their lowest ground to their roof (pitched roofs with their own shape), power lines as poles with a wire between their tops,
   * towers as poles. Each part keeps its structure's index for picking.
   */
  raise(list: Structure[]) {
    this.built.traverse((o) => {
      if (o instanceof T.Mesh) o.geometry.dispose(); // the shared materials stay
    });
    this.built.clear();
    this.bubbles.traverse((o) => { if (o instanceof T.Mesh) o.geometry.dispose(); });
    this.bubbles.clear();
    this.structures = list;
    const parts: Array<{ geo: T.BufferGeometry; idx: number }> = [], boxes: T.BufferGeometry[] = [], tops: typeof parts = [];
    const wire = Math.max(0.25, this.size / 900);
    list.forEach((s, idx) => {
      const add = (geo: T.BufferGeometry) => parts.push({ geo, idx });
      const low = Math.min(...s.grounds),
        high = Math.max(...s.grounds) + s.heightM;
      if (s.shape === "polygon" && s.roof && s.roof.shape !== "flat") {
        // A pitched roof (core/roofs.ts): walls up to the roof's edge, then its sloped faces up to the ridge at `high`.
        const { faces, walls } = roofFaces(s.pts, s.roof), base = high - s.heightM;
        const at = (h: number) => Math.max(low + 0.5, base + Math.min(h, s.heightM));
        const wall: number[] = [], roof: number[] = [];
        walls.forEach((a, i) => {
          const b = walls[(i + 1) % walls.length], ta = at(a.h), tb = at(b.h);
          wall.push(a.x, low, -a.y, b.x, low, -b.y, b.x, tb, -b.y, a.x, low, -a.y, b.x, tb, -b.y, a.x, ta, -a.y);
        });
        for (const f of faces)
          for (const tri of T.ShapeUtils.triangulateShape(f.pts.map((p) => new T.Vector2(p.x, p.y)), []))
            for (const k of tri) roof.push(f.pts[k].x, at(f.h[k]), -f.pts[k].y);
        const mesh = (xyz: number[]) => new T.BufferGeometry().setAttribute("position", new T.Float32BufferAttribute(xyz, 3));
        add(mesh(wall));
        add(mesh(roof));
        tops.push({ geo: mesh(roof), idx });
      } else if (s.shape === "polygon") {
        const shape = new T.Shape(s.pts.map((p) => new T.Vector2(p.x, p.y)));
        add(new T.ExtrudeGeometry(shape, { depth: Math.max(0.5, high - low), bevelEnabled: false }).rotateX(-Math.PI / 2).translate(0, low, 0));
        tops.push({ geo: new T.ShapeGeometry(shape).rotateX(-Math.PI / 2).translate(0, low + Math.max(0.5, high - low), 0), idx });
      } else {
        s.pts.forEach((p, i) => {
          const g = s.grounds[i] ?? 0;
          add(new T.CylinderGeometry(0.5, 0.8, s.heightM, 6).translate(p.x, g + s.heightM / 2, -p.y));
        });
        for (let i = 1; i < s.pts.length; i++) {
          const a = new T.Vector3(s.pts[i - 1].x, (s.grounds[i - 1] ?? 0) + s.heightM, -s.pts[i - 1].y),
            b = new T.Vector3(s.pts[i].x, (s.grounds[i] ?? 0) + s.heightM, -s.pts[i].y),
            len = a.distanceTo(b);
          if (len < 0.01) continue;
          const seg = new T.CylinderGeometry(wire, wire, len, 4).rotateX(Math.PI / 2);
          seg.lookAt(b.clone().sub(a));
          add(seg.translate((a.x + b.x) / 2, (a.y + b.y) / 2, (a.z + b.z) / 2));
        }
      }
      // The keep-out bubble: a box along each span, from the lower end's ground up past the line's top by the clearance.
      const bb = s.bubble;
      if (bb && s.shape === "line") {
        for (let i = 1; i < s.pts.length; i++) {
          const a = s.pts[i - 1], b = s.pts[i], dx = b.x - a.x, dz = -(b.y - a.y), len = Math.hypot(dx, dz);
          if (len < 0.5) continue;
          const g0 = Math.min(s.grounds[i - 1] ?? 0, s.grounds[i] ?? 0), g1 = Math.max(s.grounds[i - 1] ?? 0, s.grounds[i] ?? 0) + bb.topAboveGroundM;
          const box = new T.BoxGeometry(len, Math.max(1, g1 - g0), bb.halfWidthM * 2).rotateY(Math.atan2(-dz, dx));
          boxes.push(box.translate((a.x + b.x) / 2, (g0 + g1) / 2, -(a.y + b.y) / 2));
        }
      }
    });
    if (parts.length) {
      const { geo, idxOf } = merge(parts);
      geo.setAttribute("color", new T.Float32BufferAttribute(new Float32Array(idxOf.length * 3), 3));
      const mesh = new T.Mesh(geo, this.builtLook);
      mesh.userData.idxOf = idxOf;
      this.built.add(mesh);
      this.shadeBuilt([]);
      // The roofs' photo coordinates match the terrain's: the picture covers extent(), north at the top.
      const { geo: top, idxOf: topOf } = merge(tops), b = this.extent(), at = top.getAttribute("position"), uv = new Float32Array(at.count * 2);
      for (let v = 0; v < at.count; v++) uv.set([(at.getX(v) - b.x0) / (b.x1 - b.x0), (-at.getZ(v) - b.y0) / (b.y1 - b.y0)], v * 2);
      top.setAttribute("uv", new T.BufferAttribute(uv, 2));
      this.roofs = new T.Mesh(top, this.roofLook);
      this.roofs.userData.idxOf = topOf; // clicking a roof picks its building
      this.roofs.visible = this.photo;
      this.built.add(this.roofs);
    } else this.roofs = undefined;
    if (boxes.length) this.bubbles.add(new T.Mesh(merge(boxes.map((geo) => ({ geo, idx: 0 }))).geo, this.bubbleLook));
    this.dirty = true;
  }
  /** Colours the structures, one entry per raised structure. */
  shadeBuilt(classes: Clearance[]) {
    const mesh = this.built.children[0] as T.Mesh | undefined;
    if (!mesh) return;
    const idxOf = mesh.userData.idxOf as Uint32Array,
      color = mesh.geometry.getAttribute("color") as T.BufferAttribute,
      arr = color.array as Float32Array;
    for (let v = 0; v < idxOf.length; v++) {
      const c = this.builtColors[classes[idxOf[v]] ?? "none"];
      arr[v * 3] = c.r;
      arr[v * 3 + 1] = c.g;
      arr[v * 3 + 2] = c.b;
    }
    color.needsUpdate = true;
    this.dirty = true;
  }
  /** Colours the crowns, one entry per planted tree. */
  shade(classes: Clearance[]) {
    if (!this.crowns) return;
    const c = new T.Color();
    classes.forEach((k, i) => this.crowns!.setColorAt(i, c.setHex(TREE_COLORS[k])));
    this.crowns.instanceColor!.needsUpdate = true;
    this.dirty = true;
  }
  drawPath(base: Pose[], pins: Pose[], curve: Pose[], active: number, sample: Sample, zoneLines: Pose[][]) {
    clear(this.routes);
    this.dots = [];
    const r = Math.max(0.28, this.size / 630);
    ribbon(this.routes, base, 0x9bc3d5, r * 0.85);
    for (const zone of zoneLines) line(this.routes, zone.map(vec), 0xff866f);
    line(this.routes, pins.map(vec), 0xffbd69, 0.94);
    ribbon(this.routes, curve, 0xd9c8b7, r);
    pins.forEach((p, i) => {
      const v = vec(p),
        g = sample(p.x, p.y).ground;
      const color = active === i ? 0xffbf59 : 0xf4f5f5;
      const dot = new T.Mesh(
        new T.SphereGeometry(r * (active === i ? 6 : 4), 12, 10),
        new T.MeshBasicMaterial({ color }),
      );
      dot.position.copy(v);
      this.routes.add(dot);
      this.dots.push(dot);
      if (g != null) line(this.routes, [v, new T.Vector3(v.x, g, v.z)], color, 0.6);
    });
    this.dirty = true;
  }
  /** Hidden stretches over the line, a post where the pilot stands and one at the suggested spot (if any). */
  drawSight(hidden: Array<Array<{ x: number; y: number; h: number }>>, stand: { x: number; y: number; h: number } | null, spot: { x: number; y: number; h: number } | null) {
    clear(this.sight);
    const r = Math.max(0.28, this.size / 630);
    for (const run of hidden) ribbon(this.sight, run as Pose[], SIGHT_COLORS.hidden, r * 1.6);
    const post = (p: { x: number; y: number; h: number }, color: number) => {
      // A post from the ground up past the eyes, tall enough to find from the overview.
      const top = new T.Vector3(p.x, p.h + Math.max(4, this.size / 45), -p.y);
      line(this.sight, [top, new T.Vector3(p.x, p.h - EYE_M, -p.y)], color);
      const dot = new T.Mesh(new T.SphereGeometry(r * 5, 12, 10), new T.MeshBasicMaterial({ color }));
      dot.position.copy(top);
      this.sight.add(dot);
    };
    if (stand) post(stand, SIGHT_COLORS.stand);
    if (spot) post(spot, SIGHT_COLORS.spot);
    this.dirty = true;
  }
  /** Empty arrays and a null sheet clear it. `quality` maps a margin to its colour. */
  drawSignal(
    sheet: Sheet | null,
    quality: (marginDb: number) => Quality,
    runs: Array<{ pts: Array<{ x: number; y: number; h: number }>; q: Quality }>,
    producers: Array<{ x: number; y: number; h: number; kind: "radio" | "power" | "wifi" }>,
  ) {
    clear(this.signal);
    const r = Math.max(0.28, this.size / 630);
    if (sheet) {
      // A see-through level sheet, a square per cell where its margin is known, coloured by link quality.
      const pos: number[] = [], col: number[] = [], c = new T.Color(), half = sheet.step / 2;
      for (let j = 0; j < sheet.rows; j++)
        for (let i = 0; i < sheet.cols; i++) {
          const v = sheet.margin[j * sheet.cols + i];
          if (Number.isNaN(v)) continue;
          const x = sheet.x0 + i * sheet.step, y = sheet.y0 + j * sheet.step;
          c.setHex(SIGNAL_COLORS[quality(v)]);
          for (const [dx, dy] of [[-1, -1], [1, -1], [1, 1], [-1, -1], [1, 1], [-1, 1]]) {
            pos.push(x + dx * half, sheet.h, -(y + dy * half));
            col.push(c.r, c.g, c.b);
          }
        }
      const geo = new T.BufferGeometry();
      geo.setAttribute("position", new T.Float32BufferAttribute(pos, 3));
      geo.setAttribute("color", new T.Float32BufferAttribute(col, 3));
      this.signal.add(new T.Mesh(geo, new T.MeshBasicMaterial({ vertexColors: true, transparent: true, opacity: 0.42, side: T.DoubleSide, depthWrite: false })));
    }
    for (const run of runs) ribbon(this.signal, run.pts as Pose[], SIGNAL_COLORS[run.q], r * 1.3);
    for (const p of producers) {
      const top = new T.Vector3(p.x, p.h + Math.max(6, this.size / 30), -p.y);
      line(this.signal, [top, new T.Vector3(p.x, p.h, -p.y)], SIGNAL_COLORS[p.kind]);
      const dot = new T.Mesh(new T.OctahedronGeometry(r * 6), new T.MeshBasicMaterial({ color: SIGNAL_COLORS[p.kind] }));
      dot.position.copy(top);
      this.signal.add(dot);
    }
    this.dirty = true;
  }
  /** Real flight tracks in runs of one link quality, and the spots where the link fell well below the estimate. */
  drawFlown(runs: Array<{ pts: Array<{ x: number; y: number; h: number }>; q: Quality | null }>, spots: Array<{ x: number; y: number; h: number }>) {
    clear(this.flown);
    const r = Math.max(0.5, this.size / 380);
    for (const run of runs) ribbon(this.flown, run.pts as Pose[], run.q ? SIGNAL_COLORS[run.q] : 0x8aa0b0, r);
    for (const s of spots) {
      const ring = new T.Mesh(new T.TorusGeometry(r * 9, r * 1.6, 8, 32), new T.MeshBasicMaterial({ color: SIGNAL_COLORS.lost }));
      ring.position.set(s.x, s.h, -s.y);
      ring.rotation.x = Math.PI / 2;
      this.flown.add(ring);
    }
    this.dirty = true;
  }
  pick(e: MouseEvent, add: boolean) {
    const b = this.renderer.domElement.getBoundingClientRect(),
      ray = new T.Raycaster();
    ray.setFromCamera(
      new T.Vector2((2 * (e.clientX - b.left)) / b.width - 1, 1 - (2 * (e.clientY - b.top)) / b.height),
      this.camera,
    );
    if (add && this.terrain) {
      // The first thing under the mouse: ground, a tree or a building.
      const hit = ray.intersectObjects([this.terrain, ...(this.canopy.visible ? this.canopy.children : []), ...(this.built.visible ? this.built.children : [])])[0];
      return hit ? { x: hit.point.x, y: -hit.point.z } : null;
    }
    if (add) return null;
    const hit = ray.intersectObjects(this.dots)[0];
    return hit ? this.dots.indexOf(hit.object as T.Mesh) : null;
  }
  /** The nearest thing under the mouse: a pin, a tree, a building or line, or the ground (with its spot). */
  hit(e: MouseEvent): { pin: number } | { tree: number } | { built: number } | { ground: { x: number; y: number } } | null {
    const b = this.renderer.domElement.getBoundingClientRect(),
      ray = new T.Raycaster();
    ray.setFromCamera(
      new T.Vector2((2 * (e.clientX - b.left)) / b.width - 1, 1 - (2 * (e.clientY - b.top)) / b.height),
      this.camera,
    );
    const targets: T.Object3D[] = [...this.dots];
    if (this.crowns && this.canopy.visible) targets.push(this.crowns);
    if (this.built.visible) targets.push(...this.built.children);
    if (this.terrain) targets.push(this.terrain);
    const h = ray.intersectObjects(targets, false)[0];
    if (!h) return null;
    if (this.dots.includes(h.object as T.Mesh)) return { pin: this.dots.indexOf(h.object as T.Mesh) };
    if (h.object === this.crowns && h.instanceId != null) return { tree: h.instanceId };
    if (h.object.userData.idxOf && h.face) return { built: (h.object.userData.idxOf as Uint32Array)[h.face.a] };
    return { ground: { x: h.point.x, y: -h.point.z } };
  }
  /** The spot under the mouse on the nearest thing (ground, a tree or a building), with its height. */
  spot(e: MouseEvent): { x: number; y: number; z: number } | null {
    const b = this.renderer.domElement.getBoundingClientRect(),
      ray = new T.Raycaster();
    ray.setFromCamera(new T.Vector2((2 * (e.clientX - b.left)) / b.width - 1, 1 - (2 * (e.clientY - b.top)) / b.height), this.camera);
    const targets: T.Object3D[] = [];
    if (this.crowns && this.canopy.visible) targets.push(this.crowns);
    if (this.built.visible) targets.push(...this.built.children);
    if (this.terrain) targets.push(this.terrain);
    const h = ray.intersectObjects(targets, false)[0];
    return h ? { x: h.point.x, y: -h.point.z, z: h.point.y } : null;
  }
  /** Draws a measurement (local metres, z up): a line through the points, closed for an outline, a drop line for height. */
  drawMarks(pts: { x: number; y: number; z: number }[], closed: boolean, vertical: boolean) {
    clear(this.marks);
    if (!pts.length) return (this.dirty = true);
    const v = (p: { x: number; y: number; z: number }) => new T.Vector3(p.x, p.z, -p.y);
    const look = (color: number) => new T.LineBasicMaterial({ color, depthTest: false, transparent: true });
    const add = (o: T.Object3D) => {
      o.renderOrder = 10;
      this.marks.add(o);
    };
    if (pts.length > 1) add(new T.Line(new T.BufferGeometry().setFromPoints([...pts.map(v), ...(closed ? [v(pts[0])] : [])]), look(0xffd27a)));
    if (vertical && pts.length === 2) {
      const [a, b] = pts[0].z >= pts[1].z ? pts : [pts[1], pts[0]];
      add(new T.Line(new T.BufferGeometry().setFromPoints([v(a), v({ x: a.x, y: a.y, z: b.z })]), look(0xb9c1bd)));
    }
    const r = Math.max(0.4, this.size / 450);
    for (const p of pts) {
      const dot = new T.Mesh(new T.SphereGeometry(r, 10, 8), new T.MeshBasicMaterial({ color: 0xffd27a, depthTest: false, transparent: true }));
      dot.position.copy(v(p));
      add(dot);
    }
    this.dirty = true;
  }
  /** Where a local position is in the overview, in CSS pixels from the stage's corner, or null off screen. */
  screenOf(p: { x: number; y: number; z: number }): { left: number; top: number } | null {
    const q = new T.Vector3(p.x, p.z, -p.y).project(this.camera);
    if (q.z > 1 || Math.abs(q.x) > 1 || Math.abs(q.y) > 1) return null;
    const el = this.renderer.domElement;
    return { left: ((q.x + 1) / 2) * el.clientWidth, top: ((1 - q.y) / 2) * el.clientHeight };
  }
  private drawFoot(p: Pose) {
    if (this.footOf === p || !this.sample) return;
    this.footOf = p;
    clear(this.foot);
    const sample = this.sample, { runs, clipped } = footprintRuns(p, (x, y) => sample(x, y).ground, this.drone);
    for (const run of runs) line(this.foot, run.map((q) => new T.Vector3(q.x, q.h + 0.4, -q.y)), 0xffd07a, clipped ? 0.45 : 1);
  }
  render(p: Pose, fpv: boolean) {
    const w = this.root.clientWidth,
      h = this.root.clientHeight;
    if (!w || !h) return;
    const r = this.renderer;
    this.tiles?.update([this.camera, this.lens], r);
    if (
      r.domElement.clientWidth !== w ||
      r.domElement.clientHeight !== h ||
      r.domElement.style.width !== w + "px"
    ) {
      r.setSize(w, h);
      this.camera.aspect = w / h;
      this.camera.updateProjectionMatrix();
    }
    this.orbit.enabled = !fpv;
    this.lens.position.copy(vec(p));
    this.lens.rotation.set((p.pitch * Math.PI) / 180, (-p.yaw * Math.PI) / 180, 0, "YXZ");
    this.aim.position.copy(this.lens.position);
    this.marker.position.copy(this.lens.position);
    this.aim.quaternion.copy(this.lens.quaternion);
    this.drawFoot(p);
    this.marker.visible = this.aim.visible = this.foot.visible = this.routes.visible = this.marks.visible = !fpv;
    r.setScissorTest(false);
    r.setViewport(0, 0, w, h);
    r.clear();
    if (!fpv) r.render(this.scene, this.camera);
    const iw = fpv ? Math.min(w, h * this.lens.aspect) : Math.min(246, w * 0.35),
      ih = iw / this.lens.aspect;
    const x = fpv ? (w - iw) / 2 : w - iw - 18,
      y = fpv ? (h - ih) / 2 : h - ih - 18;
    this.marker.visible = this.aim.visible = this.foot.visible = this.routes.visible = this.marks.visible = false;
    r.setScissorTest(true);
    r.setScissor(x, y, iw, ih);
    r.setViewport(x, y, iw, ih);
    r.setClearColor(0x1b1d1f);
    r.clear();
    r.render(this.scene, this.lens);
    r.setScissorTest(false);
    this.routes.visible = this.marks.visible = true;
    this.dirty = false;
  }
  dispose() {
    this.picture?.dispose();
    this.orbit.dispose();
    [this.land, this.grid, this.canopy, this.routes, this.marks, this.marker, this.aim, this.foot].forEach(clear);
    this.built.traverse((o) => o instanceof T.Mesh && o.geometry.dispose());
    this.builtLook.dispose();
    this.roofLook.dispose();
    this.renderer.dispose();
    this.renderer.forceContextLoss();
  }
}
