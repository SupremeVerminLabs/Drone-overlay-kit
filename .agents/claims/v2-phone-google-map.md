agent: v2
task: phone app Google satellite map with the pilot's own key (Vermin: "Add to phone")
branch: maps/phone-google
paths:
  - core/src/main/kotlin/com/dronesurvey/core/MapLayers.kt
  - core/src/test/kotlin/com/dronesurvey/core/GoogleTilesTest.kt
  - app/src/main/kotlin/com/dronesurvey/app/data/Settings.kt#L10-L22
  - app/src/main/kotlin/com/dronesurvey/app/data/Settings.kt#L135-L145
  - app/src/main/kotlin/com/dronesurvey/app/data/Settings.kt#L180-L185
  - app/src/main/kotlin/com/dronesurvey/app/ui/MapPanel.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/Panels.kt#L292-L330
  - app/src/androidTest/kotlin/com/dronesurvey/app/GoogleMapAppTest.kt
  - docs/images/phone-google-map-key.jpg
started: 2027-01-01T18:45Z
heartbeat: 2027-01-01T18:50Z
ttl: 6h
pr: 283
