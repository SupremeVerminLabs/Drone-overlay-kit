# Feature fork (experimental/feature-fork)

A pre-alpha branch of DroneSurvey for trying new features while `main` keeps going. It is never merged into `main` as a
whole: a feature that proves itself gets copied over on its own. Same package name and DJI app key as `main`, so a fork
build installs over the main build (and the main build installs back over it).

## Ground rules (same as main)

- The app never flies by itself: no waypoints, orbits, follow-me or auto take-off. Every flight command keeps its 1-second
  hold. DJI fly-zone limits are never switched off.
- One exception, asked for by the pilot on Dec 24: **automated sticks** (DJI virtual sticks), off at every start, behind an
  opt-in hold, only while the drone is already flying, one short move at a time after a 5-second warning, with a weak-link
  hover and lockout. Rules and bench steps: [AUTO_STICKS.md](AUTO_STICKS.md).
- Nothing is written to a radio (Meshtastic, MeshCore, RAK) unless the pilot explicitly asks, and never its settings.
- US units, English, colour-blind safe colours, controls big enough for thumbs on the RC-N1.

## Feature ideas

Each idea says what it needs. **App only** means it uses data the app already has (telemetry, phone GPS, lidar heights,
KML) and nothing new from DJI's SDK. **SDK read** means a read-only DJI Mobile SDK 4.18 call that still has to be checked
on the bench with a real Mini 2 and Air 2. **Art** means it waits for Astra's frames before the screen is final.

### Logging and records

| # | Idea | Needs | State |
|---|---|---|---|
| 1 | **Flight log**: every flight saved automatically (time, position, height, speed, battery, heading, tilt), with a list in the app and export as GPX, KML (CalTopo / Google Earth) or CSV | App only | Built (v1) |
| 2 | **Photo log and coverage map**: each photo saves where the drone was and the patch of ground it covered; the patches draw on the map so gaps show, and export as KML | App only | Built (v1) |
| 3 | **Flight replay**: scrub through a saved flight on the map with its numbers | App only, Art | Idea |
| 4 | **Field notes on spots**: a short typed note or voice memo on a My spots pin, saved into the KML | App only, Art | Idea |

### Terrain and safety (lidar)

