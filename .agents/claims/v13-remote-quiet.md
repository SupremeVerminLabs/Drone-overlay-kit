agent: v13
task: SAFETY + Q24's cause: the Air 2 remote reports sticks only when they move (Vermin measured 90 s, Jan 2 10:08), so the silence rules block every hands-off start. Takes this part of Q24 over from w1.
branch: v/remote-quiet
paths:
  - core/src/main/kotlin/com/dronesurvey/core/AutoSticks.kt
  - core/src/main/kotlin/com/dronesurvey/core/MissionQuickStart.kt
  - core/src/test/kotlin/com/dronesurvey/core/AutoStick*Test.kt
  - core/src/test/kotlin/com/dronesurvey/core/MissionQuickStartTest.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/AutoSticks.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/AutoSticksUi.kt
  - app/src/main/kotlin/com/dronesurvey/app/drone/DjiSticks.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/mission/QuickStartUi.kt
  - docs/AUTO_STICKS.md
started: 2027-01-02T18:09Z
heartbeat: 2027-01-02T18:09Z
ttl: 12h
pr:
