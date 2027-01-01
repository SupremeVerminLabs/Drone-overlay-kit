# DroneSurvey Planner (Windows)

Plan drone missions on a map at your desk, then fly them with the DroneSurvey app. Like Dronelink's desktop planner,
built for the DJI Mavic Air 2 and Mini 2, with planning profiles (camera, battery, signal range) for the Air 2S, Mini SE,
Mavic 2 Pro, Mavic 2 Zoom and Phantom 4 Pro V2 too. **It only plans: it never connects to or controls a drone.**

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
- **Mission modes:** New opens "Start a mission" with Scan an area, Double grid, Corridor, Orbit a pin (constant height
  above the ground), Tower spiral, Wall (facade), Patrol an area (loops or out-and-back, several laps), Waypoint mission
  and Test pattern; each starts a drawing tool with settings you can then adjust. Tower spiral asks for your tower's
  radius and heights and a look for guy wires before it can be drawn, and its name says so until you rename it.
- **Above obstacles (test builds):** Mission settings > Height measured from > Above obstacles (lidar) flies each spot a
  clearance above the highest treetop, roof or tower near the flight line, from USGS 3DEP lidar, and won't save while
  any part of the route has no lidar. Thin wires and dead snags can be missed. See [docs/OBSTACLE_HEIGHTS.md](docs/OBSTACLE_HEIGHTS.md).
