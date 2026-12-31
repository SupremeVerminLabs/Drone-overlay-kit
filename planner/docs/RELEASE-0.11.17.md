# DroneSurvey Planner 0.11.17

- **Faster aerial map.** USGS draws each NAIP aerial picture on request, and many take 10 seconds or more. Those slow pictures were holding up the rest of the map, including USGS's quick imagery underneath. Now the quick imagery and the rest load straight away while NAIP pictures arrive in their own time, NAIP is only asked for when zoomed in (zoom 15 and closer; zoomed out the quick imagery is just as sharp), and NAIP pictures are kept on the PC for 30 days, so places you've looked at come back at once.
