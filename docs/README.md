# Docs index

Every page in `docs/`, one line each. Pictures live in `docs/images/`.

## Pilot guides

- [DJI_APP_KEY.md](DJI_APP_KEY.md): how to get the free DJI app key the app needs before it can talk to a drone.
- [PREFLIGHT.md](PREFLIGHT.md): flight weather, airspace, the checklist, the flight log and crash reports, all of which only show information and never block take-off.
- [SENSOR_CHECK.md](SENSOR_CHECK.md): what the drone's sensors report, how calibration works, and the gimbal check, as advice only.
- [AUTO_STICKS.md](AUTO_STICKS.md): how automated sticks move the drone, with its warnings, holds and lockouts (pre-alpha, never flown).
- [COMPANION.md](COMPANION.md): using a second phone to watch the flight, run the camera, drop pins and suggest moves.
- [MISSION_TRANSFER.md](MISSION_TRANSFER.md): sending a mission from the Windows planner to the phone by QR code or Wi-Fi.
- [FLIGHT_IMPORT.md](FLIGHT_IMPORT.md): saving a flight's track on the phone and opening it in the planner to compare real link signal with the estimate.
- [PHONE_MAP.md](PHONE_MAP.md): turning a model's overhead picture into an offline map the phone shows under the drone.
- [OBSTACLE_HEIGHTS.md](OBSTACLE_HEIGHTS.md): how the planner flies a set clearance above treetops, roofs and towers using lidar, and what it can't see.
- [POWER_LINES.md](POWER_LINES.md): how the planner finds power line crossings and lets the pilot choose to fly over or under each one.
- [SYNTHETIC_VIEW.md](SYNTHETIC_VIEW.md): the fog view, which draws the ground, wires and route from map data over the live video.
- [WOODLANDS.md](WOODLANDS.md): building models from photos and reviewing terrain in the planner and on the phone, after the flight.
- [SIGNING.md](SIGNING.md): why an app update can say "conflict", and how the signing key is now kept the same between builds.

## Test plans

- [FLIGHT_TESTS.md](FLIGHT_TESTS.md): the checks to do in order with a real drone, since nothing has flown yet.
- [ACCEPTANCE.md](ACCEPTANCE.md): where each of pack 02's 23 acceptance tests stands, and which still need a real drone.

## Developer notes

- [MISSION_FORMAT.md](MISSION_FORMAT.md): the `.dsmission` file format, the contract between the planner and the app.
- [REVIEW_PACKAGE.md](REVIEW_PACKAGE.md): the `.dsreview` zip format the planner makes and the phone opens.
- [SDK_CHECK.md](SDK_CHECK.md): a review of every DJI Mobile SDK 4.18 call in the app against the SDK the build uses.
- [DRONELINK_PARITY.md](DRONELINK_PARITY.md): feature by feature, what the app and planner have, partly have or lack next to Dronelink.
- [PACK07.md](PACK07.md): where the pack 07 redesign (flight screen, missions, menu, planner) differs from Astra's frames, and why.
- [PACK08.md](PACK08.md): where the pack 08 screens (transfer, library, resume, shapes, zones) differ from Astra's frames, and why.
- [COMPANION_PACK08.md](COMPANION_PACK08.md): where the second phone's pack 08 screens differ from Astra's frames, and why.
- [ASTRA_09.md](ASTRA_09.md): what was taken from Astra's QR transfer code, and why our own version was kept.
- [ASTRA_11.md](ASTRA_11.md): what was taken from Astra's battery split and resume code.
- [ASTRA_12_14.md](ASTRA_12_14.md): what was taken from Astra's code for pack 08 parts 1 and 2.
