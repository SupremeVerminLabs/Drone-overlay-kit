# DroneSurvey Planner 0.10.2

Fixes only.

- **Pile volume in the Flight studio was too big on older lidar.** The volume used the lidar surface with the tree growth allowance added (0.5 m a year since the lidar was flown, on anything over 2 m), so a 5 m pile on 2015 lidar was measured as if it were 10.5 m tall. It now measures the surface the lidar saw. Clearance checks still use the growth allowance.
- **360 panorama:** a photo that can't be read (for example the card was pulled out while reading) is now skipped instead of leaving the page stuck on "Reading photos…".
- **360 panorama:** when no photos overlap, the report says so instead of "overlaps agree to NaN°".
- **360 viewer** frees its graphics when you leave it, so opening many panoramas can't blank the Models point viewer.
- **Flight studio** stops its line-of-sight search when you close it.
