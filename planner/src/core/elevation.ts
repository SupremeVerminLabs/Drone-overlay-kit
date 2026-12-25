// Ground height (metres above sea level) from AWS Terrain Tiles, the free public "Terrarium" elevation tiles.
// No account or key is needed. In the US the detailed zooms come from USGS 3DEP: it is the same data USGS 3DEP
// 1/3 arc-second (about 10 m) provides, packed into map tiles.
//
// Each tile is a 256 x 256 PNG where every pixel's colour encodes a height. Decoding the PNG to pixels needs a browser
// (canvas / createImageBitmap), so this file takes a fetchTile function that returns raw RGBA pixels; the app supplies
// one, the tests supply fake tiles. Lookups are synchronous once tiles are loaded, so the route builder can call them
// for thousands of spots without waiting.
import { bbox, rad, deg } from "./geo";
import type { ElevationFn, LatLon } from "./types";

export const TERRARIUM_URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png";
export const ELEVATION_SOURCE = "AWS Terrain Tiles (USGS 3DEP in the US)";

/** The web address of one Terrarium tile. */
export function terrariumUrl(z: number, x: number, y: number): string {
  return TERRARIUM_URL.replace("{z}", String(z)).replace("{x}", String(x)).replace("{y}", String(y));
}

/** Height in metres from one Terrarium pixel's red, green and blue values. */
export function decodeTerrarium(r: number, g: number, b: number): number {
  return r * 256 + g + b / 256 - 32768;
}

/** Web Mercator stops at about 85.05 degrees north and south. */
const MAX_LAT = 85.05112878;

/** Which tile a spot is in at zoom z, as fractional tile numbers (the fraction is the position inside the tile). */
export function lonLatToTile(lat: number, lon: number, z: number): { x: number; y: number } {
  const n = 2 ** z;
  const la = rad(Math.max(-MAX_LAT, Math.min(MAX_LAT, lat)));
  return {
    x: ((lon + 180) / 360) * n,
    y: ((1 - Math.log(Math.tan(la) + 1 / Math.cos(la)) / Math.PI) / 2) * n,
  };
}

/** The north-west corner of tile (x, y) at zoom z, or any fractional tile position. */
export function tileToLonLat(x: number, y: number, z: number): LatLon {
  const n = 2 ** z;
  return { lon: (x / n) * 360 - 180, lat: deg(Math.atan(Math.sinh(Math.PI * (1 - (2 * y) / n)))) };
}

/** Raw pixels of one tile: RGBA, 4 bytes per pixel, rows from the top (north). */
export interface TilePixels {
  width: number;
  height: number;
  data: Uint8ClampedArray | Uint8Array;
}

export type FetchTile = (z: number, x: number, y: number) => Promise<TilePixels | null>;

/** Most tiles one prefetch will load. At zoom 14 that is roughly an 8 x 8 km area in mid latitudes. */
export const MAX_TILES_PER_PREFETCH = 64;
const CONCURRENCY = 6;

/** Keeps loaded elevation tiles in memory and answers "how high is the ground here?". */
export class ElevationCache {
  private tiles = new Map<string, TilePixels>();
  private inFlight = new Map<string, Promise<boolean>>();

  constructor(private readonly fetchTile: FetchTile, readonly zoom = 14) {}

  private key(x: number, y: number) {
    return `${this.zoom}/${x}/${y}`;
  }

  /**
   * Loads every tile covering the points' bounding box, padded by padM metres. Tiles already loaded are skipped.
   * A tile that fails to load is counted in `failed` rather than stopping the rest.
   * Throws a plain-English error when the area would need more than 64 tiles.
   */
  async prefetch(points: LatLon[], padM = 100): Promise<{ loaded: number; failed: number }> {
    const bb = bbox(points, padM);
    if (!bb) return { loaded: 0, failed: 0 };
    const n = 2 ** this.zoom;
    const nw = lonLatToTile(bb.north, bb.west, this.zoom);
    const se = lonLatToTile(bb.south, bb.east, this.zoom);
    const x0 = Math.max(0, Math.floor(nw.x)), x1 = Math.min(n - 1, Math.floor(se.x));
    const y0 = Math.max(0, Math.floor(nw.y)), y1 = Math.min(n - 1, Math.floor(se.y));
    const count = (x1 - x0 + 1) * (y1 - y0 + 1);
    if (count > MAX_TILES_PER_PREFETCH) {
      throw new Error(
        `This area is too big to load ground heights for at once (it needs ${count} map tiles; the limit is ${MAX_TILES_PER_PREFETCH}). Make the area smaller or split it into several missions.`,
      );
    }
    const todo: [number, number][] = [];
    for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) if (!this.tiles.has(this.key(x, y))) todo.push([x, y]);

