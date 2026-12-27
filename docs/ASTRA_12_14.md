# Astra 12 to 14 (code for pack 08 parts 1 and 2): what we used

Astra's three overlays were written against main `5b52937`. By the time they came back, our own pack 08 work was built and
green on `experimental/dronelink` (planner PR 78, phone PR 79; deviations in docs/PACK08.md), covering most of 12 and 13 and
all of 14B. All three were reviewed file by file.

## Taken

- **14A, phone field builder shapes:** Corridor (draw or import one KML line), Spiral and partial orbits, Panorama (eight
  photos 45° apart at a set tilt) and Face a point. Every shape becomes ordinary editable spots that go through the normal
  field builder, file writer and mission review; nothing new flies or skips a lock. Planner obstacle overrides now show in
  the phone's review as "Planning exception" warnings that grant nothing. Zone names show as AR labels (approximate centre,
  height unknown). Files: core FieldShapes.kt, FieldMission.kt, Mission.kt, MissionExtras.kt, app FieldShapeTools.kt,
  FieldBuilderSheet.kt, tests FieldShapesTest.kt, DronelinkFeaturesTest.kt.

## Not taken, and why

- **12, LAS/LAZ ground models:** needs the `laz-perf` WebAssembly package (Apache 2.0), a content-policy change and a worker
  thread. Our GeoTIFF loader covers lidar exports today; worth a separate change if Vermin needs LAZ directly.
- **12, `resume.fromIndex` in the file:** a format change. Our Start from spot in the planner is display only; the phone
  keeps its own progress.
- **12 and 13, Wi-Fi match code and consent step:** changes docs/MISSION_TRANSFER.md on both sides. The link's 128-bit token
  and the file's SHA-256 already stop a wrong or changed file; a short match code can come with the next transfer change.
- **12, per-shape live estimates and the 558 px code:** overlap our restyle of the same panels (PR 78); kept ours.
- **13, scanner, library and received-mission screens:** overlap our PR 79. Our ground-only check already refuses stale state
  reports; Astra's also refuses a disconnected drone, which would block scanning at a desk with no drone on, so not taken.
- **14B, battery split refinements:** the same ideas (way home in each part, cut at line, lap or shape ends) were built in
  PR 78 from Astra 11.
