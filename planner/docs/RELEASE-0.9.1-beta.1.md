# DroneSurvey Planner 0.9.1-beta.1

- **Unknown ground under an obstacle:** when the ground height under a power line, tower or building isn't known, the route check now always flags it (its top could be higher than it looks), instead of quietly placing it at the takeoff's ground level. Check it and override, or move the path.
- **Flying over a power line:** if the ground height isn't known everywhere along the crossing, the over plan is refused, because the 400 ft limit can't be checked there.
- **Lidar with gaps** near a crossing can still raise a line's top, but no longer marks the top as known.
- Slightly larger buttons and notes, easier to hit and read on a bright screen.
- Test build, not merged into main. Nothing here has flown.
