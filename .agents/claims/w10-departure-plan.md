agent: w10
task: Q23 PR 3: departure-specific approach planning (in simulation first, real-aircraft behaviour unchanged until Vermin approves)
branch: w/departure-plan
paths:
  - core/src/main/kotlin/com/dronesurvey/core/MissionQuickStart.kt (approach, transitHeightM)
  - core/src/main/kotlin/com/dronesurvey/core/DeparturePlan.kt (new)
  - core/src/test/**/DeparturePlan*Test.kt, MissionQuickStart*Test.kt
  - docs/DEPARTURE_PLAN.md (new)
started: 2027-01-02T19:19Z
heartbeat: 2027-01-02T19:36Z
ttl: 8h
pr: 302
