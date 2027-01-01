# DroneSurvey mission file, version 1

The Windows planner (`planner/`) saves missions as `.dsmission` files. The Android drone app (DroneSurvey, feature fork)
opens them. A `.dsmission` file is UTF-8 JSON. This page is the contract between the two; change both sides together.

The planner only plans. It never connects to a drone. The drone app decides whether and how a mission is flown, and it
flies one leg at a time through its own automated-sticks safety locks (`docs/AUTO_STICKS.md`): preview, warnings, holds,
hover fallback. Nothing in a mission file can switch a lock off, raise a limit or skip a review.

## Units and conventions

- Distances and heights: metres. Speeds: metres per second. Angles: degrees. Times: seconds.
- `lat`, `lon`: WGS84 decimal degrees.
- Headings: true north, clockwise, 0 to 360. `null` means "face the direction of travel".
- Gimbal pitch: 0 is level, -90 is straight down. Range -90 to 0.
- Heights:
  - `groundM`: ground height above mean sea level at that spot, from the planner's elevation data. `null` when unknown.
  - `aglM`: planned height above the ground under that spot.
  - `altM`: planned height above the **planned takeoff point**. This is what the drone measures, so it is what the drone
    app flies. `altM = groundM(spot) - takeoff.groundM + aglM` when both ground heights are known, otherwise `altM = aglM`.

## Top level

```json
{
  "format": "dronesurvey-mission",
  "version": 1,
  "name": "Bottle Hill north slope",
  "createdBy": "DroneSurvey Planner 0.1.0",
  "createdAt": "2026-12-25T01:00:00Z",
  "drone": "MAVIC_AIR_2",
  "takeoff": { "lat": 38.9, "lon": -120.84, "groundM": 812.4 },
  "settings": {
    "speedMps": 3.0,
    "terrainFollow": true,
    "elevationSource": "AWS Terrain Tiles (USGS 3DEP in the US)",
    "finishAction": "hover",
    "maxLegM": 95
  },
  "estimate": { "distanceM": 1840, "flightTimeS": 1250, "photos": 96, "batteries": 2 },
  "route": [ /* waypoints, below */ ],
  "plan": { "items": [ /* the shapes the route was built from, below */ ] }
}
```

| Field | Meaning |
|---|---|
| `format` | Always `"dronesurvey-mission"`. A reader refuses anything else. |
| `version` | `1`. A reader refuses a higher major version it doesn't know. |
| `drone` | `"MAVIC_AIR_2"` or `"MINI_2"`: the camera the overlap and photo spacing were worked out for. |
| `takeoff` | Where the planner assumed the drone takes off. Every `altM` is relative to it. |
| `settings.speedMps` | The default speed between spots. |
| `settings.terrainFollow` | True only when every spot's height was set against the ground using elevation data (the takeoff and every spot have a `groundM`). The planner never writes a file with terrain follow asked for but ground heights missing: it refuses to save until the heights load or the pilot chooses "Plan heights relative to launch instead" (then `false`, every `altM = aglM`). A route never mixes the two. See `docs/ALTITUDE.md`. |
| `settings.finishAction` | What the plan asks for at the end: `"hover"` (default) or `"returnHome"`. The drone app may always choose to hover. |
| `estimate` | The planner's estimate, for display only. The drone app works out its own. |
| `route` | The spots to fly to, in order. This is what the drone app uses. At most 2000 spots: the drone app refuses a longer route. |
| `settings.maxLegM` | Longest straight leg the planner allowed; longer legs were split with plain spots (no actions). Default 95, well under the drone app's automated leg limit of 1,000 m (`LegSupervisor.MAX_LEG_M`; a field mission's own legs stay under 95 m). |
| `settings.ignoredObstacles`, `settings.obstacleBufferM`, `settings.obstacleClearanceM` | Planner only: obstacles the pilot chose to fly near anyway (ids like `osm:way/123`, `faa:06-012345`) and the distances the obstacle check used. The drone app ignores them. |
| `settings.safeStartM` | Optional: safe start height above the takeoff, metres (5 to 120), or `null` for off. Missing means the default, 50 m. When on and the first spot isn't straight above the takeoff, the route's spot 1 is a climb spot straight above the takeoff (no actions) at this height or the next spot's height if that is higher, and plain spots on the way out stay at least that high. |
| `settings.obstacleOverrideNotes` | Optional: `{ "<obstacle id>": "Path 1, 12 m away, -4 m" }`, the conflict each override was set for, so the planner can ask for another look when it changes. A zone override (`"zone:<id>"`) gets a note naming the zone and what the route did there, e.g. `No-fly zone "Yard": the leg from spot 3 to spot 4 goes inside it`. The drone app shows the note with the override as a planning exception in its review. |
| `settings.overrideReasons` | Optional: `{ "<override id>": "Owner said yes" }`, the pilot's own words for why an override is fine (up to 200 characters each), typed under the override in the planner. The drone app shows it as "Your reason: …" with the planning exception. Grants nothing. |
| `settings.terrainSpots`, `settings.terrainSpotToleranceM` | Optional, planner only: whether plain spots were added inside legs where the ground bends more than the tolerance (metres, default 5) from a straight line. Missing = on, 5 m. The added spots are ordinary route spots with no actions. The drone app ignores both fields. |
| `settings.reviewBoundary` | Optional, planner only: `{ "center": {lat, lon}, "radiusM": 30.48 }`, a circle the pilot reviewed the route against. A planning check: nothing in the file keeps the drone inside it. The drone app ignores it. |
| Other fields | A reader ignores top-level, settings and plan fields it doesn't know. The planner keeps them as they were when it saves an opened file again (the drone app's own rewrite does not; see `docs/INTERCHANGE.md`). |
| `plan.items` | The shapes (path, area grid, orbit, facade) the route came from, so the planner can open the file for editing. The drone app may draw them, but never flies from them. |

