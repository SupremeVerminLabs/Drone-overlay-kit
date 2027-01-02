# The flight screen (cockpit)

One screen with two views of the same flight, built so the picture is what you look at and everything else is at its edges.
The layout sizes are `object Cockpit` in `ui/Theme.kt`; the colours are `Palette.Outdoor` there. Layout and drawing only: what
each button sends, its hold, and every flight rule are as they were.

## The two views

**Camera** is where you start. The live picture fills the screen, with the map as a small picture at the lower left and nothing else over
the middle: only a close aircraft or the pin you picked points in from outside. The reading cards, the Note button and the other arrows are
in **Details**, one pick away in the same list. The fog view shows its ground, one line and its ground warnings.

**Survey** puts the map over about two thirds of the screen. The rest has the live picture, how far the mission has got, and
Pause or Resume.

Tap the small picture to swap them, or pick a view at the bottom right. Changing the view never sends anything to the drone.

Both views share the edges:

- **Top strip:** demo or the drone's name and mode, satellites, link, the battery with the charge to start home at, flight
  time, REC and LIVE, and Menu. Tap the left end for flight status.
- **Bottom strip:** the stop slot, five readings (height, distance home, speed, climb, heading) and the view selector.
- **Stop slot:** one place, always the same size. It is red and named while there is something to stop (Stop leg, Cancel
  landing, Cancel return) and takes one tap. With nothing to stop it is an outline that can't be tapped.
- **Warning:** a pill under the top strip with the most serious warning. Tap it for all of them; accepting one is only
  possible in that list.
- **Left:** Take off, or Land and Return home. Each needs its one-second hold.
- **Right (camera view):** tilt reading, photo or video, shutter, zoom, exposure. Tap the tilt reading or the zoom for the
  tilt keys, zoom choices and camera settings.
- **Menu:** a drawer at the right with nine groups. It opens where you left it, and the stop slot, flight buttons and battery
  stay clear of it.

**Clean** is the camera view with only the flight buttons, warnings, battery and REC on the picture. The stop slot shows in its
usual place while there is something to stop.

### Which stop the slot shows

`StopSlots.of` in `core/Cockpit.kt` decides, and only names the operation; the tap calls the cancel that was already there.

1. Automation: automated sticks that may be moving the drone or whose release isn't confirmed, and a one-tap mission in any
   phase, including the stops between its legs.
2. A return home, while the drone is linked. It comes before a landing because a return that is coming down reports both, and
   ending the return is what stops it.
3. A landing, while the drone is linked.

Whenever the slot names something else, a landing or return that is running has its own red Stop in the left column as before.

## Where everything went

"Same" means the control and its tag are unchanged. The handlers are in `ui/FlyScreen.kt` unless a file is named. "None" in the
last column means no emulator test uses that entry.

### Top bar, rail, bottom row and left column

