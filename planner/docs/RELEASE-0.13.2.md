# DroneSurvey Planner 0.13.2

- **The camera check flight keeps your own no-fly zones, trees and measured heights.** Before, its separate mission file left them out, so neither its checks nor the saved file knew about them. If you saved a camera check with an older version, save it again before you fly it.
- **The camera check says when it is lower than planned or when heights are missing** for part of its circle. It won't save at all if the circle would pass closer to the highest thing around it than your clearance.
- **Menu names match the phone app's new menu**: Menu › Records › Flight log, and Menu › Missions › Automated sticks.
