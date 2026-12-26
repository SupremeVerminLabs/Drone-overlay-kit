# DroneSurvey Planner 0.4.0 (test builds 0.4.0-beta.x): pack 07 redesign

A test build of Astra's pack 07 planner screens (P01 to P05, standard and bright sun). Published as a pre-release from
the `planner/pack07` branch; not merged into main. The planner still only plans: it never connects to a drone, and nothing
in it moves an aircraft, changes aircraft settings or overrides a safety lock. The `.dsmission` format is unchanged
(docs/MISSION_FORMAT.md): files saved by 0.3 open in 0.4 and the other way round.

**0.4.0-beta.2** also includes the built-in updater from regular release 0.3.2 (File › Check for updates…, the version
under View, and an Update badge next to undo and redo when a newer planner is out). A test build compares by its x.y.z
base, so 0.4.0-beta.2 is offered only a regular release of 0.4.0 or newer, never 0.3.2 and never another test build. To
move between test builds, download them from the release page by hand.

## What changed

**Header (P01).** File menu (New mission… opens the existing mode chooser, Open…, Import…, Save as…), Edit menu (undo,
redo, select all spots, clear selection, edit selected spots…, delete selected), undo and redo buttons, the mission title
with "Unsaved changes" in the middle, the planning profile picker (Mavic Air 2 / Mini 2: the camera that spacing is
worked out for, never a connected drone), an Export menu (Litchi CSV…, DJI WPML (KMZ)…, KML and KMZ overlays, All
formats…) and the primary **Review & save**.

**Over the map.** The drawing tools are grouped in one bar: Takeoff, Spots, Scan, Orbit, Patrol, More (Facade, Test
pattern) and Aim (camera target for the selected path). The layer picker at the top right owns the imagery, airspace and
known obstacles. Zoom, and a new Fit mission button, sit under it; the search button opens the lat/lon box. A chip over
the map shows the selected spots ("2 spots selected · Preview") or the check you last located. A "Climb to 164 ft" tag
sits over the H when the mission starts with the straight climb.

**Left column.** The mission summary is always on top: spots, photos, distance, highest (above the planned takeoff), app
time, batteries, and a flags badge ("No flags" or "N checks", which opens the Checks tab). Below it, three tabs:

