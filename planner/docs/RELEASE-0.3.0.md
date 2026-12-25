# DroneSurvey Planner 0.3.0

Includes everything from the unreleased 0.2 work (known obstacles, sharper maps, mission modes, patrol) plus the
handover round (Dec 25): altitude review, test pattern and review boundary, interchange checks, batch editing, camera
targeting, playback, and Litchi / DJI KMZ interchange. The planner still only plans: it never connects to or commands a
drone, and nothing it does can switch off a lock in the DroneSurvey app.

## What's new

**Heights you can trust** (docs/ALTITUDE.md)
- Each spot shows target height above the ground, height above launch, ground height and where it came from, with
  missing samples called out. A 0 m ground height counts as real data.
- Ground data shows as loading, incomplete, stale or unavailable. Old downloads that finish late are ignored.
- With terrain follow on and ground data missing, saving a flight file is blocked and the save review lists exactly what
  is missing. "Plan heights relative to launch instead" is a separate, explicit choice and recomputes the whole route;
  a route is never part corrected and part not.
- Extra plain spots are added inside long legs where the ground rises or dips more than 5 m from the straight line (on by
  default with terrain follow; never with missing data; within the 2000-spot and 95 m leg limits).
- Unsampled stretches of legs are hatched on the height profile. No wording claims guaranteed clearance.
- An obstacle override whose conflict changed since it was set asks for review. Nothing is raised, overridden or hidden
  automatically.

**Test pattern and review boundary**
- "Test pattern" in the mission chooser: centre → 40 ft north → centre → 40 ft east → centre at 150 ft above ground,
  1 m/s, 5 s hover each, heading 0°, gimbal 0°, review radius 100 ft.
- A review boundary (centre + radius) checks the farthest point of every leg, including split spots, the return leg and
  orbit arcs, and marks any excess on the map, in the warnings and in the save review. It's a planning check only: it
  can't keep the drone inside in flight.

**Windows to Android** (docs/INTERCHANGE.md)
- Opening a mission keeps its original route. Saving compares the new route with it (positions, heights, headings
  including 359°→1°, null headings, actions, speeds, settings, estimate) and, if anything differs, lists it and offers
  "Save as a new file". Unknown fields from opened files are kept.
- A synthetic test-pattern fixture (docs/fixtures/) was parsed by the Android app's own Kotlin core for both drone
  profiles; output in docs/INTERCHANGE.md.

**Editing**
- Multi-select points (Shift/Ctrl click, Ctrl+A, Shift+drag box), a points table, and batch edits (height set/offset,
  heading, gimbal, speed, photo, hover) with a preview of every affected point and one undo per Apply. Reverse, move,
  duplicate, offset, midpoint, delete. Points keep stable ids so actions stay with their point.
- Aim at a target: pick a point (and its height), preview the bearing and gimbal tilt per point, using real ground heights
  under the drone and the target, then Apply. Orbit auto-aim uses ground heights too when they're known.
- Playback: play the route at the drone app's own pace or the planned speed, with heading, camera footprint, heights and
  battery share.

**Other software** (docs/INTEROP.md, docs/COMPARISON.md)
- Export… lists each format with what it's for: DroneSurvey mission (flown by the DroneSurvey app), KML/KMZ (overlay),
  Litchi CSV (third-party app, with a loss report and preview), DJI WPML KMZ (interchange only: DJI Fly waypoint files
  can't be flown by a Mavic Air 2 or Mini 2).
- Import… reads Litchi CSV and DJI WPML KMZ with their heights, headings and gimbal values (KMZ used to come in as flat
  50 m points).

### Safety fixes from the independent review

- Litchi CSV and DJI WPML exports are blocked, like saving a flight file, while terrain follow is on and a ground height is missing. The only way on is the explicit "plan heights relative to launch instead" choice.
- A mission with more than 2,000 spots can't be saved (the drone app refuses the whole file); the save review says so. A hover over 10 minutes is now a red problem.
- Fields from a newer planner on shapes and path points are kept when a file is opened and saved again.
- The save review closes if the plan changes while it's open, and the "saved" mark is for the plan the file was built from.
- "Raise shape" gives a height above takeoff when heights are measured from takeoff (terrain follow off or ground missing).
- An orbit's arc is still checked against the review boundary when terrain spots sit between its circle spots.
- A partial obstacle load (one source failed) gets a caution naming the missing source and is tried again a minute after the next change.
- Ground heights load for the whole orbit circle and the facade's flight line, not only their centre and wall; a plan too large for terrain data no longer freezes the app.
- The test pattern keeps the drone you chose.
- Obstacle override notes name the shape and the distance instead of spot numbers, which shift when terrain spots are added.
- The WPML export notes that its ellipsoidHeight field repeats the height above takeoff.

## Verified here
- 325 unit tests (core maths, files, UI helpers), typecheck, web and Electron builds.
- Electron smoke run of the real app (Linux, offline): area grid and tree density, orbit, patrol, batch edit, playback,
  box select, test pattern (5 spots, 12.19 m max offset), blocked save with missing ground and the explicit
  launch-relative choice, export dialog.
- In CI with internet (Linux and Windows): FAA obstacle file download and parse, OpenStreetMap obstacles (Windows),
  default aerial map tiles, and the Windows installer build with the same smoke run.
- The Android core parser reads the planner's fixture (both profiles, unknown fields ignored).

## Not verified (needs you or a drone)
- Nothing has been flown. Whether an automated leg blends height in a straight line (the terrain-spot logic assumes it).
- Opening planner files in the DroneSurvey app on a phone, with each drone connected; takeoff shift with a terrain-follow
  file.
- A Litchi CSV imported into Litchi Mission Hub and flown; real DJI Fly / Pilot 2 KMZ files.
- The camera footprint against real photos; 1 m/s speed, hovers and finish-hover on the Mavic Air 2 (Mini 2 second).

## Follow-ups
- Split large missions into battery-sized parts; Litchi POI columns; EGM96 conversion for DJI KMZ imports; a canopy
  height for grids; a local lidar file as a terrain source.
