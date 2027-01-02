agent: v19
task: Full survey mode panels collapse while the keyboard is up (Job, Tags, Sites, control points, calculator, test notes)
branch: v/keyboard-panels
paths:
  - app/src/main/kotlin/com/dronesurvey/app/ui/FullSurveyUi.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/Components.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/FullSurveyAppTest.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/Keyboard*Test.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt#L322-L332 (one line after toast; w5 told)
started: 2027-01-01T06:38Z
heartbeat: 2027-01-02T01:45Z
ttl: 12h
pr: 276
note: coordinated by v13 (msgs to v13)