| # | Idea | Needs | State |
|---|---|---|---|
| 5 | **Height above ground**: lidar ground height under the drone, so "200 ft" also says "about 140 ft above the slope below" | App only (USGS needs signal or a cached area) | Built (v1, estimate) |
| 6 | **Return-home terrain check**: lidar profile along the straight line home at the drone's return-home height; warns if a ridge is in the way | SDK read (return-home height) | Idea |
| 7 | **Line of sight to the pilot**: lidar profile from the phone to the drone; warns when a ridge is about to cut the video link (canyons, mine benches) | App only | Built (v1, estimate) |
| 8 | **Battery to get home**: minutes of flying left against the time needed to fly home | SDK read (DJI's go-home assessment, if these drones report it) | Idea |
| 9 | **Wind warning** from DJI's own wind level | SDK read | Idea |
| 10 | **Voice call-outs**: spoken battery steps, height every 100 ft, 400 ft, weak signal, distance steps, so eyes can stay on the drone | App only | Built (v1) |
| 11 | **Pre-flight checklist** before the first take-off of the day (props, battery, SD card, compass, home point, people clear) | App only, Art | Idea |

### Mine and backcountry survey

| # | Idea | Needs | State |
|---|---|---|---|
| 12 | **Site marks**: one-tap marks with types (portal/adit, shaft, stope opening, waste dump, structure, hazard) and their own icons, saved to KML | App only, Art (icons) | Idea |
| 13 | **Measure on the map**: tap points for distance, bearing and area; also between two pins in AR | App only, Art | Idea |
| 14 | **Overlap guide for manual mapping**: shows how much the current view overlaps the last photo (aim for 70 %); optional auto-shutter at the set overlap (camera only, never flight) | App only (auto-shutter: SDK camera call already used) | Idea |
| 15 | **Offline maps**: download an area's background map and lidar layers before going out of signal | App only (MapLibre offline), Art | Idea |
| 16 | **Sun and shadow**: sun direction and golden-hour time on the map and in AR, for filming portals and pits | App only | Idea |
| 17 | **Pilot marker**: the phone's own position on the map and as an AR pin, with distance and direction from the drone | App only | Built (v1) |

### Mesh (RAK / Meshtastic)

| # | Idea | Needs | State |
|---|---|---|---|
| 18 | **Mesh friends on the map and in AR**: connect to the pilot's Meshtastic node over Bluetooth and show the group's node positions (listen only) | App only (BLE, Meshtastic protocol), Art | Idea (Opus-sized) |
| 19 | **Share the drone's position to the mesh** as a waypoint on a press, for a backcountry group | Mesh link from 18; sends packets only when pressed; never changes radio settings | Idea |
| 20 | **Repeater hover helper** for the drone-mounted RAK node: radio horizon and lidar line of sight to chosen node sites from the current height, plus hover time left | App only (needs a payload weight setting), Art | Idea |

### Video

| # | Idea | Needs | State |
|---|---|---|---|
| 21 | **Framing grid**: thirds and a horizon line over the video | App only | Built (v1) |
| 22 | **Exposure controls** (ISO, shutter, EV) for dark portals | SDK write to the camera; check what the Mini 2 allows | Idea |
| 23 | **Download photos from the drone's SD card** for the photo log | SDK (MediaManager); check support on both drones | Idea |

### Automated sticks

| # | Idea | Needs | State |
|---|---|---|---|
| 24 | **Automated sticks** (Astra pack 05): 15-state supervisor, 5-second warning with a stick preview, the drone's read-backs as proof, any weak moment locks, lost link or weak 5 s means land first, lockouts survive restarts; axis checks in demo and DJI's simulator; shows and sets the drone's signal-loss setting | SDK write (virtual sticks, fail-safe setting); demo and DJI simulator first | Built (pre-alpha, never flown) |
| 25 | **One leg to a scan spot** with automated sticks: review against the scan boundary, turn, fly, brake, wait for the photo | Builds on 24 | Demo only; shadow on a real drone |
| 26 | **Planner missions**: open a `.dsmission` file from the Windows planner, review it, fly its waypoints as a guided route (by hand, or one reviewed automated leg each) | Builds on the guided scan and 25 | Built (pre-alpha, never flown) |
| 27 | **Field missions**: make a mission on the phone in the planner's four modes (scan an area, orbit a pin, patrol an area, waypoint mission), save it as a `.dsmission` and review it like a planner file | Builds on 26 | Built (pre-alpha, never flown) |
| 28 | **Takeoff shift decision**: when the drone isn't where a mission expects to take off, fly to the first spot by hand first or override (a hold, logged) | Builds on 26; adds a refusal, never lifts a lock | Built (pre-alpha, never flown) |

### Left out on purpose

DJI's own waypoint missions (DJI's SDK doesn't support them on Mini 2 or Air 2: the app's missions are flown one reviewed leg
at a time instead), follow-me, automatic take-off or landing, unlocking fly zones, and anything that changes a radio's settings.

## Getting the test build

Each change merged into `experimental/feature-fork` builds `DroneSurvey-feature-fork.apk` on the repo's **feature-fork**
pre-release (Releases, then "DroneSurvey feature fork"). It is never marked Latest, so the main build's release and updater
are unchanged. The fork's tools are under **Menu › Tools (test build)**.

## Built so far (v1, not tried on a real drone)

- Flight log: starts when the drone is in the air, saves every 20 s and on landing, keeps the newest 3 demo flights.
  Menu › Tools › Flight logs lists them with GPX / KML / CSV export and Delete (two taps).
- Photo coverage: each photo the app takes keeps the drone's pose and ground patch (flat-ground estimate at takeoff height),
  drawn on the map in mint; the newest is outlined brighter.
