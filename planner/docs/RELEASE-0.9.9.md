# DroneSurvey Planner 0.9.9

- **Download terrain and lidar for an area:** every place that loads ground or lidar data now has a Download button
  beside it: Mission tab › Ground model (and File › Download ground heights…), and in File › Models the ground step
  and the point cloud buttons. It lists files for the mission or model area with each file's size, downloads the one
  you pick, and opens it as if you had loaded it yourself.
- Sources, all free with no sign-up: USGS ground heights cut to the area (bare earth, 1 m where USGS has lidar, US
  only), USGS lidar point cloud tiles (LAZ, often hundreds of MB), and Copernicus 30 m heights worldwide (tree and
  roof tops, not bare earth).
- Downloads are saved on the PC and listed first next time, so they open with no internet. Delete removes one.
- Not yet tried against the live USGS and Copernicus servers (the test machine can't reach them).
