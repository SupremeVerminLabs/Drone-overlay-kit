// Ground pictures the 3D studio can lay over its terrain. Each is one ready-made image from a public map service:
// nothing is processed here. The lidar ones are USGS 3DEP's own bare-earth shading (US only; lidar where it was flown).
import type { LatLon } from "../core/types";

const USGS = "https://basemap.nationalmap.gov/arcgis/rest/services/";
const DEM = "https://elevation.nationalmap.gov/arcgis/rest/services/3DEPElevation/ImageServer/exportImage";
const shade = (fn: string) => ({ base: DEM, extra: "&renderingRule=" + encodeURIComponent(JSON.stringify({ rasterFunction: fn })) });

export const LAYERS = {
  aerial: { label: "Aerial photo", base: "https://imagery.nationalmap.gov/arcgis/rest/services/USGSNAIPPlus/ImageServer/exportImage", extra: "" },
  lidar: { label: "Lidar shading", ...shade("Hillshade Multidirectional") },
  lidarColor: { label: "Lidar colour height", ...shade("Hillshade Elevation Tinted") },
  topo: { label: "Topo map", base: USGS + "USGSTopo/MapServer/export", extra: "" },
};
export type LayerKey = keyof typeof LAYERS;

/** One picture covering exactly the box from southwest to northeast, at most 2048 px on its longer side. */
export function layerUrl(key: LayerKey, sw: LatLon, ne: LatLon): string {
  const dLon = ne.lon - sw.lon,
    dLat = ne.lat - sw.lat,
    k = 2048 / Math.max(dLon, dLat);
  const { base, extra } = LAYERS[key];
  return `${base}?bbox=${sw.lon},${sw.lat},${ne.lon},${ne.lat}&bboxSR=4326&imageSR=4326&size=${Math.round(dLon * k)},${Math.round(dLat * k)}&format=jpg&f=image${extra}`;
}
