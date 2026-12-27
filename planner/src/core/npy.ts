// A small reader for NumPy .npy files, as the Planetary Computer data API (TiTiler) sends map tiles in its "npy" format.
// Pure: no DOM, no Electron, so it is unit tested in Node.
//
// Format (numpy.lib.format): the magic bytes \x93NUMPY, a major and minor version byte, a header length (2 bytes
// little-endian in version 1, 4 bytes in versions 2 and 3), then a Python dict literal such as
// {'descr': '<f4', 'fortran_order': False, 'shape': (2, 256, 256), } padded with spaces and a newline, then the raw data.
//
// TiTiler puts the data band(s) first and a mask band last (mask 0 = no data, 255 = data). For shape (b, H, W) with
// b >= 2, band 0 is the data and the last band the mask; for (H, W) or (1, H, W) there is no mask. NaN, -9999 and other
// huge negative values are "no data" too. The result is one Float32Array with NaN wherever there is no data.

export interface NpyHeader {
  descr: string;
  fortranOrder: boolean;
  shape: number[];
  /** Byte offset of the first data byte. */
  dataOffset: number;
}

export interface NpyBand {
  width: number;
  height: number;
  /** Rows from the top; NaN = no data. */
  values: Float32Array;
  /** The array's element type as the file gave it, e.g. "<f4". */
  descr: string;
  /** Number of bands in the file, the mask band included. */
  bands: number;
}

/** Values at or below this are "no data" (nodata markers like -9999, -3.4e38). */
export const NODATA_BELOW = -1000;
/** Largest array this reader accepts (elements), so a damaged header can't make it allocate gigabytes. */
const MAX_ELEMENTS = 4 * 1024 * 1024;

const MAGIC = [0x93, 0x4e, 0x55, 0x4d, 0x50, 0x59]; // \x93NUMPY

interface DType { size: number; read: (v: DataView, off: number) => number }

function dtype(descr: string): DType | null {
  const m = /^([<>|=]?)([fiub])(\d+)$/.exec(descr);
  if (!m) return null;
  const order = m[1] === ">" ? "big" : "little"; // "=" and "|" mean native/not applicable; numpy files are little-endian in practice
  const le = order === "little";
  const kind = m[2], size = Number(m[3]);
  if (kind === "f" && size === 4) return { size, read: (v, o) => v.getFloat32(o, le) };
  if (kind === "f" && size === 8) return { size, read: (v, o) => v.getFloat64(o, le) };
  if (kind === "u" && size === 1) return { size, read: (v, o) => v.getUint8(o) };
  if (kind === "b" && size === 1) return { size, read: (v, o) => v.getUint8(o) };
  if (kind === "i" && size === 1) return { size, read: (v, o) => v.getInt8(o) };
  if (kind === "u" && size === 2) return { size, read: (v, o) => v.getUint16(o, le) };
  if (kind === "i" && size === 2) return { size, read: (v, o) => v.getInt16(o, le) };
  if (kind === "u" && size === 4) return { size, read: (v, o) => v.getUint32(o, le) };
  if (kind === "i" && size === 4) return { size, read: (v, o) => v.getInt32(o, le) };
  return null;
}

/** Reads the header. Throws an Error with a plain reason when the bytes aren't a usable .npy file. */
export function parseNpyHeader(bytes: Uint8Array): NpyHeader {
  if (bytes.length < 10 || MAGIC.some((b, i) => bytes[i] !== b)) throw new Error("not a NumPy file");
  const major = bytes[6];
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  let len: number, start: number;
  if (major === 1) { len = view.getUint16(8, true); start = 10; }
  else if (major === 2 || major === 3) {
    if (bytes.length < 12) throw new Error("NumPy header cut short");
    len = view.getUint32(8, true); start = 12;
  } else throw new Error(`NumPy file version ${major} isn't supported`);
  if (start + len > bytes.length) throw new Error("NumPy header cut short");
  const text = new TextDecoder(major === 3 ? "utf-8" : "latin1").decode(bytes.subarray(start, start + len));
  const descr = /'descr'\s*:\s*'([^']*)'/.exec(text)?.[1];
  const fortran = /'fortran_order'\s*:\s*(True|False)/.exec(text)?.[1];
  const shapeText = /'shape'\s*:\s*\(([^)]*)\)/.exec(text)?.[1];
  if (descr === undefined || fortran === undefined || shapeText === undefined) throw new Error("NumPy header is damaged");
  const shape = shapeText.split(",").map((s) => s.trim()).filter((s) => s !== "").map(Number);
  if (shape.some((n) => !Number.isInteger(n) || n < 0)) throw new Error("NumPy header has a bad shape");
  return { descr, fortranOrder: fortran === "True", shape, dataOffset: start + len };
}

