# Power line crossings (planner and drone app)

Status: being built on `experimental/powerlines`. Nothing here has flown.

The planner (Windows) finds every place a mission's path crosses a power line or an aerial cable, works out the
**top** (highest wire, or the towers) and the **bottom** (lowest wire) of the line at that crossing, and lets the pilot
choose, line by line, to **fly over** or **fly under** it instead of only getting a warning. The choice adds plain spots
before and after the line so the drone crosses at a safe height, and every check runs again on the final heights.

## Rules that never change

- A line's top or bottom that no data gives is **unknown**, never clear. An unknown top uses the planner's high default
  for that kind of line (25 to 50 m by voltage). An unknown bottom can't be planned under at all. Going under plans
  normally only on the pilot's own measured height of the lowest wire at the crossing; an estimate (typed, or from lidar
  wire points) needs a deliberate bypass (below), unless the pilot chose to treat lidar wire points as measured.
- Going under is a separate, explicit choice for each line, made in the planner, with the clearance shown.
- Missing ground height at a crossing blocks that crossing's plan (the crossing stays a warning).
- The drone app's locks, holds, speed and height limits are unchanged. Nothing in a file can lift them.

## Where the heights come from (planner)

| Height | Sources, in the order they're used |
|---|---|
| Top | Pilot's measurement, if entered (replaces the data; a caution shows when it's lower than the data). Otherwise the highest of: the line's OpenStreetMap `height` tag (or its voltage default when untagged), heights of OpenStreetMap power towers within 10 m of the line's corner points next to the crossing, FAA obstacle tops there, and (above-obstacles mode only) the highest lidar return within 4 m of the line near the crossing. |
| Bottom | Pilot's measurement (height of the lowest wire above the ground at the crossing), or an estimate: typed as one, or the lowest lidar wire point (see "Flying under" below). An estimate plans under only with a bypass. The planner shows the US electrical code's lowest legal height as a reference (about 15.5 ft / 4.7 m for communication wires, 18.5 ft / 5.6 m for most distribution lines) but never plans with it. |

The wire can't be higher than where it hangs, so the top used at a crossing, above sea level, is the line's top height
over the **highest** of: the ground at the crossing and the ground at the two line corners either side of it.

## What a plan does

- **Fly over**: two plain spots (no photos), one each side of the line at the obstacle buffer + 2 m from it, at the
  line's top + the obstacle clearance (default 15 m / 49 ft) above sea level, never lower than the route already was.
