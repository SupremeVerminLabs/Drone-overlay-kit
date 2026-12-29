# DroneSurvey Planner 0.9.8

- **Change between two visits:** File › Models has a new step, 6 Change (Export is now 7). With a model open, pick another version of the project or open a LAS, LAZ or PLY model of the same place from another visit. The planner lays the two over each other and draws a north-up map: blue where the top surface rose (growth, new piles, fill), red where it dropped (felled trees, dug-out or hauled-away material), grey where it stayed within the limit you pick (6 in to 3.3 ft).
- Beside the map: the area both models cover, how much rose and dropped (area, cubic yards, biggest rise and drop), and how far apart the two models were where nothing changed.
- Models scaled from the photos' GPS are often a few feet apart sideways and many feet apart in height between visits. The planner lines them up sideways (up to 10 ft) and matches their heights on the ground that didn't change, and says how far it moved them. Both assume most of the area didn't change; with ground control on both visits you can turn them off.
- Save picture… writes the map as a PNG with the totals under it.
- Both models need a map reference (UTM in the same zone). Tested on made-up models only, not on two real builds of the same site.
