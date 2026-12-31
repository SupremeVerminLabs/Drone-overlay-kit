# DroneSurvey Planner 0.11.18

- **Phantom 4 Pro V2.** The planning profile list in the top bar now has the DJI Phantom 4 Pro V2: its 1" 20 MP camera (84°, 3:2 photos, 5472 px wide) sets photo spacing, overlap and detail per pixel, its 30-minute battery sets the flight estimate, and the Signal range tab starts from DJI's 8 km (FCC) / 5 km (CE). Mission files name it PHANTOM_4_PRO_V2, and the phone app knows it too.
- **No rolling shutter fix for a mechanical shutter.** Models › Build no longer asks for a readout time for Phantom 4 Pro photos: its mechanical shutter doesn't skew photos, so correction stays off for them and the build says why.
- Nothing has been flown with a Phantom yet (docs/FLIGHT_TESTS.md P4-1 to P4-8).