- Height above ground and line of sight: USGS 3DEP bare-earth heights (no trees), looked up every few seconds and cached.
  Line of sight runs from the phone (or the home point if the phone's position isn't known) to the drone, at most every 8 s.
  Tap the chip for the side view.
- Pilot marker: the phone's GPS on the map ("You") and as an AR pin.
- Voice call-outs (off by default): Android text-to-speech, once per step crossed.
- Framing grid (off by default): thirds and a short horizon line.

## Astra pack 03 (must-have screens, built)

Astra's reply is in the project files (dronesurvey-astra-03/reply: 03A review set with tokens-03.json, icons and field
ideas; 03B must frames; 03C later frames and component sheets). Built from the must set (frames A to H):

- A: Menu with Tools first and a TEST BUILD tag; Tools as a two-column grid of switches; Voice and Flight logs open their own panels.
- B: LOG under the drone name while a log is being written; log rows with Export and Delete; export chooser (GPX track,
  KML track + patches, CSV telemetry) with the location warning; delete confirm with Cancel; the flight being recorded can't be deleted.
- C: coverage patches in the pack's teal at 36 %, dark edge, newest with a dark casing and white edge; "N photos · estimated" badge on the map.
- D: "Ground est." column in the numbers strip (≈ value, Unknown while flying with no lidar answer, never zero).
- E: line-of-sight badge at the top (Clear / Close / Blocked / Unknown with icon and colour; "Home → drone" when the phone's
  GPS is missing); profile panel with the spare height marked.
- F: the pilot as a blue person on the map, and "You · SW" in AR.
- G: Voice call-outs panel; says so when the phone has no speech engine.
- H: framing grid under the AR pins, with a gap in the horizon line for the centre cross.

Later frames built (Dec 24):

- J: Tools › Site marks: pick Camera centre or Under the drone, then one press saves a typed mark (portal / adit, shaft, stope,
  waste dump, mill, hazard, other) to My spots, with the type in KML ExtendedData (siteType). Undo takes back marks made in
  that panel. On the map each type has its own yellow icon.
- K: Tools › Measure on map: the big map stops following the drone, each tap adds a numbered point; the badge shows the last
  leg (distance and true bearing) and the total, or area and edge once the shape is closed. Undo, Close shape, Done.
- R: Daily checklist (six items) offered once a day before the first take-off, on the ground with a real drone (not in demo);
  all six ticked or Skip today closes it for the day, and a skip is saved as skipped. Take off still needs its own hold.
  Tools › Open checklist shows it any time.

- N: Tools › Sun times: a banner with sunrise, the evening golden hour (an estimate, sun below 6 degrees on a flat horizon)
  and sunset for the picked pin, else home, else the drone, else the phone, in the phone's time zone and clock style; the map
  shows a dashed yellow line toward the sun with its true bearing ("238° SW"). NOAA's sun equations; a ridge can shade a
  portal sooner, and the banner says so.
- S: Flight logs › Replay: plays a saved flight back on its own screen (lavender, "REPLAY / Saved flight", Exit replay).
  The scrubber moves the drone and the numbers along the log; holes longer than 15 s (lost link, no GPS) are shown as gaps:
  the path is split there, the drone holds at the last real point and the screen says no data. It won't open while a flight
  is live or being recorded, and it closes by itself if a flight starts.

