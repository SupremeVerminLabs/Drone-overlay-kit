# Automated sticks (feature fork, pre-alpha)

The app moves the drone with DJI Mobile SDK v4 **virtual sticks**. Built for the pilot's scan plan (Dec 24): a 5-second
warning with a stick preview before anything is sent, a steady remote link required, and lockouts that only a person clears.
Rebuilt to Astra pack 05 (project files `dronesurvey-astra-05/`): one supervisor with 15 states, the drone's own read-backs as
the only proof of what it's doing, and one leg to a reviewed scan spot. Earlier rules from the pilot's research spec (Dec 23,
`dronesurvey-spec/research-and-build-spec.md`, S1 to S19) still hold, except where this page says they changed. **Never tried
on a real drone or in DJI's simulator ([FLIGHT_TESTS.md](FLIGHT_TESTS.md)), and not flight-ready until the simulator stages
below pass on the drone you fly.** The app doesn't enforce those stages: since Dec 31 it lets every automated run below fly a
real drone in the air.

What runs where in this build:

| | Demo drone | DJI simulator (real drone, motors off) | Real drone in the air |
|---|---|---|---|
| Axis checks (short timed moves) | Yes | Yes | Yes: meant for the simulator, but nothing refuses them |
| Legs, fluid runs, one-tap missions | Yes | Yes | Yes, with known lidar ground under every spot |
| Fly-through lines (own switch, off by default) | Yes | Yes, with known lidar ground | Yes, with known lidar ground |
| On-screen sticks, Return along my path (own switches, off by default) | Yes | Yes | Yes |
| Second phone moves and sticks ([COMPANION.md](COMPANION.md), off whenever sharing starts) | Yes | Yes | Yes |

The real-drone column is since Dec 31 (Vermin: real drone allowed, no app speed cap below the drone's own). Automated sticks
as a whole are off by default, and every run needs the pilot's holds and the 5-second warning (a one-tap mission: one hold and
one warning for the whole mission).

