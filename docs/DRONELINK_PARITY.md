# Feature parity with Dronelink (app build 201, planner 0.4.0 as the starting point)

Researched Dec 26, 2026 from Dronelink's own site and help centre (about 40 pages).  Dronelink's pricing page needs JavaScript and wasn't read, so plan tiers come from single
help articles. "Ours" was checked against the repo at main `38ce649`.

> **Rechecked Jan 1, 2027 against main (after the Dec 31 real-drone change, 8798975b).** The rows below marked
> *(Jan 1)* were re-verified in the code and updated. Every other row is still the Dec 26 reading against `38ce649` and
> has not been rechecked. The build plan table at the end is updated where the code shows the item built; rows 8 and 9
> are only partly checked. Automated sticks now fly the demo drone, DJI's simulator or a real drone in the air (legs,
> route runs, lines, axis checks, on-screen and second phone sticks, co-pilot moves, Return along my path), each still
> off by default and behind its own holds; none of it has been tried in real flight.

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
| Curved (bezier) paths | Straight legs in the planner. On the phone a route run flies through waypoints that ask for nothing without stopping, rounding corners slower the sharper they turn (core/RouteRun.kt); no drawn curves | Part *(Jan 1)* |
| Point of interest that heading and gimbal follow | Planner points of interest that waypoints, orbits and inspection spots can face (`poiId`, planner/src/core/types.ts); planner "Aim"; orbit auto-gimbal | Have *(Jan 1)* |
| Area map: overlap, direction, GSD, crosshatch | Planner area grid (overlap, line direction, margin, crosshatch, tree density, GSD). App: Scan an area | Have |
| Oblique gimbal on grids, capture by distance vs time | Grid camera tilt 10 to 45° and optional four-direction oblique passes (`obliqueDeg`, `obliquePasses`); photos spaced by distance (overlap), plus the app's hand-flown Photos by distance scan; no timed capture | Part *(Jan 1)* |
| Linear / corridor map (roads, power lines, creeks) from a drawn or KML line | Planner corridor: parallel passes along a centre line, width or pass count, overlaps; "Make a corridor from this line" turns a drawn path or open patrol into one | Have *(Jan 1)* |
| Orbit (basic) | Planner orbit; app Orbit a pin (constant height above ground) | Have |
| Advanced orbits: spiral (changing height/radius), several laps, partial arc | Planner orbit: 1 to 10 laps, 30 to 360° arc, end radius and end height for a spiral | Have *(Jan 1)* |
| Facade (vertical scan) | Planner facade | Have |
| Advanced facade: circle, spiral, polygon (towers, tanks) | Straight wall or a full circle round a tower (`shape: "circle"`); no spiral or polygon facade | Part *(Jan 1)* |
| Pano (360 sphere, 180 horizontal) | Planner panorama: our own turn-and-shoot photo rows, 360, 180 or custom rows | Have *(Jan 1)* |
| Single photo, hover, rotate in place, fly to a point | Photo and hover actions; facing per spot | Have |
| Patrol / loop an area | Planner and app Patrol an area | Have (Dronelink has no named equivalent) |
| Hybrid missions (several shapes in one plan) | Planner chains shapes in one mission | Have |
| Templates and example missions | App's four modes; planner mode chooser and Test pattern | Part |
| Inspection: stop-and-shoot points with several shots per point | Planner inspection spots, several heading and tilt shots each, turning in place | Have *(Jan 1)* |
| Reusable components shared between plans | None | Gap (later) |

## Heights, terrain, safety in planning

| Dronelink feature | Ours | Status |
|---|---|---|
| Above takeoff / above ground (terrain follow) | Both, AWS Terrain Tiles (USGS 3DEP), checked every 10 m | Have (ours is sharper than ESRI default) |
| Import your own elevation model (GeoTIFF, LAS/LAZ, OBJ) | Planner ground model from a single-band GeoTIFF or a classified LAS/LAZ point cloud (ground points); no OBJ ground | Part *(Jan 1)* |
| Takeoff must be within ~9 m of the planned spot | Takeoff-shift check, fly-by-hand to spot 1 or hold to override | Have (ours is stricter) |
| Climb/descend vertically first when outside the height band | Safe start climb and climb-first / descend-last legs | Have |
| User-drawn restriction (no-fly) zones that routes go around | Planner no-fly and keep-in zones (circle or polygon, floor and ceiling), checked like obstacles with a "raise shape" fix; routes aren't re-routed round them, and the drone never obeys them | Part *(Jan 1)* |
| Issue detector while editing | Planner Checks tab and Review & save | Have |
| Split a plan by parts or by flight time (one per battery); join plans | Split by battery with the flight out and home counted, cuts moved to where a shape or line ends; the phone starts from any part. No joining plans | Part *(Jan 1)* |
| Mission estimate (time, distance, photos, batteries) | Planner summary; app plan review | Have |

## Planner screens

