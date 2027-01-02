# Flight instruments (GUI 2: flagship cockpit)

Astra's flagship pack 13 (Cockpit 01, 02 and 08; components 40 and 42), built onto the app's own data. Everything here is
drawing on the phone: nothing is sent to the drone, and no flight rule lives in the screen. STOP, stick override, link
handback, battery stops, the 400 ft ceiling, fly zones and power-line keep-out are unchanged.

## Turning it on

Menu › Camera › Camera overlays:

- **Flight instruments** (off by default, saved): the instruments over the video.
- **Amber colours** (saved): the dusk appearance. Off goes back to Outdoor. Contrast (Bright-sun colours) and the red Night
  colours still win over Amber, as `Palette.of` decides.

## What shows, and where it comes from

| Part | Source (core) | Missing or stale |
|---|---|---|
| Attitude and horizon | `Telemetry.aircraftPitchDeg`, `aircraftRollDeg` (DJI flight controller attitude) via `Cockpit.readings` | No horizon and no aircraft symbol, a "No attitude" note instead. Both values are needed; one alone draws nothing. |
| Heading tape | `aircraftYawDeg`, shortest way across north | Tape removed |
| Speed tape (mph) | ground speed from `velN`/`velE` | Tape removed |
| Height tape (ft H) | `heightM`, height above the takeoff point | Tape removed |
| Obstacle ring | `Telemetry.obstacles` and `Obstacles.sensors(model)` via `Proximity.of` | A sensor with no recent reading (2 s, `Obstacles.STALE_MS`) is hatched as unknown; directions no sensor covers are hatched too. |

All instrument readings go when the data is stale (`SurveyClips.fresh`: not linked, flight controller not reporting, or
older than 1.5 s). The overlay re-checks every 250 ms, so a feed that stops removes the instruments even if nothing else
redraws. With nothing at all it shows "No flight data · instruments off". It is an aircraft instrument: the gimbal has its
own tilt scale on the rail.

The ring is the drone's own frame, nose up, with bands at 10, 26 and 79 ft on a square-root scale; red under 10 ft, amber
under 26 ft, as on Menu › Aircraft › Obstacle sensors. A sensor that freshly sees nothing is lightly filled. The Mini 2 and Mini
SE (no horizontal sensors) and unknown drones show **No sensing · Unsupported** with no bands. The Mavic Air 2 reads front
and back only, and DJI turns its own braking off in Sport mode and under virtual sticks: the ring only shows readings.

## Layout

The instruments take the right-hand gauge column's room (those gauges move under the left column where they fit). They sit
between the left column (home battery gauge first) and the voice note button, under the demo label and histogram, and above
the lower slot (route cards, survey strip, on-screen sticks), so they never cover the warning band, the flight buttons, the
Stop controls or the rail. They show only when the centre is free (no panel or confirm open) and not in Clean view.

The room decides the layout: the full tapes when it is wide (on the ground, or with the left gauges off); in flight on a
phone-sized screen, where the left gauges take their column, a round attitude instrument with heading, speed and height
readouts beside it and the ring underneath; with less room still, one or two lines of readings. Without room for the ring
its state goes on a line underneath.

## Left for later

- Wind: the only wind the app has is worked out from the drone's lean (`WindAloft`), so the cockpit shows none. It stays
  in the existing Wind gauge and Flight weather.
- Pilot layouts and layout editing (Cockpit 05-06), split feeds and lens selection (07, 53), terrain range and pinpoint
  marking (03-04), the amber brightness preference (08), and a Menu › Settings row for Amber (Panels.kt).
