# DroneSurvey Planner (Windows)

Plan drone missions on a map at your desk, then fly them with the DroneSurvey app. Like Dronelink's desktop planner,
built for the DJI Mavic Air 2 and Mini 2. **It only plans: it never connects to or controls a drone.**

## What it does

- **Shapes:** waypoint paths (height, facing, gimbal and photo/hover/video actions per point), area mapping grids,
  orbits around a point, and facade (wall) scans.
- **Area grids:** front and side overlap, line direction, margin, crosshatch, photo size, and a **tree density** slider:
  thicker trees bring photos and lines closer together for a better 3D model and more ground seen through the gaps.
  Shows the overlap actually used, spacing, ground size of one pixel (GSD), area and photo count as you move it.
- **Terrain following:** ground heights from AWS Terrain Tiles (USGS 3DEP in the US) keep each spot its set height above
  the ground; a height profile shows where the route passes close to the ground.
- **Estimates:** distance, photos, time as the drone app flies it today (one reviewed leg per spot) and as a smooth
  flight, batteries needed (keeping a 30% reserve).
- **Mission modes:** start from Scan an area, Orbit a pin (constant height above the ground), Patrol an area (loops or
  out-and-back, several laps) or Waypoint mission, then adjust.
- **Known obstacles:** power lines, towers and tall buildings from the FAA Digital Obstacle File and OpenStreetMap,
  drawn on the map and checked against the route and its heights. Each conflict can be fixed ("Raise shape") or
  overridden; overrides are saved in the mission file.
- **Sharp maps:** USGS NAIP aerial photos (about 1 ft per pixel in much of the US) as the default, zoom to 21.
- **Airspace:** FAA LAANC grid ceilings and national-security no-fly areas from FAA public data, for awareness only.
- **Files:** saves `.dsmission` files for the drone app ([format](docs/MISSION_FORMAT.md)); imports and exports KML/KMZ.
- Undo, autosave, and double-clicking a `.dsmission` file opens it.
- **Send to phone** (File menu, Ctrl+Shift+P): after the same review as Save, shows a QR code; the DroneSurvey app scans
  it and downloads the mission over your own Wi-Fi (or the PC's hotspot) for the next 10 minutes. Windows may ask once
  whether the planner may use private networks: allow it. Saving the file and copying it still works.
  ([how it works](../docs/MISSION_TRANSFER.md))

## 0.3 additions

Altitude review with blocked saves when ground data is missing, terrain spots inside long legs, a Test pattern and
review boundary, interchange checks before overwriting an opened mission, multi-select batch editing, aim-at-target
camera preview, route playback, and Litchi CSV / DJI WPML KMZ import and export. See docs/RELEASE-0.3.0.md.

## 0.4 (test builds): pack 07 redesign

File / Edit / View menus, drawing tools grouped over the map, a layer picker, the mission summary always on top with
Mission / Shape / Checks tabs, exact number boxes in feet/mph or metres/m/s, a batch edit with a change preview and a
dashed proposal on the profile, height checks that take you to the spot, a new Review before saving, and a bright-sun
contrast option. Same file format. See docs/RELEASE-0.4.0.md, including what differs from the design frames.

## 0.5 (beta): your own zones, split by battery, lidar ground models

All in the Mission tab and the File menu; the file format additions are in docs/MISSION_FORMAT.md ("Additions for the
Dronelink-style features").

- **Your zones:** draw no-fly and keep-in zones as an outline (click the corners) or a circle (centre, then edge), or add
  the polygons of a KML file as zones. Each can have a floor and a ceiling above the ground. The route is checked against
  them like known obstacles: one row per zone in the Checks tab, every leg that breaks it, "Raise shape" when flying over
  a no-fly zone's ceiling (or above a keep-in zone's floor) fixes it, and an override saved as `zone:<id>`. A keep-in
  zone needs every spot, every leg and the takeoff inside it. On the map a no-fly zone is filled and dashed, a keep-in
  zone is a solid unfilled line, and each is labelled. They're planning checks only: the drone doesn't know about them.
- **Split by battery:** cuts the route into parts that each fit one battery (the drone's planning time, 70 % of its rated
  flight time, unless you type your own), with an optional climb over the takeoff at the start of every part and a way
  out at that height. A part never starts inside a turn-and-shoot or panorama group. Parts are coloured and labelled on
  the map, divided on the height profile, listed with their spots, time and photos, and saved as `parts` with a `part` on
  every spot. You land and swap batteries between parts; the drone app shows "Part n of N" and never flies parts by itself.
  A part that a whole battery can't even reach is flagged.
- **File › Load ground model…:** a single-band GeoTIFF of ground heights (float32, int16 or uint16; uncompressed, Deflate
  or LZW; strips or tiles) in latitude/longitude (EPSG:4326, NAD83) or a UTM zone on NAD83 or WGS 84 (for example
  EPSG:26910, 6339 or 32610). Anything else is refused with what to do about it. Its heights are used where it covers and
  the online tiles everywhere else; its edge is drawn dashed on the map, spots outside it are flagged, and its name is
  saved as the file's elevation source. The model itself isn't saved: load it again after reopening the plan.

## Install

Download `DroneSurvey-Planner-Setup-<version>.exe` from the repo's Releases (tag `planner-v<version>`) and run it.
Windows SmartScreen may warn because the installer isn't signed: More info, then Run anyway.

## For developers

```
cd planner
npm ci
npm run dev        # the page in a browser (file dialogs fall back to the browser's)
npm test           # unit tests (core maths, files, UI helpers)
npm run dist:win   # Windows installer (on Windows)
```

`src/core/` is pure TypeScript (no DOM), `src/ui/` is the page, `electron/` the Windows shell. Send to phone: the QR
encoder is `src/core/qr.ts` (written here, no package), the URL rules `src/core/transfer.ts`, the small file server
`electron/transfer.ts`. Setting `PLANNER_SMOKE=<dir>` runs a scripted smoke test of the built app and writes screenshots and `smoke.json` there (CI does this on Linux and
Windows).
