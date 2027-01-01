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
  - planner/src/flight3d/studio.ts
  - planner/src/flight3d/studio.css
  - .github/workflows/planner.yml#L69
  - planner/src/ui/panel.ts
  - planner/src/ui/styles.css
  - planner/src/main.ts#L328-L334
  - planner/electron/smoke.ts
  - planner/package.json
  - planner/docs/RELEASE-0.12.9.md
started: 2027-01-01T00:25Z
heartbeat: 2027-01-01T05:47Z
ttl: 4h
pr: 250 (251 merged)
