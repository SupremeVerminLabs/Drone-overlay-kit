agent: w5
task: Q8 GUI 3: warning queue, return gauge, STOP/action feedback states (display only)
branch: w/gui-warnings
paths:
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt (warning band and return estimate regions only)
  - app/src/main/kotlin/com/dronesurvey/app/ui/WarningsUi.kt (new)
  - app/src/main/kotlin/com/dronesurvey/app/ui/ReturnGaugeUi.kt (new)
  - core/src/main/kotlin/com/dronesurvey/core/WarningAcks.kt
  - core/src/main/kotlin/com/dronesurvey/core/WarningQueue.kt (new), core/src/main/kotlin/com/dronesurvey/core/ReturnGauge.kt (new)
  - app/src/androidTest/**/Warning*Test.kt, core/src/test/**/Warning*Test.kt, ReturnGauge*Test.kt (new)
  - docs/WARNINGS.md (new)
started: 2027-01-01T06:13Z
heartbeat: 2027-01-01T06:13Z
ttl: 6h
pr:
