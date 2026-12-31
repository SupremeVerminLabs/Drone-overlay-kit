agent: v3
task: drone picker sets plan limits (PR 238); fluid flight through planner missions (PR 239, on top of 238)
branch: drone/picker-limits, drone/fluid-route
paths:
  - planner/src/core/{camera,generate,types,warnings,estimate,simulate,split,wpml,missionFile}.ts
  - planner/src/ui/{panel,state}.ts
  - planner/src/main.ts#L590-L610
  - planner/index.html#L78-L90
  - planner/package.json
  - planner/package-lock.json
  - planner/docs/{RELEASE-0.12.1,RELEASE-0.12.2,INTERCHANGE,INTEROP,MISSION_FORMAT}.md
  - planner/test/{droneLimits,ui-state,litchi,wpml,batch,generate,warnings,djiFly,flight3d,simulate}.test.ts
  - core/src/main/kotlin/com/dronesurvey/core/{DroneSpecs,FieldMission,FlightSafety,LegSupervisor,Mission,Scan,RouteRun,AutoSticks}.kt
  - core/src/test/kotlin/com/dronesurvey/core/{AutoSpeed,FieldMission,Mission,RouteRun}Test.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/{FieldMissionFeatures,FieldMissionUi,AutoSticks}.kt
  - app/src/main/kotlin/com/dronesurvey/app/AppState.kt#L168-L180
  - app/src/main/kotlin/com/dronesurvey/app/ui/mission/FieldBuilderSheet.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/FieldMissionDemoTest.kt
  - docs/{AUTO_STICKS,MISSION_FORMAT}.md
started: 2026-12-31T18:30Z
heartbeat: 2026-12-31T18:50Z
ttl: 12h
pr: 238, 239
