# DroneSurvey Planner compared with four open-source drone planners

Researched 2026-12-25 against our branch `planner/obstacles-hires` (HEAD `01abef7`, which already holds everything on `planner/windows-app` plus obstacles, mission modes and patrol). This was read-only: nothing in our repo was changed.

| Project | Upstream revision | Licence | Stack |
|---|---|---|---|
| droneroute | `2b27ac2d9ff9647bdae3fad9da807bd59d3ef646` | MIT (c) 2025 Ferran Basora | React + Zustand + Mapbox, Node backend, adb CLI |
| DJI-Mapper | `df62e80eb0a8ad27e188e59fc60870b983bb0df3` | MIT (c) 2025 Yaros | Flutter (desktop, web, mobile) with Dart packages for WPML and Litchi |
| FlyPath | `0e313adf204ec2762bf2f02f9a42cb06a298006c` | **GPL v3: study only** | QGIS Python plugin and a shared planning engine |
| WayPoint | `74f16952476ac12a47621f8ec02380cf32c6d982` | MIT (c) 2026 Banaan Kiamanesh | Plain JS + Leaflet + Turf |

Links below have the form `https://github.com/<owner>/<repo>/blob/<rev>/<path>#L<a>-L<b>`. Line numbers were checked against the cloned revisions.

## 1. Comparison table

