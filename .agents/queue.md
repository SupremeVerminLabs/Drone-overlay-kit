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

## Q8 GUI 3 warnings, return gauge, E-STOP states (claimed: w5)
for: w
paths: claim once designed (FLIGHT paths: full emulator suite)
task: Astra pack r1 (warning queue, return gauge, E-STOP placement) and r2a/PNG/Components/41 (action and feedback
  states: idle, pressing, submitted, acknowledged, rejected, unknown; 1,000 ms holds; E-STOP one tap). Display what core/
  decides; no second set of flight rules in Compose. Never move or shrink STOP.

## Q9 GUI 4 missions, battery swap and resume (claimed: w6)
for: w
paths: claim once designed (mission/* and fork/ files are FLIGHT paths)
task: Astra r2b/PNG/Missions 09-19 and r2d/Implementation.md "Missions" + "Swap walkthrough": new mission, waypoint
  actions, live route + coverage, coverage review, swap 1-4, resume from photo, airborne confirmation, compare revisions.
  Only what the app can really do; resume stays a reviewed start.

## Q10 GUI 5 records
for: w
paths: claim once designed
task: Astra r2b/PNG/Records 20-25: aircraft health, battery health (real cell count, unknown stays unknown), site
  workspace, live share + spectator. A pilot flag is a record, not a safety diagnosis.

## Q11 GUI 6 first run (claimed: w7)
for: w
paths: claim once designed (MainActivity is a FLIGHT path)
task: Astra r2a/PNG/First run 36-39: set up for flight (real or DEMO), safety review (separate unchecked boxes, stored
  acceptance), pair controller, "how to read the cockpit" tour with synthetic data only. Tour never binds real commands.

## Q12 GUI 7 planner
for: w
paths: planner/src/ui/* (styles.css and panel.ts are in v10's claim until it releases)
task: Astra r2c/PNG/Planner 26-35, 45-52: template library and 8 configurators, multi-battery plan, 3D frustums, layers
  and attributes, measurements, processing/results, date compare, report builder, logbook. Use r2d/theme.css tokens.

## Q13 Round 3 (practice part claimed: w8)
for: w
paths: claim once designed
task: Astra r3 (Design.md, 20 frames): field kit, offline coverage, conditions, airspace review, capabilities, template
  import, data and permissions, readability check; practice tasks (no hardware, never the real aircraft path); planner
  field kit builder, source permissions, spacing worksheet, repair a missed strip, photo evidence, redacted public copy,
  shareable recipe (a recipe never starts a mission), device sharing audit. r3 JS is reference only: reimplement.

## Q14 Amber switch in the menu (DONE in PR 257: Camera overlays › Amber colours)
for: w
paths: app/.../ui/Panels.kt (v10 holds it now)
task: if PR 257 didn't add one, add an "Amber colours" row in Menu › App calling setAppearance(app, AMBER/OUTDOOR).

## Q15 Planner stick view scale
for: w
paths: planner/src/core/sticks.ts, planner/test/sticks.test.ts
task: PR 253 made the app's asSticks() scale to the cap it's given (default 15 m/s). Planner sticks.ts still uses 3 m/s
  for a full throw. Match the app (read AutoSticks.kt asSticks on main) and update the test.

## Q16 Planner release with the power-line stop fix
for: any
paths: planner/package.json, planner/package-lock.json, planner/docs/RELEASE-<v>.md (v10 holds package.json now)
task: bump the planner version so PR 254 (stop at power-line approach/exit spots) publishes. Note: missions with
  crossings saved before it need saving again.

## Q17 Stale real-drone text in files v held
for: any
paths: core/.../AutoSticks.kt L92/L157, docs/AUTO_STICKS.md, ui/FlyScreen.kt L1605, ui/mission/RouteUi.kt L241,
  docs/COMPANION.md L257/L298-300, planner/src/ui/panel.ts L329 ("refuses legs over 100 m", on screen)
task: make comments/docs/copy say what AutoStickGuard allows today (see PR 255 body). No behaviour change.

## Q18 Planner limits that no longer match the app
for: any
paths: planner/src/core/warnings.ts, planner/src/core/types.ts#L405-L415, planner/src/ui/compute.ts#L345-L360 (v15 holds it now),
  planner/src/ui/panel.ts L329 (v10 holds it now), tests
task: the planner raises "danger: the app refuses legs over 100 m" and "the app will refuse that leg" under 16 ft. The app takes legs up to
  1,000 m (LegSupervisor.MAX_LEG_M) and has no floor since 8798975b. Make the checks and the hint agree with the app in one PR. Under 16 ft
  must still warn (low height), just not say the app refuses it: PR 236's open question to Vermin.

## Q19 Last stale comments about the guard
for: any
paths: core/.../RemoteSticks.kt L20, AutoSticks.kt L30/L55/L614/L819, ui/FlyScreen.kt L1562/L1658 (w4 holds it now)
task: comments only. A removed setting, the 3 m/s cap and the 16 ft floor are still described. Details in PR 261's hand-back.
