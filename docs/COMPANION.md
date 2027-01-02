# Second phone (companion mode)

Status: pre-alpha, branch `experimental/companion`, test APK on the `companion-test` pre-release. Nothing here has flown.

A second phone running the same DroneSurvey APK joins the main phone (the one plugged into the remote) over Wi-Fi.
It can watch the flight, suggest camera moves or run the camera once the pilot gives it, drop pins, and suggest a flight path. It can
fly with two on-screen sticks only after the pilot's hold (see "Second phone sticks"). It can press
**Stop** to end an automated move, and, if the pilot turns it on, ask for one short move at a time, which flies only after
the pilot holds **Hold to fly** on the main phone (see "Co-pilot moves").

## Who can do what

| | Main phone (pilot) | Second phone |
|---|---|---|
| Fly (sticks, take off, land, return home) | Yes, as always | Sticks only, after the pilot's hold (see "Second phone sticks"); never take off, land or return home |
| Stop an automated move (or its warning) | Yes (STOP) | Yes, in every mode; it ends that move and nothing else |
| Short moves (up to 16 ft across, 10 ft up or down, 45° turn) | Flies them on a hold | Asks, only when the pilot has turned it on |
| Watch video and the flight numbers | Yes | Yes, at a lower frame rate and a little late |
| Gimbal tilt and zoom | Yes, always wins | Only in **Shared camera** or **Full remote camera**, once the pilot taps Give camera control; paused while the pilot moves the camera |
| Photo, video start/stop, photo/video mode | Yes, always wins | Only in **Full remote camera**, once the pilot taps Give camera control; paused while the pilot moves the camera |
| Drop a pin | Yes | Yes; it shows on the main phone's map and AR view |
| Suggest a flight path | Yes (missions) | Yes; it only moves after the pilot approves it on the main phone |

The pilot picks the mode on the main phone. Modes:

- **View only** (default): video, flight numbers, map. Pins and path requests are allowed (they are only suggestions).
- **Shared camera**: as View only, plus gimbal tilt and zoom.
- **Full remote camera**: as Shared camera, plus photo, video start/stop and the photo/video switch. Camera settings
  (ISO, shutter and so on) stay on the main phone.

## What the second phone shows

The video with its age, a small map (its own pins and path, and the drone), who flies, and STOP in one fixed corner stay on screen;
beside them is one of three pages. It opens on **Watch**, also after the link dropped and came back. On the pin and path pages STOP
shows while something automated runs.

- **Watch:** drop a pin, suggest a path, and **Ask for the sticks** when the pilot allows that.
- **Camera:** tilt, zoom and shutter. What the pilot doesn't share is greyed, with the reason in words.
- **Assist:** one request at a time. Pick forward, back, left or right (or up, down and turns on the second set) and a distance; an
  arrow shows the way in the drone's own frame, nose up. **Ask pilot** sends it. Picking alone sends nothing. It can't be asked while
  the picture or the flight numbers are over 3 s old, the drone isn't flying, is returning or landing, or something automated runs.

Each request shows one of: Requested, Shown to the pilot, Approved by the pilot, Moving, Done, Refused, Expired, Revoked, Canceled,
Stopped early, Not confirmed. "Not confirmed" means this phone never heard how it ended (no answer for 3 s, or the link dropped): ask
the pilot. Other people's drones, planes and operators are never sent to the second phone.

**The pilot's side.** A sign on the flying screen says "Sharing", the joined phone's name and what it may do now. **Revoke** there
(or on the Second phone panel) puts it back to watching only: it ends a waiting request and any move or sticks run of its own,
takes the camera back and turns its switches off.

## Fixed safety rules

These are enforced on the main phone, never trusted to the second phone:

1. The main phone and the remote's sticks always win. The second phone has no path to take off, land or
   return home, and none to stick commands outside a run the pilot started with a hold. Only three of its messages reach automated sticks, all through the same guard as every leg: `stop_auto`, which
   can only end an automated move, `move`, which waits for the pilot's hold (see "Co-pilot moves"), and the stick frames of
   a sticks session the pilot started with a hold (see "Second phone sticks").