| | **droneroute** | **DJI-Mapper** | **FlyPath** (GPL, behaviour only) | **WayPoint** | **Ours (DroneSurvey Planner)** |
|---|---|---|---|---|---|
| Mission kinds | Free waypoints; templates for orbit, rectangle grid, facade and freehand "pencil" ([templates.ts L164-L513](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/lib/templates.ts#L164-L513)) | Polygon photo grid only, with optional crosshatch ([drone_mapping_engine.dart L147-L259](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/lib/core/drone_mapping_engine.dart#L147-L259)) | Grid, corridor, oblique, orbit (multi-ring), panorama | Free waypoints; coverage from polygon, line or ellipse with a "resolution level" slider ([coverage.js L913-L1078](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/coverage.js#L913-L1078)) | Path, area grid (tree density, crosshatch, best line order), orbit, patrol, facade (`src/core/generate.ts`) |
| Altitude reference | One `height` per waypoint. `heightMode` (EGM96 / relativeToStartPoint / aboveGroundLevel) is only a label passed into WPML. No terrain. ([types.ts L16](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/shared/src/types.ts#L16), [wpml.ts L174-L176](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/backend/src/lib/wpml.ts#L174-L176)) | Always `relativeToStartPoint`, one altitude for the whole mission ([waylines_wpml.dart L91-L94](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/packages/dji_waypoint_engine/lib/src/waylines_wpml.dart#L91-L94)) | Heights above takeoff from DEM differences ([terrain.py L140-L163](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/terrain.py#L140-L163)). EGM96 ellipsoid conversion for AGL routes ([geoid.py L39-L73](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/geoid.py#L39-L73)) | Relative to the **first waypoint**, which it treats as takeoff ([terrain.js L174-L203](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/terrain.js#L174-L203)) | `altM` above the planned takeoff, plus `aglM` and `groundM` per spot (`src/core/heights.ts`, `docs/MISSION_FORMAT.md`) |
| Terrain data and sampling | None. Mapbox DEM is used only for 3D display | None. "groundOffset" lowers the effective altitude for spacing ([L33-L61](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/lib/core/drone_mapping_engine.dart#L33-L61)) | Terrarium z12 (nearest pixel) or a local DEM layer. **Adds spots where the ground drifts more than a tolerance** ([terrain.py L67-L137](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/terrain.py#L67-L137)) | Terrarium z13, nearest pixel, sampled at waypoints only ([terrain.js L1-L120](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/terrain.js#L1-L120)) | Terrarium z14 with bilinear blending across tile edges (`src/core/elevation.ts`). Every leg checked every 10 m (`legClearances`). Only warns; never adds spots |
| Boundary and radius checks | 2D keep-out polygons: inside, or a segment crossing ([geo.ts L123-L198](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/lib/geo.ts#L123-L198)); airspace zones (EU and UK) | None | Takeoff zone: ground within ±tolerance of a reference elevation **and** every mission point within a signal radius ([takeoff_zone.py L31-L107](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/takeoff_zone.py#L31-L107)) | Removes waypoints inside a boundary or near a line (ui.js L704-L762) | FAA airspace, OSM and FAA obstacles (3D, with buffer), 2000 spots, 100 m legs, 5-120 m. **No radius from takeoff, no keep-in boundary, no user-drawn keep-out shapes** |
| Waypoint editing | Index-based multi-select (replace, toggle, range) ([missionStore.ts L211-L310](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/store/missionStore.ts#L211-L310)); bulk toolbar; drag to reorder; drag heights on an elevation chart ([ElevationGraph.tsx L20-L120](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/components/mission/ElevationGraph.tsx#L20-L120)) | None (grid only) | Reverse route; regenerate from engine | **Stable ids** (`wp-N`); box select; group drag; copy and paste with an offset; insert after; rotate selection; nudge; offset by bearing; batch edit where a blank field means unchanged; undo and redo ([waypoints.js L1-L223](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/waypoints.js#L1-L223), [ui.js L134-L465](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/ui.js#L134-L465)) | One point at a time by index (`src/ui/panel.ts` waypointsControls); drag; midpoint insert; right-click delete; reverse for patrol only; undo (`src/ui/state.ts`) |
| POI, heading and gimbal | POI objects; "toward POI" heading; suggested gimbal pitch ([geo.ts L25-L46](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/lib/geo.ts#L25-L46)); camera frustum drawn in 3D | One mission-wide pitch | Per-ring pitch for orbits; oblique passes | Heading follows the path; tilt-scaled spacing for oblique shots ([ui.js L248-L270](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/ui.js#L248-L270)) | Orbit auto-gimbal `orbitGimbalDeg`; facade level; manual heading and tilt per point. **No POI** |
| Preview and simulation | 2D/3D map with 3D buildings and camera frustums; elevation chart. No playback | Info panel (area, photos, time); shutter-speed advice | QGIS layers per flight; contours; takeoff zone | Curved-turn preview ([waypoints.js L225-L292](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/waypoints.js#L225-L292)) | Height chart (`src/ui/profile.ts`); estimates; warnings. **No playback, no camera footprint** |
| Large missions | None | None | Split by waypoint cap and battery, "N of M" files, shared or per-flight takeoff reference ([mission_export.py L89-L114](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/mission_export.py#L89-L114), [planning_adapter.py L340-L364](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/planning_adapter.py#L340-L364)) | None | Battery count only. A warning asks the user to split by hand |
| Export | DJI WPML KMZ (template.kml + waylines.wpml) ([wpml.ts L140-L317](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/backend/src/lib/wpml.ts#L140-L317)); adb push to a DJI RC | WPML KMZ, **Litchi CSV** ([litchi_csv.dart L7-L83](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/packages/litchi_waypoint_engine/lib/src/litchi_csv.dart#L7-L83)) | WPML (consumer and Pilot 2), DSM; writes straight to an RC over MTP | WPML KMZ, KML, own CSV ([export.js L252-L610](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/export.js#L252-L610)) | `.dsmission` JSON, KML/KMZ (MSL `absolute` when ground is known) |
| Import | WPML KMZ, POIs rebuilt from `waypointPoiPoint` (kmzParser.ts L89-L200) | KML polygon | Engine JSON, QGIS layers | KML, KMZ, **WPML**, CSV with header aliases ([export.js L922-L1260](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/export.js#L922-L1260)) | KML/KMZ shapes, and our own KML round trip. A DJI WPML KMZ would import as flat 50 m points; its heights, headings and gimbal values are lost |

## 2. Notes on each project

### 2.1 droneroute (fcsonline/droneroute, MIT)

**Data model** ([types.ts L198-L246](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/shared/src/types.ts#L198-L246)): a flat `Waypoint[]` with `index`, a `height`, `useGlobal*` flags, `headingMode` (followWayline / manually / fixed / smoothTransition / towardPOI), `poiId`, `turnMode` and `gimbalPitchAngle`. The mission also holds `PointOfInterest {id, lat, lon, height}` and keep-out `Obstacle {vertices}`.
- Our equivalent: `PlanItem`s that generate a `RouteWaypoint[]` (`src/core/types.ts`).
- Gap: we have no POI object, no heading mode per point, and no keep-out shapes the user draws.

**Selection and batch editing** ([missionStore.ts L211-L310](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/store/missionStore.ts#L211-L310)): a `Set<number>` of indices with an anchor. Shift extends a range from the anchor; Ctrl toggles. `updateSelectedWaypoints(partial)` merges a patch into every selected waypoint. Reordering re-indexes everything, so selection is lost after a reorder.
- BulkActionToolbar ([BulkActionToolbar.tsx](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/components/waypoint/BulkActionToolbar.tsx)) sets height, speed, gimbal, heading mode or POI on the selection.
- Disposition: **adopt the idea**, but key selection by stable ids rather than indices (see WayPoint).

**Elevation graph** ([ElevationGraph.tsx L20-L120](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/components/mission/ElevationGraph.tsx#L20-L120)): waypoint heights by index (not distance), and you drag a dot to change a height (2-500 m). It shows no terrain.
- Ours (`src/ui/profile.ts`) is by distance and shows ground, which is better.
- Disposition: **adopt the "drag a dot to set height" interaction** on our chart for path points (it writes `aglM`).

**POI heading and gimbal**: see section 4. Bearing to the POI plus `-atan2(Δh, horizontal)`. Terrain is ignored.

**Templates**:
- The orbit faces the centre with a pitch computed from altitude and radius, the target always at ground level ([L164-L214](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/lib/templates.ts#L164-L214)).
- The facade pitches each row toward the base of the wall ([L388-L394](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/lib/templates.ts#L388-L394)).
- The pencil path resamples a freehand line to N points and can face a POI ([L430-L513](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/lib/templates.ts#L430-L513)).
- Disposition:
  - Orbit: **already have** (`orbitGimbalDeg` also handles target height).
  - Facade: ours holds the camera level, which is right for photogrammetry, so **skip**.
  - Freehand resample: **skip**; our patrol and path cover it.

**Keep-out polygons** ([geo.ts L123-L198](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/lib/geo.ts#L123-L198)): 2D tests for a point inside, and for a segment crossing an edge.
- Ours: obstacles are 3D, with a buffer and height (`src/core/obstacles.ts`), but only from OSM and FAA.
- Disposition: **adopt the idea of user-drawn keep-out (no-fly) and keep-in (boundary) polygons** and feed them into our existing checker.

**WPML export** ([wpml.ts L140-L317](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/backend/src/lib/wpml.ts#L140-L317)):
- Writes `wpmz/template.kml` and `wpmz/waylines.wpml`, with `heightMode` copied from settings and `executeHeight = wp.height`.
- `ellipsoidHeight` is written equal to `height`, which is **wrong for EGM96 or AGL**.
- Writes `waypointPoiPoint` as `lat,lon,height` together with a precomputed heading angle.
- Disposition: for our drones (MSDK v4 Mavic Air 2 / Mini 2) WPML is **interop only**. DJI Fly flies it on the Mini 4 Pro, Air 3 and similar, not on ours. **Adopt as an export and import format, written in our own code**, with `relativeToStartPoint` and `executeHeight = altM` (exact for us). The bug above is a lesson to label references correctly.

**CLI** ([cli/src/constants.ts L1-L30](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/cli/src/constants.ts#L1-L30)): uses adb to push a KMZ into `Android/data/dji.go.v5/files/waypoint/<uuid>/` on DJI RCs.
- Disposition: **idea only (low priority)**. An optional "Send to phone over USB (adb)" for `.dsmission` would need developer mode on the phone, and the pilot would have to approve each copy. It is not worth it before Android file-open works well.

### 2.2 DJI-Mapper (prinako/DJI-Mapper, MIT)

**Grid engine** ([drone_mapping_engine.dart L33-L61, L147-L259](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/lib/core/drone_mapping_engine.dart#L33-L61)):
- GSD comes from sensor width and focal length.
- It walks a rotated bounding box and keeps the points that fall inside the polygon. With a home point, it tries forward and reversed orders (and horizontal-first vs vertical-first for the fill) and keeps the one that ends nearest home.
- Ours is more exact (edge crossings, margin, line-direction optimisation), so **already have / ours better**.

**`groundOffset`** ([L33-L49](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/lib/core/drone_mapping_engine.dart#L33-L49)): "height of target surface above ground". Spacing uses `altitude - groundOffset`.
- Gap: for a forest, overlap should be computed at **canopy height**, not at the ground. Otherwise the real overlap on the treetops is much lower than the slider says.
- Disposition: **adopt the idea** as an optional "canopy / target height" on grids, used beside our tree-density slider. It is small and directly helps the tree-density request.

**Shutter and interval advice** ([L428-L468](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/lib/core/drone_mapping_engine.dart#L428-L468)): `shutter = GSD / speed`, snapped to standard speeds; `photoInterval = photoSpacing / speed`.
- Disposition: **adopt the idea** as an info line (for example, 2 cm GSD at 3 m/s gives 1/150 s or faster).

**Camera preset** ([preset_manager.dart L8-L15](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/lib/presets/preset_manager.dart#L8-L15)): Mavic Air 2 12 MP is 6.35 × 4.94 mm sensor, 4.8 mm focal length.
- That gives about 67° horizontal FOV.
- Ours (84° diagonal, 4:3) gives about 71.5° horizontal, which matches the published 84° and the 4.49 mm real focal length.
- Disposition: **keep ours**. Note that their preset is about 7 % narrower, so it is conservative.

**Litchi CSV**: see section 3. The disposition is **adopt (own code)**, and it matters most for this pilot because Litchi flies the Mavic Air 2 and Mini 2 today.

**WPML** ([export.dart L232-L275](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/lib/layouts/export.dart#L232-L275)): one height for all; `followWayline`; stop at each point; a gimbal "evenly rotate" action at waypoint 0; hover; takePhoto. `droneEnumValue` is fixed at 68. Disposition: reference only.

**Known issues to avoid**:
- `AltitudeMode.agl` → "0" and `msl` → "1" ([litchi_csv.dart L68](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/packages/litchi_waypoint_engine/lib/src/litchi_csv.dart#L68)). Litchi's actual meaning is 0 = above takeoff and 1 = above ground (section 3), so their enum names are wrong even though the default output (0) is what most people want.
- A missing POI writes `poi_altitudemode` = 1.
- The `photoTimeInterval` doc comment says milliseconds, but the Litchi field is seconds.

### 2.3 FlyPath (dronnix-io/FlyPath, GPL v3): behaviour described in our own words, no code used

**Terrain densify** ([terrain.py L67-L137](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/terrain.py#L67-L137)):
1. Sample the ground at candidate points along each flight line (spacing tied to the tolerance, about 8-30 m).
2. Walk the candidates, and keep a candidate as a new waypoint whenever its ground differs from the last kept waypoint's ground by more than a tolerance.
3. If the waypoint count goes over budget, double the tolerance and retry, up to 6 times, then fail with a message.
4. Heights are then `alt + (ground - base)`. Only differences are used, so the DEM datum cancels out ([L140-L163](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/terrain.py#L140-L163)).

- Ours: every spot gets a terrain-relative height, but between two spots the drone flies a straight blended line. A ridge in the middle of a leg (path, patrol, orbit and facade legs up to 95 m, or long empty legs) only produces a warning.
- Disposition: **adopt the idea, written from scratch.** It is our top terrain item (ranked list #1). It can be done better than FlyPath, using the *straight-line error* rather than the drift from the last kept point, so a constant slope adds no spots.

**Takeoff zone** ([takeoff_zone.py L31-L107](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/takeoff_zone.py#L31-L107)):
- Takes a grid of DEM samples around the mission. It keeps cells whose ground is within ±tolerance of the reference takeoff elevation and from which **every** mission point is within a signal radius.
- It shows the GSD change that the tolerance implies (tolerance / altitude × 100 %).
- Disposition: **adopt the idea.** This is what the owner asked for ("take off point should be tolerant of shifting") and it covers the radius check.

**Launch datum offset** (`launch_offset_m` in [mission_export.py L11-L60](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/mission_export.py#L11-L60)): every written height is shifted by the elevation difference of the actual launch spot.
- Our file already stores `groundM` and `aglM` per spot, so the drone app *can* rebase from the real home point's ground.
- Disposition: **adopt for Windows→Android.** Document a rebase rule in MISSION_FORMAT.md, applied only after the pilot approves it.

**EGM96 geoid** ([geoid.py L1-L73](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/geoid.py#L1-L73)): a 0.5° grid with bilinear lookup, for WGS84-ellipsoid AGL routes.
- Disposition: **skip for now.** Our drones fly relative to takeoff. It is only needed if we export WPML `EGM96` or `aboveGroundLevel` routes. If we ever do, build our own grid from NGA's public-domain EGM96, not FlyPath's `.bin` file.

**Splitting** ([mission_export.py L89-L114](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/mission_export.py#L89-L114), [planning_adapter.py L340-L364](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/planning_adapter.py#L340-L364)):
- Writes one file per flight, named `name_01_of_N`.
- Each flight's heights use either a **shared** reference (the first ground of the whole mission) or a **per-flight** one (the first ground of that flight).
- Disposition: **adopt the idea** (ranked #7).

**Low-altitude opt-in** ([low_altitude_controller.py L1-L37](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/low_altitude_controller.py#L1-L37)): below each mode's minimum height (30 m mapping, 10 m orbit) the pilot must accept responsibility once and confirm again on every export.
- Ours: the planner never sets a spot lower than 5 m by itself and warns under it. The drone app has had no floor since Dec 31.
- Disposition: **adopt the pattern** for our obstacle "Override". It fits the "explicit pilot approval" rule.

**Corridor planner** ([corridor_geometry.py L63-L105](https://github.com/dronnix-io/FlyPath/blob/0e313adf204ec2762bf2f02f9a42cb06a298006c/corridor_geometry.py#L63-L105)): parallel passes offset across a centre line.
- Disposition: **later.** It would be useful for power-line or road strips, but the patrol plus grid modes cover most of it.

**Local DEM layer**: terrain from a user-chosen raster (for example 1 m lidar).
- Disposition: **adopt the idea later** (honourable mention). It needs a GeoTIFF reader (`geotiff` on npm is MIT).

### 2.4 WayPoint (BanaanKiamanesh/WayPoint, MIT)

**Stable ids and editing**:
- Every waypoint has an id `wp-N`, and selection is a `Set` of ids, so it survives reorders ([waypoints.js L485-L527](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/waypoints.js#L485-L527)).
- Box select uses Shift-drag on the map; Ctrl adds to the selection (main.js L290-L372).
- Dragging one selected marker moves the whole selection (waypoints.js L418-L462).
- Copy and paste puts each paste 5 m further NE ([L1-L79](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/waypoints.js#L1-L79)).
- "Insert after" places the new point at the midpoint to the next point, or extends 25 % past the last point, and copies its settings ([L169-L223](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/waypoints.js#L169-L223)).
- Rotate selection turns points about their centroid **and adds the same angle to their headings** ([ui.js L134-L179](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/ui.js#L134-L179)).
- Reverse order ([L181-L186](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/ui.js#L181-L186)).
- Batch edit: each field left blank stays unchanged ([L352-L411](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/ui.js#L352-L411)).
- Nudge N/E/S/W by a step, or offset by distance and bearing ([L425-L465](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/ui.js#L425-L465)).
- Ours: single-index selection; no group operations except reverse on patrol.
- Disposition: **adopt the set of operations, written in our own code** (ranked #4).

**Terrain correction** ([terrain.js L136-L220](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/terrain.js#L136-L220)): z13, nearest pixel, waypoints only. The first waypoint is used as takeoff. An optional "max altitude" cap is applied to the *MSL* value and then mixed with relative heights, which looks wrong.
- Ours is better (z14, bilinear, legs sampled, explicit takeoff), so **already have**.

**Oblique spacing** ([ui.js L248-L270](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/ui.js#L248-L270)): effective distance = altitude / cos(tilt from nadir), capped at ×4. Disposition: **small idea** for orbit and patrol photo spacing; low priority.

**Import** ([export.js L922-L1260](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/export.js#L922-L1260)): reads WPML Placemarks by `wpml:index`, takes the gimbal from actions, and reads the path mode and finish action. The CSV reader accepts header aliases (lat/latitude/y, alt/altitude/height, …).
- Disposition: **adopt the idea** of a forgiving CSV import, including Litchi CSV, plus WPML import.

**KML export bug** ([export.js L547-L583](https://github.com/BanaanKiamanesh/WayPoint/blob/74f16952476ac12a47621f8ec02380cf32c6d982/js/export.js#L547-L583)): writes heights relative to takeoff but labels them `absolute` (MSL). Ours labels correctly, so this is a lesson only. Their WPML also writes `ellipsoidHeight = relative height`, the same mistake as droneroute.

**Curved-turn preview** (L225-L292): not relevant, because our app stops at each spot. **Skip.**

## 3. Litchi CSV column spec

**Sources.** The writer is DJI-Mapper [`packages/litchi_waypoint_engine/lib/src/litchi_csv.dart` L7-L83](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/packages/litchi_waypoint_engine/lib/src/litchi_csv.dart#L7-L83). The codes come from [`enums.dart` L1-L14](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/packages/litchi_waypoint_engine/lib/src/enums.dart#L1-L14) and [`action.dart` L3-L10](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/packages/litchi_waypoint_engine/lib/src/action.dart#L3-L10). Field limits are in [`waypoint.dart` L26-L75](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/packages/litchi_waypoint_engine/lib/src/waypoint.dart#L26-L75), the expected output in [`test/litchi_csv_test.dart`](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/packages/litchi_waypoint_engine/test/litchi_csv_test.dart), and the use in [`lib/layouts/export.dart` L205-L230](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/lib/layouts/export.dart#L205-L230).

The meanings of `altitudemode` and `poi_altitudemode`, the units of the intervals and the limits were cross-checked against the third-party Litchi Mission Utilities CSV reference, https://www.litchiutilities.com.wesbarris.com/docs/litchiCsv.php. That is not Litchi's own documentation. Before release, check one export by importing it into Litchi Mission Hub.

**Units.** Metres, as the header says `(m)`. Litchi also accepts feet when the header says `(ft)`, for example `altitude(ft)`, `curvesize(ft)`, `poi_altitude(ft)`. Always write the `(m)` headers.

**Line endings.** DJI-Mapper's `ListToCsvConverter` writes CRLF (`\r\n`) between rows (see its test).

Column order:

| # | Header (exact) | Unit / codes | DJI-Mapper source | Notes |
|---|---|---|---|---|
| 1 | `latitude` | decimal degrees WGS84 | L17, L42 | |
| 2 | `longitude` | decimal degrees | L18, L43 | |
| 3 | `altitude(m)` | metres; reference set by column `altitudemode` | L19, L44 | Litchi range about -200 to 500 m. DJI-Mapper writes an int |
| 4 | `heading(deg)` | 0-360, true north clockwise | L20, L45 (null → "0") | Used only when the mission's global Heading Mode is "Custom", which **is not stored in the CSV** |
| 5 | `curvesize(m)` | metres, ≥0 | L21, L46 (default 0) | Used only with the "Curved Turns" path mode. Write 0 for stop-at-each-point |
| 6 | `rotationdir` | 0 = clockwise, 1 = counter-clockwise | L22, L47-L48 | Direction to rotate to the next heading |
| 7 | `gimbalmode` | 0 = disabled, 1 = focus POI, 2 = interpolate | L23, L50-L55 | DJI-Mapper allows a pitch only with mode 2 (waypoint.dart L70-L71) |
| 8 | `gimbalpitchangle` | degrees; 0 level, -90 down | L24, L56 | Used only when `gimbalmode` = 2. DJI-Mapper asserts -90..60; the Litchi reference gives -90..20 |
| 9.. | `actiontype1`,`actionparam1` … `actiontypeN`,`actionparamN` | see the action table | L26-L27, L58-L67 | N = the largest action count in the mission (Litchi's limit is 15). Empty slots get `-1`,`0` |
| next | `altitudemode` | **0 = above takeoff, 1 = above ground** | L29, L68 | DJI-Mapper's enum names (`agl`→0, `msl`→1) are wrong labels. Litchi works out "above ground" itself and assumes the takeoff ground equals the ground under waypoint 1. **Write 0 with `altitude(m) = altM`, which is exactly what our file holds** |
| next | `speed(m/s)` | m/s for the leg leaving this waypoint; 0 = the mission's global speed | L30, L69 | DJI-Mapper writes an int. Careful: Litchi's speed applies to the leg *leaving* a waypoint, while ours is on the leg *arriving* (`speedMps`). Shift by one when converting |
| next | `poi_latitude` | degrees; 0 = no POI | L31, L70 | |
| next | `poi_longitude` | degrees; 0 = no POI | L32, L71 | |
| next | `poi_altitude(m)` | metres, reference set by the next column | L33, L72 | Used with `gimbalmode` = 1 to work out the pitch |
| next | `poi_altitudemode` | 0 = above takeoff, 1 = above ground | L34, L73 | DJI-Mapper writes "1" when there is no POI (a side effect of a null check). Harmless, but write 0 |
| next | `photo_timeinterval` | **seconds**; -1 = off | L35, L74 | DJI-Mapper's doc comment says milliseconds; the Litchi reference says seconds. Only one of the two intervals may be set (waypoint.dart L72-L73) |
| last | `photo_distinterval` | metres; -1 = off | L36, L75 | |

Action codes ([action.dart L3-L10](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/packages/litchi_waypoint_engine/lib/src/action.dart#L3-L10)):

| `actiontypeK` | Meaning | `actionparamK` | Our action |
|---|---|---|---|
| -1 | none (padding) | 0 | none |
| 0 | stay for (hover) | **milliseconds** (DJI-Mapper multiplies seconds by 1000, export.dart L219-L222) | `hover {seconds}` → `seconds*1000` |
| 1 | take photo | ignored, 0 | `photo` |
| 2 | start recording | 0 | `videoStart` |
| 3 | stop recording | 0 | `videoStop` |
| 4 | rotate aircraft | heading 0-360° | could carry our per-point `headingDeg` without needing Custom heading mode |
| 5 | tilt camera | pitch, -90 to 20 (or 60) | could carry our per-point gimbal value as an action |

How to export our route:
- One row per `RouteWaypoint`.
- `altitude(m)` = `altM`, with `altitudemode` = 0.
- `gimbalmode` = 2, with `gimbalpitchangle` = `gimbalPitchDeg`.
- `heading(deg)` = `headingDeg`, or the bearing to the next spot when it is null. Also add action 4 when the heading is set.
- `speed(m/s)` = the next waypoint's `speedMps` (shifted), at most 3.
- `curvesize` = 0.
- POI columns = 0 unless a POI is used.
- Both photo intervals = -1.
- Tell the user to set Heading Mode "Custom" and path "Straight lines" in Mission Hub.
- Litchi's own mission size limit was not verified. The 99-waypoint figure some people quote is unconfirmed, so check it in the Hub before deciding whether to split.

## 4. droneroute POI heading and gimbal pitch

**Heading.**
- Code: `resolveHeading` in [CameraFrustum.tsx L49-L57](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/components/map/CameraFrustum.tsx#L49-L57), `computeBearing` in [wpml.ts L245-L258](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/backend/src/lib/wpml.ts#L245-L258), and the orbit in [templates.ts L183-L187](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/lib/templates.ts#L183-L187).
- In words: the great-circle initial bearing from the waypoint to the POI.
- In maths, with φ for latitude and λ for longitude:
  - y = sin(Δλ)·cos φ_poi
  - x = cos φ_wp·sin φ_poi − sin φ_wp·cos φ_poi·cos Δλ
  - heading = atan2(y, x) in degrees, normalised to 0-360
- For WPML it is folded into -180..180 and rounded to a whole degree ([WaypointEditor.tsx L32-L50](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/components/waypoint/WaypointEditor.tsx#L32-L50)).
- The WPML also carries `waypointPoiPoint = lat,lon,height`, so DJI's firmware can aim during the leg too.

**Gimbal pitch.**
- Code: `calculateIdealGimbalPitch` in [geo.ts L25-L46](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/lib/geo.ts#L25-L46).
- In words: the angle down from level to the POI, using the height difference over the horizontal distance.
- In maths:
  - d = haversine distance from the waypoint to the POI, with R = 6 371 000 m
  - Δh = wp.height − poi.height (positive means the drone is above the POI)
  - if d < 0.01 m, pitch = −90 (straight down)
  - otherwise pitch = round(−atan2(Δh, d)·180/π)
  - the slant distance √(d² + Δh²) is shown in the tooltip
- It is only a *suggestion*: the user clicks to apply it.
- The orbit and facade templates use the same formula with `poi.height` = 0, that is Δh = altitude and d = radius or wall distance ([templates.ts L189-L194](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/lib/templates.ts#L189-L194), [L390-L393](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/frontend/src/lib/templates.ts#L390-L393)).

**Terrain and MSL.** **Neither is accounted for.**
- `wp.height` and `poi.height` are compared directly, in whatever `heightMode` the mission uses, and the POI height is a bare number with no reference.
- With relative-to-takeoff heights on sloping ground the pitch is wrong by atan of (ground difference / distance). For example, a POI 30 m lower than the takeoff, 100 m away, is about 17° off.
- There is no clamp to the gimbal's range in the helper. The bulk editor clamps elsewhere.

**Our version (recommended).** Do it in MSL:
- drone_MSL = takeoffGround + altM, or groundM + aglM
- poi_MSL = ground(poi) + poiHeightAboveGround
- pitch = clamp(−atan2(drone_MSL − poi_MSL, d), −90, 0)

When ground data is missing, fall back to relative heights with a warning. This extends our existing `orbitGimbalDeg(aglM, targetHeightM, radiusM)`, which is the same formula without terrain. Mavic Air 2 and Mini 2 gimbals tilt from −90 to 0 by default, and to +20/+24 only with "upward gimbal" enabled. Keep the clamp at 0 to match `MISSION_FORMAT.md`.

## 5. Licensing notes

- **droneroute, DJI-Mapper, WayPoint (MIT)**: code may be reused if the copyright line and the MIT permission notice go with it (for example a `THIRD_PARTY_NOTICES.md` and a header comment on any copied function). Nothing here is worth copying verbatim. Every useful piece is a few lines of standard maths (bearing, atan2, CSV writing) or a UI pattern. **Recommendation: write our own and copy nothing.** If someone later wants to lift a function, the only plausible ones are droneroute's `segmentIntersectsPolygon` and WayPoint's `GetInsertLatLngAfterIndex`, and both are trivial.
- **FlyPath (GPL v3)**: no code, tests, fixtures or data files (including `geoid_egm96_30min.bin`) may go into our project. Algorithms and ideas are not copyrightable, so the descriptions in section 2.3 are written in our own words and any implementation must be written from scratch. If we need EGM96, generate a grid from NGA's public-domain EGM96 coefficients ourselves.
- **Litchi CSV and DJI WPML formats**: file formats themselves are not copyrighted. Field names come from public documentation and real files.
- **Data sources**: AWS Terrain Tiles (we already use them), OurAirports (already in the drone app), NGA EGM96 (public domain).

## 6. Top 8 improvements, ranked

These are ranked for a Mavic Air 2 / Mini 2 pilot whose app flies one reviewed straight leg at a time (no DJI waypoint engine in MSDK v4), weighed against the stated priorities. Each item says what we already have so nothing is duplicated.

1. **Add terrain spots inside long legs (priority 1).**
   - The problem: the drone flies a straight blended line between spots. `legClearances` only *warns* when a ridge or gully sits in the middle of a leg, and `splitLongLegs` blends height linearly.
   - The fix: a `densifyForTerrain(raw, elev, tolerance, budget)` step in `generate.ts` / `heights.ts`, applied after `splitLongLegs`. Along each leg, sample the ground every few metres (matched to the z14 pixel, about 7 m). Where the ground departs from the straight line between the leg's ends by more than a tolerance (default 3-5 m), insert plain spots with no actions, recursively, like line simplification. Relax the tolerance until the 2000-spot cap fits.
   - Also add a "lowest clearance" floor that lifts an inserted spot if the blend would still pass under the minimum clearance. Show the added count in the summary.
   - Idea from FlyPath, our own implementation. It needs a physical check that the app's leg profile really is a straight blend; it may climb first.
2. **Takeoff tolerance zone, radius check and safe rebase (priorities 1, 2, 6; the owner asked for this).**
   - Shade the area around the planned takeoff where the ground is within ±N m (default 3 m) of the planned takeoff ground **and** where every spot stays within a max radius.
   - Show "taking off 3 m higher makes the mission 3 m lower above the ground (−5 % GSD)".
   - Add `settings.takeoffToleranceM` and `settings.maxRadiusM` to the file (optional fields).
   - In MISSION_FORMAT.md, define how the drone app may **offer** to rebase `altM = groundM − actualHomeGround + aglM` when home is away from the plan (it never does this automatically, and the pilot must approve), or refuse and ask the pilot to fly manually to a known safe XYZ.
   - Idea from FlyPath's takeoff zone and launch offset.
3. **Mission boundary and radius validation (priority 2).**
   - A user-set max distance from takeoff (default 500 m, the pilot's VLOS choice), checked per spot and per leg, at danger level.
   - An optional keep-in boundary polygon: every spot and every leg must stay inside, using segment crossing.
   - User-drawn keep-out polygons with an optional ceiling, which feed the existing obstacle checker (with Override, as for OSM and FAA obstacles).
   - A one-time accept-responsibility prompt for overrides, like FlyPath's low-altitude opt-in, written in our own code.
   - Ideas from droneroute (keep-out polygons) and FlyPath (signal radius).
4. **Multi-select and batch editing with stable point ids (priority 3).**
   - Add an optional `id` to `PathPoint` (the format stays compatible). Selection becomes a set of ids.
   - Click selects; Shift-click selects a range; Ctrl-click toggles; Shift-drag box-selects.
   - Batch panel with blank meaning unchanged: height, facing (or "face POI"), tilt, actions, hover.
   - Delete selected, reverse a path, insert after, copy and paste with an offset, nudge, offset by bearing, rotate about the centroid (headings rotate too), "drop into its own shape".
   - Drag a dot on the height chart to set that point's `aglM`.
   - Undo already exists, so each batch is one undo step.
   - Ideas from WayPoint and droneroute, our own code.
5. **POI targeting with terrain-correct maths (priority 4).**
   - A plan-level `pois` list: `{id, name, lat, lon, heightAboveGroundM}`.
   - Path points, patrol, and orbit (in place of `targetHeightM`) can face a POI. The heading is the bearing to the POI; the pitch is `−atan2(droneMSL − poiMSL, d)` clamped to −90..0, using DEM ground under both (section 4).
   - Values are **baked into `headingDeg` and `gimbalPitchDeg`**, so the Android app needs no change. The POI is kept in `plan` for editing only.
   - Show a camera-footprint wedge on the map for the selected point.
   - This improves on droneroute, which ignores terrain.
6. **Mission preview and simulation (priority 5).**
   - A timeline slider with play, pause and step that moves a drone marker along the route at the drone app's own pace (`estimate.ts` leg timing: 2 m/s across, 1 m/s up, 15 s per spot).
   - Show heading, the camera ground footprint (from height, tilt, heading and FOV in `camera.ts`), elapsed time, battery share, and the leg's lowest clearance.
   - It syncs with the profile chart and the warnings list (click a warning to jump to its leg).
   - None of the four projects has playback. droneroute's frustum and 3D view are the closest. Optional MapLibre `raster-dem` 3D terrain from the same Terrarium tiles would be a stretch goal.
7. **Split a large mission into battery-sized files (priority 6).**
   - When the route is over 2000 spots or more than one battery (70 % of rated time, our existing figure), offer "Split into N missions".
   - Cut at the ends of grid lines or shapes, and write `Name 1 of N.dsmission` … with `plan.part = {index, count, of: missionId}`.
   - Each part either keeps the **shared** takeoff reference (same launch spot) or gets its **own**. The first is the default, and parts must never mix them silently.
   - The drone app shows "part 2 of 3" and where the last part ended, so the pilot can resume after a battery swap.
   - Idea from FlyPath.
8. **Interop: Litchi CSV export and import, DJI WPML KMZ export and import (priority 7).**
   - Litchi CSV as in section 3. It is the most useful export, because Litchi flies the Mavic Air 2 and Mini 2 today, which gives the pilot a fallback while our drone app is pre-alpha.
   - WPML out: `relativeToStartPoint`, `executeHeight = altM`, heading and gimbal per point, photo, hover and record actions, marked as "for DJI Fly drones; not flown by DroneSurvey on Mavic Air 2 / Mini 2".
   - WPML in: read `wpml:executeHeightMode` / `heightMode`, and convert `aboveGroundLevel` or `EGM96` with the DEM, warning if it can't.
   - A forgiving CSV import with header aliases.
   - Fix the current KMZ import so a DJI `wpmz/template.kml` is recognised rather than read as flat 50 m points.

**Honourable mentions** (small, high value, could ride along):
- A canopy or target height on grids, so overlap is computed at the treetops (DJI-Mapper `groundOffset`). This pairs with the tree-density slider.
- Shutter-speed advice: GSD / speed.
- A local GeoTIFF DEM (lidar) as an elevation source.
- Oblique photo spacing using altitude / cos(tilt).
- An optional adb "send to phone" for `.dsmission` (droneroute CLI pattern, pilot-approved each time).

**Physical drone testing needed**: whether the app's legs really fly a straight altitude blend (this decides #1); takeoff-shift rebasing (#2); the camera footprint against real photos (#5); Litchi CSV on a real Mini 2 or Mavic Air 2 in Litchi (#8); and the battery-split resume (#7).
