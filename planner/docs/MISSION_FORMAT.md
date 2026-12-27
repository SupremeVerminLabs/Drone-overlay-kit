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
| `settings.maxLegM` | Longest straight leg the planner allowed; longer legs were split with plain spots (no actions). Default 95, under the drone app's 100 m leg limit. |
| `settings.ignoredObstacles`, `settings.obstacleBufferM`, `settings.obstacleClearanceM` | Planner only: obstacles the pilot chose to fly near anyway (ids like `osm:way/123`, `faa:06-012345`) and the distances the obstacle check used. The drone app ignores them. |
| `settings.safeStartM` | Optional: safe start height above the takeoff, metres (5 to 120), or `null` for off. Missing means the default, 50 m. When on and the first spot isn't straight above the takeoff, the route's spot 1 is a climb spot straight above the takeoff (no actions) at this height or the next spot's height if that is higher, and plain spots on the way out stay at least that high. |
| `settings.obstacleOverrideNotes` | Optional, planner only: `{ "<obstacle id>": "Path 1, 12 m away, -4 m" }`, the conflict each override was set for, so the planner can ask for another look when it changes. The drone app ignores it. |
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
   above the app's automated-sticks cap (3 m/s) is slowed to the cap; a mission planned for one drone is opened with the other.
4. Flies nothing by itself. Each waypoint becomes one reviewed leg through the auto-sticks supervisor, with the same holds,
   5-second warning, stick-touch stop, weak-link lockout and hover fallback as any other leg. Where the app only shows a leg
   in shadow (real drone, this pre-alpha build), a mission leg is shown in shadow too.
