// Models viewer (W05-W07, W10, W11, W17): the planner's own WebGL point viewer. Orbit (drag), pan (right-drag or
// Shift+drag), zoom (wheel), reset and a top view. Colour by the file's RGB or by height; point size; a height clip;
// the coverage mask; ground drawn alone, in a swipe against the model (only when alignment allows), or side by side
// from the same angle. Points are drawn as they are: a gap in the data is a gap on screen, never filled.
// Plain WebGL 1 so it runs on older graphics; when WebGL isn't available the caller shows a plain message instead.

export interface Layer {
  xyz: Float32Array;
  /** 0..255 per channel, 3 per point. */
  rgb: Uint8Array;
  count: number;
}

export type ViewMode = "model" | "ground" | "swipe" | "side";

export interface ViewOptions {
  colour: "rgb" | "height";
  size: number;
  /** Height clip as shares 0..1 of the model's height range. */
  clipLow: number;
  clipHigh: number;
  mode: ViewMode;
  /** Swipe divider, 0..1 across the canvas. */
  split: number;
  /** Added to ground heights when the two sources don't share a height reference (side-by-side fallback only). */
  groundZOffset: number;
  showMask: boolean;
}

type Mat = Float32Array;
const mul = (a: Mat, b: Mat): Mat => {
  const o = new Float32Array(16);
  for (let i = 0; i < 4; i++) for (let j = 0; j < 4; j++) { let s = 0; for (let k = 0; k < 4; k++) s += a[k * 4 + j] * b[i * 4 + k]; o[i * 4 + j] = s; }
  return o;
};
const perspective = (fovy: number, aspect: number, near: number, far: number): Mat => {
  const f = 1 / Math.tan(fovy / 2), nf = 1 / (near - far);
  return new Float32Array([f / aspect, 0, 0, 0, 0, f, 0, 0, 0, 0, (far + near) * nf, -1, 0, 0, 2 * far * near * nf, 0]);
};
const ortho = (w: number, h: number, near: number, far: number): Mat =>
  new Float32Array([2 / w, 0, 0, 0, 0, 2 / h, 0, 0, 0, 0, -2 / (far - near), 0, 0, 0, -(far + near) / (far - near), 1]);
const lookAt = (eye: number[], t: number[], up: number[]): Mat => {
  const sub = (a: number[], b: number[]) => [a[0] - b[0], a[1] - b[1], a[2] - b[2]];
  const norm = (a: number[]) => { const l = Math.hypot(a[0], a[1], a[2]) || 1; return [a[0] / l, a[1] / l, a[2] / l]; };
  const cross = (a: number[], b: number[]) => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
  const dot = (a: number[], b: number[]) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
  const z = norm(sub(eye, t)), x = norm(cross(up, z)), y = cross(z, x);
  return new Float32Array([x[0], y[0], z[0], 0, x[1], y[1], z[1], 0, x[2], y[2], z[2], 0, -dot(x, eye), -dot(y, eye), -dot(z, eye), 1]);
};

const VS = `
attribute vec3 pos; attribute vec3 col;
uniform mat4 mvp; uniform float size; uniform float heightMode; uniform vec2 zr; uniform vec2 clip; uniform float zoff;
varying vec3 vc; varying float cut;
vec3 ramp(float t) {
  t = clamp(t, 0.0, 1.0);
  if (t < 0.25) return mix(vec3(0.16,0.27,0.63), vec3(0.16,0.59,0.35), t / 0.25);
  if (t < 0.5) return mix(vec3(0.16,0.59,0.35), vec3(0.86,0.82,0.31), (t - 0.25) / 0.25);
  if (t < 0.75) return mix(vec3(0.86,0.82,0.31), vec3(0.59,0.39,0.2), (t - 0.5) / 0.25);
  return mix(vec3(0.59,0.39,0.2), vec3(0.96,0.96,0.96), (t - 0.75) / 0.25);
}
void main() {
  vec3 p = pos + vec3(0.0, 0.0, zoff);
  cut = (pos.z < clip.x || pos.z > clip.y) ? 1.0 : 0.0;
  gl_Position = mvp * vec4(p, 1.0);
  gl_PointSize = size;
  vc = heightMode > 0.5 ? ramp((pos.z - zr.x) / max(zr.y - zr.x, 0.001)) : col;
}`;
const FS = `
precision mediump float;
varying vec3 vc; varying float cut;
void main() { if (cut > 0.5) discard; gl_FragColor = vec4(vc, 1.0); }`;

