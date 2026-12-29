// A plain WebGL 1 viewer for one equirectangular 360 picture: drag to look around, wheel to zoom, double-click to face
// north again. The picture is drawn by working out, for every screen pixel, which way it looks and reading that spot
// of the picture, so there is no sphere mesh and no seam. When WebGL isn't available the caller shows the flat picture.

const VS = `attribute vec2 p; varying vec2 v; void main() { v = p; gl_Position = vec4(p, 0.0, 1.0); }`;
const FS = `precision highp float;
varying vec2 v; uniform sampler2D tex; uniform float yaw, pitch, tanHalf, aspect;
void main() {
  vec3 d = normalize(vec3(v.x * tanHalf * aspect, 1.0, v.y * tanHalf));
  float cp = cos(pitch), sp = sin(pitch);
  d = vec3(d.x, d.y * cp - d.z * sp, d.y * sp + d.z * cp);
  float cy = cos(yaw), sy = sin(yaw);
  d = vec3(d.x * cy + d.y * sy, -d.x * sy + d.y * cy, d.z);
  float lon = atan(d.x, d.y), lat = asin(clamp(d.z, -1.0, 1.0));
  gl_FragColor = texture2D(tex, vec2(lon / 6.2831853 + 0.5, 0.5 - lat / 3.1415927));
}`;

const COMPASS = ["north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest"];

export class PanoViewer {
  yaw = 0;
  pitch = 0;
  fovDeg = 75;
  /** Called after every move with the way the view faces, in words. */
  onView?: (facing: string) => void;
  private gl: WebGLRenderingContext;
  private prog: WebGLProgram;
  private tex: WebGLTexture | null = null;
  private raf = 0;

  /** Throws when WebGL isn't available. */
  constructor(readonly canvas: HTMLCanvasElement) {
    const gl = canvas.getContext("webgl", { antialias: false, preserveDrawingBuffer: true });
    if (!gl) throw new Error("WebGL isn't available on this PC.");
    this.gl = gl;
    const sh = (type: number, src: string) => { const s = gl.createShader(type)!; gl.shaderSource(s, src); gl.compileShader(s); return s; };
    this.prog = gl.createProgram()!;
    gl.attachShader(this.prog, sh(gl.VERTEX_SHADER, VS)); gl.attachShader(this.prog, sh(gl.FRAGMENT_SHADER, FS));
    gl.linkProgram(this.prog);
    if (!gl.getProgramParameter(this.prog, gl.LINK_STATUS)) throw new Error("The 360 viewer couldn't start.");
    gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), gl.STATIC_DRAW);
    let drag: { x: number; y: number } | null = null;
    canvas.addEventListener("pointerdown", (e) => { drag = { x: e.clientX, y: e.clientY }; canvas.setPointerCapture(e.pointerId); });
    canvas.addEventListener("pointerup", () => { drag = null; });
    canvas.addEventListener("pointermove", (e) => {
      if (!drag) return;
      const k = (this.fovDeg * Math.PI) / 180 / Math.max(1, canvas.clientHeight);
      this.yaw -= (e.clientX - drag.x) * k; this.pitch += (e.clientY - drag.y) * k;
      drag = { x: e.clientX, y: e.clientY };
      this.draw();
    });
    canvas.addEventListener("wheel", (e) => { e.preventDefault(); this.fovDeg = Math.min(110, Math.max(25, this.fovDeg * Math.exp(e.deltaY * 0.001))); this.draw(); }, { passive: false });
    canvas.addEventListener("dblclick", () => { this.yaw = 0; this.pitch = 0; this.fovDeg = 75; this.draw(); });
    canvas.tabIndex = 0;
    canvas.addEventListener("keydown", (e) => {
      const step = 5 * (Math.PI / 180), keys: Record<string, () => void> = { ArrowLeft: () => (this.yaw -= step), ArrowRight: () => (this.yaw += step), ArrowUp: () => (this.pitch += step), ArrowDown: () => (this.pitch -= step) };
      if (keys[e.key]) { e.preventDefault(); keys[e.key](); this.draw(); }
    });
  }

  /** The largest picture this PC's graphics can hold (pixels across). */
  get maxSide(): number { return this.gl.getParameter(this.gl.MAX_TEXTURE_SIZE) as number; }

  /** Shows a picture. It must already be a power of two wide and half as tall (the page shrinks it to fit maxSide). */
  setPicture(src: TexImageSource): void {
    const gl = this.gl;
    if (this.tex) gl.deleteTexture(this.tex);
    this.tex = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, this.tex);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGB, gl.RGB, gl.UNSIGNED_BYTE, src);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.REPEAT);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
    this.draw();
  }

  draw(): void {
    cancelAnimationFrame(this.raf);
    this.raf = requestAnimationFrame(() => {
      const gl = this.gl, c = this.canvas, dpr = window.devicePixelRatio || 1;
      const w = Math.max(1, Math.round(c.clientWidth * dpr)), h = Math.max(1, Math.round(c.clientHeight * dpr));
      if (c.width !== w || c.height !== h) { c.width = w; c.height = h; }
      this.pitch = Math.max(-Math.PI / 2, Math.min(Math.PI / 2, this.pitch));
      gl.viewport(0, 0, w, h);
      gl.clearColor(0.07, 0.08, 0.1, 1); gl.clear(gl.COLOR_BUFFER_BIT);
      if (!this.tex) return;
      gl.useProgram(this.prog);
      const loc = gl.getAttribLocation(this.prog, "p");
      gl.enableVertexAttribArray(loc); gl.vertexAttribPointer(loc, 2, gl.FLOAT, false, 0, 0);
      const u = (n: string) => gl.getUniformLocation(this.prog, n);
      gl.uniform1f(u("yaw"), this.yaw); gl.uniform1f(u("pitch"), this.pitch);
      gl.uniform1f(u("tanHalf"), Math.tan((this.fovDeg * Math.PI) / 360)); gl.uniform1f(u("aspect"), w / h);
      gl.drawArrays(gl.TRIANGLES, 0, 3);
      const deg = ((((this.yaw * 180) / Math.PI) % 360) + 360) % 360;
      const tilt = Math.round((this.pitch * 180) / Math.PI);
      this.onView?.(`Facing ${COMPASS[Math.round(deg / 45) % 8]}, ${tilt === 0 ? "level" : tilt > 0 ? `${tilt}° up` : `${-tilt}° down`}`);
    });
  }

  dispose(): void {
    cancelAnimationFrame(this.raf);
    if (this.tex) this.gl.deleteTexture(this.tex);
    this.tex = null;
    // Chromium keeps ~16 live WebGL contexts and then drops the oldest, which can be the Models point viewer
    this.gl.getExtension("WEBGL_lose_context")?.loseContext();
  }
}

/** The picture as a canvas a power of two wide, half as tall, no wider than maxSide (WebGL 1 wraps only such sizes). */
export function fitForViewer(img: ImageBitmap, maxSide: number): OffscreenCanvas | ImageBitmap {
  const w = Math.min(maxSide, 2 ** Math.round(Math.log2(Math.max(256, img.width))));
  if (w === img.width && img.height === w / 2) return img;
  const c = new OffscreenCanvas(w, w / 2);
  c.getContext("2d")!.drawImage(img, 0, 0, w, w / 2);
  return c;
}
