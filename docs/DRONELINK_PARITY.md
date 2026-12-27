# Feature parity with Dronelink (app build 201, planner 0.4.0 as the starting point)

Researched Dec 26, 2026 from Dronelink's own site and help centre (about 40 pages).  Dronelink's pricing page needs JavaScript and wasn't read, so plan tiers come from single
help articles. "Ours" was checked against the repo at main `38ce649`.

Legend: **Have** = already in our app or planner. **Part** = something close exists. **Gap** = missing.
**Can't** = MSDK v4.18 or the Mavic Air 2 / Mini 2 can't do it (or it makes no sense for a one-pilot setup).

## Key facts that shape everything

- Dronelink says the Mavic Air 2 and Mini 2 **can't take uploaded waypoint missions** through DJI's SDK; it flies them with
  **virtual sticks**, which needs a live remote link the whole time. Same as our automated sticks. So anything Dronelink
  does "onboard" (direct upload, keeps flying if the link drops, smart onboard resume) is **Can't** for us.
- Dronelink moves plans from web to phone by **account sync** (same login, real-time), plus "Download for offline",
  task links and share links. **No QR transfer anywhere.** Our QR idea is our own.
- Obstacle-avoidance commands in Dronelink are MSDK v5 only: **Can't** on our drones.

## Mission types (planner and field builder)

| Dronelink feature | Ours | Status |
|---|---|---|
| Waypoints with per-point height, speed, heading, gimbal, actions | Planner: waypoint paths with height, facing, gimbal, photo/hover/video per point. App field builder: Waypoint mission | Have |
| Path actions placed anywhere along a leg (not only at points) | Actions only at spots | Gap |
| Curved (bezier) paths | Straight legs; app stops at every spot | Gap (smooth curves need continuous virtual-stick control; later) |
| Point of interest that heading and gimbal follow | Planner "Aim" (camera target for a selected path); orbit auto-gimbal. No POI object reusable across shapes | Part |
| Area map: overlap, direction, GSD, crosshatch | Planner area grid (overlap, line direction, margin, crosshatch, tree density, GSD). App: Scan an area | Have |
| Oblique gimbal on grids, capture by distance vs time | Grids are straight down (no tilt setting); photos are spaced by overlap | Gap |
| Linear / corridor map (roads, power lines, creeks) from a drawn or KML line | None | Gap |
| Orbit (basic) | Planner orbit; app Orbit a pin (constant height above ground) | Have |
| Advanced orbits: spiral (changing height/radius), several laps, partial arc | Not in planner or app | Gap |
| Facade (vertical scan) | Planner facade | Have |
| Advanced facade: circle, spiral, polygon (towers, tanks) | Straight wall only | Gap |
| Pano (360 sphere, 180 horizontal) | None. DJI lists no panorama mode for Mini 2 in SDK 4.16+, so it would be our own photo sequence | Gap |
| Single photo, hover, rotate in place, fly to a point | Photo and hover actions; facing per spot | Have |
| Patrol / loop an area | Planner and app Patrol an area | Have (Dronelink has no named equivalent) |
| Hybrid missions (several shapes in one plan) | Planner chains shapes in one mission | Have |
| Templates and example missions | App's four modes; planner mode chooser and Test pattern | Part |
| Inspection: stop-and-shoot points with several shots per point | None | Gap |
| Reusable components shared between plans | None | Gap (later) |

## Heights, terrain, safety in planning

| Dronelink feature | Ours | Status |
|---|---|---|
| Above takeoff / above ground (terrain follow) | Both, AWS Terrain Tiles (USGS 3DEP), checked every 10 m | Have (ours is sharper than ESRI default) |
| Import your own elevation model (GeoTIFF, LAS/LAZ, OBJ) | None. App has USGS lidar map layers only | Gap (fits the lidar work well) |
| Takeoff must be within ~9 m of the planned spot | Takeoff-shift check, fly-by-hand to spot 1 or hold to override | Have (ours is stricter) |
| Climb/descend vertically first when outside the height band | Safe start climb and climb-first / descend-last legs | Have |
| User-drawn restriction (no-fly) zones that routes go around | Known obstacles (FAA, OSM) and airspace, warnings only; no user-drawn keep-out | Gap |
| Issue detector while editing | Planner Checks tab and Review & save | Have |
| Split a plan by parts or by flight time (one per battery); join plans | Battery count only | Gap |
| Mission estimate (time, distance, photos, batteries) | Planner summary; app plan review | Have |

## Planner screens

