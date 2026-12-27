# Heights, ground data and the review boundary

How DroneSurvey Planner works out every height, what it does when ground data is missing, and what it refuses to save.
Code: `src/core/heights.ts`, `src/core/boundary.ts`, `src/ui/compute.ts`, `src/ui/heightsCard.ts`, `src/ui/saveReview.ts`.
Flying a clearance above treetops and roofs (lidar) instead of above bare ground: see `OBSTACLE_HEIGHTS.md`.

## The three heights of every spot

| Name | In the file | Meaning |
|---|---|---|
| Target height above the ground (AGL) | `aglM` | What you set on the shape: how high above the ground under the spot you want the drone. |
| Height above launch | `altM` | Height above the **planned takeoff point**. This is what the drone's altimeter measures and what the drone app flies. |
| Ground height | `groundM` | Ground above mean sea level at the spot, from the elevation tiles (AWS Terrain Tiles; USGS 3DEP in the US, about 10 m detail). `null` when unknown. 0 m (sea level) is a real height, not "unknown". |

The **Heights & review boundary** card lists all three for every spot (Spot heights table), plus the takeoff ground and
what each "above launch" was worked out from ("ground" or "launch").

### Terrain follow on

`altM = groundM(spot) − groundM(takeoff) + aglM`, but only when the ground is known at the takeoff **and at every spot**.
All or nothing: the planner never mixes ground-corrected and uncorrected spots in one route.

Example (handover case): launch ground 100 m, spot ground 110 m, target 45.72 m (150 ft) AGL → `altM` = 55.72 m.

### Terrain follow off

`altM = aglM` for every spot. Over rising ground the drone is closer to the ground than the number shows: the same spot
flown at a fixed 45.72 m above launch is only about 35.72 m above its 110 m ground.

## Ground data states

Shown in the card, in the Warnings list's status line and in the save review.

| State | Means |
|---|---|
| loading | Tiles are being downloaded. |
| out of date (stale) | The plan moved into tiles the loader hasn't tried yet; a load for the new area is queued. |
| unavailable | No point could be looked up (offline) or the area is too large to load at once (over 64 tiles). |
| incomplete | Some points have no data: "N of M points have no data". Points = takeoff + spots + points looked up every 10 m along each leg. |
| complete | Every point has data. |

Results are recomputed whenever the plan changes (takeoff, shapes, heights, settings). Ground-tile answers that arrive
for an older request are ignored (generation counter in `src/ui/terrain.ts`), so a slow download can't overwrite newer data.

## What is blocked, and the one way past it

With **terrain follow on**, a flight file is **not saved** when:

- the takeoff ground is missing, or
- any spot's ground is missing, or
- ground heights are still loading or out of date for the plan.

The draft stays as it is (nothing is changed or converted). The save review and the card say exactly what is missing:
"No ground height at the takeoff point", "No ground height at 2 of 5 spots: spots 3 and 4".
There are two ways on:

1. Wait for the ground heights (or get back online).
2. Choose **Plan heights relative to launch instead** (in the card, in the warning, or in the save review). That switches
   terrain follow **off** for the whole plan and recomputes the whole route. It is a setting change the pilot makes,
   shown in the panel, kept in the file (`terrainFollow: false`) and undoable with Ctrl+Z.

Before this change, `buildMissionFile` quietly wrote `terrainFollow: false` and per-spot fallback heights when some
ground was missing. It now throws `HeightsIncompleteError` instead.

Missing ground **between** the ends of a leg (a void in the middle) doesn't block saving, because the spot heights are
still right, but every such leg gets a caution ("No ground data under 40 of 90 m of the leg from spot 3 to spot 4") and
the height profile hatches those stretches grey ("unknown, not clear").

## Ends versus the ground in between

- Spot heights use the ground at the spots only (the ends of each leg).
- The clearance check (`legClearances`) looks up the ground every 10 m along each straight leg and reports the lowest
  clearance at the points it sampled, how many interior points had no data, and the unsampled stretches.
