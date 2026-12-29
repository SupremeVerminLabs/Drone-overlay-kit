"""Turn a survey video pass into mapping photos.

Pulls a frame every few metres from a drone video and writes the photo positions for WebODM / OpenDroneMap (geo.txt)
and Metashape (reference CSV), in the same formats as the app's survey log export.

Positions come from the app's survey log (Menu > Survey log > Export > JSON, with precise location): one sample a
second for each clip, with heights and camera angles. When the drone wrote a subtitle file next to the video (DJI's
video caption setting, DJI_0004.SRT), its positions are used instead (several a second) and the camera angles still
come from the log.

    python frames.py DJI_0004.MP4 DroneSurvey-log-...-location.json --every 5 --out frames/
    python frames.py --self-check

Needs ffmpeg and ffprobe on the PATH. Standard library only otherwise.
"""
import argparse
import json
import math
import os
import re
import subprocess
import sys

GAP_S = 2.5  # no frames between two positions further apart than this (position unknown in between)


def load_clip(survey_json, clip_id=None):
    """The clip to use from the app's JSON export: its samples with a position, oldest first, and its ground heights."""
    data = json.loads(survey_json)
    if not data.get("location_included"):
        raise ValueError("This export has no location. Export JSON again with Include precise location on.")
    clips = [c for c in data.get("clips", []) if any(s.get("lat") is not None for s in c.get("samples", []))]
    if clip_id:
        clips = [c for c in clips if c["id"] == clip_id]
    if not clips:
        raise ValueError("No clip with positions" + (f" called {clip_id}" if clip_id else "") + " in this export.")
    if len(clips) > 1:
        rows = "\n".join(f"  {c['id']}  started {c['start_utc']}, {len(c['samples'])} samples" for c in clips)
        raise ValueError("The export has more than one clip; pick one with --clip:\n" + rows)
    c = clips[0]
    samples = sorted((s for s in c["samples"] if s.get("lat") is not None and s.get("lon") is not None), key=lambda s: s["offset_ms"])
    return {
        "id": c["id"], "partial": bool(c.get("partial")), "ground_at_home_m": c.get("ground_at_home_m"),
        "takeoff_above_ground_m": c.get("takeoff_above_ground_m") or 0.0,
        "track": [(s["offset_ms"] / 1000.0, s["lat"], s["lon"], s.get("height_above_takeoff_m"), s.get("camera_heading_deg"),
                   s.get("gimbal_pitch_deg")) for s in samples],
    }


_TIME = re.compile(r"(\d+):(\d+):(\d+)[,.](\d+)\s*-->")
_LAT = re.compile(r"latitude\s*[:=]?\s*(-?\d+\.\d+)", re.I)
_LON = re.compile(r"longt?itude\s*[:=]?\s*(-?\d+\.\d+)", re.I)
_REL = re.compile(r"rel_alt\s*[:=]?\s*(-?\d+(?:\.\d+)?)", re.I)


def parse_srt(text):
    """[(seconds, lat, lon, height above takeoff or None)] from a DJI video subtitle file.

    shortcut: matches the field names DJI's caption files use on Mini 2 / Air 2 firmware seen so far (latitude,
    longitude or longtitude, rel_alt); check one file from your drone before relying on it.
    """
    out = []
    for block in re.split(r"\r?\n\s*\r?\n", text):
        t, la, lo = _TIME.search(block), _LAT.search(block), _LON.search(block)
        if not (t and la and lo):
            continue
        sec = int(t[1]) * 3600 + int(t[2]) * 60 + int(t[3]) + int(t[4]) / 10 ** len(t[4])
        lat, lon = float(la[1]), float(lo[1])
        if lat == 0.0 and lon == 0.0:  # no GPS fix yet
            continue
        rel = _REL.search(block)
        out.append((sec, lat, lon, float(rel[1]) if rel else None))
    return out


def merge_srt(clip_track, srt):
    """The subtitle positions, with camera heading and tilt from the log's nearest-in-time samples."""
    track = []
    for sec, lat, lon, rel in srt:
        _, _, _, h, head, pitch = interp(clip_track, sec) if clip_track else (sec, lat, lon, None, None, None)
        track.append((sec, lat, lon, rel if rel is not None else h, head, pitch))
    return track


def metres(a, b):
    """Ground distance between two (lat, lon) points, metres (equirectangular; fine over a few hundred metres)."""
    k = math.pi / 180
    x = (b[1] - a[1]) * k * math.cos((a[0] + b[0]) / 2 * k)
    return math.hypot(x, (b[0] - a[0]) * k) * 6371008.8


def _lerp(a, b, f):
    return None if a is None or b is None else a + (b - a) * f


