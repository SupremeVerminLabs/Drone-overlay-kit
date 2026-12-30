# DroneSurvey

An Android flight app for the **DJI Mini 2** and **DJI Mavic Air 2**, made for a Samsung Galaxy S22+ with the DJI RC-N1 remote.

- **Fly:** live camera picture, take off, land, return home (each behind a hold-to-confirm), photo and video, gimbal tilt, and the
  usual numbers: height, distance from home, speed, battery, GPS, signal, flight time. You steer with the remote's sticks as normal.
- **Lidar map layers:** USGS 3DEP lidar hillshades (lit from all sides, from the north-west, coloured by height), slope, aspect,
  5 ft and 10 ft contours, and where 1 m lidar exists, over a street, USGS topo, USGS satellite or OpenTopoMap background.
- **Camera footprint on the map:** the patch of ground the camera sees, moving with the drone's position, height, heading and
  gimbal tilt, with a line to where the middle of the picture lands.
- **KML / KMZ pins:** points, lines and shapes from Google Earth, My Maps or CalTopo on the map, and points as **AR pins over the
  live video** (with ground heights from USGS lidar so pins sit at the right height).
- **Survey log:** every photo and every video start and stop taken from the app is logged on the phone with the drone's position and heights, the camera's heading and tilt, where the middle of the picture meets the ground, GPS level and the drone's file name. Menu › Survey log lists them and shares the log as CSV, KML or GeoJSON, or the photo positions for mapping programs (a WebODM / OpenDroneMap geo.txt, or a Metashape reference CSV, heights above sea level from the lidar ground). Never uploaded.
- **Flight gauges:** six small cards at the sides of the flying screen, each switched in Menu › Camera overlays › Flight gauges:
  battery needed to get home (DJI's own figure when the drone sends one, else a rough estimate with a spare), height above
  the lidar ground below with a 400 ft mark, the camera footprint's size and shape (level ground), the wind arrow from the
  drone's lean, front photo overlap while taking mapping photos, and a rangefinder card (like a Matrice's laser
  range) with the distance and ground height where the middle of the picture lands. All are the phone's estimates: they show nothing on the
  ground, and DJI's own low-battery return, fly zones, Remote ID and failsafes are untouched.
