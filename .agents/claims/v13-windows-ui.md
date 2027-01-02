agent: v13
task: Windows planner look (Vermin's 2027-01-01 handoff): one visual PR for Vermin's review, NOT to be merged by an agent
branch: v/windows-ui
paths:
  - planner/index.html
  - planner/src/ui/styles.css
  - planner/src/ui/mapStyle.ts
  - planner/src/ui/profile.ts
  - planner/src/ui/missionExtras.ts
  - planner/src/ui/flights.ts
  - planner/src/ui/flights.css
  - planner/src/ui/sendPhone.css
  - planner/src/ui/review.css
  - planner/src/ui/modes.css
  - planner/src/ui/summary.ts
  - planner/src/ui/models/models.css
  - planner/src/flight3d/studio.css
  - planner/src/flight3d/studio.ts (colours only)
  - planner/src/flight3d/scene.ts (colours only)
  - planner/src/flight3d/reviewProfile.ts (colours only)
  - planner/src/ui/surface.css
  - planner/src/ui/powerLines.css
  - planner/src/ui/models/workspace.ts#L305-L315
  - planner/src/main.ts#L240-L246, #L318-L330 and one line after the btn-send line
  - planner/test/windowsUi.test.ts
  - docs/images/planner-*.jpg (only pictures this PR retakes)
started: 2027-01-02T01:15Z
heartbeat: 2027-01-02T01:45Z
ttl: 12h
pr: 289
note: looks only, no core, IPC, format or transfer change; the phone redesign is v21 to v24's
