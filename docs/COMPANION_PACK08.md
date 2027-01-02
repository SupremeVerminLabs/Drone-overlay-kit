# Second phone: Astra pack 08 companion screens in the app

Astra's pack 08 part 3 (companion, frames M1-M7, S1-S8, C08, C09, `tokens-08-companion.json`) is built into the
`experimental/companion` branch. What follows is where the app differs from the frames, and why.

## Main phone

- **M1-M3 (Menu › Share › Second phone).** Built as the centre sheet, like every other menu page, not as a full-screen
  page with a "‹ Tools" header. M1, M2 and M3b are the same sheet in three states: not sharing, waiting (QR, address,
  code and the three modes), connected (camera holder, delay and frame rate, Change mode, Stop sharing). M3's larger
  ground layout is not separate: the connected sheet is the same on the ground and in flight.
- **QR size.** 100 dp in the sheet (the frame's full page has 222 dp), with the code under it and the address beside the
  modes; hold the second phone close to scan, or type the code.
- **QR.** The frames say their QR holds no connection data; the app's QR is real: `dscompanion:1?a=…&p=…&c=…&n=…`
  (docs/COMPANION.md).
- **M4 / M4b chip.** At the token position (152, 54 dp; 90 dp under a warning). "2nd phone · Watching", the yellow
  "2nd phone has the camera" with "Tap to take camera back" beside it, and a third state, "2nd phone · Path suggested",
  that opens the review card. Hidden while a hold-to-confirm is up and in Clean view.
- **M4c priority.** The chip sits under the warning banner and never covers the flight column or the leg Stop. When a
  warning arrives while the path card is open, the card stays open (the app has one centre sheet at a time); the
  banner and the safety column stay visible above and beside it.
- **M5 / M5b pins.** Saved straight into My spots as "from <name> (second phone): <label>", so they draw on the map and
  as AR pins with the app's existing spot style (not a separate sender-pin shape yet), and are removed in My spots.
- **M6a / M6b card.** The path thumbnail is drawn without map tiles under it (dashed purple line and points); the main
  map isn't changed until the pilot opens the path as a mission. The summary button reads "2 cautions · 2 unknown",
  "Checks · 1 problem" or "Checks · all OK"; it shows "Looking up ground heights 12 of 80…" while the lidar heights load
  (at most 25 s, then missing heights count as unknown).
- **M6c pages.** Two checks a page, Request / ‹ / Checks n / N / ›. Each row is status word and icon (OK check,
  Caution triangle, Problem stop, Unknown info), the check's name, one sentence, and "Source · …". Unknown uses the
  token purple (#D5B6FF) so it never looks like OK. No percentages anywhere.
- **M6d** (ground conflict) is the same card with the Ground clearance row as Problem; Review as mission stays enabled.
  The mission review shows the failed checks as warnings. Since Jan 2 a route that goes into known ground, or within 3 ft of
  it, is refused for automated flight (docs/AUTO_STICKS.md, "Ground check").
- **M7.** A caution banner in the normal warning row for 10 seconds: "Second phone disconnected. All control is back on
  this phone."

## Second phone

- **S1 / S1a / S1b.** One join page for scan and typed entry. Scan uses the app's bundled ZXing scanner (its own camera screen; Google's code scanner needed a Play services module download first and was dropped),
  not the pack 08 mission-scan viewfinder, as Astra's note suggests (separate from the continuous mission scanner).
  The four errors (wrong code, can't reach, another phone connected, stopped sharing) are told apart from the main
  phone's own words. The join button reads "Join", not "Join as Sam": the phone's model name is sent as its name.
- **S2-S5.** Flight strip, link readout, mode chip, "No flight controls", frame age (turns caution after 3 s), mini map,
  Drop pin, Suggest path, tilt scale and keys, zoom 1x / 2x / 4x (from the main phone's own steps), Full remote camera's
  column, Give back, and the S4 card with Take camera and a countdown from the 5 s quiet rule (the main phone has the
  last word; an early tap gets its refusal as a notice).
- **S6.** Pins are dropped on the map only (no tap on the video), with an optional label.
- **S7 height.** Stored in metres; the default is 40 m and shows as **131 ft** (Astra's frame shows 130). The − / +
  steps move it 10 ft at a time in whole feet within 66-393 ft (20-120 m). The ground sampling line on the main phone
  shows the real spacing (about 66 ft on a short path, wider on a long one), not a fixed figure.
- **S8.** A centred card with Reconnect (same address and code) and Leave; the camera stays with the pilot after a
  reconnect.

## Not built yet

- A sender-labelled pin shape on the main map and AR view (M5) — today pins use the My spots style.
- The full-screen ground versions of M2 / M3 and their "‹ Tools" header.
- Bright-sun versions are not separate layouts: every piece takes its colours from the app's palette, which switches
  with Menu › Settings › Bright-sun colours.
