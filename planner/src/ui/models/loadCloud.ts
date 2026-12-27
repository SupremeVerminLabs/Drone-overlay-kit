// Opens a point cloud for the viewer: LAZ in a worker (laz-perf), LAS and PLY here.
import { readCloud, type PointCloud } from "../../core/models/pointCloud";

/** Most points the viewer keeps (spread evenly through the file). */
export const VIEW_MAX_POINTS = 4_000_000;

export async function loadCloud(name: string, bytes: Uint8Array, progress?: (f: number) => void, maxPoints = VIEW_MAX_POINTS): Promise<PointCloud> {
  if (!name.toLowerCase().endsWith(".laz")) return readCloud(name, bytes, maxPoints);
  // Inline worker, like the lidar one: the app loads from file://, where a separate worker file can't be fetched.
  const { default: LazWorker } = await import("./lazWorker?worker&inline");
  return new Promise((resolve, reject) => {
    const w: Worker = new LazWorker();
    w.onmessage = (e: MessageEvent<{ progress?: number; cloud?: PointCloud; failed?: string }>) => {
      if (e.data.progress != null) { progress?.(e.data.progress); return; }
      w.terminate();
      if (e.data.cloud) resolve(e.data.cloud); else reject(new Error(e.data.failed ?? "The LAZ file couldn't be read."));
    };
    w.onerror = (e) => { w.terminate(); reject(new Error(e.message || "The LAZ reader stopped.")); };
    w.postMessage({ bytes, maxPoints }, [bytes.buffer]);
  });
}