Code: `core/StickAuthority.kt` (the 15-state contract, checked against pack 05's 20 traces in `StickAuthorityTest`),
`core/AutoSticks.kt` (`AutoStickGuard`, the one owner of every state change, `AutoSticksTest`), `core/LegSupervisor.kt` (one
leg: review, turn, fly, brake, settle), `app/drone/DjiSticks.kt` (the only DJI calls), `app/fork/AutoSticks.kt` (runs the guard
10 times a second against the drone's answers), `app/fork/AutoSticksUi.kt` (panel and overlay). Demo test:
`AutoSticksDemoTest` on the emulator.

## What DJI's SDK allows (checked Dec 24 against dji-sdk-provided 4.18 and DJI's v4 reference)

- **Waypoint missions are not supported** on Mini 2 or Mavic Air 2 (DJI's WaypointMission reference). Virtual sticks are the
  only way an app can move these drones.
- Virtual stick commands have to arrive **5 to 25 times a second**; if they stop, the drone hovers until the next one. The
  app sends 10 a second. DJI's limits: 15 m/s horizontal, 4 m/s vertical. Since Dec 31 the app's own cap is the pilot's
  Top speed (default 5 m/s, 11 mph), up to the drone's Sport speed or DJI's 15 m/s, second phone sticks included. Second phone
  moves and the test moves use 1 m/s or less. Nothing slows the drone where its sensors can't see unless the pilot turns on
  **Slow for obstacles ahead** (off by default): then 3 m/s (6.7 mph) is the cap wherever no fresh obstacle reading covers the way.
  A drone the app has no figures for stays at 3 m/s.
- The **signal-loss setting** (`ConnectionFailSafeBehavior`: hover, land, return home) can be read and set on Mini 2 and
  Mavic Air 2. The app can't act after the link is lost: the drone's own setting decides. DJI doesn't document how long a
  "hover" lasts before low battery takes over; check in DJI Fly or on the bench.
- **No obstacle braking under virtual sticks.** DJI's v4 reference documents collision avoidance while virtual sticks are on
  only for the Phantom 4 (`setVirtualStickAdvancedModeEnabled`). Nothing in this app assumes the Mavic Air 2 or Mini 2 will
  stop for an obstacle during an automated move (axis checks, legs, fly-through lines, on-screen sticks, second phone moves),
  and the Mini 2 has no forward or backward sensors at all. Plan every automated path clear of trees, wires and buildings
  with margin, keep the drone in sight, and be ready on pause. The 5-second warning and the safety notes say this.
- The Mavic Air 2's remote reports its stick positions through v4 (`RemoteController.setHardwareStateCallback`), but only when one
  moves (Vermin, Jan 2; "Quiet sticks" below). Until a stick has been seen on the link the panel says "move one, let go" and automation
  stays off: missing stick data is never treated as centred. The Mini 2 is unconfirmed.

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
2. **Arming** is a hold and needs: flying (never takes off), battery over 50 %, GPS 4+, a home point, the link at
   70 %+ **both ways** (one direction missing counts as missing), the flight controller's reports arriving (receipt time,
   under 1 s), the remote reporting its sticks within 1 s and centred (no report is never "centred"), the signal-loss setting
   read in the last 15 s, virtual sticks **read back off** in the last 6 s, and nothing DJI is doing. Since Dec 31 a real drone
   arms too (Vermin: "both, it should be able to fly in sport mode if selected").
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
9. Commands never push up past 400 ft, and never down without a height reading. No floor (Vermin, Dec 31): low flying is the pilot's call. Speeds go up to the pilot's top speed (Fight wind may ask for more, up to the drone's most), at most DJI's virtual stick limits (15 m/s across, 4 m/s up and down, 100°/s turning).
10. One guard per drone kind: landing the demo drone can't clear a real drone's lockout.

## One leg

With a guided scan running, the panel's **One leg** card reviews the scan's current spot: spot n of N, pass, distance and climb.
The straight path plus braking room is sampled every metre against the scan area (widened just enough to take in every spot);
on a real drone outside DJI's simulator the ground under the spot must be known from lidar. The leg flies at up to the pilot's
Top speed, or the spot's planned speed if that's lower, brakes to stop at the spot, cancels if it drifts 5 m off the line, stops
getting closer for 6 s or runs past its time budget, and arrives within 1.5 m. It releases virtual sticks and waits: the leg is
complete only when the photo at that spot is saved. The next spot needs its own review and hold (a one-tap mission goes on by
itself, below). A changed plan (re-measured heights, moved corner) cancels a leg. Since Dec 31 a real drone in the air flies
legs too; untested in real flight.

**Since Dec 31 a leg flies the fluid way** (Vermin: "it shouldnt pause anywhere its not told to"): it climbs or comes down
while it moves across instead of climbing first and coming down last, turns while it starts moving unless it faces more than
75° away, and stops only at the spot. Legs reach 3,300 ft (1,000 m) under one hold; the 328 ft limit is gone. A waypoint
straight above the drone (a safe-start climb) is still climbed to before the drone moves on. How it speeds up, brakes, turns
and climbs follows the pilot's **feel** in the Top speed card:

| Feel | Speeds up and brakes | Turns | Up or down | Top speed it sets |
|---|---|---|---|---|
| Smooth | 0.8 m/s² | 30°/s | 2 m/s | 11 mph |
| Normal | 1.5 m/s² | 60°/s | 3 m/s | the drone's Normal mode speed |
| Sport | 2.5 m/s² | 100°/s | 3.5 m/s | the drone's most (34 mph on the Air 2) |

The **Top speed** slider changes the speed after picking a feel. **Fight wind** (off by default) lets a leg or run ask for more
than Top speed, a little at a time and never past the drone's most, when the drone falls behind Top speed over the ground in a
headwind; the card warns when the wind at the drone is more than the most can make up. DJI's own speed control already pulls
against wind; whether Fight wind adds anything on a real drone is untested (FLIGHT_TESTS FW1). The time a mission shows uses
the pilot's Top speed and feel, with about 8 s at each stop.

### Legs in DJI's simulator

Added Dec 29 for close-up routes from the planner; it covers scan spots and planner missions alike. **Never tried in DJI's
simulator.** The "Legs in DJI's simulator" switch is gone since Dec 31: legs run there like anywhere else. Every rule above
holds: arming, the hold, the 5-second warning, STOP, the remote's sticks, pause, one leg per hold. What to know:

- Lidar ground heights aren't required under a leg's spot while the drone reports its simulator running. Fly-through lines
  still need them there.
- **The app no longer checks that the simulator is still running.** If it stops during a run, the run isn't ended for that
  reason, only by the usual stops (for example the drone reporting it isn't flying). With the simulator off and the drone in the
  air, the same holds fly the real drone. Keep the props off for every simulator test, and check the simulator is on before each
  hold.

Simulator steps, props off, after the axis checks pass: a short mission with one leg across and one straight up and down, then a close-up route's first
ring. Then every stop path mid-leg (stick touch, pause, STOP, cable pulled), and stop the simulator mid-leg.

## Fly-through lines (off by default)

Added Dec 28 (`core/LineSupervisor.kt`, `LineSupervisorTest`). **Never tried in DJI's simulator or in real flight.** Turn it on at
the bottom of the Auto sticks panel ("Fly-through lines"); it stays off until you do. Once on, it flies the demo drone, DJI's
simulator or a real drone in the air.

With a guided scan running and the drone over the start of a scan line (the guided spot, or the done spot just before it, within
10 ft across and 5 ft up or down), the panel shows a **Line** card: spots a to b, how many photos, length and speed. Hold to start
it. After the same 5-second warning the drone turns to face the line, speeds up, flies it at one steady speed, asks the camera for
a photo as it passes each spot, and slows to stop at the last spot. Every leg rule above still holds: arming and starting holds,
the warning and preview, stick touch, pause and mode switch stop it, the weak-link lockout, Land first, hover fallback, the
400 ft ceiling, the plan-change cancel.

- **What makes a line:** at least 3 spots not yet done, in plan order, on the same pass and line number, within 6 ft of a straight
  line, each spot's heading within 15° of the line. A done spot, a bend or the end of the scan line ends it. Planner missions
  never fly as lines (their waypoints can ask for actions on arrival); they stay one leg per waypoint.
- **Caps:** a line is 1,312 ft (400 m) at most; longer scan lines are flown in pieces. It flies at up to the pilot's Top speed, which
  goes to DJI's 34 mph (15 m/s) on a drone that fast: there is no lower cap for lines. Up or down 2.2 mph (1 m/s) and turning
  20°/s at most. Lines don't use the Smooth, Normal or Sport feel or Fight wind: they speed up and brake at 1 m/s².
- **Speed:** Top speed, or slower when photos are close together (at least 2 s between photos, the camera's shortest timed
  shot; unchecked for single shots on these drones) or the ground climbs (the height between spots is flown at 80 % of the
  vertical cap). Photos less than 3 ft apart refuse the line.
- **Heights:** straight between neighbouring spots, so the drone follows the lidar ground smoothly instead of in steps.
- **Photos:** one per spot, asked on the tick the drone passes it; the last on arrival. The camera's answer, with how long it
  took, goes in the run log, and a saved photo counts for that exact spot. A missed photo leaves its spot not done on the map, to
  fly as an ordinary leg later. The line completes when the last spot's photo is saved.
- **Review:** the camera must be in photo mode; the line plus 16 ft past its end must stay inside the flight boundary; drifting
  16 ft off the line, overshooting the end by 16 ft, not getting along it for 6 s or running past its time budget cancels it.
- **Real drones:** allowed since Dec 31, untested in real flight. The ground under every spot of the line must be known from
  lidar, in DJI's simulator too.

Demo test: turn on demo, start a scan (Map pattern is quickest), take off, Auto sticks › Hold to turn on › Fly-through lines on.
Fly the first spot as One leg and take its photo; the Line card then reviews the rest of that line. Set the camera to photo mode,
hold to start, and watch the run log for "photo asked" and "saved" lines.

Simulator steps to do before any real line (the app doesn't check that you did): the axis checks and fault list below first; then, in the simulator, one line at 2 m/s and
one at 6 m/s on each drone. Check the photos land at the spots (survey log positions), the stop at the end, and every stop path
mid-line (stick touch, pause, STOP, cable pulled).

## On-screen sticks (off by default)

Added Dec 29 (`core/ScreenSticks.kt`, `ScreenSticksTest`, app `fork/ScreenSticksUi.kt`). Started from Codex's
VirtualJoystickView. **Never tried in DJI's simulator or in real flight.** Turn it on at the bottom of the Auto sticks panel
("On-screen sticks"). Once on, it flies the demo drone, DJI's simulator or a real drone in the air.

Arm, pick **Screen sticks**, hold to start. The panel closes; the same 5-second warning runs with STOP on top, and two sticks
appear at the bottom corners of the picture (Mode 2: left turns and climbs, right flies sideways and forward). They stay grey
and centred until virtual sticks are confirmed on and zero has been sent, so a finger held during the warning can't become a jump.

- **Same path as every other move:** it is `Motion.Hand` in the guard. Every arm and start check, the warning, STOP, remote stick
  touch, pause, return home and the mode switch, the weak-link lockout, Land first, battery, GPS and fly-zone stops apply.
  Touching the remote's sticks locks it, exactly like a leg. Fly zones, Remote ID and DJI's failsafes are DJI's and untouched.
- **Steady sending:** the controller sends the sticks' current position every tick (10 a second), whether or not a finger moved,
  and zero after any gap.
- **Feel:** each stick needs its grab to start on the thumb; 8 % dead zone in the middle; expo 0.6 (soft near the centre, full at
  the edge). Full stick is fast: the pilot's Top speed across (up to 34 mph), and DJI's own limits of 8.9 mph (4 m/s) up or down
  and 100°/s turning. There is no floor: full down keeps going down. It won't climb past 400 ft.
- **Ends by itself** after 20 seconds with both sticks centred: it brakes and gives the drone back to the remote.
- **Real drones:** allowed since Dec 31, untested in real flight.

Simulator steps to do before any real flight (the app doesn't check that you did): each stick direction alone at half and full stick; let go mid-move (it should hold);
touch the remote's sticks mid-move (it should lock and hand back); STOP; pull the cable.

<a id="return-along-my-path-demo-and-dji-simulator-only-off-by-default"></a>

## Return along my path (off by default)

A "return the way you came" option for tricky spots, where DJI's own Return home (climb to the return height, then a straight
line) could hit branches or a building. Turn it on at the bottom of the Automated sticks panel; Return home's confirm then
offers "Return along my path instead", which opens its own panel. **Stick emulation, so it can't be perfect, and untested in
real flight.** Since Dec 31 a real drone in the air flies it like any other automated run: the hold really starts it.

- **The trail** (core/RetracePath.kt, `TrailRecorder`): a point every 2 m across or 1 m up or down while flying with GPS level 4
  or better (weaker fixes leave a gap), kept in memory for this flight only. A new take-off starts a new trail. The return's own
  flight isn't added; when a return stops part way, the trail is cut at the point nearest the drone, so flying on by hand
  carries on from there.
- **The way back:** the trail from its newest point within 10 m of the drone back to its start, simplified (Douglas-Peucker, 2 m
  across or a height change counts as a corner). Each stretch is planned no lower than the highest trail point on it plus 2 m;
  more than 1 m below that it climbs straight up first. There is no 16 ft floor any more, so a trail flown low is followed back
  low. It flies at the pilot's Top speed (up to 15 m/s), 1 m/s where the pilot flew slower than 1.5 m/s and into turns of more
  than 45°. Nose first, so a front sensor looks where it flies.
- **Stops** (the drone then hovers; the guard releases virtual sticks as for any run): every automated-sticks stop (STOP, the
  pilot's sticks, pause, return home, mode switch, weak or lost link, the app leaving the screen, DJI's fly-zone notices), plus
  GPS under level 4, drifting more than 5 m off the path, no progress for 6 s, a front obstacle reading under 5 m or the room it
  needs to stop from its speed, whichever is more (Mavic Air 2, Air 2S, Mavic 2; the Mini 2 and Mini SE have no front sensors,
  so nothing stops them for an obstacle), and the battery: the rest of the path at the flight's own
  battery use per second (or 0.1 %/s early in a flight) plus a third must leave 15 %, and DJI's flight time left must cover the
  time back plus 60 s. Because it's meant for the end of a flight, it doesn't stop at the usual 35 % or need 50 % to arm; a
  critical battery (DJI's flag or 20 %) still ends it.
- **Ends** hovering over the start of the trail, at about the height the last stretch is planned at. That can be low. Land by
  hand or with Land.
- It never changes DJI's Return home, its return height, the signal-loss setting, fly zones or Remote ID.

## Planner missions

A mission opened from the Windows planner (`.dsmission`, [MISSION_FORMAT.md](MISSION_FORMAT.md)) runs as a guided route, so
the **One leg** card reviews its next waypoint exactly like a scan spot: spot n of N, distance and climb, plus what the plan
asks for on arrival. Every rule above is unchanged: off by default, arming and starting holds, the 5-second warning and
preview, stick-touch stop, the weak-link lockout, hover fallback, Land first. Since Dec 31 a real drone in the air flies them
too, with known lidar ground under every spot of the leg or run; untested in real flight.

- **Fluid runs (Dec 31, `core/RouteRun.kt`):** waypoints that ask for nothing (no photo, hover, video, panorama or "Stop here")
  are flown through without stopping. When the next waypoint is one of those, the card's one review and one hold cover a run
  through all of them to the next waypoint that asks for something (or the end of the route or battery part), where the drone
  brakes and stops as after a leg. The card says "Flies through waypoints 3 to 6 without stopping, then stops at 7". Corners are
  rounded (a waypoint counts as passed within 10 ft) and taken slower the sharper they turn (a right angle at about 3 mph);
  heights change smoothly between waypoints at up to 3 m/s up or down. Each stretch flies at its waypoint's planned speed or
  Top speed, whichever is lower. A run is 3,300 ft at most. It cancels if it drifts 16 ft off the
  route, overshoots the stop by 16 ft, stops getting closer for 6 s or takes twice its planned time. The whole route plus 16 ft
  past the stop must stay inside the flight boundary. Waypoints flown through count as done as they're passed.

- A mission leg flies at its waypoint's planned speed or the pilot's Top speed, whichever is lower (Dec 31): a file can slow
  a leg but never make it faster than Top speed.
- A waypoint above 400 ft above takeoff is **refused at review**, never moved to fit. Low waypoints fly as planned,
  down to the ground check below.
- **Ground check** (`core/RouteGround.kt`, Jan 2): a route that goes into known ground, or within 3 ft of it, is refused for
  automated flight: one-tap start before take-off, and every automated leg. There is no override; raise the route or fly it by
  hand. The review shows the worst place. It uses the ground height saved with each spot, and USGS heights (saved ones first)
  about every 80 ft along longer legs, at most 120 per mission, measured from where the drone really takes off. Heights still
  on their way, or not known, don't refuse anything, so no message doesn't mean the route is clear. It is bare earth: trees,
  buildings and wires aren't in it.
- The flight boundary is the outline around the planned takeoff and every waypoint, widened by 33 ft (10 m); the path and its
  braking room must stay inside it, and the drone must start inside it. A leg longer than 3,300 ft is refused.
- The next leg never starts by itself, except in a one-tap mission (below): a photo waypoint completes when its photo is saved; one without a photo completes once
  the drone has held it for its hover time. Then arm and review again.
- **Takeoff check** (FEATURE_FORK.md, "Takeoff check"): when the drone isn't where the mission expects to take off, legs are
  refused until the pilot either flies to the first spot by hand (the drone's read-backs within 16 ft across and 10 ft up or
  down, held 2 s) or holds the override. The check reaches the supervisor as `StickInput.routeBlock`, which can only add a
  refusal, at review and again at the end of the warning; the override lifts that one refusal and nothing else. Missions made
  in the field (New mission) go through exactly the same review.

## Quiet sticks (Jan 2)

The Mavic Air 2's remote reports its sticks only when one moves: with hands off and a full link the last report was 90 s old. DJI's SDK
offers stick values as pushes only, so the app can't ask. So an old stick report no longer stops or refuses anything. Instead:

- **Seen once per connection:** the app must have seen a pushed stick on this link before anything automated can start ("Move one stick a
  little and let go"). That proves a touch reaches the app.
- **The remote is still there:** the drone's own state reaches the phone through the remote and its cable. Later than 1 s, and every
  run ends, as before.
- **A touch still ends every run at once**, and a stick last reported off centre counts as held over, however old the report is.

What it can't see: DJI's SDK losing only the stick reports while the drone's state keeps arriving. STOP on the
screen doesn't use that path. FLIGHT_TESTS QS9 checks a touch after a long quiet spell on each remote.

## One-tap mission start (Jan 1)

Vermin: "hitting start from a safe altitude should just make it start heading to the start of the mission from wherever it
is ... as simple to start as a quickshot in the dji fly app". Before this, starting a mission took about 12 presses before the
drone first moved (Missions, library, the mission, accept warnings, the takeoff choice, Use as guided route, take off, climb by
hand, open the leg, turn on, arm, start) and 2 or 3 more at every stop, with the shutter pressed by hand at each photo spot.

Now: with a mission open, **Start mission** sits on the flight screen (and in the mission's review, and on the route bar), with
the distance to the start. One tap opens one card; one hold starts it. 2 presses with a mission open, 5 from the library.

- **Reach:** the start spot must be within 3,300 ft (1,000 m), the longest single run the app already flies.
- **The card:** the mission's name, distance to the start, the height it climbs to, the speed (feel and Top speed), the time
  (take-off, the approach and the mission at your pace) and the battery it needs (from the drone's usable minutes per battery).
  Anything that stops the start (safety notes unread, battery at 50 % or less, the power-line under-pass not accepted, a
  lockout, DJI's take-off checks) keeps the hold off; warnings (the mission's own, weather, restrictions, planes, a battery that
  won't last the whole route) are listed and holding accepts them, noted in the flight log.
- **The approach** (`core/MissionQuickStart.kt`): DJI's own take-off if the drone is on the ground, then straight up to the
  transit height, across at that height to above the start, and down onto it. The transit height is the highest of where the
  drone is, the plan's safe start climb and every waypoint of the route (the plan's own clearance over what it knows), never
  above 400 ft. It flies at your Top speed. It may start outside the mission's boundary: its review takes in its own path.
- **The takeoff check:** when the drone isn't where the plan expects to take off, the approach flies option A for you
  (heights follow a known ground difference; spot 1 is reached by the approach instead of by hand, held 2 s).
- **Then the whole mission:** the app takes the photo at each photo waypoint on arrival (asked again after 8 s, three times at
  most), and the next leg or fluid run starts as soon as the last is captured, with no second hold or 5-second warning
  (`AutoStickGuard.continueLeg`, only from Captured, every start check again). Below 50 % the mission carries on; automation
  still stops at 35 %. Waypoints that ask for video or a panorama are hovered for their time; the app doesn't record or shoot
  panoramas there. At the end the drone hovers over the last spot.
- **Stops:** the first leg has the usual 5-second warning. STOP on the bar, any stick, pause, return home, the mode switch, a
  weak link, battery at 35 %, a fault or a drift off the route end it; the drone hovers and control is back on the remote.
  Start mission again carries on from the saved progress.
- Nothing limits it to the demo drone or the simulator: on a real drone the one hold takes off and flies the mission. Not flown
  on a real drone or in DJI's simulator yet (FLIGHT_TESTS QS1 to QS4).

## Demo mode test (no drone)

Menu › Missions (test build) › Auto sticks. **Demo tests** row: Weak link, Lose link (the demo drone stops reporting, then after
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

None of stages 2 to 4 has been done yet. The order is for the pilot to follow: the app doesn't enforce it, and since Dec 31 it
allows every automated run on a real drone in the air whether or not these passed.

1. **Fake drone:** `StickAuthorityTest`, `AutoSticksTest` and the demo test. Passing on every build.
2. **Simulator, axis checks:** every direction correct 10 times in a row on each drone. If Mini 2 doesn't respond, it stays
   manual.
3. **Simulator, faults:** stick touch, pause, STOP, cable pulled, app killed (must come back as Land first), mode switch, remote
   off, the link weak. Correct stop 10 times each; note how long the drone takes to hover and to start its fail-safe.
4. **Real drone:** axis checks first, open field only; legs after that. This build already allows both, and everything else on
   this page, so hold off until stages 2 and 3 pass on that drone.

## DJI simulator bench steps (props OFF)

Propellers removed, drone on a table with GPS, remote plugged into the phone, DJI Fly closed. Mavic Air 2 first, then Mini 2.

1. Demo mode off. Wait for "Connected to DJI Mavic Air 2" and a home point.
2. Menu › Settings › DJI simulator, hold to start. Take off (hold), climb past 30 ft with the left stick.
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
