# Pack 07 GUI redesign (test branch)

Astra's pack 07 design (flight screen, missions, remote handoff, menu, Windows planner) built into the app on
`experimental/pack07-gui`. Pushes to that branch publish the `pack07-test` pre-release (DroneSurvey-pack07-test.apk),
never the main `latest` release. Merged into main on Dec 26, 2026 on Vermin's "Merge" (planner 0.4.0 at the same time).

## What changed from Astra's frames, and why

### Flight screen (frames 01-16, 48, 49)

- **Right rail is 163 dp, not 156.** The camera column stays 60 dp wide so the camera tile keeps pack 06's glove size
  (60 x 48 dp, checked by a test); the zoom strip and zoom source match the rail's width. The centre gets 7 dp less.
- **Zoom vs main's #58.** Main puts its own 1x / 2x / 4x row bottom right in every state, Clean view included. Here the
  bottom row's zoom strip stays where it was and shows in every state too (big map, panels, warning list, guides, field
  builder tapping; dimmed with no camera), and its labels shrink rather than clip at large font sizes, but Clean view still
  hides it, because Clean is the fully clean option. ZoomAppTest checks both.
- **Stop return home and Stop landing are immediate taps** (frames 08, 09), sent once per tap with the button disabled
  while the drone answers. Before, they opened a hold panel. Take off, Land, Return home and Confirm landing keep their
  one-second hold panel exactly as before; a tap on them only opens it.
