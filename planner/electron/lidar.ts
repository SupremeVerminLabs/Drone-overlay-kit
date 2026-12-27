// USGS 3DEP lidar heights above ground from Microsoft's Planetary Computer, fetched here on the Windows side with the
// planner's own name as User-Agent. The page asks for an area or a tile; every address is built (and checked against
// the planetarycomputer.microsoft.com allow-list) in src/core/lidar.ts. Never throws: problems come back as plain words.
import { app, net } from "electron";
import { LidarClient, type FetchLike, type LidarItemsResult, type LidarTileResult } from "../src/core/lidar";

let client: LidarClient | null = null;

function get(): LidarClient {
  // Electron's net.fetch uses the system's proxy settings and certificate store, like the planner's other downloads.
  client ??= new LidarClient(((url, init) => net.fetch(url, init)) as FetchLike, `DroneSurveyPlanner/${app.getVersion()}`);
  return client;
}

/** Lidar collections over an area ({ west, south, east, north }, up to 0.5 degrees across). */
export async function lidarItems(bbox: unknown): Promise<LidarItemsResult> {
  try {
    return await get().items(bbox);
  } catch (e) {
    return { items: [], error: `USGS lidar couldn't be listed (${String((e as Error)?.message ?? e)}).` };
  }
}

/** One zoom-17 tile of lidar heights above ground for one collection. */
export async function lidarTile(itemId: unknown, z: unknown, x: unknown, y: unknown): Promise<LidarTileResult> {
  try {
    return await get().tile(itemId, z, x, y);
  } catch (e) {
    return { error: `A lidar tile couldn't be loaded (${String((e as Error)?.message ?? e)}).` };
  }
}
