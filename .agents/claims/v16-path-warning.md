agent: v16
task: a second phone's path keeps its failed path checks as warnings in the mission review (display only)
branch: v/path-warning
paths:
  - app/src/main/kotlin/com/dronesurvey/app/companion/CompanionHost.kt#L815-L850
  - core/src/main/kotlin/com/dronesurvey/core/Companion.kt#L440-L640
  - core/src/main/kotlin/com/dronesurvey/core/Mission.kt
  - core/src/test/kotlin/com/dronesurvey/core/Companion*Test.kt
  - core/src/test/kotlin/com/dronesurvey/core/Mission*Test.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/Companion*Test.kt
  - docs/COMPANION_PACK08.md#L26-L34
  - docs/COMPANION.md#L230-L262
  - docs/MISSION_FORMAT.md
  - planner/docs/MISSION_FORMAT.md
started: 2027-01-01T06:27Z
heartbeat: 2027-01-02T01:15Z
ttl: 12h
pr: 275
note: coordinated by v13 (msgs to v13)
