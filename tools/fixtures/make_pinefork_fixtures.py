#!/usr/bin/env python3
"""Builds the small Pine Fork stereo fixtures under planner/test/fixtures/pinefork/ from Astra's synthetic demo.

Python 3 standard library only. Not part of the planner build. Run with -I and pass paths:

    python3 -I tools/fixtures/make_pinefork_fixtures.py <Pine-Fork-Demo dir> planner/test/fixtures/pinefork

Writes:
  left.gray.gz, right.gray.gz  the stereo pair, 2x box-downsampled to 576x384 grey (1 byte per pixel, rows from the top)
  truth-dsm.i16.gz             visible top surface, max height per 0.5 m cell, int16 centimetres little-endian
                               (rows from the north), -32768 = no sample
  ground.i16.gz                bare ground at 1 m spacing (grid nodes), int16 centimetres, rows from the north
  meta.json                    sizes, grid origins and the camera poses / intrinsics at half size
"""
import gzip
import json
import os
import struct
import sys
import zlib

# Window of the truth grids (local metres, x east, y north): the stereo footprint with margin.
WEST, EAST, SOUTH, NORTH = -100.0, 100.0, -80.0, 60.0
DSM_CELL = 0.5
NODATA = -32768


def read_png_rgb(path):
    data = open(path, "rb").read()
    assert data[:8] == b"\x89PNG\r\n\x1a\n", "not a PNG"
    pos, idat, w = 8, [], None
    while pos < len(data):
        (n,) = struct.unpack(">I", data[pos:pos + 4])
        typ = data[pos + 4:pos + 8]
        body = data[pos + 8:pos + 8 + n]
        pos += 12 + n
        if typ == b"IHDR":
            w, h, depth, ctype, _, _, interlace = struct.unpack(">IIBBBBB", body)
            assert depth == 8 and ctype == 2 and interlace == 0, "expects 8-bit RGB, not interlaced"
        elif typ == b"IDAT":
            idat.append(body)
        elif typ == b"IEND":
            break
    raw = zlib.decompress(b"".join(idat))
    bpp, stride = 3, w * 3
    out = bytearray(h * stride)
    prev = bytearray(stride)
    for y in range(h):
        f = raw[y * (stride + 1)]
        line = bytearray(raw[y * (stride + 1) + 1:(y + 1) * (stride + 1)])
        for i in range(stride):
            a = line[i - bpp] if i >= bpp else 0
            b = prev[i]
            c = prev[i - bpp] if i >= bpp else 0
            if f == 1:
                line[i] = (line[i] + a) & 255
            elif f == 2:
                line[i] = (line[i] + b) & 255
            elif f == 3:
                line[i] = (line[i] + ((a + b) >> 1)) & 255
            elif f == 4:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                line[i] = (line[i] + pr) & 255
        out[y * stride:(y + 1) * stride] = line
        prev = line
    return w, h, out


def half_gray(w, h, rgb):
    W, H = w // 2, h // 2
    g = bytearray(W * H)
    for y in range(H):
        for x in range(W):
            s = 0.0
            for dy in (0, 1):
                for dx in (0, 1):
                    k = ((2 * y + dy) * w + 2 * x + dx) * 3
                    s += 0.299 * rgb[k] + 0.587 * rgb[k + 1] + 0.114 * rgb[k + 2]
            g[y * W + x] = min(255, int(s / 4 + 0.5))
    return W, H, g


def write_gz(path, data):
    with open(path, "wb") as f:
        f.write(gzip.compress(data, 9, mtime=0))


def read_ply_xyz(path):
    b = open(path, "rb").read()
    i = b.index(b"end_header\n") + len(b"end_header\n")
    n = (len(b) - i) // 15
    return [struct.unpack_from("<fff", b, i + 15 * k) for k in range(n)]


def main(src, dst):
    os.makedirs(dst, exist_ok=True)
    cams = json.load(open(os.path.join(src, "Stereo", "Cameras-and-checks.json")))
    for name in ("left", "right"):
        w, h, rgb = read_png_rgb(os.path.join(src, "Stereo", name + ".png"))
        W, H, g = half_gray(w, h, rgb)
        write_gz(os.path.join(dst, name + ".gray.gz"), bytes(g))

    cols = int(round((EAST - WEST) / DSM_CELL))
    rows = int(round((NORTH - SOUTH) / DSM_CELL))
    dsm = [NODATA] * (cols * rows)
    for x, y, z in read_ply_xyz(os.path.join(src, "Pine-Fork-Visible.ply")):
        i = int((x - WEST) // DSM_CELL)
        j = int((NORTH - y) // DSM_CELL)
        if 0 <= i < cols and 0 <= j < rows:
            v = int(round(z * 100))
            if v > dsm[j * cols + i]:
                dsm[j * cols + i] = v
    write_gz(os.path.join(dst, "truth-dsm.i16.gz"), struct.pack("<%dh" % len(dsm), *dsm))

    gcols, grows = int(EAST - WEST) + 1, int(NORTH - SOUTH) + 1
    ground = [NODATA] * (gcols * grows)
    for x, y, z in read_ply_xyz(os.path.join(src, "Pine-Fork-Ground.ply")):
        i, j = int(round(x - WEST)), int(round(NORTH - y))
        if 0 <= i < gcols and 0 <= j < grows and abs(x - WEST - i) < 0.01 and abs(NORTH - y - j) < 0.01:
            ground[j * gcols + i] = int(round(z * 100))
    assert NODATA not in ground, "ground grid has holes"
    write_gz(os.path.join(dst, "ground.i16.gz"), struct.pack("<%dh" % len(ground), *ground))

    meta = {
        "about": "Synthetic Pine Fork stereo pair (fictional scene, no real place). Built by tools/fixtures/make_pinefork_fixtures.py.",
        "image": {"width": W, "height": H, "fx": cams["fx_px"] / 2, "fy": cams["fy_px"] / 2,
                  "cx": (cams["cx_px"] + 0.5) / 2 - 0.5, "cy": (cams["cy_px"] + 0.5) / 2 - 0.5,
                  "axes": "right +east, down -north, optical axis down; pixel 0,0 centre of the upper left pixel"},
        "left_center_m": cams["left_center_m"], "right_center_m": cams["right_center_m"],
        "dsm": {"west": WEST, "north": NORTH, "cellM": DSM_CELL, "cols": cols, "rows": rows, "nodata": NODATA},
        "ground": {"west": WEST, "north": NORTH, "stepM": 1.0, "cols": gcols, "rows": grows},
    }
    with open(os.path.join(dst, "meta.json"), "w") as f:
        json.dump(meta, f, indent=2)
        f.write("\n")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