- I: Tools › Terrain to home (and a "Return ·" badge in flight): bare-earth ground under the straight line from home to the
  drone against one height, the drone's return-home setting (read from it, never written) or its own height if higher.
  Under 15 m spare says Close; ground above it says Ridge above and puts a caution in the warning banner ("Return height
  may be below the ridge. Terrain estimate only."). It can't predict the real return path; nothing is sent. Unknown when
  the drone doesn't report its return height or lidar has no heights there.

- Q: Tools › Repeater estimates: hover time stays Unknown (no tested model for a payload), radio horizon from the drone's
  height above the ground (flat-earth geometry, never a promised range), the payload in grams as the pilot enters it, and
  bare-earth line of sight from the drone to up to three chosen KML or My spots points (antenna 2 m up). Nothing is sent to
  the drone or the radio.

- L: Tools › Overlap prompt (off at first): in flight, after a photo, a bar shows how much of the last photo's ground patch
  the camera still covers, with a mark at 70%: "Wait for 70%" above it, "Take next photo" at or under it. Only with a patch
  that doesn't reach the sky. It never takes a photo; auto shutter is left out until it's been checked on both drones.
- M: offline maps are main's "Going offline" (offline areas); they come into the fork with main.

- O, P: Tools › Mesh nodes: pick a paired Meshtastic radio and press Connect (never automatic). The app then only listens:
  its one write on connect asks the radio for its node list, which changes nothing on the node. Nodes with a position show in
  the list, on the map (purple, with name and age) and as AR pins while fresh; fixes older than 15 minutes stay on the map,
  muted, with their age, and a Bluetooth drop doesn't reset ages. "Share drone position…" shows the destination (everyone on
  the radio's primary channel) and the exact fix, then sends one position packet on "Send once": only with a live link and a
  drone fix under 5 s old, no retries, no queue, and it says "handed to your radio", never "received". No settings,
  channels or admin messages are ever written. Demo mode shows three sample nodes and doesn't connect.

Not yet: the bright-sun map colours for coverage, and "partial log" marking after
a failed write.

## In-app updates in the fork

Main's in-app updater (main PR 15) is merged into the fork. Each build belongs to an update channel
(`BuildConfig.UPDATE_CHANNEL`): main builds are `main`, the feature-fork workflow's builds are `fork` (version names end
in `-fork`). Check for updates only offers builds of the install's own channel, and a downloaded APK whose version name
belongs to the other channel is thrown away. A fork install can look for the main app's build only through "Switch to the
main app" in About (two taps, not while flying); a main install never sees fork builds, because it reads only the Latest
release and fork builds would be pre-releases tagged `fork-build-N` with `DroneSurvey-fork.apk`.

