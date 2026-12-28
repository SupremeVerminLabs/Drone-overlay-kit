# Power line crossings (planner and drone app)

Status: being built on `experimental/powerlines`. Nothing here has flown.

The planner (Windows) finds every place a mission's path crosses a power line or an aerial cable, works out the
**top** (highest wire, or the towers) and the **bottom** (lowest wire) of the line at that crossing, and lets the pilot
choose, line by line, to **fly over** or **fly under** it instead of only getting a warning. The choice adds plain spots
before and after the line so the drone crosses at a safe height, and every check runs again on the final heights.

## Rules that never change

- A line's top or bottom that no data gives is **unknown**, never clear. An unknown top uses the planner's high default
  for that kind of line (25 to 50 m by voltage). An unknown bottom can't be planned under at all: going under always
  needs the pilot's own measured height of the lowest wire at the crossing.
- Going under is a separate, explicit choice for each line, made in the planner, with the clearance shown.
- Missing ground height at a crossing blocks that crossing's plan (the crossing stays a warning).
- The drone app's locks, holds, speed and height limits are unchanged. Nothing in a file can lift them.

## Where the heights come from (planner)

| Height | Sources, in the order they're used |
|---|---|
| Top | Pilot's measurement, if entered (replaces the data; a caution shows when it's lower than the data). Otherwise the highest of: the line's OpenStreetMap `height` tag (or its voltage default when untagged), heights of OpenStreetMap power towers within 10 m of the line's corner points next to the crossing, FAA obstacle tops there, and (above-obstacles mode only) the highest lidar return within 4 m of the line near the crossing. |
| Bottom | Pilot's measurement only (height of the lowest wire above the ground at the crossing). The planner shows the US electrical code's lowest legal height as a reference (about 15.5 ft / 4.7 m for communication wires, 18.5 ft / 5.6 m for most distribution lines) but never plans with it. |

The wire can't be higher than where it hangs, so the top used at a crossing, above sea level, is the line's top height
over the **highest** of: the ground at the crossing and the ground at the two line corners either side of it.

## What a plan does

- **Fly over**: two plain spots (no photos), one each side of the line at the obstacle buffer + 2 m from it, at the
  line's top + the obstacle clearance (default 15 m / 49 ft) above sea level, never lower than the route already was.
- **Fly under**: two plain spots each side, at the lowest wire − the under margin (default 5 m / 16 ft), and at least
  the under floor (default 5 m / 16 ft) above the highest ground along the stretch, and at least 16 ft above the takeoff
  (the drone app's minimum). If the floor is above the ceiling, or the path crosses the line at less than 25°, the plan
  can't be made and the crossing stays a warning with the reason.
- The drone app flies each leg by climbing first and coming down last, so it reaches the under height only once it is
  over the spot before the line, and climbs again only once over the spot after it.

## Mission file: top-level `powerLines` (optional)

Written by the planner when the route crosses a line. Readers must ignore it when it's missing or damaged.

```json
"powerLines": [
  {
    "id": "osm:way/123456",
    "name": "Power line (115 kV)",
    "pts": [{ "lat": 38.9, "lon": -120.8 }, { "lat": 38.91, "lon": -120.81 }],
    "topAglM": 25.0,
    "topSource": "osm-default",
    "bottomAglM": 9.1,
    "bottomSource": "manual",
    "crossings": [
      {
        "lat": 38.905, "lon": -120.805,
        "fromIndex": 3, "toIndex": 4,
        "groundM": 812.4,
        "topMslM": 840.1,
        "bottomMslM": 821.5,
        "plan": "under",
        "droneMslM": 816.5,
        "clearanceM": 5.0,
        "ok": true
      }
    ]
  }
]
```

| Field | Meaning |
|---|---|
| `id`, `name` | The obstacle's id (`osm:way/…`) and plain name. |
| `pts` | The line's shape near the route (at most 200 points), for drawing it. |
| `topAglM`, `topSource` | Top above the ground in metres, and where it came from: `manual`, `osm-height`, `osm-default`, `tower`, `faa`, `lidar`. |
| `bottomAglM`, `bottomSource` | Lowest wire above the ground at the crossing, or `null` (unknown). `bottomSource` is `manual` or `null`. |
| `crossings[]` | One per leg that crosses the line. `fromIndex`/`toIndex` are route indexes (−1 = takeoff); `groundM`, `topMslM`, `bottomMslM` (or `null`) and `droneMslM` are metres above sea level; `plan` is `over`, `under` or `warn`; `clearanceM` is how far the drone is above the top (over, warn) or below the bottom (under) as planned; `ok` is true when that clearance meets the pilot's margin. |

Settings (planner only; the drone app reads them only to show them): `settings.powerLinePlans` =
`{ "<obstacle id>": { "mode": "over" | "under" | "warn", "topAglM"?: number, "bottomAglM"?: number } }` (`warn` keeps
measurements without a plan),
`settings.powerLineUnderMarginM` (default 5), `settings.powerLineUnderFloorM` (default 5).

## AI check pack

Planner: Export > AI check pack. A zip with the mission file, the route and lines as GeoJSON and KML, a CSV of
every crossing, and `PROMPT.md`: a ready-made prompt to give an AI assistant (with web access) along with the files, so
it checks the plan against the local terrain, satellite imagery and real obstacles and reports what doesn't match. Its
answer is advice: the pilot still checks the site. The prompt's fixed part is in `planner/docs/AI_CHECK_PROMPT.md`.

## The Power lines card (planner, Checks tab)

Each crossed line with its top and lowest wire (and where each came from), one clearance line per crossing (click it
to see the crossing on the map), the choice Warn only / Fly over / Fly under, and boxes for your measured top and
lowest wire. Fly under stays off until a lowest wire is entered. With any line planned under, two more boxes set how far
below the lowest wire and how high above the ground the drone flies. Every change can be undone like any other.

In above-obstacles mode the lidar sees the wires themselves, so under a line the stretch is held only to the ground
floor and a caution asks you to look at trees and brush under the line yourself.
