# DroneSurvey Planner 0.12.0

- **DJI Fly waypoints (untested).** Export › DJI Fly waypoints saves a mission DJI Fly can load, for the DJI drones no third-party app can fly: Mini 4 Pro, Mini 5 Pro, Air 3 and 3S, Mavic 3 / 3 Classic / 3 Pro and Mavic 4 Pro. Pick the drone, read what the file can't carry, then save. DJI Fly has no import, so the file replaces a 2-spot mission you make in DJI Fly first; the steps are in docs/INTEROP.md.
- **What it can't do.** DJI Fly flies it as a plain waypoint route: heights are fixed above the takeoff point (no terrain follow, so take off from the planned spot), one speed, a stop at every spot, and none of this planner's safety checks (power line bypass, keep-out zones, obstacle warnings). Spots over 120 m and photos closer together than the drone can manage are flagged.
- **Big missions.** Over DJI Fly's 200-spot limit, the export is a .zip of numbered parts, each starting where the last one ended.
- **Untested.** DJI publishes no format for DJI Fly. The file follows what other people have read out of DJI Fly's own files, and nobody has loaded one from this planner yet. The Mini 4K and Mini 2 SE are refused: DJI Fly has no waypoints on them.
