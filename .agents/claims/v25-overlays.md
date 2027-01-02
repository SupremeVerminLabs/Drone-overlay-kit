agent: v25
task: Q19 overlays that stay readable (worker of v21)
branch: v/cockpit-overlays
paths:
  - core/src/main/kotlin/com/dronesurvey/core/{Overlays,RadioHistory,AirTraffic,Traffic,RemoteId,ArPins,Airspace,FlightTrack}.kt
  - core/src/test/kotlin/com/dronesurvey/core/{Overlays,RadioHistory,AirTraffic}Test.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/{OverlaysUi,ArOverlay,WoodlandDash}.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/ArLayersPanel.kt    # also on v21's claim: v21 gave it to Q19, on this branch only
  - app/src/main/kotlin/com/dronesurvey/app/ui/MapPanel.kt         # same
  - app/src/main/kotlin/com/dronesurvey/app/ui/Panels.kt#L357-L510
  - app/src/main/kotlin/com/dronesurvey/app/ui/PreflightPanels.kt#L126-L156
  - app/src/main/kotlin/com/dronesurvey/app/data/{Settings,FlightTracks}.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/OverlaySwitchesTest.kt
started: 2027-01-02T04:10Z
heartbeat: 2027-01-02T04:10Z
ttl: 8h
pr:
