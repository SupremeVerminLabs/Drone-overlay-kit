agent: v1
task: drop the 16 ft automated-flight floor (Vermin's call)
branch: sticks/no-floor
paths:
  - core/src/main/kotlin/com/dronesurvey/core/{AutoSticks,CoPilot,Companion,FieldMission,LegSupervisor,LineSupervisor,Mission,RetracePath,TakeoffShift}.kt
  - core/src/test/kotlin/com/dronesurvey/core/{AutoSticks,CoPilot,DronelinkFeatures,LineSupervisor,Mission,RemoteSticks,ScreenSticks,TakeoffShift}Test.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/MissionUi.kt
  - docs/AUTO_STICKS.md
started: 2026-12-31T18:20Z
heartbeat: 2026-12-31T18:40Z
ttl: 12h
pr: 236
