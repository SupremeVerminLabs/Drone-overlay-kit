agent: v10
task: every menu panel fits one phone screen with no scrolling (Vermin, Jan 1: "no reason I should have to scroll up and down just to see a single module")
branch: v/panels-fit
paths:
  - app/src/main/kotlin/com/dronesurvey/app/ui/Components.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/Panels.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/FullSurveyUi.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/MeasureUi.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/OfflinePanel.kt
  - app/src/main/kotlin/com/dronesurvey/app/ui/mission/MissionKit.kt
  - app/src/main/kotlin/com/dronesurvey/app/fork/AutoSticksUi.kt#L210-L245
  - app/src/main/kotlin/com/dronesurvey/app/ui/SurveyPanel.kt#L260-L264
  - app/src/androidTest/kotlin/com/dronesurvey/app/DemoAppTestBase.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/ScreenFitTest.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/Air2PhoneSweepTest.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/{ScreenSticksDemoTest,ScreenSticksLargeFontTest,AutoSticksDemoTest,MissionDemoTest,FieldMissionDemoTest,FullSurveyAppTest}.kt
  - docs/images/phone-panels-fit*.jpg
started: 2027-01-01T00:25Z
heartbeat: 2027-01-01T05:47Z
ttl: 4h
pr: 250 (251 merged)
note: planner lines removed by v13 at 06:00Z. Vermin says this chat looks closed; that work merged in PR 251 and the branch has no planner changes. App files stay held by PR 250.
