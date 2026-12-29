# Ground markers and the checkpoint accuracy report

File › Models › 2 Scale and outputs › Surveyed control › "Ground markers, start to finish". Code: `src/core/models/markers.ts`.

1. **Lay out.** Suggest marker spots uses the open mission's route area, else the area the photos cover. Control
   points go 15 m in from the corners and in the middle (plus the edge middles when a side is over 400 m);
   checkpoints go at the quarter points (2, or 4 over 5 ha), away from control. Control are named gcpN and
   checkpoints chkN, where N is the printed marker number. Save spots as KML opens in the app's KML / KMZ files.
2. **Survey** each marker's centre. A CSV needs a header row: a name or id, longitude and latitude (or easting and
   northing, assumed in the photos' WGS 84 UTM zone), and a height. With both ellipsoidal and elevation columns, the
   one that matches "Control heights are" is used. The marker number comes from an id column or the digits ending the
   name. Save points.txt writes the finder's file (`id x y z name`).
3. **Find** the markers: `python tools/gcp/find_markers.py find PHOTOS points.txt --out gcp` (tools/gcp/README.md).
4. **Load** gcp/gcp_list.txt. Points named chk… are ticked as checkpoints when none are ticked yet; checkpoints are left
   out of the file the processor gets.
5. **Check.** After the build, 4 View › Checkpoint accuracy reads each checkpoint's height from the model's points
   within 0.75 m. Mark chkN, then click the marker's centre on the model, for the sideways error (the click snaps to
   the nearest shown point). 3 Build › Results shows the table, RMS and 95% figures (ASPRS / NSSDA: 1.7308 x
   horizontal RMS, 1.96 x vertical RMS). The clicks are kept per version in project.json (`checkPicks`).

Limits: the figures are only as good as the survey (RTK or total station about 1-3 cm; the phone app's averaged GPS is
metres off). Fewer than 5 checkpoints is a rough guide; ASPRS asks for 20 for a formal statement.
