# Second phone (companion mode)

Status: pre-alpha, branch `experimental/companion`, test APK on the `companion-test` pre-release. Nothing here has flown.

A second phone running the same DroneSurvey APK joins the main phone (the one plugged into the remote) over Wi-Fi.
It can watch the flight, take the camera for a while, drop pins, and suggest a flight path. It never flies the drone.

## Who can do what

| | Main phone (pilot) | Second phone |
|---|---|---|
| Fly (sticks, take off, land, return home) | Yes, as always | Never |
| Watch video and the flight numbers | Yes | Yes, at a lower frame rate and a little late |
| Gimbal tilt and zoom | Yes, always wins | Only in **Shared camera** or **Full remote camera**, until the main phone acts |
| Photo, video start/stop, photo/video mode | Yes, always wins | Only in **Full remote camera**, until the main phone acts |
| Drop a pin | Yes | Yes; it shows on the main phone's map and AR view |
| Suggest a flight path | Yes (missions) | Yes; it only moves after the pilot approves it on the main phone |

The pilot picks the mode on the main phone. Modes:

- **View only** (default): video, flight numbers, map. Pins and path requests are allowed (they are only suggestions).
- **Shared camera**: as View only, plus gimbal tilt and zoom.
- **Full remote camera**: as Shared camera, plus photo, video start/stop and the photo/video switch. Camera settings
  (ISO, shutter and so on) stay on the main phone.

## Fixed safety rules

These are enforced on the main phone, never trusted to the second phone:

1. The main phone and the remote's sticks always win. The second phone has no path to flight commands, virtual sticks,
   take off, land or return home. The main phone's message handler has no code that turns a second-phone message into one.
2. **Auto-revoke.** Any camera or flight command from the main phone (tilt, zoom, photo, video, camera mode or setting,
   take off, land, return home, an automated leg starting) takes the camera back from the second phone at once. So does
   the remote's gimbal wheel: a tilt the gimbal reports that the second phone didn't ask for counts as the pilot's.
   The second phone sees "Main pilot took the camera". It can ask again with **Take camera**, which the main phone
   grants only after 5 seconds with no camera command from the main phone (so the two never fight over the gimbal).
3. **Link loss returns all control at once.** No message from the second phone for 3 seconds, a closed socket, the pilot
   tapping Stop sharing, or the main app leaving the screen: the second phone's camera control ends on the main phone
   immediately. Nothing the second phone sent is replayed later. A camera command older than 1.5 s when it arrives is dropped.
4. **A requested path moves only after the main pilot's tap,** and then only by the existing route: Approve builds a
   waypoint mission (the same builder as New mission) and opens it in the normal mission review. From there every
   existing lock applies: automated sticks must be on, each leg is armed and started by the pilot, the remote's sticks
   stop it, legs are capped at 100 m and 3 m/s, the 16 ft floor and 400 ft ceiling, safe start climb, takeoff check.
   Approving never starts a leg by itself.
5. **Checks claim only what the data supports.** Each figure on the review card is labelled as an estimate with its
   source. Where the app has no data it says **unknown**. There is no made-up percentage (see "Path checks").
6. The second phone's commands are rate-limited (tilt and zoom: 10 per second at most) and clamped to the gimbal's range
   and the camera's zoom steps on the main phone, exactly as the main phone's own buttons are.

## Pairing

1. Main phone: Menu > Tools > **Second phone** > Start sharing. The main phone opens a TCP listener on port 47470
   (the next free port up to 47479 if that is taken) and shows a QR code, plus the address and a 6-digit code under it
   for typing in by hand.
2. Second phone: Menu > Tools > **Second phone** > Join a main phone > Scan QR (Google's code scanner, no camera
   permission needed) or type the address and code.
3. The QR holds `dscompanion:1?a=<ip>,<ip>...&p=<port>&c=<6-digit code>&n=<main phone name>`. The second phone tries each
   address in turn (the phone can have Wi-Fi and hotspot addresses at once).
4. The second phone sends `hello` with the code. A wrong code closes the socket; five wrong codes stop sharing (new code
   needed). One second phone at a time; a new one is refused until the first leaves.

Both phones must be on the same Wi-Fi, or the second phone on the main phone's hotspot. The main phone keeps using USB for
the remote, so its Wi-Fi is free. Only private IPv4 addresses (10.x, 172.16-31.x, 192.168.x) are offered or accepted.

**Security note.** The link is plain TCP on the local network, not encrypted. The 6-digit code keeps out a phone that
didn't scan the QR; anyone who can sniff that Wi-Fi could watch the video. The second phone can't fly the drone in any
mode, and a path still needs the pilot's tap, so the worst a stranger on the same Wi-Fi could do is watch, or move the
camera in a camera mode until the pilot taps anything. Use your own hotspot in the field.

## Transport

One TCP connection. Each message is a frame: 1 byte type, 4 bytes big-endian length, then the payload (max 512 KB).

- Type `J` (JSON, UTF-8): control messages, below.
- Type `V` (video): one JPEG.

Messages (JSON, `t` is the type):