| Dronelink feature | Ours | Status |
|---|---|---|
| 3D preview with a movable virtual drone and camera view | 2D map, height profile, aim preview | Gap |
| Simulator / playback with graphs, 1x to 4x | Playback 1x to 60x on the profile | Have |
| Undo/redo, command palette, themes | Undo/redo, bright-sun option | Part |
| Mission library with search | Files on disk | Gap (a "Recent missions" list is enough) |
| Cloud sync web ↔ phone, sharing, teams, task links | Copy a `.dsmission` file by hand | Gap → our **QR transfer** (see brief) |
| Export Google Earth, DJI KMZ; import KML/KMZ, Litchi CSV | KML/KMZ, Litchi CSV, DJI WPML import and export | Have (we also export Litchi, Dronelink doesn't) |
| Mission list to spreadsheet | None | Gap (low) |

## Flying (Android app)

| Dronelink feature | Ours | Status |
|---|---|---|
| Fly a mission automatically (virtual sticks) | One reviewed leg at a time, 3 holds, demo/simulator only so far | Part (by design) |
| Pause and resume anywhere, after a battery swap or another day, with a resume path | Previous / next spot on the route bar; no saved progress | Gap |
| Start from any spot / line / orbit % | Previous / next spot only | Part |
| Mission queue (several plans in a row) | None | Gap |
| Build a mission in the field from the drone's live position (mark corners with the drone) | Field builder taps points on the map | Part |
| Live offsets: shift the whole plan to where the drone really is | Takeoff-shift check only | Gap |
| Right stick changes speed during a mission | Any stick touch over 5 % stops the leg | Gap by design (keep the stop) |
| Manual gimbal override during a mission | Gimbal buttons stay live | Have (check during a leg) |
| Flight dashboard (camera settings, overlays, heading, coordinates) | Full camera sheet, survey view, survey strip | Have |
| Low-battery RTH countdown, spoken, with cancel | Battery warnings | Gap |
| Offline download | Going offline (map packs) and local files | Have |
| Background missions and picture-in-picture | No | Can't (safely): automated legs need the app in front |
| Fly-zone warnings, ADS-B | DJI zones on map and AR, airports in AR; no ADS-B | Part (ADS-B needs DJI AirSense data; Air 2 has AirSense, check what MSDK 4.18 reports) |
| Mission history (start points, coverage) | Survey records and logs | Part |
| Custom remote buttons | None | Gap (RC-N1 has few buttons; check SDK) |
| RTMP live streaming | None | Gap (low) |
| Drone Manager, deconfliction, teams | One pilot | Not needed |
| Onboard upload, keep flying if link drops, smart onboard resume | Not possible on Air 2 / Mini 2 | Can't |
| Obstacle-avoidance commands | MSDK v5 only | Can't |
| AI assistant connector, cloud uploads to Pix4D/WebODM/Drive | None | Later (not flight features) |

## Build plan and status (branch `experimental/dronelink`)

Functions only: our own names, look and words. Nothing here changes a safety lock: automated sticks stay off at start,
arm and start stay holds, the 5-second warning stays, one reviewed leg at a time, any stick touch stops a leg, safe start
climb and the takeoff-shift check apply to every start and resume, and real-drone legs stay shadow only in this build.

| # | Feature | Where | Status |
|---|---|---|---|
| 1 | Send any mission from the planner to the phone by QR code (same-Wi-Fi link) | planner + app | Built (docs/MISSION_TRANSFER.md) |
| 1b | Mission in the QR code itself, one code or an animated series (no Wi-Fi) | planner + app | In progress |
| 2 | Saved progress, resume after a battery swap, start from any spot, mission library | app | In progress |
| 3 | Split by battery into parts | planner + app | In progress |
| 4 | Spiral, multi-lap and partial orbits; corridor scan; panorama; oblique grid; inspection points; POIs; circular facade | planner (+ app reads them) | In progress |
| 5 | Own no-fly and keep-in zones (planning checks, not drone geofences) | planner + app map | In progress |
| 6 | Low-battery countdown with cancel and a spoken warning | app | In progress |
| 7 | Load a lidar ground model (GeoTIFF) for heights | planner | In progress |
| 8 | Astra pack 08 screens (transfer, resume, planning) | both | Queued after the functions |
| 9 | 3D preview, mission queue, post-flight modeling (pack 08 part 4) | both | Later |

Defaults picked: QR link lives 10 minutes on the PC's private addresses only; single code up to about 1 KB compressed, a
series of 700-character codes at 4 a second up to 120 codes, else the Wi-Fi link; panorama 360 = 25 photos, 180 = 5.
Not doing: onboard waypoint upload, flying on after the link drops, obstacle-avoidance commands (not possible with DJI
Mobile SDK 4.18 on these drones), background missions (a leg needs the app in front), stick-speed changes during a leg
(any touch stops the leg on purpose), teams and cloud accounts (one pilot).
