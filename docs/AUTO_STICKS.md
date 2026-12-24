# Automated sticks (feature fork, pre-alpha)

The app moves the drone with DJI Mobile SDK v4 **virtual sticks**, one short move at a time. Built for the pilot's scan plan
(Dec 24): a 5-second warning with a stick preview before any automated move, a stable remote link required, and a weak-link
hover that locks automation until the pilot restarts it by hand. Thresholds and extra rules folded in from the pilot's research
spec (Dec 23, project files `dronesurvey-spec/research-and-build-spec.md`, rules S1 to S19). **Never tried on a real drone or
in DJI's simulator yet, and not flight-ready until the simulator stages below pass on the drone you fly.**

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

## What the research spec adds (developer reports, not DJI statements)

- **The pilot's sticks go dead while virtual sticks are on.** So the app watches the remote's sticks itself and stops on any
  touch over 5 % (S8), and keeps virtual sticks on only while a move runs.
- **If the phone, cable or app dies mid-move, the sticks can stay dead.** The escape: flip the remote's mode switch to Sport
  and straight back to Normal. The app shows this on every lockout, and loudly if virtual sticks don't switch off within
  1 second (S10). Practise it on the bench before any real automated move.
- **Mini 2 is a go/no-go**: one developer got no movement at all. If it doesn't move in the simulator, Mini 2 stays manual.
- Moving the mode switch ends DJI's virtual stick session, so the app locks if it changes mid-move.
- Settings reset on every reconnect, so the app sets velocity / body / turn rate / advanced mode each time before enabling.

## The rules (all in `AutoStickGuard`)

1. **Off at every app start**, not saved. Turning it on is a 1-second hold (and needs the safety notes read).
2. **Arming** is a hold and needs: flying (never takes off), at least 16 ft up, battery over 50 %, GPS level 4+, home point
   recorded, remote link 70 %+ both ways, the drone's state fresh (updated in the last second), the signal-loss setting read
   back from the drone in the last 15 seconds (the app re-reads it every 5 seconds), sticks centred, nothing DJI is doing
   (return home, landing, fly-zone notice). Armed disarms itself after 3 minutes without a move.
3. **Starting a move** is a hold. Then a **5-second warning** with a beep each second: "Moving in 5 s", with **Next move**
   (the preview: where the automation will push the sticks) and **Sent now** (the live sticks: zero, because nothing is sent
   yet). Virtual sticks stay off during the warning, so the remote's sticks keep working.
4. After the warning the app checks everything again, switches virtual sticks on (a long beep), sends zero for 0.2 s (the
   first command after any gap is always zero), sends the move for its time at 10 commands a second, sends zero for 0.6 s so
   the drone brakes, then sends one more zero and switches virtual sticks off. Each move in a plan gets its own warning.
5. **STOP** (a plain tap, on the panel and on the overlay) hovers and disarms at once.
6. **Weak link** (under 40 % either way) during a warning or move: zero sticks at once (the drone hovers). Back within
   5 seconds: the move is cancelled, still armed, never resumes by itself. **Weak for 5 seconds: locked.** (The pilot's 5
   seconds; the research spec suggests a 1-second stop, and the hover is already immediate.)
7. **Locked** also on: the drone's state not updating for 1 second or a disconnect, the pilot moving a stick (over 5 %),
   the mode switch or pressing pause or return home on the remote, DJI starting return home or landing, battery at 35 %,
   GPS under level 3, a fly-zone notice, the app leaving the screen, switching demo on or off, or any refused command or a
   command with no answer in 1 second. Locked means a zero command, virtual sticks off and nothing more sent; it takes
   **Hold to clear the lockout** and then **Hold to arm** again (the manual restart).
8. **Land first** (S13): after a lost link (no state, disconnect) or a second lockout in one flight, clearing is refused until
   the drone has been on the ground with the motors off.
9. Moves never push down below 16 ft above takeoff or up past 400 ft; they just stop climbing or sinking there. Speeds are
   capped in the last step before sending: 3 m/s horizontal, 1 m/s vertical, 30°/s turning (test turns use 20°/s).
10. The panel shows the drone's return height beside Return home, since a return height under trees upslope is the danger.

Not built yet from the spec: the drawn-area boundary and obstacle checks (S15) and nose-first legs (S17) belong to guided
scan flights; the 10-a-second flight log of sticks and link (S19); a wind-warning check (S1) and the switch position check
before arming (DJI numbers the switch positions differently per drone, so the app relies on DJI's "virtual sticks available"
answer instead).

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

## Test stages before any real automated flight (from the research spec)

1. **Fake drone:** `AutoSticksTest` and the demo test above. Passing on every build.
2. **Simulator, basic:** every direction correct 10 times in a row on each drone. If Mini 2 doesn't respond, it stays manual.
3. **Simulator, faults:** stick touch, STOP, phone cable pulled, app killed, mode switch flipped, remote off. Correct stop
   and lockout 10 times each; write down how long the drone waits before it hovers and before its fail-safe.

Only after 2 and 3 pass: real single legs in an open field (5 m at 1 m/s, 33 ft up), then a real link-loss test with Return
home set, then anything over trees.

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
   during the move: Locked, drone hovers. That's two lockouts: the app now asks you to land first.
7b. Start a move and, while it moves, flip the mode switch to Sport and back to Normal: Locked, and the sticks work again.
   Then try the escape on its own: start a move, pull the phone's cable mid-move, and check the flip gives you the sticks.
8. Start a move and walk away with the remote (or cover the drone's antennas) until the link reads under 30 %: Weak link:
   hovering, then Locked after 5 s.
9. Start a move and press the app's Home button on the phone (app leaves the screen): Locked when you come back.
10. Land (hold), stop the simulator, and restart the drone before any real flight.

Before any real flight: all of the above pass on the bench, then the first real try in an open field, 50 ft up, one test
move at a time, thumbs on the sticks.