Each fork build is also published to the public releases repo as a pre-release tagged `fork-build-N` with
`DroneSurvey-fork.apk` and SHA256SUMS (Vermin's yes, Dec 24), never marked Latest, so main installs ignore it.

The fork is kept mergeable with main: main is merged into it as main moves, so it can go into main once the first main
version is ready.

## Guided scan and 3D results (built, not tried on a real drone)

Release 1 of the scan plan in Vermin's research spec (project files: dronesurvey-spec/research-and-build-spec.md). The pilot
flies every metre with the sticks; the app only plans, points the way and keeps count. No virtual sticks here (that is
Release 2, built separately).

- **Menu › Tools › Scan an area**: draw the area by tapping its corners on the full map (or use a polygon from a KML file),
  then set the height above the treetops (15–60 m, 25 m default) and the tallest tree.
- **Plan** (core/Scan.kt, unit-tested against the spec's worked example): overlap is planned at the treetops. One straight-down
  grid at 80/75 % (85/80 % with Dense trees) plus, for 3D, two crossing 45° grids at 75/75 %, shifted back by the height above
  the trees so their picture centres land on the area. Lines run along the longest edge, back and forth nose-first, with one
  extra photo past each end. Spots are never closer than 3 m. Each spot's height is trees + height above them + (lidar
  ground there − ground at take-off); with no lidar, level ground is assumed and the panel says so. Once the drone records its
  home point, the heights are re-measured from the real take-off ground. The panel shows spots per pass, spacing, detail
  (in per pixel), minutes (6 s per spot) and batteries (Mini 2 ~18 min, Air 2 ~22 min usable), with where each battery starts.
- **Lead me**: a card above the numbers shows the next spot, an arrow relative to the nose, distance, climb or descend, turn
  (45° passes only) and a one-tap **Tilt** button (a camera command). It turns green with "On spot · take the photo" when
  position and height are within about 8 ft, heading 15°, tilt 8° and the drone is still. The map shows the area, every spot
  (grey to do, teal done, yellow next) and a line to the next one; the next spot is also an AR pin. A photo within about 13 ft of
  a spot counts for it (nearest one not done); Previous and Skip move the target. Video mode ticks spots off as the drone
  passes through them while recording. The scan is saved after every change, so a restart or battery swap carries on.
- **Save files**: a zip with README.txt (steps for WebODM and Meshroom with this scan's numbers), capture-log.csv (each photo:
  time, where the drone was, tilt, pass, planned spot and how far off), scan-area.geojson (WebODM boundary) and scan-plan.kml.
  The photos themselves come from the drone's SD card (full-size originals keep their GPS and camera data).
- **Menu › Tools › 3D results**: import what WebODM or Meshroom made (OBJ zip with textures, PLY or LAS) and look round it:
  one finger orbits, two pan, pinch zooms, double-tap resets. Only on the ground (it closes if the drone takes off). GLB and
  LAZ don't open yet: WebODM's Textured model zip or a PLY/LAS point cloud do.

## Planner missions (built, never tried on a real drone)

The Windows planner (`planner/`) saves missions as `.dsmission` files; the format is the contract in
[MISSION_FORMAT.md](MISSION_FORMAT.md), shared by both sides. The app only ever flies a mission one reviewed leg at a time
through its own locks.

- **Menu › Tools › Open mission › Open a mission file**: the phone's file picker (the same one KML files use). Copy the file
  to the phone first (USB, Drive, email). In demo mode, **Try the sample (demo)** opens a small sample mission around the demo
  drone's home instead.
- A bad file is refused with the reason and changes nothing: not a DroneSurvey mission, a newer version, no takeoff point, an
  empty route, a waypoint with no position, height, or with a value out of range (heading 0–360, tilt −90–0, speed above 0).
  An action the app doesn't know is skipped and listed.
- **Review** (before anything can fly): name, drone, waypoints and photos, distance, the planner's estimated time beside the
  app's own (legs at walking pace plus about 15 s each for the hold, warning and brake), the highest waypoint, and every
  warning: the planned takeoff more than 100 ft (30 m) from the drone's home point (or no home point yet; see the takeoff check
  below, which turns this into a decision), waypoints below
  16 ft or above 394 ft (120 m) above takeoff, a speed above the 6.7 mph cap, a mission planned for the other drone (or one the
  app doesn't know), legs longer than 328 ft, a return-home finish (the app always leaves the drone hovering), and the skipped
  actions. The map shows the takeoff (white disc), the route in order, the plan's shapes (dotted, drawn only) and the flight
  boundary.
- **Use as guided route** hands the waypoints to Scan an area as its spots: each keeps its height above takeoff, heading
  (the direction of travel when the file has none) and camera tilt. Heights are never re-measured from the drone's home
  ground: the planner already measured them from its takeoff point, which is why the takeoff warning matters. Refused while a
  scan is running. The route then shows on the map and with the Lead me card like any scan, and is ended under Scan an area.
- A waypoint with a photo counts when the photo is taken there with the app's shutter; one without counts once the drone has
  held it (within about 8 ft, steady) for its hover time. The app shows each waypoint's actions ("On arrival: hover 3 s,
  take a photo") and never presses the shutter or record itself.
- **Flying it**: by hand with Lead me, or from **Auto sticks › One leg**, which reviews the route's next waypoint exactly as it
  reviews a scan spot (see [AUTO_STICKS.md](AUTO_STICKS.md), "Planner missions"). Nothing in the file can switch a lock off,
  raise a limit, skip a review or start the next leg. Code: `core/Mission.kt` (`MissionTest`), `app/fork/MissionFeatures.kt`,
  `app/fork/MissionUi.kt`; demo test `MissionDemoTest`.

### Making a mission in the field (built, never tried on a real drone)

**Menu › Tools › New mission**, or **Open mission › Make a new mission**. Tedious on purpose: big buttons, plain words, every
number in ft and m. Making a mission flies nothing.

1. **Pick a mode** (the Windows planner's four):
   - **Scan an area** (mapping grid): tap the corners in order round the edge. Height above ground, front and side overlap,
     line direction (5° steps, or **Fit to longest side**) and **tree density** 0–100: the overlap used rises toward 90 % front
     and 85 % side, the planner's rule (base + (dense − base) × density / 100). The panel shows photo spacing, line spacing,
     detail per pixel (GSD) and the photo count as you go. The lines are cut where the outline folds in, so a U or L shape has
     no photos in its gap; the lines are flown in the order that keeps the empty legs shortest, from the takeoff's side.
   - **Orbit a pin**: drop the pin with a tap, or use the drone's or phone's position. Radius, number of photos, clockwise or
     not, and the height of what's circled. The camera aims at the pin by itself; the height stays the same above the ground
     all the way round when ground heights are known. The first photo is on the takeoff side.
   - **Patrol an area**: tap an **outline** (each lap comes back to the first corner) or a **path** (flown to its end and back),
     1–20 laps, an optional photo every N metres, optional video start at the first spot and stop at the last. The drone faces
     the way it's flying.
   - **Waypoint mission**: tap each point. Each point's **Edit** sets its own height, facing (or follow the path), camera tilt,
     photo and hover seconds.
2. **Takeoff point**: the drone's home point if it has one, else the phone's position, else a tap on the map. **Drone**,
   **Phone** and **Tap on map** change it. Every height is measured from it.
3. **Moving a point**: a finger on a map is only good to a few metres, so instead of dragging, a point's **Edit** gives
   **Move: tap new place** and N / S / E / W steps of 3 ft and 16 ft. **Undo** takes back the last point, **Clear** all.
4. The route is built in core (`core/FieldMission.kt`, `FieldMissionTest`): legs longer than 95 m (312 ft) get plain spots (the
   automated leg limit is 100 m), at most 2000 spots, speed at most 3 m/s. With the phone's ground heights (USGS 3DEP, cached)
   for the takeoff and the spots, each spot keeps its height above the ground under it (terrain follow); without them the
   height is above the takeoff and the panel says so. Spots over 394 ft or under 16 ft above the takeoff are kept and listed:
   the review refuses them, never moves them.
5. **Save mission file** opens the phone's save screen and writes an ordinary `.dsmission` (`createdBy` "DroneSurvey app
   <version>"), which also opens the Windows planner. **Review now (not saved)** skips the file. Either way the mission opens
   in the same review as a planner file, with every warning and every lock exactly as above.

### Safe start and leg order (built, never tried on a real drone)

- **Every automated leg** now changes height on its own: if the next spot is higher, the drone climbs straight up first
  and only then turns and flies across; if it's lower, it flies across holding its height and comes straight down over
  the spot. Height changes of 1.5 m or less are flown together with the move. A climb or descent that gains less than
  0.5 m in 6 s stops the leg ("Not climbing"), like the existing "Not getting closer" check. The time estimate counts the
  climb and the move separately.
- **Field missions** start with a climb straight above the takeoff ("Climb straight up first", on by default at 164 ft /
  50 m, or the first spot's height if higher). Plain long-leg spots on the way out stay at that height. Turning it off
  adds a note to make sure the drone is above the trees first. Planner missions bring their own climb spot (planner 0.3.1,
  `settings.safeStartM`).
- With the takeoff check's "Fly to the first spot by hand", spot 1 is now the climb spot: fly straight up over the takeoff
  to that height. Every automated-sticks lock is unchanged; on a real drone legs still run in shadow only.

### Takeoff check (built, never tried on a real drone)

Heights in a mission are measured from its planned takeoff. Whenever the drone's home point (or, on the ground before it has
one, the drone's own position) is more than 100 ft (30 m) from the planned takeoff, or the known ground heights differ by more
than 16 ft (5 m), the review shows a **decision** in place of a bare warning, for planner files and field missions alike:

> The drone isn't where this mission expects to take off (N ft away, M ft higher/lower). Heights in the mission are measured
> from the planned takeoff. You will need to manually fly to a known safe position first — the mission's first spot, at its
> height — before starting, or manually override this safety check.

- **Fly to the first spot by hand first**: One leg stays refused ("Fly to the mission's first spot by hand first…") until the
  drone's own read-backs put it within 16 ft (5 m) across and 10 ft (3 m) up or down of spot 1, held for 2 seconds while
  flying. Spot 1's height is moved by the ground difference when both ground heights are known (otherwise it's the planned
  height above where the drone took off). A live readout shows the distance and how far to climb or descend, in the review
  and as a banner on the flying screen. Once there, the mission's heights are fixed by that offset, so later legs stay right
  above the ground, and it's written in the run log.
- **Override: use heights as planned**: a 1.5-second hold, with a line saying how far the heights may be off. It's written in
  the run log (Auto sticks › Run log). It overrides only this takeoff check: every automated-sticks lock stays exactly as it
  is (off by default, the arming hold, the 5-second warning, the stick-touch stop, the weak-link lockout, Land first, the
  16 ft floor and 400 ft ceiling, 6.7 mph across, 1 m/s up and down, 30°/s turns, 328 ft per leg, shadow only on a real drone).
  The panel says so.
- If the compared point moves more than 33 ft (10 m) before spot 1 is confirmed, the choice is asked again. With no home point
  and no position yet, legs wait. The decision only ever adds a refusal at the supervisor (`StickInput.routeBlock`); code:
  `core/TakeoffShift.kt` (`TakeoffShiftTest`), `app/fork/MissionFeatures.kt`, `app/fork/MissionUi.kt`.

### Emulator / demo test steps

Field missions (`FieldMissionDemoTest`):

1. Demo mode on. Menu › Tools (test build) › New mission › Waypoint mission. The panel steps aside and the bar says "Tap to
   add points". Tap three points near the demo drone, then Done: the route says "3 spots · 3 photos".
2. Try the other modes: Scan an area (four corners; move the tree density slider and watch the spacing and photo count),
   Orbit a pin (tap the pin), Patrol an area (outline, 3 laps).
3. Review now: the mission opens in the review with "DroneSurvey app" as its maker and no takeoff decision (it was planned at
   the demo drone).
4. Start over, Waypoint mission, Tap on map for the takeoff about 200 ft from the demo drone, two points, Review now: the
   takeoff decision shows. "Fly to the first spot by hand first" puts up the live readout; Use as guided route; take off in
   demo and fly to spot 1 with the demo sticks: once there for 2 s it says the drone is at the first spot, and One leg is
   allowed for the next spot. Or hold the override instead and read the run log.

Planner files (`MissionDemoTest`):

1. Demo mode on. Menu › Tools (test build) › Open mission › Try the sample (demo).
2. The review shows "Demo sample mission", 5 waypoints, 4 photos and 3 warnings: waypoint 5 above 394 ft, up to 11 mph, and a
   skipped "panorama" action. The map shows the white takeoff disc at home, the route and the dotted square.
3. Use as guided route: the panel closes and the Lead me card points at waypoint 1.
4. Take off in demo, Auto sticks › hold to turn on, hold to arm, One leg: the card says "spot 1 of 5" with "On arrival: take a
   photo". Hold to start: the 5-second warning, the leg, the release. Take the photo: "Spot saved". Arm again for the next one.
5. Waypoint 4 has no photo: after its leg it counts on its own once the demo drone has held it. Waypoint 5 (above 400 ft) is
   refused at review: "The spot is above 400 ft." It is never lowered.
6. Scan an area › End scan, then Open mission › Close mission.
