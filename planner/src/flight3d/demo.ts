import { openStudio } from "./studio";
import { findTrees, type Tree } from "./trees";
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
/** The made-up forest alone: what the pretend point cloud measures. */
const forestAt = (x: number, y: number) => {
  const r = Math.hypot(x * 0.85, y);
  const ground =
    12 * Math.sin(x / 58) * Math.cos(y / 63) +
    4 * Math.sin(y / 21 + x / 52) +
    2 * Math.sin(x / 13 + y / 20) +
    31 * Math.exp(-(((x + 90) / 56) ** 2 + ((y - 78) / 50) ** 2)) -
    8 * Math.cos(r / 60) +
    8;
  const forest = Math.sin(x / 36 + y / 43) + Math.sin(y / 17) + Math.cos(x / 15);
  // Rounded crowns about 9 m apart, 5 to 17 m tall.
  return { ground, top: forest > 0.45 ? ground + 11 + 6 * Math.sin(x / 1.5) * Math.cos(y / 1.4) : null };
};
// The height map also has things that aren't trees: a fence-like wire across the valley and a row of poles, so the
// confidence slider has something to hide. The east has a pretend lidar point cloud that measures only the forest.
const sample = (x: number, y: number) => {
  const f = forestAt(x, y);
  const wire = Math.abs(y + 95) < 1.2 && x > -160 && x < 160 ? 9 : 0;
  const pole = Math.abs(((x + 400) % 30) - 15) < 1.2 && Math.abs(y - 130) < 1.2 ? 12 : 0;
  const extra = Math.max(wire, pole);
  return extra && (f.top == null || f.top < f.ground + extra) ? { ...f, top: f.ground + extra } : f;
};
const cloudBox = { x0: 20, y0: -160, x1: 170, y1: 160 };
const inCloud = (x: number, y: number) => x >= cloudBox.x0 && x <= cloudBox.x1 && y >= cloudBox.y0 && y <= cloudBox.y1;
function start() {
  openStudio({
    drone: "MINI_2",
    label: "Pine Ridge  /  practice only",
    base: [],
    seed,
    sample,
    cloudTrees: () => ({
      trees: findTrees(forestAt, cloudBox, 2).map((t) => ({ ...t, kind: "measured" as const, date: "2019-04" })),
      height: (t) => {
        if (!inCloud(t.x, t.y)) return NaN;
        const p = forestAt(t.x, t.y);
        return p.top == null ? 0 : p.top - p.ground;
      },
    }),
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
