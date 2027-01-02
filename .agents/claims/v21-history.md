agent: v21
task: Q22 each aircraft's own history, merging on green
branch: v/aircraft-history
paths:
  - core/src/main/kotlin/com/dronesurvey/core/AircraftHistory.kt    # new
  - core/src/main/kotlin/com/dronesurvey/core/FlightLog.kt
  - core/src/main/kotlin/com/dronesurvey/core/Telemetry.kt    # one field
  - app/src/main/kotlin/com/dronesurvey/app/ui/AircraftHistoryUi.kt    # new
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlightLogPanel.kt
  - app/src/main/kotlin/com/dronesurvey/app/drone/DjiDrone.kt    # firmware line in the battery callback
  - docs/AIRCRAFT_HISTORY.md
  - app/src/main/kotlin/com/dronesurvey/app/companion/CompanionUi.kt    # one line
  - app/src/androidTest/kotlin/com/dronesurvey/app/GuestHomeTest.kt
started: 2027-01-02T16:14Z
heartbeat: 2027-01-02T17:55Z
ttl: 12h
pr: 298
