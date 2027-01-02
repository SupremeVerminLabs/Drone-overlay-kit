# Flight check

Menu › Aircraft › Flight check. Also from Menu › Safety › Pre-flight checklist, and its saved results under Menu › Records ›
Flight log › Flight checks.

It only watches. Nothing in it sends the drone anything, and no result changes a limit, a warning, a button or a mission. The app
has no automatic in-air check.

## Ground check

One screen, for a drone on the ground with its motors off. In the air or with the motors on it says so and shows no results.

| Check | Seen means | Where it comes from |
|---|---|---|
| Remote sticks | Every axis within 5% of centre for the last 2 s. Some remotes report only a change, so quiet sticks are fine while the drone keeps reporting | The remote's own stick reports |
| Link | The flight controller is reporting; the count, the longest gap, and the signal both ways | When each report arrived |
| Position | A valid position in a report no older than 1.5 s | The same reports. The place itself isn't shown or kept |
| Video | Pictures are changing on screen; the longest gap between two | When the phone drew each one |
| Gimbal | The gimbal itself reported its tilt | Never the last tilt the app asked for |
| Photo | The drone reported a photo file on this link in the last 10 minutes | The camera's file report. The shutter's answer alone isn't enough |

There are five ways of not being seen, and they stay apart: **Failed**, **Not supported**, **No permission**, **Unknown** and
**Skipped** (tap a check to skip it). The line under them counts each one. Even six of six isn't called a pass.

**Latency unavailable:** the drone's pictures carry no time the phone could compare with its own clock, so the delay can't be worked
out. The gap between two pictures is a different thing and is shown by itself.

The photo is the pilot's to take, with the camera's own shutter button. The check never takes one.

## Replay

30 s of made-up data in five chapters, with a DEMO border, to learn what a recording shows. It can be ended at any moment and keeps
what it had. It is its own fake source (`CheckReplay` in core): its screen is given no drone, place, remote or network. It is closed
while a real drone is linked, and ends if one links. The path is a drawing, not a flight plan.

## Flown by hand

The pilot flies and hovers by hand; the app notes 30 s of the place and height the drone already reports, ends by itself and saves
it. It carries on with the panel closed, so there is nothing to look at. It ends early if the link is lost for 3 s, the drone stops
flying, or the app or the drone itself starts moving it (automation, a landing, a return home).

## What is measured

`TraceMeasures` in core. All of it is relative to the drone's own first reading, not to anything surveyed.

| Measure | How | Unknown when |
|---|---|---|
| End offset | Level distance from the first reading to the last | The run was interrupted, the last reading is over 1.5 s old, a position is missing, or the source restarted |
| Peak height change | Biggest change from the first height, up or down | No height at the start, or the source restarted |
| Largest gap | Longest time with no new reading, to the end of the run | There were no readings |
| Repeated readings, Out of order | By each reading's own time; both are left out of the other measures | The readings carry no time of their own. DJI's don't, so these are always unknown for a drone |
| Source restarts | How often the reports stopped and came back | There were no readings |

There are no pass marks: nobody has measured what a good figure is for these drones.

## What is kept, and a shared copy

Results are small files on this phone (`files/checks`). They hold the date, the drone's model, the app's version, the results, and
readings in metres from the first one. They never hold where it was, an operator ID, a serial number, a Wi-Fi name, a file name or a
picture. The pilot can add a note, which stays on the phone. They are separate from the Pass, Fail and Skip answers in Flight tests,
which a check never reads or changes.

**What a copy holds** lists every field of a shared copy and its size. The list and the file are made from the same fields. The date
and the note are left out; a switch adds the note. The app uploads nothing: Share hands one file to Android's share sheet, and is off
in Local data mode. A copy is always far below 30 MB (the biggest possible run is about 0.2 MB).

## Tests

- core: `GroundCheckTest`, `CheckTraceTest`, `CheckSessionTest` (made-up fixtures).
- emulator: `FlightCheckAppTest` wraps the demo drone so each call that would command a drone, its camera or its remote is written
  down, and finds none during a ground check, a replay ended in each chapter, left with Back and run to its end, and a hand-flown
  note run to its end and cut by a lost link.

None of this has been near a real drone: see Flight check in [FLIGHT_TESTS.md](FLIGHT_TESTS.md).
