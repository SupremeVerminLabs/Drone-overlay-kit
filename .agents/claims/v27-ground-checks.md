agent: v27
task: Q21 ground checks, replay, pilot-flown note, results and privacy (worker of v21; v21 merges)
branch: v/cockpit-ground-checks
paths:
  - core/src/main/kotlin/com/dronesurvey/core/GroundCheck.kt
  - core/src/main/kotlin/com/dronesurvey/core/CheckTrace.kt
  - core/src/main/kotlin/com/dronesurvey/core/CheckSession.kt
  - core/src/test/kotlin/com/dronesurvey/core/GroundCheckTest.kt
  - core/src/test/kotlin/com/dronesurvey/core/CheckTraceTest.kt
  - core/src/test/kotlin/com/dronesurvey/core/CheckSessionTest.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlightCheckUi.kt
  - app/src/main/kotlin/com/dronesurvey/app/data/FlightCheckStore.kt
  - app/src/main/kotlin/com/dronesurvey/app/AppState.kt    # two fields, two one-line notes
  - app/src/main/kotlin/com/dronesurvey/app/video/DjiVideoView.kt    # frame times only
  - app/src/main/kotlin/com/dronesurvey/app/ui/PreflightPanels.kt#L159-L215    # a link row
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlightLogPanel.kt    # a link button
  - app/src/androidTest/kotlin/com/dronesurvey/app/FlightCheckAppTest.kt
  - docs/FLIGHT_CHECK.md
started: 2027-01-02T03:57Z
heartbeat: 2027-01-02T03:57Z
ttl: 12h
pr:
note: nothing here sends anything to a drone. FlyScreen.kt and Panels.kt lines go to v21 in the report.
