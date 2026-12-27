# DroneSurvey Planner 0.6.0

- **Heights above obstacles (Mission settings › Height measured from › Above obstacles):** every spot flies a clearance (33 ft by default) above the tallest treetop, roof or tower within 33 ft of the route, from USGS 3DEP lidar, with a growth allowance for the lidar's age. Spots are added inside legs where the trees rise.
- **Two lidar sources:** height-above-ground tiles, with the USGS lidar point clouds filling any gaps. Each source is shown with its year and age.
- **Unknown is never clear:** where no lidar exists, the plan can't be saved until you set an assumed obstacle height or measure from the ground instead.
- **Camera check:** plan a circle of straight-down photos, fly it, then Add camera check photos. Where the photos show something taller than the lidar, heights are raised. Nothing is ever lowered.
- Thin wires, bare dead snags and anything built or grown since the lidar can be missed. Watch the drone.
- The .dsmission format gained optional fields only (docs/MISSION_FORMAT.md, "Above-obstacles heights").