- The profile strip marks each spot with a dot on the drone line, draws sampled ground in brown, and hatches gaps.
- Wording never claims clearance: messages say "at its lowest sampled point" and the save review says the checks "are not a
  guarantee of clearance and not an airspace approval". Trees, wires and buildings aren't in the ground data.

## Terrain spots inside long legs

The drone flies a straight line between two spots, so with terrain follow a hump or dip **inside** a leg changes the
height above the ground. With terrain follow on, **Terrain spots inside legs** (default on) adds plain spots (no actions;
heading, tilt, speed and shape copied from the leg's end; target AGL blended between the ends) where the ground departs
from the straight line between the leg's ends by more than the tolerance (default 5 m, setting 1-50 m):

- The ground is looked up about every 7 m (one zoom-14 elevation pixel). The worst point is split first, recursively,
  so an even slope adds nothing.
- Never added when the takeoff ground or any spot's ground is unknown; a leg with any unsampled ground is left alone
  (and named in a caution). The leg from takeoff is left alone (the drone climbs first there).
- Added spots only shorten legs, so the 95 m longest-leg setting still holds.
- The route stays at or under the drone app's 2000 spots: the tolerance is doubled (up to 6 times) to fit; if it still
  doesn't fit, nothing is added and a caution says why.
- Spots added this way are marked ⛰ in the Spot heights table and counted in the Warnings list (info). In the file they
  are ordinary route spots with no actions.
- Saved as `settings.terrainSpots` / `settings.terrainSpotToleranceM` (planner only; the drone app ignores them).

Idea from FlyPath's terrain densify step (GPL v3): our own implementation, no code copied, and it uses the straight-line
error rather than the drift from the last kept point.

**Needs a physical check:** that the drone app's leg really is a straight blend between the two heights (it may climb
first, then cross).

## Obstacle overrides that need another look

When you Override an obstacle, the planner also remembers a short note of the conflict it was set for: the leg and how far
the drone was above (+) or below (−) the obstacle's top, to the metre ("leg 2-3, −4 m";
`settings.obstacleOverrideNotes`). If the route or the obstacle data later gives a different note, the override **still
applies**, and a caution says it needs review, with the old and new notes. An override from an older file without a note
gets the same caution. The planner never raises a shape, sets or clears an override, changes the finish action or hides a
warning by itself.

## Review boundary

A horizontal circle (centre + radius, default 30.48 m = 100 ft) that you want the whole route to stay inside:
`settings.reviewBoundary = { center: {lat, lon}, radiusM }` (planner only; the drone app ignores it).

- Every leg is checked along its length, every metre: the leg from takeoff, each spot-to-spot leg (plain spots added for
  long legs or terrain included), and the flight home when the plan asks to return home.
- Where two spots in a row are on the same orbit's circle, the orbit's own **arc** between them is checked as well: the
  drone app flies the straight chord, but the circle can bulge past the boundary while both spots and the chord are inside.
- Result: the furthest planned point from the centre, the legs that leave the circle (red on the map, danger in the
  Warnings list, a line in the save review), spots outside, and whether the takeoff is outside.
- Exact limit: a point counts as inside up to the radius **plus 1 cm** (the file's 7-decimal coordinate rounding is about
  1.1 cm), so saving and reopening can't flip a spot at the exact limit.
- **A planning boundary can't enforce containment in flight.** Nothing in the mission file keeps the drone inside; the
  card and the save review say so.

## Test pattern template

**New → Test pattern**, then one click on the map: the click is the centre (and the takeoff point when none is set yet).
It makes one waypoint path: centre → 40 ft (12.192 m) north → centre → 40 ft east → centre, 150 ft (45.72 m) above the
ground (terrain follow), 1 m/s, a 5 s hover at each of the five points (the three centre visits keep separate hovers),
facing 0°, gimbal 0°, no photos, finish hover, Mavic Air 2, and a 100 ft review boundary around the centre. Every value
can be edited afterwards. With the takeoff at the centre: 4 legs, 48.768 m in all, furthest point 12.192 m.

For offline software checks. A synthetic copy (centre 40.0000, −105.0000, made-up ground) is
`docs/fixtures/test-pattern-synthetic.dsmission`; `docs/INTERCHANGE.md` has the Android parser's output for it.
