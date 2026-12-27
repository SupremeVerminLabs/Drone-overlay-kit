# Astra 11 (battery split and resume code): what we used

Astra's code drop (planner only, against main `38ce649`) answered the battery split and resume ask after ours was built:
planner `core/split.ts` (Mission tab › Split by battery, `parts` in the file) and the app's progress, resume, start from any
spot and parts (`core/MissionResume.kt`, mission review). Astra's notes say it changes no Android flight behaviour. Its
standalone archive edits the same planner files as ours (missionFile.ts, types.ts, compute.ts, map.ts, main.ts), so we kept
ours and took the ideas below. Prompt 10's obstacle-height code belongs to the "Fly above real obstacles" thread.

To build next (queued with the pack 08 work):
- **Count the flight back home in each part's time,** not only the flight out and the part itself (ours leaves the return
  to the 30 % reserve). Astra also charges climbs and descents separately and uses the slower of the planned and app speed.
- **Prefer to cut at the end of a photo line, lap or shape** when a part has to end anyway.
- **Start from spot in the planner** with the flown part of the route dashed on the map (the phone already has this).

Not taken: separate per-drone split defaults after a 25 % reserve (18 min Air 2, 16 min Mini 2). Ours keeps one rule for the
whole planner: 70 % of the drone's rated flight time, so the reserve is the same 30 % as the battery count everywhere.
