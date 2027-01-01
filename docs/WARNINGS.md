# Warning queue, return strip and command feedback (GUI 3)

Astra's flagship pack 13 (r1 sections 2, 4 and 5, frames 01, 05 and 06; r2a component 41; r2d "Commands"), built onto the
app's own data. Everything here is drawing and labels on the phone: nothing is sent to the drone, no warning is added,
hidden or softened, and no flight rule lives in the screen. STOP, the stick override, link handback, battery stops, the
400 ft ceiling, fly zones and power-line keep-out are unchanged. Stop landing and Stop return home stay one tap; Take off,
Land and Return home keep their 1-second hold. STOP and the flight buttons don't move.

## Turning it on

It shows with **Flight instruments** (Menu › Map & AR › Camera overlays, off by default; see [COCKPIT.md](COCKPIT.md)).
With them off the flying screen is as before. One change applies either way: the band and the list keep one row per
hazard (below).

## Warning queue

| Part | Source (core) | Notes |
|---|---|---|
| Order | `WarningQueue.order` | Most serious first, the order within a level as the checks give it. A hazard that comes from two places at once (the same key, such as a wind warning kept from before a remote switch and the current one) keeps its most serious copy. Without duplicates this is exactly the old sort. |
| Source line in the list | `WarningQueue.source` from the warning's key | Drone, DJI fly zones, Air traffic and airspace, Wind estimate, Sensor check, This app. |
| "For 3 min" after the level ("CAUTION · Drone · For 3 min") | `WarningQueue.step` | When the warning first showed. Gone for under 10 s counts as the same stretch. |
| TalkBack read-out | `WarningQueue.step` `announce` | Once, when a warning appears at caution or danger or rises above the most serious level it has shown in that stretch. A drop and a rise back (battery 20 %/21 %) stays quiet. Info never reads out. No sound or flashing of its own. |

Accept, Accept all, Show accepted and each warning's action (Close DJI Fly, Use remote here, Details) work as before
(`WarningAcks`). The band stays one line with "+N more"; the list pages whole rows.

## Return strip

The home battery card (`HudGauge.HOME_BATTERY`, same 168 x 46 dp place) becomes a strip, from `ReturnGaugeModel.of`, which
only repeats `HomeBatteryGauge`'s figures:

- left to right 0 to 100 % battery; amber up to the start-return threshold (battery needed to get home plus the spare:
  10 points on DJI's own figure, 25 on the app's estimate); green for the spare above it; a white mark at the charge;
- the title says DJI figure or Estimate, and the minutes home when known;
- at or under the threshold: RETURN NOW in red with a red outline (the same point where the old card read SHORT);
- in the air with no estimate (no battery reading, no home point, no position, or flight data stopped): the strip stays
  as an empty dashed track reading "Estimate unavailable · Check battery" with the reason, instead of disappearing. A stale
  battery reading is not drawn as the charge.

Turning "Battery to get home" off (Camera overlays › Flight gauges) hides the strip too.

## Command feedback

Under the first flight button (Take off / Land / Stop landing) and the second (Return home / Stop return home), for the
last command those buttons sent (`CommandFeedbacks`):

Each line names the command (Take-off, Landing, Return, Stop), because the button in that place changes with the flight:
after a take-off the first button is Land, after a stop the second is Return home again.

| Line (for a return) | Meaning | Shown |
|---|---|---|
| Return sent | Sent, no answer yet | Until the answer |
| Return accepted | The drone accepted it; its state hasn't shown it yet | Up to 10 s |
| Return confirmed | The drone's own state shows it (flying, landing, going home, or not) | 4 s |
| Return refused | The drone or the app refused it; the reason is in the message, as before | 30 s |
| Return: no answer | No answer within the link's 10 s timeout (12 s at most) | 30 s |
| Return not seen | Accepted, but the drone's state never showed it | 30 s |

Nothing is retried or queued, and a late answer is ignored. A state that already showed the result when the command went
out confirms nothing. Confirm landing and the simulator commands have no line of their own.

## Left for later

- The pack's 24 dp strip across the top of the screen and E-STOP in the bottom bar: the app keeps its present layout (STOP
  buttons where they are), so the strip lives in the gauge card's place.
- A danger banner raised by the strip at RETURN NOW: the app's battery warnings and DJI's own low-battery return stay the
  only battery warnings; the strip adds none.
- Haptic and sound patterns for danger and for a refused or unanswered command (r2d sound/haptic table).
- Feedback for the one-tap Stop leg, mission and automated-stick commands (their own panels already say what happened).
