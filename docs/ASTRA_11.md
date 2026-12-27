# Astra 11 (battery split and resume code): what we used

Astra's code drop (planner only, against main `38ce649`) answered the battery split and resume ask after ours was built:
planner `core/split.ts` (Mission tab › Split by battery, `parts` in the file) and the app's progress, resume, start from any
spot and parts (`core/MissionResume.kt`, mission review). Astra's notes say it changes no Android flight behaviour. Its
standalone archive edits the same planner files as ours (missionFile.ts, types.ts, compute.ts, map.ts, main.ts), so we kept
ours and took the ideas below. Prompt 10's obstacle-height code belongs to the "Fly above real obstacles" thread.

Built with the pack 08 planner work (docs/PACK08.md, Planner):
- **Count the flight back home in each part's time** (built): out, the spots and the way back, across at the app's 2 m/s
  and up or down at its 1 m/s; the 30 % reserve stays on top, and `parts[].estimate` includes the way back. Not taken:
  the slower of the planned and app speed (the app's 2 m/s pace is the planner's everywhere, as in the estimate).
- **Prefer to cut at the end of a photo line, lap or shape** (built): shape end first, then a lap, then a line end, as
  long as the part keeps 70 % of its time.
- **Start from spot in the planner** (built): Mission tab › Start from spot, a part or spot number, the route before it
  dashed on the map and the profile. Planner display only; the file keeps every spot.

Not taken: separate per-drone split defaults after a 25 % reserve (18 min Air 2, 16 min Mini 2). Ours keeps one rule for the
whole planner: 70 % of the drone's rated flight time, so the reserve is the same 30 % as the battery count everywhere.