- **3D view with trees:** the 3D view (Flight studio) draws each tree as a trunk and crown at its height from USGS 3DEP
  lidar, in either height mode, and colours each crown by how far the flight line passes above it (green clear, amber
  close, red line below the top). Click a tree to read its height, its top above home and the gap to the line, with the
  lidar's year and how far to trust it (usually within 1 to 2 m, often a little low). Click a tree or open ground to set
  a height by hand: those trees are saved in the plan and checked like known obstacles. US only; elsewhere, or where
  lidar is missing, only trees you add are drawn. Buildings (every OpenStreetMap outline, with its roof height from the
  lidar, else the map's height tag or floor count), power lines and towers (the known obstacles) are drawn the same way,
  coloured and clickable, with their height's source; a height set by hand on any of them is saved in the plan and
  used by the route check.
- **Low clearance list (3D view):** lists where the path runs closer than a height you pick over the lidar surface, bare
  ground, power lines, towers and buildings, lowest first, and every stretch where that isn't known. Click one to jump
  there; the height profile above it follows the drone. For looking only: it never changes, hides or accepts a check.
- **Line of sight (3D view):** shades pink the parts of the flight line you couldn't see from launch (eyes 1.5 m up)
  because of the ground, trees, buildings or towers drawn in the 3D view, with your hand-set heights. Crowns count as
  solid; power line wires don't count. It looks for a spot within 150 m of launch, on open ground, that sees more of the
  flight, marks it with a green post, and Look from there shows the view from it. The read-out under the drone says when
  it is hidden and by what. A guide for picking where to stand, not a replacement for watching the drone.
- **Signal range (3D view, Signal range tab):** estimates the radio link's spare signal from where you stand, along the
  flight line (green, amber, red) and on a level sheet at a height you pick. Free space scaled to DJI's published range,
  knife-edge diffraction over the ground, buildings and towers, foliage loss for trees, and a rough noise rise near
  cell and radio towers, power lines and built-up areas (wifi stand-in). Save estimate / Open calibration use the files
  in docs/SIGNAL_MODEL.md. An estimate until flights calibrate it.
- **Known obstacles:** power lines, towers and tall buildings from the FAA Digital Obstacle File and OpenStreetMap,
  drawn on the map and checked against the route and its heights. Each conflict can be fixed ("Raise shape") or
  overridden; overrides are saved in the mission file.
- **Sharp maps:** USGS NAIP aerial photos (about 1 ft per pixel in much of the US) as the default, zoom to 21.
- **Airspace:** FAA LAANC grid ceilings and national-security no-fly areas from FAA public data, for awareness only.
- **Photo hints (File > Models):** looks over full-size photos after landing for likely cracks, rust, missing or loose parts,
  plants on lines and standing water, as hints to review, never findings. Runs on the PC. See [docs/PHOTO_HINTS.md](docs/PHOTO_HINTS.md).
- **Close-up route (File > Models > View):** a route round one structure in a model, at a generous distance, checked against the
  model's points. See [docs/CLOSEUP_ROUTE.md](docs/CLOSEUP_ROUTE.md).
- **Check for missed photos (File > Models):** pick a flight's photos and see which photo spots of the open mission have no
  photo file, or can't be told, then open a short new mission that takes those again. It checks that a file exists, not that the
  photo is sharp or aimed right. Panoramas, facades and inspection spots aren't checked.
- **Files:** saves `.dsmission` files for the drone app ([format](docs/MISSION_FORMAT.md)); imports and exports KML/KMZ.
- Undo, autosave, and double-clicking a `.dsmission` file opens it.
- **Send to phone** (File menu, Ctrl+Shift+P): after the same review as Save, the window picks how to send and says why:
  - **Series of small QR codes** (up to 120): simple 49 x 49 codes that a phone camera reads easily off an ordinary laptop
    or phone screen, so no big monitor is needed. A typical mapping grid is 7 to 11 codes
    ([before and after](../docs/images/planner-send-small-codes.jpg)). Numbered codes shown in turn, 4 a second, looping, with
    "code n of N", **Pause** and **Slower** (2, then 1 a second). The phone collects the parts in any order. No network needed.
  - **One code** only for a tiny mission that fits one small code.
  - **Same Wi-Fi link** for missions too big for codes: the code holds a one-time address and the phone downloads the file
    from the PC over your Wi-Fi (or the PC's hotspot) for the next 10 minutes. Windows may ask once whether the planner may
    use private networks: allow it. Only in the Windows app.
  - **Save file**, with the steps to copy it to the phone.
  You can switch method with the buttons at the top; each window shows the mission's name, spots and size. The phone checks
  the file's size and SHA-256 before it opens it. ([how it works](../docs/MISSION_TRANSFER.md))

## 0.3 additions

Altitude review with blocked saves when ground data is missing, terrain spots inside long legs, a Test pattern and
review boundary, interchange checks before overwriting an opened mission, multi-select batch editing, aim-at-target
camera preview, route playback, and Litchi CSV / DJI WPML KMZ import and export. See docs/RELEASE-0.3.0.md.

## 0.4 (test builds): pack 07 redesign

File / Edit / View menus, drawing tools grouped over the map, a layer picker, the mission summary always on top with
Mission / Shape / Checks tabs, exact number boxes in feet/mph or metres/m/s, a batch edit with a change preview and a
dashed proposal on the profile, height checks that take you to the spot, a new Review before saving, and a bright-sun
contrast option. Same file format. See docs/RELEASE-0.4.0.md, including what differs from the design frames.

## 0.5 (beta): more shapes and points of interest

All in the drawing bar's **More** menu and the Shape tab. Every new shape is saved as plain spots the drone app already
flies (the shape settings are kept too, so the planner can open and change it again). See "Additions for the
Dronelink-style features" in [docs/MISSION_FORMAT.md](docs/MISSION_FORMAT.md).

- **Orbits:** laps (1 to 10), part of the circle (30 to 360°, flown back and forth with more than one lap), and a
  spiral: an end radius and/or end height that the drone reaches evenly as it goes round. Can face a point of interest
  instead of the centre.
- **Corridor:** draw a line along a road, stream or power line (or turn an imported KML line or a path into one with
  "Make a corridor from this line"). Set the strip width or the number of passes (1 to 9), height, overlaps and camera
  tilt; passes run side by side, each the other way from the last, with photo spacing from the front overlap.
- **Panorama:** 360° (rows at 0, -30 and -60° with 8 photos each, plus one straight down: 25 photos), 180° (5 level photos
  45° apart, centred on a direction) or custom rows. Each photo is a turn in place over the spot with a short hover; the
  Shape tab shows the photo count and the time.
- **Oblique area grid:** tilt the camera 10 to 45° off straight down, either for the one pass or as the usual 3D set (a
  straight-down pass and four tilted passes facing north, east, south and west). Spacing for the tilted passes is
  stretched for the tilt (photo spacing by 1/cos², line spacing by 1/cos, so about the asked overlap at the middle of
  each photo), and each tilted pass is moved back by height × tan(tilt) so the camera looks at the area.
- **Inspection spots:** spots with several photos each, every photo with its own direction and camera tilt (up to 12);
  the drone turns in place between them. The first photo can face a point of interest.
- **Tower (round facade):** rows of level photos all the way round a tower, tank or headframe, out from its surface.
- **Points of interest:** drop a ◆ pin, name it and set how high above the ground to aim. Path spots ("Face a point of
  interest", for one spot or the selected spots), orbits and inspection spots keep the camera on it; the facing is
  worked out again whenever a spot or the pin moves, using real ground heights when they are loaded.
- Turn-and-shoot spots (panorama and inspection photos) never get terrain spots or long-leg spots between them. Height
  checks, known obstacles, airspace, terrain follow and KML / Litchi / WPML export all use the expanded route.


Also in 0.5: your own zones, split by battery and lidar ground models, in the Mission tab and the File menu; the file format additions are in docs/MISSION_FORMAT.md ("Additions for the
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
  A part that a whole battery can't even reach is flagged. Each part's time counts the flight out from the takeoff, its
  spots and the flight back home at the drone app's pace, and a cut moves back (keeping at least 70 % of the part) to the
  end of a shape, a lap or a photo line so you don't land halfway along one.
- **Start from spot** (Mission tab): pick the first spot, a part, or any spot number, and the route before it is dashed on
  the map and the height profile. It's a preview only: nothing is saved and the file still holds every spot; the phone
  asks where to start again after its own checks.
- **Send to phone** (pack 08 layout): the code on the left; the method, its controls and the phone steps on the right;
  Change method lists one code, the code series (2 codes a second, Pause with Previous / Next part, Slower), the Same
  Wi-Fi link (End link, Create new link) and Save file / USB with numbered steps. docs/PACK08.md lists what differs from
  Astra's frames.
- **Download terrain and lidar for an area:** beside each ground or lidar import (Mission tab › Ground model, File ›
  Download ground heights…, and in Models the ground step and point cloud buttons) a Download button lists USGS 3DEP
  ground heights, USGS lidar tiles (LAZ) and Copernicus 30 m heights for the area with each file's size, saves the one
  picked on the PC (listed first next time, opens with no internet) and opens it like an import. docs/AREA_DOWNLOADS.md.
- **File › Load ground model…:** a single-band GeoTIFF of ground heights (float32, int16 or uint16; uncompressed, Deflate
  or LZW; strips or tiles) in latitude/longitude (EPSG:4326, NAD83) or a UTM zone on NAD83 or WGS 84 (for example
  EPSG:26910, 6339 or 32610). Anything else is refused with what to do about it. Its heights are used where it covers and
  the online tiles everywhere else; its edge is drawn dashed on the map, spots outside it are flagged, and its name is
  saved as the file's elevation source. The model itself isn't saved: load it again after reopening the plan.

## Woodlands test builds: models from photos and terrain review (File › Models…)

Post-processing only: nothing in Models plans or flies a route, and the planner still never connects to a drone. Design:
Astra pack 08 part 4 (W01-W19); plan and deviations in docs/WOODLANDS.md.

- **Choose (W01):** build from photos (a new project in an empty folder, optionally linked to the open mission's name),
  open a project, or just look at a LAS, LAZ or PLY point cloud.
- **Photos (W02):** picks up to 2,000 JPEGs and reads each once: camera make/model, focal length (real and 35 mm),
  size, orientation, time, GPS (EXIF or DJI XMP), height above takeoff, absolute altitude and gimbal angles; a SHA-256
  to catch duplicate files; a blur score (Laplacian variance of a 512 px copy, judged against the photo's own camera
  group). Flags only suggest leaving a photo out; every choice is reversible. Camera groups, cropped/zoomed photos and
  missing GPS are called out; camera positions (not footprints) are drawn when photos have GPS. "Keep copies in the
  project folder" copies the originals so the card can come out.
- **Scale and outputs (W03):** local only (no feet, acres or distances), approximate (photo GPS), or surveyed control
  from a gcp_list.txt marked in another tool (`tools/gcp/find_markers.py` writes one from printed markers). The control file's map reference, axis order, units (feet are caught
  against the photos' position) and height reference are checked separately; points ticked as checkpoints are left
  out of the file the processor gets and are used afterwards to report the model's height error (sideways error is
  reported as unknown). Outputs: point cloud (always), textured mesh, overhead picture, top-surface heights, and a
  photo ground estimate labelled as not bare earth.
- **Build (W04):** sends the photos to an OpenDroneMap processing node (NodeODM) that you run yourself on this PC or
  your home network (default http://localhost:3000; any other address is refused). The planner installs nothing:
  when no node answers it shows the steps (Docker Desktop, then `docker run -p 3000:3000 opendronemap/nodeodm`).
  Before starting it checks the node's version, photo limit, memory, queue and the project drive's free space. The
  job (send, queue, build, bring back all.zip, unpack, check) runs on the Windows side, so closing Models doesn't stop
  it, and its number is saved so it can be followed after a restart. Each result is a new version in results/rev-N;
  it replaces the one in use only after its point cloud reads, and earlier versions stay.
- **View (W05-W07):** the planner's own WebGL point viewer (up to 4 million points spread through the file; LAZ is
  decoded with laz-perf): orbit, pan, zoom, reset, overhead; photo colours or height colours; point size; height clip;
  coverage (where the model is supported) with the unsupported areas shown in red on request. Gaps are never filled.
- **Measure (View step):** Distance (straight, level and height difference), Height, Area (from above, with the
  perimeter) and Pile volume, by clicking points on the model; clicks snap to the shown point nearest the mouse on the
  surface you see. Volume sums the model's top surface above a base plane through the corners you click around the
  pile, says how much fell below the base, and leaves areas with no points out (it says how much). Lengths are in feet
  and metres, volumes in cubic yards and m³; a local-scale model gets model units only. How far to trust the numbers
  follows the scale: approximate (photo GPS) lengths are usually within a few percent and volumes can be 10% or more
  off; surveyed control is needed for numbers you'd bill on. The Flight studio has the same four tools on its lidar
  terrain, trees and buildings, for planning only.
- **Ground (W08-W11, W17):** a bare-earth GeoTIFF (the existing ground model reader) or a lidar LAS/LAZ whose
  ground-classified returns are used (an unclassified file is refused as ground). Each ground cell says whether it is
  observed, of unknown support (finished grids), or missing. Overlays stay off until you check features in both and
  confirm they line up (with an optional east/north nudge); heights are compared only when both sources state the
  same height reference. Without that, swipe is overhead only and the side-by-side view is labelled as a shape
  comparison. Model areas with no ground data can be marked in red.
- **Export (W15, W16, W18, W19):** a PNG of the current view (optional title, nothing else added), a GLB point model
  (recentred, no names or map data), the processor's analysis files copied with a provenance.json (how each was made,
  reference, scale, checkpoint result or "unknown", limits, credits), and the phone review copy (.dsreview,
  docs/REVIEW_PACKAGE.md) thinned to 2,000,000 points, with the ground grid and the location only if you tick them.
  **Phone map** (.dsmap, docs/PHONE_MAP.md): the overhead picture shrunk to 4096 pixels, shown on the phone's map with
  no signal (Map layers › Background › Open phone map).
  Every saved file is read back and its SHA-256 compared before the planner says it's saved.
- **360 panorama (start page):** stitches the photos of one panorama spot (the planner's 360 spot, or the source photos
  DJI Fly keeps for a Sphere) into one 8192 × 4096 equirectangular picture, on this PC with no processor. Each photo is
  placed from the drone's gimbal angles and 35 mm focal length, then every overlapping pair is lined up by comparing
  edges and one small turn per photo is solved; brightness is evened out and overlaps feathered. Sky above the top row
  that no photo saw is filled with plain sky colour and the page says how much. Look around in the planner's own 360
  viewer (WebGL), or save a JPEG tagged as a photo sphere (no GPS in it). Open a 360 picture… shows any equirectangular
  JPEG. Limits: one turn per photo can't undo parallax, so drift between photos shows as soft doubled edges on things
  close below the drone; feathering, not seam cutting, so moving things ghost.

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
encoder is `src/core/qr.ts` (written here, no package), the codes that carry the mission itself (format DSQ2: route
columns, raw DEFLATE, base45 in QR alphanumeric mode, one code or a series, the method pick) `src/core/qrSeries.ts`, the URL rules `src/core/transfer.ts`,
the small file server `electron/transfer.ts`. Setting `PLANNER_SMOKE=<dir>` runs a scripted smoke test of the built app and writes screenshots and `smoke.json` there (CI does this on Linux and
Windows).
