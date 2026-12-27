# DroneSurvey Planner 0.7.0-beta.1

- **Models (File › Models…):** turn a folder of drone photos into a 3D point model on your PC. The planner reads each photo's camera, time and position, flags duplicates and blurry shots (you can put them back), and sends the job to an OpenDroneMap processing node you run on this PC (it says plainly when none is found, with the steps to start one). The previous result is kept until a new one checks out.
- **Look at it:** your own 3D point view (turn, move, zoom, colour by photo or height, clip by height). Holes stay holes; nothing is filled in.
- **Ground:** load a lidar ground file (GeoTIFF or classified LAS/LAZ), confirm it lines up, then swipe between the model and the ground or compare them from the same angle. Places with no ground data are marked.
- **Save:** a picture, a turnable GLB model, the analysis files with a record of where they came from, and a small review copy for the phone (DroneSurvey › Missions › Models).
- Test build of Astra pack 08 part 4, phase 1. Not merged into main. Post-processing only: nothing here plans or flies a route.
