agent: v3
task: drone picker sets plan limits; planner speed cap 15 m/s
branch: drone/picker-limits
paths:
  - planner/src/core/{camera,generate,types,warnings}.ts
  - planner/src/ui/{panel,state}.ts
  - planner/src/main.ts
  - planner/index.html
  - planner/package.json
  - planner/package-lock.json
  - planner/docs/**
  - planner/test/**
  - core/src/main/kotlin/com/dronesurvey/core/{DroneSpecs,FieldMission,FlightSafety,LegSupervisor,Mission,Scan}.kt
  - core/src/test/kotlin/com/dronesurvey/core/{AutoSpeed,FieldMission,Mission}Test.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/{FieldMissionFeatures,FieldMissionUi}.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/mission/FieldBuilderSheet.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/FieldMissionDemoTest.kt
  - docs/{AUTO_STICKS,MISSION_FORMAT}.md
started: 2026-12-31T18:30Z
heartbeat: 2026-12-31T18:40Z
ttl: 12h
pr: 238
next: fluid flight through spots (LegSupervisor/AutoSticks) on the same lane
