# DroneSurvey Planner 0.11.1

- **Contour lines:** File › Models › 7 Export has a new Contour lines card. Pick the surface (the top surface with roofs and trees, the points marked as ground, or the ground loaded in step 5), an interval (1, 2, 5 or 10 ft, or 0.25 to 5 m) and how much smoothing, then press Draw lines to see them over a height shading. Every fifth line is an index line.
- **Save DXF** writes the lines for CAD and QGIS (layers CONTOUR and CONTOUR_INDEX, each line at its height). For a model placed on the map, x and y are easting and northing on its UTM grid, in metres, and heights are in metres. The file starts with notes saying which surface, grid and height reference it used.
- **Save KML** writes the same lines for Google Earth, each named by its height in feet or metres.
- Lines stop at gaps in the model; nothing is filled in across a hole. A model scaled from photo GPS can be several feet off in height, so build with ground control for heights you'll design on.
- Tried on a made-up yard only, not on a real model.
