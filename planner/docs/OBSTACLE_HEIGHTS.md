# Heights above obstacles (lidar)

How DroneSurvey Planner flies a mission a set clearance **above the treetops, roofs and towers** instead of a set height
above bare ground, where the numbers come from, how old they are, what blocks saving, and what it can't see.

Code: `src/core/surface.ts` (the height model), `src/core/surfaceReport.ts` (state, warnings, status line),
`src/core/lidar.ts` + `electron/lidar.ts` (fetching), `src/core/npy.ts` (reading tiles), `src/ui/surface.ts` (loader),
`src/core/cameraCheck.ts` (camera check flight). File fields: "Above-obstacles heights" in `docs/MISSION_FORMAT.md`.

## Turning it on

Mission tab > Mission settings > **Height measured from**:

- **Ground** (default): each shape's height above the ground under each spot (terrain follow), as before.
- **Above obstacles (lidar)**: each spot flies the **clearance** above the highest surface found within the **buffer**
  of the flight line and of the spot. Shape heights aren't used in this mode.

| Setting | Default | Meaning |
|---|---|---|
| Clearance | 33 ft (10 m) | How far above the highest treetop, roof or tower each spot flies. |
| Buffer either side | 33 ft (10 m) | Surfaces this far either side of the flight line, and around each spot, count. |
| Tree growth allowance | 1.6 ft (0.5 m) per year | Added to anything over 7 ft (2 m) tall for every year since the lidar was flown. |
| Where lidar is missing | Don't save | Or **Assume obstacles __ ft tall** (offered at 148 ft / 45 m): places without lidar count as that tall above the ground, shown as "assumed" everywhere. |

Choosing "Above takeoff" as the height reference, or "Plan heights relative to launch instead", switches back to ground.

## How the heights are worked out

1. **Ground**: the same AWS Terrain Tiles (USGS 3DEP bare earth, about 10 m detail) the rest of the planner uses, so the
   takeoff reference doesn't change. Above obstacles needs the ground at the takeoff and every spot, like terrain follow.
2. **Lidar height above ground**: USGS 3DEP lidar, collection `3dep-lidar-hag` on Microsoft's Planetary Computer: the
   height of the first lidar return above the classified ground, 2 m cells, in metres. Read as zoom-17 web-map tiles
   (about 1 m pixels in mid latitudes, nearest neighbour), then halved to about 2 m keeping the **highest** value of each
   2 x 2 block (a block with any no-data cell stays no data). Where several lidar collections overlap, the highest wins.
3. **Surface** = ground + lidar height above ground + growth allowance (and, later, anything a camera check saw that is
   taller; camera data only ever raises a height).
