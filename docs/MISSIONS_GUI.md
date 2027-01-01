# Missions GUI: battery swap walkthrough and coverage review

Astra pack 13, round 2b (Missions frames 12 to 18). First slice of board item Q9. Code: `ui/mission/SwapUi.kt`,
`ui/mission/MissionReviewUi.kt`, the entry row in `ui/mission/MissionsSheet.kt`, and the logic in
`core/MissionResume.kt` (`SwapWalk`, tested in `core/src/test/.../MissionResumeSwapTest.kt`).

## What it is

Open a mission. Once the saved progress has at least one counted spot (or the route is running), the review shows two
buttons under the takeoff check:

- **Battery swap**: a five-page walkthrough.
- **Coverage review**: one bar over the whole route and a list of gaps.

Nothing on these pages sends anything to the drone. STOP, the remote's sticks, the battery stops, the 400 ft ceiling, fly
zones and power-line keep-out are untouched.

![Resume point page](images/phone-swap-resume.jpg)
![Coverage review](images/phone-coverage-review.jpg)

## The five pages

| Page | What it shows | What it does |
|---|---|---|
| 1 Return for a battery | What the drone reports (in the air, returning, landed, unknown), the last counted spot | Nothing. The return is the flight screen's own Home control. Progress is saved as each spot is counted, so saving never holds up a return. |
| 2 Confirm landing | The drone's state. A lost link shows "Unknown" and says a lost link never means landed. | Nothing. Landing is the pilot's, with the flight screen's Land or the remote. |
| 3 Swap the battery | The pack seen at landing (serial's last four characters and charge, where reported), then "Waiting for the drone" or "Another pack is connected" | Nothing. |
| 4 Check the new pack | Battery (new pack by serial, or "not verified" when the drone reports no serial; low uses the app's own battery line), link, GPS level, home point, the takeoff check, whether the saved progress belongs to this file, the last counted spot, and any gaps that stay open | Report only. The takeoff check and every lock are still made where they are today. |
| 5 Resume point | A strip of spots round the restart, the restart spot, overlap choice (none, 1, 2 or 3 counted spots flown again), gaps that stay incomplete, the safe start climb | **Guided route from spot N** calls the same Start from spot action as the review. It draws the route; takeoff, the takeoff check, the safe start climb and every leg's review and hold stay as they are. Disabled until the drone is on the ground and no scan runs. While the route still runs, it offers Show route instead. |

On a wide sheet the swap and check pages use two columns; on a narrow one (large font) they stack.

The page opens where the drone is (in the air: 1; coming down or motors on: 2; landed: 3; another pack connected: 4) and
moves forward by itself when the drone does. It never moves back under the pilot's finger.

The pack seen at landing is kept in memory while the app runs (per mission file), cleared when the drone flies again, and
not overwritten when the new pack connects.

## Honest limits

- **Counted, not verified.** A spot counts when the camera confirmed a photo there, the drone passed it while recording, or
  it held a spot that asks for no photo. The app doesn't open the photo files, so the pages never say "verified". Check the
  card before leaving the site.
- **Pack identity.** Only the battery's serial number identifies a pack. Without one, a charge at least 10 points higher
  than at landing reads as a fresh pack, marked "not verified".
- **Repeated spots don't add to the count.** Flying counted spots again for overlap keeps the saved progress as it is.
- **No live telemetry yet on the flight screen's call.** `MissionsSheet` takes a `telemetry` parameter. Until the flight
  screen passes it (a one-line change in `FlyScreen.kt`, asked of its holder on the board), the pages show only what the
  flight screen already passes (connected, on the ground, home point) and "unknown" for battery and GPS.

## Not built yet (rest of Q9)

New mission templates on the phone (frame 09), waypoint action editor (10), the live route and coverage on the map and AR
(11), the map-based coverage footprints (12 shows a bar here instead), the airborne resume confirmation (18) and revision
comparison (19).
