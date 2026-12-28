# Video pass to mapping photos

`frames.py` pulls a frame every few metres from a drone video and writes `geo.txt` (WebODM / OpenDroneMap) and
`metashape.csv` (Metashape reference), so a video flown along a survey line can be processed like photos.

1. Fly the pass with DroneSurvey recording video (the app logs one position sample a second for the clip).
2. In the app: Menu › Survey log › Export › JSON, with **Include precise location** on. Copy it and the video (and the
   drone's `.SRT` subtitle file, if DJI's video caption setting was on) to the PC.
3. `python frames.py DJI_0004.MP4 DroneSurvey-log-...-location.json --every 5 --out frames`
4. WebODM: upload the frames and `geo.txt` together. Metashape: add the frames, then Reference › Import `metashape.csv`.

Needs ffmpeg and ffprobe on the PATH; no Python packages. `python frames.py --self-check` tests the maths without a video.

- Heights are above sea level (USGS lidar ground at home + take-off spot + height above take-off), the same as the app's
  export. With no ground height in the log they are left out.
- With a `.SRT` next to the video its positions are used (several a second); camera angles always come from the log.
- `--offset` shifts the log's times if the frames and positions don't line up (the log starts when the app saw recording
  start, which can be a fraction of a second late, more if the clip is marked partial).
- Frames from a moving video are softer than photos (rolling shutter, video compression). Fly slower than for photos and
  check the frames before processing.
