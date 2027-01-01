# Synthetic view (fog view)

Status: on `experimental/powerlines`. Tested only with unit tests and the demo drone on the CI emulator. Nothing here has flown.

The synthetic view draws the ground, the open mission's power lines, its route and home **from map data**, in the
camera's own perspective, over the live video. When the picture shows nothing (fog, low cloud, glare, a dropped video
link) the drawn ground still shows the shape of the land, the ridges and where the wires are. The camera picture stays
underneath; how much the drawing covers it is the pilot's choice.

## Turning it on

- Menu › Camera › Camera overlays › **Synthetic ground (fog view)**. The bottom row's Survey segment then reads **Fog**; Fly,
  Survey or Clean there leave it.
- **Cover the video: 40%, 70% or Full**: in Camera overlays, or tap the "SYNTHETIC · drawn from map data" label at the
  top of the picture. Full hides the video completely behind the drawing (for thick fog). Default 70%.
- Switching it on or off is drawing only: nothing is sent to the drone or its camera.

## What it draws

| Drawn | From |
|---|---|
| Compass tape, horizon and pitch ladder | The camera's heading and tilt (the same as Survey view). |
| Ground: a grid every 15 m out to about 400 m, every 60 m out to about 2 km, filled below the ridge line, with the ridge line itself | AWS Terrain Tiles (USGS 3DEP in the US, about 15 m pixels), cached on the phone; areas saved in Going offline are used first. |
| Orange hatching over part of the ground | Directions where some of the ground has no height data, so the real ground may stand higher than drawn. Missing ground is never drawn as open ground. |
| Power lines (orange): the top wire, towers at each corner, and a dashed line for the lowest wire where it was measured | The open mission's `powerLines` (docs/POWER_LINES.md), placed on the terrain heights. A label says how far the top is above or below the drone; it turns red within 50 ft of the drone's height and 820 ft away. |
| Keep-out bubble (dashed magenta) round each power line: side edges at its half-width either side, at the bubble's top and along the ground, plus its raised floor where the mission goes under a measured wire | The file's `bubbleHalfWidthM` and crossing `bubbleTopMslM`/`bubbleBottomMslM`; older files get the width from the line's voltage (docs/POWER_LINES.md, "Keep-out bubble"). The line's label (name and distance, then its state and the top) starts its second line with the state: "keep out ±N ft", "INSIDE KEEP-OUT", "BYPASS: est. wire" (a planned under-pass on an estimated wire height), "under measured wire" or "above keep-out"; labels shorten with "…" rather than run off the screen, and grow with the phone's font size. Inside the bubble (within its half-width and below its top) the label turns red and a red note says how far to climb or move away; unknown ground under it counts as inside, and its edges aren't drawn where the ground is unknown. |
| Route (mint) with numbered spots | The open mission's spots at their planned heights above takeoff. |
| Home (green H) | The home point at takeoff height. |
| Flight path marker (mint circle with wings) | Where the drone will be in 10 seconds at its current speed and climb; hidden under 1 m/s. |
| Notes under the label | Ground rising above the drone's path, or within 50 ft (danger) or 100 ft (caution) below it in the next 20 seconds (at least 500 ft ahead); no terrain data ahead or under the drone; flying under 33 ft above the ground; a camera tilt that isn't reported. |
| Height above the ground | Drone height above takeoff + the takeoff's ground (and deck height) − the ground under the drone, from the same terrain heights. |

Heights: the takeoff's ground comes from the same tiles as the grid (so the drawing agrees with itself), else the USGS
point lookup the app already uses, plus the take-off height above ground set on the map. With no takeoff height the
ground isn't drawn at all, and the view says so.

## What it can't see

- **Anything not in the data**: wires and towers that aren't in the open mission, trees, new buildings, cranes, people
  and vehicles. Bare-earth terrain only: a forest is drawn as the ground under it.
- **Fine detail**: the terrain tiles are about 15 m apart (zoom 13), so a small cliff, a cut bank or a building pad can
  be smoothed out.
- **Position and height errors**: the drawing is placed from the drone's GPS, barometer height and compass, so it can be
  off by several metres and a few degrees, more right after takeoff while the compass settles.

It is not a substitute for line of sight and it does not make flying in cloud or fog legal or safe. DJI's own obstacle
sensing and every warning, hold and lock in the app work the same with it on or off.

## Code

- `core/SyntheticView.kt`: grids (`TerrainGrid`, `SyntheticTerrain`), the frame (`SyntheticView.frame`), look-ahead notes.
- `core/TerrainTile.kt`: terrarium decoding and tile maths. `core/PowerLines.kt`: the mission's `powerLines`.
- `app/data/TerrainTiles.kt`: download, phone cache (80 MB, oldest dropped), Going offline first, `SyntheticTerrainSource`.
- `app/ui/SyntheticOverlay.kt`: drawing; `FlyScreen.kt` wires it under the AR layer, the label above it.
