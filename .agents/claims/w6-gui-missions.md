agent: w6
task: Q9 GUI 4: missions, battery swap walkthrough and resume from photo
branch: w/gui-missions
paths:
  - app/src/main/kotlin/com/dronesurvey/app/ui/mission/MissionsSheet.kt, app/src/main/kotlin/com/dronesurvey/app/ui/mission/ReviewSheet.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/mission/SwapUi.kt (new), app/src/main/kotlin/com/dronesurvey/app/ui/mission/MissionReviewUi.kt (new)
  - core/src/main/kotlin/com/dronesurvey/core/MissionResume.kt
  - app/src/androidTest/**/Swap*Test.kt, core/src/test/**/MissionResume*Test.kt
  - docs/MISSIONS_GUI.md (new)
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt (the MissionsSheet call only: one line `telemetry = t,`; w5 released it, msgs/20270101T0739Z-w5-w6.md)
started: 2027-01-01T06:13Z
heartbeat: 2027-01-01T11:26Z
ttl: 6h
pr: 273
