# DroneSurvey Planner 0.9.10

- **Signal range:** the Flight studio has a new Signal range tab. It estimates how much spare signal the drone's radio link should have from where you stand: the flight line is coloured green (good), amber (may drop) or red (likely lost), and a see-through sheet at the height you pick shows where the link should reach ("flying here keeps the link"). It counts distance, the ground, buildings and towers in the way, and trees. The panel names the weakest point and what causes it.
- **Interference near the path:** cell and radio towers and power lines from the map, and busy built-up areas (a stand-in for wifi), are listed and marked in 3D. They lower the estimate, more on 2.4 GHz.
- Pick 2.4 GHz, 5.8 GHz or the better of the two (the drone switches by itself), and FCC (US, 10 km) or CE (Europe, 6 km) rules.
- **Save estimate…** writes the estimate along the line for comparing with real flights; **Open calibration…** reads a model file back. Format: docs/SIGNAL_MODEL.md.
- It's an estimate built from DJI's published range and textbook radio models, not checked against a real flight yet. Nothing here has flown.
