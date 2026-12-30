# DroneSurvey Planner 0.11.11

- **Lidar heights in feet.** A lidar ground model or point cloud whose heights are in feet or US survey feet (for example NAVD88 height (ftUS)) now reads in metres. Before, every height in such a file came out about 3.3 times too big. A UTM grid in feet gets a plain message, and heights outside -1000 to 10,000 m count as no data.
- **QR codes on older phones.** A phone app from build 831 or older can't read the QR codes from planner 0.11.9 on: it counts them as codes that didn't read cleanly. Update the phone app (phones on builds 759 to 831 need one uninstall first, because the signing key changed).
