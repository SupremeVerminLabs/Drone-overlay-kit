# DroneSurvey Planner 0.12.10

**Do this for missions you already saved:** if a mission uses heights above obstacles or crosses a power line, open it here, let the heights load, check them, save it, and send it to the phone again. The copy on the phone keeps the old heights and stops until you do.

- **Heights above obstacles use the right spot.** The planner could reuse the ground or tree height from a place nearby and plan too low over a rise or a tree. Each spot now uses its own. Some missions will come out with different heights and a few more spots.
- **Power line crossings stop on both sides.** The drone stops at the spot before the line and the spot after it, so it is at the crossing height before it reaches the line and changes height only once it is past. Each stop adds about 8 seconds.
- **Split by battery tells you when a route is too long.** A route that could not be split was shown as fitting one battery. It now says it is over, and the way back counts. The parts on screen match the saved file.
- **The stick view matches the phone.** A full push is now 34 mph (15 m/s), the same as in the app.
