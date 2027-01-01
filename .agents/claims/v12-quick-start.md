agent: v12
task: one-tap mission start like a QuickShot (Vermin, Jan 1: "hitting start from a safe altitude should just make it start heading to the start of the mission from wherever it is")
branch: v/quick-start
paths:
  - core/src/main/kotlin/com/dronesurvey/core/MissionQuickStart.kt
  - core/src/test/kotlin/com/dronesurvey/core/MissionQuickStartTest.kt
  - core/src/main/kotlin/com/dronesurvey/core/AutoSticks.kt
  - core/src/main/kotlin/com/dronesurvey/core/LegSupervisor.kt
  - core/src/main/kotlin/com/dronesurvey/core/RouteRun.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/AutoSticks.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/QuickStart.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/MissionFeatures.kt
  - app/src/main/kotlin/com/dronesurvey/app/AppState.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/mission/QuickStartUi.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/mission/MissionsSheet.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/mission/RouteUi.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/QuickStartDemoTest.kt
  - docs/AUTO_STICKS.md
  - docs/images/quick-start*.jpg
started: 2027-01-01T02:05Z
heartbeat: 2027-01-01T02:45Z
ttl: 6h
pr: 253
