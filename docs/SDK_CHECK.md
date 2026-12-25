# DJI Mobile SDK 4.18 check

Review of every DJI SDK call in DroneSurvey against the SDK the build actually uses. Checked at `main` commit `cfb245e`
(24 Dec 2026). Review only: no app code was changed. Nothing here touched a real drone.

## What was checked against

- **The jar the build resolves:** `com.dji:dji-sdk:4.18` (aar) and `com.dji:dji-sdk-provided:4.18` (jar), from Maven Central,
  as pinned in `gradle/libs.versions.toml`. Every class and method signature below was read from the provided jar with `javap`.
- **A limit of that jar:** it is DJI's compile-time stub. Method bodies are empty, and the real code is loaded at run time
  from an encrypted native library (`libdataclx.so`) by `com.cySdkyc.clx.Helper.install`. So signatures are confirmed;
  default values and internal behaviour (threading, what a call does inside) are not, and come from the docs or are marked
  unconfirmed.
- **DJI's v4 documentation:** the API reference and the 4.18 sample app in DJI's official repository
  `github.com/dji-sdk/Mobile-SDK-Android` (developer.dji.com itself was not reachable from the review machine; the repo holds
  the same reference pages).
- **What CI proves:** CI compiles against the stub and runs demo mode on an x86_64 emulator, where `DjiSupport.cpuSupported`
  is false. No DJI code path (registration, connection, video, commands, the DJI Fly switch) has ever run, in CI or on a phone.

## Every DJI call in the app

All of these exist in 4.18 with the signature the app uses. "Air 2 / Mini 2" notes are from DJI's reference.

