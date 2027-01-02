# Phone map (.dsmap): the overhead picture on the phone, offline

The planner's Models can turn a build's overhead picture (OpenDroneMap's `odm_orthophoto.tif`) into a small file the
app shows on its map, under the drone, the flight track and the phone's own blue dot. It is stored in the app, so it
works with no signal.

## What the pilot does

1. Planner: **Models**, open a built version that has the overhead picture, then **Export › Phone map › Save phone map…**.
2. Copy the `.dsmap` to the phone (USB, or cloud storage the phone's file picker can see).
3. App: **Menu › Layers › Map layers › Background › Open phone map**, pick the file. It shows at once and the map moves to it.
   Each map has its own switch, **Show** (move the map there) and **Remove**. Maps stay after the app restarts.

## The file

A zip with two entries:

- `map.json`:
  `{ "format": "dronesurvey-map", "version": 1, "name", "createdBy", "createdAt", "source", "date" (YYYY-MM-DD or null),
  "image": "map.webp", "width", "height", "metresPerPixel", "corners": [ {lat, lon} ×4 ] }`.
  Corners are the picture's outer corners in order top-left, top-right, bottom-right, bottom-left (WGS 84).
- `map.webp`: the picture, lossy WebP with alpha (quality 0.85), see-through where the orthophoto has no data.

The planner averages the orthophoto down so its longer side is at most 4096 pixels (one GPU texture on any phone), one
block at a time. It reads 8-bit RGB or RGBA GeoTIFFs, pixel interleaved, uncompressed, Deflate or LZW, in UTM (NAD83 or
WGS 84) or latitude/longitude. JPEG-compressed or band-interleaved files are refused with a reason.

The picture is placed by its four corners. A UTM picture is a slightly bent shape in web map coordinates; over a
survey-sized area (a few km) the difference is well under a pixel.

## Phone checks

The app refuses a file over 64 MB, a `map.json` that isn't this format or a later major version, corners that are not
finite, outside ±85° latitude, cover more than 20 km, or have no area, and a picture that isn't WebP, PNG or JPEG, whose
size doesn't match `width`/`height`, or is over 8192 pixels on a side. Nothing in the file can change a setting or a lock.
