# Interchange with other planning software

DroneSurvey Planner reads and writes three kinds of file, and the **Export…** dialog keeps them apart:

| Format | What it is for | Who flies it |
|---|---|---|
| **DroneSurvey mission** (`.dsmission`) | Flight file. The default. Reopens here with every setting. Spec: [MISSION_FORMAT.md](MISSION_FORMAT.md). | The DroneSurvey app on a Mavic Air 2 or Mini 2. This is the only format that app executes (flight tests still pending, see the drone app's `docs/FLIGHT_TESTS.md`). |
| **KML / KMZ overlay** (`.kml`, `.kmz`) | Overlay geometry for Google Earth and GIS programs. | Nobody. Not a flight file. |
| **Litchi CSV** (`.csv`) | Third-party flight app. | Litchi, which flies waypoints on the Mavic Air 2 and Mini 2. **Not tested on the pilot's aircraft from this planner.** |
| **DJI WPML KMZ** (`.kmz` with `wpmz/`) | Interchange only, for other planning software. | **Not the Mavic Air 2 or Mini 2.** DJI Fly waypoint KMZ files are for newer DJI Fly drones (Mini 4 Pro, Air 3 and similar) and DJI Pilot 2; neither of our aircraft can fly them. |
| **DJI Fly waypoints** (`.kmz`, or a `.zip` of parts over 200 spots) | Flight file for DJI Fly, **untested**. | DJI Fly on the Mini 4 Pro, Mini 5 Pro, Air 3 / 3S, Mavic 3 / 3 Classic / 3 Pro and Mavic 4 Pro, which no third-party app can fly. The Mini 4K and Mini 2 SE are refused: DJI Fly has no waypoints on them. |

Litchi CSV and DJI WPML exports always open a **preview** first. It lists, in three groups, what the other format
can't hold ("Not in the file"), what was converted or rounded ("Converted"), and what the pilot has to set by hand in
the other program ("Set or check by hand"), plus the first rows of the file. Nothing is written until the pilot presses
Save. If the mission has red problems in the Warnings list, the preview says so too, because the other program won't
show them.

**Import…** accepts KML, KMZ (plain or DJI WPML) and Litchi CSV. Every import adds one or more plain shapes to the
current mission and shows notes about everything dropped or assumed. Imports never change a mission setting: when the
file's heights would fly differently with the current terrain follow setting, the notes say which way to switch it.

Code: `src/core/litchi.ts`, `src/core/wpml.ts`, `src/core/kml.ts` (KMZ entry point), `src/core/importCommon.ts`,
`src/ui/interop.ts`. Tests: `test/litchi.test.ts`, `test/wpml.test.ts`, `test/kml.test.ts`.

## Litchi CSV

### Export: column mapping

One row per route waypoint (`RouteWaypoint`, after heights and terrain spots are worked out). CRLF between rows, no
trailing newline, always the metre headers, always 15 action pairs (the layout Litchi Mission Hub writes).

| Column | Written from | Units / rounding |
|---|---|---|
| `latitude`, `longitude` | `lat`, `lon` | degrees, 7 decimals (about 1 cm) |
| `altitude(m)` | `altM` (height above the planned takeoff) | metres, 0.1 |
| `heading(deg)` | `headingDeg`; when null (face the way of travel) the bearing to the next spot (last spot: bearing from the previous one) | whole degrees, 0-359 |
| `curvesize(m)` | always `0` (the DroneSurvey app stops at every spot) | |
| `rotationdir` | the short way round from the previous row's heading: `0` clockwise, `1` counter-clockwise; row 1 is `0` | |
| `gimbalmode` | always `2` (interpolate) | |
| `gimbalpitchangle` | `gimbalPitchDeg`, limited to -90..0 | whole degrees |
| `actiontype1..15`, `actionparam1..15` | see below; unused pairs `-1,0` | |
| `altitudemode` | always `0` = **above takeoff** | |
| `speed(m/s)` | the **next** spot's `speedMps` (see below); the last row `0` | m/s, 0.1, at most 3 |
| `poi_latitude`, `poi_longitude`, `poi_altitude(m)`, `poi_altitudemode` | `0,0,0,0` (no point of interest) | |
| `photo_timeinterval`, `photo_distinterval` | `-1,-1` (off) | seconds / metres |

Actions, in this order:

| Planner | Litchi code, param |
|---|---|
| (spot has a set heading **and** actions) | `4` rotate aircraft, heading in whole degrees, added first so photos face the planned way in any Mission Hub heading mode |
| `photo` | `1`, `0` |
| `videoStart` | `2`, `0` |
| `videoStop` | `3`, `0` |
| `hover {seconds}` | `0` stay, milliseconds; split into several 32 000 ms stays when longer (32 767 ms is the DJI SDK's limit; assumed for Litchi) |

**Speed shift.** Litchi's speed is for the leg *leaving* a waypoint; the planner's `speedMps` is for the leg *arriving*.
So row *i* gets spot *i+1*'s speed, the last row gets `0` (Litchi's cruise speed, there is no leg after it), and the
leg from takeoff to waypoint 1 (spot 1's arriving speed) can't be written: Litchi uses its cruise speed there.

**Altitude mode.** Litchi's `0` means above takeoff and `1` above ground. (DJI-Mapper's enum calls these `agl` and
`msl`, which is wrong; its default output `0` is still right.) We always write `0` with `altM`, which is exactly what
the planner works out: with terrain follow on, `altM` already holds the ground difference, so Litchi's own "above
ground" option should stay off.

**Loss report** (from `exportLitchiCsv().report`):
- heights are above takeoff (launch from the planned spot);
- terrain follow baked in, or, if ground heights weren't loaded, *not* accounted for at all;
- plain spots added inside legs to follow the ground become ordinary waypoints;
- more than 99 waypoints: "often said to be Litchi's limit (unconfirmed)";
- waypoints with more than 15 actions (extras dropped);
- hovers split into several stays; the added rotate actions;
- area grids, orbits, patrols and facades flattened (laps, overlap and so on are lost);
- the speed shift and the first leg; rounding; heights outside Litchi's -200..500 m;
- to set in Mission Hub: Heading Mode **Custom**, Path Mode **Straight Lines**, cruise and max speed, finish action;
- obstacle overrides, airspace checks and warnings aren't in the file.

### Import

`importLitchiCsv(text, name)` reads one waypoint path. Headers are matched case-insensitively with a few aliases
(`lat`, `lon`/`lng`, `alt`/`height`, `pitch`...), `(ft)` headers are converted to metres, and a `;` separator, quotes,
CRLF and a BOM are handled. At most 5000 rows.

| Litchi | Planner |
|---|---|
| `altitude` with `altitudemode 1` (above ground) | `aglM` (keep terrain follow **on**) |
| `altitude` with `altitudemode 0` or no column (above takeoff) | `aglM`. **Assumption:** this flies exactly as in Litchi only with terrain follow **off**; with it on, the planner fits the height to the ground under each spot. The note says so; nothing is switched automatically. |
| heights below 1 m or above 1000 m | limited to 1..1000 m (the planner can't store a height at or below takeoff) |
| `heading(deg)` | `headingDeg` (all zeros with no rotate actions = never set: left as "direction of travel") |
| first `4` rotate action | `headingDeg` (wins over the column); further rotates dropped with a note |
| `gimbalmode 2` + `gimbalpitchangle`, or the first `5` tilt action | `gimbalPitchDeg`, limited to -90..0 |
| `gimbalmode 1` (focus POI) | a fixed angle toward the POI worked out per spot, when both heights use the same reference |
| `gimbalmode 0` | the path's gimbal angle |
| `0` stay (ms) / `1` / `2` / `3` | `hover` (seconds) / `photo` / `videoStart` / `videoStop` |
| other action codes | dropped, listed in a note |
| `speed(m/s)` of row *i* | arriving speed of point *i+1* (`PathPoint.speedMps`), at most 15 m/s; the last row's speed is dropped |
| `curvesize > 0`, photo intervals, POI heading | dropped with notes |

## DJI WPML KMZ

A WPML KMZ holds `wpmz/template.kml` (the plan) and `wpmz/waylines.wpml` (what the drone executes), with elements in
the namespace `http://www.dji.com/wpmz/1.0.x`. Before this change such a file was read by the plain KML importer and
came in as flat 50 m points with every height, heading, gimbal angle and action lost. `importKmz` now spots
`template.kml` / `waylines.wpml` and hands them to `importWpml`.

### Import

- Spots come from `waylines.wpml` when it has any (it's what the drone executes), else from `template.kml`, sorted by
  `wpml:index`. Each `Folder` (wayline) becomes its own waypoint path.
- Heights: `waylines.wpml` `wpml:executeHeight` with the folder's `wpml:executeHeightMode`; `template.kml`
  `wpml:height` (or `wpml:globalHeight` when `useGlobalHeight` is 1) with `waylineCoordinateSysParam/heightMode`.

  | Mode | Treated as |
  |---|---|
  | `relativeToStartPoint` | above takeoff → `aglM`, same assumption and note as Litchi mode 0 |
  | `aboveGroundLevel`, `realTimeFollowSurface` | above ground → `aglM` |
  | `EGM96` (sea level), `WGS84` (ellipsoid) | can't be converted on import: set to 50 m with a note giving the file's range. When the waylines file has ellipsoid heights but the template has above-takeoff or above-ground heights for the same spot, the template's are used. |

- Headings (`wpml:waypointHeadingParam`, or the folder's `globalWaypointHeadingParam` when `useGlobalHeadingParam` is
  1): `followWayline` → direction of travel; `manually` → direction of travel with a note; `fixed` /
  `smoothTransition` → `waypointHeadingAngle` (DJI's -180..180 turned into 0..360); `towardPOI` → the bearing from the
  spot to `waypointPoiPoint`. A `rotateYaw` action's `aircraftHeading` overrides.
- Gimbal: `wpml:gimbalPitchAngle` (template, unless `gimbalPitchMode` is `manual`), `gimbalRotate`, or
  `gimbalEvenlyRotate` (its angle applies at the group's last spot). Limited to -90..0.
- Actions in `wpml:actionGroup` with trigger `reachPoint`: `takePhoto`, `startRecord`, `stopRecord`, `hover`
  (`hoverTime` s), `orientedShoot` (a photo plus its heading and gimbal angle). Interval groups
  (`multipleTiming`, `multipleDistance`) and other actions (zoom, focus, panoShot...) are dropped and counted.
- Speed: the most common `waypointSpeed` (or `autoFlightSpeed`), at most 15 m/s, for the whole path. Per-leg speeds
  aren't kept, because it isn't certain whether DJI's `waypointSpeed` belongs to the leg arriving or leaving.
- `missionConfig/takeOffRefPoint` becomes the takeoff point when the plan has none. Finish action, drone model code and
  smooth (pass-through) turns are reported in notes.
- An area template (`mapping2d` and so on) without generated waypoints becomes an area grid with this planner's own
  photo settings.
- Same safety limits as KMZ: no DOCTYPE, at most 500 files and 50 MB unpacked.

### Export (interchange only)

`exportWpmlKmz` writes `wpmz/template.kml` and `wpmz/waylines.wpml`:
`relativeToStartPoint` heights with `executeHeight` = `height` = `altM`; per-spot `smoothTransition` heading (or
`followWayline` when null); gimbal as `gimbalPitchAngle` (template, `usePointSetting`) and a `gimbalRotate` action
(waylines); `takePhoto` / `startRecord` / `stopRecord` / `hover`; stop-at-each-spot turns; one speed; finish action
`goHome` or `noAction`. A comment at the top of both files and the first line of the preview say it is an
interchange file that a Mavic Air 2 or Mini 2 can't fly.

It deliberately writes **no `droneInfo`** (drone model), so DJI apps may refuse to open it: it is meant for other
planning software, and naming a DJI Fly drone would invite flying it. `wpml:ellipsoidHeight` is written equal to the
height above takeoff, as other tools do; with `relativeToStartPoint` DJI doesn't use it, and the file says nothing
about sea level. The takeoff point isn't written.

## DJI Fly waypoints (untested)

For the DJI drones no third-party app can fly. **Export › DJI Fly waypoints (KMZ)…** (or Export… › DJI Fly waypoints)
asks which drone, then shows the usual preview. `exportDjiFly` (src/core/djiFly.ts) uses the same writer as the
interchange export with these changes, all taken from files other people have read out of DJI Fly (DJI publishes no
format for it, so none of this is confirmed by DJI):

- namespace `http://www.uav.com/wpmz/1.0.2` (not `www.dji.com`) and `<wpml:author>fly</wpml:author>`;
- `droneInfo` with `droneEnumValue` 68 and `droneSubEnumValue` 0: reported in DJI Fly's own files for the Mini 4 Pro,
  Mini 5 Pro, Air 3S and Mavic 4 Pro. For the Air 3 and Mavic 3 nobody has reported it, and the preview says so;
- no `takeOffSecurityHeight`, action ids from 1, `template.kml` still included (DJI Fly ignores it but refuses a file
  without it);
- one speed for the whole route, not held to the phone app's 3 m/s but capped at 15 m/s; DJI Fly's own top waypoint
  speed per drone isn't published;
- over 200 spots, numbered parts in one `.zip`, each starting on the spot the last one ended on (without its photo).

What it can't carry, as the preview lists: DJI Fly doesn't follow the ground (heights are fixed above takeoff, so take
off from the planned spot); no power line bypass, keep-out zones or obstacle warnings; shapes become plain waypoints
with a photo at each planned photo spot; the drone stops at every spot. Spots over 120 m above takeoff and photos closer
than the drone's shortest photo gap (Mavic 3 / 4: 0.7 s; Mini 4 / 5 Pro, Air 3 / 3S: 1 s, from one planner's table)
are flagged.

### Loading it into DJI Fly

DJI Fly has no import, so the file replaces a mission DJI Fly made itself:

1. With the drone on and linked, make a waypoint mission in DJI Fly with two spots anywhere and save it. Close DJI Fly.
2. On an Android phone: `Android/data/dji.go.v5/files/waypoint/` holds one folder per mission, named by an id, with
   `<id>.kmz` inside. Open the newest folder. On a DJI RC 2, connect it to a PC by USB (file transfer); adb doesn't work
   there. On an iPhone, the folder is `DJI Fly/wayline_mission/`.
3. Keep a copy of `<id>.kmz`, then put this planner's file in its place with exactly the same name.
4. Reopen DJI Fly and open that mission. Check every spot and height on DJI Fly's map before flying. If the mission
   doesn't show, DJI Fly refused the file: put the copy back.

For a `.zip` of parts, unzip it and load each part into its own placeholder mission, in order.

## Not yet done / needs testing

- **DJI Fly waypoints have never been loaded into DJI Fly from this planner.** Try a short 3-spot export on each drone
  first (FLIGHT_TESTS DF1-DF5 in the drone app's docs).

- **Import one exported Litchi CSV into Litchi Mission Hub** and compare it with the plan (heights, headings, actions,
  speeds), then fly it once in Litchi with a Mini 2 or Mavic Air 2 in a safe place. Nothing here has been checked in
  Litchi itself.
- Litchi's waypoint limit (99 is often quoted) and its stay-action limit (32 767 ms, from the DJI SDK) are unconfirmed.
- WPML files from real DJI Fly / Pilot 2 missions haven't been tried; the tests use small synthetic files built from
  the public format.
- Sea-level (EGM96) and ellipsoid (WGS84) WPML heights could be converted with the planner's ground data once it is
  loaded for the imported area (and a geoid model for WGS84).
- Litchi panoramas (several rotate + photo pairs at one waypoint) keep only the first heading; they could become one
  spot per direction.
- A plan-level point of interest (if the planner gets one) could be written to Litchi's POI columns and WPML's
  `towardPOI`.

## Sources and licensing

Our code is written from scratch. We read these projects to learn the file layouts; no code was copied.

- **DJI-Mapper** (MIT, (c) 2025 Yaros), revision `df62e80eb0a8ad27e188e59fc60870b983bb0df3`:
  - [litchi_csv.dart L7-L83](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/packages/litchi_waypoint_engine/lib/src/litchi_csv.dart#L7-L83) (column order),
  - [enums.dart L1-L14](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/packages/litchi_waypoint_engine/lib/src/enums.dart#L1-L14), [action.dart L3-L10](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/packages/litchi_waypoint_engine/lib/src/action.dart#L3-L10) (codes),
  - [waypoint.dart L26-L75](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/packages/litchi_waypoint_engine/lib/src/waypoint.dart#L26-L75) (limits),
  - [test/litchi_csv_test.dart](https://github.com/prinako/DJI-Mapper/blob/df62e80eb0a8ad27e188e59fc60870b983bb0df3/packages/litchi_waypoint_engine/test/litchi_csv_test.dart) (CRLF, padding).
- **droneroute** (MIT, (c) 2025 Ferran Basora), revision `2b27ac2d9ff9647bdae3fad9da807bd59d3ef646`:
  - [backend/src/lib/wpml.ts L140-L317](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/backend/src/lib/wpml.ts#L140-L317) (WPML writer),
  - [backend/src/services/kmzParser.ts](https://github.com/fcsonline/droneroute/blob/2b27ac2d9ff9647bdae3fad9da807bd59d3ef646/packages/backend/src/services/kmzParser.ts) (WPML reader). Lesson taken: it writes `ellipsoidHeight` equal to the relative height and reads `heightMode` only as a label; we label references explicitly and refuse to guess sea-level conversions.
- **Litchi Mission Utilities CSV reference** (third party, not Litchi's own documentation), https://www.litchiutilities.com.wesbarris.com/docs/litchiCsv.php, for the meaning of `altitudemode`, `poi_altitudemode` and the interval units.
- **FlyPath** (GPL v3) was not used for any of this.
