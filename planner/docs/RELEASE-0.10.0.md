# DroneSurvey Planner 0.10.0

- **Ground markers, start to finish:** File › Models › 2 Scale and outputs › Surveyed control now walks through the
  whole job (docs/GROUND_MARKERS.md). Suggest marker spots lays out control points (corners and middle, plus edge
  middles on a big site) and checkpoints in between, for the open mission's route or the photos' area, and saves them
  as KML for the phone app. Load surveyed points reads a GNSS receiver's CSV or a points.txt (the phone app's ground
  control page shares one) and saves the points.txt the marker finder (tools/gcp) needs. Points named chk… are kept
  out of the build as checkpoints when the control file is loaded.
- **Checkpoint accuracy report:** 3 Build › Results now has a Checkpoint accuracy box beside Model quality, with each
  checkpoint's east, north, sideways and height error, the RMS and the 95% figures (ASPRS: 1.73 x and 1.96 x RMS).
  Height is read from the model by itself; sideways error comes from clicking each checkpoint marker's centre on
  4 View (Mark chk5), which shows the surveyed spot to help find it.
- Control files in latitude/longitude (EPSG:4326, what the marker finder and the phone app write) or another UTM zone
  are now converted into the model's grid, so their checkpoints are measured instead of reading "unknown".
- Fixed: a build opened from Results was first treated as Approximate instead of Surveyed, so Measure gave the
  photo-GPS accuracy note for a surveyed model.
- The report is only as good as the surveyed points, and sideways error can't beat the model's point spacing. Tried
  only on a made-up site, not a real build.
