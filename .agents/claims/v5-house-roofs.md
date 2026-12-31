agent: v5
task: planner 3D houses with real roof shapes (free: OSM roof tags + lidar)
branch: v/house-roofs
paths:
  - planner/src/core/roofs.ts
  - planner/test/roofs.test.ts
  - planner/src/core/osmObstacles.ts#L297-L342
  - planner/test/osmObstacles.test.ts
  - planner/src/flight3d/{scene,structures}.ts
  - planner/test/structures.test.ts
  - planner/src/flight3d/studio.ts#L150-L160
  - planner/electron/smoke.ts#L755-L795
  - planner/docs/RELEASE-0.12.4.md
  - planner/package.json
  - planner/package-lock.json
  - planner/docs/images/planner-3d-houses*.jpg
  - docs/images/planner-3d-houses*.jpg
started: 2026-12-31T19:12Z
heartbeat: 2026-12-31T20:06Z
ttl: 6h
pr: 243
