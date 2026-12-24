# Automated sticks (feature fork, pre-alpha)

The app moves the drone with DJI Mobile SDK v4 **virtual sticks**, one short move at a time. Built for the pilot's scan plan
(Dec 24): a 5-second warning with a stick preview before any automated move, a stable remote link required, and a weak-link
hover that locks automation until the pilot restarts it by hand. **Never tried on a real drone or in DJI's simulator yet.**

Code: `core/AutoSticks.kt` (the rules, unit-tested in `AutoSticksTest`), `app/drone/DjiSticks.kt` (the only DJI calls),
`app/fork/AutoSticks.kt` (runs the rules 10 times a second), `app/fork/AutoSticksUi.kt` (panel and overlay). Demo test:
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
  If it doesn't, the panel shows "not reported" under Your sticks and stick-override detection is off; the pause button,
  STOP on screen and the hover-on-silence rule still work.

## The rules (all in `AutoStickGuard`)

1. **Off at every app start**, not saved. Turning it on is a 1-second hold (and needs the safety notes read).
2. **Arming** is a hold and needs: flying (never takes off), at least 16 ft up, battery over 30 %, GPS level 4+, home point
   recorded, remote link 60 %+ both ways, the signal-loss setting read, sticks centred, nothing DJI is doing (return home,
   landing, fly-zone notice). Armed disarms itself after 3 minutes without a move.
3. **Starting a move** is a hold. Then a **5-second warning**: "Moving in 5 s", with **Next move** (the preview: where the
   automation will push the sticks) and **Sent now** (the live sticks: zero, because nothing is sent yet). Virtual sticks
   stay off during the warning, so the remote's sticks keep working.
4. After the warning the app checks everything again, switches virtual sticks on, sends the move for its time, sends zero
   for 0.6 s so the drone brakes, then switches virtual sticks off. Each move in a plan gets its own 5-second warning.
5. **STOP** (a plain tap, on the panel and on the overlay) hovers and disarms at once.
6. **Weak link** (under 30 % either way) during a warning or move: zero sticks at once (the drone hovers). Back within
   5 seconds: the move is cancelled, still armed, never resumes by itself. **Weak for 5 seconds: locked.**
7. **Locked** also on: the drone stops reporting or disconnects, the pilot moves a stick (over 15 %) or presses pause or
   return home on the remote, DJI starts return home or landing, low battery, GPS under level 3, a fly-zone notice, the app
   leaving the screen, switching demo on or off, or any refused command or missing answer. Locked means virtual sticks off
   and nothing sent; it takes **Hold to clear the lockout** and then **Hold to arm** again (the manual restart).
8. Moves never push down below 16 ft above takeoff or up past 400 ft; they just stop climbing or sinking there.

## Demo mode test (no drone)

Menu › Tools (test build) › Auto sticks. The demo drone hovers when you arm. The panel's **Demo tests** row has Weak link,
Lose link (the demo drone stops reporting, then after 3 s does its signal-loss setting) and Nudge sticks (a pretend stick
touch).

1. Hold to turn on, Hold to arm: the demo drone stops circling.
2. Pick Forward 6 ft, Hold to start: "Moving in 5 s", Next move shows the right stick up, Sent now stays centred.
3. After 5 s it moves about 6 ft, stops, and says Done. Try each test move; turns keep the nose moving, sideways moves don't.
4. Start again and tap STOP during the warning: Stopped, nothing moved.
5. Start again and tap Weak link during the warning or the move: "Weak link: hovering", then Locked after 5 s. Turn Weak
   link off, Hold to clear the lockout, Hold to arm.
6. Start again and tap Nudge sticks: Locked ("You moved the sticks").
7. Set the signal-loss setting to Hover, start a move, tap Lose link: Locked at once; the demo drone hovers. Repeat with
   Return home: it flies home after 3 s. Turn Lose link off.

## DJI simulator bench steps (props OFF)

Do these with the propellers removed, the drone on a table outdoors or by a window (GPS), remote plugged into the phone,
DJI Fly closed. Mavic Air 2 first (the main test drone), then Mini 2.

1. Turn demo mode off. Wait for "Connected to DJI Mavic Air 2" and a home point.
2. Menu › DJI simulator, hold to start. The warning banner says the simulator is on.
3. Take off (hold). In the simulator the motors stay off and the drone reports a pretend climb. Climb to 30 ft or more with
   the left stick.
4. Menu › Tools › Auto sticks › Hold to turn on. Check **If the signal is lost completely** shows the same choice DJI Fly
   shows. Change it to Hover (hold), check DJI Fly later shows Hover too, then set it back to what you fly with.
5. Check **Your sticks** moves when you move the remote's sticks. If it says "not reported", note it (rule 7's stick
   override is then off on this remote).
6. Hold to arm. Pick Forward 6 ft, Hold to start. Watch the 5-second warning, then the map: the drone should move about
   6 ft forward and stop. Repeat with Right (it must go right, not forward: DJI's roll/pitch naming is easy to swap) and
   Turn right 90°.
7. Start a move and move a stick during the warning: Locked. Clear, arm, start a move and press the remote's pause button
   during the move: Locked, drone hovers.
8. Start a move and walk away with the remote (or cover the drone's antennas) until the link reads under 30 %: Weak link:
   hovering, then Locked after 5 s.
9. Start a move and press the app's Home button on the phone (app leaves the screen): Locked when you come back.
10. Land (hold), stop the simulator, and restart the drone before any real flight.

Before any real flight: all of the above pass on the bench, then the first real try in an open field, 50 ft up, one test
move at a time, thumbs on the sticks.