4. Around each spot and every 4 m along each leg, the planner looks at points on a 1.5 m grid inside a circle of the
   buffer (plus 2 m) and takes the highest surface. The spot's height above the takeoff = that surface − the takeoff
   ground + the clearance (never under the drone app's 16 ft / 5 m minimum; a safe start climb keeps its own height).
5. Where the surface along a leg rises above the straight line between its two spots, plain spots are added inside the
   leg (no photos) so every looked-up point keeps the clearance. The drone app flies a leg by climbing first, then
   across, then down, so its real path is never lower than that line. If that would pass the app's 2,000-spot limit,
   each leg is flown level at its highest needed height instead (a caution says so).
6. All the usual checks then run on the final heights: ground clearance along the legs, FAA and OpenStreetMap obstacles,
   airspace, the review boundary.

## Where the data comes from, and how old it is

The planner (the Windows side, with its own name as User-Agent) asks only `planetarycomputer.microsoft.com`:

- `POST /api/stac/v1/search` with `{"collections":["3dep-lidar-hag"],"bbox":[w,s,e,n],"limit":100}` lists the lidar
  collections (USGS projects) over the plan, padded by the buffer. Each gives its USGS project id and when it was flown;
  the **year** is the end of the collection.
- Tiles come from the item's TileJSON as NumPy arrays (`tile_format=npy`), or, if that fails, from
  `/api/data/v1/item/tiles/WebMercatorQuad/{z}/{x}/{y}@1x.npy?collection=3dep-lidar-hag&item=…&assets=data`,
  always with `resampling=nearest`. A 404 or empty tile means "no lidar here".
- Limits: 20 s per request, 4 MB per answer, 6 requests at once, at most 600 tile downloads per load (bigger plans are
  told to split), and a tile is only used once every collection covering it has answered.

Every source is shown with its year and age ("USGS 3DEP lidar, CA_NoCAL_Wildfires_B5b_2018 (2018, 8 years old)") in
the Checks tab's Ground heights card, the save review and the status line, e.g.
"Obstacle heights: USGS 3DEP lidar 2018 (8 years old) for 97% · 3% unknown". Lidar over 5 years old gets a caution.
A saved file lists every source in `settings.surfaceSources`, and each spot's `surfaceM` and `surfaceSource`.

### Second source: the lidar point clouds (fills gaps)

When the height-above-ground tiles can't be reached, or leave tiles that no collection covers, the planner reads the
USGS 3DEP lidar **point clouds** themselves for the corridor (`src/core/ept.ts`, `src/ui/eptWorker.ts`):

- The USGS 3DEP work-unit index (`index.nationalmap.gov`, layer 24) lists the surveys over the plan and when each was
  finished; the point clouds come from the public `usgs-lidar-public.s3.amazonaws.com` bucket as Entwine Point Tiles.
- Only nodes touching the corridor (route + buffer + 4 m) are read, at every depth (EPT is additive). Points classed as
  noise (7, 18) and withheld returns are dropped; the highest return per 2 m cell is kept.
- LAZ files are decoded by laz-perf 0.0.7 (Apache-2.0, by Hobu; WebAssembly bundled into the worker, licence in
  `public/third-party/laz-perf-LICENSE.txt`). Limits: one degree across, 512 corridor blocks, 2,048 data nodes per survey.
- If any index, hierarchy or node read fails, the point-cloud grid is **not used at all** (a missing node could hide the
  treetop in a cell that still has lower points), and the gaps stay unknown.
- Where both sources have data, the higher surface wins. Point-cloud sources show as "USGS 3DEP lidar point cloud,
  <work unit>" with their year, and get the same growth allowance.

This reader is adapted from Astra's pack 10 code (see "Astra pack 10" below).

## Unknown is never clear

A point with no lidar (or no ground height) is **unknown**. It is drawn hatched red on the height profile (never in a
colour that reads as OK), listed leg by leg in the Checks and warnings with its location, and counted in the status line.
A spot near unknown points can only be given the highest *known* surface nearby, which may be too low, so:

## What blocks saving

With heights above obstacles, a flight file (and a Litchi or WPML export) is **not written** while:

- the ground height is missing at the takeoff or any spot, or ground heights are loading or out of date;
- the lidar is still loading, or out of date for the plan (it changed since the last load);
- the lidar couldn't be loaded (offline) or the plan is too large to load at once;
- any looked-up point along the route has no lidar and no assumed height is set.

The save review lists exactly what is missing ("Leg from spot 3 to spot 4: no lidar under 40 of 90 m (near 38.90512,
-120.83801)"). The ways on: wait for the data, set **Assume obstacles __ ft tall** for places without lidar, or
**Measure heights from the ground instead**. Nothing is ever converted spot by spot or saved with lower heights.

## Camera check flight

**Plan a camera check flight** (Mission settings, above obstacles) saves a **separate** mission named
"<plan name> camera check.dsmission" and doesn't change the plan:

- one spots shape: a circle around the middle of the plan (radius 25 to 150 m), photos about 1/8 of a photo's width
  apart, at a fixed height above the takeoff (clearance + 30 m over the highest surface around the circle, 60 to 120 m),
  terrain follow off;
- camera straight down (−90°), the drone facing north at every spot, a photo at every spot, 2 m/s, safe start on.

Before flying it, make sure its height is well above everything around the circle (it was planned from the same lidar).
Afterwards, copy all its photos (with their GPS and time stamps) to the PC and keep them together in one folder, then
choose **Add camera check photos** (Mission settings, above-obstacles mode) and pick them:

- Each photo's position, height above takeoff, gimbal angles and focal length are read from its DJI details
  (`src/core/photoPose.ts`). Files without a drone position are skipped and named.
- Photos are decoded at 1024 px wide; neighbouring straight-down photos facing the same way, 3 to 30 m apart, are matched
  in pairs in a background worker (`src/core/stereo.ts`, `src/ui/cameraWorker.ts`). On Astra's synthetic Pine Fork pair
  the matcher keeps about 25% of the frame with a median height error of about 0.2 m (90% within about 1 m).
- One vertical offset lines the photo heights up with the lidar where both see the same thing (barometer drift).
- A 2 m cell whose points stand more than 2 m above the lidar surface (at least 6 points) becomes a **raise** at the
  cell's 80th-percentile height. Raises only ever lift a height; they never lower one and never turn unknown into known.
- The raises last while the planner is open; a saved mission lists the camera check as a source.

## Power line crossings

Where the route crosses a power line, the highest lidar return within 4 m of the wire, 20 m either side of the crossing,
can raise the line's top used for flying over it (`src/core/powerLines.ts`, docs/POWER_LINES.md). It never gives the
lowest wire: going under a line needs the pilot's own measurement, and under a line the lidar stretch is held only to
the ground floor, with a caution to look at trees there by eye (the lidar sees the wires themselves).

Since 0.11: each line also has a keep-out bubble (`src/core/powerLineBubble.ts`) that the route check holds. On request,
the point-cloud reader (`readEptCorridor` with `wires`) collects points classified as wires (ASPRS 13, 14) in 50 m
windows around each crossing for the card's lidar wire hint (`wireHint`); that's display only. The 3D view no longer
draws lidar "trees" inside a line's wire corridor or at towers (`notOnWires`); the surface heights are unchanged.

## Trees in the 3D view: measured, guessed, and the confidence slider

The Flight studio (3D view) draws trees from two kinds of lidar and says which is which:

- **Measured trees (brown trunks).** The 3D view reads the USGS 3DEP lidar point clouds round the plan (the same EPT
  reader as above, `readEptCorridor(..., { canopy: true })`, always, not only for gaps). Per 2 m cell it keeps the highest
  vegetation return (ASPRS classes 3, 4, 5) and the lowest ground return (class 2), so the canopy height model is
  "highest vegetation return minus the ground under it". A cell with no ground return takes the mean of the nearest ring
  of cells that has one, up to 3 cells (6 m) out; past that the cell stays unknown. Treetops are the highest cell within
  their own crown (`canopyFrom` in `flight3d/trees.ts`, run in the lidar worker). Each is drawn at its measured spot, with
  its measured height above the 3D view's own ground plus the usual growth allowance, and the card names the survey and
  the month it was flown. Measured trees are always shown, whatever the slider says.
- **Lidar tops of unknown kind (tan trunks).** Many USGS surveys class only ground. There the highest unclassified return
  (classes 0 and 1) is used: spot and height are still measured, but it may be a pole, wall or roof edge, so it gets a
  confidence from its crown shape (0.45 to 0.95) and sits under the slider. Inside building outlines and power line
  corridors they aren't drawn (as before for guesses).
- **Guessed trees (grey trunks).** Where no point cloud loaded completely, trees come as before from the 2 m height
  above ground raster: any bump 3 m or taller. Each gets a confidence from 0.1 to 0.9 (`confidenceOf`): mostly its crown
  shape (the share of the cells round the top that reach half its height: a crown fills them, a wire fills about a third,
  a pole one in nine), plus height for a crown. Where the point cloud covers the spot and shows nothing 3 m tall within
  the crown, the guess is marked contradicted and capped at 0.1. A guess whose crown overlaps a point-cloud tree is
  dropped for it.

**The slider** (Heights › "Show guessed trees at least this sure", 0 to 100%, default 25%, remembered on this PC) hides
guessed and unknown-kind trees under the setting. Line of sight, the signal range estimate and the tree clearance colours
all count only the trees shown, so the setting changes all three together. The default is low on purpose: hiding a real
tree is the risk, so only the weakest guesses (wires, poles, spots the point cloud contradicts) go. **The route check and
the above-obstacles heights don't use the slider at all**; they always use every lidar height.

The confidence numbers are rules of thumb, not fitted to field checks.

**How exact are measured heights?** The lidar's own heights are good to about 0.1 to 0.2 m on open ground, but a treetop
usually reads 0.5 to 1 m low because the laser can miss the very tip (more on thin conifer tops and in older, sparser
surveys). The bigger difference is time: USGS 3DEP surveys are often 3 to 10 years old, and trees grow, are cut or
fall since. The 3D view adds the growth allowance (0.5 m a year by default; the tree growth allowance in the mission's above-obstacles height settings) to measured heights, so a
measured tree from a 2016 survey is drawn 5 m taller than measured; the card shows both. The top above home also carries
any error in the 3D view's ground model (about 10 m detail), which can be 3 m or more on steep ground.

## What it can't see

Lidar was flown years ago and is sampled every 2 m. **Thin wires, bare dead snags, and anything built or grown since
the data was collected can be missed.** A spike (one cell far above its neighbours: a bird, noise, or a real mast) is
listed as a caution and still used. Heights above obstacles are a planning aid, not a guarantee of clearance: watch the
drone and be ready to take over. Every above-obstacles screen says so.

## Astra pack 10 (code) and how it was used

Astra's "above obstacles" code (DroneSurvey-10-Obstacle-Heights) arrived while this mode was being built. Taken from it:
the point-cloud reader and LAZ worker (above), with the changes noted there. Not taken, and why:

- Its height mode (`heightMode: "aboveObstacles"`, writing the lidar clearance into `obstacleClearanceM`): that field
  already means the FAA/OpenStreetMap obstacle check's clearance, so this build uses `surfaceClearanceM` and friends.
- Flying an automatic 40 m above ground where lidar is missing: here missing lidar blocks saving until the pilot sets an
  assumed height themselves, so an unknown stretch is never flown on a default.
- Raising both ends of a leg for a mid-leg tree: here a plain spot is added at the tree instead (fewer legs fly higher
  than needed), with "fly each leg level" as the fallback past 2,000 spots.
- Its IndexedDB cache of point-cloud grids: left out for now; the planner reloads lidar when it reopens a plan.

## Not tested live from the build machine

The build and test machines can't reach the Planetary Computer or the USGS point-cloud bucket, so both fetch layers are
tested against fakes (`test/lidar.test.ts`, `test/ept.test.ts`) built from the documented formats, and the smoke run
never asks a lidar server. Astra's own check replayed saved USGS index and EPT answers through its reader in Chromium.
No real DJI camera check photos were available, so the photo import is tested only through the synthetic pair. The first
real lidar load and camera check happen on a pilot's PC.
