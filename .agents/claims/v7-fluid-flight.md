agent: v7
task: fluid flight (PR 239) + next: Smooth/Normal/Sport, fluid legs, real time estimates (branch drone/flight-feel)
branch: drone/flight-feel (239 merged 22:12Z as 37c1ff8)
paths:
  - core/src/main/kotlin/com/dronesurvey/core/RouteRun.kt
  - core/src/test/kotlin/com/dronesurvey/core/RouteRunTest.kt
  - core/src/main/kotlin/com/dronesurvey/core/AutoSticks.kt
  - app/src/main/kotlin/com/dronesurvey/app/AppState.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/AutoSticks.kt
  - planner/src/core/{estimate,missionFile,simulate,split,wpml}.ts
  - planner/test/simulate.test.ts
  - planner/docs/RELEASE-0.12.5.md
  - docs/images/fluid-*.jpg
  - app/src/main/kotlin/com/dronesurvey/app/ui/mission/RouteUi.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/AutoSticksUi.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/FluidRunAppTest.kt
  - planner/electron/smoke.ts#L355-L375
  - .github/workflows/planner.yml#L69
  - core/src/main/kotlin/com/dronesurvey/core/{LegSupervisor,AutoSpeed,Mission,MissionExtras}.kt
  - core/src/test/kotlin/com/dronesurvey/core/{LegSupervisor,AutoSpeed,Mission}Test.kt
  - app/src/main/kotlin/com/dronesurvey/app/data/Settings.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt#L1465-L1480
  - app/src/androidTest/kotlin/com/dronesurvey/app/TopSpeedAppTest.kt
  - docs/AUTO_STICKS.md
  - planner/test/{estimate,split}.test.ts
  - planner/docs/RELEASE-0.12.6.md
  - planner/package{,-lock}.json
  - README.md#L118-L130
started: 2026-12-31T19:10Z
heartbeat: 2026-12-31T22:15Z
ttl: 6h
pr: 245
