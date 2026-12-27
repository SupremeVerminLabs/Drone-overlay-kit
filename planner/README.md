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
- **Send to phone** (File menu, Ctrl+Shift+P): after the same review as Save, the window picks how to send and says why:
  - **One code** when the whole mission fits in one QR code. No Wi-Fi or internet needed.
  - **Series of codes** for bigger missions (up to 120 codes): numbered codes shown in turn, 4 a second, looping, with
    "code n of N", **Pause** and **Slower** (2, then 1 a second). The phone collects the parts in any order. No network needed.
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
encoder is `src/core/qr.ts` (written here, no package), the codes that carry the mission itself (format DSQ1: raw
DEFLATE, base64url, one code or a series, the method pick) `src/core/qrSeries.ts`, the URL rules `src/core/transfer.ts`,
the small file server `electron/transfer.ts`. Setting `PLANNER_SMOKE=<dir>` runs a scripted smoke test of the built app and writes screenshots and `smoke.json` there (CI does this on Linux and
Windows).
