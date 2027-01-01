# Windows → Android hand-off check

What the Android drone app's own parser does with a `.dsmission` file from this planner, checked by running the
Android core code itself on a synthetic fixture. Contract: `docs/MISSION_FORMAT.md` (version 1).

## How it was checked

- Fixture: `docs/fixtures/test-pattern-synthetic.dsmission` (same file as `test/fixtures/…`), made by the planner core
  (`test/fixture.test.ts`; `UPDATE_FIXTURES=1 npx vitest run test/fixture.test.ts` rewrites it). It is the Test pattern
  around a made-up centre, 40.0000, −105.0000, on made-up ground (1600 m, rising 1 m every 10 m north), terrain follow on,
  Mavic Air 2, with a 100 ft review boundary.
- Two variants made from it for the check only: the same file with `"drone": "MINI_2"`, and the same file with extra fields
  the Android side doesn't know (`futureTopLevel`, `settings.takeoffToleranceM`, `settings.terrainSpots`,
  `settings.terrainSpotToleranceM`, `settings.obstacleOverrideNotes`; `settings.reviewBoundary` is in the fixture itself).
- Android core: `core/src/main/kotlin` of the drone app's newest branch, `fork/field-missions` at `a0c60f0`, compiled with
  the Kotlin 2.0.21 compiler (`kotlin-compiler-embeddable-2.0.21.jar`, `kotlin-stdlib-2.0.21.jar`) together with a small
  driver that calls `MissionFormat.parse`, `MissionCheck.warnings(m, home = planned takeoff, connected = MAVIC_AIR_2 / MINI_2)`,
  `MissionRoute.spots` and `MissionFormat.write`. No Android device or emulator was involved.

## Output (Android core parser)

```
=== test-pattern-synthetic.dsmission
parsed: version=1 name="Basic test pattern (synthetic)" drone=MAVIC_AIR_2 createdBy="DroneSurvey Planner 0.3.0"
takeoff: lat=40.0 lon=-105.0 groundM=1600.0
settings: MissionSettings(speedMps=1.0, terrainFollow=true, elevationSource=AWS Terrain Tiles (USGS 3DEP in the US), finishAction=hover, maxLegM=95.0)
estimate: MissionEstimate(distanceM=49.0, flightTimeS=129.0, photos=0, batteries=1)
route: 5 waypoints; items=1 types=[waypoints]
  wp1: lat=40.0 lon=-105.0 altM=45.72 aglM=45.72 groundM=1600.0 speed=1.0 heading=0.0 pitch=0.0 actions=[hover 5 s] item=0
  wp2: lat=40.0001096 lon=-105.0 altM=46.94 aglM=45.72 groundM=1601.22 speed=1.0 heading=0.0 pitch=0.0 actions=[hover 5 s] item=0
  wp3: lat=40.0 lon=-105.0 altM=45.72 aglM=45.72 groundM=1600.0 speed=1.0 heading=0.0 pitch=0.0 actions=[hover 5 s] item=0
  wp4: lat=40.0 lon=-104.9998569 altM=45.72 aglM=45.72 groundM=1600.0 speed=1.0 heading=0.0 pitch=0.0 actions=[hover 5 s] item=0
  wp5: lat=40.0 lon=-105.0 altM=45.72 aglM=45.72 groundM=1600.0 speed=1.0 heading=0.0 pitch=0.0 actions=[hover 5 s] item=0
app: distance=48.753 m appTime=132.3 s hover=25.0 s photos=0 skipped=[]
shapes: [Line:Test pattern]
warnings (home = planned takeoff, connected MAVIC_AIR_2):
  (none)
warnings (home = planned takeoff, connected MINI_2):
  - The mission was planned for a DJI Mavic Air 2, but a DJI Mini 2 is connected. Photo spacing and overlap were worked out for the other camera.
guided spots: 5; heights=[45.72, 46.94, 45.72, 45.72, 45.72] groundKnown=[true]
app rewrite keeps top-level=[format, version, name, createdBy, createdAt, drone, takeoff, settings, estimate, route, plan] settings=[speedMps, terrainFollow, elevationSource, finishAction, maxLegM]
=== test-pattern-mini2.dsmission
parsed: version=1 name="Basic test pattern (synthetic)" drone=MINI_2 createdBy="DroneSurvey Planner 0.3.0"
(route, settings, estimate, spots identical to the first file)
warnings (home = planned takeoff, connected MAVIC_AIR_2):
  - The mission was planned for a DJI Mini 2, but a DJI Mavic Air 2 is connected. Photo spacing and overlap were worked out for the other camera.
warnings (home = planned takeoff, connected MINI_2):
  (none)
=== test-pattern-extra-fields.dsmission
(parsed exactly like the first file: same settings object, same 5 waypoints, same warnings; the unknown fields are ignored)
```

What this shows:

- The file parses with both drone profiles; five waypoints in order, the three centre visits each keep their own
  `hover 5 s`; headings 0, tilt 0, speed 1 m/s; no photos; nothing skipped.
- `altM` is what the app flies: 46.94 m at the north point is 45.72 m above its (made-up) ground, 1.22 m higher than the
  takeoff's. The app treats the ground as known (`groundKnown` true) because the takeoff and the spots have `groundM`.
- Profile mismatch is flagged on the Android side when the other drone is connected. On the planner side the save
  review's first line says which drone the file is for and that the app warns with the other one connected.
- Distance: planner 48.768 m (its estimate rounds to 49), Android 48.753 m: the two use slightly different earth radii;
  1.5 cm over the pattern.
- Fields the Android side doesn't know are ignored (verified), so the new optional planner fields keep version 1
  compatible.

## Field-by-field

