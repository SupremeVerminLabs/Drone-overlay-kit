# Model quality check

After a build, File › Models › Build › Results shows a verdict for each version, read from the report OpenDroneMap
writes for every build. The code is `src/core/models/quality.ts`.

## Where the numbers come from

NodeODM puts the `odm_report` folder in every `all.zip`, and the planner unpacks it into `results/rev-N/odm_report/`.
Two files there matter:

- `stats.json`: machine-readable. OpenSfM's statistics (`opensfm/stats.py`) plus what ODM's `odm_report` stage adds
  (`odm_processing_statistics.average_gsd` in cm per pixel, `point_cloud_statistics` from `pdal info`). This is what the
  planner reads.
- `report.pdf`: the same numbers drawn as a PDF for people. Not read.

A build run with `--skip-report` has no `stats.json`; the check then says so and judges nothing. Any number missing from
an older ODM version shows as unknown, never guessed.

## What each line means and how far to trust it

| Line | Field | Trust |
|---|---|---|
| Detail | `odm_processing_statistics.average_gsd` | Reliable estimate from flight height and lens. Missing without photo GPS. |
| Photos used | `reconstruction_statistics.reconstructed_shots_count` / `initial_shots_count`, `components` | Exact counts. More than one component means the model came out in pieces. |
| Alignment | `reprojection_error_pixels`, `average_track_length` | Says the photos agree with each other. It doesn't say the model is in the right place or the right size. |
| Fit to photo GPS | `gps_errors.average_error` | How far cameras ended up from their GPS tags. Drone GPS wanders a few metres, so this is a sanity check, not accuracy. |
| Ground markers | `gcp_errors.average_error`, `ce90`, `le90` | Error at the markers used for control. They shaped the model, so this always flatters it. Checkpoints kept out of the build (Scale step) are the honest number. |
| Shape accuracy (estimate) | `3d_errors.ce90`, `le90` | OpenSfM's own estimate of relative accuracy from the alignment. Not checked against the ground; shown, not graded. |

Per-marker residuals are in OpenSfM's `stats/ground_control_points.json`, which isn't in the download, so only the
totals are shown.

## Limits (rules of thumb, not a standard)

Tuned for Mini 2 / Air 2 class drones:

- Detail: good at 3 cm per pixel or finer, usable to 8 cm, poor above.
- Photos used: good at 95% or more, usable from 80%, poor below 80% or in more than one piece.
- Alignment: good under 1.5 px with points seen in 3 or more photos; usable to 3 px and 2.5 photos.
- GPS fit: good to 5 m, usable to 10 m.
- Markers: good to 5 cm, usable to 15 cm.

The overall verdict is the worst graded line. "Good enough for" comes from the detail (cracks at 1.5 cm or finer,
counting and condition checks to 3 cm, site layout and stockpiles to 8 cm, an overview beyond) and from what sets the
scale (markers, photo GPS or nothing).

Nothing here has been compared against a real build of the user's yet: the thresholds should be revisited once one is.
