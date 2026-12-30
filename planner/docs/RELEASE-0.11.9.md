# DroneSurvey Planner 0.11.9

- **Fewer QR codes to send a mission.** Send to phone now packs the route into columns before compressing it and draws the codes in the QR alphanumeric mode, so each code carries much more (format DSQ2). A 100 x 100 m mapping grid now fits in one code instead of 3, 250 x 200 m takes 2 instead of 6, and 500 x 400 m takes 2 instead of 17. Codes are no bigger than before, and the phone still reads them in any order.
- **Update the phone app too.** The phone reads the new codes from the app update built alongside this planner; an older app says the code is from a newer planner and to update. Codes from older planners still scan on the new app.
- Not tried yet: scanning the new codes off a real PC screen with a real phone. They were checked with the same decoder family the phone uses (ZXing), from planner-made grids.
