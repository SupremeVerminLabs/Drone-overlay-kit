# Ground marker finder

Finds printed ArUco markers in survey photos and writes the `gcp_list.txt` that the planner's Models (Surveyed scale)
and OpenDroneMap read, so nobody has to click each marker in each photo.

```
pip install numpy opencv-python-headless        # OpenCV 4.7 or newer
python find_markers.py print --ids 0-9 --out markers
python find_markers.py find  D:\flight\photos points.txt --out D:\flight\gcp
```

1. **Print** the markers (one PNG each). Print without scaling so the black square is about 60 cm (2 ft) across for
   flights at 60 m (200 ft), half that at 30 m (100 ft). Matte paper or board; glare hides them.
2. **Lay them out** and survey the centre of each one (the point where the black square's diagonals cross).
3. **Write `points.txt`**: the first line is the map reference, then one line per marker: `id x y z [name]`.
   With `EPSG:4326`, x is the longitude and y the latitude (OpenDroneMap's order). A UTM reference (`EPSG:32610`,
   `EPSG:26910`, `WGS84 UTM 10N`) takes easting, northing. z is the height in the same reference you'll tell the planner.

   ```
   EPSG:4326
   0 -120.800012 38.900013 512.31 north_gate
   1 -120.801050 38.900520 515.02
   ```
4. **Find**: writes `gcp_list.txt` (marker centres, sub-pixel) and `markers_found.csv`. It says which points weren't
   found, which are in fewer than 3 photos, and any marker numbers that aren't in `points.txt` (left out).
5. Check a few rows of `markers_found.csv` against the photos, then load `gcp_list.txt` in Models › Load control file.
   The planner can suggest where to lay the markers and turn a GNSS receiver's CSV into `points.txt`
   (planner/docs/GROUND_MARKERS.md).

The photos are never changed. Pixel positions are in the photo's stored pixels (EXIF rotation ignored, as OpenDroneMap
reads them). Default markers are the `4x4_50` set; `--dict` picks another, the same for `print` and `find`.

Self-check: `python test_find_markers.py`.

The method follows aruco-geobits (MIT) and Find-GCP (GPL-2.0); no code was copied from either.
