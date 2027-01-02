# Departure planning (Q23 PR 3)

How the drone gets from where it is, or will take off, to the mission's first required spot. Code: `core/DeparturePlan.kt`.
Tests: `core/src/test/.../DeparturePlanTest.kt` and `MissionQuickStartAuditTest.kt`.

**Simulation first. A real drone still flies today's one-tap approach** (`MissionQuickStart.approach` with
`MissionQuickStart.transitHeightM`). The departure plan is for the preview (comparing it with today's approach) and for the
demo drone and the DJI simulator: `DeparturePlanner.simRoute` returns nothing for a real drone while
`DeparturePlanner.REAL_AIRCRAFT` is `false`. Changing what a real drone flies is Q23 deliverable 4 and waits for Vermin's
separate approval ("Proposed for real aircraft" below).

Nothing here is wired into a screen yet, so no pilot sees a change from this PR.

## What the audit found

Today's approach (`core/MissionQuickStart.kt`, called from `app/fork/AutoSticks.kt startQuick`):

1. **The crossing height takes in the whole route.** `transitHeightM` is the highest of the drone's height, the plan's safe
   start climb and *every* spot of the running plan, capped at 400 ft. A route whose highest spot is 2 km away sets the
   crossing for a first spot next door. Spots already flown count too, so a resume from a later spot still climbs to an early
   high one. Confirmed (P2 in Vermin's list).
2. **Airborne:** the crossing is never below the drone's height, so it never comes down before crossing. It does climb
   whenever any spot of the route is higher than the drone, however far away that spot is.
3. **Already at spot 1:** the across corner is skipped, but the climb corner is not. Over spot 1 at its own height with a
   higher spot elsewhere, it climbs straight up to that height and straight back down onto the same spot. With nothing higher,
   a dummy stop is added so the run has two stops and nothing moves. Confirmed.
4. **Ground under the way there is never looked at.** The run's `groundKnown` is the start spot's alone. The route-into-ground
   refusal (`RouteGround`, PR 300) checks the mission's route, not the way there, and the guard lets the approach leg past the
   route block (`AutoSticks.kt motionBlock`: `routeBlock != null && !m.spec.approach`). The Start mission card still blocks on
   the route's own ground problem.
5. **The stretched boundary is no check of the way there.** `MissionQuickStart.envelope` widens the mission's boundary to the
   hull of the area plus the approach's corners, so the review's "leaves the flight boundary" test cannot fail for the
   approach's own path. That is a shape, not clearance. Confirmed (P0 "expanded flight boundary").
6. **Mapped power lines and planning zones aren't checked on the way there.** The keep-out round mapped lines is applied to
   hand flying (`RemoteSticks.limit`), not to automated legs; the mission's own crossings are the planner's. Fly zones are the
   drone's own (DJI refuses them itself).
7. Time: `RouteRun.timeS` counts no speeding up or slowing down; battery is worked from that time.

None of this is changed in this PR: the audit tests pin today's behaviour so it can't change by accident.

## The departure plan

`DeparturePlanner.plan(DepartureInput)` works from the actual position, height and height reference to the first required
spot only. Three kinds:

| Kind | What it plans |
|---|---|
| Automatic departure (on the ground) | DJI's take-off, then straight up to the height the start of the way needs (or the plan's safe start climb, whichever is higher), then the way across. |
| Join from current position (flying) | From where it is and its height. One sloped line when the clearance allows it, so no climb or descent the way doesn't ask for; otherwise climbs first. Never comes down before crossing. |
| Manual positioning | No automated way. Distance, bearing, height difference, whether it's within the takeoff check's 5 m across and 3 m up or down of spot 1, and what's under the straight line. |

**Shapes.** Already over spot 1 (within 3 m across): straight up or down onto it, nothing else. Otherwise, in order: one
straight line; a sloped line with a climb first and/or a descent onto spot 1; or climb, cross at one height, come down.

**Clearance, with three labels and no "clear":**

- **Known**: tree and roof tops (lidar first return) under the whole way.
- **Estimated**: bare earth only somewhere; obstacles there are assumed 30 m tall (or the mission's own
  `surfaceAssumeUnknownM`).
- **Unknown**: no height somewhere on the way, or the takeoff's own ground height isn't known. Unknown ground is never taken
  as clear: the plan then crosses **no lower than today's approach** (the route's highest spot), and higher where something
  known asks for more.