| Where | Call | 4.18 | Air 2 / Mini 2 notes |
|---|---|---|---|
| DroneApp.kt:16 | `com.cySdkyc.clx.Helper.install(Application)` in `attachBaseContext` | ✓ | Same as DJI's sample app |
| DjiDrone.kt:132 | `DJISDKManager.getInstance().registerApp(Context, SDKManagerCallback)` | ✓ | Same flow as DJI's sample. Key read from `com.dji.sdk.API_KEY` meta-data |
| DjiDrone.kt:133-153 | `SDKManagerCallback`: `onRegister`, `onProductDisconnect`, `onProductConnect`, `onProductChanged`, `onComponentChange`, `onInitProcess`, `onDatabaseDownloadProgress` | ✓ all 7 | |
| DjiDrone.kt:134 | `DJISDKError.REGISTRATION_SUCCESS` compared by identity | ✓ | Same as DJI's sample |
| DjiDrone.kt:137, 118 | `startConnectionToProduct()` (returns boolean, ignored) | ✓ | |
| DjiDrone.kt:95 | `stopConnectionToProduct()` | ✓ | Docs: "Disconnect from the connected DJI product." |
| DjiDrone.kt:96 | `closeAOAConnection()` | ✓ exists | **Docs: for development only, "should not be used in the final application".** See finding 1 |
| DjiDrone.kt:116 | `DJISDKManager.USB_ACCESSORY_ATTACHED` broadcast | ✓ | Not a compile-time constant; read at run time. DJI's sample sends the same broadcast (without `setPackage`) |
| DjiDrone.kt:148 | `DJISDKManager.getInstance().product` | ✓ | |
| DjiDrone.kt:183-184 | `Aircraft`, `BaseProduct.isConnected()`, `getModel()` | ✓ | |
| DjiDrone.kt:176-177 | `Model.DJI_MINI_2`, `Model.MAVIC_AIR_2`, `Model.getDisplayName()` | ✓ | 4.18 also has `DJI_MINI_SE`, `DJI_AIR_2S`, `MAVIC_MINI` (they fall to OTHER) |
| DjiDrone.kt:201 | `FlightController.setStateCallback(FlightControllerState.Callback)` | ✓ | Push data, delivered on a background thread (docs) |
| DjiDrone.kt:234-266 | `FlightControllerState`: `getAircraftLocation()` (lat, lon, float altitude), `getHomeLocation()`, `getAttitude()` (public `yaw` field, double), `isFlying()`, `areMotorsOn()`, `getVelocityX/Y/Z()`, `getGPSSignalLevel()`, `getSatelliteCount()`, `isLowerThanBatteryWarningThreshold()`, `isLowerThanSeriousBatteryWarningThreshold()`, `getFlightMode()`, `getFlightModeString()`, `isGoingHome()`, `isLandingConfirmationNeeded()`, `isHomeLocationSet()` | ✓ all | Velocity is North-East-Down m/s (docs), matching `velN/velE/velD`. Altitude is relative to the take-off point |
| DjiDrone.kt:229-230 | `GPSSignalLevel` `NONE`, `LEVEL_0`…`LEVEL_10` | ✓ | |
| DjiDrone.kt:265 | `FlightMode.AUTO_LANDING`, `FlightMode.ATTI_LANDING` | ✓ | 4.18 also has `CONFIRM_LANDING` and `MOTOR_STOP_LANDING`. See finding 5 |
| DjiDrone.kt:202 | `Battery.setStateCallback`, `BatteryState.getChargeRemainingInPercent()` | ✓ | |
| DjiDrone.kt:203-207 | `Gimbal.setStateCallback`, `GimbalState.getAttitudeInDegrees().getPitch()`, `getYawRelativeToAircraftHeading()` | ✓ | |
| DjiDrone.kt:209-211 | `AirLink.setUplinkSignalQualityCallback`, `setDownlinkSignalQualityCallback` (int 0-100) | ✓ | |
| DjiDrone.kt:213-217 | `Camera.setSystemStateCallback`, `SystemState.getFlatMode()`, `getMode()`, `isRecording()`, `getCurrentVideoRecordingTimeInSeconds()` | ✓ | Both drones use flat camera modes |
| DjiDrone.kt:215 | `FlatCameraMode.VIDEO_NORMAL`, `SLOW_MOTION`, `CameraMode.RECORD_VIDEO` | ✓ | `SLOW_MOTION` is Air 2 / Air 2S only (docs) |
| DjiDrone.kt:221 | `DJISDKManager.getFlyZoneManager().setFlySafeNotificationCallback`, `FlySafeNotification.getSeriousWarningInformation/getWarningInformation/getNoticeInformation` | ✓ | Docs mark FlyZoneManager "not supported by DJI Air 2S", nothing about Mini 2 or Air 2. Whether these notices fire on Air 2 / Mini 2 is unconfirmed |
| DjiDrone.kt:275-278 | `CommonCallbacks.CompletionCallback<DJIError>` (`onResult`) | ✓ | |
| DjiDrone.kt:288 | `FlightController.startTakeoff(cb)` | ✓ | Docs: the callback fires when the drone passes 0.5 m, not when it is hovering at 1.2 m. "Command done" is not "take-off done" |
| DjiDrone.kt:289 | `startLanding(cb)` | ✓ | Callback when the descent starts |
| DjiDrone.kt:290 | `confirmLanding(cb)` | ✓ | Used when `isLandingConfirmationNeeded` (under 0.3 m). Needs flight controller firmware 3.2.0.0+ |
| DjiDrone.kt:291 | `cancelLanding(cb)` | ✓ | |
| DjiDrone.kt:292-293 | `startGoHome(cb)`, `cancelGoHome(cb)` | ✓ | |
| DjiDrone.kt:298 | `FlightController.getSimulator().start(InitializationData.createInstance(LocationCoordinate2D, 10, 12), cb)` | ✓ | Whether the v4 simulator runs on Air 2 / Mini 2 is **unconfirmed**: the reference doesn't say either way |
| DjiDrone.kt:267, 300 | `Simulator.isSimulatorActive()`, `stop(cb)` | ✓ | |
| DjiDrone.kt:313-316 | `Camera.isFlatCameraModeSupported()`, `setFlatMode(PHOTO_SINGLE / VIDEO_NORMAL, cb)`, `setMode(SHOOT_PHOTO / RECORD_VIDEO, cb)` | ✓ | Same choice as DJI's 4.18 sample (`ShootSinglePhotoView`, `RecordVideoView`) |
| DjiDrone.kt:330, 338, 340 | `startShootPhoto(cb)`, `stopRecordVideo(cb)`, `startRecordVideo(cb)` | ✓ | |
| DjiDrone.kt:349 | `Gimbal.rotate(Rotation.Builder().mode(ABSOLUTE_ANGLE).pitch(p).time(0.8).build(), cb)` | ✓ | See finding 7 (yaw and roll not set) |
| DjiVideoView.kt:31, 40, 51 | `VideoFeeder.getInstance().getPrimaryVideoFeed()`, `addVideoDataListener` (returns boolean), `removeVideoDataListener`, `VideoDataListener.onReceive(byte[], int)` | ✓ | Primary feed is right for single-camera drones |
| DjiVideoView.kt:37-38 | `DJICodecManager(Context, SurfaceTexture, int, int)`, `setOnVideoSizeChangedListener` | ✓ | Same constructor as DJI's sample `BaseFpvView` |
| DjiVideoView.kt:31, 44, 53 | `sendDataToDecoder(byte[], int)`, `onSurfaceSizeChanged(int, int, int)`, `cleanSurface()`, `destroyCodec()` | ✓ | |

