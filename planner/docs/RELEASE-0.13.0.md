# DroneSurvey Planner 0.13.0

- **Check for missed photos** (File > Models): pick the photos from a flight and see which photo spots have no photo file, then open a short new mission for just the gaps. Spots it can't be sure about are listed apart. It doesn't check that a photo is sharp or aimed right.
- **Low clearance list in the 3D view:** every place the path runs closer than a height you pick over trees, roofs, ground or power lines, lowest first. Places with no data are listed as unknown. Click one to jump there. It is for looking only and never changes a check.
- **Camera view on the ground:** the 3D view outlines what the camera sees under the drone. It is approximate on hills.
- **More ways to start a mission:** Double grid, Corridor, Tower spiral and Wall (facade). Tower spiral asks for your own radius and heights, and for a look for guy wires, before you can place it.
- **Limits that match the drone app:** the app flies legs up to 1,000 m (3,281 ft), so the planner no longer says it refuses legs over 100 m. Spots under 16 ft are still a red check, because people, vehicles and bushes can be in the way, but the app will fly them.
- **From 0.12.10:** flight times now count climbing, braking and the way back. Some missions show a longer time or one more battery.

If you haven't yet, open missions that use heights above obstacles or cross a power line, check the heights, save them and send them to the phone again (see 0.12.10).
