# Pack 08 GUI (transfer, library, resume, shapes, zones)

Astra's pack 08 frames built into the app and the Windows planner on `experimental/dronelink`. The frames are static
design references; where one shows something the code doesn't have, or something that would weaken a safety rule, it was
left out and noted here. Receiving a file, resuming or accepting a suggestion opens review; nothing here moves a drone.

## Phone

(Written by the phone worker.)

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
