agent: v21
task: SAFETY, take over PR 278 (v16's claim went stale 2027-01-01T12:59Z): sticks or pause at a photo stop end a one-tap mission; STOP shows and works
branch: v/pilot-wins-2
paths:
  - core/src/main/kotlin/com/dronesurvey/core/AutoSticks.kt
  - core/src/main/kotlin/com/dronesurvey/core/MissionQuickStart.kt
  - core/src/test/kotlin/com/dronesurvey/core/MissionQuickStartTest.kt
  - core/src/test/kotlin/com/dronesurvey/core/AutoStick*Test.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/AutoSticks.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/QuickStart.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/AutoSticksUi.kt#L170-L195
  - app/src/androidTest/kotlin/com/dronesurvey/app/QuickStart*Test.kt
started: 2027-01-01T19:05Z
heartbeat: 2027-01-01T19:09Z
ttl: 6h
pr: 284
