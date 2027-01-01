# Close-up route from a rough model

File › Models › View › **Close-up route** turns a point model into a route round one structure, for photos from close by.

1. Open a build (or a LAS, LAZ or PLY file with a UTM map reference). A model with only a local scale has no place on the map and is refused.
2. Measure › **Area**: click round the structure, with a little ground round it, and press Finish.
3. Pick the distance (49 to 131 ft, starts at 66 ft) and press **Make the route**. It goes into the open mission as an ordinary path.
4. Set the takeoff, look at the checks, save, and open the file on the phone.

## How it works (`src/core/closeup.ts`)

- **The structure** is what stands more than 5 ft above the lowest ground inside the outline. The route goes round its convex hull, so it never
  dips into a courtyard or between wings. The view's Hide below and Hide above sliders leave stray points out of the structure.
- **Rings:** the first is above the structure by half the distance, looking down at its middle. The next ones go down its sides, camera level, from
  the top to 20 ft above its ground. Each ring ends where it began, so the drop to the next is straight down.
- **Distance:** the straight lines between spots stay at the chosen distance too, corners included. It is never under 49 ft (15 m): the app lets a leg
  drift 16 ft before it cancels, and the drone's GPS and the model's own placement add to that.
- **What's beside the route:** any model point within 33 ft sideways of a ring and higher than 16 ft below it counts as in the way. The top ring is
  raised over such things; a lower ring is left out, with every ring under it. Over 400 ft, no route is made.
- **Gaps:** when the model has no points beside any part of the ring, no route is made, because what stands there is unknown.
- **Slopes:** rings are level. Ground heights (the planner's own source) take the slope out of each spot's height above the ground, so the mission has to use heights
  above the ground, and the route isn't made until those heights are loaded.

## What it can't know

- Wires, thin branches and anything newer than the photos aren't in the model.
- Heights are measured from the lowest model points inside the outline. If the outline takes in no ground, the structure looks shorter than it is and trees beside it look
  lower too. Compare the height the planner says with the real one.
- A model placed by the photos' GPS can sit several feet off, sideways and in height. Ground control helps.

## Flying it

The phone opens the mission as a guided route: fly it by hand to the shown spots, or with automated sticks (docs/AUTO_STICKS.md), one reviewed
run at a time, on the demo drone, in DJI's simulator or, since Dec 31, on a real drone in the air (untested in real flight). Don't count on the drone
braking for obstacles by itself.