Needed height at a place = obstacle top above the takeoff + clearance (the mission's `surfaceClearanceM`, default 10 m) + 5 m
for height error (barometer drift and the data's own error). Places are looked up every 20 m along the straight line (at most
51 stations), a little past spot 1 (the run's 5 m overshoot room), and either side of it by the drift room: the 5 m corridor a
run may drift before it stops, plus 5 m of GPS error.

**Height reference.** Heights are above where the drone took off. The caller gives that takeoff's ground height above sea
level and spot heights with the takeoff check's offset already in, so a changed takeoff location counts from where the drone
really took off (tested: 15 m higher ground gives the same clearance over the ground).

**What it only ever refuses** (an automated departure; for manual positioning each is a caution about the straight line):

- a way that needs more than 400 ft to keep its clearance, or a first spot above 400 ft;
- further than 1,000 m (as today);
- any point of the way, with the drift room, within a mapped power line's keep-out bubble plus the 10 m margin
  (`RemoteSticks.WIRE_MARGIN_M`), **however high it would cross**: a departure never goes over the top of a mapped line;
- a no-fly planning zone; a DJI restricted or authorization zone that isn't unlocked; a DJI height limit the way would break.

Cautions: keep-in planning zone left, DJI warning zones, battery below the 35 % stop, spot 1 lower than the plan's clearance
there (the mission's own height: it comes down onto it as the mission asks), an unknown drone model.

**Also given:** time (DJI take-off on the ground, each stretch at the pilot's top speed held to the feel's climb rate, plus
speeding up and slowing down per stretch across), battery for the way plus the mission, braking room after STOP (a second to
react, then 2.5 m/s²), today's crossing height and time for comparison, and whether the way leaves the mission's own
(unstretched) boundary. Every plan carries the note that a stretched boundary is a shape, not clearance.

## Simulation

`DeparturePlanner.simRoute(plan, telemetry, ...)` turns a flyable plan into a `RouteSpec` flown by `RouteRun` exactly like
today's approach (its corners are `NOT_A_SPOT`), only for the demo drone or the DJI simulator (`DataFrom.of(t)` not real), and
only while the drone is still where the plan started. The demo drone flies a join along it to spot 1 without the needless
climb (`demoDroneJoinsAlongTheDeparturePlanWithoutTheNeedlessClimb`). The guard (`AutoStickGuard`), STOP, stick takeover,
weak-link handback, battery stops and the 400 ft ceiling are unchanged and still decide what may be sent.

Not done here: wiring `simRoute` into the app's one-tap start on the demo drone and simulator, and the preview on the Start
mission card. Those touch `app/fork/AutoSticks.kt`, `fork/QuickStart.kt` and `ui/mission/QuickStartUi.kt` (the last two are
w9's claim this round) and belong with Q23 PR 2, the departure GUI.

## Proposed for real aircraft (Q23 deliverable 4, NOT enabled)

Each needs Vermin's approval, simulator runs and a ground test before a real drone flies it:

1. **Cross at the departure plan's height instead of the route's highest spot**, when its clearance is Known or Estimated.
   Unknown keeps today's crossing. Flip `REAL_AIRCRAFT` and have `startQuick` build the run from `simRoute`.
2. **Already over spot 1: change height onto it only**, instead of the climb to the route's highest spot and back.
3. **Join without a needless climb**: one sloped line when the clearance allows it.
4. **Refuse an automated departure whose way enters a mapped power line's keep-out, a no-fly planning zone or a locked DJI
   zone** (today only the route is reviewed). This one only adds refusals and could go first on its own.
5. **Stop exempting the approach from the ground refusal**: check the way there against looked-up ground too, and refuse a
   way over unknown ground when the drone is real (today's `requireTerrain` rule), instead of trusting spot 1's
   `groundKnown`.
6. **Count speeding up and slowing down in the card's time and battery.**
7. **Transit height for a resume**: leave spots already flown out of today's `transitHeightM` even if nothing else changes.

Hardware assumptions to check first: the barometer's drift over a flight on the Air 2 and Mini 2 (5 m assumed), GPS error
(5 m assumed), the 30 m assumed obstacle height over bare earth for the pilot's sites, and the Air 2's braking at top speed
(2.5 m/s² assumed, `AutoSpeed.BRAKE_MS2`).

## Left

- Surface (first-return) heights on the phone: the app looks up bare earth, so on the phone most plans read Estimated. The
  planner's obstacle heights could feed `surfaceAt`.
- Tree growth since the data (`surfaceGrowthMPerYear`) isn't added yet.
- The mission's own crossing decisions for its route stay the planner's; this plans only the way to the first spot.
