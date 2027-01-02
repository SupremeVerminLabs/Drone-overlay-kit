# Past flights: real link against the signal estimate

Phone side (what the track file holds): docs/FLIGHT_IMPORT.md in the repo root.

## On the map: File › Past flights…

Add flight… opens a track saved on the phone (Menu › Records › Flight log › a flight › Save track, a `_v2.csv` file). Opening or
importing such a file through File › Open or Import goes here too, not into the mission. Each flight is drawn coloured
by DJI's link quality (the weaker of up and down link), with a white dot where the remote was (the phone's GPS, else the
home point). "What DJI reported" lists stretches where DJI itself warned about the link, with the strongest
interference it heard. Code: `src/core/flights/log.ts`, `src/ui/flights.ts`.

## In the 3D view: Signal range › Past flights

Compare in 3D view (or the 3D view's own button) opens the studio; with no takeoff set it centres on where the first
flight's pilot stood, and grows the view to take in the flights. Compare past flights works out the estimate at each
second of each flight (`src/flight3d/pastFlights.ts`, using `signal.ts`), draws the real track in 3D and lists stretches
where the real link stayed 20 or more points below the estimate for 3 s or longer as possible interference. The map's
panel can then colour by Estimate or Real minus estimate.

DJI gives link quality as 0 to 100, the estimate gives spare signal in dB. They're joined by a straight line: 0 at
0 dB (the model's edge) up to 100 at `qualityFullDb` (default 15 dB). A rule of thumb that tuning adjusts.

Tune to them fits three knobs (`src/core/flights/calibrate.ts`): a signal offset added to both bands, the loss through
trees, and `qualityFullDb`. Least squares with a soft cap on big errors, a pull back toward the starting values, each knob
inside its range. First a fit on everything, then the possible interference under that fit is left out and it is fitted
again (unless that would leave out more than 30% of the flight, which points to the model, not the radio). The tab then
uses the tuned model. Save calibration… writes `signal-calibration.json`: signal.ts's model file plus `qualityFullDb`
and a note of the flights, which Open calibration… reads back.

What it can't do: tell interference from a wrong ground or tree height, or from something between you and the drone; see
what will be different on the next flight; read DJI Fly's own flight records (encrypted). Heights in the track are
above take-off, taken as the home ground.
