// Matches camera check photo pairs off the page's thread (core/cameraCheck.ts matchPairJob), so the planner stays usable
// while a hundred pairs are matched. Receives plain data, sends back each pair's points as x, y, z triples.
import { matchPairJob, type CameraPrep, type PairJob } from "../core/cameraCheck";

self.onmessage = (e: MessageEvent<{ views: CameraPrep["views"]; pairs: PairJob[] }>) => {
  const { views, pairs } = e.data;
  pairs.forEach((job, k) => {
    let xyz: Float32Array;
    try {
      const pts = matchPairJob({ views }, job);
      xyz = new Float32Array(pts.length * 3);
      pts.forEach((p, i) => { xyz[3 * i] = p.x; xyz[3 * i + 1] = p.y; xyz[3 * i + 2] = p.z; });
    } catch { xyz = new Float32Array(0); }
    self.postMessage({ k, xyz }, { transfer: [xyz.buffer] });
  });
  self.postMessage({ done: true });
};
