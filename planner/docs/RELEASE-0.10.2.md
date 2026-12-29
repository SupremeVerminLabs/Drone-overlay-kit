# DroneSurvey Planner 0.10.2

- **Blur faces and number plates:** File › Models has a new card, Blur faces and number plates. Pick drone photos, then Blur and save copies… writes a blurred copy of each (DJI_0001-blurred.jpg) into a folder you pick, covering faces and number plates with coarse blocks. The originals aren't changed and nothing is written over. It runs on this PC with two open detectors (CenterFace for faces, open-image-models for plates, both MIT) and sends nothing anywhere.
- Copies keep the photo's GPS and camera details for mapping tools, unless you untick that; the small preview picture inside each photo is removed, since it would still show faces.
- **Phone map:** Models › Export › Phone map has "Blur faces and number plates first", off unless you tick it, for each save.
- The detectors were trained on street-level pictures. They find most faces and plates seen from low and to the side, miss small, turned or partly hidden ones, rarely find anything from straight above, and sometimes cover things that aren't faces or plates. The page says so; look through every copy before you share it.
- Tried on sample street pictures only, not on drone photos.
