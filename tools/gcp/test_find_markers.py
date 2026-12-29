"""Self-check for find_markers.py: python3 tools/gcp/test_find_markers.py (needs numpy and opencv-python-headless)."""
import sys
import tempfile
from pathlib import Path

import cv2
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import find_markers as fm  # noqa: E402


def photo(path, markers, size=(3000, 4000), seed=0):
    """A grey, noisy 'field' with markers pasted at (id, centre x, centre y, side px, angle deg); saved as JPEG."""
    rng = np.random.default_rng(seed)
    img = (rng.normal(110, 25, size)).clip(0, 255).astype(np.uint8)
    img = cv2.GaussianBlur(img, (5, 5), 0)
    d = fm.dictionary("4x4_50")
    for mid, cx, cy, side, ang in markers:
        # a white sheet around the marker, as printed
        m = cv2.aruco.generateImageMarker(d, mid, 600)
        sheet = np.full((800, 800), 255, np.uint8)
        sheet[100:700, 100:700] = m
        k = side / 600.0
        rot = cv2.getRotationMatrix2D((400, 400), ang, k)
        rot[:, 2] += (cx - 400, cy - 400)
        warped = cv2.warpAffine(sheet, rot, (size[1], size[0]), flags=cv2.INTER_AREA, borderValue=0)
        mask = cv2.warpAffine(np.full((800, 800), 255, np.uint8), rot, (size[1], size[0]), flags=cv2.INTER_NEAREST, borderValue=0)
        img[mask > 0] = warped[mask > 0]
    img = cv2.GaussianBlur(img, (3, 3), 0)
    cv2.imwrite(str(path), img, [cv2.IMWRITE_JPEG_QUALITY, 90])


def main():
    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        photos = tmp / "photos"; photos.mkdir()
        photo(photos / "DJI_0001.JPG", [(0, 1000.5, 800.25, 60, 20), (1, 3000, 2200, 45, -35), (7, 2000, 1500, 50, 0)], seed=1)
        photo(photos / "DJI_0002.JPG", [(0, 1500, 1200, 60, 75), (1, 2500, 600, 40, 10)], seed=2)
        photo(photos / "DJI_0003.JPG", [], seed=3)
        (photos / "notes.txt").write_text("not a photo")
        pts = tmp / "points.txt"
        pts.write_text("EPSG:4326\n0 -120.80001 38.90001 512.3 north_gate\n1 -120.80105 38.90052 515.0\n2 -120.802 38.901 520.0\n")

        log = []
        found = fm.find(photos, pts, tmp / "out", log=log.append)
        got = {(r[0], r[1]): (r[2], r[3]) for r in found}
        assert set(got) == {("DJI_0001.JPG", 0), ("DJI_0001.JPG", 1), ("DJI_0002.JPG", 0), ("DJI_0002.JPG", 1)}, got
        cx, cy = got[("DJI_0001.JPG", 0)]
        assert abs(cx - 1000.5) < 1.0 and abs(cy - 800.25) < 1.0, (cx, cy)
        cx, cy = got[("DJI_0002.JPG", 1)]
        assert abs(cx - 2500) < 1.0 and abs(cy - 600) < 1.0, (cx, cy)

        lines = (tmp / "out" / "gcp_list.txt").read_text().splitlines()
        assert lines[0] == "EPSG:4326"
        for line in lines[1:]:
            f = line.split()
            assert len(f) == 7 and all(np.isfinite(float(v)) for v in f[:5]), line   # the planner's x y z px py image name
        assert any(l.endswith("DJI_0001.JPG north_gate") for l in lines)
        assert any(l.endswith("gcp1") for l in lines)
        text = "\n".join(log)
        assert "gcp2 (marker 2) wasn't found" in text, text
        assert "Marker 7 was seen in 1 photo(s) but isn't in the points file" in text, text
        assert "in only 2 photos" in text, text

        # the printed sheets are found again by the same detector
        fm.print_markers([3, 4], tmp / "print")
        sheet = cv2.imread(str(tmp / "print" / "marker_4x4_50_003.png"), cv2.IMREAD_GRAYSCALE)
        _, ids, _ = fm.detector("4x4_50").detectMarkers(sheet)
        assert ids is not None and ids.ravel().tolist() == [3]

        # bad input says what's wrong
        bad = tmp / "bad.txt"; bad.write_text("EPSG:4326\n0 38.9 -120.8 500\n")
        try:
            fm.read_points(bad); raise AssertionError("swapped lat/lon not caught")
        except ValueError as e:
            assert "swapped" in str(e)
        assert fm.parse_ids("0-3,7") == [0, 1, 2, 3, 7]
    print("find_markers self-check passed")


if __name__ == "__main__":
    main()
