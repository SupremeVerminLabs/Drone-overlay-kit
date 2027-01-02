# DroneSurvey: a free mapping and mission app for DJI Mavic Air 2, Mini 2, Air 2S, Mini SE and Mavic 2 drones

DroneSurvey is a free Android flight app for the **DJI Mavic Air 2** and **DJI Mini 2**, now also the **DJI Air 2S**,
**DJI Mini SE** and **DJI Mavic 2 Pro / Zoom** (see [Supported drones](#supported-drones)), with a free **Windows mission
planner** beside it. Plan grid missions, waypoint routes, orbits, corridors and facade scans on the PC, send them to the
phone with a QR code, and fly survey and photogrammetry jobs with lidar maps, AR pins, survey logs and pre-flight checks.
Then turn the photos into 3D models, overhead pictures, contours and volumes on your own PC.

It costs nothing, has no subscription, no account and no "pro" tier. It's open source under the MIT licence.

![The DroneSurvey camera view in demo mode: an unobstructed picture with Land and Return home, the map inset and the camera controls at the edges, and status and flight numbers along the top and bottom](docs/images/phone-flight-screen.jpg)

## Why it exists

Plenty of drone mission software starts out affordable and then changes: prices go up, "lifetime" plans stop being
supported, and basic things like flying a grid get moved behind a commercial licence. DroneSurvey was made so that flying
a basic mission is never locked behind a plan. The goal is an app where you're only ever limited by your drone's
hardware, not by the software, and where the gaps between a consumer Mavic and an enterprise drone are closed wherever
software can close them.

It's free for anyone who wants to use it.

## Project status: read this before you fly

- **Nothing here has flown on a real drone yet.** Everything is built and tested in demo mode, in automated emulator tests
  and on made-up planner sites. [docs/FLIGHT_TESTS.md](docs/FLIGHT_TESTS.md) lists every check that still needs a real
  Mavic Air 2 or Mini 2, and the app can walk you through them (Full survey mode › Flight tests). The Air 2S, Mini SE and
  Mavic 2 Pro / Zoom are newer still: they use DJI's published figures and haven't been connected to the app at all yet.
- **Automated flight features are off by default** and pre-alpha: Automated sticks, on-screen sticks, Return along my
  path and second-phone sticks and moves fly a real drone once turned on, but haven't been flight tested yet. Keep your thumbs
  near the sticks: any stick movement, pause or STOP hands control back at once ([docs/AUTO_STICKS.md](docs/AUTO_STICKS.md)).
- Warnings, estimates and checks in the app and planner are advice, not guarantees. Keep the drone in sight, keep DJI Fly
  installed as a backup, and follow your local drone rules (in the US, the FAA's).
- This is an independent project. It isn't made, endorsed or supported by DJI.

## Supported drones

All of these use DJI Mobile SDK 4.18 and the same app. The camera footprint, photo detail (GSD), wind and battery figures,
gimbal range and obstacle sensors follow DJI's published specs for each one. Anything a drone doesn't have is hidden or
says so, never shown as working. In demo mode, Camera settings › More shows any of these drones' camera settings.

| Drone | Camera the app plans with | Obstacle sensors shown | Notes |
|-------|---------------------------|------------------------|-------|
| DJI Mavic Air 2 | 1/2" 48 MP sensor, 12 MP photos, 84° | front, back, down | the main test drone; AirSense planes |
| DJI Mini 2 | 1/2.3" 12 MP, 83° | down only | the Mini 2's SDK limits are listed below |
| DJI Air 2S | 1" 20 MP, 22 mm, 88°, 3:2 photos | front, back, down (its upward sensor isn't shown) | AirSense planes; video up to 5.4K (no zoom in 5.4K); DJI's SDK gives apps no fly-zone data for it, so the fly-zone panel says so (the drone's own geofencing still works) |
| DJI Mini SE | 1/2.3" 12 MP, 83° | down only (no obstacle avoidance) | Wi-Fi link, so no OcuSync signal figures; video up to 2.7K |
| DJI Mavic 2 Pro | 1" 20 MP Hasselblad, 28 mm, 77°, 3:2 photos | front, back, down (sides only work in DJI's Tripod and ActiveTrack) | gimbal up to +30° |
| DJI Mavic 2 Zoom | 1/2.3" 12 MP, 24-48 mm | as the Mavic 2 Pro | footprint drawn at 24 mm; the app doesn't drive the optical zoom |
| DJI Phantom 4 Pro V2 | 1" 20 MP, mechanical shutter, 24 mm, 84°, 3:2 photos (4:3 and 16:9 too) | front and back to 30 m, down (side sensors only work in DJI's Beginner and Tripod modes) | standard remote only (DJI's SDK doesn't run on the screen remote); D-Log and C4K video; 10 m/s wind limit; the planner skips rolling shutter correction for its photos |

Not supported yet: the original Phantom 4 Pro and Phantom 4 Advanced, and Mini 3, Mini 3 Pro and Mini 4 Pro, which need DJI's newer SDK.
Mini 4K, Mini 2 SE, Air 3 / 3S, Mavic 3 and Mavic 4 can't be flown by any app other than DJI's own. For the Air 3 / 3S,
Mavic 3 / 4 Pro, Mini 4 Pro and Mini 5 Pro, the planner can export a DJI Fly waypoint file (untested; see below).

## Install

**Phone app (Android):**

1. On the phone, open the [DroneSurvey releases page](https://github.com/SupremeVerminLabs/DroneSurvey-releases/releases/latest)
   and download `DroneSurvey.apk` (no GitHub sign-in needed). The same build is also on this repo's
   [latest release](https://github.com/SupremeVerminLabs/Drone-overlay-kit/releases/tag/latest) as `DroneSurvey-latest.apk`.
2. Open the file and allow the install.
3. After that, **Menu › Settings › About › Check for updates** fetches and installs new builds. Apps such as Obtainium can follow the
   releases page too.

Published builds already include the DJI app key the drone needs. Building it yourself needs your own free key: see
[docs/DJI_APP_KEY.md](docs/DJI_APP_KEY.md).

If you installed a build numbered **759 to 831**, uninstall DroneSurvey once before installing a newer build (the signing
key changed on Dec 30, 2026). Uninstalling removes the app's settings, missions, survey records and logs from the phone,
so share or save anything you want to keep first. Updates install over each other again after that
([docs/SIGNING.md](docs/SIGNING.md)).

**Planner (Windows):** download `DroneSurvey-Planner-Setup-<version>.exe` from this repo's
[Releases](https://github.com/SupremeVerminLabs/Drone-overlay-kit/releases) (tags start with `planner-v`) and run it.
Windows SmartScreen may warn because the installer isn't signed: More info, then Run anyway. The planner can check for
and install its own updates.

**Try it without a drone:** Menu › Settings › Demo mode flies a pretend drone so you can try the map, missions, AR pins and the
whole flight flow. The pretend drone has a Mavic Air 2's limits (wind, gimbal tilt, battery time, AirSense). It sends nothing.

## Features

### Phone app: flying

- **Flight screen:** live camera picture, take off, land and return home (each behind a one-second hold), photo and
  video, gimbal tilt, zoom, camera settings, and height, distance, speed, climb, heading, battery, GPS, signal and flight
  time. You fly with the remote's sticks as normal.
- **Two views of one flight:** Camera puts the picture first with the map in the corner; Survey puts the map first with the live
  picture and the mission beside it ([picture](docs/images/phone-cockpit-survey.jpg)). One fixed Stop slot names what it stops
  ([picture](docs/images/phone-cockpit-stop.jpg)). What each control became: [docs/COCKPIT.md](docs/COCKPIT.md).
- **Menu in nine groups:** Missions, Layers, Camera, Safety, Inspect, Share, Aircraft, Records and Settings, in a drawer that
  leaves the picture and the flight buttons clear; it opens where you left it ([picture](docs/images/phone-menu-groups.jpg)).
- **First run (new installs only):** pick your drone or DEMO, tick each safety item on its own (stored with its version
  and time), pair the remote, and a short tour of the flying screen drawn from made-up numbers. Existing installs skip it.
- **Flight gauges:** battery needed to get home, height above the lidar ground with a 400 ft mark, camera footprint size,
  wind from the drone's lean and front photo overlap while mapping, each switched on or off.
- **Clear camera view:** outside a menu, messages, cards and gauges never cover more than half of the open picture
  between the flight buttons and the camera keys; optional ones (obstacle card, gauges, histogram) step aside first.
- **Rangefinder readout (like a Matrice's laser range):** a Range card gives the straight-line distance to where the
  centre cross lands, that ground's height above sea level and the likely error, from USGS lidar heights (or level ground
  without them). Hold the picture to pin the spot. A green **Home** pin also marks the take-off spot on the live video.

![Range card beside the centre cross: 386 ft to the ground in the middle of the picture, 807 ft above sea level, from USGS heights](docs/images/phone-rangefinder.jpg)

- **Practice without a drone:** three short exercises on a made-up site (where the saved ground heights end, when to
  head back with the real one-second Return home hold, and one-tap STOP on an automated move), then a review. Offered
  only while no drone is linked; nothing is sent anywhere. Menu › Missions › Full survey mode › Revisit ([docs/PRACTICE.md](docs/PRACTICE.md)).
- **Flight check:** watches the remote, link, position, video, gimbal and last photo on the ground and says what it saw,
  what failed and what it can't know; notes 30 s you fly by hand; and replays made-up data to practise on. Results stay on
  the phone and nothing is sent to the drone. Menu › Aircraft › Flight check ([docs/FLIGHT_CHECK.md](docs/FLIGHT_CHECK.md)).

  ![The ground check in demo mode: six tiles for remote sticks, link, position, video, gimbal and photo, each saying what was seen](docs/images/phone-flight-check.jpg)

- **How each drone has flown:** typical power, battery use and report gaps for each drone model, firmware and battery, from your own
  real flights, with how many flights each figure rests on. For reading only: it changes no limit. Menu › Records › Flight log, tap a
  drone ([docs/AIRCRAFT_HISTORY.md](docs/AIRCRAFT_HISTORY.md)).
- **Switch with DJI Fly mid-flight:** hand the remote to DJI Fly and come back, for the things only DJI Fly does.
- **Obstacle sensors in 3D:** what the drone's own sensors see, drawn round it as distances (Menu › Aircraft › Obstacle
  sensors).
- **Battery power:** live watts from the battery, a graph of the flight, and battery used per minute and per mile.
- **Large text and bright light:** the flight screen fits at Android's 200% font size, menu rows stay on one line (a
  long name ends in "…", hold it to read it whole), and Bright-sun and Night colours keep it readable in sun or in the dark.
- **Game controller:** camera buttons on a Bluetooth gamepad.
- **Every panel reads whole, no scrolling:** on a phone in landscape a panel's rows flow into two side-by-side columns;
  one that still doesn't fit gets a "1 OF 2 >" button in its title. Tabs stay on top. Checked on every build at the
  OnePlus Nord / Galaxy S20 FE size, normal and large text.

![Pre-flight checklist in two columns on a phone-sized screen, no scrolling](docs/images/phone-panels-fit.jpg)
- **Automated sticks and on-screen sticks (off by default, pre-alpha):** one reviewed move at a time to a scan spot, with
  a stick preview, a 5-second warning and a STOP button. Flies the demo drone, DJI's simulator or your real drone.
- **Automated flight at a top speed you pick:** legs, fly-through lines, Return along my path, on-screen sticks and second
  phone sticks fly up to your top speed (default 11 mph). The app sets no cap below the drone's own: the most is its Sport
  mode speed or DJI's 15 m/s (34 mph) virtual stick limit, whichever is lower, and the drone's flight mode limits it further.
  It's hardware limited, not software limited. The setting warns when the speed is more than the drone can stop inside its
  front obstacle sensors' range (17 mph on the Mavic Air 2), and that DJI turns the sensors off in Sport mode. "Slow for
  obstacles ahead" (off by default) slows it for what the front sensors see. There's no height floor: automated runs can fly
  as low as you plan them, and the 400 ft ceiling stays. STOP and your sticks always take over.
- **Plan for your drone:** pick the drone in the planner's top bar or the phone's mission builder (Mavic Air 2 by default;
  the phone picks the connected drone). Speeds go up to that drone's own top (34 mph on the Mavic Air 2, DJI's stick limit),
  and the plan's battery time and photo spacing follow it; both apps list its Normal mode speed, front sensor stop speed,
  wind limit and minutes per battery from one table that a test keeps the same in both. The planner warns when a plan is
  faster than the front sensors can stop for or needs Sport mode. Each leg flies at its planned speed or your Top speed,
  whichever is lower, and a mission opened with another drone connected says so.
- **Fluid flight through a plan:** waypoints with nothing to do are flown through without stopping, corners rounded and
  taken slower the sharper they turn, heights blended between waypoints. The drone stops only where a waypoint takes a photo,
  hovers, starts or stops video, or is set to "Stop here" in the planner, so one hold flies a whole stretch of the route.
  The planner's preview and its DJI Fly and WPML exports fly through the same waypoints.

![Demo drone on a OnePlus Nord sized screen flying through waypoint 2 without stopping: the bar says Spot 3 of 5, Flying through waypoint 2, 179 ft left, then hover 3 s and take a photo, with a Stop button](docs/images/phone-fluid-flying-through.jpg)

- **Smooth, Normal or Sport automated flight:** pick a feel and a Top speed on a slider. Legs climb, come down and turn on the
  way instead of stopping to climb first, reach 3,300 ft under one hold, and brake only at the spot. **Fight wind** (off by
  default) asks for more, up to the drone's most, to hold your speed over the ground in a headwind. Mission time estimates use
  your speed and feel, with about 8 s at each stop.

![Automated sticks panel on a OnePlus Nord sized screen: Smooth, Normal and Sport buttons with Sport picked (fastest starts, stops, turns and climbs), Top speed slider at 34 mph (15.0 m/s), stops within 207 ft, and the warning that DJI turns the obstacle sensors off in Sport mode](docs/images/phone-flight-feel.jpg)

![Automated sticks panel on a OnePlus Nord sized screen: Top speed for automated flight, 11 mph (5.0 m/s), stops within 43 ft, with Slower and Faster buttons, a line saying the most is 34 mph (Sport mode or DJI's virtual stick limit), a warning that DJI turns the obstacle sensors off in Sport mode, and the Slow for obstacles ahead switch](docs/images/phone-top-speed.jpg)
- **Return along my path (off by default, test):** a "return the way you came" option next to DJI's Return home, for
  tricky spots like under trees or round a building where a straight-line return home would hit something. The app keeps a
  breadcrumb trail of the flight and flies it back with virtual sticks, nose first, never lower than you flew plus 6 ft,
  slower at sharp turns and where you flew slowly. It's stick emulation, so it can't be perfect: touching the sticks, a weak
  link or GPS, too little battery for the rest, drifting 16 ft off the path or a front sensor seeing something within 16 ft
  (further at speed: the room it needs to stop) stops it and the drone hovers. Untested in real flight
  ([docs/AUTO_STICKS.md](docs/AUTO_STICKS.md#return-along-my-path-demo-and-dji-simulator-only-off-by-default)).

![Return along my path on the demo drone: the overlay says it is sending the return, turning to face the path with 817 ft to go, beside a large STOP button](docs/images/phone-return-along-path.jpg)

![Photos by distance: the line card shows line 1 of 6, the distance left and the speed to keep while the app takes the photos](docs/images/phone-photos-by-distance.jpg)

- **Flight instruments** (Astra's flagship cockpit, Camera overlays › Flight instruments, off by default): attitude and
  horizon from the aircraft's own roll and pitch, a heading tape, and speed and height (H) tapes, beside an obstacle ring
  that shows only what the drone's sensors report (the Mavic Air 2's front and back; "No sensing" on the Mini 2). A reading
  that is missing or stale is removed, never drawn as level flight or zero. Camera overlays › Amber colours turns on the
  dusk colours. Drawing only ([docs/COCKPIT.md](docs/COCKPIT.md)).
- **Return strip, warning sources and command feedback** (with Flight instruments on): the home battery card becomes a
  strip from 0 to 100 % with the battery needed to get home plus spare in amber, the spare in green and RETURN NOW in red;
  with no estimate it stays, empty, with the reason. Each warning in the list says where it comes from and how long it has
  shown, and TalkBack reads a warning once when it appears or gets worse. While a flight button still sends the same command,
  its second line says what became of it (Sent, Accepted, Refused, No answer, Not seen). Display only; STOP and the holds are unchanged
  ([docs/WARNINGS.md](docs/WARNINGS.md)).

![Return strip on the demo drone with Flight instruments on: the home card shows the battery needed to get home in amber, 65 % spare in green and a white mark at the charge](docs/images/phone-return-strip.jpg)

### Phone app: maps and AR

- **Lidar map layers:** USGS 3DEP lidar hillshades, slope, aspect and contours over street, USGS topo, USGS satellite or
  OpenTopoMap backgrounds.
- **Sharp satellite map (US):** free, public-domain USGS NAIP aerial photos (about 0.3 to 1 m per pixel) down to zoom 19,
  drawn at 512 px per tile for phone screens. The quicker USGS satellite tiles (sharp only to zoom 16) show underneath while the sharp photos load, and stay as a
  second choice.
- **Google satellite with your own key (optional):** Map layers › Satellite, Google: sharper and quicker than the free
  maps, worldwide, zoom 22. Paste your own Google Maps Platform key (billing set up, Map Tiles API on; Google gives 100,000
  map tiles free a month). Online only, never saved for offline. The free USGS map stays the default.
- **Camera footprint on the map:** the patch of ground the camera sees, following the drone and gimbal.
- **KML / KMZ pins** from Google Earth, My Maps or CalTopo on the map and as **AR pins over the live video**, at lidar
  ground height.
- **Synthetic (fog) view:** ground, power lines, route and home drawn in the camera's perspective for when the picture
  shows nothing ([docs/SYNTHETIC_VIEW.md](docs/SYNTHETIC_VIEW.md)).
- **Tap to locate:** press and hold a spot on the video to pin its coordinates, with how far off it's likely to be.
- **Measure on the picture:** height of an upright thing, a ground distance, and a two-view fix that finds a spot from
  two lines of sight.
- **Going offline:** save map areas and ground heights for places with no signal, and show a phone map (an overhead
  picture made in the planner) as a background.

### Phone app: missions

- **Missions from the planner** by QR code (no network needed for most missions), a series of codes, the same Wi-Fi, or a
  file, each checked against the planner's copy before it opens ([docs/MISSION_TRANSFER.md](docs/MISSION_TRANSFER.md)).
- **One-tap mission start, like a QuickShot:** with a mission open and its start within 3,300 ft, tap **Start mission** on
  the flight screen, check one card (distance to the start, the height it climbs to, speed, time and battery, with every
  warning folded in) and hold once. The drone takes off if it's on the ground, climbs straight up to the route's highest
  planned height, flies across to above the start, comes down onto it and flies the whole mission, taking each planned photo,
  with no more presses. STOP, a touch of the sticks, pause or return home ends it and the drone hovers. Not flown on a real
  drone yet ([docs/AUTO_STICKS.md](docs/AUTO_STICKS.md#one-tap-mission-start-jan-1)).
- **Start diagnostic:** the Start mission card keeps what the last hold and start did: whether the hold was accepted or
  cancelled (and why), what blocked it, DJI's answers, the countdown, whether the drone confirmed virtual sticks on or read
  them back off, and where the mission stands, plus a time-stamped timeline kept on the phone that can be copied without
  places or times of day. It only says you have the sticks when a read-back shows it. Demo-tested only
  ([docs/START_DIAGNOSTIC.md](docs/START_DIAGNOSTIC.md)).
- **Routes into the ground are refused:** if a mission goes below the ground, or within 3 ft of it, one-tap start and automated
  legs won't fly it, and the review says where. It only knows bare ground heights, not trees, buildings or wires
  ([docs/AUTO_STICKS.md](docs/AUTO_STICKS.md)).

![Flight screen on a OnePlus Nord sized screen with a mission open: a Start mission button above the readings says the start is 562 ft away and the run takes 2m 29s](docs/images/quick-start-button.jpg)

![Start mission card on the ground: Quick start demo, 562 ft to the start, climbs to 131 ft, Normal 11 mph, 2m 46s, about 13% of a battery, what it will do in one sentence, and a Hold to take off and start bar beside Review](docs/images/quick-start-card.jpg)

![Demo drone flying the mission after that one hold: the bar says Mission, spot 3 of 5, 2 of 5 done, with a red Stop button](docs/images/quick-start-flying.jpg)

- **New mission on the phone** and a review of every mission before flying: heights, parts per battery, power line
  crossings ([docs/POWER_LINES.md](docs/POWER_LINES.md)), zones and planning exceptions, and a progress record so a
  mission can pick up where it stopped.
- **Battery swap walkthrough and coverage review:** in a mission's review, **Battery swap** walks through return, landing,
  the swap, a check of the new pack (by the battery's serial number where the drone reports it, otherwise marked not
  verified), link, GPS, home point and the takeoff check, then shows where the run would restart, with up to three counted
  spots flown again for overlap. **Coverage review** shows counted spots, gaps and spots still to fly. It flies nothing: the
  last page uses the same Start from spot as the review ([docs/MISSIONS_GUI.md](docs/MISSIONS_GUI.md)).

![Battery swap walkthrough, page 5 of 5 on a made-up test mission: spot chips 7 to 11, restart at spot 8 with one counted spot flown again for overlap, new spots from 9, spot 4 stays incomplete, and a Guided route from spot 8 button](docs/images/phone-swap-resume.jpg)

![Coverage review on a made-up test mission: 7 of 12 spots counted, one gap at spot 4 with a Start from spot 4 button, and a note that counted spots are not checked against the photo files](docs/images/phone-coverage-review.jpg)
- **Photos by distance (hand-flown mapping):** fly a grid's lines yourself while the app takes a photo every few feet and
  shows the line, the steering and the speed. The app only triggers the camera; it never moves the drone.
- **Guide to a spot or repeat a photo:** turn, climb and tilt cues to get back to a pin or match an old photo.

### Phone app: survey and inspection

- **Survey log:** every photo and video logged with position, heights, camera aim and where the middle of the picture
  meets the ground. Export as CSV, KML or GeoJSON, or as a WebODM / OpenDroneMap geo.txt or Metashape reference CSV.
  Kept on the phone, never uploaded.
- **Full survey mode:** job number, surveyor and organisation on each capture, photo numbers per project, field tags,
  coordinates as decimal, DMS, UTM, MGRS / USNG or Maidenhead, searchable survey records, ground control points by GPS
  averaging, a nav calculator, multi-visit sites (including a mine site form) and a **survey PDF report** made on the
  phone.
- **Field check after landing:** which parts of the area fewer than two sharp photos cover, reshoot spots, and blurred
  photos found from the drone's previews.
- **Inspection notes:** freeze the video, box a problem, add a note, and share one offline HTML report.
- **People and vehicle spotting (like a Matrice's AI spotting):** turn on Camera overlays › Spot people and vehicles
  and the phone outlines people, vehicles and boats on the live video, about twice a second. It runs on the phone
  (EfficientDet-Lite0 with TensorFlow Lite), sends nothing anywhere and never moves the drone. Off by default. People
  far below are only a few pixels, so it finds them best from low and close.
- **Voice notes:** hold Note to record a spoken note pinned where the camera points, with text on Android 13 and newer.
- **Clip subtitles:** a video's height, speed, heading and tilt as a subtitle file (.srt) to play or burn in beside it.
- **Models on the phone:** open review copies of models made in the planner.

![Full survey mode: Tools, Job, Tags, Places and Guide tabs, with Measure on picture and Survey records](docs/images/phone-full-survey-mode.jpg)

![The spotting model on a NASA test photo (public domain): the person outlined with "Person 87%"](docs/images/phone-people-spotting.jpg)

### Phone app: before and during flight

- **Pre-flight checklist,** **flight weather** with a go / no-go line, **FAA airspace** grid ceilings, **FAA temporary
  flight restrictions** on the map, and **nearby planes** from a free ADS-B feed (and AirSense on the Air 2)
  ([docs/PREFLIGHT.md](docs/PREFLIGHT.md)).
- **Wind at the drone** from how it leans while hovering, and a sun check for mapping.
- **Sensor check:** compass, motion sensors and gimbal health, calibration steps and help with a stuck gimbal
  ([docs/SENSOR_CHECK.md](docs/SENSOR_CHECK.md)).
- **Other drones:** listens for Remote ID round you and shows other drones and their pilots on the map.
- **Planes and drones in AR:** nearby planes (free ADS-B feed and the Air 2's AirSense) and other drones (Remote ID heard
  by the phone over Bluetooth and Wi-Fi) as labelled pins on the live video and rings on the map: callsign or ID, distance,
  height above or below your drone, "heading this way", red when close and amber when nearby. One aircraft heard two ways is
  drawn once. Warnings only; the drone is never moved. Switches in Camera overlays and Map layers.
- **Overlays that stay readable:** every overlay has its own switch for the camera and for the map, and one Declutter hides
  the optional ones in both until Restore brings back the same set. Power lines, warnings and close aircraft stay. Aircraft
  get a plane, helicopter or drone mark only when their own report says so, with its source and age, and fade as it gets old;
  Airspace names who says what and when; and earlier flights from the same spot can show where the link was weak before (a
  record, never a range).
- **DJI fly zones** on the map with DJI's own warnings. DJI's limits are never switched off.
- **Warnings you can accept:** each warning can be accepted for the flight, and accepted ones are listed and logged.
- **Flight log:** each flight and each battery's history, with CSV, GPX and KML exports and a detailed track for Airdata
  that includes the radio link figures.
- **Battery book:** name each battery, and flag or retire one with your own reason. The pre-flight checklist then tells you when
  that battery is in the drone. It's your own record, not a battery test, and it never stops a flight.
- **Maintenance records:** per drone, total flights, hours and distance flown, and flight hours since the propellers,
  motors and arms, gimbal and camera, and a general check were last marked serviced, with a gentle "check due" (Matrice-style,
  in the flight log; the intervals are rules of thumb, as DJI publishes none for these drones).
- **Appearance: Outdoor, Contrast, Amber** (Astra's flagship colours): Outdoor is the sunlight-first default, Contrast
  (Menu › Settings › Bright-sun colours) is black and white with bright signal colours for glare, and Amber is dim warm colours
  for dusk. Warnings and Stop stay readable in all three (danger text stays white on red); the red Night colours stay for
  full dark. The flagship icon set (96 stroke icons) is in the app for the screens that move to the new design.

| | |
|---|---|
| ![Sensor check panel: survey ready, automated sticks check first, calibration ready, compass and IMU OK](docs/images/phone-sensor-check.jpg) | ![Flight weather panel with a caution banner about wind at the drone's height](docs/images/phone-flight-weather.jpg) |

![Obstacle sensors drawn in 3D round the drone, with distances](docs/images/phone-obstacle-sensors.jpg)

![Battery book in demo mode with a made-up battery: B02, flagged by the pilot because it looks swollen, with its flights and charge cycles, and life left not reported](docs/images/phone-battery-book.jpg)

### Phone app: sharing the flight

- **Second phone:** a second phone with the same app joins over Wi-Fi to watch, drop pins and suggest a path, and can
  always press Stop ([docs/COMPANION.md](docs/COMPANION.md)). Its QR code sizes itself to fit the sharing panel.
- **Second phone pages:** Watch, Camera and Assist, with who flies and STOP always on screen. Assist asks the pilot for one short
  move at a time and says how it ended; the pilot sees who is sharing and can revoke everything with one tap. Demo-tested only.
- **Second phone camera:** its camera taps show the pilot one quiet suggestion line; the pilot taps Give camera control
  once (only while the camera is still), and from then on its tilt, zoom and shutter go straight to the drone, paused
  while the pilot moves the camera. The pilot takes it back with one tap.
- **Second phone sticks:** with the pilot's OK, a co-pilot flies the drone from the second phone with two on-screen sticks
  (DJI virtual sticks, up to the pilot's top speed, with obstacle, home-fence and power line holds). The pilot's own sticks
  always win, and control goes straight back to the remote if the phone-to-phone link drops below 85 %. Untested in real flight.
- **Second phone joins by itself:** no typing and no QR. The second phone finds the main phone on the same Wi-Fi or over
  Bluetooth and lists it with a Join button; with no Wi-Fi around, the main phone opens its own and the second phone joins
  it with one Android prompt. The pilot taps Allow once per new phone, and the link is encrypted (TLS pinned to the main
  phone's key). QR and typed code stay as fallbacks.
  ![Second phone asking to join: Allow or Decline on the main phone](docs/images/phone-second-phone-ask.jpg)
  ![Second phone's join screen: the main phone found on the same Wi-Fi, waiting for the pilot's Allow](docs/images/phone-second-phone-found.jpg)
- **Second phone video that keeps going:** the second phone gets the drone's live video even when the drone sends no
  keyframes, keeps the last picture up instead of a black view while the stream starts, drops to a lighter picture on weak
  Wi-Fi and goes back to live by itself, and rejoins the main phone on its own after a Wi-Fi blip.
  ![Second phone rejoining the main phone by itself after a Wi-Fi drop](docs/images/second-phone-video-rejoin.jpg)
- **Live stream** to YouTube or your own server.
- **Telemetry to a laptop:** MAVLink to QGroundControl over Wi-Fi, watch-only.
- **Crash reports** you can switch on (no location or names).
- **Local data mode (off by default):** one switch in Menu › Settings, like DJI Pilot 2's on the Matrice 30, for client sites
  that must stay private. It stops the app's own internet use: weather, FAA airspace and TFRs, nearby planes, map tiles,
  lidar heights, updates, crash reports and the live stream. Maps and heights already saved on the phone keep working,
  and each feature says it's off because of Local data mode. DJI's SDK still talks to DJI.

| | |
|---|---|
| ![Second phone flying with two on-screen sticks, link 100 %, Give back sticks button](docs/images/phone-second-phone-sticks.jpg) | ![Main phone while the second phone flies: Sending: Sticks on Test phone, with STOP](docs/images/phone-second-phone-sticks-pilot.jpg) |


### Windows planner: planning

- **Mission shapes:** waypoint paths with per-spot actions, area mapping grids, orbits and spirals, corridors, panoramas,
  oblique and 3D grids, inspection spots, facade and tower scans, and points of interest.
- **Start a mission** from nine templates, now with double grid, corridor, wall and tower spiral; the spiral asks for your tower's radius, heights and a guy wire check first ([picture](docs/images/planner-start-templates.jpg)).
- **Grid settings:** front and side overlap, line direction, crosshatch, tree density, overlap held on treetops or roofs,
  GSD, photo count and a suggested shutter speed.
- **Terrain following** from USGS 3DEP ground heights, and **heights above obstacles** from USGS lidar treetops, roofs
  and towers ([planner/docs/OBSTACLE_HEIGHTS.md](planner/docs/OBSTACLE_HEIGHTS.md)).
- **Known obstacles:** power lines, towers and tall buildings from FAA and OpenStreetMap data, checked against the route,
  with careful rules for flying under a wire ([docs/POWER_LINES.md](docs/POWER_LINES.md)).
- **Your own no-fly and keep-in zones,** **split by battery** with the flight home counted, and **start from any spot**.
- **Downloads for an area:** USGS ground heights, USGS lidar tiles and Copernicus heights, saved for offline use. Load
  your own GeoTIFF or lidar file as the ground.
- **Free aerial map:** USGS NAIP aerial photos (public domain, about 0.3 to 1 m per pixel, US only) by default when
  zoomed in, USGS's quick imagery when zoomed out, and pictures kept on the PC for 30 days. Esri World Imagery stays as a worldwide choice for viewing online only, as Esri's terms ask.
- **Google satellite map with your own key (optional):** sharper and quicker than the free maps, worldwide, zoom 22.
  Needs your own Google Maps Platform key with billing set up (Google gives 100,000 map tiles free a month). Online only.
- **Airspace awareness:** FAA LAANC ceilings and national-security no-fly areas.
- **Files:** `.dsmission`, KML / KMZ, Litchi CSV and DJI WPML KMZ import and export.
- **DJI Fly waypoints (untested):** export a mission for drones no other app can fly (Air 3 / 3S, Mavic 3 / 4 Pro,
  Mini 4 Pro / 5 Pro), loaded into DJI Fly by replacing a placeholder mission. Plain waypoints only: DJI Fly doesn't
  follow the ground and none of the planner's safety checks go with it (planner/docs/INTEROP.md).
- **Send to phone** by one QR code, a series of codes, the same Wi-Fi with a match code, or a file.
- **Stick view beside plan playback:** the plan's drone's remote with both sticks and the gimbal as the plan would use
  them, Mode 2 by default (Mode 1 and 3 too). Approximate and preview only: nothing is sent to a drone
  ([picture](docs/images/planner-sticks-air2.jpg)).
- **Side panel pages, no scrolling:** the Mission, Shape and Checks tabs show one page at a time, turned by "Page 1 of 3"
  under the panel or the mouse wheel, and each section keeps to one page when it fits. Checked at 1366 × 768 on every build.

![Send to phone: the whole mission in one QR code, no network needed](docs/images/planner-send-to-phone.jpg)

### Windows planner: 3D Flight studio

- **3D view** of the route over lidar ground, trees, buildings, power lines and towers, coloured by clearance, with heights
  you can set by hand. Areas up to 3 × 3 km, movable off the plan.
- **Low clearance list:** every place the path runs closer than a height you pick over trees, roofs, ground or power
  lines, lowest first, with unknown stretches listed as unknown. Click one to jump there; a height profile follows along.
  For looking only: it never changes a mission check. The ground the camera sees is outlined under the drone
  ([picture, made-up site](docs/images/planner-clearance-review.jpg)).
- **Real roofs:** with the aerial photo on, each building's roof shows its own aerial photo; walls keep their clearance
  colours. A quick picture shows first and the sharp one replaces it.
- **3D houses with real roof shapes (free):** gabled, hip, pyramid and lean-to roofs, read from OpenStreetMap's roof tags,
  else fitted to the USGS lidar over each house, else a gable for a small house with neither. The aerial photo lies on the
  slopes. No key needed, but no wall pictures either: closer to Google Earth than boxes, not the same. Route checks keep
  using each roof's highest point.

![3D view at the test site: a house drawn with a low hip roof fitted to the USGS lidar, the aerial photo on its slopes, lidar trees round it](docs/images/planner-3d-houses.jpg)

- **Google Earth-style 3D with your own key (optional):** Google Photorealistic 3D Tiles (real houses, trees and hills)
  in place of the lidar ground. For looking only: line of sight, tree heights and route checks keep using USGS lidar and
  OpenStreetMap. Needs your own Google Maps Platform key with billing set up (about 1,000 3D view openings free a month).

![3D view with the free USGS aerial photo on the lidar ground, showing about 2 seconds after opening](docs/images/planner-3d-aerial-roofs.jpg)
- **Measured and guessed trees** from USGS lidar point clouds, with a confidence slider.
- **Line of sight** from where you stand, and a better spot to stand nearby.
- **Signal range:** an estimate of the radio link along the route and across the area, with interference sources marked
  ([planner/docs/SIGNAL_MODEL.md](planner/docs/SIGNAL_MODEL.md)).
- **Past flights:** open a phone flight track, colour it by link quality, compare it with the estimate and calibrate.
- **Measure** distance, height, area and pile volume on the lidar terrain.
- **One section at a time:** the side panel shows one section whole (route and ground, heights, line of sight, measure)
  and folds the rest, so it fits a 1366 × 768 laptop screen without scrolling.

| | |
|---|---|
| ![Flight studio line of sight: parts of the grid hidden from launch shaded pink, and a better spot to stand](docs/images/planner-line-of-sight.jpg) | ![Flight studio signal range: the radio link estimate coloured over the area](docs/images/planner-signal-range.jpg) |

![Flight studio 3D trees from lidar along a route over hills](docs/images/planner-3d-trees.jpg)

### Windows planner: models from your photos

All of this runs on your own PC, with an OpenDroneMap processing node (NodeODM) that you run yourself. Nothing is
uploaded.

- **Photo intake:** camera, GPS, gimbal and blur read from each photo, duplicates and blurred photos flagged.
- **Check for missed photos:** which photo spots of a mission have no photo file, and a new mission for just the gaps
  ([picture](docs/images/planner-missed-photos.jpg)).
- **Builds:** point cloud, textured mesh, overhead picture (orthophoto) and top-surface heights, with a **quick look**
  option and rolling shutter correction.
- **Ground control:** suggested marker spots, surveyed points and a checkpoint accuracy report (RMS and ASPRS 95%)
  ([planner/docs/GROUND_MARKERS.md](planner/docs/GROUND_MARKERS.md)), plus `tools/gcp` to find printed markers in photos.
- **Model quality check** ([planner/docs/MODEL_QUALITY.md](planner/docs/MODEL_QUALITY.md)) and **measure** on the model:
  distance, height, area and pile volume.
- **Change between visits:** what rose and what dropped between two models of a site, with areas and volumes.
- **Exports:** contour lines (DXF and KML), GLB, a phone map, and a review copy for the phone.
- **Close-up route** round one structure in a model ([planner/docs/CLOSEUP_ROUTE.md](planner/docs/CLOSEUP_ROUTE.md)).
- **360 panoramas** stitched on the PC.
- **Blur faces and number plates** in copies of your photos before sharing.
- **Photo hints:** likely cracks, rust, loose parts, plants on lines and standing water, as hints to review
  ([planner/docs/PHOTO_HINTS.md](planner/docs/PHOTO_HINTS.md)).

![Models: pile volume measured on a point cloud of a made-up yard](docs/images/planner-models-pile-volume.jpg)

More detail on every planner feature: [planner/README.md](planner/README.md).

### Extra tools

- Field Atlas (source in `lab/`): terrain analysis for spotting old sites. Open it from the planner with File › Field
  Atlas.
- `tools/camera/`: camera calibration from checkerboard photos.
- `tools/gcp/`: finds printed ground markers in survey photos ([tools/gcp/README.md](tools/gcp/README.md)).
- `tools/video/`: turns a survey video pass into mapping photos with positions ([tools/video/README.md](tools/video/README.md)).

## Safety design

- Flight commands (take off, land, confirm landing, return home, stop return home, simulator) are only sent after you
  **hold** a confirm button for a second. The app never uses DJI waypoint missions. Virtual sticks are used only by
  Automated sticks, behind its own review, holds and STOP ([docs/AUTO_STICKS.md](docs/AUTO_STICKS.md)).
- Return home is always offered while flying. The remote's pause and RTH buttons keep working whatever the app does.
- DJI fly-zone limits are never switched off, not even in the simulator. Authorization zones are unlocked only when the
  pilot asks, signed in on DJI's own page.
- Warnings for battery, GPS, home point, radio link, height over 400 ft and distance.

## Why DJI Mobile SDK 4.18

DJI's Mobile SDK v5 only supports newer aircraft. The Mini 2, Mavic Air 2, Air 2S, Mini SE and Mavic 2 are supported by **Mobile SDK v4**, whose
last version is 4.18. These drones can't take uploaded waypoint missions through the SDK, so missions here are either
flown by hand with the app's guidance or, once tested, one reviewed automated move at a time.

Limits DJI lists for the Mini 2 in SDK 4.16+: no panorama mode, no DJI Assistant 2 simulator (the built-in simulator
works), the gimbal angle may not be reported (the app then uses the last tilt it asked for), and DJI's fly-zone messages
there are unconfirmed. DJI's geofencing is still enforced by the drone itself.

## For developers

- `core/` pure Kotlin, unit-tested: camera footprint, AR projection, KML reader, flight safety rules, demo flight, mission
  files and transfer.
- `app/` Android: `drone/DjiDrone.kt` is the only file that talks to DJI; `ui/` is the Compose screen and MapLibre map.
- `planner/` the Windows planner (Electron, TypeScript, MapLibre): see [planner/README.md](planner/README.md).
- AI agents (or people) helping out: claim your files on the board in [.agents/](.agents/PROTOCOL.md) before you edit.

Every merge to `main` builds the APK on GitHub Actions; once that commit passes the full emulator test suite it's published
to the releases page and the in-app updater. The planner publishes when `planner/package.json`'s version goes up.

## Licence

DroneSurvey's own code is open source under the [MIT licence](LICENSE): use it, change it and share it, free.

Parts made by others keep their own licences and aren't covered by that:

- **DJI Mobile SDK** (fetched by the build, not stored here) is DJI's, under DJI's own terms. Building the app yourself
  means accepting those terms and getting your own DJI app key.
- **Bundled in this repo:** the face and number plate models with onnxruntime-web
  ([planner/public/redact/LICENSES.txt](planner/public/redact/LICENSES.txt)), laz-perf
  and NASA-AMMOS 3d-tiles-renderer (Apache 2.0, [planner/public/third-party/](planner/public/third-party/)) and three.js
  with its Draco decoder
  ([planner/src/flight3d/THREE-LICENSE.txt](planner/src/flight3d/THREE-LICENSE.txt)).
- **People spotting model:** EfficientDet-Lite0 from TensorFlow Hub, under the Apache License 2.0
  ([app/src/main/assets/spotting/NOTICE](app/src/main/assets/spotting/NOTICE)); TensorFlow Lite is Apache 2.0 too.
- **Libraries the builds download** (Android, Kotlin, MapLibre, ZXing, Electron and the rest of the Gradle and npm
  packages) each carry their own licence.
- **Map and data services** (USGS, FAA, OpenStreetMap, adsb.lol, Copernicus and others) have their own terms and credits.
  Google's maps, if you add your own key, come under Google Maps Platform's terms, which you accept with Google when
  you make the key.

## Keeping this page current

Every pull request that adds or changes a feature adds its line to the feature list above
and, for anything you can see, a screenshot in `docs/images/` (demo mode or a made-up site, no real locations or personal
details, JPEG under about 200 KB).
