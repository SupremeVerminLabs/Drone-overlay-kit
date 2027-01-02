agent: w9
task: Q24 rest + Q23 PR 1: one startup state (core) shared by all screens, persistent start diagnostic and timeline, hold control that survives recomposition/multitouch, mocked-SDK and fast-telemetry tests
branch: w/start-diagnostic
paths:
  - core/src/main/kotlin/com/dronesurvey/core/MissionStartup.kt (new), core/src/main/kotlin/com/dronesurvey/core/StartTimeline.kt (new)
  - app/src/main/kotlin/com/dronesurvey/app/fork/QuickStart.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/mission/QuickStartUi.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/StartDiagnosticUi.kt (new)
  - app/src/main/kotlin/com/dronesurvey/app/ui/Components.kt (hold control only)
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt (Start mission card and its onStart only)
  - core/src/test/**/MissionStartup*Test.kt, StartTimeline*Test.kt, app/src/androidTest/**/StartDiagnostic*Test.kt, StartHold*Test.kt
  - docs/START_DIAGNOSTIC.md (new)
started: 2027-01-02T19:19Z
heartbeat: 2027-01-02T19:42Z
ttl: 8h
pr: 303
