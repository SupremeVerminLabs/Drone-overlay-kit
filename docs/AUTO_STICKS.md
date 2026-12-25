# Automated sticks (feature fork, pre-alpha)

The app moves the drone with DJI Mobile SDK v4 **virtual sticks**. Built for the pilot's scan plan (Dec 24): a 5-second
warning with a stick preview before anything is sent, a steady remote link required, and lockouts that only a person clears.
Rebuilt to Astra pack 05 (project files `dronesurvey-astra-05/`): one supervisor with 15 states, the drone's own read-backs as
the only proof of what it's doing, and one leg to a reviewed scan spot. Earlier rules from the pilot's research spec (Dec 23,
`dronesurvey-spec/research-and-build-spec.md`, S1 to S19) still hold. **Never tried on a real drone or in DJI's simulator, and
not flight-ready until the simulator stages below pass on the drone you fly.**

What runs where in this build:

| | Demo drone | DJI simulator (real drone, motors off) | Real drone in the air |
|---|---|---|---|
| Axis checks (short timed moves) | Yes | Yes | No (arming is refused) |
| One leg to a scan spot | Yes | No (shown in shadow) | No (shown in shadow, never sent) |

Code: `core/StickAuthority.kt` (the 15-state contract, checked against pack 05's 20 traces in `StickAuthorityTest`),
`core/AutoSticks.kt` (`AutoStickGuard`, the one owner of every state change, `AutoSticksTest`), `core/LegSupervisor.kt` (one
leg: review, turn, fly, brake, settle), `app/drone/DjiSticks.kt` (the only DJI calls), `app/fork/AutoSticks.kt` (runs the guard
10 times a second against the drone's answers), `app/fork/AutoSticksUi.kt` (panel and overlay). Demo test:
`AutoSticksDemoTest` on the emulator.

## What DJI's SDK allows (checked Dec 24 against dji-sdk-provided 4.18 and DJI's v4 reference)

- **Waypoint missions are not supported** on Mini 2 or Mavic Air 2 (DJI's WaypointMission reference). Virtual sticks are the
  only way an app can move these drones.
- Virtual stick commands have to arrive **5 to 25 times a second**; if they stop, the drone hovers until the next one. The
  app sends 10 a second. DJI's limits: 15 m/s horizontal, 4 m/s vertical. The app's own limits are much lower: 3 m/s
  (6.7 mph) horizontal, 1 m/s vertical, 30°/s turning; the test moves use 1 m/s or less.
- The **signal-loss setting** (`ConnectionFailSafeBehavior`: hover, land, return home) can be read and set on Mini 2 and
  Mavic Air 2. The app can't act after the link is lost: the drone's own setting decides. DJI doesn't document how long a
  "hover" lasts before low battery takes over; check in DJI Fly or on the bench.
- Whether the RC-N1 reports its stick positions through v4 (`RemoteController.setHardwareStateCallback`) is unconfirmed.
  If it doesn't, the panel shows "not reported" and automation stays off on that remote (pack 05: missing stick data is
  never treated as centred). The manual guide still works.

## What the research spec adds (developer reports, not DJI statements)

- **The pilot's sticks go dead while virtual sticks are on.** So the app watches the remote's sticks itself and stops on any
  touch over 5 % (S8), and keeps virtual sticks on only while a move runs.
- **If the phone, cable or app dies mid-move, the sticks can stay dead.** The escape: flip the remote's mode switch to Sport
  and straight back to Normal. The app shows this on every lockout, and loudly if virtual sticks don't switch off within
  1 second (S10). Practise it on the bench before any real automated move.
- **Mini 2 is a go/no-go**: one developer got no movement at all. If it doesn't move in the simulator, Mini 2 stays manual.
- Moving the mode switch ends DJI's virtual stick session, so the app locks if it changes mid-move.
- Settings reset on every reconnect, so the app sets velocity / body / turn rate / advanced mode each time before enabling.


## The states (pack 05 contract)

Off → Not armed → Armed → Warning (5 s) → Enabling virtual sticks → Neutral → Moving → Braking → Releasing → Arrived →
Captured (leg only), with Canceling, Control unconfirmed, Locked and Land first. **Only Moving may send anything but zero.**
Neutral and Braking send zero; every other state sends nothing.

## The rules

1. **Off by default.** Turning it on is a 1-second hold (safety notes read first). Turning it off never clears a lockout, and
   a lockout is saved at once: it's still there after a restart.
2. **Arming** is a hold and needs: flying (never takes off), 16 ft up, battery over 50 %, GPS 4+, a home point, the link at
   70 %+ **both ways** (one direction missing counts as missing), the flight controller's reports arriving (receipt time,
   under 1 s), the remote reporting its sticks within 1 s and centred (no report is never "centred"), the signal-loss setting
   read in the last 15 s, virtual sticks **read back off** in the last 6 s, and nothing DJI is doing. On a real drone outside
   DJI's simulator arming is refused in this build.
3. **Starting** is a hold bound to one run (one axis check or one leg). Then the 5-second warning with a beep each second,
   NEXT MOVE (the preview) and LAST SENT (zero). Virtual sticks stay off; nothing is submitted. STOP here: "Canceled. No motion
   submitted."
4. After the warning every check runs again. The open run is written to storage, virtual sticks are asked on, and the app
   waits for **the drone's read-back** (not just its yes). Then at least 0.2 s of zero and two answered zeros, then Moving.
5. Leaving the run in any way bumps an epoch: anything still in flight from the old run is dropped at the send boundary. After
   any gap over 0.3 s the next command is zero. A command with no answer in 1 s is a fault.
6. Release: a zero, virtual sticks asked off, then read back, again every second, until the drone says off. No answer in 4 s:
   **Control unconfirmed**, STOP stays on screen, and the panel shows what to try (pause button first; the mode-switch flip is
   shown as unverified for these drones).
7. **Any weak moment** (under 40 % either way) during a run stops it and locks. **Weak for 5 seconds** after a run, a lost
   link, a flight controller that stops reporting, or a **second lockout in one flight**: **Land first**. That clears only when
   the drone reports it's on the ground, motors off, virtual sticks read back off; then hold to clear.
8. Other stops: the pilot touching a stick (over 5 %), pause, return home or the mode switch (latched the moment the remote
   reports them, so a quick press counts), DJI starting return home or landing, battery at 35 %, GPS under 3, a fly-zone notice,
   the app leaving the screen or losing focus (revoked at once, not on the next tick), switching demo on or off, a USB change.
9. Commands never push down below 16 ft or up past 400 ft; caps 3 m/s, 1 m/s up/down, 30°/s turning.
10. One guard per drone kind: landing the demo drone can't clear a real drone's lockout.

## One leg (demo only)

With a guided scan running, the panel's **One leg** card reviews the scan's current spot: spot n of N, pass, distance and climb.
The straight path plus braking room is sampled every metre against the scan area (widened just enough to take in every spot);
on a real drone the ground under the spot must be known from lidar. The leg turns to face the spot (20°/s), flies at up to
2 m/s, slows so it can stop 1.5 m short, cancels if it drifts 5 m off the line, stops getting closer for 6 s or runs past its
time budget, and arrives within 1.5 m. It releases virtual sticks and waits: the leg is complete only when the photo at that
spot is saved. The next spot needs its own review and hold. A changed plan (re-measured heights, moved corner) cancels a leg.
On a real drone the card shows what the leg would send right now ("Shadow"), and nothing is sent.

## Planner missions (demo only)

A mission opened from the Windows planner (`.dsmission`, [MISSION_FORMAT.md](MISSION_FORMAT.md)) runs as a guided route, so
the **One leg** card reviews its next waypoint exactly like a scan spot: spot n of N, distance and climb, plus what the plan
asks for on arrival. Each waypoint is one leg, one review, one hold. Every rule above is unchanged: off by default, arming and
starting holds, the 5-second warning and preview, stick-touch stop, the weak-link lockout, hover fallback, Land first, and
shadow only on a real drone in this build.

- The leg flies at the leg's own walking pace (at most 4.5 mph), whatever speed the file asks for; the 6.7 mph cap,
  2.2 mph vertical and 30°/s turn limits can't be raised by a file.
- A waypoint below 16 ft or above 400 ft above takeoff is **refused at review**, never moved to fit.
- The flight boundary is the outline around the planned takeoff and every waypoint, widened by 33 ft (10 m); the path and its
  braking room must stay inside it, and the drone must start inside it. A leg longer than 328 ft is refused.
- The next leg never starts by itself: a photo waypoint completes when its photo is saved; one without a photo completes once
  the drone has held it for its hover time. Then arm and review again.
- **Takeoff check** (FEATURE_FORK.md, "Takeoff check"): when the drone isn't where the mission expects to take off, legs are
  refused until the pilot either flies to the first spot by hand (the drone's read-backs within 16 ft across and 10 ft up or
  down, held 2 s) or holds the override. The check reaches the supervisor as `StickInput.routeBlock`, which can only add a
  refusal, at review and again at the end of the warning; the override lifts that one refusal and nothing else. Missions made
  in the field (New mission) go through exactly the same review.

## Demo mode test (no drone)

Menu › Tools (test build) › Auto sticks. **Demo tests** row: Weak link, Lose link (the demo drone stops reporting, then after
3 s does its signal-loss setting) and Nudge sticks.

1. Hold to turn on. Control checks list each condition with its age. Hold to arm: the demo drone stops circling.
2. Axis check › Forward 6 ft › Hold to start: "Warning: 5 s. Nothing sent yet." Then Enabling, Neutral, Moving, Braking,
   Releasing, "Axis check done". LAST SENT shows the last command and when the demo drone answered.
3. Start again and tap STOP during the warning: "Canceled. No motion submitted."
4. Start again and tap Weak link: Locked. Turn it off within 5 s, hold to clear, arm again. Leave it on 5 s: Land first.
5. Start again and tap Lose link: Land first. Turn it off: the demo drone flies home and lands, and the lockout becomes one you
   can clear.
6. Start a guided scan, take off in demo, arm, One leg: review the spot, hold to start the leg, watch it fly and stop. Take the
   photo: "Spot saved".
7. Run log shows each state change with its time and cause.

## Test stages before any real automated flight

1. **Fake drone:** `StickAuthorityTest`, `AutoSticksTest` and the demo test. Passing on every build.
2. **Simulator, axis checks:** every direction correct 10 times in a row on each drone. If Mini 2 doesn't respond, it stays
   manual.
3. **Simulator, faults:** stick touch, pause, STOP, cable pulled, app killed (must come back as Land first), mode switch, remote
   off, the link weak. Correct stop 10 times each; note how long the drone takes to hover and to start its fail-safe.
4. Then a build that allows real axis checks, open field only. Legs on a real drone come after that, in a later build.

## DJI simulator bench steps (props OFF)

Propellers removed, drone on a table with GPS, remote plugged into the phone, DJI Fly closed. Mavic Air 2 first, then Mini 2.

1. Demo mode off. Wait for "Connected to DJI Mavic Air 2" and a home point.
2. Menu › DJI simulator, hold to start. Take off (hold), climb past 30 ft with the left stick.
3. Tools › Auto sticks › Hold to turn on. Check Control checks: both link directions, the flight controller and your sticks
   all fresh; virtual sticks read back off. If "Remote sticks" says not reported, automation stays off on this remote; note it.
4. Check **If the signal is lost completely** matches DJI Fly. Change it to Hover (hold): the chip moves only when the drone
   reads it back. Set it back.
5. Hold to arm. Axis check › Forward 6 ft › Hold to start. After the warning the drone moves about 6 ft and stops. Repeat with
   Right (it must go right) and Turn right 90°.
6. During a warning, touch a stick: disarmed. During a move, press pause: Locked. That's one lockout; clear it. Another fault
   now gives Land first; land in the simulator and check it becomes clearable only with the motors off.
7. During a move, pull the phone's cable: Land first at once. Plug back in and check the drone's own signal-loss setting ran.
8. During a move, press the phone's Home button: canceled at once. Force-stop the app mid-move and reopen it: Land first.
9. Read the Run log after each step. Land, stop the simulator, restart the drone before any real flight.
