# Review copy for the phone (.dsreview), version 1

A zip (stored or deflate) made by the planner (W19) and opened by the phone (A01). Everything is local; nothing is uploaded.

- `review.json`: `{ "format": "dronesurvey-review", "version": 1, "name", "createdBy", "createdAt", "scale": "local" |
  "approximate" | "surveyed", "crs": null | "EPSG:<code>", "origin": { "lat", "lon", "altM" } | null, "bounds": { "minX",
  "minY", "minZ", "maxX", "maxY", "maxZ" } (metres in the local frame: x east, y north, z up, from origin), "layers": [ { "id",
  "kind": "points" | "ground" | "coverage" | "image", "name", "file", "source", "date": null | "YYYY-MM-DD", "aligned": bool,
  "notes": "" } ], "findings": [] (empty in phase 1; private notes are never included unless the pilot ticks them) }`.
- `points` layer file: little-endian binary, header `DSPT` + uint32 count, then per point float32 x, y, z and uint8 r, g, b,
  pad uint8 (16 bytes). At most 2,000,000 points (the planner thins to fit).
- `ground` layer file: little-endian `DSGR` + uint32 cols, rows + float32 cellM, originX, originY, then float32 heights row by
  row from the north edge, NaN = no data.
  `originX`, `originY` are the local x, y of the grid's north-west corner (the outer edge of the first cell, not its centre):
  cell (col c, row r) covers x from originX + c·cellM and y from originY − r·cellM southward. Heights are metres in the same
  local frame as the points (z up, from the origin's altitude).
- `coverage` layer file: PNG mask over the bounds, white = supported by at least two views (or ground returns), black = not.
- `image` layer file: JPEG overhead picture over the bounds.
- With `scale: "local"` the phone hides feet, acres and distance tools. A layer with `aligned: false` is shown alone, never
  overlaid or swiped against another.
- Readers refuse a higher major version and ignore unknown fields. Size cap 200 MB.
