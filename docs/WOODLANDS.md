# Models from photos and terrain review (Astra pack 08 part 4, "Woodlands")

Design: /mnt/project-files/dronesurvey-astra-08-reply/DroneSurvey-08-4-Woodlands.zip (W01-W19 planner, A01-A07 phone,
T01-T03 components, notes 01-03). Post-processing only: nothing here plans or flies a route, and the planner never connects
to a drone.

## Phase 1 (this branch)

- Planner **Models**: choose what to make (W01); photo intake with camera, GPS and time read from the files, duplicates and
  blur flagged, reversible exclusions, positions on the map (W02); scale and outputs (W03); a local processing job through a
  processor adapter (W04) that uses an OpenDroneMap processing node the pilot runs on the PC (NodeODM, default
  http://localhost:3000), and says plainly when none is found; open the results (W05-W07): point cloud viewer, coverage and
  missing-view mask, never filling holes.
- Ground: load lidar or a terrain grid with the existing loaders (W08), refuse overlays until both sources are aligned (W09),
  swipe between model and ground (W10), mark unsupported ground (W11), same-angle comparison (W17).
- Exports: picture, rotatable model (GLB), analysis files, and a small phone review copy (W15, W16, W18, W19).
- Phone: open a review copy from a file (A01), rotate the model sample and points (A02, A03), swipe aligned layers (A04),
  missing ground data (A07).

## Later

- Landform and settlement clue review, dated reference overlay, possible mine feature (W12-W14, A05, A06): analysis that can
  be wrong in ways that matter, so it waits for Vermin to try phase 1.

## Deviations (phone)

- **Centre sheet, not a full screen.** A01-A07 are drawn full screen in the design. On the phone Models is a centre sheet like
  every other (Menu › Tools › Models, and a Models tile on the Missions home), so Return home, Stop, Land, Confirm landing,
  the warnings and the battery are never covered. It opens on the ground only (the scanner's stricter gate: not flying, motors
  off, not landing or going home, no landing to confirm, fresh state from a connected drone), refuses a file picked after
  take-off, and closes the moment the drone isn't on the ground. The design's "On ground / Offline" header is the sheet's
  "ON THE GROUND" tag.
- **Tabs are Points, Ground, Compare.** The copy format (docs/REVIEW_PACKAGE.md) has no textured mesh, so A02 "Model" and A03
  "Points" are one turnable point view with Photo colors / Color by height; "Ground" turns the bare-ground grid (A07 when
  there is none); "Compare" is A04's swipe, seen from straight above, between lined-up (`aligned: true`) layers only. A copy
  with fewer than two lined-up layers shows one layer at a time. A04's "Inspect the hillside" button and A05/A06 (findings)
  are later work; findings in a copy are counted and left out.
- **Own software renderer.** The turnable view is drawn by a small point renderer in core (ReviewRender, unit-tested) at about
  1.5 pixels per dp off the main thread, instead of GLES. The phone keeps at most 200,000 points (every k-th point while
  reading) and a ground grid of at most 400 cells on its longer side; a thinned ground cell has a height only when at least
  half of the cells it covers do, so holes stay holes.
- **Opened copies aren't kept.** A copy is read from the picked file each time (copied to the cache, read, deleted); it stays
  open in memory until it is closed or the app is closed. No library of copies yet.
- **Contract clarification.** docs/REVIEW_PACKAGE.md now says the ground grid's originX/originY is the grid's north-west
  corner (outer edge of the first cell). The planner's writer must match.
