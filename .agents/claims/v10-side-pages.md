agent: v10
task: every panel fits: planner main side panel at 1366x768 (pages, no scroll), studio sections back to 0 px over; app Going offline and Sensor check fewer pages at large text
branch: v/side-pages
paths:
  - planner/src/ui/styles.css
  - planner/src/ui/sidePages.ts        # new
  - planner/src/main.ts#L300-L335      # setTab + doc title
  - planner/src/main.ts#L885-L895      # zones scrollIntoView
  - planner/src/ui/panel.ts#L155-L165  # render keeps page
  - planner/index.html#L108-L135
  - planner/src/flight3d/studio.css
  - planner/electron/smoke.ts
  - .github/workflows/planner.yml
  - planner/package.json
  - planner/package-lock.json
  - planner/docs/RELEASE-0.13.1.md     # new
  - app/src/main/kotlin/com/dronesurvey/app/ui/OfflinePanel.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/SensorCheckUi.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/SensorCheckAppTest.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/GoingOfflineTest.kt
started: 2027-01-01T10:20Z
heartbeat: 2027-01-01T11:05Z
ttl: 6h
pr: 279, 280
note: Full survey page count waits on v19's PR 276 (holds FullSurveyUi.kt, Components.kt)
