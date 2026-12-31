# Planner docs index

Every page in `planner/docs/`, one line each. These are the Windows planner's pages; the drone app's pages are in
[docs/](../../docs/README.md).

## Pilot guides

- [ALTITUDE.md](ALTITUDE.md): how the planner works out each spot's three heights, what it does when ground data is missing, and the review boundary the route must stay inside.
- [OBSTACLE_HEIGHTS.md](OBSTACLE_HEIGHTS.md): flying a set clearance above treetops, roofs and towers using lidar, where the heights come from, what blocks saving and what it can't see.
- [AREA_DOWNLOADS.md](AREA_DOWNLOADS.md): the Download buttons that fetch free ground-height and lidar files for an area, keep them for offline use and open them like an import.
- [SIGNAL_MODEL.md](SIGNAL_MODEL.md): how the Signal range tab estimates the drone's spare radio link along the route, as a rule-of-thumb estimate until real flights tune it.
- [FLIGHT_IMPORT.md](FLIGHT_IMPORT.md): opening a flight track saved on the phone to compare the real link with the signal estimate and tune the estimate to it.
- [AI_CHECK_PROMPT.md](AI_CHECK_PROMPT.md): the fixed prompt in the AI check pack that asks a web-browsing AI to check the route's terrain, power lines, obstacles, airspace and takeoff spot, as advice only.

## Models from photos

- [CLOSEUP_ROUTE.md](CLOSEUP_ROUTE.md): turning a rough point model into rings of close-up photo spots round one structure, and what the model can't show.
- [GROUND_MARKERS.md](GROUND_MARKERS.md): laying out, surveying, finding and checking ground markers, and the checkpoint accuracy report after a build.
- [MODEL_QUALITY.md](MODEL_QUALITY.md): the verdict shown for each build, read from OpenDroneMap's report, what each line means and how far to trust it.
- [PHOTO_HINTS.md](PHOTO_HINTS.md): the offline look over photos for likely cracks, rust, loose parts, plants on lines or standing water, which gives hints to review and never findings.

## Formats and contracts

- [MISSION_FORMAT.md](MISSION_FORMAT.md): the `.dsmission` file format, the contract between the planner and the drone app.
- [INTEROP.md](INTEROP.md): the other files the planner reads and writes (KML/KMZ, Litchi CSV, DJI WPML and DJI Fly waypoints), what each is for and what is lost on the way.
- [INTERCHANGE.md](INTERCHANGE.md): a check of what the drone app's own parser does with a planner mission file, field by field, run on a synthetic test file.
- [fixtures/test-pattern-synthetic.dsmission](fixtures/test-pattern-synthetic.dsmission): the made-up Test pattern mission file that the hand-off check uses.

## Design and review notes

- [COMPARISON.md](COMPARISON.md): the planner compared with four open-source drone planners, with a ranked list of improvements to borrow.

## Release notes

- [Release notes](./): one `RELEASE-<version>.md` page per planner version, which goes at the top of that release's notes on GitHub, where the built-in updater shows it as "what's new".
