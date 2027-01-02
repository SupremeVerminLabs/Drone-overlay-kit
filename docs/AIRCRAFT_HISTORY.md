# How each drone has flown

Menu › Records › Flight log, then tap a drone under Aircraft. It is worked out on the phone from the flights already in the log, each time
it is opened. Nothing is sent anywhere.

It is for reading only. Nothing in the app or the PC planner uses a figure from here to change a limit, a warning, a speed, a battery
reserve or a mission.

## What is kept apart

- Each drone model, and each firmware version of it. Flights from before the app kept the firmware are under "firmware not recorded".
- Each battery, for battery use.
- Demo and simulator flights are never in it.

Two drones of the same model on the same firmware share one history: the app doesn't record a drone's serial number. Wind, speed,
flight mode and load aren't recorded either, so flights in all of them are mixed, and the screen says so.

## The figures

| Figure | From | A flight is left out when |
|---|---|---|
| Average power | The battery's own voltage and current | Power was reported for under 80% of it |
| Energy per mile flown | The same, over the distance flown | It flew under 500 m |
| Battery used per minute, by battery | Start and end percent | It used under 5% |
| Longest gap between reports | Flight check's hand-flown notes taken during these flights | The note was cut short, or wasn't from a real drone |

A flight also needs to be at least 2 minutes long with its take-off and landing seen. The screen says how many were left out.

Each figure shows how many flights it rests on, the lowest and highest, and how old the newest is. A typical figure (the median) is
shown only with at least 5 flights from the last 180 days whose middle half spans no more than half the median. Otherwise it reads
**Not enough evidence**, with why. Those three numbers are this app's own choice, not DJI's.

It says nothing about top speed, braking, endurance or radio range: everyday flights can't establish them.

## Tests

- core: `AircraftHistoryTest`. Emulator: `AircraftHistoryAppTest`, with made-up flights.
- Whether each real drone reports its firmware version to the app is unconfirmed: see [FLIGHT_TESTS.md](FLIGHT_TESTS.md).