**Setup that matches DJI's 4.18 sample:** `targetSdk 34` (DJI's own 4.18 sample targets 34; the aar itself says 33),
`useLegacyPackaging` + unstripped `.so` files (the sample uses `extractNativeLibs="true"` and `doNotStrip`), the USB accessory
intent filter and `accessory_filter.xml` (identical to the list inside the aar), the API key meta-data name, and the
permission set (`READ_PHONE_STATE` is optional: the docs say registration uses a random UUID without it).
**Threading:** DJI's docs say push data (state callbacks) always arrive on a background thread. The app writes them into
`StateFlow`s (safe from any thread) and posts every command result to the main thread in `cb()`. That is correct.

## Findings

Ordered by risk. "Fix" is what the main drone thread should change; nothing here has been changed.

### 1. High: `closeAOAConnection()` is documented as development-only (DjiDrone.kt:96)

DJI's reference says it exists so Android Studio can free the USB link between debug runs, and "should not be used in the
final application". The app calls it in `leave()` to free the remote for DJI Fly. Nothing in the docs says the SDK can
open the accessory again in the same process afterwards without the cable being unplugged and replugged; `back()` relies on
the `USB_ACCESSORY_ATTACHED` broadcast plus `startConnectionToProduct()` to do that. Android also lets only one app hold the
accessory at a time, so if DJI Fly keeps it open in the background, `back()` can't succeed until DJI Fly is closed or the
cable is replugged (the 10-second guidance already says this).

