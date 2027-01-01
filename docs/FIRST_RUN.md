# First run

Astra pack 13 frames 36-39. Code: `core/FirstRun.kt` (steps, safety items, pairing lines, tour text and made-up numbers),
`app/ui/FirstRunUi.kt` (screens), `MainActivity.kt` (when it shows), `data/Settings.kt` (what is stored). Tests:
`core/src/test/.../FirstRunTest.kt`, `app/src/androidTest/.../FirstRunAppTest.kt`.

## Who sees it

- **New installs only.** "New" means nothing saved in the app's settings yet. Settings saved by a version from before first
  run have no first-run flag and count as finished, so an update never sends an existing pilot through it
  (`FirstRun.doneOnLoad`). Emulator tests seed settings before they start the app, so they go straight to the flying
  screen as before.
- **Never over a real drone in the air:** while a real drone reports flying, MainActivity shows the flying screen (with
  STOP, Return home and the rest) instead; first run comes back on a later start if it wasn't finished.
- A phone joined as a second phone shows the second-phone screen, as before.

## Steps

1. **Set up for flight (01 / 04):** *Set up my drone* turns demo mode off, *Explore DEMO* turns it on (the same switch as
   Menu › Settings › Demo mode). *Not now* ends first run without accepting anything: the flying screen then shows the
   existing safety notes, which still block every flight command until "I understand".
2. **Safety review (02 / 04):** one unticked box per item; *Accept and continue* stays off until every box is ticked on
   its own. The items restate the app's safety notes and rules: line of sight, 400 ft, people and airports, local rules;
   untested app, first flights low, slow and close with DJI Fly as backup; estimates (footprint, pins, ground heights,
   power lines, range) can be wrong; automated moves can't be trusted to stop for obstacles; any stick, pause or Return
   home ends an automated move, a weak or lost link hands control back, and STOP only asks for a halt; DJI fly zones stay on
   and automated flight stops on low battery. Accepting sets the same `safetyOk` flag the flying screen already checks
   before any command, plus the review's version (`safetyVer`, now 1) and the phone time (`safetyAt`). Ticks are never
   saved half-done. The full notes stay in Menu › Safety › Safety notes.
3. **Pair the remote (03 / 04, real drone only):** the plug-in steps and what the app's existing remote handling reports
   (waiting, Android gave the remote to another app, DJI Fly still has it, connected with the drone's model name). The only
   action is *Use remote here*, the same request as the flying screen's banner (Android's USB prompt). *Continue without the
   drone* or *Use DEMO instead* move on. Nothing here takes off or sends a flight command.
4. **How to read the flying screen (04 / 04):** a drawing of the flying screen with made-up numbers (`FirstRun.TourFixture`),
   labelled DEMO / SIMULATED, with four cards: battery to get home, warnings, the one-second holds, STOP. Each card rings its
   part of the drawing. Its STOP and hold are drawings, not buttons; the only buttons turn pages (Back, Next, Skip tour,
   Start again, Finish tour). The last card also asks about crash reports (off until the pilot says yes; Menu › Settings too).

Back (the arrow or Android's back) goes to the step before. Where first run stopped is saved (`firstRunStep`) and resumes
there, except that a step past the safety review without a stored acceptance goes back to the review.

## Existing acceptances

Pilots who accepted the old single "I understand" keep that acceptance: nothing asks them to tick the new boxes, and
nothing blocks flying for them (v13's call on the board, Jan 1, until Vermin decides). `safetyReviewVersion` is 0 for them;
a later change could ask them once if Vermin wants that.

## Not done yet

- Menu entry to replay the tour (Menu is in files other agents hold).
- Measured anchors for the tour cards on the real flying screen: the tour is its own drawing so it can never bind a real
  control.
- The setup frame's photo; the screen shows the drone icon instead.
