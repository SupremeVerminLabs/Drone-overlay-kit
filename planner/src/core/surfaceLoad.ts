// Which lidar tiles a plan needs: the box around its points padded by the buffer, the zoom-17 tiles under it, and the
// lidar collections (items) that cover each tile. Pure, so the loader's sums are unit tested.
import type { LatLon } from "./types";
import { bbox, type BBox } from "./geo";
import { lonLatToTile, tileToLonLat } from "./elevation";
import { DEFAULT_SURFACE_BUFFER_M, SURFACE_STEP_M, SURFACE_ZOOM } from "./surface";

/** Most tile downloads (tiles x collections covering them) one load may make. Over this, the plan is too big. */
export const MAX_SURFACE_FETCHES = 600;
/** Lidar tiles kept in memory at most; past this the old ones are dropped before a new load. */
export const MAX_SURFACE_TILES_KEPT = 1500;

export interface TileRange { x0: number; x1: number; y0: number; y1: number; count: number }

/** How far past the plan's points lidar is loaded: the buffer, half a leg step and the disk grid, plus a little. */
export function surfacePadM(bufferM: number | undefined): number {
  const b = bufferM != null && Number.isFinite(bufferM) && bufferM >= 0 ? bufferM : DEFAULT_SURFACE_BUFFER_M;
  return b + SURFACE_STEP_M / 2 + 6;
}

/** The padded box around the points, or null with no points. */
export function surfaceBox(points: LatLon[], bufferM: number | undefined): BBox | null {
  return bbox(points, surfacePadM(bufferM));
}

/** The tiles under a box at a zoom. */
export function tileRange(bb: BBox, zoom = SURFACE_ZOOM): TileRange {
  const nw = lonLatToTile(bb.north, bb.west, zoom);
  const se = lonLatToTile(bb.south, bb.east, zoom);
  const x0 = Math.floor(nw.x), x1 = Math.floor(se.x), y0 = Math.floor(nw.y), y1 = Math.floor(se.y);
  return { x0, x1, y0, y1, count: (x1 - x0 + 1) * (y1 - y0 + 1) };
}

/** A tile's box. */
export function tileBox(x: number, y: number, zoom = SURFACE_ZOOM): BBox {
  const nw = tileToLonLat(x, y, zoom), se = tileToLonLat(x + 1, y + 1, zoom);
  return { west: nw.lon, north: nw.lat, east: se.lon, south: se.lat };
}

/** True when an item's [w, s, e, n] box overlaps the tile. */
export function itemCoversTile(itemBbox: [number, number, number, number], x: number, y: number, zoom = SURFACE_ZOOM): boolean {
  const t = tileBox(x, y, zoom);
  const [w, s, e, n] = itemBbox;
  return w < t.east && e > t.west && s < t.north && n > t.south;
}

export interface SurfaceFetch { itemId: string; x: number; y: number }

/**
 * Every (item, tile) download a load needs, and the tiles no item covers. tooBig when the tiles or downloads pass
 * MAX_SURFACE_FETCHES. `have` skips downloads already in memory ("item x/y").
 */
export function planSurfaceFetches(range: TileRange, items: Array<{ id: string; bbox: [number, number, number, number] }>, have: ReadonlySet<string> = new Set(), zoom = SURFACE_ZOOM):
  { fetches: SurfaceFetch[]; perTile: Map<string, string[]>; tooBig: boolean } {
  const perTile = new Map<string, string[]>();
  const fetches: SurfaceFetch[] = [];
  if (range.count > MAX_SURFACE_FETCHES) return { fetches, perTile, tooBig: true };
  for (let x = range.x0; x <= range.x1; x++) for (let y = range.y0; y <= range.y1; y++) {
    const ids = items.filter((it) => itemCoversTile(it.bbox, x, y, zoom)).map((it) => it.id);
    perTile.set(`${x}/${y}`, ids);
    for (const id of ids) if (!have.has(`${id} ${x}/${y}`)) fetches.push({ itemId: id, x, y });
    if (fetches.length > MAX_SURFACE_FETCHES) return { fetches: [], perTile, tooBig: true };
  }
  return { fetches, perTile, tooBig: false };
}

/** Lidar source id for an item. */
export const lidarSourceId = (itemId: string) => `lidar:${itemId}`;

/** Plain label for an item: "USGS 3DEP lidar, CA_NoCAL_Wildfires_B5b_2018". */
export function lidarLabel(it: { id: string; usgsId: string | null }): string {
  return `USGS 3DEP lidar, ${it.usgsId || it.id}`;
}