2. **The pilot gives the camera, once.** Until then the second phone's camera taps (and **Ask pilot for camera**) are
   only suggestions: the main phone shows one quiet line on its second-phone chip ("Suggests: tilt to -30°",
   gone after 8 s) with **Give camera control** beside it, and nothing moves. The pilot can give the camera only while it
   is still: no camera command from the main phone and no gimbal movement for 2 seconds. After that the second phone's
   asks go straight to the drone, except while the pilot is moving the camera (tilt, zoom, photo, video, camera mode or
   setting, take off, land, return home, an automated leg starting, or the remote's gimbal wheel): those asks are dropped
   and the second phone sees "The pilot is moving the camera" at most every 3 s. It keeps the camera, and its asks work
   again 2 seconds after the pilot stops. The pilot can take the camera back at any time (the chip or Menu › Share ›
   Second phone), and View only takes it back too. The second phone has no big card over its video: one small button.
3. **Link loss returns all control at once.** No message from the second phone for 3 seconds, a closed socket, the pilot
   tapping Stop sharing, or the main app leaving the screen: the second phone's camera control ends on the main phone
   immediately. Nothing the second phone sent is replayed later. A camera command older than 1.5 s when it arrives is dropped.
4. **A requested path moves only after the main pilot's tap,** and then only by the existing route: Approve builds a
   waypoint mission (the same builder as New mission) and opens it in the normal mission review. From there every
   existing lock applies: automated sticks must be on, the pilot arms and starts each leg or run (or the whole mission with one
   hold on Start mission), the remote's sticks stop it, a leg or run is 3,300 ft (1,000 m) at most and flies at up to the
   pilot's Top speed, the 400 ft ceiling (there is no floor), safe start climb, takeoff check. Since Dec 31 those legs fly a
   real drone in the air too, untested in real flight. Approving never starts a leg by itself.
5. **Checks claim only what the data supports.** Each figure on the review card is labelled as an estimate with its
   source. Where the app has no data it says **unknown**. There is no made-up percentage (see "Path checks").
6. The second phone's commands are rate-limited (tilt and zoom: 10 per second at most) and clamped to the gimbal's range
   and the camera's zoom steps on the main phone, exactly as the main phone's own buttons are.

## Pairing

### Joining by itself (no typing, no QR)

1. Main phone: Menu > Share > **Second phone** > Start sharing. The first time it asks for Bluetooth and Nearby devices.
   It then shows itself to phones nearby in two ways at once:
   - **Same network:** an mDNS service `_dscompanion._tcp` (Android's NSD), with its key fingerprint in the TXT record.
     Works on a shared Wi-Fi, and on the main phone's own hotspot when the router or phone passes mDNS.
   - **Bluetooth LE:** it advertises service `6b0d1a52-3f4e-4c1a-9d57-5e0c0f2a7d10`; one readable value
     (`6b0d1a53-…`) holds the same text as the QR **without the one-time code**: addresses, port, name, key fingerprint
     and, when it opened one, its own Wi-Fi's name and password.
2. **No Wi-Fi at all:** when the main phone has no private address at Start sharing (no Wi-Fi, no hotspot), it opens its
   own Wi-Fi with Android's local-only hotspot (no internet is shared, the name and password are random each time). The name
   and password go out over Bluetooth and in the QR, and show under the QR for typing into Settings as a last resort.
3. Second phone: Menu > Share > **Second phone** > Join a phone. It looks over mDNS and Bluetooth while that screen is
   open and lists each main phone it finds with a **Join** button. If it finds exactly one that it has joined before, it
   joins straight away.
   - Same network: it connects at once.
   - Main phone's own Wi-Fi: Android shows one **Connect** prompt (WifiNetworkSpecifier, Android 10 and later); the link's
     sockets are made on that Wi-Fi, which has no internet, so the second phone's mobile data keeps working for maps.
4. **The pilot allows each new phone once.** A phone that joins this way has no code, so the main phone shows
   "**<phone> wants to join as the second phone**" with **Allow** and **Decline** on the Second phone panel (and on the chip
   on the flying screen). It waits a minute, then counts as declined. One phone asks at a time. Allow gives that phone a
   random key; next time it joins without asking. **Forget allowed phones** on the panel (before sharing) clears them all.

### QR and typed code (fallbacks)

1. The panel still shows a QR code, plus the address and a 6-digit code under it.
2. Second phone: **Scan QR** (the scanner built into the app, so no Google Play services or download is needed; it asks
   for the camera the first time) or type the address and code. A correct code joins without the pilot's Allow, and the
   phone is remembered as allowed.
3. The QR holds `dscompanion:2?a=<ip>,<ip>...&p=<port>&c=<6-digit code>&n=<main phone name>&f=<key fingerprint>`, plus
   `&s=<Wi-Fi name>&w=<password>` (and `&k=3` for WPA3 only) while it has its own Wi-Fi. The second phone tries each address
   in turn, then the main phone's own Wi-Fi. A `dscompanion:1` QR is from an older app: update both phones.
4. A wrong code closes the socket; five wrong codes stop sharing (new code needed). One second phone at a time; a new one is
   refused until the first leaves.

The main phone listens on TCP port 47470 (the next free port up to 47479 if that is taken) and keeps using USB for the
remote, so its Wi-Fi is free. Only private IPv4 addresses (10.x, 172.16-31.x, 192.168.x) are offered or accepted.

### Security

- **The link is TLS.** The main phone has one EC key in the Android keystore and a self-signed certificate made with it.
  The second phone trusts it only by its SHA-256 fingerprint, from the QR, Bluetooth or mDNS. A different key ends the join
  with "That isn't the main phone it said it was". Video, telemetry and every command are encrypted.
- What Bluetooth and mDNS hand out lets a phone reach the main phone, never in: joining still needs the pilot's Allow, a
  remembered key or the code. The own-Wi-Fi password is readable by anyone in Bluetooth range for that reason; it only
  gets them onto a Wi-Fi with no internet.
- Limits: a typed address has no fingerprint, so that first join trusts whatever key answers (and remembers it). Someone
  who fakes the mDNS or Bluetooth answer could stand in the middle of a first join; the pilot would still see a phone asking
  to join. The QR is the strongest way. Reinstalling the main phone's app makes a new key: allowed phones ask again.
- No mode lets the second phone fly the drone by itself: its moves and sticks need the pilot's hold, and a path the pilot's tap.

### Not built: Wi-Fi and Bluetooth at the same time

Sharing the load over Wi-Fi and Bluetooth together isn't worth it. Bluetooth LE moves about 0.1 to 0.2 MB a second in
practice; the live stream alone needs 1 to 2 MB a second, so Bluetooth would add a few percent at best and add delay. A
Bluetooth backup line for Stop when Wi-Fi drops adds little either: losing the link for 3 seconds already returns every
control to the pilot (rule 3), and a co-pilot move only flies while the pilot holds. Bluetooth is used to find the main
phone and hand over its Wi-Fi, nothing more.

## Transport

One TLS connection over TCP (see Security). Each message is a frame: 1 byte type, 4 bytes big-endian length, then the payload (max 512 KB).

- Type `J` (JSON, UTF-8): control messages, below.
- Type `V` (video): one JPEG (Light picture).
- Type `H` (live stream): 8 bytes of the main phone's clock (ms), then DJI's video bytes. Sent only to a second phone
  whose hello has `"live": 1`.

Messages (JSON, `t` is the type):

| Direction | `t` | Fields |
|---|---|---|
| 2nd → main | `hello` | `code` (empty when found nearby), `name`, `version`, `live` (1: can decode the live stream), `id` (this phone's own random id), `key` (from an earlier Allow, or none) |
| main → 2nd | `asking` | `main`: the pilot is being asked to allow this phone; the answer (`welcome` or `refused`) follows within a minute |
| main → 2nd | `picture` | `mode`: `live`, `light` or `none`, `why`, `w`, `h` (the stream's size) |
| 2nd → main | `live_fail` | `why`: the live stream couldn't be shown; the main phone switches to the light picture |
| main → 2nd | `welcome` / `refused` | `mode`, `main` (name), `key` (keep it to join again without asking) / `why` |
| main → 2nd | `tel` | 5 times a second: position, height, home, yaw, gimbal tilt, speed, battery, GPS, link, flying, recording, camera mode, zoom, drone model; `au` the automated move running (its name) or null, `mv` moves allowed |
| main → 2nd | `mode` | `mode`: `view`, `shared`, `full` |
| main → 2nd | `camera` | `holder`: `main` or `second`, `why` (e.g. "Main pilot took the camera") |
| 2nd → main | `take` / `release` | ask the pilot for the camera (a suggestion, never a grant) / give it back |
| 2nd → main | `tilt` | `deg`, `ms` (sent time, phone clock) |
| 2nd → main | `zoom` | `value` (one of the zoom steps the main phone offers) |
| 2nd → main | `shoot` / `rec` / `cammode` | photo / `on` / `photo` or `video` (Full remote camera only) |
| 2nd → main | `pin` | `lat`, `lon`, `label` |
| 2nd → main | `path` | `id`, `points` [[lat, lon]...], `aglM`, `note` |
| main → 2nd | `path_state` | `id`, `state`: `received`, `approved` (opened in mission review), `declined`, `why` |
| both | `ping` / `pong` | every second; `ms` to measure delay |
| main → 2nd | `toast` | `text` |
| 2nd → main | `stop_auto` | `ms`: ends the automated move running on the main phone (any mode) |
| 2nd → main | `move` | `id`, `dir` (`fwd`, `back`, `left`, `right`, `up`, `down`, `tl`, `tr`), `amount` (metres, or degrees for a turn), `ms` (sent time) |
| 2nd → main | `move_cancel` | `id`: takes back this phone's own request while it still waits; it can't touch an approved move |
| main → 2nd | `move_state` | `id`, `state`: `received`, `flying`, `declined`, `why`; `step` is the exact word (core `MoveStep`), `left` the ms it stays valid. An older app reads only `state` |
| either | `bye` | `why` |

Unknown messages are ignored. A command that the current mode doesn't allow is answered with a `toast` and dropped.

## Picture options

The pilot picks what the second phone gets in Menu › Share › Second phone (before sharing, or with **Picture** while a
second phone is connected). The second phone follows that choice and shows which one it has next to the frame age.
Neither option adds load to the drone link or changes what the pilot sees.

| Option | What it sends | Good for |
|---|---|---|
| **Live stream** (default) | The bytes DJI's video feed already delivers to the main phone, passed through unchanged and decoded on the second phone with Android's H.264 decoder | A smooth picture close to the pilot's, on a strong Wi-Fi or hotspot link |
| **Light picture** | A 640 px JPEG copy of the main phone's video view, about 4 a second | A weak link, or when the live stream can't be shown |

Live stream, how it works:
- DjiVideoView's VideoDataListener gives each chunk to the pilot's own decoder first, then offers it to `LiveTap`, which
  copies it only while a second phone is taking the live stream.
- `LiveTap` also keeps the stream's newest parameter sets (SPS, PPS, read from the first 512 bytes of each chunk), because
  DJI may send them rarely or only when the feed starts, long before a second phone joins.
- The main phone sends chunks as `H` frames (8 bytes of its clock, then the bytes). It starts at a keyframe (IDR) with
  its parameter sets. DJI's feeds often send no keyframes at all (they refresh the picture bit by bit; DJI's own decoder
  sample pastes in stock keyframes for this reason), so after 1.5 s with no keyframe it starts at the next ordinary
  picture with the kept parameter sets in front: the first second looks smeared, then clears. If more than 384 KB is
  waiting for the socket, it drops what waits and starts again at the next start point: the picture skips rather than
  falls behind. A chunk bigger than the 512 KB frame cap is dropped the
  same way; no real chunk is expected near that size, so the cap stays.
- The second phone cuts the bytes into NAL units and pictures (`AnnexBSplitter`, `AccessUnits`), waits for a start point
  (`KeyframeGate`, the same rule), and feeds one picture per buffer to MediaCodec onto a TextureView behind the controls.
  Bytes that arrive before its screen is ready still teach it the parameter sets. When the decoder has no free buffer it
  skips to the next start point instead of waiting. The last light picture stays on screen until the live stream draws its
  first picture, with "Starting the live video…" over it, so the view is never black. The same crop as the light picture is
  applied from telemetry.
- Only a second phone whose hello says `"live": 1` gets `H` frames, so an older app never sees a frame type it doesn't
  know. The main phone tells it which picture it gets with a `picture` message (`mode` live, light or none, `why`, and
  the stream's width and height).

### When the picture fails

Falls back to Light picture, and says why on both phones, when:
- the drone sends no video yet, or the second phone's app is too old;
- the second phone can't show it: no decoder, a decoder error, no picture within 8 s of its screen being ready (bytes or
  not), or no new picture for 4 s once it was showing. It then sends `live_fail`;
- the main phone has passed nothing on for 4 s while the drone's video is coming in;
- the link is too weak: the main phone had to drop waiting bytes 3 times in 10 s.

Each time, the main phone tries the live stream again by itself after 15 s, then 30, 60, 120 and 240 s (`LiveRetry`);
30 s of steady live stream starts the count over. Picking Live stream again tries at once. The light picture shrinks
from 640 px to 480 and 320 px while each frame takes more than 0.3 s to send, and grows back after 20 quick frames.

When the link drops without a goodbye (Wi-Fi blip, walking out of range), the second phone shows "Lost the main phone"
with "Joining again by itself (try n)…" and dials the same main phone every 3 s for about three minutes; the Reconnect
button still works. All control is back on the main phone from the moment of the drop, as always. The main phone lets the
same phone (same id, with its key or the code) replace a link it hasn't noticed is dead yet. A main phone that stops
sharing says goodbye, and then the second phone doesn't try again.

 Demo mode has no DJI feed, so it always sends
the drawn picture. While the main phone's video view is off screen (for example switched to DJI Fly) nothing is sent and
the second phone says the picture is unavailable.

Not checked yet: this assumes DJI's VideoDataListener hands over a plain H.264 Annex-B stream, as DJI's own decoder
takes it. That has not been tried on a real drone (Mavic Air 2 or Mini 2) or with two real phones. If the assumption is
wrong, the second phone fails to decode and drops to the light picture, so it is never left with no picture.

### Light picture details

The main phone copies DJI's TextureView 4 times a second at 640 px wide, compresses it to JPEG (quality 60, about
25-50 KB a frame), and sends the newest frame only. Typical result on a phone hotspot: 3-4 frames a second, a quarter to
half a second behind. In demo mode (no camera) it sends a drawn picture (horizon and the demo drone's numbers).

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

The failed checks go along. Every Problem and Caution line, and an Unknown ground clearance, shows among the mission review's
warnings (and on the Start mission card) as "Second phone's path, checked when it was suggested · ...". So does a missing ground
height at the takeoff or under a spot, first, because those heights are then above the takeoff and not above the ground. They are
kept in the mission's file (`pathChecks`, [MISSION_FORMAT.md](MISSION_FORMAT.md)), so they're still there when it's opened again
from the phone. They only warn: nothing is refused because of them, and the app has no lowest height, so a path the checks say
goes into the ground can still be started. They aren't worked out again when the mission is opened or edited.

### Path checks

Each line names its source. None of them is a guarantee.

| Check | What it says | Source | When it says unknown |
|---|---|---|---|
| Ground clearance | Lowest height above the ground along the path (or how far below it), straight between the points, sampled about every 20 m between points (wider on long paths, 60 samples at most) | USGS 3DEP lidar ground heights (bare earth), the same lookups as the map's terrain | A sample's ground height couldn't be looked up (no signal, outside the US, no offline heights) |
| Trees and buildings | Always unknown in this build | The app has no tree or building heights; lidar ground is bare earth | Always |
| Obstacles on the path | Not estimated | No obstacle data | Always |
| Wind | DJI's wind warning at the drone now: none, strong, very strong | DJI flight controller | No drone, or the drone hasn't reported it |
| Battery | Path time at 3 m/s plus 15 s a leg, plus the return from the path's end at an assumed 5 m/s, against DJI's own flight-time-left figure; margin under 3 min is a caution | DJI flight controller (time left) and the app's estimate | DJI hasn't reported flight time left |
| Line of sight | How many sampled path points have clear terrain between the pilot (phone GPS, 1.5 m above the ground) and the drone | USGS lidar bare earth; trees and buildings not counted, so the real view can only be worse | Phone position or ground heights missing |

The "3% chance of an obstacle" and "95% line of sight" in the original idea need data the app doesn't have (a surface model
with trees, a radio model). The card shows what is known and says unknown for the rest. A surface model (lidar first
returns) is the natural next step for trees.

## Co-pilot moves

Status: built Dec 28, tested only in the core unit tests against the demo drone model. Not run in DJI's simulator, on a
real drone, or with two real phones yet.

**Stop.** While an automated move (a leg, an axis check or a co-pilot move) runs on the main phone, or during its 5 second
warning, the second phone shows a red **STOP** with the move's name. It sends `stop_auto`; the main phone calls the same STOP
the pilot has. It works in every mode, and it is never dropped as late, since ending automated motion only hands the drone
back to the remote. With nothing automated running it does nothing.

**Asking for a move.** The pilot turns on Menu › Share › Second phone › **Second phone can ask for short moves**. It is off
whenever sharing starts. The second phone's **Assist** page then works: forward, back, left or right (1, 2 or 5 m, the nose stays
where it is), up or down (1 or 3 m), or turn in place (15° or 45°). One request waits at a time; another is refused until the
pilot answers, it's canceled or its 20 s are up. Each id counts once, so a repeated or late copy never comes up again. A request is
refused while the main phone's app isn't on screen.

On the main phone the sign says "Asks: ...". Tapping it opens the move card: who asks, the way and distance with an arrow, how
long it stays valid, **Decline** and **Hold to fly**. The hold:

- works the move out from where the drone is at that moment (a request older than 20 s is dropped, and the hold counts only for the request on that card);
- needs automated sticks switched on; it arms them if needed, then starts the usual 5 second warning with beeps;
- then runs it as one supervised leg (`Motion.Nudge`): at most 1 m/s across and up or down, 20°/s turning, stopping within
  0.5 m; the corridor, progress and time checks of a leg; the 400 ft ceiling (there is no floor: a move down can reach
  the ground);
- ends at once on the remote's sticks, the pause button, the flight mode switch, STOP on either phone, a weak link, DJI's
  own return home or landing, low battery, weak GPS or a fly-zone notice, exactly like a leg;
- disarms when it is done, so the next move needs its own hold.

If the second phone drops off while its move runs, the main phone stops the move. Since Dec 31 a co-pilot move flies the demo
drone, DJI's simulator or a real drone in the air: the pilot's hold really moves it. Pre-alpha and untested in real flight. Nothing about DJI's fly zones, Remote
ID, altitude limits, obstacle sensing or return home is changed.

Code: `core/.../CoPilot.kt` (the requests, caps and checks), `Motion.Nudge` in `core/.../AutoSticks.kt`, the leg's new
`speedCapMs`, `arriveM` and `holdHeading` in `core/.../LegSupervisor.kt`, tests in `core/.../CoPilotTest.kt`. One request at a time, its
words and the reasons it's off: `core/.../GuestAssist.kt` (tests in `GuestAssistTest.kt`).

## Second phone sticks

Status: built Dec 30. Tested in the core unit tests (`RemoteSticksTest`) and on the emulator with the demo drone
(`SecondPhoneSticksDemoTest`). Not run in DJI's simulator, with two real phones on Wi-Fi, or in real flight yet
(FLIGHT_TESTS.md, "Second phone sticks").

**Turning it on.** On the main phone: Menu › Share › Second phone › **Second phone can ask for the sticks** (off whenever
sharing starts), and automated sticks switched on. The second phone's Watch page then gets **Ask for the sticks**. Pressing it asks the pilot
and starts sending the sticks' positions, centred, 10 times a second. The main phone's sign says "Asks for the
sticks"; its card shows the link quality and has **Keep them** and **Hold to hand over**. The hold arms automated sticks if
needed and starts the usual 5 second warning (`Motion.Remote`); after it the second phone's sticks go from grey to live.
An ask the pilot doesn't answer within 20 s is dropped.

**Flying.** Mode 2, like the main phone's on-screen sticks: left turns and climbs, right flies. Full stick is fast: the
pilot's Top speed across (11 mph unless changed, up to 34 mph), 4 m/s up or down and 100°/s turning. The 400 ft ceiling
applies; there is no floor, so full down keeps going down. On top of those, the main phone holds back any
part of a move that heads
- toward a fresh obstacle reading under 5 m, or under the room the drone needs to stop from its speed if that's more (slowed to
  1 m/s within 5 m beyond that; drones without side sensors only see front and back, the Mini 2 and Mini SE see neither),