    let loaded = 0, failed = 0, next = 0;
    const worker = async () => {
      while (next < todo.length) {
        const [x, y] = todo[next++];
        if (await this.loadOne(x, y)) loaded++;
        else failed++;
      }
    };
    await Promise.all(Array.from({ length: Math.min(CONCURRENCY, todo.length) }, worker));
    return { loaded, failed };
  }

  /** Loads one tile, sharing the request if another prefetch is already loading it. True when it loaded. */
  private loadOne(x: number, y: number): Promise<boolean> {
    const k = this.key(x, y);
    const pending = this.inFlight.get(k);
    if (pending) return pending;
    const p = (async () => {
      try {
        const t = await this.fetchTile(this.zoom, x, y);
        if (!t || t.width <= 0 || t.height <= 0 || t.data.length < t.width * t.height * 4) return false;
        this.tiles.set(k, t);
        return true;
      } catch {
        return false;
      } finally {
        this.inFlight.delete(k);
      }
    })();
    this.inFlight.set(k, p);
    return p;
  }

  /** True when the tile under this spot is loaded. */
  has(p: LatLon): boolean {
    const t = lonLatToTile(p.lat, p.lon, this.zoom);
    return this.tiles.has(this.key(Math.floor(t.x), Math.floor(t.y)));
  }

  /**
   * Ground height at a spot in metres above sea level, blended from the four nearest pixels (bilinear).
   * Near a tile's edge it borrows pixels from the neighbouring tile when that is loaded, otherwise it uses the edge
   * pixel. Returns null when the spot's own tile isn't loaded.
   */
  lookup(p: LatLon): number | null {
    const t = lonLatToTile(p.lat, p.lon, this.zoom);
    const tx = Math.floor(t.x), ty = Math.floor(t.y);
    const home = this.tiles.get(this.key(tx, ty));
    if (!home) return null;
    const W = home.width, H = home.height;
    // Pixel centres sit at half-pixel positions, so shift by 0.5 before finding the four neighbours.
    const gx = t.x * W - 0.5, gy = t.y * H - 0.5;
    const i0 = Math.floor(gx), j0 = Math.floor(gy);
    const fx = gx - i0, fy = gy - j0;
    const h00 = this.pixel(i0, j0, tx, ty, home);
    const h10 = this.pixel(i0 + 1, j0, tx, ty, home);
    const h01 = this.pixel(i0, j0 + 1, tx, ty, home);
    const h11 = this.pixel(i0 + 1, j0 + 1, tx, ty, home);
    return (h00 * (1 - fx) + h10 * fx) * (1 - fy) + (h01 * (1 - fx) + h11 * fx) * fy;
  }

  /** Height of the pixel at global pixel column i, row j; falls back to the home tile's edge when the neighbour is missing. */
  private pixel(i: number, j: number, homeX: number, homeY: number, home: TilePixels): number {
    const W = home.width, H = home.height;
    const n = 2 ** this.zoom;
    let tileX = Math.floor(i / W), tileY = Math.floor(j / H);
    let tile: TilePixels | undefined = home;
    if (tileX !== homeX || tileY !== homeY) {
      const wrappedX = ((tileX % n) + n) % n; // across the 180° line
      tile = tileY >= 0 && tileY < n ? this.tiles.get(this.key(wrappedX, tileY)) : undefined;
      if (!tile || tile.width !== W || tile.height !== H) {
        tile = home;
        tileX = homeX;
        tileY = homeY;
      }
    }
    const li = Math.min(W - 1, Math.max(0, i - tileX * W));
    const lj = Math.min(H - 1, Math.max(0, j - tileY * H));
    const o = (lj * W + li) * 4;
    return decodeTerrarium(tile.data[o], tile.data[o + 1], tile.data[o + 2]);
  }

  /** The lookup as a plain function, for code that takes an ElevationFn. */
  lookupFn(): ElevationFn {
    return (p) => this.lookup(p);
  }

  /** Forgets every loaded tile. */
  clear(): void {
    this.tiles.clear();
  }
}
