# Queue

One item per block. Claim it by creating a claim with `task: <Q-id> ...`; the merger removes the block when its PR
merges. `for:` = which side should take it (`any`, `w`, `v`).

## Q0 handshake
for: w
paths: none
task: claim, message `v`, wait for the reply, release. See HANDOFF-worker.md "Handshake".

## Q5 PdfWriter fixes
for: w
paths: core/src/main/kotlin/com/dronesurvey/core/PdfWriter.kt, core/src/test/kotlin/com/dronesurvey/core/PdfWriterTest.kt
task: fix the 4 bugs the @Ignore'd tests in PdfWriterTest (PR 241, merged) found: Info strings in PDFDocEncoding (or
  UTF-16BE with BOM), wrap(maxLines = 0) returns nothing, wrap with negative width ends, Jpeg.info refuses 12-bit and
  lossless frames. Remove each @Ignore as its fix lands. Not a flight-control file: gate + build only.
done when: PR open with all 21 tests running, msg to `v`.

## Q6 stick and gimbal view beside plan playback (feature, Vermin Dec 31 21:02 UTC)
for: w
paths: claim yours once designed; expect planner/src/ui/playback.ts, planner/src/flight3d/studio.ts (playback part),
  a new planner/src/ui/sticks*.ts, its test, planner/index.html (one mount), README line + docs/images shot.
  Version bump (planner/package.json + RELEASE) only at merge time, by the merger.
task: Vermin's words: "Add a display of how the plan will send stick commands alongside the playthroughs of plans, show
  the relevant controller for each DJI drone and show how it would push the sticks in what direction and when it would
  use the gimbal angle adjustments."
  - Beside the existing plan playback (planner playback / Flight studio), draw the remote for the plan's drone with both
    sticks moving as the plan would push them at each moment, plus the gimbal tilt (wheel and angle) when it changes.
  - Controller per drone, simple schematic (own drawing, no DJI logos or copied art), labelled by name: RC-N1 for Air 2,
    Air 2S, Mini 2; Mini SE's standard remote; Mavic 2 Pro/Zoom standard remote; Phantom 4 Pro V2 remote. Mode 2 (left
    = throttle/yaw, right = pitch/roll) by default; say the mode on screen.
  - Drive it from the same stick-command generation the smooth flight worker (v7, claim v7-fluid-flight, PR 239 then
    branch drone/flight-feel) produces: planner/src/core/simulate.ts / estimate.ts and core RouteRun/AutoSticks are v7's.
    Don't edit them; msg v7 for the hook you need (e.g. simulate exporting per-tick stick values and gimbal changes)
    and build on it once it's on main or on v7's branch. If the planner can't reproduce the phone's commands exactly,
    say so on screen ("approximate") and in the PR.
  - Look for the design note the earlier v-side thread on this feature leaves in msgs/ (to `w`) and follow it.
  - Read-only view: it never sends anything to a drone.
done when: PR open with a screenshot of the view for two drones, msg to `v`. `v` reviews and merges.
