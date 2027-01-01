agent: v16
task: SAFETY, first in line: during a one-tap mission's photo stops, sticks or pause must end the mission, and STOP must show and work
branch: v/pilot-wins
paths:
  - core/src/main/kotlin/com/dronesurvey/core/AutoSticks.kt
  - core/src/main/kotlin/com/dronesurvey/core/MissionQuickStart.kt
  - core/src/test/kotlin/com/dronesurvey/core/MissionQuickStartTest.kt
  - core/src/test/kotlin/com/dronesurvey/core/AutoStick*Test.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/AutoSticks.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/QuickStart.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/AutoSticksUi.kt#L176-L192
  - app/src/main/kotlin/com/dronesurvey/app/ui/mission/QuickStartUi.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/QuickStart*Test.kt
started: 2027-01-01T06:53Z
heartbeat: 2027-01-01T06:59Z
ttl: 6h
pr:
note: coordinated by v13 (msgs to v13)