def _lerp_deg(a, b, f):
    if a is None or b is None:
        return None
    return (a + ((b - a + 540) % 360 - 180) * f) % 360


def interp(track, t):
    """The track at time t: (t, lat, lon, height, heading, pitch), clamped to the first and last points."""
    if t <= track[0][0]:
        return track[0]
    for p, q in zip(track, track[1:]):
        if p[0] <= t <= q[0]:
            f = 0.0 if q[0] == p[0] else (t - p[0]) / (q[0] - p[0])
            return (t, _lerp(p[1], q[1], f), _lerp(p[2], q[2], f), _lerp(p[3], q[3], f), _lerp_deg(p[4], q[4], f), _lerp(p[5], q[5], f))
    return track[-1]


def pick_times(track, every_m):
    """Times along the track, one each [every_m] metres flown, starting with the first point. A jump of more than
    GAP_S between points starts counting again on the far side."""
    if not track:
        return []
    times, since = [track[0][0]], 0.0
    for p, q in zip(track, track[1:]):
        if q[0] - p[0] > GAP_S:
            times.append(q[0])
            since = 0.0
            continue
        d = metres(p[1:3], q[1:3])
        pos = 0.0
        while since + (d - pos) >= every_m:
            pos += every_m - since
            times.append(p[0] + (q[0] - p[0]) * pos / d)
            since = 0.0
        since += d - pos
    return times


def altitude(clip, height):
    """Height above sea level: lidar ground at home + take-off spot above it + height above take-off, or None."""
    g = clip["ground_at_home_m"]
    return None if g is None or height is None else g + clip["takeoff_above_ground_m"] + height


def _f(x, n):
    return "" if x is None else f"{x:.{n}f}".rstrip("0").rstrip(".")


def geo_txt(rows):
    """rows: [(file, lat, lon, alt, heading, pitch)] -> OpenDroneMap geo.txt (same as the app's export)."""
    return "EPSG:4326\n" + "".join(f"{r[0]} {_f(r[2], 8)} {_f(r[1], 8)}" + (f" {_f(r[3], 2)}" if r[3] is not None else "") + "\n" for r in rows)


def metashape_csv(rows):
    """Metashape reference CSV; pitch 0 is straight down (gimbal tilt + 90), roll 0."""
    lines = ["label,longitude,latitude,altitude,yaw,pitch,roll"]
    for f, lat, lon, alt, head, pitch in rows:
        lines.append(",".join([f, _f(lon, 8), _f(lat, 8), _f(alt, 2), _f(head, 2), _f(None if pitch is None else pitch + 90, 2), "0"]))
    return "\r\n".join(lines) + "\r\n"


def duration_s(video):
    out = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", video],
                         capture_output=True, text=True, check=True)
    return float(out.stdout.strip())


def extract(video, t, path):
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-ss", f"{t:.3f}", "-i", video, "-frames:v", "1", "-q:v", "2", path], check=True)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("video", nargs="?")
    ap.add_argument("survey_json", nargs="?", help="the app's survey log export (JSON, with precise location)")
    ap.add_argument("--clip", help="clip id, when the export holds more than one")
    ap.add_argument("--every", type=float, default=5.0, help="metres between frames (default 5)")
    ap.add_argument("--srt", help="DJI subtitle file (default: the video's name with .SRT, when it exists)")
    ap.add_argument("--offset", type=float, default=0.0, help="seconds to add to the log's times to line them up with the video")
    ap.add_argument("--out", default="frames", help="folder for the frames and position files (default frames)")
    ap.add_argument("--self-check", action="store_true")
    a = ap.parse_args(argv)
    if a.self_check:
        return self_check()
    if not (a.video and a.survey_json):
        ap.error("give the video and the survey log JSON")
    with open(a.survey_json, encoding="utf-8") as fh:
        clip = load_clip(fh.read(), a.clip)
    track = [(p[0] + a.offset,) + p[1:] for p in clip["track"]]
    srt_path = a.srt or next((os.path.splitext(a.video)[0] + e for e in (".SRT", ".srt") if os.path.exists(os.path.splitext(a.video)[0] + e)), None)
    srt = parse_srt(open(srt_path, encoding="utf-8", errors="replace").read()) if srt_path else []
    if srt:
        track = merge_srt(track, srt)
        print(f"Positions from {os.path.basename(srt_path)} ({len(srt)} points); camera angles from the log.")
    elif clip["partial"]:
        print("Warning: the app saw this clip after recording had started, so the log's times may not line up with the video. "
              "Check the first frames and use --offset if needed.", file=sys.stderr)
    if len(track) < 2:
        raise SystemExit("Not enough positions to place frames.")
    end = duration_s(a.video)
    times = [t for t in pick_times(track, a.every) if 0 <= t < end - 0.05]  # ffmpeg writes nothing at the very end
    os.makedirs(a.out, exist_ok=True)
    stem = os.path.splitext(os.path.basename(a.video))[0]
    rows = []
    for i, t in enumerate(times, 1):
        name = f"{stem}_f{i:04d}.jpg"
        target = os.path.join(a.out, name)
        if os.path.exists(target):
            os.remove(target)  # a frame left from an earlier run must not get this run's position
        extract(a.video, t, target)
        if not os.path.exists(target):
            print(f"No frame at {t:.2f} s; left out.", file=sys.stderr)
            continue
        _, lat, lon, h, head, pitch = interp(track, t)
        rows.append((name, lat, lon, altitude(clip, h), head, pitch))
    with open(os.path.join(a.out, "geo.txt"), "w", encoding="utf-8") as fh:
        fh.write(geo_txt(rows))
    with open(os.path.join(a.out, "metashape.csv"), "w", encoding="utf-8", newline="") as fh:
        fh.write(metashape_csv(rows))
    print(f"{len(rows)} frames, one every {a.every:g} m, in {a.out} with geo.txt and metashape.csv.")
    if clip["ground_at_home_m"] is None:
        print("The log has no ground height at home, so heights are left out of the position files.", file=sys.stderr)
    return 0