| Dronelink feature | Ours | Status |
|---|---|---|
| 3D preview with a movable virtual drone and camera view | Planner 3D Flight studio: the route over lidar ground, trees, buildings and wires, coloured by clearance (planner/src/flight3d) | Have *(Jan 1)* |
| Simulator / playback with graphs, 1x to 4x | Playback 1x to 60x on the profile | Have |
| Undo/redo, command palette, themes | Undo/redo, bright-sun option | Part |
| Mission library with search | Files on disk | Gap (a "Recent missions" list is enough) |
| Cloud sync web ↔ phone, sharing, teams, task links | Send to phone by one QR code, a series of codes, the same Wi-Fi with a match code, or a file; no cloud or teams | Part *(Jan 1)* (our QR transfer instead of cloud sync) |
| Export Google Earth, DJI KMZ; import KML/KMZ, Litchi CSV | KML/KMZ, Litchi CSV, DJI WPML import and export | Have (we also export Litchi, Dronelink doesn't) |
| Mission list to spreadsheet | None | Gap (low) |

## Flying (Android app)

| Dronelink feature | Ours | Status |
|---|---|---|
| Fly a mission automatically (virtual sticks) | One reviewed run at a time, each behind its own holds: a leg to the next spot, or a fluid run through waypoints that ask for nothing to the next stop. Demo drone, DJI's simulator or a real drone in the air (since Dec 31); untested in real flight | Part *(Jan 1)* (by design: every run needs the pilot's hold) |
| Pause and resume anywhere, after a battery swap or another day, with a resume path | Progress kept on the phone per mission file (core/MissionProgress.kt); carry on from it, with the takeoff check and safe start climb again (core/MissionResume.kt) | Have *(Jan 1)* |
| Start from any spot / line / orbit % | Start from any spot or battery part (Start from page); no orbit % | Part *(Jan 1)* |
| Mission queue (several plans in a row) | None | Gap |
| Build a mission in the field from the drone's live position (mark corners with the drone) | Field builder taps points on the map | Part |
| Live offsets: shift the whole plan to where the drone really is | Takeoff-shift check only | Gap |
| Right stick changes speed during a mission | Any stick touch over 5 % stops the leg | Gap by design (keep the stop) |
| Manual gimbal override during a mission | Gimbal buttons stay live | Have (check during a leg) |
| Flight dashboard (camera settings, overlays, heading, coordinates) | Full camera sheet, survey view, survey strip | Have |
| Low-battery RTH countdown, spoken, with cancel | DJI's own low-battery return home watched and said aloud; Cancel return home uses the existing Stop return home (app fork/LowBatteryWatch.kt). The countdown itself stays DJI's | Have *(Jan 1)* |
| Offline download | Going offline (map packs) and local files | Have |
| Background missions and picture-in-picture | No | Can't (safely): automated legs need the app in front |
| Fly-zone warnings, ADS-B | DJI zones on map and AR, airports in AR; AirSense (ADS-B) planes read from the SDK on drones that have it | Part *(Jan 1)* (AirSense untested on a drone) |
| Mission history (start points, coverage) | Survey records and logs | Part |
| Custom remote buttons | None | Gap (RC-N1 has few buttons; check SDK) |
| RTMP live streaming | Live stream to an RTMP address the pilot types (core/LiveStream.kt) | Have *(Jan 1)* (untested on a drone) |
| Drone Manager, deconfliction, teams | One pilot | Not needed |
| Onboard upload, keep flying if link drops, smart onboard resume | Not possible on Air 2 / Mini 2 | Can't |
| Obstacle-avoidance commands | MSDK v5 only | Can't |
| AI assistant connector, cloud uploads to Pix4D/WebODM/Drive | None | Later (not flight features) |

## Build plan and status (branch `experimental/dronelink`)

Functions only: our own names, look and words. Nothing here changes a safety lock: automated sticks stay off at start,
arm and start stay holds, the 5-second warning stays, one reviewed leg at a time, any stick touch stops a leg, safe start
climb and the takeoff-shift check apply to every start and resume. *(Jan 1: "real-drone legs stay shadow only" is no
longer true: since Dec 31, 8798975b, automated runs fly a real drone in the air, untested in real flight.)*

| # | Feature | Where | Status |
|---|---|---|---|
| 1 | Send any mission from the planner to the phone by QR code (same-Wi-Fi link) | planner + app | Built (docs/MISSION_TRANSFER.md) |
| 1b | Mission in the QR code itself, one code or an animated series (no Wi-Fi) | planner + app | Built *(Jan 1)* |
| 2 | Saved progress, resume after a battery swap, start from any spot, mission library | app | Built *(Jan 1)* |
| 3 | Split by battery into parts | planner + app | Built *(Jan 1)* |
| 4 | Spiral, multi-lap and partial orbits; corridor scan; panorama; oblique grid; inspection points; POIs; circular facade | planner (+ app reads them) | Built *(Jan 1)* |
| 5 | Own no-fly and keep-in zones (planning checks, not drone geofences) | planner + app map | Built *(Jan 1)* |
| 6 | Low-battery countdown with cancel and a spoken warning | app | Built *(Jan 1)* |
| 7 | Load a lidar ground model (GeoTIFF) for heights | planner | Built *(Jan 1)*, LAS/LAZ too |
| 8 | Astra pack 08 screens (transfer, resume, planning) | both | Queued after the functions |
| 9 | 3D preview, mission queue, post-flight modeling (pack 08 part 4) | both | Part *(Jan 1)*: 3D Flight studio and photo models in the planner; no mission queue |

Defaults picked: QR link lives 10 minutes on the PC's private addresses only; single code up to about 1 KB compressed, a
series of 700-character codes at 4 a second up to 120 codes, else the Wi-Fi link; panorama 360 = 25 photos, 180 = 5.
Not doing: onboard waypoint upload, flying on after the link drops, obstacle-avoidance commands (not possible with DJI
Mobile SDK 4.18 on these drones), background missions (a leg needs the app in front), stick-speed changes during a leg
(any touch stops the leg on purpose), teams and cloud accounts (one pilot).
