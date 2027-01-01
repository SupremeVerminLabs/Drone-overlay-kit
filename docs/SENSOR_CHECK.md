# Sensor check: what the drone's sensors say, calibration, and the gimbal check

Menu › Aircraft › Sensor check, the pre-flight checklist's Sensors row, and banner warnings (each with Accept, like every warning).
Advice only: nothing here blocks take-off or any button, and DJI's own checks and limits still apply. The rules are in
`core/SensorHealth.kt` with unit tests; the DJI calls are in `DjiDrone.kt` (`bindSensors`, `startCalibration`).

## What DJI's SDK 4.18 gives the app

Checked against the SDK jar the build uses (`com.dji:dji-sdk-provided:4.18`, read with `javap`). The jar confirms the calls
exist; it does not say which drones answer them. Every line below is unconfirmed on a real Mini 2 or Mavic Air 2 until
FLIGHT_TESTS.md C2 to C5 are done.

| Part | Read | Calibrate | Notes |
|---|---|---|---|
| Compass | `Compass.setCompassStateCallback` (NORMAL / WEAK / SERIOUS interference, uncalibrated, compasses disagree...), `hasError()` | `Compass.startCalibration` / `stopCalibration`, stages from `setCalibrationStateCallback` (level circle, nose-down circle) | |
| IMU | `FlightController.setIMUStateCallback`: gyroscope and accelerometer bias (normal / medium / large), warming up, in motion | `startIMUCalibration`, with percentage and the sides DJI still wants | |
| Downward sensor | `FlightControllerState`: ultrasonic error, its height while in use | none | |
| Gimbal | `GimbalState`: angle, at an end stop, motor overloaded, calibrating and its percentage, roll trim | `Gimbal.startCalibration`; roll trim with `fineTuneRollInDegrees` | The Mini 2 may never report its angle; the gimbal check then goes by the picture alone |
| Vision sensors (Air 2 front, back, down) | only through DJI's diagnostics (below) | **none in SDK 4**: DJI Assistant 2 on a computer | |
| DJI's diagnostics | `BaseProduct.setDiagnosticsInformationCallback`: part, code, reason, solution | | Whether these drones send them to apps is unconfirmed |

## The checks

- **Now (ground or air):** each part's reading against normal, plus sitting level on the ground (within 8°) and GPS
  (level 4 of 5 or better for a survey). DJI's own messages are listed as they came.
- **Hover check (air):** 10 s hovering still at 10 ft (3 m) or higher, then 5 s flying straight forward. Circling while it hovers
  (the drift turns through 300° or more) is the usual sign of a compass that is off; so is flying more than 25° off its
  nose. It also looks at height hold, rocking, the nose turning by itself, and the barometer against the downward sensor
  low down. The pilot flies; the app only watches. Any move over 3 m/s restarts the hover.
- **Ready lines:** Survey (compass, IMU, GPS, gimbal), Automated sticks (compass, IMU, GPS, downward sensor, and a hover check
  on this run of the app), Calibration (which calibrations the readings point to).

## The gimbal check

The app tilts the camera 20° away from the nearer end of its range and back, watching what the gimbal reports (up to 2.5 s
per tilt) and how far the picture moves (brightness rows of the right third of the picture, compared frame to frame), plus
four still frames for shake and, near level, the horizon's lean.

| What it sees | Likely cause | Next step |
|---|---|---|
| No move reported, picture still | Stuck: cover or clip on, something jammed, or a motor or ribbon cable fault | Power off, clear it, restart on flat ground; then DJI |
| Moves part way, slow, overload or end stop | Something rubbing: grit or dust, a bent damper, the cover partly on | Power off, blow clean, check the dampers, then calibrate |
| Picture moves, angle doesn't | Angle reading off | Calibrate the gimbal |
| Angle moves, picture doesn't | Frozen video, or angle reading off | Check the video, then calibrate |
| Horizon leans 1.5° or more while the gimbal says level | Calibration | Calibrate, then roll trim |
| Picture shakes while still | Dampers or propellers | Check them |

**What it can't do:** it cannot see dust or grit. Video shows whether the gimbal moves, strains, shakes or sits off level;
causes are worded as likely ones, each with the next step. The thresholds (2.5° to count as reached, a quarter of the
expected picture move, 1.8 s to count as slow, 3 px of shake at 360 px tall) are rules of thumb, not checked on a real
gimbal.
