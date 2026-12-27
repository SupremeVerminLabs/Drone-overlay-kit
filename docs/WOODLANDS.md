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
