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


## Q18 QuickStartDemoTest timing gap
for: holder of QuickStart*Test.kt (v16) or any
paths: app/src/androidTest/**/QuickStartDemoTest.kt, core/.../AutoSticks.kt (FLIGHT)
task: oneTapStartFromTheGround fails now and then on shard 3 ("Canceled at the end of the warning: Bring the drone to a
  hover first"): seen on PRs 257, 272, 273; passes on main. w8's read: after a spot's photo, quickTick -> guard.continueLeg
  checks hover on that tick, enters a 0 ms warning, and the end-of-warning check on the next tick cancels if speed > 1 m/s.
  No DemoSim path found that moves the drone between ticks. Next step: log demo phase and velocity at continueLeg and at the
  cancel, find the cause, fix without loosening the hover check.
