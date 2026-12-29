import { openStudio } from "./studio";
import type { Tree } from "./trees";
// Trees set by hand in the practice view live only until the page closes.
let mine: Tree[] = [];
let n = 0;
const seed = [
  [-114, -60, 47, 35, -25],
  [-82, 30, 58, 70, -30],
  [-12, 72, 67, 120, -28],
  [67, 40, 54, 174, -32],
  [105, -58, 50, 235, -24],
].map(([x, y, h, yaw, pitch]) => ({ x, y, h, yaw, pitch }));
function start() {
  openStudio({
    drone: "MINI_2",
    label: "Pine Ridge  /  practice only",
    base: [],
    seed,
    sample: (x, y) => {
      const r = Math.hypot(x * 0.85, y);
      const ground =
        12 * Math.sin(x / 58) * Math.cos(y / 63) +
        4 * Math.sin(y / 21 + x / 52) +
        2 * Math.sin(x / 13 + y / 20) +
        31 * Math.exp(-(((x + 90) / 56) ** 2 + ((y - 78) / 50) ** 2)) -
        8 * Math.cos(r / 60) +
        8;
      const forest = Math.sin(x / 36 + y / 43) + Math.sin(y / 17) + Math.cos(x / 15);
      return { ground, top: forest > 0.45 ? ground + 11 + 6 * Math.sin(x * 71 - y * 35) : null };
    },
    myTrees: () => mine,
    setTree: (x, y, heightM, crownM, id) => {
      mine = [...mine.filter((t) => t.mine !== id), { x, y, ground: 0, top: heightM, heightM, crownM, src: null, growthM: 0, mine: id ?? `demo-${++n}` }];
    },
    removeTree: (id) => (mine = mine.filter((t) => t.mine !== id)),
    treeStatus: () => "Practice terrain: made-up trees.",
    apply: (path, pins, speed, gain) => {
      const data = {
        format: "DroneSurvey rehearsal 1",
        frame: "Synthetic east/north/up metres, clockwise heading and pitch in degrees",
        speedMps: speed,
        smoothing: gain,
        pins,
        path,
      };
      const a = document.createElement("a");
      a.href = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: "application/json" }));
      a.download = "Pine-Ridge.rehearsal.json";
      a.click();
      setTimeout(() => URL.revokeObjectURL(a.href), 3000);
    },
  });
}
document.querySelector("button")!.onclick = start;
try {
  start();
} catch {
  document.querySelector("p")!.textContent = "A desktop browser with WebGL 2 enabled is required.";
}
