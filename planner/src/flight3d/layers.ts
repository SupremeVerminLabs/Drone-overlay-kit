// Ground pictures the 3D studio can lay over its terrain. Each is one ready-made image from a public map service:
// nothing is processed here. The lidar ones are USGS 3DEP's own bare-earth shading (US only; lidar where it was flown).
import type { LatLon } from "../core/types";

const USGS = "https://basemap.nationalmap.gov/arcgis/rest/services/";
const DEM = "https://elevation.nationalmap.gov/arcgis/rest/services/3DEPElevation/ImageServer/exportImage";
const shade = (fn: string) => ({ base: DEM, extra: "&renderingRule=" + encodeURIComponent(JSON.stringify({ rasterFunction: fn })) });

export const LAYERS = {
  // NAIP Plus answers up to 4000 px a side (its maxImageWidth); its photos are 0.3-1 m, so the bigger picture is worth it.
  aerial: { label: "Aerial photo", base: "https://imagery.nationalmap.gov/arcgis/rest/services/USGSNAIPPlus/ImageServer/exportImage", extra: "", px: 4000 },
  lidar: { label: "Lidar shading", ...shade("Hillshade Multidirectional") },
  lidarColor: { label: "Lidar colour height", ...shade("Hillshade Elevation Tinted") },
  topo: { label: "Topo map", base: USGS + "USGSTopo/MapServer/export", extra: "" },
};
export type LayerKey = keyof typeof LAYERS;

/** One picture covering exactly the box from southwest to northeast, at most 2048 px (aerial: 4000 px, or px) on its longer side. */
export function layerUrl(key: LayerKey, sw: LatLon, ne: LatLon, px?: number): string {
  const dLon = ne.lon - sw.lon,
    dLat = ne.lat - sw.lat,
    layer: { base: string; extra: string; px?: number } = LAYERS[key],
    k = (px ?? layer.px ?? 2048) / Math.max(dLon, dLat);
  const { base, extra } = layer;
  return `${base}?bbox=${sw.lon},${sw.lat},${ne.lon},${ne.lat}&bboxSR=4326&imageSR=4326&size=${Math.round(dLon * k)},${Math.round(dLat * k)}&format=jpg&f=image${extra}`;
}

/** USGS's ready-made imagery tiles (to zoom 16, about 2 m a pixel): they come back in milliseconds, so the 3D view's
 *  aerial picture can show at once while NAIP draws the sharp one. Same tiles as the map's quick imagery. */
export const QUICK_TILES = (z: number, x: number, y: number) => `${USGS}USGSImageryOnly/MapServer/tile/${z}/${y}/${x}`;

/**
 * The 256-px web-map tiles covering the box, at the deepest zoom up to maxZoom with at most maxTiles of them, and where
 * the box sits on their mosaic (pixels, north at the top). A few km of Web Mercator is as good as straight for a picture.
 */
export function tileCover(sw: LatLon, ne: LatLon, maxZoom = 16, maxTiles = 64) {
  for (let z = maxZoom; ; z--) {
    const px = (p: LatLon) => {
      const n = 2 ** z * 256, s = Math.sin((p.lat * Math.PI) / 180);
      return { x: ((p.lon + 180) / 360) * n, y: (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * n };
    };
    const a = px({ lat: ne.lat, lon: sw.lon }), b = px({ lat: sw.lat, lon: ne.lon });
    const x0 = Math.floor(a.x / 256), y0 = Math.floor(a.y / 256), x1 = Math.floor(b.x / 256), y1 = Math.floor(b.y / 256);
    if ((x1 - x0 + 1) * (y1 - y0 + 1) <= maxTiles || z <= 1)
      return { z, x0, y0, x1, y1, crop: { left: a.x - x0 * 256, top: a.y - y0 * 256, width: b.x - a.x, height: b.y - a.y } };
  }
}
