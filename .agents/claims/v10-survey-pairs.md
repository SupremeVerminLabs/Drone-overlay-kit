agent: v10
task: Full survey mode fewer pages at large text (Vermin, Jan 1 18:39Z: "Push that work, ill fix it later in another chat")
branch: v/survey-pairs
paths:
  - app/src/main/kotlin/com/dronesurvey/app/ui/FullSurveyUi.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/OfflinePanel.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/FullSurveyAppTest.kt
started: 2027-01-01T18:45Z
heartbeat: 2027-01-01T18:45Z
ttl: 4h
pr: 282
note: overlaps v19-keyboard-panels on FullSurveyUi.kt only, by Vermin's decision; 276 no longer carried (its KeyboardPanelsTest fails)
