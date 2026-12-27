# Pack 08 GUI (transfer, library, resume, shapes, zones)

Astra's pack 08 frames built into the app and the Windows planner on `experimental/dronelink`. The frames are static
design references; where one shows something the code doesn't have, or something that would weaken a safety rule, it was
left out and noted here. Receiving a file, resuming or accepting a suggestion opens review; nothing here moves a drone.

## Phone

Built from part 1's phone frames (01-29, 52-54, 57) and the part 2 phone frames for features the app already has (43-46).
Code: `ui/mission/MissionsSheet.kt`, `QrScanSheet.kt`, `MissionLibraryUi.kt`, `MissionKit.kt` (pack 08 icons and colours),
`fork/LowBatteryUi.kt`, `fork/ScanMap.kt` + `ui/MapPanel.kt` (map layers), wiring in `ui/FlyScreen.kt`. Words and choices in
`core/Pack08.kt` (unit-tested in `Pack08Test`). Bench checks: docs/FLIGHT_TESTS.md P8-1 to P8-7.

### What was built

- **Missions home (01, 02).** Scan planner QR first, then Import Windows plan / New field mission, Mission library / Demo
  sample. In flight the tag reads IN FLIGHT, the scan tile turns amber ("Scan a planner QR on the ground") and the library
  shows as locked. The library now closes if the drone takes off while it is open (it was reachable in flight before).
- **Scanner (04-07, 11-13, 57).** Camera left with "Phone rear camera" and a Torch off/on button over it; right side: aim
  text, a ring with "n / N", parts collected, still missing with the first five numbers "+ n", "Keep holding still. The codes
  repeat in any order." View missing parts shows each number as a box. Damaged, wrong, too large or wrong-drone codes show
  as an amber note with "Your n good parts are kept." A different mission shows "Different mission / n OF N KEPT" with
  Continue as the main button. A whole-file check failure shows "Transfer stopped / NO MISSION OPENED" with Scan a fresh code
  (a new `stopped` flag in `QrScanFeatures.View`). Import a file instead closes the camera and opens the file picker.
- **Received first step (15, 16).** A checked mission from the planner opens on its estimates, "Received from planner ·
  Checked", the warning count and Open once / Save to library; both go to the normal review. The review's source line has a
  check mark when the file was checked or saved.
- **Library (18-23).** Recent / Saved tabs, search by name, Import file; rows with source icon, "Planner · Received Dec 26",
  drone, spots, size and a library mark on saved ones. A row opens details (Open mission review, Rename, Share file, Save /
  Stop keeping, Delete from phone); Rename, Delete and Share are their own pages. Share writes the kept original byte for
  byte, to a place the pilot picks or to Android Share (a cache copy through the existing FileProvider, new path
  `mission-share/`).