| Field | Planner writes | Android parser (Mission.kt) | Notes |
|---|---|---|---|
| `format`, `version` | `"dronesurvey-mission"`, `1` | Refuses another format, a non-integer version, or a version above 1 | Both refuse a newer version with a plain message. |
| `name` | Plan name | Trimmed to 120 characters; empty → "Untitled mission" | Planner reads a missing name as "Opened mission". |
| `createdBy`, `createdAt` | Planner name and version, ISO time | Shown only | Not compared by the planner's interchange check. |
| `drone` | `MAVIC_AIR_2` or `MINI_2` | Unknown name → drone unknown, warning | Planner refuses an unknown drone name; a missing one is read as Mavic Air 2 by both. Mismatch with the connected drone → warning (above). |
| `takeoff.lat/lon/groundM` | Rounded to 7 decimals; `groundM` 2 decimals or `null` | Required position; `groundM` optional | The app compares the planned takeoff with its home point (warns past 30 m). In this branch, past 30 m or a 5 m ground difference the pilot must choose: fly by hand to spot 1 (heights then offset by the ground difference) or override and keep the planned heights (TakeoffShift.kt). |
| `settings.speedMps` | Capped at the drone's own top (15 m/s on the Mavic Air 2) | Default 3; must be > 0 | Speeds over the drone's top warn and are slowed to it. |
| `settings.terrainFollow` | `true` only when every spot was set against the ground | Read and shown | The planner now refuses to save terrain follow with ground heights missing (no silent `false`). |
| `settings.elevationSource` | Text | Shown | |
| `settings.finishAction` | `hover` / `returnHome` | `returnHome` warns; the app always leaves the drone hovering | |
| `settings.maxLegM` | 20-95 | Read (null when absent) | The app refuses automated legs over 1,000 m (`LegSupervisor.MAX_LEG_M`) and warns about them when the mission opens. |
| `settings.ignoredObstacles`, `obstacleBufferM`, `obstacleClearanceM`, `obstacleOverrideNotes` | Planner only | Ignored | |
| `settings.terrainSpots`, `terrainSpotToleranceM`, `reviewBoundary` | Planner only (optional) | Ignored (verified) | The review boundary is not passed on: the app has its own flight boundary (`MissionRoute.boundary`: 10 m around the takeoff and every waypoint). |
| `estimate` | Rounded | Shown beside the app's own estimate | |
| `route[].index` | 0-based | Not read (array order is used) | |
| `route[].lat/lon` | 7 decimals | Required, range checked | |
| `route[].altM` | 2 decimals | **Required**; a waypoint without it is refused | Planner falls back to `aglM` when reading a file without `altM`. |
| `route[].aglM`, `groundM` | 2 decimals / `null` | Optional | The app uses `aglM` (else `altM`) as "above ground" in its guided spots. |
| `route[].speedMps` | ≤ 3 | Must be > 0; default = settings speed | |
| `route[].headingDeg` | 0 to < 360, or `null` | `null` = direction of travel; outside 0-360 refuses the file | The planner always normalises headings, so 359.99 and 0 both stay in range. |
| `route[].gimbalPitchDeg` | −90 to 0 | Outside −90..0 refuses the file | The planner clamps. |
| `route[].actions` | `photo`, `hover {seconds}`, `videoStart`, `videoStop`, in order | Same four; unknown types skipped with a line for the pilot; a hover over 600 s (or with no time) is skipped | The planner now warns about a hover over 600 s before saving. The app shows actions to the pilot; it never presses the shutter itself. |
| `route[].item` | Index into `plan.items` | Used to group spots into lines | |
| `plan.items` | The shapes | Kept as raw JSON, drawn for `waypoints`, `grid`, `orbit`, `patrol`, `facade`; never flown | |
| Unknown top-level / settings / plan fields | Kept as they were when an opened file is saved again | Ignored when reading; **dropped by the app's own `MissionFormat.write`** | So a file the drone app rewrites loses planner-only fields (including the review boundary and override notes). |

## Before overwriting an opened file

When a `.dsmission` file is opened, the planner keeps the file as it was. On Save it rebuilds the route from the shapes
and compares the result with the opened file before anything is written (`src/core/interchange.ts`):

- spot count; each spot's position (> 0.5 m), height above takeoff and above ground (> 0.1 m), ground known/unknown,
  heading (smallest turn, so 359° → 1° is a 2° change; `null` "direction of travel" vs a number), tilt, speed, and the
  actions in order;
- takeoff position and ground height, drone, name, every setting (planner-only defaults an older file lacked are not
  counted), and the estimate;
- what saving can't keep (`lostOnSave`): actions of a type the planner doesn't know, extra per-spot fields, and a route
  with no shapes to rebuild it from.

If anything differs, the save review lists it and what would be lost, and the main button is **Save as a new file…**
(suggesting "<name> (edited)"); saving over the original is a separate button, and Windows' own dialog still asks before
replacing a file. Fields the planner doesn't use are written back unchanged (`plan.extras`), also through undo and the
automatic draft.

Tests: `test/interchange.test.ts` (import → edit → undo → save → reopen, 359° → 1°, null heading, missing metadata,
unsupported version, unknown fields, override notes, save review), `test/altitude.test.ts` (save → reopen → regenerate
without silent route changes), `test/fixture.test.ts`.

## Still to check on real hardware

- Open the fixture (and a real planner file) in the drone app on the phone, with each drone connected; compare the
  review screen's numbers with the planner's.
- That an automated leg between two spots really blends the height in a straight line (the terrain-spots logic assumes
  it; the app may climb first).
- The takeoff-shift choice (TakeoffShift.kt) with a file planned with terrain follow, taking off away from the planned
  point (past 30 m, or on ground more than 5 m higher or lower).