- **The hold panel keeps its consequence text.** Frame 07 shows only a title and the hold bar; the app still says what the
  command will do (from the existing safety checks), paged at whole sentences, with the line under the title ("Release
  early to cancel the hold", the refusal, "Sending…") pinned in the footer beside the hold bar. It sits at the bottom of the
  centre so the toast lane above stays clear when it is short.
- **Labels kept where tests and muscle memory rely on them:** "Stop return home" (frame: "Stop return"), "Confirm landing"
  (frame: "Confirm"), "Map layers", "KML / KMZ files", "Safety notes" (frame: Checklist). A label that needs two lines at
  the phone's font size drops its "Hold 1 s" line instead of being cut (TalkBack still reads it).
- **Camera settings write each choice at once**, as before. Frame 16's "Apply changes" would batch writes; that changes
  how camera writes work and is left for a separate change. The sheet pages at whole setting rows ("1 OF 2", tap to turn),
  with the tabs fixed at the top. The EV tile opens the Exposure tab.
- **Mini 2 at 4x** keeps the app's existing behaviour (drone 2x confirmed by read-back, plus a 2x view crop), labelled
  "Camera zoom + view crop · Recording at 2x" on the zoom source tile. Pack 07 left 4x on the Mini 2 unspecified.
- **Menu categories:** Map & AR (Map layers, KML / KMZ files, AR pins, Camera overlays, Airports, Fly zones), Tools (Survey
  records, Survey logging, Open mission, New mission, Safety notes), Flight (Automated sticks, Demo mode, Free the remote,
  DJI simulator when a real drone is linked), App (Bright-sun colours, Going offline, About). Not built because the app has
  no such feature yet: Site marks, Measure, 3D results, text sizing, diagnostic export, flight records. The menu always
  opens on Map & AR.
- **Missions button** opens the existing Open mission panel (the same as Menu > Missions > Open mission, which leads on to
  New mission). `onMissions` in FlyScreen is the one place to swap in the missions worker's new sheet.
- **Clean view** is explained once before first entry (a sheet with Go to Clean / Cancel, remembered in settings), then
  left half → Standard, right half → Survey, Back → Standard, and two named TalkBack actions. Entering Clean shows the
  video full screen (the map can't take the exit taps). The demo marking stays as the yellow edge and a small label.
- **Survey view:** the heading sits in a filled box in the centre of a narrower tape; the readings box in the lower centre
  is the existing survey strip (position, ground, takeoff height, AGL estimate, camera yaw, pitch, roll, REC and samples),
  shown in Survey view or when the strip setting is on. A running route's guide card takes that space instead.
- **Toast lane** replaces Android toasts (which drew over the readings): only the newest message is kept, it shows for
  2.5 s when the lane is free and is dropped after 6 s if the lane never frees. It never shows over a warning list, a menu
  or other sheet, a landing confirmation, or a hold panel tall enough to reach the lane, and not in Clean.
- **Remote handoff sheet** (frames 10-13, 49) is driven only by what the app already watches: DJI Fly holding the remote
  (step 1, Close DJI Fly opens its app info), Android not yet allowing the remote (step 2, Use remote here asks once per
  tap), the link coming back (step 3), and current flight data plus a newly decoded frame (step 4, "Picture back"; on a
  build without video it says flight data is back and no video). If permission is still missing 4 s after a tap, the
  "Still waiting" card offers Use remote here again; nothing asks Android by itself. Step 3's "Check again" button was left
  out: there is nothing honest for it to do. The existing banner warnings and their buttons stay; the sheet gives way to
  every warning list, confirmation and zone notice. The old "Remote connected" banner line is replaced by step 4.
- **No live data:** Land and Return home show "Unavailable", readings and pills show dashes, the rail's captions show
  dashes, the zoom source says "Camera offline · Waiting for video", and the tilt scale keeps the last aircraft's range
  with no pointer.
- **Bright sun** uses tokens-07 brightSunOverrides (black panels, white secondary text and borders, 1.5 / 1.8 dp borders,
  17 sp flight values) on the existing Bright-sun colours switch.
- **Map attribution and compass** were left where MapLibre puts them; the frames show no attribution placement.


### Missions (frames 17-47, 50)

Built in `app/src/main/kotlin/com/dronesurvey/app/ui/mission/` (MissionKit, MissionsSheet, FieldBuilderSheet, RouteUi,
MissionState), wired into FlyScreen and the map. Mission core logic (Mission, FieldMission, TakeoffShift, LegSupervisor,
AutoSticks, StickAuthority) is unchanged; the screens only read it.

- **Mission sheets scroll instead of paging.** They use the flight shell's sheet frame (title row, divider, pinned footer
  with the actions and holds) but their body scrolls when it is too long, because several of them (builder settings, leg
  review) put live controls and the route summary in one body that tests and pilots need to reach without turning pages.
  The plan review's warnings page inside their own box with "n of N".
- **Override hold is 1.5 s, not 1 s (frames 32-33).** The takeoff override already used a 1.5-second hold. A shorter hold
  would loosen a safety lock, so it stays 1.5 s and says so on the bar ("Hold 1.5 s to override").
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

- Flight shell: every state was checked only on the 780 x 360 dp emulator in demo mode (screenshots in the PR's CI
  log). Not tried on the Galaxy S22+ safe area or a real cutout beyond the emulator's, not in real sunlight.
- The remote handoff sheet can't be shown without a real remote and DJI Fly (there is no demo hook for it), so steps 1-4
  and the retry card are unseen. Needs a bench test: DJI Fly holding the remote, Android's Allow prompt, cancel, and a
  frozen feed with fresh telemetry.
- Stop return home / Stop landing as one tap: tried only on the demo drone. Needs a real-drone check that DJI's cancel
  calls answer as expected.
- Tilt scale on a real Air 2 (+24°) and Mini 2 (+20°, which may not report its angle): unseen.
- Missions: none of the mission screens has been tried with a real remote or aircraft. Not checked on a device: the system
  file picker's look, Recent after an app update, marker taps on the S22+ map at different zooms, the AR tag over real video,
  the approach card against real GPS drift, and leg endings on anything but the demo drone. Large text and bright sun were not
  checked on the mission screens. The running leg bar, Stop leg in the flight column and the leg endings (frames 41-46) have
  no emulator screenshot: a demo leg only starts when the drone happens to be within 100 m of the next spot, so the test
  stops at the leg review; they were checked by reading the code against the automated-sticks states only.

## Cut-off text (Dec 28)

Vermin asked that text cut short with "…" can always be read. Every such text in the app now uses `CutText`
(app/ui/CutText.kt): when the text is cut, pressing and holding it opens the whole text in a bubble, and a tap anywhere
closes it. A short tap still goes to the row or button underneath, so nothing that was tappable changed. In the Windows
planner the same texts now wrap onto another line instead.
