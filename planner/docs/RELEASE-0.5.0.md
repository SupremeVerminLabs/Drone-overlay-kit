# DroneSurvey Planner 0.5.0

- **Send to phone without Wi-Fi:** the window now puts a small mission in one QR code, or a bigger one in a series of codes that cycle (code n of N, with Pause and Slower). The same-Wi-Fi link and Save file are still there, and the window says which it picked and why.
- **More shapes (More menu):** spiral, multi-lap and partial orbits; corridor scans along a line (or from a KML line); 360° and 180° panoramas; inspection spots with several photos each; round facades for towers and tanks; oblique (tilted) area grids.
- **Points of interest:** a pin that path spots, orbits and inspection spots can face.
- **Your own zones:** no-fly and keep-in outlines or circles, checked like known obstacles. Planning checks only: the drone doesn't know about them.
- **Split by battery:** cut a mission into parts that each fit one battery, coloured on the map and profile.
- **File › Load ground model:** use a lidar GeoTIFF for ground heights where it covers.
- **Send to phone over Wi-Fi:** the QR code can also hold a one-time link that the phone downloads from the PC on the same network.
- The .dsmission format gained optional fields only (docs/MISSION_FORMAT.md).