interface Buf { pos: WebGLBuffer; col: WebGLBuffer; count: number }

export class PointViewer {
  readonly canvas: HTMLCanvasElement;
  private gl: WebGLRenderingContext;
  private prog: WebGLProgram;
  private model: Buf | null = null;
  private ground: Buf | null = null;
  private mask: Buf | null = null;
  private bounds = { minX: -10, minY: -10, minZ: 0, maxX: 10, maxY: 10, maxZ: 10 };
  private yaw = -Math.PI / 4;
  private pitch = 0.6;
  private dist = 50;
  private target = [0, 0, 0];
  private top = false;
  private raf = 0;
  opts: ViewOptions = { colour: "rgb", size: 2, clipLow: 0, clipHigh: 1, mode: "model", split: 0.5, groundZOffset: 0, showMask: false };
  onChange?: () => void;

  /** Throws a plain error when WebGL isn't available. */
  constructor(canvas: HTMLCanvasElement) {
    this.canvas = canvas;
    const gl = canvas.getContext("webgl", { preserveDrawingBuffer: true, antialias: false }) as WebGLRenderingContext | null;
    if (!gl) throw new Error("This computer's graphics can't draw the 3D view (WebGL is off or missing). The model files are still in the project folder.");
    this.gl = gl;
    const sh = (type: number, src: string) => {
      const s = gl.createShader(type)!;
      gl.shaderSource(s, src); gl.compileShader(s);
      if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(`3D view shader: ${gl.getShaderInfoLog(s)}`);
      return s;
    };
    const p = gl.createProgram()!;
    gl.attachShader(p, sh(gl.VERTEX_SHADER, VS)); gl.attachShader(p, sh(gl.FRAGMENT_SHADER, FS)); gl.linkProgram(p);
    if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error("3D view program didn't link.");
    this.prog = p;
    this.bindInput();
  }

  private upload(l: Layer | null): Buf | null {
    if (!l || !l.count) return null;
    const gl = this.gl;
    const pos = gl.createBuffer()!, col = gl.createBuffer()!;
    gl.bindBuffer(gl.ARRAY_BUFFER, pos); gl.bufferData(gl.ARRAY_BUFFER, l.xyz.subarray(0, l.count * 3), gl.STATIC_DRAW);
    gl.bindBuffer(gl.ARRAY_BUFFER, col); gl.bufferData(gl.ARRAY_BUFFER, l.rgb.subarray(0, l.count * 3), gl.STATIC_DRAW);
    return { pos, col, count: l.count };
  }

  private drop(b: Buf | null): null { if (b) { this.gl.deleteBuffer(b.pos); this.gl.deleteBuffer(b.col); } return null; }

  setModel(l: Layer | null, bounds?: ViewerBounds): void {
    this.model = this.drop(this.model);
    this.model = this.upload(l);
    if (bounds) { this.bounds = { ...bounds }; this.reset(); }
    this.draw();
  }
  setGround(l: Layer | null): void { this.ground = this.drop(this.ground); this.ground = this.upload(l); this.draw(); }
  setMask(l: Layer | null): void { this.mask = this.drop(this.mask); this.mask = this.upload(l); this.draw(); }

  /** Fits the whole model in view at an angle. */
  reset(): void {
    const b = this.bounds;
    this.target = [(b.minX + b.maxX) / 2, (b.minY + b.maxY) / 2, (b.minZ + b.maxZ) / 2];
    this.dist = Math.max(5, Math.hypot(b.maxX - b.minX, b.maxY - b.minY, b.maxZ - b.minZ) * 1.1);
    this.yaw = -Math.PI / 4; this.pitch = 0.6; this.top = false;
    this.draw();
  }

