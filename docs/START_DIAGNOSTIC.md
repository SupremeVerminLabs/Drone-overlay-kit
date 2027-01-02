# Start diagnostic and startup state (Q24, Q23 PR 1)

On Vermin's real Mavic Air 2 (Jan 2 2027), holding **Start mission** filled the bar and reset it with no countdown, command or
message. The separate Take off worked. PR 301 found the main cause: the Air 2's remote reports its sticks only when one moves,
so old stick reports refused every hands-off start, and the refusal was only a short pop-up. This page covers what was added
after that so a start that doesn't happen always says why, and what the investigation found.

## What the pilot sees

The **Start mission** card shows the last hold or attempt at the top, until the next one:

- *The hold didn't start it* with the reason (finger lifted before 1 s, slid off the bar, a check changed during the hold,
  the app left the screen, the card closed). Nothing was sent.
- *It didn't start* with the runner's refusal (for example "Move one stick a little and let go…"). Nothing was sent.
- *It didn't start or finish* after a run that ended, with why and who has the sticks.
- *Last start: Completed* (or another state) otherwise.

**Details** opens the diagnostic page:

| Line | What it says |
|---|---|
| Hold | Accepted, or cancelled and why, with the time |
| Blocking | The card's first blocker, the refusal, or the arming check the run is waiting for |
| Start request | When the runner received it, which attempt, refused or not |
| Countdown | Not started, seconds left (nothing is sent during it), finished, didn't run |
| Drone's answers | DJI's take-off answer (accepted, refused with DJI's words, no answer) and the automated sticks' last error |
| Control | The automated sticks' state: never asked on, asked on and not confirmed off, confirmed on by the drone, read back off |
| Mission | The startup state below and its detail |

Then the timeline, newest first, and **Copy timeline**: a redacted text copy (seconds since each request, no time of day, no
coordinates) to the phone's clipboard. Nothing is sent anywhere by the app, so it works in Local data mode too. The timeline is
kept in memory for the life of the app (the newest 400 lines).

"You have the sticks" is said only with evidence: virtual sticks were never asked on in that attempt, or a read-back showed
them off after it ended. Otherwise it says they aren't confirmed off yet and to press the remote's pause button if the sticks
don't respond.

## One startup state (core/MissionStartup.kt)

Mission loaded · Manual guidance · Checking readiness · Blocked · Ready · Taking off · Stabilizing · Requesting control ·
Control confirmed · Approaching first point · Executing mission · Stopping · Pilot control · Completed · Failed.

Worked out only from what the app requested (the attempt), what DJI answered and what telemetry shows:

- A route session on its own is **Manual guidance**, never *Executing*.
- Virtual sticks asked on is **Requesting control**. **Control confirmed** needs the drone's answer plus a read-back (the
  guard reaches Neutral only after both).
- The 5-second warning is **Ready** ("Nothing sent yet").
- After a stop, **Stopping** until a read-back shows virtual sticks off; then **Pilot control** when the pilot ended it (STOP,
  a stick, pause, return home, the mode switch) or **Failed** when a fault or check did. A quiet link is never counted as the
  pilot's doing.

The timeline (core/StartTimeline.kt) records; it never decides anything about flying. Screens only show what core decides.

## Investigation (Vermin's order, on main after PR 301)

1. **Hold gesture (Compose).** The bar tracks only the finger that started the hold; a second finger changes nothing and
   lifting the first cancels. Its pointer handler is keyed on `enabled` and the gate only, and its callback and key are read
   through `rememberUpdatedState`, so telemetry redrawing the card doesn't restart it. The card's key while Start is on is an
   empty list, so it doesn't change with the numbers. A blocker that flickers in and out (from a telemetry-driven check) turns
   Start off and cancels the hold: correct, and now recorded. One ordering gap was closed: after Start turned off mid-hold,
   the frame loop could start a new hold on the next frame without a new touch (no command, but a stale fill and a wrong
   "card closed" line). It now checks the finger and `enabled` after every frame wait.
   **Layout under the finger:** the bar cancels a hold when the finger's position leaves it ("slid off"). If anything above
   the bar on the card grows or shrinks during a hold, the bar moves under a still finger and the hold ends that way. The
   first CI run of StartDiagnosticDemoTest caught exactly this in this PR's own note (it changed as a hold began); the note is
   now sized by the last hold that ended. The card's warnings note can still change with telemetry (take-off weather and
   airspace notes) and would do the same: if the diagnostic shows "Finger slid off the bar" with a finger that didn't move,
   that is the cause. Not changed here.
2. **Exactly once.** `HoldGate.tick` returns true once per press, then waits for the answer; a refusal (`FAILED`) needs a new
   press. Shown by StartHoldTest with the parent redrawn every frame and with two fingers.
3. **Early returns.** Every refusal in `QuickStartRunner.start` now goes into the timeline and onto the card (open a mission;
   lockout clear refused; `prepareQuick`: sticks off centre, link quiet, sticks never seen; route into the ground; route
   couldn't start). After the take-off: DJI refused, no answer in 5 s (the run keeps watching for lift-off, as before),
   didn't take off, arming checks not met in 20 s, the approach refused: each ends the run with its reason on the bar and in
   the timeline. A start while a run is already under way is noted.
4. **Ground-only checks after a manual take-off.** None found: the card's take-off check, weather and airspace notes apply
   only on the ground; the rest (battery arm level, lockouts, scan running, landing or going home) apply in the air too.
5. **Virtual sticks.** Enabling waits for DJI's answer and then a read-back; a refusal or a failed read-back faults the guard
   with DJI's words, which ends the run with that reason. Now also shown on the card.
6. **Mission state and telemetry.** Telemetry updates the takeoff check and the ground check each sample; neither resets the
   open mission or a running route. The ground answer can change as heights arrive, which can turn Start off (recorded).

No further root cause was shown after PR 301 in code or in the demo. What DJI's own SDK does on the real Air 2 (the take-off
answer's timing, virtual sticks' answers) still needs DJI's simulator (FLIGHT_TESTS QS9) before another powered flight.

## Tests

- `core/src/test/.../MissionStartupTest.kt`: mocked SDK sequences (missing take-off answer, delayed telemetry, missing
  controller reports, rejected authority, stale virtual-stick read-back, a failed start then a new attempt, STOP or a stick in
  every phase).
- `core/src/test/.../StartTimelineTest.kt`: change-only lines, bounds, redacted export.
- `app/src/androidTest/.../StartHoldTest.kt`: the real hold bar with the parent redrawn every frame and several fingers.
- `app/src/androidTest/.../StartDiagnosticDemoTest.kt`: demo drone at 2340 x 1080, telemetry changing every sample, two
  fingers: one hold makes one start request, Stop, read-back off, the card's diagnostic (screenshots `startdiag_*`).

Demo and unit tests only. None of this has been tried on a real drone.
