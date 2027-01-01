agent: w2
task: "audit: docs and comments match what the guard allows" (comments and docs only, no behaviour change)
branch: w/guard-docs
paths:
  - core/src/main/kotlin/com/dronesurvey/core/LineSupervisor.kt
  - core/src/main/kotlin/com/dronesurvey/core/RetracePath.kt
  - core/src/main/kotlin/com/dronesurvey/core/CoPilot.kt
  - core/src/main/kotlin/com/dronesurvey/core/ScreenSticks.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/RetraceUi.kt
  - docs/DRONELINK_PARITY.md
  - docs/MISSION_FORMAT.md
  - planner/docs/MISSION_FORMAT.md
  - planner/docs/CLOSEUP_ROUTE.md
  - planner/docs/INTERCHANGE.md
  - planner/src/core/types.ts#L190-L200
  - planner/src/core/split.ts#L130-L140
started: 2027-01-01T02:30Z
heartbeat: 2027-01-01T02:33Z
ttl: 4h
pr: 255
