# Pack 07 GUI redesign (test branch)

Astra's pack 07 design (flight screen, missions, remote handoff, menu, Windows planner) built into the app on
`experimental/pack07-gui`. Pushes to that branch publish the `pack07-test` pre-release (DroneSurvey-pack07-test.apk),
never the main `latest` release. Merging into main waits for Vermin's yes.

## What changed from Astra's frames, and why

(filled in as the work lands)

### Missions (frames 17-47, 50)

Built in `app/src/main/kotlin/com/dronesurvey/app/ui/mission/` (MissionKit, MissionsSheet, FieldBuilderSheet, RouteUi,
MissionState), wired into FlyScreen and the map. Mission core logic (Mission, FieldMission, TakeoffShift, LegSupervisor,
AutoSticks, StickAuthority) is unchanged; the screens only read it.

- **Override hold is 1.5 s, not 1 s (frames 32-33).** The takeoff override already used a 1.5-second hold. A shorter hold
  would loosen a safety lock, so it stays 1.5 s and says so on the bar ("Hold to override · 1.5 s").
- **Hold bars keep the app's existing teal hold bar.** Astra's override bar is brown/amber. The hold gesture (release,
  sliding off, losing focus or a changed key cancels it) lives in one shared component; copying it to recolour it would risk
  two versions drifting apart. The amber card around it still marks the override.
- **Starting a leg keeps every existing step (frames 38-40).** Astra shows one "Hold to start this leg". The app still needs
  automated sticks turned on (hold), armed (hold) and then the leg started (hold), followed by the 5-second warning with the
  stick preview. The leg review shows whichever hold is next ("Step 1 of 3" …), one at a time, so the frame's single bar is
  the last of three. Control checks and the signal-loss setting stay in the full Automated sticks panel ("Checks").
- **Legs fly the demo drone only (frame 37).** Astra's lock note says "demo or DJI Simulator"; in this build a leg is
  never sent to a real aircraft, simulator included (axis checks only run in the simulator). The note says what the app
  really allows: "Automated legs only fly the demo drone in this build."
- **The leg profile is the real leg (frames 38-41).** Astra's example climbs to a transit height and comes back down. The
  leg supervisor climbs straight up first only when the spot is higher, flies across at the higher of the two heights and
  comes down only over the spot, so a leg has either an Up or a Down part, never both. Zero parts are left out. The leg is
  measured from where the drone is now (the controller's own review when it has one).
- **Route bar numbers are the plan's legs (frame 30).** Climb, across and down are from the spot before (or the takeoff
  for spot 1) to the shown spot, with zero parts left out. Where a plan has a safe start, spot 1 *is* the climb over the
  takeoff, so its bar reads "Climb 164 ft" with no Across, unlike the frame's combined example.
- **Previous / Next change which spot is guided next.** They are the guided route's existing back/skip (the drone is not
  moved). The centre opens that spot's leg review. Close hides the guidance; the route stays (Missions › Show route brings
  it back, Missions › End route ends it, not while a leg may move).
- **No drawn vertical climb arrow on the map (frame 30).** The map can only draw geographic shapes; a screen-space arrow
  would need the map's projection in Compose. H marks the takeoff and "SAFE START · Climb N ft" is written over it; the
  first leg is dashed, spots are numbered circles (to do yellow, done teal, next teal with a white ring) and the next or
  selected spot has the double ring.
- **AR next-spot tag (frame 31)** is the existing AR pin with its label changed to number, distance across and signed
  height ("2  310 ft · +28 ft"). It uses the existing projection and disappears whenever that can't place it. No edge
  bearing cue was added.
- **Missions sheet (frame 17).** Demo sample is shown in demo mode only (it isn't available with a real drone). Recent
  reopens a kept copy of the last mission file (the original file's permission isn't kept by Android), through the same
  parse and review.
- **Plan review (frames 19-20).** Est. time is this app's leg time at its own speeds (the planner's own time is in the
  source line). Batteries come from the file or read "Unknown". Warnings are the app's existing checks (drone mismatch
  names both aircraft; a skipped action names its spot and type), paged one at a time with "n of N".
- **Takeoff moved (frame 32)** opens first when the check needs a choice; "See the plan" goes back to the review, where a
  "Takeoff moved · legs locked" row leads back. The full explanation and the override's scope stay on the page.
- **Approach card (frames 34-36)** sits in the route slot. The time in range comes from the existing takeoff check (2 s,
  reset when the drone leaves the tolerance or loses position); settled shows "View route" only.
- **Field builder (frames 21-29).** Only settings the builder already has are offered. Orbit has no laps setting (the
  builder plans one circle with a photo count) and patrol has outline/path rather than direction, so those cells show what
  exists. Scan "Pass spacing" and "Photo spacing" edit the side and front overlap and show the resulting spacing. Height
  shows its reference ("Height · ground", or "· takeoff" when ground heights are missing, with the note why). The mini map
  opens point editing. Start over asks before discarding.
- **Point editing (frames 22-24).** A tap on a numbered marker selects it (Move, Delete, Settings for a waypoint); a tap on
  the empty map adds a point, or lets go of a selected one first. Move shows the old place hollow and the point at the
  proposed place; Set location commits, Cancel leaves it. Delete keeps the point for "Undo delete". Overlapping markers
  aren't resolved with a list; the topmost one is picked.
- **Running leg (frame 41).** The bar shows the phase from the leg supervisor, distance left, progress and a big Stop; the
  left column gets Stop leg; both are a plain tap on the same stop. During the 5-second warning, a stop in progress and an
  unconfirmed release, the existing automated-sticks overlay (countdown, stick preview, Stop, escape advice) stays instead
  of the bar, so the two never stack.
- **Leg endings (frames 42-46).** Shown once in the centre after the drone confirms the release: arrived ("Review next
  leg", navigation only), sticks took over, stopped (spots recorded so far), locked (reason kept in view, the existing clear
  hold), finished ("You have control. No return or landing started."). Nothing chains or resumes by itself.

## Not tested

Nothing here has flown or been tried with a real remote. Emulator demo-mode screenshots only.

Missions: none of the mission screens has been tried with a real remote or aircraft. Not checked on a device: the system
file picker's look, Recent after an app update, marker taps on the S22+ map at different zooms, the AR tag over real video,
the approach card against real GPS drift, and leg endings on anything but the demo drone. Large text and bright sun were not
checked on the mission screens.
