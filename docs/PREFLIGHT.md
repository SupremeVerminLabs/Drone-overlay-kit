# Before you fly: weather, airspace, checklist, flight log, crash reports

All of this only reads and shows information. None of it sends anything to the drone, and none of it blocks take-off.
Missing, old or failed data reads as "Unknown" with its age, never as Go or OK. The rules are in `core/` with unit tests.

## Flight weather (`FlightWeather.kt`)

- **Source:** the Open-Meteo forecast (free, no key), for the drone's place, or the phone's when no drone is linked. The place is
  rounded to about 1 km before it is sent. Open-Meteo's free service is for non-commercial use.
- **What counts:** the worst of now and the next two hours.

| | Caution | No-go |
|---|---|---|
| Wind (10, 80 or 120 m) or gusts | from 70% of the limit | over the drone's limit: Mini 2 10.5 m/s (23 mph), Air 2 8.0 m/s (18 mph, the low end of DJI's 29 to 38 km/h) |
| Rain or snow | 30% chance | 60% chance, or falling now |
| Temperature | under 5 °C, or outside the drone's range (Mini 2: 0 to 40 °C, Air 2: -10 to 40 °C) | |
| Visibility | under 3 miles, or fog | |

- **Limits:** older than an hour, or for a place more than 10 km away, is Unknown. So is a forecast with a value missing, unless
  another value is already a No-go. Gusts are a forecast at 10 m, not a measurement at the drone.

## Wind at the drone and sun for mapping (`WindAloft.kt`, `Sun.kt`)

- **Wind from the lean.** While the drone hovers still (drifting under 0.7 m/s, climbing or sinking under 0.5 m/s, 5 m or
  more up) for 5 seconds, its pitch and roll are averaged and turned into a wind speed and direction: it leans into the wind
  just enough for its thrust to hold against it. The model is tan(tilt) = a·v + b·v², with a and b solved from DJI's own
  figures for each drone (top speed and the tilt it allows, in S and N mode): Mini 2 16 m/s at 40° and 10 m/s at 25°,
  Mavic Air 2 19 m/s at 35° and 12 m/s at 20°. The demo drone uses the Air 2's. Other drones get no reading.
- **How reliable.** Rough. Studies that calibrated a drone against a wind meter (DJI Phantom 4: MDPI Atmosphere 13(4) 551,
  2022; DJI Air 3S: EGUsphere 2026-5393) got within about 0.3 to 0.5 m/s. This one is not calibrated that way, and nobody
  has checked it on a Mini 2, which is much lighter than those drones: expect it off by a third or more, most in gusts. A
  lean past the figures' range shows as "at least".
- **Warnings in flight** (banner, for 2 minutes after a reading): over the drone's limit (danger), from 70% of it
  (caution), or at least 2.5 m/s and 40% over the forecast for that height (caution). The weather panel shows the last
  reading and its age. Nothing is ever blocked.
- **Sun for mapping.** Sun height and direction from the usual low-precision formulas (within about a degree) for the
  drone's or phone's position. Caution under 20° up (shadows over 2.7 times as long as things are tall) or when it will be
  within 30 minutes; no-go once it has set. Shown in the weather panel, as a checklist row, and on the take-off confirm when
  it isn't fine.

## Airspace (`Airspace.kt`)

- **Source:** the FAA's UAS Facility Map on ArcGIS (`CEILING`, `APT1_NAME`, `APT1_FAAID`, `APT1_LAANC`, `AIRSPACE_1`).
- **Limits:** US only. It never says "clear". It doesn't show parks or military areas, so B4UFLY is still needed. Temporary
  restrictions have their own check (below). A result counts for 24 hours, within 250 m of where it was checked.
- The FAA gives the same empty answer for "no grid here" and "not in the US". The nearest airport in the app's own list decides which,
  so it can be wrong right at a border.
- DroneSurvey does not file LAANC requests. The button opens the FAA page that lists approved companies.

## Temporary flight restrictions (`Tfr.kt`)

- **Source:** tfr.faa.gov, the FAA's own TFR site: its map shapes (GeoServer layer `TFR:V_TFR_LOC`) and its list (type and dates).
  Public and keyless, but not a documented API, so an answer the app can't read shows as Unknown, never as "none".
- **What it sends:** nothing about you. The FAA sends the whole country's shapes; the phone keeps those within about 30 miles.
- **Shows:** orange dashed shapes on the map; a banner inside (danger) or within a mile (caution) of one; a line in the take-off
  hold; a checklist row; Menu › Safety › Temporary restrictions with each TFR's description and a button to the FAA page.
- **Limits:** the shapes have no times and include TFRs that start later, so the app says "published here", never "active now".
  Checked every 15 minutes, in the air too. Older than 2 hours, or for a place over 25 miles away, is Unknown.

## Nearby planes (`Traffic.kt`)

- **Online:** adsb.lol's free feed (ODbL licence, keyless, 500 lookups a day per internet address). Only the place is sent.
  Asked every 15 seconds while a real drone flies, and while the planes screen or checklist is open; a failed try waits a minute.
  An answer older than 45 seconds is Unknown.
- **Warnings:** a plane under 2,500 ft above the drone within 2 km is danger ("give way: go lower and keep clear"); within 5 miles,
  caution. Height above the drone uses home's ground height plus the drone's height; when that isn't known, every plane counts as low.
  Planes are yellow dots on the map with their callsign and height.
- **AirSense (Mavic Air 2):** DJI's SDK has `FlightController.setASBInformationCallback`. The app listens for it and shows
  DJI's levels 3 to 4 as danger and 1 to 2 as caution. Whether the Air 2 passes AirSense to apps through SDK 4.18 is
  **unconfirmed**: Menu › Safety › Nearby planes says when no report has come. The Mini 2 has no AirSense.
