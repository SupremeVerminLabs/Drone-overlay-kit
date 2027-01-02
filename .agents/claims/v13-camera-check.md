agent: v13
task: the planner's camera check flight drops the plan's no-fly zones, trees and measured heights
branch: v/camera-check-zones
paths:
  - planner/src/core/cameraCheckFlight.ts
  - planner/src/core/surface.ts#L540-L590
  - planner/src/main.ts#L418-L450
  - planner/test/cameraCheck*.test.ts
started: 2027-01-02T01:15Z
heartbeat: 2027-01-02T01:15Z
ttl: 12h
pr: 287
