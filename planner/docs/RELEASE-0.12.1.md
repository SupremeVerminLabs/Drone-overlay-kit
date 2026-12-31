# DroneSurvey Planner 0.12.1

- **3D view loads without pressing Refresh.** Opening the 3D view now loads exactly as Refresh ground does: the ground and its aerial picture start at once instead of after a wait, and ground heights that arrive later redraw the view (before, the trees and ground could stay missing until Refresh).
- **Aerial photo at once.** The 3D view now shows USGS's ready-made imagery (about 2 m a pixel) as soon as it opens, and swaps in the sharp 4000 px NAIP photo when USGS has drawn it, which can take a minute or more.
- **Real roofs.** With the aerial photo on, every building's roof shows its own aerial photo, so houses look like houses from above. Walls keep their clearance colours.
- **Optional Google maps with your own key.** Two new choices, both needing your own Google Maps Platform key with billing set up (the key stays on your PC and goes only to Google):
  - **Satellite, Google** on the map: sharper and quicker than the free maps, worldwide, down to zoom 22. Google gives 100,000 map tiles free each month.
  - **Google 3D, houses and trees** in the 3D view's Ground picture list: Google Photorealistic 3D Tiles, the same 3D houses, trees and hills as Google Earth. Google gives about 1,000 openings of the view free each month. It's for looking only: line of sight, tree heights and every route check keep using USGS lidar and OpenStreetMap, as Google says its map tiles are for showing maps only. Not tried with a real key yet.
- The map now zooms one step closer (zoom 22).