- **Limits:** planes without ADS-B (many small planes, some helicopters) never show, and feed coverage near the ground can be
  thin, so "none seen" is never "clear". It never touches the controls, DJI's fly zones, Remote ID or limits.

## Checklist and first-run guide (`Preflight.kt`)

- Battery, home point, GPS, weather, airspace, temporary restrictions and nearby planes are read live. Nearby planes is never OK.
- The rest is as before: Propellers and compass are ticked by hand, and clear at take-off.
  Airspace is never shown as OK, because the pilot still has to confirm it.
- **Your note on this battery** (`BatteryBook.kt`) is a row of its own under Battery, only when there is something to say: Check when you
  flagged or retired the battery in the drone, Unknown when you marked one and the drone hasn't said which one it has (or your notes
  couldn't be read). It is never OK, and accepting it doesn't accept the Battery row, or the other way round. The demo drone has no row.
- The guide opens once, after the safety notes are accepted for the first time. People who had already accepted them don't see it.
  Menu › Settings › Quick guide opens it again.

## Flight log (`FlightLog.kt`)

- One JSON file per flight in the app's own storage, saved at take-off, every 30 seconds, and at landing. The track has a point about
  every 5 m. A dropout under 10 minutes doesn't split a flight.
- Battery serial number, charge cycles, life left and full-charge capacity come from DJI. DJI sends 0 for what a battery doesn't
  report, so 0 shows as "not reported".
- Demo and DJI simulator flights are marked and left out of the battery book.
- **Battery book** (Show batteries): give each battery your own name, flag it or mark it retired, with a reason. DJI says the number its
  SDK gives [isn't the one printed on the part](https://developer.dji.com/iframe/mobile-sdk-doc/android/reference/dji/sdk/battery/DJIBattery.html),
  so put a battery in the drone and name the one marked "in the drone now". A mark is the pilot's own record, not a test of the battery,
  and never stops a flight. Flights with no battery number share one entry, which can't be marked.
- Names and marks are in `batteries.json` in the app's own storage, and aren't in any export or crash report. If that file is damaged it
  is renamed to `batteries-damaged-...json`, never written over, and the book says so until you have checked your batteries.
- Exports go only where the pilot saves them. **They hold exact locations.** Heights in GPX and KML are above take-off, not sea level.
- **Save for Airdata** (on a flight's page): a second, detailed track (`FlightTrack.kt`, files/tracks/) recorded five times a second from
  motors on to motors off: position, heights, speed, attitude, gimbal, battery (charge, voltage, current, temperature, cells),
  satellites and signal. Saved as CSV in Litchi's V2 log layout with "_v2" in the name, which Airdata's manual upload page takes for
  Litchi logs; Open DroneLog reads it too. Litchi's full column list isn't published, so whether Airdata accepts it needs one real
  upload. Cell voltages are only on request from DJI and may stay empty on these drones.

## Crash reports (`CrashReports.kt`)

- **Off until the pilot says yes**, in the guide or in Menu › Settings. The switch works straight away, and turning it off deletes unsent reports.
- Uses Sentry's `sentry-android-core` module: crashes and freezes in the app's own code. No tracing, session replay, screenshots,
  automatic breadcrumbs or usage sessions. Crashes inside DJI's or the map's native code are not reported.
- Before sending, the app removes the user, phone name, ids, time zone and language, and cleans coordinates, paths, links, email
  addresses and serial numbers out of the text (`CrashScrub.kt`).
- **To turn it on for real:** make a Sentry project, add its DSN as the `SENTRY_DSN` secret in this repo (or `sentry.dsn` in
  `local.properties`), and turn on "Prevent Storing of IP Addresses" in the Sentry project, since any server sees the sender's IP address.

## Accepting warnings

Every warning the app makes can be accepted, so it informs without getting in the way. DJI's own fly zones and firmware
limits are the drone's, not the app's, and stay as they are.

- **Banner warnings** (battery, GPS, home point, height, distance, wind at the drone, temporary restrictions, nearby planes,
  AirSense, the app's fly-zone notes, second phone, remote, storage): **Accept** on the band accepts the top one; the list
  has **Accept** on each row and **Accept all**. An accepted warning stays hidden until it gets more serious (caution to
  danger), or something new appears: another TFR, another plane, AirSense a level higher, or the wind another 2 m/s
  (about 4.5 mph) stronger. Once it has been gone for a minute it is forgotten, so it shows again next time. **Show
  accepted** in the list, or Menu › Safety › Show accepted warnings, brings them all back.
- **Take-off**: a battery under 20% (or not read yet) no longer refuses take-off. The panel names it, and the bar reads
  **Hold to take off anyway** whenever the battery, weather (Caution or No-go), a TFR or planes are worth a warning.
- **Checklist**: a Check or Unknown row has **Accept**. It reads Accepted until its answer changes (a new weather call, a
  new TFR, more planes; for battery, home point and GPS until they turn OK). Accepted rows clear at take-off, like ticks.
- **Mission review**: **Accept all** folds a plan's warnings into one line; **Show** opens them again.
- **Low battery return home**: **Hide** hides the panel only. The drone's own countdown and return home carry on, and
  Stop return home stays in the flight column.

Each acceptance is noted with its time in the flight log (the flight's details, under "Warnings accepted"): on the flight
in the air, or on the next one when it was made on the ground. Not changed: the automated-sticks locks (they decide when
the app may fly the drone itself) and the hold-to-confirm on every flight command.
