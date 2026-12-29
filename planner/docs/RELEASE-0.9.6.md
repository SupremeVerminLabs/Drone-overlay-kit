# DroneSurvey Planner 0.9.6

- **Model quality check:** after a model build, File › Models › Build › Results shows a plain verdict for the version in use (Good, Usable with care or Poor) and what it is good enough for, read from OpenDroneMap's own report. It covers ground detail per pixel, how many photos were used, how well the photos line up, how far the cameras sit from their GPS tags, and the error at your ground markers when you used them. Older versions have the same check under a Quality line. The View step repeats the one-line verdict.
- The limits are rules of thumb for small DJI drones, explained in docs/MODEL_QUALITY.md. Marker errors always look better than real accuracy: checkpoints kept out of the build remain the honest test.
- Nothing here has flown or been checked against a real build yet.
