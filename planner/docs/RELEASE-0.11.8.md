# DroneSurvey Planner 0.11.8

- **A typed lowest wire no longer counts as measured by default.** When you type a lowest-wire height, "How do you know?" now shows "Choose…" until you pick Measured or Estimate, and until then the planner treats it as an estimate (flying under needs the bypass). Before, a typed guess quietly counted as measured.
- **The bypass stretch is just the part under the wire.** On a route that was already flat below the wire, the review and the drone app's flight log used to mark the whole route ("Spot 1 to N") as the bypass stretch. Now they mark only the spots either side of the line, or the spots the planner added for the under-pass. Display and log only; the route is unchanged.
- Not tried yet: the "Choose…" step on a real mission.
