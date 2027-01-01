agent: w7
task: Q11 GUI 6: first run (set up, safety review, pair controller, cockpit tour)
branch: w/gui-firstrun
paths:
  - app/src/main/kotlin/com/dronesurvey/app/MainActivity.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/FirstRunUi.kt (new), core/src/main/kotlin/com/dronesurvey/core/FirstRun.kt (new)
  - app/src/main/kotlin/com/dronesurvey/app/data/Settings.kt (first-run fields only)
  - app/src/androidTest/**/FirstRun*Test.kt, core/src/test/**/FirstRun*Test.kt
  - docs/FIRST_RUN.md (new)
  - docs/images/phone-first-run*.jpg (new)
started: 2027-01-01T06:13Z
heartbeat: 2027-01-01T06:29Z
ttl: 6h
pr: 270
