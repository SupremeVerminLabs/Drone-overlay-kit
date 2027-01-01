agent: v15
task: Q-P2 one-battery mislabel, then Q-P3 realistic speed and climb limits (planning only)
branch: v/split-timing
paths:
  - planner/src/core/split.ts
  - planner/src/core/estimate.ts
  - planner/src/core/simulate.ts
  - planner/src/core/legTiming.ts
  - planner/src/core/missionFile.ts
  - planner/src/ui/missionExtras.ts
  - planner/src/ui/compute.ts
  - planner/src/ui/summary.ts
  - planner/test/{split,estimate,simulate,legTiming,missionFile}.test.ts
  - planner/test/fixtures/test-pattern-synthetic.dsmission
  - planner/docs/fixtures/test-pattern-synthetic.dsmission
  - planner/docs/INTERCHANGE.md#L20-L34
  - planner/src/ui/playback.ts#L68-L78
  - core/src/main/kotlin/com/dronesurvey/core/LegTiming.kt
  - core/src/test/kotlin/com/dronesurvey/core/LegTimingTest.kt
started: 2027-01-01T05:40Z
heartbeat: 2027-01-01T06:08Z
ttl: 8h
pr: 262 (259 merged)
note: coordinated by v13 (msgs to v13)
