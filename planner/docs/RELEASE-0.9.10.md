# DroneSurvey Planner 0.9.10

- **Quick look:** File › Models › 2 Scale and outputs › Detail has a new first choice, Quick look. It asks OpenDroneMap for a rough overhead picture and a thin point cloud only (its fast-orthophoto setting), which usually takes minutes instead of an hour, so you can check the photos for gaps and blur before a full build, or on a laptop before leaving the site. Don't measure on a quick look; build again with Low or higher for the model.
- **Overhead picture in Results:** each version in 3 Build › Results that has an overhead picture gets an Overhead picture button. It shows the picture north up, shrunk to at most 4096 pixels across, with Full size to look closer. Places nothing was stitched show dark red, so a hole inside the flown area stands out as a gap to fly again.
- Not tried on a real processor yet: whether OpenDroneMap's quick setting always returns the point cloud the planner needs to keep a version.
