# Practice without a drone

Astra pack 13, round 3, frames 09 to 12. Three short exercises on a made-up site, then a review, so a pilot can rehearse
before connecting a drone (for example after an update).

Open it from **Menu › Missions › Full survey mode › Revisit › Practice without a drone**. The row only shows while no real drone is
linked to the phone and the phone isn't a second phone; if a drone links while practice is open, practice closes at once.
Demo mode on or off doesn't matter.

## What it never does

- It talks to no drone. The screen (`app/.../ui/PracticeUi.kt`) takes no drone source and calls nothing that reaches an
  aircraft; the exercises run in `core/.../Practice.kt` on the phone's frame clock. No DJI call, no command, no network.
- The answers it shows ("return request acknowledged", "halt confirmed") are simulated and say nothing about how a real
  aircraft behaves. The screen says so on its violet DEMO frame and badge.
- What the pilot did stays on the phone: one line (date and how many exercises were done) in the app's own private
  preferences. The app has backup off, so it isn't copied anywhere either.

## The exercises

Each one teaches what the real app does, using the app's own rules and numbers rather than the pack's illustrative ones.

1. **Edge of the saved heights.** The practice drone flies east over a 5 × 4 grid where two cells have no saved ground
   heights. Past the edge the height card's title changes from ABOVE GROUND to ABOVE TAKE-OFF (the same sum as the flying
   screen's gauge, `AboveGroundGauge` and `GroundHeight`). The pilot shows the coverage limits and answers what the number
   now measures: height over the take-off spot only, with any hill or dip below not counted.
2. **Time to head back.** A practice battery falls quickly from 41%. The banner is the flying screen's own battery warning
   (`FlightSafety.warnings`: "time to head back" at 30%, "land or return home now" at 20%), and the bar shows the home
   battery gauge's line (`HomeBatteryGauge`, estimate plus its spare). The pilot holds Return home with the same hold bar
   and hold time as the flying screen (`HoldBar`, `HoldGate`, 1 s); letting go early, sliding off or the app going to the
   background cancels it and nothing happens. The review notes at which warning the hold landed.
3. **Stop an automated move.** A practice move runs along a line. STOP (red, bottom right, the pack's 146 × 48 slot) is one
   tap, as in Automated sticks. If the move reaches the end first it counts as missed and starts again.

STOP in exercise 1 or 2 ends the practice at once ("Simulated halt"), with Start again and Close.

Practice time runs in frame steps of at most 100 ms, so it pauses while the app is in the background instead of jumping
ahead.

## Review

Four rows (the edge, the return hold with battery and timing, the STOP with taps and time, and "Simulated response:
practice only") and What to remember, built from the same constants: the 30% and 20% warnings, DJI's own low-battery
return (the app shows it and never starts it), the 1 s hold, STOP and the remote's sticks and pause button, and that a real
request can fail or time out. Repeat practice starts again from exercise 1.

## Tests

- `core/src/test/.../PracticeTest.kt`: offered only with no real aircraft and not as a second phone; the height card title
  at the edge; the battery warnings and gauge come from the app's own functions; timing of the hold; STOP is one tap; a
  missed move; STOP elsewhere ends the practice; time pauses after the app was away; the review rows; the saved line.
- `app/src/androidTest/.../PracticeUiTest.kt`: the three exercises and review on the emulator's 780 × 360 dp screen, an
  early release sends nothing, STOP ends practice from any exercise.

## Not in this first slice

- A more visible entry point (the main menu, or after an update) needs `Panels.kt`, which another agent holds.
- The pack's aerial vineyard picture is not used: the site is drawn as a plain grid.
