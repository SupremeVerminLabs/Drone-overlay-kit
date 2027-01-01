agent: v10
task: Full survey mode fewer pages at large text; carries PR 276's keyboard change (Vermin, Jan 1 18:39Z: "Push that work, ill fix it later in another chat")
branch: v/survey-pairs
paths:
  - app/src/main/kotlin/com/dronesurvey/app/ui/FullSurveyUi.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/OfflinePanel.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/Components.kt      # 276's change carried as is
  - app/src/androidTest/kotlin/com/dronesurvey/app/KeyboardPanelsTest.kt   # 276's
  - app/src/androidTest/kotlin/com/dronesurvey/app/FullSurveyAppTest.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/FlyScreen.kt#L322-L332   # 276's one line
started: 2027-01-01T18:45Z
heartbeat: 2027-01-01T18:45Z
ttl: 4h
pr: 282
note: overlaps v19-keyboard-panels (PR 276) by Vermin's decision; 276's commits ride in this PR unchanged
