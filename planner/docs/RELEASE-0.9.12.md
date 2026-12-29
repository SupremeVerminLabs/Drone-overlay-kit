# DroneSurvey Planner 0.9.12

- **Quick look:** File › Models › 2 Scale and outputs › Detail has a new first choice, Quick look. It asks OpenDroneMap for a rough overhead picture and a thin point cloud only (its fast-orthophoto setting), which usually takes minutes instead of an hour, so you can check the photos for gaps and blur before a full build, or on a laptop before leaving the site. Don't measure on a quick look; build again with Low or higher for the model.
- **Overhead picture in Results:** each version in 3 Build › Results that has an overhead picture gets an Overhead picture button. It shows the picture north up, shrunk to at most 4096 pixels across, with Full size to look closer. Places nothing was stitched show dark red, so a hole inside the flown area stands out as a gap to fly again.
- Not tried on a real processor yet: whether OpenDroneMap's quick setting always returns the point cloud the planner needs to keep a version.
- **Rolling shutter correction:** model builds now undo the slight skew in photos taken while the drone moves. These drones' cameras read each photo out line by line; the Air 2 takes 27 ms, about 6 inches of movement at 13 mph. It's on by default under File › Models › 2 Scale and outputs, using OpenDroneMap's own readout list.
- The Mini 2 isn't in OpenDroneMap's list, so for Mini 2 photos correction stays off until you enter a readout you measured (the page says so). A measured value applies to every photo in the build.
- Not checked on a real build yet: how much this improves an Air 2 model, and the Mini 2's real readout.
