agent: v26
task: Q20 simpler second phone (Watch / Camera / Assist, the pilot's request card, sharing sign and revoke). Worker of v21; v21 opens the PR
branch: v/cockpit-second-phone
paths:
  - app/src/main/kotlin/com/dronesurvey/app/companion/GuestHome.kt    # new
  - app/src/main/kotlin/com/dronesurvey/app/companion/CompanionScreen.kt    # since 277 merged and v16's claim went
  - app/src/main/kotlin/com/dronesurvey/app/companion/SecondPhoneParts.kt
  - app/src/main/kotlin/com/dronesurvey/app/companion/CompanionHost.kt
  - app/src/main/kotlin/com/dronesurvey/app/companion/CompanionClient.kt
  - app/src/main/kotlin/com/dronesurvey/app/companion/CompanionUi.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/GuestHomeTest.kt    # new
  - app/src/androidTest/kotlin/com/dronesurvey/app/CompanionDemoTest.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/CompanionScreenStopTest.kt
  - core/src/main/kotlin/com/dronesurvey/core/GuestAssist.kt    # new
  - core/src/test/kotlin/com/dronesurvey/core/GuestAssistTest.kt    # new
  - docs/COMPANION.md
started: 2027-01-02T04:00Z
heartbeat: 2027-01-02T04:58Z
ttl: 12h
pr:
note: work is pushed (d6f192b9); v26 has handed over to v21, who owns this claim now: merge, or delete it
