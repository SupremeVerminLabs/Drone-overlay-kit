# DroneSurvey Planner 0.9.0-beta.1

- **Power lines (Checks tab):** every power line or cable your route crosses, with its top and its lowest wire and where each number came from (OpenStreetMap, power towers, the FAA file, lidar, or your own measurement). Choose **Fly over** or **Fly under** for each line instead of only getting a warning: plain spots are added either side and every check runs again on the new heights. Click a crossing to see it on the map.
- **Flying under needs your measurement:** the lowest wire is never taken from map data. Enter what you measured at the crossing (a laser rangefinder works), and set how far below it and how high above the ground the drone flies (16 ft / 5 m each by default). If there isn't room, or the path crosses the line at a shallow angle, the planner says so and keeps the warning.
- **Your own heights:** type a measured top for any line; a caution shows if it's lower than the map data says.
- **Export › AI check pack:** a zip with the mission, the route and lines as GeoJSON and KML, a table of every crossing, and a ready-made prompt for an AI assistant that can browse the web, to check the plan against the real terrain, imagery and obstacles. Its answer is advice; check the site yourself.
- Saved missions carry the crossings (`powerLines`), so the phone can show and draw them.
- Test build, not merged into main. Nothing here has flown.