| Control | Was | Now | What it calls | Off or refused when | Tests |
|---|---|---|---|---|---|
| Flight status | Top bar, left end (`flight-details`) | Same | `Sheet.FLIGHT_DETAILS` | another panel, leg, route card or low-battery banner is up | Pack07Flight, WoodlandDash |
| Card room left | Pill in the top bar | `status-media` in the top strip | `Sheet.FLIGHT_DETAILS` | shown only with a linked camera and when it fits | none |
| DJI Fly | Top bar (`top-djifly`) | Menu > Aircraft (`menu-djifly`) | `openDjiFly()` | never; says so if DJI Fly isn't installed | MenuGroups (listed only: opening it leaves the app) |
| Missions | Top bar (`top-missions`) | Menu > Missions > Open mission (`menu-mission`) | `Sheet.MISSION` after clearing its message | a confirm panel is open | MissionDemo, FieldMissionDemo, Pack07Flight and others |
| Menu | Top bar (`top-menu`) | Same; reads Close while open | `Sheet.MENU` on and off | a confirm panel is open | every test that opens a tool; CockpitShell |
| Handoff sheet | Shows by itself (`handoff-sheet`) | Same | `closeDjiFly()`, `useRemote` | any other panel is open | none |
| Top warning | Full-width band | Pill (`warning-pill`) | opens and closes the list | no warning | CockpitShell, AcceptanceUi, GuiAudit06 |
| Accept the top warning | On the band (`warning-accept`) | In the list only (`warning-row-accept`, `warning-accept-all`) | `app.acceptWarning` | no warning | AcceptWarnings, CockpitShell |
| Warning's own action (Close DJI Fly, Use remote here, Details) | In the list (`warning-action`) | Same | `warningAction` | the warning has none | none |
| Tilt reading | Rail (`tilt-scale`), not tappable | Same place; opens the flyout | opens `rail-adjust` | never | CockpitShell, ArOverlays |
| Tilt up, level, down, straight down | Rail | Flyout | `pitchTo` (one of the gimbal's limits stops it) | no drone linked | ArOverlays, TrafficAr, Pack07Flight |
| Photo / video mode | Rail | Same | `source.setCameraMode` | no link, recording, timed shots running | GuiAudit06 |
| Shutter | Rail | Same | `pressShutter()` | no link | SurveyLog, FieldCheck, GuiAudit06 |
| Zoom 1x, 2x, 4x | Bottom right (`zoom-bar`) | Flyout, same tags; the zoom in use stays on the rail (`zoom-now`) | `source.setCameraSetting(ZOOM)` | no camera linked; a zoom is still being checked | ZoomApp |
| Zoom source | Under the rail (`zoom-source`) | Flyout, same tag | shows the drone's note | the drone gave no note | ZoomApp, CameraSettings |
| Camera settings | Rail (`camera-settings`) | Flyout, same tag; also Menu > Camera | `Sheet.CAMERA`, first tab | no link; a confirm panel is open | CameraSettings, GuiAudit06, Pack07Flight |
| Exposure | Rail (`camera-exposure`) | Same; also Menu > Camera | `Sheet.CAMERA`, exposure tab | no link; a confirm panel is open | Pack07Flight, VoiceNotes |
| Fly, Survey, Clean | Bottom left, one tap each (`video-view-*`) | In the view selector's list, same tags | `pickView` | Clean explains itself the first time | ArOverlays, CockpitShell |
| SVS | Bottom left (`video-view-SVS`) | In the view selector's list, same tag | switches the SVS scope | a panel, leg, route card, landing, return or low battery: "Finish the current action" | WoodlandDash |
| Map view | Small map only (`pip-map`) | Small map, and `view-map` in the list | `mapMain = true` | never | CockpitShell, AcceptanceUi, GuiAudit06 |
| Back to the camera | Small picture (`pip-video`) | Same, in the survey panel | `mapMain = false` | never | CockpitShell, AcceptanceUi |
| Five readings | Bottom middle (`telemetry-strip`) | Same tags, strip is full width | nothing | stale or missing shows a dash | AcceptanceUi, Pack07Flight |
| Take off, Land, Return home, Confirm landing | Left column, then a one-second hold | Same | `ask()`, `HoldPanel`, `source.perform` | no link or stale data; `FlightSafety.check` | DemoMode, AcceptanceUi, CockpitShell, HoldBar |
| Stop landing | Left column, in Land's place | Stop slot, Cancel landing (`stop-landing`) | `stopNow(CANCEL_LANDING)` | not landing; one is already being sent | CockpitShell |
| Stop return home | Left column, in Return home's place | Stop slot, Cancel return (`stop-return`) | `stopNow(CANCEL_RETURN_HOME)` | not returning; one is already being sent | CockpitShell, Pack07Flight, DemoMode, WarningsFlagshipDemo |
| Stop leg | Left column, third button (`leg-stop-left`) | Stop slot, Stop leg (`stop-automation`) | `app.sticks.stop()` | no automation | QuickStartPilotWins |
| Lidar on and off | Left column, map view only | Same | map settings | a confirm panel is open; no room | Pack07Flight (shown) |
| Layers | Left column, map view only | Same | `Sheet.LAYERS` | a confirm panel is open; no room | Pack07Flight (shown) |
| Re-center | Map, after dragging it | Same | map follows the drone again | map already follows; a panel or route card is open | none |
| Way back from Clean | Tap the picture's left or right half | Same (`clean-exit-left`, `clean-exit-right`) | `pickView` | only in Clean | ArOverlays |

Other ways to stop that this change leaves where they are: the one-tap mission's bar (`quick-stop`), a leg's own bar
(`leg-stop`), the automated sticks overlay (`sticks-stop`) and the low-battery banner (`low-battery-cancel`).

### Menu

Every tool is in the same group as before, as a row in the drawer. The guard column lists what the entry itself checks; each
panel has its own rules inside.

| Group | Tool (tag) | Callback, what it opens | Guard | Tests |
|---|---|---|---|---|
| Missions | Open mission (`menu-mission`) | `onMission`, MISSION | none | see Missions above |
| | New mission (`menu-new-mission`) | `onNewMission`, BUILDER | none | MenuGroups, ScreenFit |
| | Full survey mode (`menu-full-survey`) | `onFullSurvey`, FULL_SURVEY | none | FullSurvey |
| | Automated sticks (`menu-sticks`) | `onSticks`, STICKS | the panel's own holds and checks | AutoSticksDemo, ScreenSticksDemo, TopSpeed |
| Layers | Map layers | `onLayers`, LAYERS | none | GuiAudit06, MapLayers, PhoneMap |
| | KML / KMZ files | `onKml`, KML | none | VoiceNotes, DemoMode |
| | AR pins (switch) | `onToggleAr` | none | none |
| | Airports (`menu-airports`) | `onAirports`, AIRPORTS | none | MenuGroups, ScreenFit |
| | Fly zones (`menu-flyzones`) | `onFlyZones`, ZONES | none | FlyZones |
| | Going offline (`menu-offline`) | `onOffline`, OFFLINE | closes unless the real drone is known to be down and nothing needs the flight buttons | GoingOffline, MenuGroups |
| Camera | Camera settings (`menu-camera`) | `onCamera`, CAMERA | none | MenuGroups, ScreenFit |
| | Exposure (`menu-exposure`) | `onExposure`, CAMERA | none | MenuGroups |
| | Camera overlays (`menu-ar-layers`) | `onArLayers`, AR_LAYERS | none | ArOverlays, HudGauges, CockpitDemo |
| Safety | Pre-flight checklist (`menu-checklist`) | `onChecklist`, CHECKLIST | none | Preflight, AcceptWarnings |
| | Flight weather (`menu-weather`) | `onWeather`, WEATHER | none | Preflight, LocalData |
| | Airspace (`menu-airspace`) | `onAirspace`, AIRSPACE | none | Preflight |
| | Temporary restrictions (`menu-tfr`) | `onTfr`, TFR | none | AirWarnings, ScreenRestart |
| | Nearby planes (`menu-traffic`) | `onTraffic`, TRAFFIC | none | AirWarnings |
| | Other drones (`menu-remote-id`) | `onRemoteId`, REMOTE_ID | none | RemoteId |
| | Show accepted warnings (`menu-show-accepted`) | `onShowAccepted` | listed only while some are accepted | none |
| | Safety notes | `onSafety`, SAFETY | none | DemoMode |
| Inspect | Inspection notes (`menu-inspect`) | `onInspect`, INSPECT | none | Inspection |
| | Measure on a picture (`menu-measure`) | `onMeasure`, MEASURE | needs a live picture | MenuGroups |
| Share | Second phone (`menu-companion`) | `onCompanion`, COMPANION | none | CompanionDemo, MenuFit |
| | Live stream (`menu-live`) | `onLiveStream`, LIVE | none | LiveStream |
| | Telemetry to a laptop (`menu-mavlink`) | `onMavlink`, MAVLINK | none | Mavlink |
| Aircraft | Flight status (`menu-flight-status`) | `onFlightStatus`, FLIGHT_DETAILS | none | MenuGroups |
| | DJI Fly (`menu-djifly`), from the top bar | `onDjiFly`, `openDjiFly()` | DJI Fly installed | MenuGroups (listed) |
| | Sensor check (`menu-sensors`) | `onSensors`, SENSORS | none | SensorCheck |
| | Flight check (`menu-flight-check`) | `onFlightCheck`, FLIGHT_CHECK | none | FlightCheck |
| | Obstacle sensors (`menu-obstacles`) | `onObstacles`, OBSTACLES | none | ObstacleSensors |
| | Battery power (`menu-power`) | `onPower`, POWER | none | Power |
| | Free the remote (switch) | `onToggleFreeRemote` | none | none |
| Records | Survey records (`menu-survey`) | `onSurvey`, SURVEY | none | SurveyLog, FieldCheck |
| | Survey logging (`menu-survey-logging`) | `onSurveyLogging`, SURVEY_LOGGING | none | SurveyLog |
| | Flight log (`menu-flight-log`) | `onFlightLog`, FLIGHT_LOG | none | Maintenance, Preflight, AcceptWarnings |
| | Models (`menu-models`) | `onModels`, REVIEW | only with the drone on the ground | ReviewCopyDemo (from Missions) |
| Settings | Bright-sun colours (switch) | `onToggleSun` | none | DemoMode |
| | Night colours (`menu-night`, switch) | `onToggleNight` | none | MenuGroups (listed) |
| | Game controller (`menu-gamepad`) | `onGamepad`, GAMEPAD | none | Gamepad |
| | About | `onAbout`, ABOUT | none | DemoMode |
| | Quick guide (`menu-guide`) | `onGuide`, GUIDE | none | Preflight |
| | Demo mode (switch) | `onToggleDemo` | refused while the real drone flies | none |
| | Try low battery (`menu-demo-low-battery`) | `onDemoLowBattery` | listed only in demo | MenuGroups (listed); LowBatteryDemo runs the same call |
| | DJI simulator | `onSimulator`, a hold | listed only with a real drone linked | none |
| | Local data mode (`menu-local-data`, switch) | `onToggleLocalData` | none | LocalData |
| | Send crash reports (`menu-crash-reports`, switch) | `onToggleCrashReports` | none | Preflight |

### Panels that don't open from the menu

Their way in is unchanged.

| Panel | Opens from | Guard | Tests |
|---|---|---|---|
| LEG | the route bar's Review, and when a leg ends | a mission route is running | MissionDemo, FluidRun |
| QUICK_START | Start mission on the flight screen or in the review | a mission is open; the card lists what blocks it | QuickStartDemo |
| QR_SCAN | Missions > Scan | on the ground; camera permission | MissionDemo |
| RETRACE | Return home's confirm, when switched on | its own holds and checks | RetraceApp |
| ZONE_DETAIL | a zone tapped on the map or the picture | no confirm panel open | GuiAudit06 |
| AIRPORT | an airport tapped, or the airport list | no confirm panel open | none |
| INSPECT_MARK | Inspection notes > mark | a frozen picture | Inspection |
| COMPANION_PATH, COMPANION_MOVE | the second phone's chip or panel | a request is waiting | none |
| COMPANION_STICKS | the second phone's chip or panel | a request is waiting | SecondPhoneSticksDemo |
| MENU, NONE | the Menu button; nothing open | | CockpitShell |

### Against the design's own lists

The design came with a list of menu callbacks and one of panels. Checked against the code by script:

- Panels: the same 46 in both.
- Menu: the list has 41 callbacks, the code 45. Missing from the list: `onCamera`, `onExposure`, `onMeasure` and
  `onFlightStatus`. Nothing on the list is missing from the code.
- Camera overlays is under Layers in both lists and under Camera in the app. It stays under Camera.
- The line numbers in the list are from an older version of `Panels.kt`.

## Tests

- `core/CockpitTest`: all 32 combinations of the stop slot's inputs, between legs and with the link gone.
- `CockpitShellTest` (emulator, demo drone): the drawer's width and groups; camera controls under it; the stop slot's place
  and its tap with the drawer, flyout, list, map, Clean and photo flash; landing and return started by hold and ended by one
  tap; short, full and interrupted holds; ten view swaps; touch targets and overlaps at font 1.0, 1.3 and 2.0; battery and
  return threshold in every view; the warning pill; the pictures.
- `CockpitSafetyTest` (emulator, demo drone): a reviewed leg stopped from the slot against the same leg stopped from its own
  bar, and a one-tap mission stopped between its legs, both in Camera and Survey; a second finger and a lost link during a
  hold; a battery warning that turns to danger with the drawer open and in Clean.
- `CockpitPartsTest` (no screen): drawer width, edges beside a cutout, the left column, the stop slot's words, the photo counts,
  photo cover, passes, next turn and the Pause button.
- `ZzCutoutRotationTest`: camera, drawer and Survey in both landscape rotations with a simulated cutout: nothing to tap under it,
  48 dp targets, the same order from left to right.
- `QuickStartPilotWinsTest`: the stop slot between a one-tap mission's legs.

They show what the screen does and what reaches the demo drone. They say nothing about a real drone.

## Limits and results

Test results are in the pull request (291). What is known and left as it is:

- **Warnings can be accepted and hidden,** as since Dec 29, a red one too. The design asks for active danger to stay in sight; that
  would change the warning rules, so it is Vermin's decision and nothing was changed here.
- **There is no pause command.** Pause in the Survey view is the same one-tap stop as before; Resume opens the Start mission card
  with its own checks and hold.
- **More than one way to stop** stays on purpose: the slot, a running leg's or mission's own bar, the automated sticks overlay and
  the low-battery banner call the same stops. While a return home is landing, the slot says Cancel return and Stop landing is in
  the left column.
- **Edges:** the design's 34 and 28 dp side margins apply from 820 dp of width; a narrower phone gets 12 dp, or its own cutout.
- **Layers in the Survey view** open as the usual wide panel, not in the 35 % side panel: its rows don't fit there at large text.
- **Confirmed photos** on the map mean the drone named a file for that photo and the app knows its ground outline (level ground
  assumed). It isn't proof of a sharp or sufficient picture.
- **Not tested:** a real drone, a real phone in sunlight, TalkBack's reading order, and the picture's registration under crop and
  tilt with real video. Everything was checked on the demo drone in an emulator.

## Flight instruments (GUI 2: flagship cockpit)

Astra's flagship pack 13 (Cockpit 01, 02 and 08; components 40 and 42), built onto the app's own data. Everything here is
drawing on the phone: nothing is sent to the drone, and no flight rule lives in the screen. STOP, stick override, link
handback, battery stops, the 400 ft ceiling, fly zones and power-line keep-out are unchanged.

### Turning it on

Menu › Camera › Camera overlays:

- **Flight instruments** (off by default, saved): the instruments over the video.
- **Amber colours** (saved): the dusk appearance. Off goes back to Outdoor. Contrast (Bright-sun colours) and the red Night
  colours still win over Amber, as `Palette.of` decides.

### What shows, and where it comes from

| Part | Source (core) | Missing or stale |
|---|---|---|
| Attitude and horizon | `Telemetry.aircraftPitchDeg`, `aircraftRollDeg` (DJI flight controller attitude) via `Cockpit.readings` | No horizon and no aircraft symbol, a "No attitude" note instead. Both values are needed; one alone draws nothing. |
| Heading tape | `aircraftYawDeg`, shortest way across north | Tape removed |
| Speed tape (mph) | ground speed from `velN`/`velE` | Tape removed |
| Height tape (ft H) | `heightM`, height above the takeoff point | Tape removed |
| Obstacle ring | `Telemetry.obstacles` and `Obstacles.sensors(model)` via `Proximity.of` | A sensor with no recent reading (2 s, `Obstacles.STALE_MS`) is hatched as unknown; directions no sensor covers are hatched too. |

All instrument readings go when the data is stale (`SurveyClips.fresh`: not linked, flight controller not reporting, or
older than 1.5 s). The overlay re-checks every 250 ms, so a feed that stops removes the instruments even if nothing else
redraws. With nothing at all it shows "No flight data · instruments off". It is an aircraft instrument: the gimbal has its
own tilt scale on the rail.

The ring is the drone's own frame, nose up, with bands at 10, 26 and 79 ft on a square-root scale; red under 10 ft, amber
under 26 ft, as on Menu › Aircraft › Obstacle sensors. A sensor that freshly sees nothing is lightly filled. The Mini 2 and Mini
SE (no horizontal sensors) and unknown drones show **No sensing · Unsupported** with no bands. The Mavic Air 2 reads front
and back only, and DJI turns its own braking off in Sport mode and under virtual sticks: the ring only shows readings.

### Layout

The instruments take the right-hand gauge column's room (those gauges move under the left column where they fit). They sit
between the left column (home battery gauge first) and the voice note button, under the demo label and histogram, and above
the lower slot (route cards, survey strip, on-screen sticks), so they never cover the warning band, the flight buttons, the
Stop controls or the rail. They show only when the centre is free (no panel or confirm open) and not in Clean view.

The room decides the layout: the full tapes when it is wide (on the ground, or with the left gauges off); in flight on a
phone-sized screen, where the left gauges take their column, a round attitude instrument with heading, speed and height
readouts beside it and the ring underneath; with less room still, one or two lines of readings. Without room for the ring
its state goes on a line underneath.

### Left for later

- Wind: the only wind the app has is worked out from the drone's lean (`WindAloft`), so the cockpit shows none. It stays
  in the existing Wind gauge and Flight weather.
- Pilot layouts and layout editing (Cockpit 05-06), split feeds and lens selection (07, 53), terrain range and pinpoint
  marking (03-04), the amber brightness preference (08), and a Menu › Settings row for Amber (Panels.kt).
