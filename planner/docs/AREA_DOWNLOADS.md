# Area downloads: terrain and lidar for an area

Beside each planner import that takes ground or lidar data there is a **Download** button. It lists files for the area
from free public sources, shows each file's size before anything downloads, saves the one you pick in the planner's own
folder (`%APPDATA%/DroneSurvey Planner/area-downloads`), and opens it exactly as if you had imported it. Saved files are
listed first next time and open with no internet. **Delete** removes a saved copy.

| Where | Button | What it offers |
| --- | --- | --- |
| Mission tab › Ground model, and File › Download ground heights… | Download for this area… | USGS ground heights, Copernicus 30 m |
| File › Models › Ground under the model | Download for this area… | USGS ground heights, USGS lidar tiles, Copernicus 30 m |
| File › Models › start page and Point cloud step | Download USGS lidar… | USGS lidar tiles |

The area is the mission (takeoff and route, 200 m round), else the map view. In Models it is the open point cloud's
box (50 m round), else the photos' GPS (100 m round), else the main window's area. Areas over half a degree (about
55 km) are refused.

## Sources (no account, key or sign-up)

- **USGS ground heights**: the 3DEP elevation service cuts bare-earth heights to the area as one float32 GeoTIFF in
  latitude/longitude (`elevation.nationalmap.gov/.../3DEPElevation/ImageServer/exportImage`). 1 m cells for areas up
  to 4 km across, coarser for bigger ones (at most 4000 cells a side). Where USGS has no 1 m lidar the service fills in
  from 10 m or 30 m data. US only. Public domain. The size shown is an estimate (cells x 4 bytes).
- **USGS lidar tiles**: LAZ point cloud tiles listed by The National Map's TNM Access API
  (`tnmaccess.nationalmap.gov/api/v1/products`, dataset "Lidar Point Cloud (LPC)"), downloaded from `rockyweb.usgs.gov`
  or the `prd-tnm` bucket. Exact size from the list. Tiles are often 100 MB to 1 GB; up to 1 GB opens. Public domain.
- **Copernicus DEM GLO-30**: worldwide 1° tiles on AWS Open Data (`copernicus-dem-30m.s3.amazonaws.com`), sized by a
  HEAD request. These are surface heights (tops of trees and roofs), not bare earth, heights over the EGM2008 geoid.
  Credit: © DLR e.V. 2010-2014 and © Airbus Defence and Space GmbH 2014-2018 provided under COPERNICUS by the
  European Union and ESA; all rights reserved.

OpenTopography was left out: its API needs a key from a sign-up.

## How it's built

- `src/core/areaDownloads.ts` (pure, tested in `test/areaDownloads.test.ts`): builds every address, parses the TNM
  answer, checks hosts (`DOWNLOAD_HOSTS`), streams a file with size and first-bytes checks (a TIFF, or `LASF`).
- `electron/areaDownloads.ts`: fetches with Electron's `net.fetch` and the planner's name as User-Agent, keeps
  `index.json` of saved files, sends progress, Stop cancels. The page only sends ids from the last list, never addresses.
- `src/ui/areaDownloads.ts`: the window. `openAreaDownloads({ title, kinds, area, areaLabel, use })` is the one call
  other features use; `window.planner.downloads` is the bridge.

## Not checked yet

Built against the services' documentation; the test machine can't reach them. Unconfirmed until first real use: that
the 3DEP service's GeoTIFF reads in the planner (if it doesn't, the import's usual message says why), the TNM answer's
field names, and the Copernicus tiles' compression.
