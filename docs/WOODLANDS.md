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

## Deviations (planner)

- **Entry (W01):** Models is in the File menu (the planner has no mission library screen yet). A project can be linked to
  the open mission by name only.
- **Camera positions (W02):** drawn on a small plot inside Models (metres around their middle, north up), not on the
  main map, because Models is its own window over the map.
- **Blur:** a photo is flagged when its score is under 35% of its camera group's median (groups under 5 photos use a
  fixed floor). It's a hint; the pilot decides.
- **Surveyed control (W03):** the planner reads a gcp_list.txt marked in another tool; it has no control-point marking
  screen. Checkpoint results are vertical only (model height near each checkpoint), and only when the model and the
  control share a UTM zone; sideways error is reported as unknown.
- **Local scale:** OpenDroneMap still uses photo GPS when photos have it; "local" only stops the planner showing real
  sizes. Photos without any GPS force local.
- **Processor (W04):** NodeODM API 2 has no single-product downloads, so all.zip is downloaded and unpacked entry by
  entry on the Windows side (Zip64 read, unsafe names skipped). "Local addresses only" allows loopback, private
  (10/8, 172.16/12, 192.168/16), link-local and .local names. Licence and storage checks: the node's engine/version,
  photo limit, memory and queue are shown; disk needs about 3x the photos (at least 2 GB).
- **Revisions:** validation means the point cloud's header reads with a non-zero point count. Other products are kept
  as delivered. Switching back to an older version is by opening it in the viewer (the "in use" marker follows the
  newest valid build).
- **Viewer (W05-W07):** points only; the textured mesh (OBJ) is exported but not drawn. The viewer keeps up to
  4,000,000 points spread evenly through the file, and the file read is capped at 1 GB. Coverage is judged per cell
  (about 512 cells across): "seen by at least two cameras" when the file carries view counts, otherwise at least 3
  model points per cell (OpenDroneMap's LAZ has no view counts). The mask also marks cells outside the model's
  outline. Saved camera angles aren't stored with the project yet.
- **Ground (W08):** the online lidar loaders (Planetary Computer height-above-ground tiles, EPT highest returns) give
  tops or heights above ground, not bare earth, so they aren't offered here; the pilot loads a GeoTIFF or a
  classified LAS/LAZ (or opens the USGS download site). Ground date and the grid's height reference are typed by the
  pilot (the GeoTIFF reader doesn't read vertical keys).
- **Alignment (W09):** the horizontal match is the pilot's confirmation after a visual check, with an optional
  east/north nudge; no automatic registration or residuals. Heights tie only when both sources state the same
  reference (surveyed control's height reference, or a LAS VLR saying NAVD88). Photo GPS models stay untied.
- **Same-angle compare (W17):** side by side with one shared camera. When heights aren't tied the ground is drawn at
  the model's base and labelled as a shape comparison.
- **Exports:** the picture is the viewer canvas (title optional). The GLB holds points only (no mesh or textures).
  The phone copy has no image layer (decoding the GeoTIFF orthophoto is later work) and is thinned from the viewer's
  points (at most 4 million) to 2 million.

## Deviations (phone)

- **Centre sheet, not a full screen.** A01-A07 are drawn full screen in the design. On the phone Models is a centre sheet like
  every other (Menu › Records › Models, and a Models tile on the Missions home), so Return home, Stop, Land, Confirm landing,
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
