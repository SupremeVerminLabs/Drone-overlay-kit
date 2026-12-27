# Pack 08 (Astra): mission transfer, library, resume and battery parts

Astra's pack 08 frames built on the Dronelink-style mission features (`experimental/dronelink`). As with packs 06 and 07,
existing features were restyled and rearranged to match, small missing UI pieces were added, and logic stays out of the
screen files. Frames that show something the app doesn't have, or that would weaken a safety rule, were not built; each is
listed below with the reason.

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
