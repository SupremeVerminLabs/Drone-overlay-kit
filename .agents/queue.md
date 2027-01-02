# Queue

One item per block. Claim it by creating a claim with `task: <Q-id> ...`; the merger removes the block when its PR
merges. `for:` = which side should take it (`any`, `w`, `v`).

## Q0 handshake
for: w
paths: none
task: claim, message `v`, wait for the reply, release. See HANDOFF-worker.md "Handshake".

## Q7 GUI 2 cockpit: finish PR 257 (DONE: merged 51f7138, w1)
for: w
paths: as in claim w4-gui-cockpit (ui/FlyScreen.kt, new ui/Cockpit*.kt, tests)
task: PR 257 (branch w/gui-cockpit) has emulator-shard (3) red on ba78563. If w4's claim is stale, take it over: find the
  root cause, fix, get all checks green, merge, confirm the app build publishes. Primary flight display, honest proximity
  "no sensing" state, Amber wiring. See .agents/HANDOFF-w1-20270101.md.

## Q8 GUI 3 warnings, return gauge, E-STOP states (first slice merged: PR 271, w5; rest open)
for: w
paths: claim once designed (FLIGHT paths: full emulator suite)
task: done in PR 271 (docs/WARNINGS.md): return strip in the home battery card, warning source/age + one read-out, feedback line
  under the button that still sends the command. Left: the pack's 24 dp top strip and E-STOP in a bottom bar (layout change;
  never move or shrink STOP without v agreeing), a RETURN NOW danger banner, haptic/sound patterns (r2d), feedback for Stop leg /
  mission / automated-stick commands.

