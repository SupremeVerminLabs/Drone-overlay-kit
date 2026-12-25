# DroneSurvey Planner 0.3.1

## Safe start

- New setting under Mission settings: **Climb straight up first (safe start)**, on by default at 50 m (164 ft). Before the
  first leg the drone climbs straight up over the takeoff to that height (or the first spot's height if that's higher),
  then moves toward the first spot. Plain spots on the way out stay at least that high. This keeps a launch from a clearing
  among trees from climbing at an angle into them.
- In the saved file the climb is spot 1, straight above the takeoff, with no actions (see docs/MISSION_FORMAT.md,
  `settings.safeStartM`). Older files open with the safe start on.
- The time estimate and the route playback now follow how the drone app flies a leg: climb first, then across; across
  first, then down.

## Not verified

Nothing here has flown. Check the first safe start with the drone in sight and your hands on the sticks.
