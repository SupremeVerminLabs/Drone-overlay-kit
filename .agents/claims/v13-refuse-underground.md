agent: v13
task: SAFETY: automated flight refuses a mission route that goes into the ground (Vermin, Jan 2 08:08)
branch: v/refuse-underground
paths:
  - core/src/main/kotlin/com/dronesurvey/core/RouteGround.kt    # new
  - core/src/test/kotlin/com/dronesurvey/core/RouteGroundTest.kt    # new
  - app/src/main/kotlin/com/dronesurvey/app/fork/MissionFeatures.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/QuickStart.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/MissionUi.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/mission/MissionsSheet.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/RouteGroundAppTest.kt    # new
started: 2027-01-02T16:10Z
heartbeat: 2027-01-02T16:10Z
ttl: 12h
pr:
