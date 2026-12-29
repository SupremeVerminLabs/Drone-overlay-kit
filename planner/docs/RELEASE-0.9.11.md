# DroneSurvey Planner 0.9.11

- **Rolling shutter correction:** model builds now undo the slight skew in photos taken while the drone moves. These drones' cameras read each photo out line by line; the Air 2 takes 27 ms, about 6 inches of movement at 13 mph. It's on by default under File › Models › 2 Scale and outputs, using OpenDroneMap's own readout list.
- The Mini 2 isn't in OpenDroneMap's list, so for Mini 2 photos correction stays off until you enter a readout you measured (the page says so). A measured value applies to every photo in the build.
- Not checked on a real build yet: how much this improves an Air 2 model, and the Mini 2's real readout.
