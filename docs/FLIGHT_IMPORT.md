# Flight import: real link signal against the planner's estimate

The phone records a detailed track of every flight (files/tracks/ on the phone, five points a second). Menu › Records › Flight log ›
a flight › **Save track** saves it as `DroneSurvey-<date>_<time>_v2.csv`. Airdata takes the same file. Copy it to the PC (USB,
cloud drive, mail) and open it in the planner's flight import.

## The file

Litchi's V2 CSV columns first (Airdata and Open DroneLog read those), then the kit's own:

| Column | What | Source |
| --- | --- | --- |
| latitude, longitude | drone position | DJI flight controller |
| altitude(m) | height above take-off | DJI |
| altitudeMsl(m) | height above sea level, when the ground height at home was known | kit |
| uplinkSignalQuality, downlinkSignalQuality | DJI's link quality, 0 to 100 | DJI AirLink |
| home_latitude, home_longitude | home point | DJI |
| datetime(utc), time(millisecond) | when | phone clock |
| pilot_latitude, pilot_longitude | where the phone (so the remote) was | phone GPS |
| videoBitrate(Mbps) | OcuSync video data rate | DJI OcuSyncLink |
| linkBand, linkChannel | band and channel, read once at connect | DJI OcuSyncLink |
| interference(dBm), interferenceFreq(MHz) | strongest interference OcuSync reports and where | DJI OcuSyncLink |
| noiseFloor(dBm) | average over the ranges DJI reports | kit, from DJI's list |
| linkWarnings | DJI's link warnings, space separated (e.g. STRONG_DOWN_LINK_INTERFERENCE WEAK_SIGNAL) | DJI OcuSyncLink |

Empty means the drone didn't send it. Which of the OcuSync figures the Mini 2 and Air 2 send is unconfirmed
(docs/FLIGHT_TESTS.md S1 to S4). Demo flights fill the link columns with pretend figures.

DJI Fly's own flight records (FlightRecord_*.txt) are not read: newer ones are encrypted and need DJI's key service.
