agent: v21
task: Astra's flight redesign kit (Vermin, Jan 1): first slice. Photo flash stays inside the video, Going offline can't cover the flight controls in the air, menu in nine groups
branch: v/flight-redesign-1
paths:
  - app/src/main/kotlin/com/dronesurvey/app/fork/QuickStart.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/QuickStartDemoTest.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/AirWarningsAppTest.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt#L760-L840
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt#L1340-L1500
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt#L1700-L1740
  - app/src/main/kotlin/com/dronesurvey/app/ui/Panels.kt#L128-L290
  - app/src/androidTest/kotlin/com/dronesurvey/app/DemoAppTestBase.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/GoingOfflineTest.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/MenuGroupsTest.kt
started: 2027-01-01T19:05Z
heartbeat: 2027-01-01T21:15Z
ttl: 10h
pr: 285
note: v21 was v20 (that id was taken). One menu line changes in each test that opens the menu, and "Menu › X" wording in hints and docs; no claim on those files, I merge main in and redo them last. FullSurveyUi.kt and FullSurveyAppTest.kt wording waits for PR 282
