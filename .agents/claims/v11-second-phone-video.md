agent: v11
task: second phone live video reliable (Vermin, Jan 1: "2nd phone isnt showing stream. That needs to be more robust")
branch: v/second-phone-video
paths:
  - core/src/main/kotlin/com/dronesurvey/core/Companion.kt#L636-L780
  - core/src/test/kotlin/com/dronesurvey/core/CompanionTest.kt
  - app/src/main/kotlin/com/dronesurvey/app/companion/LiveTap.kt
  - app/src/main/kotlin/com/dronesurvey/app/companion/LiveDecoder.kt
  - app/src/main/kotlin/com/dronesurvey/app/companion/CompanionHost.kt
  - app/src/main/kotlin/com/dronesurvey/app/companion/CompanionClient.kt
  - app/src/main/kotlin/com/dronesurvey/app/companion/CompanionScreen.kt
  - app/src/main/kotlin/com/dronesurvey/app/companion/SecondPhoneParts.kt
  - app/src/androidTest/kotlin/com/dronesurvey/app/SecondPhoneVideoDemoTest.kt
  - docs/COMPANION.md
  - docs/images/second-phone-video*.jpg
started: 2027-01-01T01:50Z
heartbeat: 2027-01-01T02:20Z
ttl: 4h
pr: 252
