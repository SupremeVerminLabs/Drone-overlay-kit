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
/** A small aerial picture shown while the big one loads: USGS draws it in a fraction of the time. */
export const QUICK_PX = 1024;

/** One picture covering exactly the box from southwest to northeast, at most 2048 px (aerial: 4000 px, or px) on its longer side. */
export function layerUrl(key: LayerKey, sw: LatLon, ne: LatLon, px?: number): string {
  const dLon = ne.lon - sw.lon,
    dLat = ne.lat - sw.lat,
    layer: { base: string; extra: string; px?: number } = LAYERS[key],
    k = (px ?? layer.px ?? 2048) / Math.max(dLon, dLat);
  const { base, extra } = layer;
  return `${base}?bbox=${sw.lon},${sw.lat},${ne.lon},${ne.lat}&bboxSR=4326&imageSR=4326&size=${Math.round(dLon * k)},${Math.round(dLat * k)}&format=jpg&f=image${extra}`;
}