**Fix:** keep the call for now (without it DJI Fly likely can't take the remote at all), but treat leave → back as unproven:
add a bench check to docs/FLIGHT_TESTS.md (props off, drone on, 10 rounds of switch away and back, with and without DJI Fly
opening the remote, and once with DJI Fly set as the remote's default app). If `back()` can't reconnect without a replug,
say so on screen instead of "Reconnecting…".

### 2. High: the remote is released whenever the app stops, including a screen-off (MainActivity.kt:46-49)

`onStop()` calls `leave()` whenever `freeRemoteOnLeave` is on, and it defaults to on (Settings.kt:26 and :54). Android calls
`onStop` for any full cover: the power button turning the screen off, opening Recents, a full-screen notification, the
assistant. So a pilot who presses the power button mid-flight drops video and telemetry, and getting them back depends on
finding 1.

**Fix:** release the remote only when the pilot chooses DJI Fly (a button that calls `leave()` and then starts DJI Fly's
launch intent for `dji.go.v5`), or at the very least skip `leave()` when the screen is off
(`getSystemService(PowerManager::class.java).isInteractive == false`) and default `freeRemoteOnLeave` to false until the
bench check in finding 1 passes.

### 3. High: a late connect callback can take the drone back while it is handed to DJI Fly (DjiDrone.kt:182-192)

After `stopConnectionToProduct()`, the SDK can still deliver `onProductConnect`, `onProductChanged` or `onComponentChange`
from its background thread. `bind()` doesn't look at the switch state: it adopts the aircraft, starts a new session and posts
`switch.connected()`, which sets the state back to HELD while DJI Fly is supposed to own the remote. The screen would then show
a live drone with no real link.

**Fix:** at the top of `bind()`, return when the switch is HANDED_OFF. `Handoff.state` is written on the main thread and read
here on DJI's thread, so either make it `@Volatile` in core/Handoff.kt:16 or keep a `@Volatile private var handedOff` in
DjiDrone that `leave()` / `back()` set.

### 4. Medium: fly-zone notices skip the session check (DjiDrone.kt:220-225)

Every other callback checks `s == session`. This one doesn't: inside it, `takeIf { s -> s.isNotBlank() }` names its
parameter `s`, which hides the session number, and there is no check before `_telemetry.update`. The FlyZoneManager is
global, not per aircraft, so a notice from an old link can land in the fresh `Telemetry()` after a switch (pack 02 test C03).

**Fix:** `setFlySafeNotificationCallback { n -> if (s != session) return@setFlySafeNotificationCallback; … takeIf { txt -> txt.isNotBlank() } }`.

### 5. Medium: landing misses two 4.18 flight modes (DjiDrone.kt:265)

`landing` is true only for `AUTO_LANDING` and `ATTI_LANDING`. 4.18 also reports `CONFIRM_LANDING` (paused about 0.3 m up,
waiting for a confirm) and `MOTOR_STOP_LANDING`. During the confirm pause, `landing` reads false, so Cancel landing is refused
(FlightSafety.kt:78 needs `t.landing`) and the screen may offer Land again.

**Fix:** `landing = mode == FlightMode.AUTO_LANDING || mode == FlightMode.ATTI_LANDING || mode == FlightMode.CONFIRM_LANDING || mode == FlightMode.MOTOR_STOP_LANDING`.
Which modes Air 2 and Mini 2 actually report during a landing is unconfirmed; check it in the first low landing.

### 6. Medium: drone state never goes stale (DjiDrone.kt:248, 269)

`stateFresh` turns true on the first flight-controller update and only goes false on disconnect. If the push updates stop
while the SDK still counts the product as connected (weak link), the screen and `FlightSafety` keep acting on old data.
`timestampMs` is set but nothing reads it, and it uses the wall clock.

**Fix:** stamp updates with `SystemClock.elapsedRealtime()` and treat state older than about 2 seconds as not fresh (in the
existing 1-second tick or where the screen reads telemetry). DJI pushes flight-controller state about 10 times a second.

### 7. Low: gimbal rotate leaves yaw and roll unset (DjiDrone.kt:349)

The stub jar can't show the builder's defaults. DJI's own sample sets `yaw(Rotation.NO_ROTATION)` and
`roll(Rotation.NO_ROTATION)` in one place (`MoveGimbalWithSpeedView`) and leaves them out in another
(`GimbalCapabilityView`). If the default were 0 rather than `NO_ROTATION`, an absolute rotate would also ask for yaw 0 and
roll 0.

**Fix:** add `.yaw(Rotation.NO_ROTATION).roll(Rotation.NO_ROTATION)` to the builder. No behaviour change if the default is
already `NO_ROTATION`.

### 8. Low: video decoder can be destroyed while DJI's thread is feeding it (DjiVideoView.kt:31, 50-54)

`onReceive` runs on DJI's thread and calls `codec?.sendDataToDecoder`; `release()` runs on the main thread and calls
`destroyCodec()`. A frame arriving during release can reach a codec that is being destroyed. Not confirmed to crash.

**Fix:** set `codec = null` first and destroy the old instance afterwards, with both sides under one small lock
(`synchronized(this)` around the send and the destroy).

### 9. Low: `session++` from two threads (DjiDrone.kt:98, 169, 189)

`leave()` runs on the main thread, `bind()` and `onDisconnected()` on DJI's thread. `@Volatile` doesn't make `++` atomic, so
two bumps at once can collapse into one.

**Fix:** `private val session = AtomicInteger()` and `incrementAndGet()` / `get()`.

### 10. Low: "video ready" is the same as "connected" (DjiDrone.kt:56)

`hasLiveVideo` returns `connected`. Pack 02 wants video readiness separate from aircraft state. There is no real video signal
today.

**Fix (optional):** mark video ready on the first `onVideoSizeChanged` or first `onReceive` in DjiVideoView, and clear it on
release.

### 11. Low: USB-plugged reconnect skips the 10-second guidance (DjiDrone.kt:164)

`reconnect()` moves the switch to RECONNECTING with `switch.back()` but doesn't start the `tick` loop that `back()` starts
(DjiDrone.kt:111), so the "still reconnecting" message never appears on that path.

**Fix:** in `reconnect()`, after `switch.back()`, call `publishHandoff()` and `main.removeCallbacks(tick); main.postDelayed(tick, 1000)`.

### 12. Note: `usb.accessory` "required" (AndroidManifest.xml:22)

The aar's manifest declares `android.hardware.usb.accessory` with `required="true"`. The app's `required="false"` is probably
overridden by the manifest merger. That only matters for Play Store filtering, not for installing the APK from Releases.
Unconfirmed; check the merged manifest if this app ever goes on the Play Store, and add `tools:replace="android:required"`.

### 13. Note: comment wording (DjiDrone.kt:219)

The comment says DJI notes FlyZoneManager isn't available on Mini 2. The 4.18 reference says "Not supported by DJI Air 2S"
and says nothing about Mini 2. Comment only.

## Can't confirm from here

- That the SDK reopens the remote after `closeAOAConnection()` in the same run (finding 1).
- That DJI Fly lets go of the remote when it goes to the background.
- The default yaw and roll of `Rotation.Builder` (finding 7).
- That the v4 simulator runs on Air 2 and Mini 2.
- That fly-safe notices fire on Air 2 and Mini 2.
- Which flight mode each drone reports while landing (finding 5).
- That the RC-N1 identifies itself with one of the four accessory models in `accessory_filter.xml` (the list is DJI's own).
- Anything that happens inside the SDK at run time, including how it registers its USB receiver on Android 14: CI never runs
  the DJI path, because the emulator is x86_64.

All of these need the bench checks in docs/FLIGHT_TESTS.md, props off, before the first flight.

## Camera settings (added 24 Dec 2026, DjiCamera.kt)

Every call below exists in `dji-sdk-provided-4.18.jar` with the signature used (checked with `javap`). Defaults and what
each drone accepts are not in the stub; the per-drone lists come from DJI's Mini 2 and Mavic Air 2 spec sheets, and a linked
drone's own answers win (getX values, Camera.getCapabilities() ranges, and "not supported" errors).

- Read and write: `get/setFlatMode`, `PhotoFileFormat`, `PhotoAspectRatio`, `PhotoBurstCount`, `PhotoAEBCount`,
  `PhotoTimeIntervalSettings(captureCount, seconds)`, `VideoResolutionAndFrameRate(ResolutionAndFrameRate)`, `Color`,
  `VideoFileCompressionStandard`, `VideoFileFormat`, `ExposureMode`, `ISO`, `ShutterSpeed`, `ExposureCompensation`,
  `WhiteBalance(preset[, colorTemperature])`, `MeteringMode`, `AELock`, `StorageLocation`, `HistogramEnabled`,
  `AntiFlickerFrequency`, `VideoStandard`.
- Push data: `setExposureSettingsCallback`, `setStorageStateCallBack`, `setHistogramCallback(short[])`, and the existing
  `SystemState` callback (flat mode, `isShootingIntervalPhoto`).
- `stopShootPhoto` ends a Timed shot series.
- Digital zoom: `isDigitalZoomSupported`, `get/setDigitalZoomFactor(float)`. Limits from DJI's spec sheets for both drones: 12 MP photo 2x, 4K 2x, 2.7K 3x, 1080p 4x; none in the Air 2's 48 MP mode. The map footprint and AR pins use the field of view divided by the zoom.

Unconfirmed until a drone answers: the custom white balance unit (the app sends Kelvin, 2000 to 10000); the interval capture
count 255 meaning "until stopped" (DJI's convention on older drones); whether the Mini 2 and Air 2 answer `getCapabilities()`
ranges, metering, anti-flicker and video standard. Left out on purpose: Panorama and Hyperlapse flat modes (the drone moves by
itself), `formatSDCard` / `formatStorage` (deletes footage).

## Digital zoom (Dec 25)
DJI's SDK 4.18 reference lists `Camera.setDigitalZoomFactor` for the Mini 2 (and Osmo X3, Phantom 4, Z3, Mavic Pro, XT2), not
the Mavic Air 2; `isDigitalZoomSupported` doesn't list the Mini 2 at all. So the app tries the drone's own zoom on the Mini 2 by
model, and on the Air 2 (and anything that refuses) it crops the live view itself. The crop zooms the view, the map footprint
and the AR pins, not the recorded file; survey records use only the drone's own zoom.