  /** Straight down, north up (overhead). */
  topView(): void { this.top = true; this.pitch = Math.PI / 2 - 1e-3; this.yaw = -Math.PI / 2; this.draw(); }

  get isTop(): boolean { return this.top; }

  /** Camera state, to restore a saved angle. */
  get camera(): { yaw: number; pitch: number; dist: number; target: number[]; top: boolean } { return { yaw: this.yaw, pitch: this.pitch, dist: this.dist, target: [...this.target], top: this.top }; }
  set camera(c) { Object.assign(this, { yaw: c.yaw, pitch: c.pitch, dist: c.dist, target: [...c.target], top: c.top }); this.draw(); }

  private matrix(aspect: number): Mat {
    const t = this.target, cp = Math.cos(this.pitch);
    const eye = [t[0] + this.dist * cp * Math.cos(this.yaw), t[1] + this.dist * cp * Math.sin(this.yaw), t[2] + this.dist * Math.sin(this.pitch)];
    const view = lookAt(eye, t, this.top ? [0, 1, 0] : [0, 0, 1]);
    const proj = this.top ? ortho(this.dist * aspect, this.dist, 0.1, this.dist * 4) : perspective(Math.PI / 4, aspect, Math.max(0.05, this.dist / 1000), this.dist * 20);
    return mul(proj, view);
  }

  draw(): void {
    if (this.raf) return;
    this.raf = requestAnimationFrame(() => { this.raf = 0; this.render(); });
  }

  /** Draws now (for a picture export). */
  render(): void {
    const gl = this.gl, c = this.canvas, dpr = window.devicePixelRatio || 1;
    const w = Math.max(1, Math.round(c.clientWidth * dpr)), h = Math.max(1, Math.round(c.clientHeight * dpr));
    if (c.width !== w || c.height !== h) { c.width = w; c.height = h; }
    gl.disable(gl.SCISSOR_TEST);
    gl.viewport(0, 0, w, h);
    gl.clearColor(0.07, 0.08, 0.1, 1);
    gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
    gl.enable(gl.DEPTH_TEST);
    gl.useProgram(this.prog);
    const b = this.bounds, zr = [b.minZ, b.maxZ];
    const clip = [b.minZ + (b.maxZ - b.minZ) * this.opts.clipLow - 1e-3, this.opts.clipHigh >= 1 ? 1e9 : b.minZ + (b.maxZ - b.minZ) * this.opts.clipHigh + 1e-3];
    const u = (n: string) => gl.getUniformLocation(this.prog, n);
    gl.uniform1f(u("size"), this.opts.size * dpr);
    gl.uniform2f(u("zr"), zr[0], zr[1]);
    const drawBuf = (buf: Buf | null, heightMode: boolean, zoff: number, clipOn: boolean) => {
      if (!buf) return;
      gl.uniform1f(u("heightMode"), heightMode ? 1 : 0);
      gl.uniform1f(u("zoff"), zoff);
      gl.uniform2f(u("clip"), clipOn ? clip[0] : -1e9, clipOn ? clip[1] : 1e9);
      const pa = gl.getAttribLocation(this.prog, "pos"), ca = gl.getAttribLocation(this.prog, "col");
      gl.bindBuffer(gl.ARRAY_BUFFER, buf.pos); gl.enableVertexAttribArray(pa); gl.vertexAttribPointer(pa, 3, gl.FLOAT, false, 0, 0);
      gl.bindBuffer(gl.ARRAY_BUFFER, buf.col); gl.enableVertexAttribArray(ca); gl.vertexAttribPointer(ca, 3, gl.UNSIGNED_BYTE, true, 0, 0);
      gl.drawArrays(gl.POINTS, 0, buf.count);
    };
    const hm = this.opts.colour === "height";
    const view = (x: number, vw: number, scissor: boolean, what: "model" | "ground") => {
      gl.viewport(x, 0, vw, h);
      if (scissor) { gl.enable(gl.SCISSOR_TEST); gl.scissor(x, 0, vw, h); }
      gl.uniformMatrix4fv(u("mvp"), false, this.matrix(vw / h));
      if (what === "model") { drawBuf(this.model, hm, 0, true); if (this.opts.showMask) drawBuf(this.mask, false, 0, false); }
      else drawBuf(this.ground, false, this.opts.groundZOffset, false);
      gl.disable(gl.SCISSOR_TEST);
    };
    const m = this.opts.mode;
    if (m === "model") view(0, w, false, "model");
    else if (m === "ground") view(0, w, false, "ground");
    else if (m === "side") { const half = Math.floor(w / 2); view(0, half, true, "model"); view(half, w - half, true, "ground"); }
    else {
      const sx = Math.round(w * this.opts.split);
      gl.uniformMatrix4fv(u("mvp"), false, this.matrix(w / h));
      gl.enable(gl.SCISSOR_TEST);
      gl.scissor(0, 0, sx, h); drawBuf(this.model, hm, 0, true);
      gl.scissor(sx, 0, w - sx, h); gl.clear(gl.DEPTH_BUFFER_BIT); drawBuf(this.ground, false, this.opts.groundZOffset, false);
      gl.disable(gl.SCISSOR_TEST);
    }
    this.onChange?.();
  }

