agent: w5
task: Q8 GUI 3: warning queue, return gauge, STOP/action feedback states (display only)
branch: w/gui-warnings
paths:
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt (warning band, return estimate/gauge values, flight column sub-labels, the two perform() result lines)
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlightGaugesUi.kt (GaugeValues + home battery card only)
  - core/src/main/kotlin/com/dronesurvey/core/CommandFeedback.kt (new), core/src/test/**/CommandFeedback*Test.kt (new)
  - app/src/main/kotlin/com/dronesurvey/app/ui/WarningsUi.kt (new)
  - app/src/main/kotlin/com/dronesurvey/app/ui/ReturnGaugeUi.kt (new)
  - core/src/main/kotlin/com/dronesurvey/core/WarningAcks.kt
  - core/src/main/kotlin/com/dronesurvey/core/WarningQueue.kt (new), core/src/main/kotlin/com/dronesurvey/core/ReturnGauge.kt (new)
  - app/src/androidTest/**/Warning*Test.kt, core/src/test/**/Warning*Test.kt, ReturnGauge*Test.kt (new)
  - docs/WARNINGS.md (new)
  - docs/images/phone-return-strip.jpg (new)
started: 2027-01-01T06:13Z
heartbeat: 2027-01-01T07:10Z
ttl: 6h
pr: 271
