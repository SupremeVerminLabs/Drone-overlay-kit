"""Finds printed ArUco ground markers in survey photos and writes an OpenDroneMap gcp_list.txt for the planner's Models.

Two commands:
  print   writes one PNG per marker to print and lay out on the ground.
  find    looks for those markers in a folder of photos and writes gcp_list.txt (and markers_found.csv to check by eye).

Never changes the photos. Pixel positions are in the photo's stored pixels (EXIF rotation ignored), as OpenDroneMap reads them.
Detection is OpenCV's ArUco detector; the approach follows aruco-geobits (MIT) and Find-GCP, but no code is copied from them.
"""
import argparse
import csv
import re
import sys
from pathlib import Path

import cv2
import numpy as np

DICTS = {"4x4_50": cv2.aruco.DICT_4X4_50, "4x4_100": cv2.aruco.DICT_4X4_100, "5x5_50": cv2.aruco.DICT_5X5_50, "6x6_50": cv2.aruco.DICT_6X6_50}
PHOTO_SUFFIXES = (".jpg", ".jpeg", ".png", ".tif", ".tiff")


def dictionary(name):
    return cv2.aruco.getPredefinedDictionary(DICTS[name])


def detector(name):
    params = cv2.aruco.DetectorParameters()
    params.cornerRefinementMethod = cv2.aruco.CORNER_REFINE_SUBPIX
    # small markers in a 12-48 MP frame: allow a perimeter down to about 40 px
    params.minMarkerPerimeterRate = 0.005
    return cv2.aruco.ArucoDetector(dictionary(name), params)


def parse_ids(text):
    """'0-3,7' -> [0, 1, 2, 3, 7]"""
    out = []
    for part in text.split(","):
        a, _, b = part.strip().partition("-")
        out.extend(range(int(a), int(b or a) + 1))
    return out


def read_points(path):
    """The surveyed points: first line the map reference (as gcp_list.txt), then 'id x y z [name]' per line."""
    lines = [l.strip() for l in Path(path).read_text(encoding="utf-8-sig").splitlines()]
    lines = [l for l in lines if l and not l.startswith("#")]
    if not lines:
        raise ValueError("The points file is empty.")
    header, points = lines[0], {}
    for n, line in enumerate(lines[1:], start=2):
        f = line.split()
        try:
            mid, x, y, z = int(f[0]), float(f[1]), float(f[2]), float(f[3])
        except (IndexError, ValueError):
            raise ValueError(f"Line {n} of the points file isn't 'id x y z [name]': {line}")
        if mid in points:
            raise ValueError(f"Marker {mid} is in the points file twice.")
        points[mid] = (x, y, z, f[4] if len(f) > 4 else f"gcp{mid}")
    if re.fullmatch(r"EPSG:4326", header, re.I) and any(abs(x) <= 90 < abs(y) for x, y, _, _ in points.values()):
        raise ValueError("With EPSG:4326 the first number is the longitude and the second the latitude; these look swapped.")
    return header, points


def find_in_image(det, path):
    """[(marker id, centre x, centre y, side in px)] for one photo."""
    gray = cv2.imread(str(path), cv2.IMREAD_GRAYSCALE | cv2.IMREAD_IGNORE_ORIENTATION)
    if gray is None:
        return None
    corners, ids, _ = det.detectMarkers(gray)
    if ids is None:
        return []
    out = []
    for c, i in zip(corners, ids.ravel()):
        pts = c.reshape(4, 2)
        side = float(np.mean(np.linalg.norm(pts - np.roll(pts, 1, axis=0), axis=1)))
        cx, cy = pts.mean(axis=0)
        out.append((int(i), float(cx), float(cy), side))
    return out


def find(photos, points_file, out_dir, dict_name="4x4_50", log=print):
    header, points = read_points(points_file)
    det = detector(dict_name)
    paths = sorted(p for p in Path(photos).iterdir() if p.suffix.lower() in PHOTO_SUFFIXES)
    if not paths:
        raise ValueError("No photos (JPG, PNG or TIFF) in that folder.")
    found, unread, unknown = [], [], {}
    for p in paths:
        hits = find_in_image(det, p)
        if hits is None:
            unread.append(p.name)
            continue
        for mid, cx, cy, side in hits:
            if mid in points:
                found.append((p.name, mid, cx, cy, side))
            else:
                unknown.setdefault(mid, []).append(p.name)
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    with open(out / "gcp_list.txt", "w", encoding="utf-8", newline="\n") as f:
        f.write(header + "\n")
        for name, mid, cx, cy, _ in found:
            x, y, z, label = points[mid]
            f.write(f"{x} {y} {z} {cx:.2f} {cy:.2f} {name} {label}\n")
    with open(out / "markers_found.csv", "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f)
        w.writerow(["photo", "marker_id", "point", "pixel_x", "pixel_y", "marker_side_px"])
        for name, mid, cx, cy, side in found:
            w.writerow([name, mid, points[mid][3], f"{cx:.2f}", f"{cy:.2f}", f"{side:.1f}"])
    per = {mid: sum(1 for r in found if r[1] == mid) for mid in points}
    log(f"Looked at {len(paths)} photos: {len(found)} marks of {sum(1 for n in per.values() if n)} of {len(points)} points.")
    for mid, n in sorted(per.items()):
        if n == 0:
            log(f"  {points[mid][3]} (marker {mid}) wasn't found in any photo.")
        elif n < 3:
            log(f"  {points[mid][3]} (marker {mid}) is in only {n} photo{'s' if n > 1 else ''}; 3 or more fit better.")
    for mid, names in sorted(unknown.items()):
        log(f"  Marker {mid} was seen in {len(names)} photo(s) but isn't in the points file, so it was left out.")
    if unread:
        log(f"  {len(unread)} file(s) couldn't be read: {', '.join(unread[:5])}")
    log(f"Wrote {out / 'gcp_list.txt'}. Check a few rows of markers_found.csv against the photos before you build.")
    return found


def print_markers(ids, out_dir, dict_name="4x4_50", px=1200):
    """One PNG per marker: the marker with a white border and its number under it. Print without scaling."""
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    d = dictionary(dict_name)
    border = px // 6
    for mid in ids:
        m = cv2.aruco.generateImageMarker(d, mid, px)
        page = np.full((px + 3 * border, px + 2 * border), 255, np.uint8)
        page[border:border + px, border:border + px] = m
        cv2.putText(page, f"{dict_name} id {mid}", (border, px + border * 2 + border // 3), cv2.FONT_HERSHEY_SIMPLEX, px / 600, 0, max(2, px // 300))
        cv2.imwrite(str(out / f"marker_{dict_name}_{mid:03d}.png"), page)
    return len(ids)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("print", help="write marker PNGs to print")
    p.add_argument("--ids", default="0-9", help="marker numbers, e.g. 0-9 or 0,2,5")
    p.add_argument("--out", type=Path, default=Path("markers"))
    p.add_argument("--dict", choices=DICTS, default="4x4_50")
    f = sub.add_parser("find", help="find markers in photos and write gcp_list.txt")
    f.add_argument("photos", type=Path)
    f.add_argument("points", type=Path, help="first line the map reference (e.g. EPSG:4326), then 'id x y z [name]' lines")
    f.add_argument("--out", type=Path, default=Path("gcp"))
    f.add_argument("--dict", choices=DICTS, default="4x4_50")
    a = ap.parse_args(argv)
    try:
        if a.cmd == "print":
            n = print_markers(parse_ids(a.ids), a.out, a.dict)
            print(f"Wrote {n} marker PNGs to {a.out}. Print so the black square is about 60 cm (2 ft) across for flights at 60 m (200 ft), half that at 30 m (100 ft).")
        else:
            find(a.photos, a.points, a.out, a.dict)
    except ValueError as e:
        print(e, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