- further out once the drone is 500 m (1,640 ft) from home,
- toward a mapped power line within its keep-out bubble plus 10 m (the open mission's lines only),

and the second phone shows why. Moves away are always allowed. With no heading or position it turns and climbs only.

**Handing back.** Control goes straight back to the remote (virtual sticks released, the run locks until the pilot clears it,
as after STOP) on any of these: the stick link under 85 %, the pilot's sticks, pause button or flight mode switch, STOP on the
main phone, Stop or **Give back sticks** on the second phone, either app leaving the screen, the second phone disconnecting,
the pilot turning the switch off, and every stop a leg has (weak remote link, DJI's return home or landing, low battery, weak
GPS, a fly-zone notice). Both sticks centred for 60 s brakes and hands back without a lockout. A weak second phone link is a
stop, not a fault, so it never counts toward "land first".

**The 85 % link measure.** Of the stick frames the second phone should have sent in the last 2 seconds (one every 100 ms), the
share that arrived within 250 ms of being sent. Lateness is measured one way against the quickest delivery seen on that link,
so the phones' clocks needn't agree. No frame for 500 ms reads 0 %. Nothing can start until a whole 2 second window has been
measured. In practice: 3 lost or late frames in 2 seconds is still 85 %; 4 is 80 % and hands back. Late or repeated frames
never steer.

**Real flight.** Since Dec 31 a session flies a real drone in the air as well as the demo drone and DJI's simulator, like every
other automated run. The separate "Second phone sticks on a real drone" switch is gone: once the ask switch and automated sticks
are on, the pilot's **Hold to hand over** is what starts it. Pre-alpha and untested in real flight. Fly zones, Remote ID, DJI's altitude limits and
DJI's own obstacle avoidance are never touched.

Code: `core/.../RemoteSticks.kt` (frames, the link meter, the holds), `Motion.Remote` in `core/.../AutoSticks.kt`, the host's
`rsticks*` messages in `app/.../companion/CompanionHost.kt`, the sticks pad and the pilot's card in
`app/.../companion/SecondPhoneSticks.kt`.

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
- `app/.../companion/CompanionUi.kt`: the pilot's panel, sign and cards. `CompanionScreen.kt`: joining, the lost link, the pin and
  path pages. `GuestHome.kt`: Watch, Camera and Assist.
- `.github/workflows/companion-build.yml`: builds this branch onto the `companion-test` pre-release.