- **Field check after landing:** Menu › Survey records › Field check shows which parts of the planned area (the open
  mission's grid area or the guided scan's, else the outline round the day's photos) fewer than two sharp photos cover,
  as reshoot spots you can pin to My spots, and, on a tap, reads the drone's small photo previews and lists the photos
  that look blurred. Refused while flying; copies, changes or deletes nothing on the drone's card.
- **Inspection notes:** Menu › Tools › Inspection notes › Mark a problem freezes the video, you drag a box round the problem
  and type a short note. The box's middle is placed on the ground (as tap to locate) and pinned to My spots, and the newest
  survey photo is linked. Share report makes one HTML page (stills inside, opens offline, prints to PDF from a browser) with
  a map and each still, box, note, place and drone file.
- **Missions from the Windows planner:** open a saved `.dsmission` file, or **Missions › Scan from planner** and point the phone
  at the QR code in the planner's File › Send to phone window. The phone fetches the file over the local Wi-Fi, checks it
  is exactly the file the code describes, and opens it in the same review ([docs/MISSION_TRANSFER.md](docs/MISSION_TRANSFER.md)).
- **Synthetic view (fog view):** Menu › Camera overlays › Synthetic ground draws the ground (USGS terrain), the open
  mission's power lines, its route and home from map data in the camera's perspective, over the video or covering it, for
  when the picture shows nothing ([docs/SYNTHETIC_VIEW.md](docs/SYNTHETIC_VIEW.md)). Drawing only; never a substitute for line of sight.
- **Power line crossings:** a planner mission that crosses a power line lists each crossing in its review (over, under or
  not planned, with the clearance), and the synthetic view draws the line ([docs/POWER_LINES.md](docs/POWER_LINES.md)).
- **Demo mode:** a pretend drone that circles and answers Take off, Land (with the landing confirm), Return home and the stop buttons, so the map, footprint, AR pins and the whole flight flow can be tried with no aircraft. Sends nothing.
- **Switch with DJI Fly mid-flight:** the DJI Fly ⇄ button hands the remote to DJI Fly; come back from Recents and
  DroneSurvey takes it back for the AR pins and lidar map. Nothing is sent to the drone during a switch.
- **Before you fly:** a pre-flight checklist, flight weather with a go / no-go line, an FAA airspace check, FAA temporary flight
  restrictions on the map, and nearby manned aircraft from a free ADS-B feed (plus AirSense on the Air 2) (Menu › Flight).
  Advice only: none of it blocks or sends anything ([docs/PREFLIGHT.md](docs/PREFLIGHT.md)).
- **Flight log:** each flight and each battery's history, kept on the phone, with CSV, GPX and KML exports, and a detailed track (five points a second) saved as a CSV for Airdata.
- **Tap to locate:** press and hold a spot on the live picture to pin it in My spots with its coordinates. The pin's note and the
  message say how far off it is likely to be (from GPS, compass, tilt and height errors); it follows USGS ground heights where
  they're loaded, and otherwise assumes level ground and says so. Reads the drone's state only; nothing is sent to the drone.
- **Photos by distance (hand-flown mapping):** on a "Scan an area" mission's route, the camera button on the route bar
  switches to flying the lines by hand while the app takes one photo every few feet and shows the line to follow, which way
  to steer and how fast to fly. The app only asks the camera for single photos; it never moves the drone.
- **Full survey mode:** Menu › Tools › Full survey mode gathers every survey tool in one place (from the owner's
  FieldSurveyCamera app). Its Job tab saves a project, job number, surveyor and organisation with each capture and numbers
  photos P-001, P-002... per project; its Tags tab sticks field tags (roof, crack, your own) on the next photos and videos;
  its Places tab writes places as decimal, DMS, DDM, UTM, MGRS / USNG or Maidenhead. Survey records searches by number,
  tag or file name ("tag:roof P-012"), and the CSV, KML and GeoJSON exports carry the number, job and tags.
  **Measure on picture** freezes the live picture and measures on it: an upright thing's height (tap its foot, then its
  top), a ground distance (two taps), or a **two-view fix** (tap a thing, fly round it, tap it again: the two lines of
  sight cross where it is, with a 95% circle and its height above take-off). Results can be pinned in My spots.
  Its **Guide** tab guides to a spot in My spots or **repeats a logged photo**: a card on the flying screen says how far,
  which way to turn, and how much to climb, yaw and tilt to match the old photo, with its preview once the field check
  has read it. Guidance only; you fly.
  **Ground control points**: stand on each printed marker while the phone's GPS averages, and share the points as
  tools/gcp's points.txt (with USGS ground heights). The **Nav calculator** gives distance, bearing, back bearing and
  slope between the drone, the phone and your spots, and pins a point a bearing and distance away.
  **Sites** gather a place's photos over several visits with notes and, for a mine, the mine site form (opening,
  condition, direction, size, hazards, access). **Survey PDF** makes a report on the phone: a cover with the job and a plan
  of the photo spots, an index, two photo sheets to a page (with the field check's saved previews) and a page per site.
  **Night colours** turn the app red on black, and **Flight tests** walks through docs/FLIGHT_TESTS.md (built into the
  app) with Pass, Fail or Skip and a note for each check, shared as a Markdown report.
- **Small touches:** an arrow pointing home in the bottom strip, a green Home pin on the video where the drone took off, Re-center on drone after dragging the map, a flash when a photo is taken, and back needs two presses while flying.

## Why DJI Mobile SDK 4.18

DJI's Mobile SDK v5 only supports newer aircraft (Mini 3 / 3 Pro / 4 Pro, Mavic 3 Enterprise, M30, M300/M350 and so on). The
Mini 2 and Mavic Air 2 are supported by **Mobile SDK v4**, whose last version is 4.18 (Mini 2 support arrived in 4.16).

Limits DJI lists for the Mini 2 in SDK 4.16+: no panorama mode, no DJI Assistant 2 simulator (the built-in simulator works),
gimbal angle may not be reported (the app then uses the last tilt it asked for), and DJI's fly-zone messages there are unconfirmed.
DJI's geofencing is still enforced by the drone itself.

## Safety design

- Flight commands (take off, land, confirm landing, return home, stop return home, simulator) are only sent after you **hold** a
  confirm button for a second. Nothing is sent automatically, and the app never uses DJI waypoint missions. Virtual sticks are used only by Automated sticks, behind its own review, holds and STOP (docs/AUTO_STICKS.md).
- Return home is always offered while flying. The remote's pause and RTH buttons keep working whatever the app does.
- DJI fly-zone limits are never switched off, not even in the simulator. Menu › Fly zones shows DJI's zones on the map, pops up DJI's warnings for an "I understand", and unlocks authorization zones only when the pilot asks, signed in on DJI's own page.
- Warnings for battery, GPS, home point, radio link, height over 400 ft and distance.

## Getting the APK

Every merge to `main` builds a debug APK on GitHub Actions. Once that commit passes the full emulator test suite, the APK goes on the
[latest release](https://github.com/SupremeVerminLabs/Drone-overlay-kit/releases/tag/latest) as `DroneSurvey-latest.apk`
(on the repo's front page it's under **Releases** on the right, or below the files on a phone; open **Assets** to see the APK).
The repo is public, so no sign-in is needed to download.
Until the optional signing-key secret is set (see docs/DJI_APP_KEY.md), each build has its own throwaway signing key, so uninstall the old build before installing a newer one.

The app needs a free **DJI app key** to talk to the drone: see [docs/DJI_APP_KEY.md](docs/DJI_APP_KEY.md).
What needs testing on a real drone: [docs/FLIGHT_TESTS.md](docs/FLIGHT_TESTS.md).

## Code layout

- `core/` pure Kotlin, unit-tested: camera field of view and ground footprint, AR projection, KML/KMZ reader, map layer
  addresses, flight safety rules, demo flight, mission files and the planner's QR transfer (`MissionTransfer.kt`).
- `app/` Android: `drone/DjiDrone.kt` is the only file that talks to DJI; `ui/` is the Compose screen and MapLibre map.

Map layers reuse the USGS 3DEP drawing styles from Field Survey Camera and US Lidar Map.

## Extra tools

- Field Atlas (source in `lab/`): a terrain analysis tool for spotting old sites. Open it from the planner with File > Field Atlas.
- `tools/camera/` camera calibration from checkerboard photos (`pip install -r requirements.txt`).
- `tools/gcp/` finds printed ground markers in survey photos and writes the `gcp_list.txt` for Models' surveyed scale ([tools/gcp/README.md](tools/gcp/README.md)).
- `tools/video/` turns a survey video pass into mapping photos with their positions ([tools/video/README.md](tools/video/README.md)).
