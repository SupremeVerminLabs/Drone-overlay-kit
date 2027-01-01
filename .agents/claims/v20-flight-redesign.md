agent: v20
task: Astra's flight redesign kit (Vermin, Jan 1): first slice. Photo flash stays inside the video, Going offline can't cover the flight controls in the air, menu in nine groups
branch: v/flight-redesign-1
paths:
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt#L760-L840
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt#L1340-L1500
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt#L1700-L1740
  - app/src/main/kotlin/com/dronesurvey/app/ui/Panels.kt#L128-L290
  - app/src/androidTest/kotlin/com/dronesurvey/app/DemoAppTestBase.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/GoingOfflineTest.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/MenuGroupsTest.kt
started: 2027-01-01T19:05Z
heartbeat: 2027-01-01T19:05Z
ttl: 10h
pr:
note: the menu's groups change, so the one line that opens a group changes in every test that uses the menu; done by script at the end, on top of whatever is merged by then