  private bindInput(): void {
    const c = this.canvas;
    let drag: { x: number; y: number; pan: boolean; split: boolean } | null = null;
    c.addEventListener("pointerdown", (e) => {
      const r = c.getBoundingClientRect();
      const onSplit = this.opts.mode === "swipe" && Math.abs(e.clientX - r.left - r.width * this.opts.split) < 24;
      drag = { x: e.clientX, y: e.clientY, pan: e.button === 2 || e.shiftKey, split: onSplit };
      c.setPointerCapture(e.pointerId);
    });
    c.addEventListener("pointermove", (e) => {
      if (!drag) return;
      const dx = e.clientX - drag.x, dy = e.clientY - drag.y;
      drag.x = e.clientX; drag.y = e.clientY;
      if (drag.split) { const r = c.getBoundingClientRect(); this.opts.split = Math.max(0.02, Math.min(0.98, (e.clientX - r.left) / r.width)); }
      else if (drag.pan) {
        const s = this.dist / Math.max(1, c.clientHeight);
        const rx = [-Math.sin(this.yaw), Math.cos(this.yaw)];
        const fx = this.top ? [0, 1] : [-Math.cos(this.yaw), -Math.sin(this.yaw)];
        const right = this.top ? [1, 0] : rx;
        this.target[0] -= (right[0] * dx - fx[0] * dy) * s;
        this.target[1] -= (right[1] * dx - fx[1] * dy) * s;
      } else if (!this.top) {
        this.yaw -= dx * 0.008;
        this.pitch = Math.max(-0.2, Math.min(Math.PI / 2 - 0.01, this.pitch + dy * 0.008));
      }
      this.draw();
    });
    const end = () => { drag = null; };
    c.addEventListener("pointerup", end);
    c.addEventListener("pointercancel", end);
    c.addEventListener("contextmenu", (e) => e.preventDefault());
    c.addEventListener("wheel", (e) => { e.preventDefault(); this.dist = Math.max(0.5, this.dist * Math.exp(e.deltaY * 0.0012)); this.draw(); }, { passive: false });
  }

  /** The canvas as PNG bytes, drawn from the current camera. */
  async png(): Promise<Uint8Array> {
    this.render();
    const blob = await new Promise<Blob | null>((r) => this.canvas.toBlob(r, "image/png"));
    if (!blob) throw new Error("The picture couldn't be made.");
    return new Uint8Array(await blob.arrayBuffer());
  }
}

export interface ViewerBounds { minX: number; minY: number; minZ: number; maxX: number; maxY: number; maxZ: number }