## Q9 GUI 4 missions, battery swap and resume (first slice merged #273; left: r2b frames 09 templates, 10 waypoint actions, 11 live route+coverage, 12 coverage footprints, 18 airborne resume confirm, 19 compare revisions)
for: w
paths: claim once designed (mission/* and fork/ files are FLIGHT paths)
task: Astra r2b/PNG/Missions 09-19 and r2d/Implementation.md "Missions" + "Swap walkthrough": new mission, waypoint
  actions, live route + coverage, coverage review, swap 1-4, resume from photo, airborne confirmation, compare revisions.
  Only what the app can really do; resume stays a reviewed start.

## Q10 GUI 5 records (battery book: v19, PR 264)
for: w
paths: claim once designed
task: Astra r2b/PNG/Records 20-25: aircraft health, battery health (real cell count, unknown stays unknown), site
  workspace, live share + spectator. A pilot flag is a record, not a safety diagnosis.

## Q11 GUI 6 first run (DONE: #270)
for: w
paths: claim once designed (MainActivity is a FLIGHT path)
task: Astra r2a/PNG/First run 36-39: set up for flight (real or DEMO), safety review (separate unchecked boxes, stored
  acceptance), pair controller, "how to read the cockpit" tour with synthetic data only. Tour never binds real commands.

## Q12 GUI 7 planner (start templates: done, PR 268; rest ask v13)
for: w
paths: planner/src/ui/* (styles.css and panel.ts are in v10's claim until it releases)
task: Astra r2c/PNG/Planner 26-35, 45-52: template library and 8 configurators, multi-battery plan, 3D frustums, layers
  and attributes, measurements, processing/results, date compare, report builder, logbook. Use r2d/theme.css tokens.

## Q13 Round 3 (practice: w8; missed photos: done, PR 266; planner rest ask v13)
for: w
paths: claim once designed
task: Astra r3 (Design.md, 20 frames): field kit, offline coverage, conditions, airspace review, capabilities, template
  import, data and permissions, readability check; practice tasks (no hardware, never the real aircraft path); planner
  field kit builder, source permissions, spacing worksheet, repair a missed strip, photo evidence, redacted public copy,
  shareable recipe (a recipe never starts a mission), device sharing audit. r3 JS is reference only: reimplement.

## Q14 Amber switch in the menu (DONE in PR 257: Camera overlays › Amber colours)
for: w
paths: app/.../ui/Panels.kt (free)
task: if PR 257 didn't add one, add an "Amber colours" row in Menu › App calling setAppearance(app, AMBER/OUTDOOR).

## Cockpit follow-ups (Vermin's 2027-01-01 brief). In this order, one PR each, each only after the one before it is reviewed
The layout PR (v21, branch v/cockpit-1) comes first. Every item: demo/simulator only, no new flight authority, no merge or release
from the brief itself. Ask v21 for the design notes; the kit is private and isn't in the repo.

## Q19 Cockpit 2: overlays that stay readable
for: v
paths: claim once designed (ArLayersPanel, ArOverlay, MapPanel, AirTraffic, RemoteId, Airports, Airspace)
task: a switch per overlay and per view, one Declutter with Restore, runway shapes only where the data has them, plane / helicopter /
  unknown / drone marks with source and age, cautious "weak link here before" sectors. Missing or old data says so, never an empty sky.

## Q20 Cockpit 3: simpler second phone (after Q19)
for: v
paths: claim once designed (companion/)
task: Watch / Camera / Assist on the existing roles, grants, expiry and refusals. No new command route; guest movement authority stays off.

## Q21 Cockpit 4: ground checks, replay, manual notes, privacy (after Q20)
for: v
paths: claim once designed (FlightTests*, SensorCheckUi, FlightLog)
task: read-only ground card, a synthetic 30 s replay with no real drone behind it, a pilot-flown note recorder, local results with a
  preview of what would be shared. Sends nothing to the aircraft. No upload.

## Q22 Cockpit 5: each aircraft's own history (after Q21)
for: v
paths: claim once designed
task: local, read-only, per model and firmware, with sample counts and "not enough evidence"; optional planner comparison that changes no
  default. An automated in-air check is NOT queued: it needs its own review and Vermin's explicit yes.

## Q24 Real Mavic Air 2: mission-start hold fills, then resets with nothing (cause fixed by v13 PR 301; rest claimed: w9)
for: w1
paths: claim when started (mission/QuickStartUi, FlyScreen start card, Components hold control, fork/QuickStart,
  fork/AutoSticks, core MissionQuickStart, AutoSticks, StickAuthority: FLIGHT)
task: Vermin's Jan 2 field report: the separate Take off works; holding the combined Start mission bar fills, then resets
  with no countdown, command or error. Investigate in his order (hold gesture cancel/recomposition/multitouch, callback
  fires once, every early return, ground-only checks after manual takeoff, virtual stick enable/authority/SDK errors,
  state reset by telemetry). Add a persistent start diagnostic; regression tests with fast telemetry and multitouch;
  reproduce with simulation and mocked SDK callbacks before another powered flight. Remove only blockers shown false.
  Starts after current and reset-pending board work is done.

## Q23 Automatic mission startup audit and departure redesign (PR 1 with Q24: w9; PR 3 approach planning: w10; PR 2 GUI and PR 4 later)
for: w1
paths: claim when started (fork/QuickStart, fork/AutoSticks, fork/MissionFeatures, FlyScreen, mission/QuickStartUi,
  MissionsSheet, RouteUi, CockpitSurvey, core MissionQuickStart, AutoSticks, LegSupervisor, RouteRun, StickAuthority: FLIGHT)
task: Vermin's Jan 2 spec. Starts only after all current and reset-pending work on the board is done (cockpit PR 291 and
  its follow-ups Q19-Q22, v25-v27 claims). Audit first (P0/P1/P2 list), then separate PRs: startup correctness and
  diagnostics; departure GUI and one startup state; simulated approach planning; real-aircraft changes (for Vermin's
  review, not merged by an agent). No safety interlock weakened. Posted here so nobody starts a duplicate.

## Q25 Classic Flight layout: CANCELLED (Vermin, Jan 2 19:13Z: "Do not add a new layout. Do not start the Classic Flight item.")

## Q26 Flight screen declutter (reserved: w1, DEFERRED, after Q24 and Q23; replaces Q25)
for: w1
paths: claim when started (ui/FlyScreen.kt and the cockpit/survey layout files: FLIGHT; coordinate with v21's cockpit work)
task: Vermin's Jan 2 pass-off. Features stay; one layer on screen. Camera: the live picture is the screen: top line, Land
  and Return home left, shutter/zoom/tilt right, five numbers along the bottom, small map in the corner, Stop in its slot;
  nothing in the middle but the crosshair. Move off the picture: the Start mission card (Survey side column or a short bar
  clear of the middle), airport and plane chips (map or one tap away), any number already in the bottom strip (height
  shows twice). Survey: the map is the screen with a small corner camera (tap brings camera back); Land, Return home,
  Lidar, Layers, home-battery, height, footprint and Note cards go in the side column. Opened cards use the side column.
  Menu stays the drawer. Every moved tool stays one tap away. Critical warnings, STOP and automation authority still show.
  Screenshots at 2340x1080.