- **Fly under**: two plain spots each side, at the lowest wire − the under margin (default 5 m / 16 ft), and at least
  the under floor (default 5 m / 16 ft) above the highest ground along the stretch, and at least 16 ft above the takeoff
  (the drone app's minimum). If the floor is above the ceiling, or the path crosses the line at less than 25°, the plan
  can't be made and the crossing stays a warning with the reason.
- Both spots are saved with `"stop": true`, so the drone app stops at each one. Spots with nothing to do are otherwise
  flown straight through: the app blends height along the stretch and rounds the corner (core/RouteRun.kt), which
  could start a descent or climb inside the buffer, or cut across the line off the planned point. Stopping there means
  the drone reaches the crossing height at the spot before the line, flies the line level, and changes height again
  only after the spot beyond it. The two stops add about 8 s each to the time estimate.
- Missions saved before this change have these spots without `stop`; open and save them again so the phone stops
  there.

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
| `bottomAglM`, `bottomSource` | Lowest wire above the ground at the crossing, or `null` (unknown). `bottomSource` is `manual`, `lidar`, `estimate` or `null` (see "Flying under"). |
| `crossings[]` | One per leg that crosses the line. `fromIndex`/`toIndex` are route indexes (−1 = takeoff); `groundM`, `topMslM`, `bottomMslM` (or `null`) and `droneMslM` are metres above sea level; `plan` is `over`, `under` or `warn`; `clearanceM` is how far the drone is above the top (over, warn) or below the bottom (under) as planned; `ok` is true when that clearance meets the pilot's margin. |

Settings (planner only; the drone app reads them only to show them): `settings.powerLinePlans` =
`{ "<obstacle id>": { "mode": "over" | "under" | "warn", "topAglM"?: number, "bottomAglM"?: number } }` (`warn` keeps
measurements without a plan),
`settings.powerLineUnderMarginM` (default 5), `settings.powerLineUnderFloorM` (default 5).

## Keep-out bubble (added Dec 29)

Public data can't give a wire's true height: code minimums say how low a line may sag at its worst, sag changes with
heat, load and ice, wind swings the wires sideways, and maps miss towers and newer lines. So every power line and
aerial cable gets a **keep-out bubble** the app can stand behind, shown in the planner (Power lines card, 3D view) and
the drone app (fog view, mission review):

- **Sideways:** half-width either side of the mapped line = wire spread + wind swing + GPS error (5 m) + compass
  margin near high voltage. By voltage (core `powerLineBubble.ts`): under 35 kV 1.5 + 3 + 5 + 3 = 12.5 m; 35 to 99 kV
  3 + 3 + 5 + 10 = 21 m; 100 to 199 kV 5 + 5 + 5 + 10 = 25 m; 200 to 299 kV 7 + 5 + 5 + 15 = 32 m; 300 to 449 kV
  10 + 8 + 5 + 15 = 38 m; 450 kV and up 14 + 8 + 5 + 15 = 42 m. Unknown voltage counts as 200 to 299 kV. A minor line
  (`power=minor_line`) counts as under 35 kV; an aerial cable gets 2 + 5 + 5 = 12 m.
- **Up:** the line's top (as above) + the obstacle clearance (default 15 m).
- **Down:** to the ground, unless a plan under the line was made (a measured lowest wire, or an estimate with a bypass):
  then to the lowest wire - the under margin. A plan under the line that was refused leaves the bubble on the ground.
- The route check uses the bubble's half-width for each wire when it's wider than the obstacle buffer (never narrower),
  and Fly over / Fly under place their spots just outside it.

File additions (optional; readers ignore them when missing): each `powerLines[]` entry gets `bubbleHalfWidthM`
(metres) and `voltageKv` (number or `null`); each crossing gets `bubbleTopMslM` and `bubbleBottomMslM` (metres above
sea level; the bottom is the ground at the crossing unless planned under a measured wire).

## Lidar wire hint (added Dec 29)

Some USGS 3DEP lidar surveys classify wire points (ASPRS classes 13 wire guard and 14 wire conductor). On request
(Power lines card > Look for lidar wire points) the planner reads the point cloud around each crossing and shows the
**lowest and highest classified wire point** within the bubble near the crossing, above the ground there, with the
survey's name and year. It is a hint, never counted as clear and never used by itself: the lowest classified point is
only an upper bound on the lowest wire (thin lower wires get missed, and a survey flown in winter sits above summer
sag), so it is an **estimate**. The pilot can copy it into the lowest wire (Use as estimated lowest wire), where it
still needs a bypass to fly under (below). No wire points, a survey that doesn't classify wires, or a failed read all say so plainly.
Old surveys get a caution (wires sag lower in summer heat and lines get rebuilt). In the file, a crossing may carry
`lidarWire: { "lowestAglM", "highestAglM", "points", "source", "year" }` (display only).

## Flying under: measured, or a deliberate bypass (added Dec 29)

Vermin (Dec 29): "Allow for both measured and bypass."

- **Measured** lowest wire: the pilot's own measurement (`bottomSource: "manual"`). Fly under works as before, with no
  bypass. This is the only source that plans under without one.
- **Estimate**: a height the pilot typed as an estimate or the code minimum (`bottomSource: "estimate"`), or the lowest
  classified lidar wire point near the crossing (`bottomSource: "lidar"`, with `lidarSurvey` and `lidarYear`; Power
  lines card > lidar hint > Use as estimated lowest wire). Lidar is an estimate because it is only an upper bound on the
  lowest wire. Lidar older than 5 years also gets a caution. Fly under is refused ("Flying under needs a measured lowest
  wire. This height is an estimate (typed or from lidar wire points) ...") unless the pilot makes a
  **bypass**: a dialog that says plainly the wire height is estimated and not known (sag in heat, load and ice, wind
  swing, mapping errors, newer lines, the drone's sensors don't see wires), needs a tick ("I've looked at this line
  myself") and the word BYPASS typed, and is never one tap. Stored as `bypass: { "confirmedAt": ISO time }` on that
  line's plan; undo removes it. The keep-out bubble is still drawn; its bottom is the estimate − the under margin.
- A bypass is never read from an opened mission file: the plan opens with its estimate and Fly under, the crossing
  stays unplanned with the reason, and the pilot who flies it has to make their own bypass. (The planner's own autosave
  and undo keep it.)
- Old plans with `bottomAglM` and no `bottomSource` read as `manual` (they were entered as measurements).
- **No default source** (Dec 30, code check finding 10): a lowest wire typed in the card with no source yet is stored as
  `bottomSource: "estimate"` with `bottomSourceUnset: true`, and "How do you know?" shows **Choose…** until the pilot
  picks Measured or Estimate. Until then it is an estimate (Fly under needs a bypass). It is stored as `estimate`, not
  left missing, because a missing source still means an older measurement, and the drone app and older planners read
  `estimate` safely. (Before this, a typed value with no source became Measured.) Typing over a lidar find still makes
  it an estimate, and editing a value whose source was chosen keeps that source.

File: `settings.powerLinePlans[id]` gains `bottomSource`, `lidarSurvey`, `lidarYear`, `bypass`. Each `powerLines[]`
entry's `bottomSource` can be `manual`, `lidar` or `estimate`. A crossing planned under gets `underFromIndex` and
`underToIndex` (route indexes of the first and last spot of the stretch the planner set under the line: its added
spots and any spot between them; on a route that was already flat at that height, just the spots either side) and `bypass: true` when it stands on an estimate
(typed or lidar).
The drone app shows such a crossing in red in the mission review and writes a line to its flight log when it flies
that stretch ("Under <line> on an estimated wire height (bypass)").

On the phone (code check findings 1 and 2, issue 169, Dec 30): the app reads how far each lowest wire can be trusted from
`bottomTrust` and `bottomSource` together, and the weaker one wins. Any unknown or damaged value reads as `estimate`;
only a file with no `bottomTrust` and a `manual` or missing `bottomSource` (older files) reads as measured, and a lidar
source is never more than `lidar-measured`. An under-pass on an estimate is red in the review with or without the
file's `bypass` flag ("UNDER ON AN ESTIMATE"). Before a route with any under-pass that isn't on the pilot's own
measurement starts (bypass, estimate, `lidarMeasured`, or a missing wire height), the review asks the pilot to tick and
type BYPASS on the phone. It isn't saved: it is asked again each time a mission is opened, so a file passed on or
reopened later never flies under an unmeasured wire on the planner's acceptance alone. Lidar-measured stretches get a
flight log line too ("Under <line> on lidar wire points treated as measured (survey, year, N points)").

Also asked (Dec 30 review): a "measured" wire in a file from planner 0.11.7 or older, or from another tool (those planners
saved a typed guess as measured), and any mission whose power line section is damaged, a dropped crossing included. The
acceptance lasts one start: after the route ends, the next start asks again. On a route with an under-pass, the takeoff
check asks for a decision when the takeoff ground differs from the plan by more than 1 m (not 5 m), and can't be
overridden, because the clearance below the wire is measured from the planned takeoff's ground. When either ground height
isn't known the check can't tell, so it says nothing, as on any other route.

## Treat lidar wire points as measured (added Dec 30)

A pilot who trusts the USGS lidar for a line can skip the typed BYPASS for it. Off by default.

- **Mission default:** Power lines card > "Treat lidar wire points as measured" (`settings.powerLineLidarMeasured: true`;
  missing = off). It covers every line whose lowest wire came from lidar wire points.
- **Per line:** the card's "Lidar wire points" choice: Default, Measured or Needs bypass (`settings.powerLinePlans[id]
  .lidarMeasured`: `true`, `false` or missing = the default). A line's own choice wins over the default either way.
- **Needs at least 3 classified wire points** (`MIN_LIDAR_MEASURED_POINTS`), so one stray point never counts as measured.
  "Use as estimated lowest wire" now stores the find's point count (`lidarPoints`); a lidar lowest wire with no count,
  or fewer than 3, still needs a bypass and says why.
- When it applies, Fly under opens with no bypass. The leg still shows the lidar source, the survey year and the point
  count, in the card's crossing row and as an info line in the checks. Lidar older than 5 years keeps its caution.
- Unchanged: the pilot's own measurement always counts as measured; a typed estimate always needs a bypass; the keep-out
  bubble is the same as for a bypassed under-pass (its bottom is the lidar height − the under margin).
- Like a bypass, neither the default nor a line's choice is read from an opened mission file (the planner's own autosave
  and undo keep them), so whoever flies a passed-on file decides for themselves.
- A lowest-wire source this planner doesn't know (anything but `manual`, `lidar`, `estimate`) now reads as an estimate,
  never as measured. A missing source with a height still reads as an older measurement.

File (top-level `powerLines[]`): each line gets `bottomTrust`: `"measured"` (`bottomSource` manual), `"lidar-measured"`
(lidar treated as measured, with enough points) or `"estimate"` (anything else), or `null` with no lowest wire. Lidar
lines also carry `lidarPoints`. A crossing flown under on lidar treated as measured gets `lidarMeasured: true` (never
together with `bypass: true`). Readers should go by `bottomTrust` and treat any other value, or a missing one with a
`bottomAglM`, as an estimate.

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