- **Resume, parts, start from (24-26, 29, 54).** Saved progress shows as a resume card ("Done: spots 1–37 of 120", "Resume
  from spot 38", takeoff and climb checks repeat). Battery parts show as part1/2/3-coloured chips with spots, estimate and
  Done / Review / Part done / Later. Start from spot is its own page: number chips round the next spot, Find spot (minus,
  plus, slider over the whole route), "Spot 41 · Part 2 of 3", "Spots 38–40 stay incomplete." The map draws legs between two
  done spots dashed white and the rest solid, and a "Part n of N" chip sits at the top left of the centre while the route runs.
- **Low battery (46).** The banner has a ring counting the drone's reported seconds and the spoken line.
- **POI and zones on the map (43, 44).** Pack 08 colours: POI lilac, no-fly planning zones amber with a solid edge, keep-in
  zones cyan dashed; still labelled as planning zones.

### Deviations, and why

- **Scanner and library stay centre sheets.** Frames 04-14 and 18-23 fill the screen and cover the status strip and battery.
  The brief says the battery and Return home / Stop / Land / Confirm landing are never covered, so both stay inside the centre
  sheet with the same parts, rearranged. The X and a Close button both close the scanner (Close kept for the emulator test).
- **No mini map in the resume card or library details (20, 24).** The route preview tile isn't built; the main map already
  draws the route with done legs dashed. A map tile per sheet would need a second map view: later, if wanted.
- **Main button wording.** Frames 24-25 say "Review spot 38". The app's button keeps "Resume from spot 38" (review) and the
  Start from page says "Start at spot 41": the press only draws the guided route; each leg still has its own review and holds.
- **Open once still keeps a recent copy.** Every opened mission is kept among the library's recent entries (the newest 15),
  as before; Open once only skips marking it saved. Notes 01 says Open once makes no permanent copy; recent entries drop out
  on their own.
- **Delete wording.** Frame 22 says delete removes the local progress too; the store keeps progress per file and name, so the
  page says progress stays until cleared in the review.
- **Check pager (17).** The review's existing warning pager ("n warnings · 1 of n", up and down) is kept rather than a
  separate "CHECK 1 OF 4" step page.
- **No cancel during DJI's countdown (46).** Frame 46 shows Cancel auto return while the countdown runs. The app only reads
  DJI's smart return countdown (it never starts, confirms or cancels it), so no cancel shows until the drone is returning;
  then Cancel return home is the flight column's Stop return home, as before.
- **Not built (no such feature in the app yet):** Wi-Fi link confirm and download screens 08-09 and expired 12 beyond the
  existing error text (the Wi-Fi link code path stays as it was); the model-limit frame 52 (no per-aircraft limit is defined);
  the "Progress saved" card 53 (the existing leg result sheet still reports how a leg ended); camera permission frame 03 (the
  system's own permission dialog is used); part 2's spiral, arc, corridor, panorama and photo-sequence builders (34-42; the
  field builder has scan, orbit, patrol and waypoints only), "Face a point" 43 as a builder step, zones in AR 45, battery
  return frames 47-49 beyond the banner, queue 50-51, landing priority 55 and exception received 56.
- **Bright-sun variant.** Everything uses the existing palette, which already switches for bright sun; new colours (parts,
  POI, zones) are the pack 08 tokens, which are the same in both variants.

## Planner

What changed from Astra's frames P01-P23, and why.

### Send to phone (P01-P09, P23)

- **Layout as the frames:** the code on the left (white box, caption under it: "One code · No network needed", "Part 7 of
  42 · Repeats/Paused", or the PC address for the Wi-Fi link), the method on the right (TRANSFER METHOD, its name, why it
  was picked), the method's own controls, "On your phone" steps, and Change method / Save file / USB / Done along the
  bottom. File › Send to phone and the review's Send to phone button both open it after the same review as Save (P01, P02;
  both were already there).
- **Change method (P08)** lists all four methods with what each needs or why it can't be used ("Unavailable" with a lock).
  A click on a row switches straight to it; there is no separate "Show code series" button. Cancel goes back.
- **Code series (P04, P05):** "2 codes per second" (the frames' pace; it was 4 before), "One loop / 21 s", a strip with
  one cell per code (a run of codes per cell above 60), Pause and Slower · 1 per second (then Faster · 4 per second).
  Paused shows "Paused on part 7" with Resume, Previous and Next part. A loop of 45 s or more gets the amber "About N per
  loop" card that points to the Wi-Fi link or a saved file (P23's idea). The part label is now "Part n of N".
- **P23's 840-part series is not offered:** a series stays capped at 120 codes (about a minute a loop at 2 a second).
  Bigger missions get the Wi-Fi link, or Save file / USB, picked automatically with the reason shown. Holding a phone up
  for seven minutes isn't a method we want to suggest.
- **Same Wi-Fi link (P06, P07):** "Sharing · Ends in 9:41", End link, and when it ends (End link or the 10 minutes) the
  code is removed and replaced by "Wi-Fi link closed" with Create new link. Not built: "One use" and the six-digit
  "Match code" the phone confirms. The link (docs/MISSION_TRANSFER.md) is a 10-minute, several-phones share with a random
  key in the code; a one-use link with a match code changes the contract on both sides and needs the engineering review
  the pack itself asks for. Done closes the window and stops sharing (it says nothing about whether the phone got it; the
  planner can't know).
- **Save file / USB (P09):** four numbered steps, Change method and Save mission file. A line says the file shows where
  you fly.

### Split by battery and Start from spot (P10, P11; Astra 11)

- **Each part's time now includes the flight back to the takeoff** (across at the app's 2 m/s, then down at 1 m/s),
  as well as the flight out, the spots and their hovers. The 70 % budget (30 % reserve) stays on top. The file's
  `parts[].estimate` (time and distance) includes the way back too.
- **Cuts prefer the end of a shape, then a lap of an orbit or patrol, then a photo line** (a turn of more than 45°),
  as long as the part keeps at least 70 % of the time it could have had. A straight line with no ends keeps the old cut.
- **Mission tab › Split by battery** looks like P11: a titled block, "Estimated parts: 3 · One mission file", one row per
  part (its colour, "Part 1 / 1–37", its time, photos, and "over one battery" in amber when flagged), and an info card.
  The map chip says "3 parts / 30% reserve / 120 spots" and the height profile draws each part in its map colour.
  Not built: a separate "Battery reserve" picker (the reserve is the planner-wide 30 %; the flight time per battery box
  is the way to plan shorter parts), "Adjust split spots…" (moving cuts by hand) and a "Save parts in mission" button
  (parts are always saved with the mission).
- **Mission tab › Start from spot** (P10's "Choose another start"): pick the first spot, a part, or any spot number. The
  route before it is dashed in its part's colour on the map and the height profile, with a "Start n" line on the profile,
  the map chip says "Start at spot 38 / Part 2 · Planner preview only", and the info card says nothing is marked flown.
  It is display only: it isn't saved, the file still holds every spot, and it never adds a leg. Opening another file
  clears it. Not built: P10's "Saved progress" with "Load phone record…": the phone has no progress export yet (the pack
  calls that a proposal), and the planner never guesses progress from playback.

### Drawing bar and shapes (P12-P16)

- **The drawing bar matches part 2:** Takeoff, Spots, Scan, Orbit, Corridor, Point, Zones (a menu: keep out or keep in,
  area or circle), then More (Patrol, Facade, Tower, Panorama, Inspection spots, Test pattern) and Aim. New icons from the
  pack (corridor, poi, zone, spiral, panorama, oblique, qr, series, wifi, usb, arrows, pause, split, resume and others)
  are in the planner's icon set.
- **Shape tab headings** follow the frames: "Orbit a pin" / "Orbit arc" / "Spiral orbit", "Corridor scan", "Panorama",
  "Oblique grid" (a scan with tilted passes), "Inspection spots", with the shape's icon, plus a short info card of what
  to check. The settings themselves are the existing ones and apply as you change them, so the frames' "Review spiral",
  "Use 10 passes", "Apply to spot 5" and "Apply target to shape" buttons aren't there. The frames' panorama settings
  (first heading, heading step, tilt list, per-photo time) map onto the existing 360 / 180 / custom panorama; a free
  heading step and tilt list beyond "custom" rows and headings per row were not added.

### Zones and checks (P17-P19)

- Zones are drawn from the new Zones menu or the Mission tab, checked against every leg, and overridden in Checks as
  before. Not built: P18's "Raise selected section" preview and P19's "Record a planning exception" with a typed reason
  that travels in the file. Overrides are still the existing `settings.ignoredObstacles` ids `zone:<id>`; a reason the
  phone shows again needs a format field and phone work, so it's left for a decision.

### Ground model (P20)

- Not changed: a single-band GeoTIFF loads as before (File › Load ground model…), its edge is dashed on the map and the
  Mission tab says how many points are outside it. Not built: LAS/LAZ point clouds, a vertical datum / units review step,
  and "Leave unknown and flag" outside the model. Outside the model the planner uses the online ground tiles and says so
  (it isn't a silent fill: the Mission tab counts the points and `elevationSource` names both).

### Later (not built)

- P21 (route above a 3D ground model), P22 (estimated camera view) and the mission queue are later concepts in the pack.
