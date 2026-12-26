# Pack 07 GUI redesign (test branch)

Astra's pack 07 design (flight screen, missions, remote handoff, menu, Windows planner) built into the app on
`experimental/pack07-gui`. Pushes to that branch publish the `pack07-test` pre-release (DroneSurvey-pack07-test.apk),
never the main `latest` release. Merging into main waits for Vermin's yes.

## What changed from Astra's frames, and why

### Flight screen (frames 01-16, 48, 49)

- **Right rail is 163 dp, not 156.** The camera column stays 60 dp wide so the camera tile keeps pack 06's glove size
  (60 x 48 dp, checked by a test); the zoom strip and zoom source match the rail's width. The centre gets 7 dp less.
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
- **Missions button** opens the existing Open mission panel (the same as Menu > Tools > Open mission, which leads on to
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