## Route waypoints

Each leg is flown by the drone app as: climb straight up first when the next spot is higher, then across, then straight
down when the next spot is lower (height changes of 1.5 m or less are flown together with the move across). With the safe
start on, spot 1 is straight above the takeoff, so the mission begins with a vertical climb.

```json
{
  "index": 0,
  "lat": 38.9012, "lon": -120.8401,
  "altM": 61.2, "aglM": 60.0, "groundM": 813.6,
  "speedMps": 3.0,
  "headingDeg": 90.0,
  "gimbalPitchDeg": -90.0,
  "actions": [ { "type": "photo" } ],
  "item": 0
}
```

| Field | Meaning |
|---|---|
| `index` | 0-based position in the route. |
| `altM`, `aglM`, `groundM` | See Heights above. |
| `speedMps` | Speed for the leg that **arrives** at this waypoint. |
| `headingDeg` | Which way the drone faces at this waypoint, or `null`. |
| `gimbalPitchDeg` | Gimbal tilt at this waypoint. |
| `actions` | Done in order on arrival. |
| `item` | Index into `plan.items` of the shape this waypoint belongs to. |

### Actions

| `type` | Extra fields | Meaning |
|---|---|---|
| `photo` | none | Take one photo. |
| `hover` | `seconds` | Hold position for that long. |
| `videoStart` | none | Start recording. |
| `videoStop` | none | Stop recording. |

A reader ignores an action type it doesn't know and tells the pilot it skipped it.

## Plan items

Each item has `id`, `type`, `name` and its own fields. All share `aglM`, `speedMps` and `gimbalPitchDeg` defaults.

- `waypoints`: `points` (array of `{lat, lon, aglM?, headingDeg?, gimbalPitchDeg?, actions?}`).
- `grid` (area mapping): `polygon` (array of `{lat, lon}`), `frontOverlapPct`, `sideOverlapPct`, `angleDeg` (line
  direction), `marginM`, `crosshatch` (true adds a second pass at 90°), `photoWidthPx`, `treeDensityPct` (0 open ground to 100
  very dense trees: raises the overlap actually used, so photos and lines sit closer for a better 3D model and more ground
  seen through gaps).
- `orbit`: `center {lat, lon}`, `radiusM`, `points`, `clockwise`, `targetHeightM` (height of the thing being circled,
  for the gimbal angle), `startAngleDeg`, `autoGimbal` (true aims the gimbal at the centre).
- `patrol`: `path` (array of `{lat, lon}`, at least 2), `closed` (true flies around the outline and back to its first
  corner; false flies the path to its end and back), `laps` (1 to 20), `photoEveryM` (0 = no photos, else a photo spot
  about every that many metres along the path), `video` (true starts recording at the first spot and stops at the last).
  Heading follows the path.