- **Mission (P02):** height reference first (Above takeoff / Above ground with terrain follow), cruise speed, first climb
  and the "Climb over takeoff first" switch, end of route, then the review boundary ("Planning guide only. No flight
  restriction."), then More settings (name, longest leg, obstacle distance and clearance, overrides).
- **Shape:** the selected shape's settings and the list of all shapes. With two or more spots selected, the batch edit
  comes first (P03).
- **Checks (P04):** height checks, each naming its place ("Launch to spot 1 · terrain gap", "Spots 2–3 · only 24 ft
  estimated", "Whole route · no ground data"). Clicking a row pans and zooms the map there, dashes that leg in orange and
  bands it on the profile. Then the other checks (airspace, obstacles with their Raise and Override buttons, limits), the
  ground-height state with terrain spots and each spot's heights, and "Review all checks".

**Exact numbers instead of small sliders.** Heights, speeds, overlaps, angles and counts are number boxes with their unit
in the box. Tree density keeps its slider, with a number box beside it. View > Units switches between feet/mph (default)
and metres/m/s; the plan and the file always store metres and m/s.

**Batch edit (P03).** "Edit N spots" with the selected spot numbers above the form; blank fields keep each spot's own
value ("Unchanged"). The **Change preview** lists every selected spot old › new (height, and any other value that
changes), "2 of 2" changing; the profile shows the proposed heights as a dashed line and the map rings the spots. Nothing
changes until **Apply to N spots**, which is one undo step. **Clear** or Esc drops the preview without applying it.

**Height profile.** The header owns collapse, Play, playback rate (1× to 60×) and pace (App pace / Smooth preview, each
with its time). Heights are shown above the takeoff, in the entry unit, with spot labels (H = takeoff) when there are few.
Legs with a height check are orange. Where no ground samples were found the span is hatched and labelled "No data"; the
ground trace is never joined across a gap. The footer says what the drawing means and shows "Preview only · 0:00 / 23:12".

**Review before saving (P05).** A larger dialog: file / profile / height reference, every problem and caution with its
place and what it means, then how the heights were worked out and (for an opened file) what a save would change.
Clicking a check closes the review and takes you to that place. Actions stay pinned at the bottom: **Back to map** and
**Save with N checks**. The existing rules are unchanged: with terrain follow on and ground heights missing, saving is
still blocked and the only way on is "Plan heights relative to launch instead"; over 2,000 spots still can't be saved;
an opened file still defaults to Save as a new file. Esc closes it, and keyboard focus goes back where it was.

**Bright sun contrast.** View > Bright sun contrast swaps in the pack's bright-sun palette (black surfaces, white
secondary text and borders, heavier borders) and dims the map imagery behind the planner's own drawing.

## What differs from Astra's frames

The frames are design drawings with example values; these are the places where the build does the nearest honest thing
with the data the planner has.

- **Spot numbers.** The checks, the profile and the save review number route spots the way the drone app flies them:
  spot 1 is the straight climb over the takeoff, and plain spots added inside long legs count too. The map markers still
  number a path's own points. In the frames the two coincide; in a real mission with a first climb they are off by one or
  more.
- **Checks are per leg.** Clearance is worked out along each straight leg, so a low-clearance row reads "Spots 3–4 · only
  24 ft estimated" (the leg into spot 4), not "Spot 4". There is no separate "rising terrain" row: a leg that loses
  clearance over rising ground shows up as a low-clearance row with the same 33 ft (10 m) review threshold the planner
  already used. No new threshold or margin was added.
- **No ground data at all** (offline, still loading, area too big) gives one "Whole route · no ground data" row instead of
  a row per leg and spot.
- **No labels on the map for every check.** The frames show "Terrain unknown" and "24 ft estimated" tags beside spots, and
  "156 to 176 ft" tags during a batch edit. The build marks the check you located (orange dashed leg, ring for a spot, a
  chip at the top of the map) and rings the spots a batch edit would change; the old › new values are in the Change
  preview. Tagging every row on the map would cover a dense grid.
- **No "Area scan · 8 passes" chip and no "Illustrative terrain / N" corner.** The map keeps its data attribution and
  scale bars instead; it is always north-up (rotation is off), so there is no compass.
- **Layer names.** The picker lists the planner's existing imagery (Esri, USGS NAIP and others). There is no lidar
  hillshade layer in the planner, so "Lidar hillshade" is not offered.
- **Scan settings.** "Pass direction: Along the long edge" is the existing line direction box plus its "Fit to longest
  side" button. There is no "Take photos on each pass" switch: an area scan always takes photos. Its outline is edited by
  dragging the corners on the map (no separate "Edit boundary" button).
- **Review boundary** is a switch with a radius box and Takeoff / Pick centre buttons, not a single "800 ft from takeoff"
  list, so any radius and centre can be set.
- **A View menu was added** (bright sun contrast, height profile, units, fit mission). The frames show only File and Edit;
  the brief asked for a sun toggle in a View or App menu.
- **Units.** The frames use feet and mph; the build defaults to them and keeps metres and m/s one click away.
- **Batch fields.** Besides Raise or lower, Speed, Camera tilt and On arrival from the frame, the form keeps the existing
  Height, Hover and Facing fields.
- **Save with N checks** counts every problem and caution (height checks and the other checks), not only height checks.
  Fonts are the system's (Segoe UI on Windows) rather than Roboto, because the planner loads nothing from the internet.

## Not verified

- Real Windows display scaling (125 %, 150 %) and small laptop screens: the layout was checked on Linux at 1400 × 900
  (the smoke window) and by CSS breakpoints only.
- Over real imagery: the development machine couldn't reach the tile servers, so its screenshots have a blank map
  background. CI's smoke run loads real tiles, but nobody has looked at the new overlays over real imagery yet.
- The bright sun palette on a real screen outdoors.
- Nothing here has flown. The checks use sampled ground data; they can't see trees, wires or buildings and are not a
  clearance guarantee or an airspace approval.