def self_check():
    # flying north at 5 m/s, one sample a second, 10 s; then a 4 s gap; then 2 more samples
    deg_per_m = 1 / 111195.08
    track = [(float(t), 38.9 + 5 * t * deg_per_m, -120.8, 50.0, 0.0, -90.0) for t in range(11)]
    track += [(15.0, 38.9 + 60 * deg_per_m, -120.8, 50.0, 350.0, -90.0), (16.0, 38.9 + 65 * deg_per_m, -120.8, 50.0, 10.0, -90.0)]
    times = pick_times(track, 10.0)
    assert [round(t, 3) for t in times] == [0, 2, 4, 6, 8, 10, 15], times
    mid = interp(track, 15.5)
    assert abs(mid[4]) < 1e-9 or abs(mid[4] - 360) < 1e-9, mid  # heading 350 -> 10 passes through north, not south
    assert abs(metres(track[0][1:3], track[2][1:3]) - 10.0) < 0.01

    srt_mini2 = ("1\n00:00:00,000 --> 00:00:00,033\n<font size=\"28\">FrameCnt: 1, DiffTime: 33ms\n2026-12-20 10:00:00.000\n"
                 "[iso: 100] [shutter: 1/640.0] [fnum: 280] [ev: 0] [ct: 5500] [color_md: default] [focal_len: 240] "
                 "[latitude: 38.900100] [longtitude: -120.800200] [rel_alt: 50.300 abs_alt: 1012.4] </font>\n\n"
                 "2\n00:00:00,033 --> 00:00:00,066\n[latitude: 0.000000] [longitude: 0.000000] [rel_alt: 0.000]\n")
    pts = parse_srt(srt_mini2)
    assert pts == [(0.0, 38.9001, -120.8002, 50.3)], pts
    pts = parse_srt("7\n00:01:02,500 --> 00:01:03,000\nGPS(38.9,-120.8) [latitude : 38.91] [longitude : -120.81] [altitude: 60]\n")
    assert pts == [(62.5, 38.91, -120.81, None)], pts

    clip = {"ground_at_home_m": 500.0, "takeoff_above_ground_m": 1.5}
    rows = [("A_f0001.jpg", 38.9071, -120.8388, altitude(clip, 100.0), 90.0, -60.0)]
    assert geo_txt(rows) == "EPSG:4326\nA_f0001.jpg -120.8388 38.9071 601.5\n", geo_txt(rows)
    assert metashape_csv(rows).split("\r\n")[1] == "A_f0001.jpg,-120.8388,38.9071,601.5,90,30,0", metashape_csv(rows)

    export = {"location_included": True, "clips": [{"id": "c1", "start_utc": "x", "partial": False, "ground_at_home_m": 500.0,
              "takeoff_above_ground_m": 0, "samples": [{"offset_ms": 1000, "lat": 1.0, "lon": 2.0}, {"offset_ms": 0, "lat": None}]}]}
    c = load_clip(json.dumps(export))
    assert c["track"] == [(1.0, 1.0, 2.0, None, None, None)], c
    try:
        load_clip(json.dumps({"location_included": False}))
        raise AssertionError("an export without location was accepted")
    except ValueError:
        pass
    print("Self-check passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
