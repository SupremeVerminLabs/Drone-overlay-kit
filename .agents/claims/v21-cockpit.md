agent: v21
task: Android cockpit redesign, first PR of Vermin's Astra brief (camera and survey views, narrow menu drawer, fixed stop slot, colours). NOT to be merged from the brief: PR for review
branch: v/cockpit-1
paths:
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt#L1-L321
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt#L333-L2100
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlightShell.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/Cockpit*.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlightGaugesUi.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/ReturnGaugeUi.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/Theme.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/Panels.kt#L128-L330
  - app/src/androidTest/kotlin/com/dronesurvey/app/DemoAppTestBase.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/MenuGroupsTest.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/Cockpit*Test.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/Pack0*Test.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/ScreenFitTest.kt
  - docs/COCKPIT.md
started: 2027-01-02T00:54Z
heartbeat: 2027-01-02T00:54Z
ttl: 12h
pr:
note: other tests that tap the top bar's Missions or DJI Fly, the view switch, tilt keys or zoom strip get one-line changes; Components.kt stays v19's. Flight logic, holds, sticks, companion, SDK, planner and warning rules are not touched