- `facade`: `start {lat, lon}`, `end {lat, lon}` (along the wall, wall on the right when walking from start to end),
  `distanceM` from the wall, `minAglM`, `maxAglM`, `frontOverlapPct`, `sideOverlapPct`.

Missions made in the drone app use the same format, with `createdBy` naming the app. A reader that meets a plan item
type it doesn't know draws nothing for it but still uses the route.

## What the drone app does with it (feature fork)

1. Refuses files that aren't valid, have no route, or have a waypoint with no position.
2. Shows the route and the plan shapes on its map, with the planner's estimate beside its own.
3. Warns, before anything can fly: the takeoff point is more than 30 m from the drone's home point (heights would be off);
   a waypoint is below 5 m (16 ft) or above 120 m (400 ft) above takeoff (the app's own limits clamp or refuse it); a speed
   above the drone's own top (its Sport mode or DJI's 15 m/s stick limit) is slowed to it; a mission planned for one drone is
   opened with the other. Each leg flies at its waypoint's `speedMps` or the pilot's Top speed, whichever is lower.
4. Flies nothing by itself. Each reviewed run goes through the auto-sticks supervisor to the next waypoint, or on through
   waypoints that ask for nothing to the next one that asks for a stop, a photo or another action (core/RouteRun.kt), with the
   same holds, 5-second warning, stick-touch stop, weak-link lockout and hover fallback as any other leg. Since Dec 31 this
   flies the demo drone, DJI's simulator or a real drone in the air (no shadow-only mode any more); untested in real flight.

## Additions for the Dronelink-style features (still version 1)

All additive and optional: a reader that doesn't know a field ignores it, and every spot still carries a plain position,
height, heading, gimbal and actions, so an older drone app flies the same route. Owners: the planner shape worker owns plan
item fields, the planner checks worker owns `pois`, `zones` and `parts`, the app worker owns how the app shows them.

### Top level

| Field | Meaning |
|---|---|
| `pois` | Points of interest: `[{ "id": "poi-1", "name": "Adit", "lat", "lon", "groundM": 812.4 \| null, "heightM": 2.0 }]`. `heightM` is the height of the aim point above the ground under it. Spots and shapes may face one. |
| `zones` | The pilot's own planning zones: `[{ "id": "zone-1", "name", "kind": "noFly" \| "keepIn", "shape": "circle" \| "polygon", "center": {lat, lon}, "radiusM", "polygon": [{lat, lon}], "floorM": null, "ceilingM": null }]`. Circle uses `center` + `radiusM`, polygon uses `polygon` (3+ corners). `floorM`/`ceilingM` are above the ground; `null` = from the ground / no ceiling (a no-fly zone with both null is a full column). These are planning checks only: nothing in the file makes the drone obey them, and the drone app never writes them to the drone. Overrides use `settings.ignoredObstacles` with ids `zone:<id>`. |
| `trees` | Trees the pilot measured or set by hand in the planner's 3D view: `[{ "id": "tree-1-ab12c", "lat", "lon", "heightM": 18.5, "crownM": 3.1 }]`. `heightM` is above the ground under the tree (1 to 130), `crownM` the crown radius (0.5 to 20). The planner checks the route against each like a known obstacle (overrides use `settings.ignoredObstacles` with ids `you:<id>`); they never change heights by themselves. Missing = none. The drone app ignores them. |
| `measured` | Buildings, power lines, towers and other obstacles whose height the pilot set by hand in the 3D view: `[{ "id": "osm:way/123", "kind": "building" \| "powerline" \| "tower" \| "wind" \| "aerialway" \| "other", "name", "heightM": 9.5, "geometry": { "type": "point", "p": {lat, lon} } \| { "type": "line", "pts": [...] } \| { "type": "polygon", "ring": [...] } }]`. `id` is the obstacle or OpenStreetMap building it was set on; `heightM` is above its own ground (1 to 600; for a power line, the top wire). The planner checks the route against each like a known obstacle, in place of the loaded one with the same id; they never change heights by themselves. Missing = none. The drone app ignores them. |
| `parts` | Split by battery: `[{ "index": 0, "name": "Part 1", "from": 0, "to": 41, "estimate": { "distanceM", "flightTimeS", "photos" } }]`, `from`/`to` route indexes, inclusive, in order, covering the whole route without gaps. `estimate` is the drone app's pace from the takeoff out to the part's first spot, through its spots and back to the takeoff (time and distance; planners before this change left the way back out). Missing = one part. The drone app shows "Part n of N" and can start from a part's first spot; it never flies parts by itself. |
| `pathChecks` | Written only by the drone app, in a mission made from a path a second phone suggested: what its path checks found wrong or didn't know, `["Problem · Ground clearance: Goes about 66 ft below the ground, checked every 66 ft (estimate)."]`. At most 12 lines of 300 characters, each starting `Problem · `, `Caution · ` or `Unknown · `; never an "OK". The app shows them as review warnings worded "checked when it was suggested", and adds a line saying so when the field can't be read in full. Display only: nothing is allowed or refused because of it. The planner doesn't use it, keeps it when it saves the file again, and doesn't redo the checks after an edit. |