| Direction | `t` | Fields |
|---|---|---|
| 2nd → main | `hello` | `code`, `name`, `version` |
| main → 2nd | `welcome` / `refused` | `mode`, `main` (name) / `why` |
| main → 2nd | `tel` | 5 times a second: position, height, home, yaw, gimbal tilt, speed, battery, GPS, link, flying, recording, camera mode, zoom, drone model |
| main → 2nd | `mode` | `mode`: `view`, `shared`, `full` |
| main → 2nd | `camera` | `holder`: `main` or `second`, `why` (e.g. "Main pilot took the camera") |
| 2nd → main | `take` / `release` | ask for the camera / give it back |
| 2nd → main | `tilt` | `deg`, `ms` (sent time, phone clock) |
| 2nd → main | `zoom` | `value` (one of the zoom steps the main phone offers) |
| 2nd → main | `shoot` / `rec` / `cammode` | photo / `on` / `photo` or `video` (Full remote camera only) |
| 2nd → main | `pin` | `lat`, `lon`, `label` |
| 2nd → main | `path` | `id`, `points` [[lat, lon]...], `aglM`, `note` |
| main → 2nd | `path_state` | `id`, `state`: `received`, `approved` (opened in mission review), `declined`, `why` |
| both | `ping` / `pong` | every second; `ms` to measure delay |
| main → 2nd | `toast` | `text` |
| either | `bye` | `why` |

Unknown messages are ignored. A command that the current mode doesn't allow is answered with a `toast` and dropped.

## Video relay

The main phone's DJI decoder draws on a TextureView. While a second phone is connected, the main phone copies that view
4 times a second at 640 px wide, compresses it to JPEG (quality 60, about 25-50 KB a frame), and sends the newest frame
only: if the socket is still busy with the last one, frames are skipped rather than queued, so delay doesn't build up.
Typical result on a phone hotspot: 3-4 frames a second, a quarter to half a second behind. The second phone shows the
frame age. This adds no load to the drone link and doesn't touch the drone's own recording.

In demo mode (no camera) the main phone sends a drawn picture (horizon and the demo drone's numbers) so the link can be
tried with no drone.

Later (not in this build): pass DJI's H.264 stream itself through to a MediaCodec on the second phone for full frame rate.

## Pins

A pin from the second phone is added to the main phone's **My spots** with the label "From <second phone name>", so it
shows on the map and as an AR pin over the video like any other spot, and the pilot can remove it there. The main phone's
spots are not sent to the second phone in this build; the second phone shows its own pins.

## Requested paths

The second phone taps 2 to 20 points on its map and picks a height above the ground (20-120 m, default 40 m), then Send.
On the main phone a card appears: "<name> asked for a flight path", with the path drawn on the map, the checks below, and
two buttons: **Decline** and **Review as mission**. Review as mission builds a waypoint mission (takeoff = the drone's
home point, the second phone's height above the lidar ground at each point, photos off, safe start on) and opens it in the
mission review. Nothing moves until the pilot starts a leg there the usual way.

### Path checks

Each line names its source. None of them is a guarantee.

| Check | What it says | Source | When it says unknown |
|---|---|---|---|
| Ground clearance | Lowest height above the ground along the path, sampled about every 20 m between points (wider on long paths, 60 samples at most) | USGS 3DEP lidar ground heights (bare earth), the same lookups as the map's terrain | A sample's ground height couldn't be looked up (no signal, outside the US, no offline heights) |
| Trees and buildings | Always unknown in this build | The app has no tree or building heights; lidar ground is bare earth | Always |
| Obstacles on the path | Not estimated | No obstacle data | Always |
| Wind | DJI's wind warning at the drone now: none, strong, very strong | DJI flight controller | No drone, or the drone hasn't reported it |
| Battery | Path time at 3 m/s plus 15 s a leg, plus the return from the path's end at an assumed 5 m/s, against DJI's own flight-time-left figure; margin under 3 min is a caution | DJI flight controller (time left) and the app's estimate | DJI hasn't reported flight time left |
| Line of sight | How many sampled path points have clear terrain between the pilot (phone GPS, 1.5 m above the ground) and the drone | USGS lidar bare earth; trees and buildings not counted, so the real view can only be worse | Phone position or ground heights missing |

The "3% chance of an obstacle" and "95% line of sight" in the original idea need data the app doesn't have (a surface model
with trees, a radio model). The card shows what is known and says unknown for the rest. A surface model (lidar first
returns) is the natural next step for trees.

## Defaults picked (no questions asked)

- Same APK on both phones, not a second app: one install, one updater. The second phone needs no DJI key or remote.
- Port 47470, one second phone at a time, 3 s link timeout, 5 s quiet before the camera can be taken again.
- Video 4 fps, 640 px, JPEG 60.
- Pins go into the main phone's My spots (so they're kept and can be removed there).
- A requested path becomes a waypoint mission with photos off; the pilot can edit it in the field builder later.

## Code

- `core/.../Companion.kt`: messages, frame format, pairing code and QR text, the camera hand-off rules
  (`CameraHandoff`), the path checks (`PathCheck`). Pure Kotlin, unit-tested.
- `app/.../companion/CompanionHost.kt`: main phone side (listener, video copy, applying allowed commands).
- `app/.../companion/CompanionClient.kt`: second phone side.
- `app/.../companion/CompanionUi.kt`, `CompanionActivity.kt`: the two screens.
- `.github/workflows/companion-build.yml`: builds this branch onto the `companion-test` pre-release.
