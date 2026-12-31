# Signal range estimate

The Flight studio's **Signal range** tab estimates how much spare signal the drone's radio link should have, along the
flight line and on a level sheet at a chosen height ("flying here keeps the link"). Code: `src/flight3d/signal.ts`
(pure, tested in `test/signal.test.ts`); the tab is in `src/flight3d/studio.ts`.

It is an estimate. Every knob below is a rule of thumb until real flights calibrate it.

## The drones

Mavic Air 2 and Mini 2 both use OcuSync 2.0 on 2.4 GHz and 5.8 GHz and switch bands by themselves. DJI's spec sheets
(both drones give the same figures):

| | FCC (US) | CE (Europe) |
|---|---|---|
| Range, unobstructed, free of interference | 10 km | 6 km |
| EIRP 2.4 GHz | ≤ 26 dBm | ≤ 20 dBm |
| EIRP 5.8 GHz | ≤ 26 dBm | ≤ 14 dBm |

The built-in model takes the range of the drone picked in the planner (`DRONE_RANGE_M` in src/flight3d/signal.ts),
from DJI's spec sheets; the other knobs are the same for every drone:

| Drone | Link | FCC (US) | CE (Europe) |
|---|---|---|---|
| Mavic Air 2, Mini 2 | OcuSync 2.0 | 10 km | 6 km |
| Air 2S | O3 | 12 km | 8 km |
| Mini SE | Enhanced Wi-Fi | 4 km | 2 km |
| Mavic 2 Pro, Mavic 2 Zoom | OcuSync 2.0 | 8 km | 5 km |
| Phantom 4 Pro V2 | OcuSync (standard remote) | 8 km | 5 km |

DJI doesn't publish receiver sensitivity, so the model doesn't need it: free space is scaled so that DJI's range is
the edge (0 dB spare). Transmit power then cancels out, so it isn't a knob.

## The model (per band, in dB)

```
margin = 20·log10(DJI range / distance)       free space, 0 dB at DJI's range
       − diffraction                          ground, buildings and towers
       − foliage                              trees
       − noise rise                           interference, at the busier end of the link
       + offsetDb                             calibration
```

- **Diffraction:** Deygout's three-edge method over the profile from the controller to the drone, with the ITU-R
  P.526 knife-edge loss `J(v) = 6.9 + 20·log10(√((v−0.1)²+1) + v − 0.1)` for `v > −0.78`. The profile comes from the
  same height grid as line of sight (`sight.ts`): ground, building roofs and towers, with the earth's bulge for an
  effective radius of `earthK` × 6371 km. A Fresnel zone that's only partly blocked already costs a few dB (that's
  what `v` between −0.78 and 0 means).
- **Trees:** two ways round, and the one that loses less counts (as ITU-R P.833 does): over the crowns as edges, or
  under them with Weissberger's foliage loss for the metres of the straight line inside crowns (×`foliageScale`).
  Crowns count as solid from the ground up, like line of sight.
- **Noise rise:** `10·log10(1 + n)` where `n` adds, as a share of the receiver's own noise, `wifiPerBuilding` for every
  building within `wifiRadiusM` (a stand-in for wifi), `(towerRefM / distance)²` for each radio, cell or communications
  tower or mast, and `(lineRefM / distance)²` for each power line or power line tower. Worked out at the drone and at
  the controller; the larger counts (each direction of the link is only as good as its own receiver).
- **Quality:** good at `spareDb` or more, may drop from 0 to `spareDb`, likely lost below 0.

Why not ITM / Longley-Rice: it's a statistical model built for paths of 1 km and more over terrain, it doesn't use the
trees and buildings the planner already has, and most of a drone flight is under 2 km where single obstacles decide
the link. Free space plus knife-edge over the real profile is the standard approach at these ranges (ITU-R P.526), and
it uses what's drawn in the studio.

Interference producers come from data the planner already loads: OpenStreetMap and FAA obstacles (cell towers, radio
masts, communications towers, power lines) and OpenStreetMap buildings. OpenCelliD needs an account key, so it isn't
used. Wifi isn't mapped anywhere openly, so building count stands in for it.

Not modelled: ground reflections, other drones, the pilot's own phone and body, antenna pointing, and how the drone
leans in wind.

## Model file (calibration in)

JSON, `format: "dronesurvey-signal-model"`, `version: 1`. Any knob left out takes its default. **Open calibration…**
in the tab reads it (`parseModel`).

```json
{
  "format": "dronesurvey-signal-model",
  "version": 1,
  "region": "FCC",
  "rangeM": { "FCC": 10000, "CE": 6000 },
  "freqGHz": { "2.4": 2.44, "5.8": 5.79 },
  "offsetDb": { "2.4": 0, "5.8": 0 },
  "spareDb": 10,
  "controllerM": 1.2,
  "earthK": 1.3333,
  "foliageScale": 1,
  "wifiPerBuilding": { "2.4": 0.05, "5.8": 0.01 },
  "wifiRadiusM": 250,
  "towerRefM": { "2.4": 150, "5.8": 50 },
  "lineRefM": { "2.4": 15, "5.8": 5 },
  "listWithinM": 300
}
```

A calibration from flights should fit `offsetDb` first (one number per band), then `foliageScale` and the wifi and
tower knobs where flights went near them. Keep the others unless there's a reason.

## Estimate file (for comparing with flights)

**Save estimate…** writes `signal-estimate.json`, `format: "dronesurvey-signal-estimate"`, `version: 1`
(`estimateFile`):

```json
{
  "format": "dronesurvey-signal-estimate",
  "version": 1,
  "made": "2026-12-29T18:00:00.000Z",
  "drone": "MAVIC_AIR_2",
  "model": { "...": "the model file above, as used" },
  "pilot": { "lat": 45.123456, "lon": -122.123456, "heightAboveHomeM": 1.2 },
  "points": [
    {
      "distAlongM": 100, "lat": 45.1, "lon": -122.1, "heightAboveHomeM": 40, "distM": 101.4,
      "best": "5.8", "marginDb": 38.6,
      "bands": {
        "2.4": { "freeDb": 39.9, "diffractionDb": 0, "foliageDb": 0, "noiseDb": 1.8, "marginDb": 38.1, "cause": "distance" },
        "5.8": { "freeDb": 39.9, "diffractionDb": 0, "foliageDb": 0, "noiseDb": 0.4, "marginDb": 39.5, "cause": "distance" }
      }
    }
  ]
}
```

Points are every few metres along the line (at most about 400). `cause` is what takes most from that band's margin:
`distance`, `hill`, `building`, `tower`, `tree` or `interference`. Matching a flight to it: nearest point by lat/lon
and height. DJI's logs give link quality as a percentage, not dB, so a calibration has to map one to the other; that
mapping belongs with the flight import, and the result comes back here as a model file.