### Settings

| Field | Meaning |
|---|---|
| `batterySplit` | Planner only: `{ "flightTimeS": 1428 \| null, "climbEachPart": true }`, how the planner made `parts` (null time = the drone's planning time, 70 % of its rated flight time). Missing or null = no split. The drone app ignores it and reads `parts`. |
| `elevationSource` | Unchanged meaning. When the pilot loaded a lidar ground model it reads `Ground model: <file name> (AWS Terrain Tiles outside it)`. |

When `parts` are written, each part after the first may start with a climb spot straight above the takeoff (like the
safe start) followed by plain spots on the way out at that height; the leg from the end of one part back to the next
part's climb is not meant to be flown (the pilot lands and swaps the battery there).

### Route spots

| Field | Meaning |
|---|---|
| `poiId` | The spot's `headingDeg` and `gimbalPitchDeg` were worked out to face this POI (they are still filled in). |
| `part` | Index into `parts`. |
| `stop` | `true`: "Stop here". The drone app stops at this waypoint even with nothing to do. A waypoint with no actions, no `pano` and no `stop` is flown through without stopping (a fluid run), unless it is the last one, the last of its part, or the next waypoint is on the same spot (under 2 m away). Missing = `false`. |
| `pano` | `{ "group": "pano-1", "shot": 3, "of": 27 }` when the spot is one photo of a panorama (see below). |

A **turn-and-shoot spot** is a spot within 0.5 m across and 0.5 m up or down of the previous spot. The drone app flies it
as a turn in place to `headingDeg` (and a gimbal move to `gimbalPitchDeg`), with no move across, then its actions. Panoramas
and inspection points are made of these. The planner never splits them as long legs and never adds terrain spots between them.

### Actions

| `type` | Extra fields | Meaning |
|---|---|---|
| `gimbal` | `pitchDeg` | Tilt the gimbal (-90 to 0) before the next action. |

### Plan items (new fields and types)

- `orbit` gains `laps` (default 1, up to 10), `arcDeg` (default 360; 30 to 360, a partial arc), `endRadiusM` and `endAglM`
  (default = start values; different values make a spiral, changing evenly with angle), `poiId` (aim at a POI instead of
  `targetHeightM`).
- `grid` gains `obliqueDeg` (0 = straight down, default; 10 to 45 tilts the camera that many degrees off straight down) and
  `obliquePasses` (`"none"` default, or `"four"`: four extra passes facing north, east, south and west at that tilt, the
  usual oblique set for 3D models).
- `corridor`: `path` (array of `{lat, lon}`, 2+), `widthM` (strip width across the line) or `passes` (1 to 9, overrides
  width), `aglM`, `frontOverlapPct`, `sideOverlapPct`, `gimbalPitchDeg`. Flown as parallel passes along the line, alternating
  direction.
- `panorama`: `center {lat, lon}`, `aglM`, `kind` (`"360"`: rows at 0, -30, -60 with 8 headings each plus one straight
  down = 25 photos; `"180"`: one row at 0 with 5 headings 45° apart facing `headingDeg`; `"custom"`: `rows` pitches and
  `perRow` headings), `headingDeg` (the middle of a 180), `hoverS` per photo (default 1). Expanded into turn-and-shoot spots.
- `inspection`: `points` (array of `{lat, lon, aglM, shots: [{headingDeg, gimbalPitchDeg}]}`), each point becomes one spot
  plus turn-and-shoot spots for its extra shots.
- `facade` gains `shape` (`"line"` default, `"circle"` with `center`, `radiusM`, `distanceM` from the surface, for towers,
  tanks and headframes).

## Above-obstacles heights (optional)

With `settings.heightMode` `"obstacles"`, each spot's height is set a clearance **above the highest known surface**
(treetops, roofs, towers in the lidar) within a buffer of the flight line, instead of above bare ground. The drone app
still flies `altM` (height above the takeoff point) exactly as for any other mission. Full method: `docs/OBSTACLE_HEIGHTS.md`.

| Field | Meaning |
|---|---|
| `settings.heightMode` | `"ground"` (missing) or `"obstacles"`. |
| `settings.surfaceClearanceM` | Clearance above the highest surface, metres. Missing = 10. |
| `settings.surfaceBufferM` | Surfaces within this distance of the flight line and of each spot count, metres. Missing = 10. |
| `settings.surfaceGrowthMPerYear` | Tree growth added per year of lidar age, metres. Missing = 0.5. |
| `settings.surfaceAssumeUnknownM` | Where no surface data exists, the planner assumed obstacles this tall above the ground (metres). `null`/missing = off: the planner refuses to save while any part of the route has unknown surface heights. |
| `settings.surfaceSources` | Array of `{ "id", "kind": "lidar" \| "camera" \| "assumed", "label", "year", "capturedAt"?, "share"? }`: every source the heights came from, with the year it was collected. `share` is the part of the looked-up points whose highest surface came from that source. |
| route `surfaceM` | Highest surface within the buffer around that spot, metres above sea level, or `null` when unknown (only possible with an assumed height). |
| route `surfaceSource` | The `id` of the source that gave `surfaceM`. |

In this mode `aglM` is the spot's height above the bare ground under it (`altM + takeoff.groundM - groundM`), and
`settings.terrainFollow` is `true`. Extra plain spots (no actions) are added inside legs where the surface rises above the
straight line between two spots, so every looked-up point along the line keeps at least the clearance.

A camera check can only **raise** heights: wherever its photos show something taller than the lidar, that taller value is
used; it never lowers a height below the lidar's answer. Thin wires, bare dead snags and anything newer than the data
can be missed. Lidar and camera heights are a planning aid, not a guarantee of clearance.

## Power line crossings (optional)

Where the route crosses a power line or an aerial cable, the planner writes what it knows about each crossing, and the
pilot's choice to fly over or under it. Full method and every rule: `docs/POWER_LINES.md`. The drone app still flies
`altM` exactly as for any other mission; a plan only adds plain spots (no actions) either side of the line.

| Field | Meaning |
|---|---|
| `settings.powerLinePlans` | `{ "<obstacle id>": { "mode": "over" \| "under" \| "warn", "topAglM"?: number, "bottomAglM"?: number } }`: the pilot's choice for each line (`warn` = only the warning) and their own measurements above the ground at the crossing, metres. Flying under needs `bottomAglM`. |
| `settings.powerLineUnderMarginM` | Flying under: how far below the lowest wire, metres. Missing = 5. |
| `settings.powerLineUnderFloorM` | Flying under: the least height above the highest ground along the stretch, metres. Missing = 5. |
| top-level `powerLines` | One entry per crossed line: `id`, `name`, `pts` (its shape near the route, at most 200 points), `topAglM` and `topSource` (`manual`, `osm-height`, `osm-default`, `tower`, `faa`, `lidar`), `bottomAglM` and `bottomSource` (`manual` or `null`), and `crossings[]` with `lat`, `lon`, `fromIndex`, `toIndex` (−1 = takeoff), `groundM`, `topMslM`, `bottomMslM`, `plan`, `droneMslM`, `clearanceM` and `ok`. Since planner 0.11: each line's keep-out bubble `bubbleHalfWidthM` and `voltageKv` (or `null`), each crossing's `bubbleTopMslM` and `bubbleBottomMslM`, and, when the pilot looked for them, `lidarWire` (`lowestAglM`, `highestAglM`, `points`, `source`, `year`; display only). Added Dec 30: each line's `bottomTrust` (`measured`, `lidar-measured` or `estimate`; anything else, or missing with a `bottomAglM`, is an estimate) and `lidarPoints`, and a crossing's `lidarMeasured: true` when flown under on lidar wire points treated as measured. See docs/POWER_LINES.md. Written again on every save; missing when the route crosses nothing. |
| route `added` | Planner only, not saved: `"powerline"` on a plain spot either side of a planned crossing. |

An unknown top uses the line's high default; an unknown lowest wire can't be planned under. Readers must ignore
`powerLines` when it's missing or damaged.