/**
 * The data band of a .npy tile as Float32 with NaN for no data (mask 0, NaN, or at/below NODATA_BELOW).
 * Throws an Error with a plain reason when it can't be read.
 */
export function parseNpyTile(bytes: Uint8Array): NpyBand {
  const hd = parseNpyHeader(bytes);
  if (hd.fortranOrder) throw new Error("NumPy file in Fortran order isn't supported");
  const dt = dtype(hd.descr);
  if (!dt) throw new Error(`NumPy element type ${hd.descr} isn't supported`);
  let bands: number, height: number, width: number;
  if (hd.shape.length === 2) [bands, height, width] = [1, hd.shape[0], hd.shape[1]];
  else if (hd.shape.length === 3) [bands, height, width] = hd.shape as [number, number, number];
  else throw new Error(`NumPy array of ${hd.shape.length} dimensions isn't a map tile`);
  if (bands < 1 || width < 1 || height < 1) throw new Error("NumPy tile is empty");
  const n = width * height;
  if (n * bands > MAX_ELEMENTS) throw new Error("NumPy tile is too large");
  const need = hd.dataOffset + n * bands * dt.size;
  if (bytes.length < need) throw new Error("NumPy data cut short");
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const values = new Float32Array(n);
  const maskOff = bands >= 2 ? hd.dataOffset + (bands - 1) * n * dt.size : -1;
  for (let i = 0; i < n; i++) {
    const v = dt.read(view, hd.dataOffset + i * dt.size);
    const masked = maskOff >= 0 && dt.read(view, maskOff + i * dt.size) === 0;
    values[i] = masked || !Number.isFinite(v) || v <= NODATA_BELOW ? NaN : v;
  }
  return { width, height, values, descr: hd.descr, bands };
}

/** True for element types that can hold heights (floats and signed integers), not rendered colours (unsigned bytes). */
export function isHeightType(descr: string): boolean {
  return /^[<>|=]?(f(4|8)|i(2|4))$/.test(descr);
}

/**
 * Halves a tile's size, keeping the highest of each 2x2 block, so a lidar tile takes a quarter of the memory without
 * ever lowering a height. A block with any no-data cell is no data (unknown is never made to look known).
 * Odd edges keep their last row or column on its own.
 */
export function poolMax2(values: Float32Array, width: number, height: number): { width: number; height: number; values: Float32Array } {
  const w2 = Math.ceil(width / 2), h2 = Math.ceil(height / 2);
  const out = new Float32Array(w2 * h2);
  for (let j = 0; j < h2; j++) for (let i = 0; i < w2; i++) {
    let best = -Infinity, nodata = false;
    for (let dj = 0; dj < 2; dj++) for (let di = 0; di < 2; di++) {
      const x = 2 * i + di, y = 2 * j + dj;
      if (x >= width || y >= height) continue;
      const v = values[y * width + x];
      if (!Number.isFinite(v)) nodata = true; else if (v > best) best = v;
    }
    out[j * w2 + i] = nodata || best === -Infinity ? NaN : best;
  }
  return { width: w2, height: h2, values: out };
}

/** Builds a .npy file (version 1). For tests and fixtures. */
export function buildNpy(descr: string, shape: number[], data: ArrayLike<number>, version = 1): Uint8Array {
  const dt = dtype(descr);
  if (!dt) throw new Error(`unsupported ${descr}`);
  let header = `{'descr': '${descr}', 'fortran_order': False, 'shape': (${shape.join(", ")}${shape.length === 1 ? "," : ""}), }`;
  const pre = version === 1 ? 10 : 12;
  const total = Math.ceil((pre + header.length + 1) / 64) * 64;
  header = header.padEnd(total - pre - 1, " ") + "\n";
  const n = shape.reduce((a, b) => a * b, 1);
  const out = new Uint8Array(pre + header.length + n * dt.size);
  out.set(MAGIC, 0);
  out[6] = version; out[7] = 0;
  const v = new DataView(out.buffer);
  if (version === 1) v.setUint16(8, header.length, true); else v.setUint32(8, header.length, true);
  for (let i = 0; i < header.length; i++) out[pre + i] = header.charCodeAt(i);
  const base = pre + header.length;
  const le = !descr.startsWith(">");
  for (let i = 0; i < n; i++) {
    const x = data[i], o = base + i * dt.size;
    const k = descr.replace(/^[<>|=]/, "");
    if (k === "f4") v.setFloat32(o, x, le);
    else if (k === "f8") v.setFloat64(o, x, le);
    else if (k === "u1" || k === "b1") v.setUint8(o, x);
    else if (k === "i1") v.setInt8(o, x);
    else if (k === "u2") v.setUint16(o, x, le);
    else if (k === "i2") v.setInt16(o, x, le);
    else if (k === "u4") v.setUint32(o, x, le);
    else if (k === "i4") v.setInt32(o, x, le);
  }
  return out;
}
