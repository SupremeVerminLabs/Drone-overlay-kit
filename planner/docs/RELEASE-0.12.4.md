# DroneSurvey Planner 0.12.4

- **3D houses with real roof shapes, free.** Houses in the 3D view now get gabled, hip, pyramid or lean-to roofs instead of
  flat-topped boxes. The shape comes from OpenStreetMap's roof tags where a mapper added them; otherwise it's fitted to the
  USGS lidar heights over the house (US, where lidar has been flown); otherwise a small house gets a 30 degree gable and
  anything else stays flat. With the aerial photo on, the photo lies on the roof slopes. No Google key needed.
- Line of sight, clearance colours, tree heights and route checks still use each building's highest point (its ridge), so
  a sloped roof never makes a building count as lower than it is.
- Walls keep their clearance colours, and there are no wall pictures: free data has no photos of walls. For houses that look
  exactly like Google Earth, the Google 3D choice (your own key, added in 0.12.1) is still the way.
