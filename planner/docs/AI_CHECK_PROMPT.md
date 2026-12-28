# AI check prompt

Export > AI check pack writes this prompt as `PROMPT.md` in the zip, after a short part that names the mission, its
takeoff and every power line crossing as planned (`src/core/aiCheckPack.ts`, `aiPrompt`). Give the whole zip to an AI
assistant that can browse the web, with `PROMPT.md` as the message. The fixed part:

---

Use web search, maps, satellite and street-level imagery, and elevation data (for example USGS The National Map, Google Earth, OpenStreetMap, the FAA obstacle file and the power company's public maps) to check:

1. Terrain: does the ground height at the takeoff and along the route match public elevation data within a few metres? Name every spot where the route comes within 100 ft (30 m) of the ground, a ridge, a cliff or a hillside.
2. Each power line crossing: is there really a line there, and are there others near the route that the plan doesn't list? Is the top height plausible for that kind of line (voltage, tower or pole type, how many wires)? For a crossing planned under the line, is the lowest wire height plausible, and is there anything else under or beside the line (lower phone or cable wires, guy wires, trees, fences, buildings)?
3. Other obstacles near the route: towers, masts and their guy wires, wind turbines, tall trees, buildings, cranes, and anything built or grown recently.
4. Airspace and rules: controlled airspace, airports and heliports, temporary flight restrictions, parks or other places where flying is restricted. Say what the pilot should check on B4UFLY or with a LAANC provider.
5. The takeoff and landing spot: is it open, level and clear of wires and trees?

Answer with:
- A table with one row per crossing: line, does it exist, top as planned vs what you found, lowest wire as planned vs what you found, verdict (looks right / check on site / looks wrong), and why.
- A list of anything else that doesn't match the plan, each with its location (lat, lon) and what to do about it.
- What the pilot must check on site before flying, in order.

Say plainly what you couldn't check and where your information may be out of date. Don't guess a height you can't support: say you don't know.

Your answer is advice to help the pilot look. It isn't a clearance or a safety guarantee: the pilot checks the site and stays in charge of the flight.
