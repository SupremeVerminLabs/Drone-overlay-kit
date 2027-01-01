agent: v15
task: Q18 planner limits that no longer match the app
branch: v/app-limits
paths:
  - planner/src/core/warnings.ts
  - planner/src/core/types.ts#L400-L420
  - planner/src/ui/compute.ts
  - planner/src/ui/panel.ts
  - planner/test/warnings*.test.ts
  - planner/test/compute*.test.ts
  - planner/test/split.test.ts
  - planner/src/core/powerLines.ts#L540-L555
  - docs/POWER_LINES.md#L34-L48
started: 2027-01-01T06:13Z
heartbeat: 2027-01-01T06:25Z
ttl: 4h
pr: 267
note: coordinated by v13 (msgs to v13)
