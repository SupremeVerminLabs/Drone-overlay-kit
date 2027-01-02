# Testing DroneSurvey

Nothing in this app has touched a real drone yet. The maths and the demo drone are unit-tested, the APK builds, and an
emulator check opens the app in demo mode and holds Return home on the demo drone. Everything that talks to DJI needs the
checks below. Do them in order, in an open field, with the DJI Fly app installed as a backup.

## Install

1. On the phone, open the repo in the browser. It is public, so no GitHub sign-in is needed.
2. Open the repo, tap **Releases** (on a phone it's below the file list), open the newest **DroneSurvey build N**, open
   **Assets** and tap **DroneSurvey-latest.apk**.
3. Uninstall any older DroneSurvey first (each build has its own signing key until the optional signing secret is set),
   then open the downloaded file and allow the install.
4. Menu › Settings › About should say "DJI app key: included in this build".

## Practice in demo mode (no drone needed)

Menu › Settings › Demo mode. The pretend drone circles home at 60 m and answers the buttons; nothing is sent anywhere.

- **Land:** hold to confirm. It descends, stops about 0.6 m up and shows **Confirm landing**; hold that and it touches down.
- **Take off:** hold to confirm. It climbs to 1.2 m, hovers a few seconds, then climbs back to its circle.
- **Return home:** it flies straight back to the green H and lands. Try **Stop return home** on the way: it hovers, then
  carries on circling.
- **Camera:** Photo mode flashes the screen; Video mode's REC button counts up.
- **Map:** tap the small map to make it big, drag it, then tap **Re-center on drone**. The arrow by "To home" in the
  bottom strip points the way home relative to the drone's nose.
- **AR pins:** Menu › Layers › KML / KMZ files › add one with pins near you; they show on the pretend camera view and the map.

## On the bench (propellers OFF)

1. **Key and connection:** plug the RC-N1 into the phone, turn on the drone, open the app. The top bar should name the drone
   (DJI Mini 2 or Mavic Air 2) and show battery, signal and GPS.
2. **Live video:** the camera picture fills the screen, not stretched; tap the small map to swap.
3. **Camera:** switch Photo/Video mode, take a photo (the screen flashes), start and stop a video. Check the files on the card.
4. **Gimbal:** ▲ ▼ Level Down move the camera; the number under "Gimbal" follows. Also tilt with the remote's wheel and see if
   the number follows (if it doesn't, the drone isn't reporting the angle and the footprint/AR will lag behind the wheel).
4a. **Tilt above level:** press Level, then ▲. On a Mavic Air 2 each press tilts 10° up to +24°, on a Mini 2 up to +20°;
   the first press past level switches on DJI's upward tilt (no extra prompt). One more ▲ at the top says the limit. If it
   says the gimbal can't tilt above level, note the drone and firmware. Check DJI Fly afterwards still tilts as usual.
4b. **Video views:** Menu › Camera › Camera overlays › Video view. Survey: the heading box matches the top bar heading, the horizon
   line sits on the real horizon when you tilt (± a few degrees), TILT follows the wheel. Clean: nothing over the picture
   but the buttons and warnings. Put it back to Standard.
4c. **Synthetic view (fog view):** Menu › Camera › Camera overlays › Synthetic ground. With signal, the grid and ridge line appear
   within a few seconds; the ridges should line up with the real skyline when you pan and tilt (± a few degrees). Tap the
   SYNTHETIC label: 70% › Full › 40%. In Full the video is hidden behind the drawing. Turn off Wi-Fi and data, pan to a
   new direction: ground that wasn't loaded shows orange hatching, never plain ground. Open a planner mission that crosses a
   power line: the line shows in orange with a label saying how far its top is above or below the drone. Fly leaves it.
5. **DJI simulator:** Menu › Settings › DJI simulator. Take off and land in the simulator; the motors must stay off. Restart the drone after.
6. **Back button:** with the simulator flying, press back once: a message asks for a second press instead of closing the app.

## First flight (low, slow, close)

7. **Take off** with the app's hold button; it should hover at about 1.2 m. **Land** with the app.
8. Fly 20-30 m out at 15 m height: check height, distance, speed and heading against DJI Fly's numbers, and that the arrow
   by "To home" points back at you.
9. **Return home** from 50 m out; then **Stop return home** halfway on a second try.
10. Landing protection: land on grass and see if "Confirm landing" appears and works.

### Synthetic view in the air (clear day, line of sight)

11. At 50 m, compare the synthetic ridge line with the real horizon in each direction, and the height above the ground
    reading with DJI Fly's. Note any direction where they disagree by more than a few degrees or 20 ft.
12. Fly toward rising ground at a safe height: the "Ground ... below the drone" note should come before it's close.
13. With a mission that crosses a power line open, hover where you can see the line: the drawn wire should sit on the real
    one, and the review's Power lines lines should match what the planner showed.
14. Same mission, from well outside the line: the dashed magenta keep-out edges should sit either side of the real line at
    about the review's "Keep-out bubble" width. Don't fly into the bubble to test the red note; check it in demo mode
    instead (open the mission, pick a demo takeoff beside the line).
15. On the bench, open a mission whose planner marked a crossing **under by bypass** (an estimated wire height): the
    review shows a red "BYPASS" line first among the power lines, and in the fog view the line's label starts "BYPASS: est.
    wire" with a red edge near it, and stays on screen with the phone's largest font size. In demo mode, fly the demo drone past that crossing, land, and open
    Menu › Records › Flight log: that flight lists "Under ... on an estimated wire height (bypass)" once, with the time and place.
    Don't fly a real bypass under a line to test this.

## Switching between DJI Fly and DroneSurvey

Only one app can use the remote at a time. DroneSurvey lets go of it whenever it leaves the screen (Menu › "Free the
remote for DJI Fly when I switch away", on by default) and takes it back when you return. Nothing is sent to the drone
during a switch: it keeps flying on the sticks, and the remote's pause and return-home buttons work the whole time.

To switch: tap **DJI Fly ⇄** in DroneSurvey's top bar. To come back: Recents (or swipe up from the bottom edge and
sideways) and pick DroneSurvey. Double-tapping Recents jumps between the last two apps.

What Android itself decides (no app can change these):
- **"Open with" at plug-in:** with both apps installed, Android asks which one gets the remote each time the cable goes in.
  Pick either. **Don't tick "Always"** (or "Use by default"): that hands the remote to that app every time and the other
  app then has to ask for it. If it was ticked once, clear it in Settings › Apps › DJI Fly (or DroneSurvey) › Set as
  default › Clear defaults.
- **Using the remote in the other app:** Android lets an app use the remote only if it was picked at plug-in or the pilot
  taps **Allow** when the app asks. So if DJI Fly was picked, DroneSurvey asks once when it opens: a banner says "Tap Use
  remote here, then Allow". After that one Allow, switching back and forth needs no prompt until the cable is unplugged.
- **One app at a time:** while DJI Fly still has the remote open, DroneSurvey can't connect; it shows Close DJI Fly.
  DroneSurvey keeps asking every few seconds, so it connects by itself once DJI Fly lets go, and the video restarts.

Try it on the bench first (propellers off, drone on, simulator off), then in a hover at 10-15 m, close, with clear space:

11. **To DJI Fly:** tap DJI Fly ⇄. DJI Fly should connect and show video within a few seconds. Note how long it takes,
    and whether DJI Fly asks which app should use the remote (if it does, pick DJI Fly, and don't tick "always").
12. **Back to DroneSurvey:** the banner says "Reconnecting to the remote…" and the flight buttons read "Reconnecting…".
    Within a few seconds the drone's name, video and numbers come back. Note how long it takes.
13. **If it stays on Reconnecting:** after about 10 s, if the remote is plugged in, the banner says DJI Fly still has the
    remote and shows a **Close DJI Fly** button. Tap it, tap **Force stop** on DJI Fly's app info page, then come back.
    DroneSurvey keeps asking for the remote every few seconds, so it should connect by itself within about 3 s, with no
    replugging. Note whether it did. If not, swipe DJI Fly away in Recents, then unplug and replug the cable, and note
    which one worked.
13a. **Plugged in with DJI Fly picked:** plug the remote in, pick DJI Fly in "Open with" (don't tick Always), then open
    DroneSurvey. A banner should say "Tap Use remote here, then Allow"; tap it, tap Allow, and the drone's name and video
    should come up without replugging. Switch to DJI Fly and back twice: no more Allow prompts, and the video comes back
    each time. Note anything that needed a replug.
13b. **DJI Fly opened first:** open DJI Fly with the remote plugged in, then open DroneSurvey. Within about 10 s the
    Close DJI Fly button should show; Force stop DJI Fly and come back. It should connect without replugging.
14. **Back and forth a few times** in a hover, moving the drone a little with the sticks in each app. The drone should
    never twitch, change mode or start returning home because of a switch.

## Map, footprint, AR

15. **Footprint:** with the gimbal straight down at 30 m, the yellow box should be centred under the drone; tilt to -45° and
    the box should be about 30 m ahead. Compare with what the video shows.
16. **AR pins:** import a KML with a pin on something visible (a corner of a building, a car). Fly toward it: the pin should sit
    on it, within a few degrees. Note how far off it is, and whether it improves a minute after takeoff (compass settling).
17. **Lidar layers:** switch on a hillshade and the 10 ft contours near home.
18. **Weak signal / low battery warnings** show up as you'd expect (don't push these on purpose).

If anything fails, note the step number, what the screen showed, and the build number from Menu › Settings › About.

## Pack 02 acceptance checks that need the drone (Mavic Air 2 first, then Mini 2)

These are the parts of Astra's 23 acceptance tests that the emulator can't show (see [ACCEPTANCE.md](ACCEPTANCE.md)).
Do them on the bench first: **propellers off**, drone on a table, RC-N1 plugged into the phone, DJI Fly installed. Do each
on the **Mavic Air 2** first; repeat on the Mini 2 only after the Air 2 passes. Note the build number (Menu › Settings › About) with
every result.

B1. **Cutout and both rotations (U02):** on the S22+, rotate the phone both ways in landscape. Nothing you need (battery,
    warnings, Land, Return home, Confirm landing, the hold bar) may sit under the camera hole or off the edge.
B2. **Product name (Air 2):** the top bar says "DJI Mavic Air 2" (Mini 2: "DJI Mini 2"). If it says anything else, the
    camera footprint uses the wrong lens width (Air 2: 84°, Mini 2: 83°).
B3. **No commands before state (C01):** turn the drone on *after* opening the app. Until the numbers appear, the flight
    buttons read "Waiting for drone state…" and can't be pressed. Note how long until they come alive.
B4. **Telemetry without video (C02):** with the link up, cover the drone's camera or wait for video to start. The numbers
    and the flight buttons follow the drone, not the picture. Note whether the screen says video is missing or just shows
    black, and whether a banner says video is back before a picture appears.
B5. **Gimbal angle reported (Air 2):** tilt with the remote's wheel. If the gimbal number follows the wheel, the Air 2
    reports its pitch and the footprint/AR use it. If it stays put, note it (that's the Mini 2 firmware gap).
B6. **Hold and the drone's answer (H02, H05):** in the DJI simulator (Menu › Settings › DJI simulator, props off), hold Take off.
    The bar fires once; the panel waits for the drone's answer, then closes. If the drone ever refuses a command (for
    example Land while it is already landing), the panel must show DJI's reason and send nothing again by itself. Don't
    force a refusal on purpose.
B7. **Link lost mid-hold (H03):** start holding Return home in the simulator and unplug the RC cable before the bar
    fills. Nothing may be sent, then or after you replug.
B8. **Old answers after a reconnect (C01, C03):** in the simulator, hold Land, and right as it fires unplug and replug the
    cable. The screen must not show a stale "Land: sent" or old numbers as live after the replug; the buttons wait for
    fresh state.
B9. **DJI Fly switch on the bench (C04, C05):** steps 11-14 above, five round trips, propellers off. Count the reconnect
    time each way. After 10 s the banner must give the Recents tip, and the numbers must show "—", never old values as
    live. No command may be sent by a switch.
B10. **Demo with the real drone connected (D01):** turn demo on, connect the drone, hold Take off in demo. The banner says
    a real drone is connected; the real drone must not react at all (motors stay still, DJI Fly's log shows nothing).
B11. **Long session and repeated rotate/background (P01, P02):** leave the app on the map in the simulator for 20 minutes,
    panning fast now and then; then rotate and background it 10 times. Settings › Apps › DroneSurvey › Storage/memory, or
    just watch for stutter, a hot phone or the video freezing. Note anything.

Flight checks (only after B1-B11 pass, low, slow, close, in an open field):

F1. Steps 7-10 above on the Air 2.
F2. **Footprint (Air 2):** step 15.
F3. **AR across north (A01):** hover facing a pin, then yaw slowly through north (heading 359 → 0). The pin must slide
    smoothly, no jump.
F4. **AR pin accuracy:** step 16.
F5. **DJI Fly switch in a hover (C04):** step 14, three round trips at 10-15 m.
F6. Repeat F1-F5 on the Mini 2.

## Camera settings (bench, propellers OFF; Mavic Air 2 first, then Mini 2)

Open them by tapping the camera summary under the shutter ("4K 30", "Single"). A dot before a value means the drone itself
reported it on this connection. Nothing below has run on a real drone yet.

K1. **Read on connect:** connect the drone. Within a few seconds every row should get a dot. Note any row that stays without
    one, and any row greyed with "This drone says it doesn't support this" (that message comes from the drone).
K2. **Match DJI Fly:** compare the values with DJI Fly's camera settings (switch with DJI Fly ⇄). They should match.
K3. **Photo modes:** pick each photo mode in turn and take one photo with each. On the Air 2: Single, 48 MP, SmartPhoto, HDR,
    HyperLight, AEB (3 and 5), Burst (3, 5, 7), Timed shot (5 s; press the shutter again to stop the series). On the Mini 2:
    Single, AEB, Timed shot. Check the files on the card.
K4. **Format and ratio:** JPEG, then JPEG + RAW; 4:3, then 16:9. Check the files.
K5. **Video:** each resolution and frame rate in Normal; on the Air 2 also Slow motion (1080p 120 and 240) and HDR video.
    Record 5 s each and check the files. Then H.264 / H.265, MP4 / MOV, Normal / D-Cinelike (Air 2 only for the second of each).
K6. **Exposure:** Auto with EV -1, 0, +1 (watch the readout over the video). Manual: ISO 100 / 800 / 3200 and shutter 1/1000,
    1/60, 1 s (and 8 s on the Air 2, 4 s on the Mini 2). White balance: Auto, Sunny, Custom 3000 K and 8000 K. AE lock on and
    off. Metering: Centre, Average, Spot (may be refused; note which).
K7. **More:** Save to SD card / Internal (Air 2 only), Histogram on (a small graph appears over the video), Anti-flicker,
    Video standard (may be refused; note which). Grid lines are drawn by the app.
K8. **Refusals:** any change the drone refuses shows the drone's message in a short pop-up and the row keeps the old value.
    Note each one.
K10. **Digital zoom:** the 1x / 2x / 4x buttons sit at the bottom right beside the numbers, with nothing to open first, in
    the Standard and Survey views, on the big map and with a panel open; dimmed until the camera links. Clean view hides it with
    the rest of the controls (by design; Clean keeps only the flight actions, warnings, battery and REC).
    Mavic Air 2: DJI's SDK 4 has no zoom for the Air 2, so every factor is a crop of the live view: the picture should enlarge
    at once, the tile above the buttons should say "View crop", the camera view on the map should shrink to match, and AR pins
    should spread out to stay on their spots. A recording made at "4x" is not zoomed (only the view is).
    Mini 2: in 4K pick 2x; the line should say "Checking 2x" for about a second while the map view and AR pause, then the
    drone's own 2x shows. Pick 4x: the drone stays at 2x and the app crops the view the rest of the way. In 1080p 4x is the
    drone's own. If the drone refuses, the app should crop instead and say the drone refused.
    Switch photo/video: the drone's own zoom reads "—" until the drone reports it; nothing writes a zoom to fit the mode.
K9. **While recording:** start a recording; mode, resolution and format rows say "Stop recording to change this"; EV still
    changes.

## Survey log (bench, propellers OFF, then one short hover; Mavic Air 2 first, then Mini 2)

Every photo, and every video start and stop, taken with this app's shutter gets a record on the phone (Menu › Records › Survey records; saving and the strip are in Menu ›
Survey logging):
time, drone position and heights, camera heading and tilt, where the middle of the picture meets the ground, GPS, and the
drone's file name. Nothing below has run on a real drone yet.

S1. **File names (bench):** take one photo. Within a second or two the newest row in Survey records should show the drone's file
    name (DJI_xxxx.JPG). Compare it with the file on the card. With JPEG + RAW both names should show on the one row.
S2. **Video (bench):** start a recording, stop it after 5 s. Two rows (Video start, Video stop), both with the same .MP4 / .MOV
    name as the card.
S3. **Timed shot:** Timed shot 5 s, run it for three shots. Each shot should get its own row (the second and later marked
    timed_shot_series in the export), each with its own file name.
S4. **Heading and tilt (hover at 20-30 m):** point the camera north and straight down (-90), take a photo; then east at -45,
    take a photo. The line that pops up and the log rows should say heading about 000 and 090, tilt -90 and -45. On the Mini 2
    note whether the export says gimbal_pitch_source "reported" or "commanded".
S5. **Ground point:** export KML and open it in Google Earth. The -45° photo's ground_center_lat/lon should be about as far
    from the drone as it is high, in the camera's direction; check it against the picture.
S6. **Exports:** share CSV and JSON (private), then KML and GeoJSON (Include precise location in this copy) to Drive or e-mail; each opens (spreadsheet, Google Earth, geojson.io).
S7. **Clip samples (hover):** record 30 s. The strip's sample count should climb about one a second, separately from the REC
    time. In Survey records the clip's timeline should show about 30 samples; open one and compare heading and tilt with S4.
S8. **Clip gap (hover, close):** while recording, walk the remote out of link range for a few seconds (or cover its antennas),
    then come back. The clip should show a hatched gap with "Link to the drone lost", no samples inside it, and carry on as
    the same clip if the camera kept recording. The logger never starts, stops or retries REC.
S9. **Zoom (bench):** set 2x, take a photo; the record's detail should say Zoom 2x, and its footprint in the KML export should
    be about half as wide as a 1x photo's from the same spot. A photo taken while the zoom shows "…" says Not confirmed.
S10. **Private export:** export CSV and JSON without location and open them: no lat/lon, home, footprint or folder paths.


## Missions (Open mission, New mission, Automated sticks; Mavic Air 2 first, then Mini 2)

These came from the feature fork. Read docs/AUTO_STICKS.md first. Automated sticks are pre-alpha: they stay off at every
start, need arming, and every move you start waits for your hold and a 5-second warning. **Start mission is different:** its one
hold and one warning cover the whole mission, and each later leg follows by itself with no new hold and no new warning. The
remote's sticks, pause button and return-home button always win.

One hold can also fly through several waypoints. To really get one leg at a time: in the planner, tick **Take a photo** or
**Stop here** on every point; on the phone, don't use Start mission; and before each hold read the leg's card. If it says "Flies
through waypoint ...", that hold covers more than one leg (the in-between spots the planner adds to long stretches do this
too): don't hold, and change the plan first.

M1. **Open a planner mission (bench, props off):** Menu › Missions › Open mission › pick the .dsmission file saved from the planner.
    The review lists its warnings, legs and takeoff; nothing moves. Close it and open it again: same review.
M1b. **Scan from planner (bench, props off, no drone needed):** planner › File › Send to phone; phone on the same Wi-Fi
    (or the PC's hotspot): Missions › **Scan from planner**. The first time, Android asks for the camera: allow it. Point at
    the QR code: the sheet says it's getting the file, then opens the same review as M1, with the same name. Then check the
    refusals, each with a plain message and nothing opened: put the phone on mobile data only and scan ("couldn't reach the
    planner"); close the planner's window and scan the old code again ("isn't sending that mission any more"); scan any
    other QR code, like a web link ("isn't from the planner's Send to phone window" or "points outside your local network").
    Close the scanner with Close or Back: nothing changes and the camera light (if on) goes off.
M1c. **Scan from planner without Wi-Fi (bench, props off, no drone needed; PC and phone on no network at all):**
    - Small mission (a few spots): Send to phone says "One code". Missions › Scan from planner: the scanner sheet shows the
      phone's camera with a target frame and "Point at the QR code on your PC". It opens the same review as M1, with the
      message "Received from planner · checked". Turn on the light with Light on; it goes off when the sheet closes.
    - Big mission (an area scan of a few hundred spots): Send to phone says "Series of N codes" and shows "code n of N" at 4 a
      second. Scan: the ring fills and "Parts n of N" counts up; "Still to come" lists the missing parts. Look away half way
      and back: nothing is lost, it carries on. Press Slower twice (1 a second) and Pause/Resume: the phone still collects.
      When every part is in, the review opens with the same spots count as the planner.
    - Start a series, collect a few parts, then show a different mission's codes: the sheet asks "That's a different
      mission" with Start over / Keep this one. Keep this one: carries on with the first.
    - Scan any other QR code (a web link): "That QR code isn't a DroneSurvey mission code." Nothing opens.
    - A mission over 120 codes: the planner picks Same Wi-Fi link and says why (M1b).
    - In the air (DJI simulator is fine): Missions › Scan from planner only says to land first; the camera never opens. If
      the drone takes off while the scanner is open, the scanner closes.
    - Leaving the app while the scanner is open (Home, then back) pauses and resumes the camera; the remote stays with the
      app throughout (no switch to DJI Fly).
M2. **Takeoff check:** with the drone powered at the planned takeoff, the review says the takeoff matches; move 30 m away and
    it offers Fly to spot 1 by hand or a takeoff shift. Pick neither and check nothing is sent.
M3. **Route on screen:** Start the route. The map shows the takeoff, the route and the next spot; the lead-to-spot card
    sits at the bottom. Fly by hand to spot 1: the card counts down the distance and height.
M4. **New mission:** Menu › Missions › New mission › Waypoint mission, tap three points, review, save. The saved file opens in the
    same review.
M5. **Automated sticks, one leg, low and close:** only after M1 to M4. Menu › Missions › Automated sticks › hold to turn on, arm, start
    one leg at 15 m with nothing nearby. Touch the sticks during the warning: it must cancel. Touch them during the leg: it
    must stop and give the drone back. Press the remote's pause button: same.
M6. **Field mission on a slope, no false "Takeoff moved":** on a hillside, make a New field mission with the takeoff where
    the drone sits, then power the drone up there (props off). Opening the mission must not say "Takeoff moved". Carry the
    drone 20 m away (or 6 m higher) and it must say it.

### Dronelink-style mission additions (feature/dl-app; demo first, then bench, then one low flight)

None of these adds a way to fly by itself, but the old "on a real drone a leg is shown only" is gone: since Dec 31, **holding to
start a leg makes a real drone in the air fly itself**, and nothing in the app refuses it for being a real drone. Untested in
real flight. On the real drone, do the rows below by hand: do NOT arm, hold to start a leg or hold on the **Start mission**
card. Mavic Air 2 first, then Mini 2.

D1. **Mission library (demo, no drone):** Missions › Demo sample, close it, open Missions again: **Mission library** shows
    "Demo sample mission" with "Demo sample", the date, size, drone and spots. Rename it, save it (it moves to the top and
    says SAVED), open it (same review), delete it (asks once). Scan a mission from the planner (M1b): its review and its
    library row say **Received from planner · checked**. Restart the app: the library is still there.
D2. **Progress and resume (demo):** open the Demo sample, Use as guided route, fly (or skip with Next and the demo drone)
    until spots 1–3 are done, End route. The review says "Done: spots 1–3 of 5 · Resume from spot 4", the map fills spots
    1–3, and the main button reads **Resume from spot 4**. Force-stop the app and open it again: same. Press Resume: the
    route bar shows spot 4. **Clear** forgets the progress (only while no route runs). A changed file starts its own progress.
D3. **Start from spot / part (demo):** in the review, **Start from spot…**, pick spot 3, Start here: the route bar shows
    spot 3. The Demo sample has two battery parts: each row shows "Part n of 2 · spots …" with its own time, and its
    **Start** begins at that part's first spot. The route bar's second line starts with "Part 2 of 2" on spots 4–5.
D4. **Resume goes through every check (bench, props off, then a low flight):** with a plan that has a safe start climb,
    resume from a later spot: the route guides spot 1 (the climb over the takeoff) first and then goes on to the resumed
    spot. Power the drone 30 m from the planned takeoff: the takeoff check asks again and its words name the spot the run
    starts at. In the low flight, follow the route by hand (Lead me) and do NOT arm or hold to start: legs are no longer shown
    only, so the hold makes the real drone fly itself.
D5. **Points of interest and planning zones (demo, then bench):** the Demo sample draws "POI · Demo adit" and a dashed
    orange circle labelled "Planning zone · No-fly: Demo houses" on the map (planning only: they are not drone geofences
    and nothing stops the drone at them). With AR pins on, the POI shows as a pin on the video; its height is marked as a
    guess when the file has no ground heights. Spot 3 of the sample says "Faces Demo adit" in the route bar.
D6. **Turn-and-shoot spots (demo):** a planner panorama or inspection point gives spots in one place. On the second of
    them the route bar says "Turn in place to N°" and the leg review says the drone only turns. In demo, the leg turns the
    demo drone without moving it; touching the sticks stops it as with any leg.
D7. **Low battery (demo, then a real flight with a nearly flat battery, close and low):** demo: take off, Menu › Settings ›
    **Try low battery**. A banner at the top of the centre says "Low battery: returning home in 10 s" and counts down, and
    the phone says it aloud; Return home, Stop, Land and the battery stay visible. After the countdown the demo drone flies
    home and the banner offers **Cancel return home**, which is the same as the flight column's Stop return home. On the real
    drone the app only reads DJI's own countdown: it never starts, confirms or cancels it. Once the drone is returning, Stop
    return home (the banner's or the flight column's) takes it back, as before. Check the banner's numbers against the
    remote's own warning.

### Pack 08 phone screens (feature/p08phone; demo first, then bench with props off)

Restyle only: the same checks and locks as D1-D7 (where their wording differs, these are current). Look at each in the
normal and the bright-sun theme.

P8-1. **Missions home (ground and air):** on the ground the sheet says ON THIS PHONE with **Scan planner QR** first, then
     Import plan / New field mission, Mission library / Demo sample. Take off (demo): it says IN FLIGHT, the scan
     tile turns amber ("Scan a planner QR on the ground") and the library shows **Library locked**. An open library or
     scanner closes when the drone takes off.
P8-2. **Scanner:** camera on the left with "Phone rear camera" and **Torch off/on** over it; Close and the X both release
     the camera (the phone's camera light goes off). A series shows a ring "n / N", "n parts collected", "m still missing"
     and the first five missing numbers "+ more"; **View missing parts** shows each number as a box. A code from another
     mission says "Different mission" and keeps the first one (**Continue** it, or **Discard and switch**). A file that fails
     its check says **Transfer stopped**, nothing opens, and **Scan a fresh code** starts again. **Import a file instead**
     closes the camera and opens the file picker.
P8-3. **Received first step:** a mission from the planner opens on its estimates, "Received from planner · Checked", the
     warning count, **Open once** / **Save to library**. Both go to the normal review (every warning, takeoff check, safe
     start); nothing moves.
P8-4. **Library pages:** Recent / Saved tabs, search, rows with source, date, drone, spots and size (saved rows carry the
     library mark). A row opens details: Open mission review, Rename (own page, "LOCAL NAME ONLY"), Share file (Save mission
     file to Downloads, or Android Share; open the copy in the planner with File › Open mission and compare it), Save / Stop
     keeping, Delete from phone (own page, red button; the PC file is untouched).
P8-5. **Resume, parts, start from:** after D2 the review shows a resume card ("Done: spots 1–3 of 5", "Resume from spot 4")
     and the map draws the flown legs dashed white, the rest solid. Parts show as coloured chips (teal, yellow, lilac) with
     their spots, time and Done / Review / Later. **Start from spot…** opens its own page: number chips round the next spot,
     **Find spot** (minus, plus, slider), "Spot 5 · Part 2 of 2", "Spot 4 stays incomplete." While the route runs, a
     "Part n of N" chip sits at the top left of the centre.
P8-6. **Low battery:** D7's banner now has a ring counting the drone's seconds and the spoken line; still no cancel during
     DJI's countdown, and **Cancel return home** once it's returning. Return home, Stop, Land and the battery stay visible.
P8-7. **POI and zones on the map:** POIs lilac, no-fly planning zones amber with a solid edge, keep-in zones cyan dashed,
     each still labelled as a planning zone.

## Above-obstacles missions (heights set above treetops and roofs; Mavic Air 2 first, then Mini 2)

The Windows planner can set each spot a clearance above the highest lidar surface (treetops, roofs) instead of above bare
ground (docs/MISSION_FORMAT.md, "Above-obstacles heights"). The app flies the saved heights exactly like any other mission:
every lock, limit, hold and warning is the same. Lidar can be years old and misses thin wires, bare dead snags and anything
built or grown since. It is a planning aid, not a promise of clearance.

O1. **Open it (bench, props off):** in the planner, turn on Above obstacles, save a short mission over trees you know, copy
    it to the phone and open it from Missions. Under "Heights above planned takeoff" a box should show:
    - "Height: 33 ft above treetops and buildings (lidar)" (or the clearance you set),
    - one line per source with its year and age, for example "USGS 3DEP lidar, CA_X_2018 (2018, 8 years old)",
    - a caution when the lidar is more than 5 years old,
    - any assumed height or spot with no lidar marked "Unknown ·" with a "?" (amber, never green),
    - always: "Thin wires, bare dead snags and anything built or grown since the lidar can be missed. Watch the drone."
    Check that Highest and each spot's height match the planner, and that the warnings, takeoff check and buttons are the same
    as for any other mission. Open a normal (above ground) mission: no box.
O2. **First real flight: plan it.** Pick a spot with open sky around the takeoff, good light, little wind and one tall tree
    or building you can see the whole time. Plan the first above-obstacles mission with a big clearance (65 ft / 20 m or
    more), short (3 or 4 spots), along a line you can walk under, and with no "Unknown" lines in the box.
O3. **Start high.** Take off and climb by hand above the tallest thing near the route before starting any leg. Fly spot 1
    by hand first (Lead me), then one leg at a time: every point set to Take a photo or Stop here in the planner, no Start
    mission, and no hold if the leg's card says "Flies through waypoint ..." (see the Missions section above).
O4. **Watch the clearance over the tallest tree.** Have a spotter stand to the side (not under the route) where they can see
    the gap between the drone and the treetop. Use the camera tilted down as a second check. The gap should look like at
    least the planned clearance.
O5. **Abort straight away (sticks, pause button, or climb) if:** the gap over any tree or roof looks smaller than about half
    the planned clearance; you see wires, a mast or a dead snag near the line; the drone drifts toward something; you lose
    sight of it; the link weakens; or anything in the box said "Unknown" for this part of the route. Climb first, then move.
O6. **After the flight:** write down, per tall object, the planned clearance and what you saw (and the lidar's year). If
    trees were clearly taller than planned, raise the clearance or the tree growth setting for that area, or do a camera
    check first.

## Models on the phone (review copies from the PC; Woodlands phase 1, ground only)

A review copy (.dsreview, docs/REVIEW_PACKAGE.md) is made in the planner's Models and copied to the phone. It is for looking
only: it has no mission or flight controls and nothing in it changes the drone. These checks need no flight; do them in demo
mode first, then with the real drone on the bench, propellers OFF.

M1. **Open it:** Menu › Records › Models (or Missions › Models) › Open review copy, pick the .dsreview. The first screen shows
    the name, who made it and when, "Read-only", the layer list, the scale line, and "Location included / Keep this copy
    private" when the copy says where it is. Feet and acres show only for an approximate or surveyed copy (approximate says
    "About"); a local copy says "Local scale: shape only, no feet or distances" and shows no feet anywhere, including no
    scale bar under Compare.
M2. **Points:** Open › Points. One finger turns and tilts, pinch zooms, two fingers move; Reset view comes back. "Color by
    height" goes blue (low) to pink (high); Photo colors goes back. "Reduced sample: N of M points" when the planner's copy
    had more points than the phone keeps (200,000). Turning should stay smooth; note the phone model if it stutters.
M3. **Ground:** with a ground layer, the bare ground turns the same way, and places without ground data are empty gaps,
    never smoothed over; the gap line says how much is missing. Without a ground layer: "No ground layer" with the steps to
    add lidar or a terrain grid on the PC, a "Photos only" label, and "Keep viewing points".
M4. **Compare:** with two or more lined-up layers, drag the divider across the picture; Left and Right step through lined-up
    layers only, never the same layer on both sides. "Different years" shows when both layers have dates in different years.
    A copy with fewer than two lined-up layers says swiping needs two and shows one layer at a time (Show: … steps through
    every layer, lined up or not, alone).
M5. **Bad files:** a .dsmission, a random zip, a copy from a newer planner ("Update the app"), a copy over 200 MB. Each gives
    one plain message on the Models sheet and the app stays as it was. A copy with one damaged layer opens with "Some layers
    couldn't be read" naming it.
M6. **Ground only (demo drone, then real drone on the bench, props off):** with the demo drone flying, Menu › Records › Models and
    Missions › Models say "Models open on the ground only. Land first." and nothing opens. Open Models on the ground, then take
    off (demo) or start the motors (bench, props off): Models closes at once with "Models closed: the drone isn't on the
    ground", back to the flight screen, nothing moves. A file picked after take-off is refused the same way.
M7. **Never covers the flight controls:** while Models is open on the ground, Return home, Stop, Land, the warnings and the
    battery stay where they always are and work as usual.

## Airdata track (demo first, then one short flight)

A1. **Demo:** demo mode, take off, circle a minute, land. Menu › Records › Flight log › the flight › Save track saves a file ending _v2.csv.
A2. **Battery data (answers whether the drone reports it):** after a real flight, open that CSV. Note which of currentVoltage,
    currentCurrent, batteryTemperature(c) and Battery_Cell1 to Battery_Cell3 have numbers, for the Mini 2 and for the Air 2.
A3. **Airdata:** upload the CSV on Airdata's manual upload page; note whether it is accepted and the charts look right.

## Link signal in the track (one short flight out to 300 m and back, Mavic Air 2 first, then Mini 2)

The track now carries the radio link's own figures for the PC planner's flight import (docs/FLIGHT_IMPORT.md). Which of them
these drones send through DJI's SDK is unknown until this flight.

S1. **Pilot position:** phone location on. After landing, Save track and open the CSV: pilot_latitude / pilot_longitude are
    filled and sit where you stood.
S2. **Video bitrate:** videoBitrate(Mbps) has numbers and falls as the drone gets farther away.
S3. **Band and channel:** linkBand and linkChannel are filled. They are read once when the drone connects, so a channel change
    in the air is not seen; note whether DJI Fly showed a change.
S4. **Interference and warnings:** interference(dBm), interferenceFreq(MHz) and noiseFloor(dBm) have numbers (note whether the
    dBm figures look like real dBm, roughly -110 to -60); fly once near a busy Wi-Fi spot and note whether linkWarnings shows
    STRONG_..._INTERFERENCE.

## Tap to locate (demo first, then one hover over ground you can walk to)

T1. **Demo:** press and hold a spot on the pretend picture. A message says "Pinned 38.xxxxxx, -120.xxxxxx, likely within …"
    and a new pin shows in My spots (map and AR). Holding the sky, or just under the horizon, says to hold lower and adds
    nothing. A quick tap does nothing, and pin labels on the picture still open as before.
T2. **Real drone, one hover at 30 to 60 m:** put the gimbal at about -45°, hold the picture on something you can walk to
    (a fence post, a car). Walk there with the phone and compare: the miss should usually be inside the "likely within"
    figure. Try once with the gimbal near -15°: the figure should grow, and so should the miss.
T3. **No ground heights (airplane mode, no offline area):** the message ends "(level ground guess)" and the pin's note says
    it assumes level ground.
T4. **Never flies:** holding the picture sends nothing to the drone; the remote's sticks, Return home and Stop work as usual.

## Spoken field notes (demo first, then one hover over ground you can walk to)

V1. **Demo:** the Note button sits halfway down, just left of the tilt scale. The first hold asks for the microphone. Then hold Note still: a
    fill runs across it, the phone buzzes and "Recording 0:00" shows. Say a few words and let go. A message says "Voice note
    pinned as Spot N" with the words (or "audio only" on a phone without on-device speech-to-text), and the pin shows where
    the middle of the picture met the ground. A quick tap or a brush past it records nothing; sliding off before letting go
    throws the note away.
V2. **Speech-to-text:** on Android 13 or later with on-device speech recognition installed (Settings, Google, Speech or the
    phone maker's own), the words show in the message and in KML / KMZ files > Voice notes. Older phones keep the audio only.
    Nothing is sent off the phone for the text.
V3. **Real drone, one hover at 30 to 60 m:** gimbal at about -45°, hold Note while the centre of the picture is on something
    you can walk to. Walk there: the pin should be about as close as a tap to locate pin (T2). With the gimbal level, the note
    is pinned at the drone instead and says so.
V4. **Never flies:** holding Note sends nothing to the drone; the remote's sticks, Return home and Stop work as usual while it
    records. Play a note from KML / KMZ files > Voice notes after landing.
V5. **Wind noise:** check whether the words still come through with the remote's fan and wind on the phone; the audio is kept
    either way.
## Photos by distance (hand-flown mapping; demo first, then one small grid at 80 to 100 ft)

Fly a mission's lines by hand (a grid, a corridor, a facade's rows or an oblique pass) while the app takes a single photo every few feet (core/HandMapping.kt). The
app never moves the drone. Photo gap: DJI lists 2 s as the shortest Timed shot for JPEG, 5 s with RAW, 7 s for the Air 2's
48 MP; the card's "under N mph" keeps one photo per planned spacing at that gap.

H1. **Demo:** Missions › New field mission › Scan an area, review, use as a guided route. The route bar has a camera button;
    it switches to the hand-mapping card: "Line 1/N · … left", which way to steer, the speed. Nothing is shot until
    Photos on. Next line moves the guide only (it wraps round to the first line not done); the X goes back to spot by spot.
H2. **Camera mode:** set Timed shot in Camera settings and press Photos off › on: a message asks for Single photo, and photos
    stay off. Back to Single (or 48 MP on the Air 2), and Photos on works.
H3. **Real drone, JPEG:** fly line 1 at the speed shown. Count the photos on the SD card: about one per spacing, never two
    within 2 s. Then fly a little faster than shown: the card turns yellow ("Slow to …") and the photos spread out.
H4. **RAW + JPEG:** the speed shown drops (5 s gap). Check that no "Photo missed" messages come at that speed.
H5. **Turns:** photos stop when the drone leaves the line (more than about 13 ft off) and start again on the next one; the
    guide moves to the next line by itself once you're past the end of the line.
H6. **Never flies:** with Photos on, the remote's sticks, pause, Return home and Stop work as usual; landing or recording
    video stops the app's photos.
H7. **Facade (planner Facade item, Air 2 first):** each row is a line. Between rows the card says "↑ … ft to line height" and
    no photos come on the climb. With the nose not facing the wall it says "Turn nose …"; with the camera tilted it says
    "Tilt camera to level" with a Tilt button beside it, and the button sets it; no photos are taken until the camera and nose face the planned way. Count one row's photos against the planned spots.
H8. **Corridor with a bend (planner Corridor or field Corridor):** a bend up to 60° stays one line; the steer arrow follows the
    bend and "… left" counts along it. Check photos keep coming through the bend at the speed shown.
H9. **Oblique pass (planner grid with oblique passes):** the card asks for the pass's tilt (for example 45° down) and nose
    direction before "On line". Check the photos on the SD card face the way the plan does.

## After-landing field check (demo first, then one short survey)

F1. **Demo:** set the camera to Photo and the gimbal to Down, take eight photos, then Menu › Records › Survey records ›
    Field check. It shows the share of the area two or more sharp photos cover and the spots to reshoot. **Check photos
    for blur** reads the pretend previews: DEMO_0004 and DEMO_0008 come back as blurred. **Pin reshoot spots** adds them
    to My spots, so they show on the map and as AR pins.
F2. **Real drone, after landing (motors off):** open Field check and tap Check photos for blur. Note whether the Mini 2 /
    Mavic Air 2 lists its photos and sends previews (the camera goes into playback, then back to Photo), how long it
    takes per photo, and that the camera is back to shooting afterwards. If it says the drone listed no photos or the
    camera can't show its photos, write the exact message down.
F3. **Blur:** take one photo while yawing fast or with the gimbal moving; it should be in the "Look blurred" list. A
    photo of water or plain snow may be listed too: that's expected, look at it yourself.
F4. **Gaps:** with a guided scan or a mission with a grid area open, skip a line on purpose. The skipped strip should
    show as a reshoot spot "no photo covers it" or "only one sharp photo covers it", roughly where you skipped it.
F5. **Never flies:** the check refuses while flying, sends only the playback and photo-mode switches, and copies, changes
    or deletes nothing on the card.

## Temporary restrictions and nearby planes (on the ground first, then one short flight)

R1. **Temporary restrictions:** Menu › Safety › Temporary restrictions. It says Unknown, None within a mile, or names a TFR, with
    "Checked … ago". Where tfr.faa.gov shows a TFR within about 30 miles, an orange dashed shape is on the map in the same place.
R2. **Airplane mode:** with no signal it says Unknown (or keeps the last answer with its age), never "none".
R3. **Nearby planes:** Menu › Safety › Nearby planes lists planes with distance, direction and height; near an airport, compare
    with a flight-tracking site. Yellow dots show on the map while the screen is open.
R4. **Take-off hold:** the hold shows a "Temporary restrictions:" and a "Planes:" line; the hold bar works exactly as before.
R5. **AirSense (Air 2 only):** the planes screen says either "no reports from the drone yet" or gives AirSense's level. Note which:
    this answers whether SDK 4.18 passes AirSense to apps.
R6. **Never flies:** none of these send anything to the drone; sticks, Return home and Stop work as usual.

## Wind from the lean and sun for mapping

W1. **Demo:** hover the demo drone (arm automated sticks, which makes it hover). It has a pretend 9 mph west wind: after
    5 seconds the weather panel's "At the drone" line reads about 9 mph from the W, and nothing warns.
W2. **Real drone, calm day:** hover 5 seconds at 30 to 60 m. The reading should say calm or a few mph. Note the lean shown:
    that is the drone's own bias, and if it is over 2° the low end of the figures is off by that much.
W3. **Real drone, windy day, with a check:** hover at about 10 m next to a handheld wind meter held up high (or a weather
    station close by), and again at 60 m. Note the app's reading, the meter's, and the drone (Mini 2 or Air 2). Three or four
    such pairs per drone are enough to say how far off it is, and to correct the figures in WindAloft.kt.
W4. **Direction:** on a steady breeze, the "from the" direction should match the forecast's or a flag's within a compass point.
W5. **Sun:** an hour before sunset, the checklist's "Sun for mapping" row should read Check, and the take-off confirm should
    carry a "For mapping" line.


## Inspection notes (demo first, then one hover over something you can walk to)

I1. **Demo:** Menu › Inspect › Inspection notes › Mark problem. The demo's drawn picture freezes; drag a box below its
    horizon, type a note, Save. The toast gives "likely within"; the note shows in the list and as "Problem 1" in My spots.
I2. **Real drone, still quality:** hover over a roof or a fence at 20 to 30 m and mark something small. In Open (the report), the
    still should be sharp enough to see what was boxed (it is the live video at 1280 px, not the full photo).
I3. **Real drone, place:** mark something you can walk to (a parked car, a fence post), then walk to the pin. Note the
    distance off against the "likely within" figure, with the tilt used. Same limits as tap to locate (T-rows above).
I4. **Full photo link:** take a photo, then mark within 20 seconds. The report's "Full photo" row should name that photo's
    file on the drone's card. Mark again a minute later without a photo: no "Full photo" row.
I5. **Report:** Share to email or Drive and open it on a PC: map, stills with boxes and notes, links to OpenStreetMap.
    Chrome's Print › Save as PDF should keep each problem on one page.
I6. **Never flies:** marking only reads the picture and the drone's state; the drone keeps doing what the pilot tells it.

## On-screen sticks (demo, then DJI's simulator; never a real flight yet)

J1. **Demo:** Menu › Missions › Automated sticks › turn on › On-screen sticks on › arm › Screen sticks › hold to start. After the
    5-second warning the two sticks turn from grey to white. Push the right stick forward: the demo drone moves forward and
    LAST SENT shows "fwd". Let go: it holds still.
J2. **Simulator (Mini 2, then Air 2):** the same, with DJI's simulator on. Each direction alone, half and full stick. Note whether
    the drone moves the way the stick points (DJI's pitch/roll naming is easy to get backwards).
J3. **Your sticks win:** mid-move, touch the remote's sticks. The run locks at once and the remote flies.
J4. **STOP and pause:** STOP on screen and the remote's pause button each end it; the sticks grey out.
J5. **Idle:** leave both sticks alone 20 s: it brakes and hands back.

## Flight gauges (demo first, then one short flight)

G1. **Demo:** in flight the left side of the centre shows Home battery and Above ground, the right side Footprint and (after
    5 s of hovering) Wind. Menu › Camera › Camera overlays › Flight gauges turns each off on its own.
G2. **Home battery:** on a real drone the card should say DJI and match DJI's own "battery needed" figure once the drone sends
    it. If it says EST, note the estimate against the battery used flying home; the figures in FlightGauges.kt are guesses.
G3. **Above ground:** over a slope, compare the card with the height DJI Fly or a laser rangefinder gives. Without lidar
    ground heights the card says Above take-off instead.
G4. **Footprint:** camera straight down at 60 m, the card's size against two marks on the ground a known distance apart.
G5. **Overlap:** Timed shot looking straight down: the card reads "at this speed", then "last 2 photos" once the survey log
    has two photos; check it against the overlap the mapping program reports for the same photos.
G6. **Range to the centre:** hover with the centre cross on a mark a known distance away (a pole, a tape on the ground, a
    corner measured on a map). The card's range and ASL height should match within its ± figure. Say whether it read
    USGS or FLAT, and note how far off it was over a slope.
G7. **Home point on the video:** fly out 100 m and turn to face the take-off spot. A green Home pin should sit on the spot
    with the right distance, and turn into an edge chip when the spot is just off the side of the picture.

## Obstacle sensors in 3D (on the ground first, then one slow hover; Mavic Air 2, then Mini 2)

The app only listens to DJI's obstacle readings; it never changes DJI's braking or avoidance settings.

O1. **Does the Air 2 send them?** Drone on, props off, on a table. Menu › Aircraft › Obstacle sensors. Hold a hand 1 m in front of
    the nose: Front should read about 1 m and a red slice appear ahead. If Front stays "no reading from the drone yet", the SDK
    isn't passing them to this app; note it.
O2. **Which source:** the app prefers DJI's 1-degree perception data and falls back to the older sectors. With the hand moving
    slowly left to right, the slice should follow smoothly (perception) or jump in a few steps (sectors). Note which.
O3. **Left and right, for each source:** hand at the nose's right, then left, then behind on each side. The slice must be on
    the same side in the 3D view (drag it to look from behind), and the Front/Back line must say the same side.
    - Sectors (slice jumps in steps): if the back slices are swapped, the back sensor's sector order is backwards
      (core/Obstacles.kt fromSectors). Once right, set `SECTORS_BACK_SIDES_CONFIRMED = true`.
    - Perception (slice follows smoothly): the app assumes DJI's first value is the nose and the angle grows clockwise (to the
      right); DJI's v4 pages contradict each other on this. Hand at the nose's right must give a slice and "right of the nose"
      on the right; if it shows on the left, the direction is backwards (core/Obstacles.kt fromPerception). Hand straight
      behind must give a slice behind, not in front. Once right, set `PERCEPTION_SIDES_CONFIRMED = true`.
    Until then the panel says left and right aren't confirmed for that source.
O4. **Distances:** a wall at 2, 5 and 10 m, measured with a tape: compare Front and Back with the tape.
O5. **Down:** in a hover at about 2 m, Down should match the height. Climb slowly past 8 m and note what it says there:
    "sensor not in use" (DJI stops using it), "no reading", or a height. It must never say "nothing within". Same on the Mini 2,
    whose panel should show only the downward cone.
O6. **Flight screen card:** turn on "Show on the flight screen"; the small 3D drone sits above the left gauges and opens the
    panel when tapped. It must never cover the flight buttons. Switch the remote's link off (or walk out of range): within a few
    seconds the card's readings go grey and read "–" (or the card goes away), with no coloured slices left.

## Other drones from Remote ID (on the ground first, then one short flight; needs a second Remote ID drone or broadcast module)

D1. **Switch:** Menu › Safety › Other drones says "Not listening." until Listen for Remote ID is pressed. The first time, Android
    asks for Nearby devices and Location; after a no, the screen says how to allow it in Android's settings.
D2. **Another drone:** with a friend's Remote ID drone (or a broadcast module) powered on nearby, it is listed with its ID,
    distance and direction, Bluetooth or Wi-Fi, and its pilot's place. Pink dot on the map, dashed line to the pilot. Note which
    of Bluetooth and Wi-Fi it was heard by, and from how far away it is still heard.
D3. **Your own drone:** the Air 2 (and the Mini 2, if it broadcasts) either isn't heard or is listed as "Probably yours" and gives
    no warning. Note which.
D4. **Warning:** another drone within 600 m gives a caution banner, within 150 m a danger one; Accept hides it until another drone
    shows up. Advice only: nothing is sent to either drone.
D5. **Off:** Stop listening clears the list and the map dots. Your own drone's Remote ID is unchanged (check in DJI Fly).

## Planes and drones on the video (demo first, then on the ground, then one short flight)

AT1. **Demo:** demo mode, camera levelled: a pretend plane "DEMO1" circles ahead to the east-north-east as a pin on the video
     and a yellow dot on the map. With Remote ID listening on, the pretend drone shows as a pin too, red or amber by distance.
AT2. **Online plane:** near an airport or under a flight path, a plane from the feed shows on the video where you can see it in
     the sky, within a few degrees. Note how far off it is, and whether its "ft above / below" matches what you see.
AT3. **AirSense direction:** on the Air 2, when AirSense reports a plane that the feed doesn't have, its pin says "rough place".
     Note whether it sits in the right compass direction from the drone or only relative to the drone's nose (the app reads it
     as a compass point).
AT4. **Drawn once:** a plane on both the feed and AirSense, or a Remote ID drone heard over both Bluetooth and Wi-Fi, shows one
     pin, not two.
AT5. **Switch:** Camera overlays › Planes and drones off hides the pins only; the banner warnings still show. Tapping a plane
     pin opens Nearby planes, a drone pin opens Other drones.
AT6. **Never flies:** nothing here sends anything to the drone; sticks, Return home and Stop work as usual.
AT7. **Wi-Fi Aware:** with Remote ID listening on, Other drones says if the phone has no Wi-Fi Aware. Note what it says on the
     OnePlus Nord and the S20 FE, and whether a drone that sends Remote ID over Wi-Fi Aware is heard ("Wi-Fi Aware" in its row).

## Past flights on the PC (after the link signal flight, S1-S4)

P1. **Import:** copy the saved _v2.csv to the PC; planner File › Past flights › Add flight… draws it where you flew, white
    dot where you stood. Opening the same file with File › Open goes to Past flights, not into the mission.
P2. **Against the estimate:** Compare in 3D view, Signal range › Compare past flights. Note the "typically within" figure,
    and whether the coloured track looks like what DJI Fly showed (bars dropping where you expected).
P3. **Tune:** Tune to them, then fly the same place again another day and compare that flight with the tuned model: the
    typical error should be close to the tuned one. Note the offset and full-bars figures it settled on.
P4. **Interference:** fly once past a known Wi-Fi spot or cell mast. Note whether a possible interference ring shows there,
    and whether DJI's own warning shows in "What DJI reported".

## Game controller buttons (on the ground, then one short flight)

K1. **Pair:** pair a Bluetooth game controller (Xbox, 8BitDo or similar) with the phone. Menu › Settings › Game controller lists its buttons.
K2. **Camera:** A takes a photo (or starts / stops video), B switches photo / video, X levels the camera, Y points it straight
    down, D-pad up / down tilts 10°, LB / RB zoom. Note any controller whose D-pad does nothing.
K3. **Never flies:** no button moves the drone; the remote's sticks, Return home and Stop work as usual.

## Clip subtitles (one short video; demo first)

T1. **Export:** Menu › Records › Survey records › a video clip › Export clip › Subtitles › Save a copy. Name the file like the
    video (DJI_0042.MP4 → DJI_0042.srt) and copy both to a computer.
T2. **Line-up:** open the video in VLC: each second shows height, speed, heading and tilt, and the time. Note any offset
    between the subtitles and the picture (the clip log starts when the app sees the camera recording).
T3. **Private:** without "Include precise location" the subtitles hold no coordinates; with it, each line has lat, lon.

## Live stream (on the ground first, then one short flight; needs mobile data or Wi-Fi on the phone)

L1. **Address:** Menu › Share › Live stream. Paste a YouTube (or own server) rtmp:// address with the stream key; the field is
    dotted and "Sends to" hides all but the key's last 4 characters. Start stays grey for a non-rtmp address.
L2. **Start:** with the drone connected and video on screen, Start streaming. The panel says "Live to …" with kbps and fps
    within a few seconds, and the stream shows on the service (note the delay). Note what DJI code comes back if it fails.
L3. **rtmps:** try Facebook's rtmps:// address: note whether SDK 4.18 streams to it or only to plain rtmp://.
L4. **In flight:** fly a few minutes; the stream keeps going, flying is unchanged. Pull the phone's data: the panel says the
    stream stopped. Stop streaming ends it on the service too.
L5. **Badge:** while streaming, a red LIVE badge stays in the top bar in Standard, Survey and Clean, over open panels, and beside REC
    while recording, with the battery still showing. It goes within a few seconds of the stream stopping. Landed, switch demo mode on while streaming:
    the badge stays, and Menu › Share › Live stream still stops it.

## Photo hints in the planner (after a flight; nothing is sent to the drone)

PH1. **Download once:** File › Models › Look over photos › Download the model. Turn the internet off, close and reopen the planner:
    photos can still be picked and looked over.
PH2. **Known problems:** fly past things you have already checked by eye (rust, a cracked wall, a puddle, a branch on a wire) and things in
    good order. Note for each photo which known problems got a hint, which didn't, and how many hints were on nothing. Try 33 ft and 66 ft
    away: small cracks may need the closer one.
PH3. **Time:** note the PC and the minutes for 20 full-size photos. The planner should stay usable, and Stop should end it within a few seconds.
PH4. **Map:** Show on the map puts each mark where the drone was for that photo. Compare two with the flight track.
PH5. **Report:** share an inspection report from the phone, add two ticked hints to it, and open the saved copy in a browser. The phone's
    problems are unchanged and the hints sit in their own section. Print to PDF too.

## Check for missed photos in the planner (after a flight; nothing is sent to the drone)

MP1. **All there:** fly a small grid mission, open it in the planner, File › Models › Check for missed photos, and pick all its photos. Every
    spot should have a photo file. Note how far off it says half the photos sit, and any "Can't tell" spots.
MP2. **A gap:** leave two photos in the middle of a line and one more out of the pick. Those three spots, and no others, should be listed as having none.
MP3. **Two batteries:** do MP1 with a mission flown on two batteries, and one resumed from a later spot.
MP4. **By distance:** try photos from a hand-flown Photos by distance grid. "Can't tell" is fine there; a wrong "No photo file found" isn't: note it.
MP5. **The new mission:** make it, go through its checks, and look at the legs between the gaps before flying it. Its photos should line up with the old ones.

## Telemetry to a laptop (on the ground first, then one short flight)

M1. **Ground station:** a laptop on the same Wi-Fi as the phone (or on the phone's hotspot) with QGroundControl open. Menu ›
    Tools › Telemetry to a laptop › Start sending (blank address = everyone on the Wi-Fi). QGroundControl shows a vehicle at
    the drone's place within a few seconds. If not, type the laptop's IP address and try again (some networks block broadcast).
M2. **Values:** compare height, speed, heading and battery with the app's own read-outs while hovering and moving.
M2b. **Lost link:** while sending, switch the remote off (or walk out of range). Within a few seconds the panel says Paused
    and QGroundControl shows its own lost-communication warning instead of a drone frozen in place. Switch it back on: it
    picks up again. Note: QGroundControl's altitude gauge (VFR_HUD) shows height above take-off, like the app; the
    sea-level fields read 0 until the app knows the ground height at home.
M3. **Watching only:** in QGroundControl try Arm, Takeoff or a mission upload: nothing happens on the drone (the app never
    reads what the laptop sends). Stop sending ends it.

## Battery power (demo first, then one short flight on each drone)

E1. **Demo:** Menu › Aircraft › Battery power says Off until Turn on. Then live watts (about 30 W hovering, made-up demo figures),
    volts × amps, a graph of the flight, energy used, average and peak, Wh per minute and Wh per mile (and per km) after 328 ft of flying.
E2. **Mavic Air 2:** on the ground with motors off, then hovering, then flying fast: write down the watts shown. Hovering should
    be roughly 60 to 80 W (a 40 Wh pack lasting about 30 min). If the panel says the drone isn't sending its current, note it.
E3. **Mini 2:** the same. Hovering should be roughly 25 to 40 W (a 17 Wh pack). If it says no current, the Mini 2 doesn't send it
    through DJI's SDK and only the pack voltage is shown.
E4. **Energy used:** after a flight, the flight log's "Battery power" line against the pack's own drop: Wh used should be close to
    (start % minus end %) × the pack's Wh (Air 2 about 40 Wh, Mini 2 about 17 Wh).
E5. **Sign:** the watts stay positive in flight. If they read 0 or flicker to "not sending", tell the developer: DJI's current
    may be reported differently on that drone.

## Close-up route from a model (demo, then DJI's simulator, props off; never a real automated flight)

CR1. **Planner:** open a build with a building, Measure › Area round it, Make the route. The height it says should match the building.
     The rings go round it on the map, and no spot is over a tree you can see.
CR2. **Demo:** open the mission on the phone, use it as a guided route, arm and fly three legs, one of them the drop between rings.
CR3. **No switch any more:** the "Legs in DJI's simulator" switch and its refusal are gone since Dec 31. With DJI's simulator on, One leg can
     be started straight away. With the simulator off and the drone in the air, the same hold makes the real drone fly itself: props off, and
     do NOT hold to start unless the app shows DJI's simulator is on.
CR4. **Simulator (Air 2, then Mini 2):** near the planned takeoff, fly the first ring. Note how far the drone drifts off each straight line and how
     near each spot it stops. Touch a stick, press pause and STOP mid-leg: each ends it.
CR5. **Simulator stopped mid-leg (props off):** the app no longer ends a run because the simulator stopped; only the usual stops do, such as the
     drone reporting it isn't flying. Note whether the run ends and locks, and what the app says. Be ready on STOP.
CR6. **By hand, outdoors:** One leg is no longer refused in the air: holding to start makes the real drone fly itself. Do NOT turn on automated
     sticks, arm or hold to start here. Follow the guided route by hand on the top ring only, and note
     how far the building really is at four spots (rangefinder or map) against the distance picked.

## Sensor check (demo first, then on the ground, then one hover; Mavic Air 2 first, then Mini 2)

C1. **Demo:** Menu › Aircraft › Sensor check. Survey reads ready, Automated sticks asks for a hover check. Calibrate compass ›
    Start walks through "turn it level", "nose down", "Compass calibrated". Check the gimbal says Moves normally; turn on
    Try a gimbal fault and check again: Stuck or blocked, and the banner shows the gimbal warning with Accept.
C2. **Readings (ground, each drone):** note what Compass, IMU, Downward sensor and Gimbal say with the drone on open ground,
    then next to a car. Compass should go from OK to Check or Problem near the car. Note any row that stays Unknown: that
    reading isn't reaching the app through SDK 4.18 on that drone (the Mini 2 may never report the gimbal's angle).
C3. **DJI's messages:** if DJI Fly shows a warning (gimbal, compass, IMU), note whether the same text appears under DJI: in
    the sensor check. Whether these drones send DJI's diagnostics to apps is unconfirmed.
C4. **Compass calibration:** away from metal, Calibrate compass › Start. Note whether the drone accepts it, whether the screen
    follows DJI's horizontal and vertical stages, and whether DJI Fly afterwards agrees the compass is fine.
C5. **IMU and gimbal calibration:** on flat ground, gimbal cover off, each in turn. Note whether the drone accepts it, the
    sides the IMU asks for, and the percentage shown. The SDK documents these calls, but not for these two drones.
C6. **Gimbal check:** on the ground, camera pointing at something with detail. It should say Moves normally. Then hold a
    finger lightly against the camera during the check (gently: don't force it) and note whether it says it strains or is
    stuck. Note how long the check takes.
C7. **Hover check:** at 15 ft or higher in calm air, Start hover check, let go of the sticks for 10 s, then fly straight forward
    for 5 s. Holding position, Holding height, Steady and Flies where it points should read OK. Repeat once in a breeze and
    note what changes. Compare the downward sensor height with the barometer low over flat ground.
C8. **Roll trim:** with the camera level and the horizon in view, Roll +0.1° a few times: the horizon should lean, and the trim
    should read back. Set it back to where it was.

## Full survey mode: job info, photo numbers, tags, place formats (on the ground, then one short flight)

S1. **Ground:** Menu › Missions › Full survey mode › Job: type a project and job number. Take two photos from the app: the
    message after each starts P-001, then P-002, and Survey records shows the numbers and the job in each photo's details.
S2. **Tags:** Tags tab, light two tags, take a photo and a short video: both records carry the tags; turn the tags off and the
    next photo has none. Search Survey records with "tag:" and the tag name.
S3. **Timed shot:** with a project set, a Timed shot series in flight: every photo the drone reports gets the next number in
    order with no repeats. Note any gap or repeat with the drone file names.
S4. **Places:** Places tab › MGRS. Tap to locate a spot you can walk to; compare the MGRS in the message with a GPS app or
    a paper map's grid. Repeat with UTM. Exports (CSV, KML, GeoJSON) still have decimal degrees.
S5. **Exports:** CSV from Survey records has photo_number, project, job_number, surveyor, organisation and tags columns at
    the end; a spreadsheet opens it with the older columns where they were.

## Measure on picture (demo first, then one hover near things you can measure with a tape)

M1. **Height:** hover 30-40 m up, 40-80 m from a pole, wall or tree you know the height of. Full survey mode › Tools ›
    Measure on picture, Height: tap its foot, then its top. Note the app's figure and "likely within" against the tape.
    Try with and without USGS ground heights loaded (Going offline) and on a slope.
M2. **Distance:** tap two marks on the ground a taped distance apart (say 20 m), first near the bottom of the picture, then
    near the middle. The figure should sit within its "likely within".
M3. **Two views:** Two views, tap a fence post, fly 30-60° round it at the same height, New picture, tap the same post.
    Walk to the pin in My spots and note how far off it is against its 95% circle; note the height above take-off.
M4. **Refusals:** two views from nearly the same spot, or less than 15° apart, are refused with a reason; a picture frozen
    with no fresh position or tilt says why it can't be measured.
M5. **Never flies:** measuring only reads the picture and the drone's state.

## Guide to a spot and repeat a photo (demo first, then one short flight)

Q1. **Spot:** pin a spot you can see (tap to locate), Full survey mode › Revisit › pick it. The card on the flying screen says
    how far and which way to turn; fly to it and note whether "ahead" and the distance agree with what you see.
Q2. **Circle:** for a spot with a "likely within" circle, the card says when you're inside it; look round for the thing.
Q3. **Repeat:** take a photo, fly 30 m away, Revisit › pick that photo. Follow the card (turn, climb, yaw, tilt) until it says
    "in place", take the photo, and compare the two pictures side by side. Note how far apart they look.
Q4. **Old picture:** after a field check has read the previews on the ground, the card shows the old photo's preview for a
    repeat; without one it shows a camera icon.
Q5. **Never flies:** the card only reads the drone's state; Stop guiding (the X) hides it.

Q6. **Lost link:** while guiding, switch the remote off (drone on the ground or hovering close by, its own signal-loss
    setting in charge). Within a second or two the card turns grey and says "link lost, no fresh drone position", never
    "in place"; it goes back to the live line when the remote is back.
Q7. **Another take-off spot:** repeat a photo from a flight that took off somewhere else. With the ground heights downloaded for
    both spots the card's climb should match; without them it says "height unsure" and never "in place". Note which.

## Ground control points and the nav calculator (on the ground)

C1. **Averaging:** lay a printed marker, Full survey mode › Tools › Ground control points, stand on its centre and Start.
    After two minutes Save. Compare with a known point (a survey mark) or a second phone; note the ± against the real error.
C2. **Every fix:** the fix count should climb about once a second while you stand still (the phone's GPS asks for every fix
    while averaging); the screen stays on.
C3. **points.txt:** Share points.txt, then run `python tools/gcp/find_markers.py find <photos> points.txt` on a flight over
    the markers. Check that each marker is found and the heights look right (USGS ground heights; 0 with a comment where none).
C4. **Nav calculator:** from the phone to a spot you can pace out, the distance and bearing should match a compass and your
    paces; a projected point 500 ft at 90° should land where you'd expect on the map.

## Sites and the survey PDF (on the ground after a flight)

P1. **Site:** Full survey mode › Tools › Sites, make a site, fill in what it is and notes, add the day's photos of it. Fly
    the same place another day and add those: the summary counts two visits.
P2. **Mine form:** turn on Mine opening, pick the opening, condition, hazards, sizes (feet) and access; the lines read back
    as you'd write them in a field book.
P3. **PDF:** after a field check (so previews are saved), Survey PDF › Make PDF and open it on a PC. Check the cover plan
    puts the photo spots where they were, the index rows match the drone's file names, the previews sit on the right
    sheets, and the site page shows the mine form. Letter and A4 both print without anything cut off.

## Night colours and in-app flight tests

N1. **Night colours:** Full survey mode › Tools › Night colours. Every panel turns red on black; warnings stay readable. Check
    at dusk that nothing white is left that dazzles (the video and map pictures themselves aren't tinted). Bright-sun colours
    win when both are on.
N2. **Flight tests in the app:** Full survey mode › Tools › Flight tests lists this file's sections. Answer a few checks with
    a note, close the app, reopen: the answers are still there. Share results gives a Markdown file with failures first.

## Small extras (Dec 30): lidar ground, match code, override reasons, phone record

X1. **Lidar ground (PC only):** Mission tab › Ground model › Download…, pick a USGS lidar tile over a place you know, then
    Load. The toast says the cell size; compare a few heights on the height profile with the online tiles (should agree within
    a metre or two in the open). A tile in a state plane grid should say so plainly, not load wrong heights.
X2. **Match code:** File › Send to phone › Same Wi-Fi link and scan: the phone's "Received from planner · Checked" page
    shows the same six digits as the window. Change the plan, send again: the digits change.
X3. **Override reasons:** override one of your zones, type a reason under it, Send to phone. The phone's review shows
    "Planning exception · No-fly zone "…": … · Your reason: …".
X4. **Phone record:** fly (or skip with the demo drone) a few spots of a sent mission, then in the review's progress card press
    Save and send the file to the PC. Planner: open the same mission, Start from spot › Load phone record…: it shows the same
    "Done: spots …" and starts the preview at the phone's Resume spot. A record for another mission (other spot count) is refused.

## Local data mode (on the ground, phone on Wi-Fi or mobile data)

L1. **Switch:** Menu › Settings › Local data mode on. The caption says "DJI's SDK still talks to DJI"; LOCAL DATA shows in the
    top bar when there's room. Close and reopen the app: it's still on.
L2. **Nothing fetched:** Flight weather, Airspace, Temporary restrictions and Nearby planes › Check again each say "… is off:
    Local data mode is on", never "Is there internet?". Live stream's Start stays grey with the same kind of line, and About ›
    Check for updates says update checks are off. Going offline › Download says saving areas is off. A map area saved before
    still shows its tiles and heights; an area never saved stays blank.
L3. **DJI untouched, then off again:** with the drone connected, DJI's fly zones and warnings still show and the app still
    registers. Turn it off: Check again works again within a few seconds and the map loads new tiles.

## Maintenance records (on the ground, after a few real flights; nothing is sent to the drone)

K1. **Totals:** Menu › Records › Flight log, Aircraft at the top. Each drone you flew (demo flights left out) shows its flights,
    hours in the air and distance flown. Compare the hours with the flight list and with DJI Fly's own flight record.
K2. **Mark serviced:** press Mark serviced beside Propellers after fitting new ones. Its line restarts at 0.0 h and gives
    today's date; the other parts keep counting. Close and reopen the app: the date is still there.
K3. **Check due:** after about 10 h of flying since the mark, Propellers says "check due" in the warning colour. The hours are
    rules of thumb, not DJI figures (DJI publishes none for the Mini 2 or Air 2): note whether they feel too short or too long.

## Battery book (on the ground, drone on, props off; nothing is sent to the drone)

BB1. **Which battery:** put a battery in and open Menu › Records › Flight log › Show batteries. One battery says "in the drone now". Name it,
     and write the same name on it. While you type, the line you type in and its Save button stay above the phone's keyboard.
     If the screen says the drone hasn't said which battery is in it, write that down: names and flags can't work on that drone.
BB2. **Swap:** turn the drone off, put another battery in and turn it on. "In the drone now" moves to the other battery, never stays on the
     first one. Put the first one back: its name comes back with it.
BB3. **Flag:** flag the battery in the drone and open the pre-flight checklist. "Your note on this battery: Check" shows your reason under
     the Battery row, which still shows the charge. Swap to a battery you didn't flag: the row goes.
BB4. **DJI's figures:** after a flight, note whether charge cycles, life left and full charge are shown or "not reported" (Mini 2 and Air 2).

## The phone's keyboard and the stop buttons (demo first, then DJI's simulator, props off)

KB3. **STOP stays in sight:** start an automated move and tap a text field in any panel. The keyboard goes away by itself, STOP stays in
     sight and pressing it ends the move. The same while the drone returns home or lands: Stop return home and Stop landing stay in
     sight and work. What you had typed is still in the field.

## Typing with the phone's keyboard up (on the ground, then demo and DJI's simulator with props off)

KB1. **Every field shows:** Menu › Missions › Full survey mode. Type in each field of Job, Tags, Sites, Ground control points, Nav calculator,
     Survey PDF and a flight test's note. The field stays in sight above the keyboard, and so does a button beside it (Add). Note the
     phone, its text size and any field the keyboard covers.
KB2. **Nothing lost:** type half a tag, close the keyboard, open it again, then unplug the remote so a warning shows. The text is still there.
     With a warning showing, the line you type is enough: on a short screen the whole field doesn't fit between the warning and the keyboard.

## More drones: Air 2S, Mini SE, Mavic 2 Pro / Zoom (on the ground first, props off, then one short hover)

DM1. **Detected:** connect the drone. The status says "Connected to DJI Air 2S" (or Mini SE, Mavic 2 Pro, Mavic 2 Zoom), not
     "Other DJI aircraft". Survey planning, missions and the camera panel name the same drone.
DM2. **Footprint:** hover at 100 ft over ground you can pace out, camera straight down. The map's footprint matches what the
     video shows at the edges (Air 2S and Mavic 2 Pro: a 3:2 shape; Mini SE and Mavic 2 Zoom at 24 mm: 4:3).
DM3. **Gimbal up:** with DJI's pitch extension on, tilt fully up. The app allows +24° (Air 2S), +20° (Mini SE) or +30°
     (Mavic 2), and the drone agrees.
DM4. **Camera settings:** open the camera panel. Settings the drone doesn't have say so with its name (for example "The Air 2S
     doesn't have this." on 48 MP); the drone's own list of options wins over DJI's spec sheet.
DM5. **Obstacle view:** on the ground, hold a board in front of and behind the Air 2S or Mavic 2. The 3D sensor view shows it on
     the right side, at about the right distance. The Mini SE shows only the ground below.
DM6. **Link figures and AirSense:** the Mini SE's track has no OcuSync columns filled (Wi-Fi link) and no AirSense line. The
     Air 2S shows "AirSense: no reports…" or planes; the Mavic 2 shows no AirSense line.
DM7. **Wind from the lean:** hover in steady wind beside a wind meter; the app's wind figure is within about 2 mph. The new
     drones' fits come from DJI's speed and tilt specs only (the Mavic 2's normal-mode speed is the usual 50 km/h figure).

## Phantom 4 Pro V2 (standard remote; on the ground first, props off, then one short hover)

P4-1. **Detected:** connect with the standard remote (not the screen remote, which DJI's SDK doesn't run on). The status says
      "Connected to DJI Phantom 4 Pro V2", not "Other DJI aircraft". Survey planning and missions name the same drone.
P4-2. **Footprint:** hover at 100 ft, camera straight down. The map's footprint is a 3:2 shape matching the video's edges.
P4-3. **Gimbal up:** with DJI's pitch extension on, tilt fully up. The app allows +30° and the drone agrees.
P4-4. **Camera settings:** 3:2, 4:3 and 16:9 photos; D-Log (not D-Cinelike); C4K and 4K up to 60 fps; 1080p 120 in slow
      motion; SmartPhoto, HDR and internal storage say "The Phantom 4 Pro doesn't have this" or similar. Note which options
      the drone's own list adds or refuses.
P4-5. **Obstacle view:** on the ground, hold a board in front of and behind the drone. The 3D sensor view shows it at about
      the right distance (front and back read to 30 m). Note whether the data comes through at all: the Phantom may send the
      older obstacle sectors instead of the Air 2's perception data.
P4-6. **Link figures and zoom:** note which OcuSync columns the flight track fills, and whether zoom is the drone's own or
      the app's crop of the video. No AirSense line shows.
P4-7. **Wind from the lean:** hover in steady wind beside a wind meter; the app's wind figure is within about 2 mph. The fit
      is from DJI's 72 km/h at 42° (S) and 50 km/h at 25° (P).
P4-8. **Model build:** build a model from Phantom photos in the planner. Rolling shutter says the mechanical shutter needs no
      correction; the model is no softer than one from the same flight with correction forced on.

## DJI Fly waypoints from the planner (Air 3 / 3S, Mavic 3 / 4 Pro, Mini 4 / 5 Pro; untested)

DF1. **Loads:** export a 3-spot mission for your drone, load it in place of a 2-spot placeholder (planner/docs/INTEROP.md).
     DJI Fly shows the mission with 3 spots. If it doesn't, note the drone, DJI Fly version and remote.
DF2. **Heights and spots:** on DJI Fly's map every spot is where the planner put it, at the planner's height above takeoff.
DF3. **Photos and gimbal:** fly it once, low, in an open field. A photo at each photo spot, gimbal at the planned tilt,
     heading as planned. Note any skipped photos and the speed DJI Fly actually flew.
DF4. **Parts:** export a mission over 200 spots, load part 1 and part 2. Part 2 starts where part 1 ended, with no repeat
     photo.
DF5. **Drone code:** on an Air 3 or Mavic 3, note whether the file opens at all (its drone code 68 is only reported for
     the Mini 4 Pro, Mini 5 Pro, Air 3S and Mavic 4 Pro).

## Second phone sticks (demo, then DJI's simulator with two real phones; then one low, slow real hover)

SS1. **Demo, two phones:** share from the main phone, join from a second phone on the same Wi-Fi. Turn on "Second phone can ask
     for the sticks" and automated sticks. Press Sticks on the second phone, hold "Hold to hand over" on the main phone. After the
     5 second warning the second phone's sticks turn live and fly the demo drone.
SS2. **Link measure on real Wi-Fi:** note the link % on the hand-over card at 5 m, 30 m and through a wall. Note where it drops
     under 85 % and whether that matches the video starting to stutter.
SS3. **Handback on a weak link:** mid-session, walk the second phone away (or turn its Wi-Fi off). Control comes back to the
     main phone within half a second; the second phone says why.
SS4. **Simulator (Mini 2, then Air 2):** each stick direction alone from the second phone. The drone moves the way the stick
     points, at the same speeds as the main phone's on-screen sticks.
SS5. **Your sticks win:** mid-session, touch the remote's sticks. It hands back at once and the remote flies.
SS6. **Obstacle hold (Air 2, simulator off, props off, on the bench):** hold a board 3 m in front of the drone; push forward on
     the second phone in the simulator. The second phone says "Obstacle … stopped that way"; back still works.
SS7. **Background:** press Home on the second phone mid-session, then on the main phone in another session. Each hands back.
SS8. **Real hover (low, open field, pilot's thumbs on the sticks):** 20 ft up, gentle stick moves from the second phone; the
     pilot takes over with the remote's sticks at least once. The "Second phone sticks on a real drone" switch is gone since
     Dec 31, so nothing refuses a real drone: **Hold to hand over** lets the second phone fly it. Do NOT hold it on a real drone
     in the air before SS1 to SS7 pass, and don't push the sticks to the edge: full stick is your Top speed across and 9 mph up
     or down, and the app has no floor that stops it above the ground.
SS9. **Stop on every page (demo, two phones):** start a leg on the main phone. On the second phone the red STOP shows while you
     watch, on Camera and Assist, and on Drop pin and Suggest path. On Drop pin and Suggest path be typing when the
     move starts: the keyboard goes away by itself and STOP shows whole. Press STOP on each page: the move ends.

SS10. **Assist (demo, two phones):** turn on "Second phone can ask for short moves". On the second phone open Assist, pick Forward and
     ask. The main phone's sign names the phone and the move; the card counts down. Try Decline, Cancel request, waiting out the
     20 s, Revoke, and Hold to fly then STOP from the second phone: each shows its own word there, and only the hold moves the drone.
SS11. **Lost link (demo, two phones):** ask for a move, then turn the second phone's Wi-Fi off. The request leaves the main phone within
     3 s. Wi-Fi on again: the second phone comes back on Watch with "Not confirmed", and the request doesn't come back.

## Return along my path (demo first, then DJI's simulator, props off; never a real automated flight yet)

RT1. **Demo:** turn it on (Automated sticks › Return along my path), let the demo drone circle for a minute, then Return home ›
     Return along my path instead. Arm, start: after the 5-second warning it turns round and follows the circle back, the
     overlay counting the distance down. STOP hovers it at once.
RT2. **Simulator, an L-shaped flight:** fly 100 m out, turn 90°, 50 m on with a climb over an imagined tree. The return climbs
     first where the trail was higher, follows both legs and stops over the take-off point, never lower than flown plus 6 ft.
RT3. **Simulator, stops:** during a return, nudge a stick (stops at once), weaken the link (stops), and start one with too
     little battery for the way back (refused with the battery line).
RT4. **Real drone, recording only. The panel does NOT refuse a real drone any more (since Dec 31): holding to start makes the
     real drone fly itself back.** Do NOT turn on automated sticks, arm or hold to start in this test. Before the flight, in
     demo mode, switch Return along my path on (RT1; the setting is kept), turn automated sticks off again and leave demo mode.
     Then fly a short loop by hand, hover at the end and tap Return home › Return along my path instead (a tap; don't hold the
     Return home bar). Check that the path length and stretches match what you flew, close the panel and land by hand.
RT5. **Obstacle stop (Mavic Air 2, simulator, props off):** hold a board 10 ft in front of the drone on the bench while a
     return is running in the simulator: it stops with "Obstacle sensors: something … ahead".

## Second phone joining by itself (two real phones on the ground; no drone needed)

Both phones on the same app build. Note each result and how long the join took.

E1. **Same Wi-Fi:** both phones on one home Wi-Fi. Main phone: Menu › Share › Second phone › Start sharing (allow Bluetooth
    and Nearby devices). Second phone: Join a phone. The main phone shows up within about 5 s as "Same Wi-Fi". Tap
    Join: the main phone shows "<phone> wants to join" with Allow / Decline. Allow: video and numbers appear.
E2. **Remembered:** Leave on the second phone, then open Join a main phone again. It joins straight away with no Allow.
E3. **No Wi-Fi (the field case):** turn Wi-Fi off on both phones (mobile data can stay on). Start sharing: the main phone
    says it opened its own Wi-Fi and shows its name under the QR. Second phone: it shows up as "Bluetooth · it opened its
    own Wi-Fi". Tap Join, tap Connect on Android's prompt: it joins. Check the second phone's map tiles still load over
    mobile data, and note the live stream's frame rate and delay against the same-Wi-Fi run.
E4. **Main phone's own hotspot on:** with the main phone's normal hotspot on and the second phone joined to it, does it show
    as "Same Wi-Fi" (mDNS through the hotspot)? If not, does the Bluetooth entry still join?
E5. **Decline and forget:** Decline once: the second phone says the pilot didn't allow it. Then Forget allowed phones
    (panel, before sharing): the next join asks again.
E6. **Fallbacks:** Bluetooth off on the second phone: the QR still joins (and works on the main phone's own Wi-Fi too).
    Typed address and code still join on the same Wi-Fi.
E7. **Range and drop:** walk the second phone away until the link drops: the main phone says it lost the second phone and
    keeps all control. Walk back and tap Reconnect: it joins without asking.
E8. **Live video with the real Air 2 (drone on the ground, props off):** pair, then watch the second phone. Within about
    5 s it should show the drone's live video (the first second may look smeared). Note the fps and delay on its top row.
    If it shows the light picture instead, note the reason line on both phones.
E9. **Live video after a blip:** turn the second phone's Wi-Fi off for 5 s, then on. It says "Joining again by itself",
    rejoins without a tap and the video comes back. Repeat with the main phone's Wi-Fi.
E10. **Weak link:** walk the second phone to the edge of Wi-Fi range. It should switch to the light picture with a note
    rather than freeze, get smaller pictures while slow, and go back to the live stream by itself once close again.

## People spotting (on the ground first, then one hover; nothing is sent to the drone)

PS1. **Switch:** Camera overlays › Spot people and vehicles on. Its line says what it sees ("2 people, 1 vehicle") while
     the video shows; off again, every box goes.
PS2. **Smoothness:** with it on, the video and sticks feel the same as with it off. Note if the phone gets hot over 10 min.
PS3. **People:** a friend walks under the drone at 30 ft, 60 ft and 120 ft, camera tilted down. Note the highest height
     where the box stays on them, and any false boxes on bushes, rocks or shadows.
PS4. **Vehicles:** a parked car at 100 ft and 200 ft away, and with the view crop at 2x.

## Top speed and real-drone automated flight (demo first, then DJI's simulator, props off, then one low, slow real hover)

TS1. **Demo:** Automated sticks › Top speed: Faster stops at 34 mph, Slower at 2 mph; the value survives a restart. Above
     17 mph the setting warns that the drone can't stop inside its front sensors' range. A leg's review card says "flies at up to"
     the picked speed.
TS2. **Simulator, Mavic Air 2, props off:** a leg at 34 mph with the mode switch in Normal: note the fastest speed DJI reports
     (Normal mode should hold it near 27 mph). Then try to arm with the switch already in Sport: note whether DJI takes virtual
     sticks at all, and the fastest speed if it does.
TS3. **Simulator:** move the mode switch during a run: virtual sticks end and control is back on the remote at once.
TS4. **Simulator, obstacle slowdown on (Air 2 on the bench):** with a leg at 17 mph, hold a board in front of the drone 30 ft
     away, then 15 ft: the speed sent drops and stays under 7 mph inside about 25 ft. With the slowdown off, it doesn't.
TS5. **Real drone, first time (open field, 60 ft up, nothing within 300 ft):** one leg of about 100 ft at 11 mph, thumbs on
     the sticks. It flies, brakes at the spot and hands back. Nudge a stick mid-leg once: it stops at once.
TS6. **Real drone, faster:** the same leg at 22 mph, then a Return along my path over a short loop at 11 mph.
TS7. **Real drone, second phone sticks** at 11 mph within 100 ft: the pilot's stick nudge and a weak phone link both hand back.
TS8. **No floor (simulator first):** a leg to a spot 6 ft above takeoff flies down to it; on-screen sticks full down keep
     coming down near the ground (DJI's own landing protection takes over at the bottom). Note what DJI does at about 1 ft.

## Fluid runs through planner missions (demo first, then DJI's simulator, props off, then one low real run)

FR1. **Demo:** open a planner mission with four bare waypoints round a square, then one with a photo. The One leg card says it
     flies through waypoints 1 to 4 and stops at 5; hold to start. It rounds each corner without stopping (the speed read-out
     never drops to 0) and stops at 5. Waypoints 1 to 4 show done.
FR2. **Demo:** the same with waypoint 2 set to "Stop here" in the planner: the first run stops at 2, the next starts at 3.
FR3. **Simulator, Mavic Air 2, props off:** a run at 11 mph through a 90-degree corner: note how wide the drone swings (the app
     cancels past 16 ft) and the slowest speed at the corner. Then STOP mid-run and a stick nudge mid-run: both stop at once.
FR4. **Real drone (open field, 60 ft up):** a three-waypoint run at 11 mph, thumbs on the sticks. It flies through without
     stopping and stops at the last one.

## Feel, fluid legs and Fight wind (demo first, then DJI's simulator, props off)

FW1. **Simulator, Mavic Air 2:** Fight wind on, Top speed 15 mph, simulator wind 15 mph from ahead: a 600 ft leg into the wind.
     Note the ground speed with Fight wind off and on, and that it never asks for more than the drone's most.
FW2. **Demo:** Smooth, then Sport, on the same 300 ft leg 60 ft higher than the drone: the drone climbs on the way (no climb
     first), Sport reaches speed and stops sooner. Note the card's time against the stopwatch.


## One-tap mission start (demo first, then DJI's simulator, props off, then one low real run)

QS1. **Demo:** open a mission with the drone 500 ft from its start. **Start mission** sits on the flight screen with the
     distance; tap it, check the card's numbers (to start, climbs to, speed, time, battery) and hold. The drone climbs straight
     up, goes across at that height, comes down onto spot 1, takes its photo and goes on to spot 2 with no more presses.
QS2. **Demo, on the ground:** the same from the ground: the card says Hold to take off and start; DJI's take-off, then the climb.
QS3. **Simulator:** during the climb, the crossing, a photo and the gap between two legs: touch a stick, press pause, press
     STOP on the bar. Each one ends it, the drone hovers and control is back on the remote at once.
QS4. **Real drone (open field, nothing within 300 ft, start 300 ft away, route at 100 ft):** one run, thumbs on the sticks.
     Note that the photo at each stop saves before it moves on, and the time and battery against the card's.
QS5. **Simulator, props off: take over at a photo stop.** While the drone waits at a photo stop (a spot with a long hover is
     easiest), push a stick and let go. The mission ends at once with "You moved the sticks. You're flying.", and a minute later
     the drone still hasn't moved by itself. Again with the remote's pause button, its return-home button and the mode switch.
QS6. **Simulator, props off: STOP at a photo stop.** STOP is on screen the whole time the drone waits. Press it with no panel
     open, with the menu open, and in the Automated sticks panel. Each one ends the mission and the next leg never starts.
QS7. **Simulator, props off: before the first leg.** Start from the ground and touch a stick during take-off, then (again) while
     the bar says Getting ready. The mission ends. Note what the drone does: DJI's take-off should finish and hover.
QS8. **Simulator, props off: leaving.** At a photo stop switch to another app and straight back. The mission has ended.
QS9. **Hands off is fine, a touch always ends it (bench, then DJI's simulator, props off; each remote).** The Mavic Air 2's remote reports
     its sticks only when one moves (measured Jan 2: 90 s old with hands off), so the app no longer takes quiet sticks for a lost remote.
     a. Connect, turn Automated sticks on, touch nothing. "Remote sticks seen, centred" says "move one, let go", and a start is refused
        with those words. Move one stick a little and let go: the row turns green and stays green with hands off for two minutes.
     b. In DJI's simulator, motors stopped: hold Start mission with hands off. It takes off and flies the approach.
     c. In the simulator, after 30 s or more with hands off, push each stick a little, once per run: the run ends at once every time.
        If a push is ever missed, note the remote and the drone, and fly nothing automated on it.
     d. In the simulator, during a leg, pull the phone's cable: the app stops within about 1 s and the drone follows its own signal-loss setting.
QS10. **A route into the ground is refused (demo or simulator, props off).** In the planner, make a route at 30 ft that crosses a
     hill you know is higher than that, and open it on the phone. The review says "This route goes about ... below the ground" within about
     half a minute (with signal, or the area saved offline). Hold Start mission: it refuses with the same words and doesn't take off.
     Use as guided route, then One leg: the leg is refused too. Raise the route above the hill and open it again: the line is gone.

## Flight check (on the ground first, propellers off, then one short hover; Mavic Air 2 first, then Mini 2)

Nothing here is sent to the drone. Menu › Aircraft › Flight check.

1. **Ground check:** drone on, motors off. Within a few seconds Remote sticks, Link and Position read Seen. Note the link's count and
   largest gap, and which checks stay Unknown on each drone.
2. **Sticks:** hold one stick over (motors off): Remote sticks reads Failed with about the right percentage, then Seen about 2 s after
   letting go.
3. **Video:** the largest gap is a number that looks right for the picture, and it says "Latency unavailable".
4. **Gimbal:** turn the remote's tilt wheel. Seen shows the new tilt. On a Mini 2 it may stay Unknown: note it.
5. **Photo:** take one with the shutter, then look: Seen only after the drone reports the file. Note it if the file is on the card but
   the check stays Unknown.
6. **Link pulled:** unplug the remote while watching: Link reads Failed, not Unknown.
7. **Flown by hand:** hover by hand, have someone else tap **Note the next 30 s**, and close the panel. Afterwards it is under Saved
   checks with an end offset and a height change that match what the drone did.
8. **Copy:** What a copy holds lists no place, and the shared file opened on a PC holds the same fields.
9. **Firmware:** after any real flight, open it in Menu › Records › Flight log. The Drone line shows the same firmware version as DJI Fly.
   Note the drone if it reads "not reported".
