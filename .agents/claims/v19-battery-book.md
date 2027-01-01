agent: v19
task: Q10 / Q-P8 step 1, battery book (name, flag, retire a pack) with a checklist row
branch: v/records-first-run
paths:
  - core/src/main/kotlin/com/dronesurvey/core/BatteryBook.kt
  - core/src/test/kotlin/com/dronesurvey/core/BatteryBookTest.kt
  - core/src/main/kotlin/com/dronesurvey/core/Preflight.kt
  - app/src/main/kotlin/com/dronesurvey/app/data/FlightLog.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/BatteryBookUi.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlightLogPanel.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/PreflightPanels.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/BatteryBookAppTest.kt    # FLIGHT regex: full emulator suite
  - docs/PREFLIGHT.md
  - docs/images/phone-battery-book.jpg
  - docs/FLIGHT_TESTS.md (added rows only)
  - README.md (one feature line)
started: 2027-01-01T05:52Z
heartbeat: 2027-01-01T06:09Z
ttl: 8h
pr: 264
note: coordinated by v13 (msgs to v13)
