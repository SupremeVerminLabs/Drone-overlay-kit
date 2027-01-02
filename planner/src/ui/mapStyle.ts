// The map's style: the raster basemaps (no keys needed) and the empty layers the planner draws into.
// Kept apart from map.ts (no MapLibre runtime import) so the style can be validated in tests.
import type { StyleSpecification } from "maplibre-gl";
import type { FeatureCollection } from "geojson";
import type { LatLon } from "../core/types";

export interface Basemap {
  id: string;
  label: string;
  tiles: string;
  /** Deepest zoom the source serves; MapLibre stretches (overzooms) its tiles beyond this. */
  maxzoom: number;
  /** Shallowest zoom it's drawn at (default 0). */
  minzoom?: number;
  /** Map pixels per tile (default 256). */
  tileSize?: number;
  attribution: string;
  /** Needs the pilot's own key and a session made at run time (ui/map.ts useGoogle), so it isn't in the starting style. */
  keyed?: boolean;
}

/** Shown in the picker in this order. The first one is the default. */
export const BASEMAPS: Basemap[] = [
  {
    // USDA/USGS NAIP orthoimagery (public domain, about 0.3-1 m per pixel, US only), drawn on the fly by an ArcGIS
    // ImageServer. Each 256-px tile asks for a 512x512 picture, so it stays sharp on high-DPI screens and at deep zoom.
    // The default since 0.11.16: free for anyone with no account, like the phone app's satellite map.
    // Speed (0.11.17): USGS draws every picture on request, often taking 10 s or timing out (HTTP 504), and 1024 px pictures
    // timed out every time in CI, so pictures stay 512 px. Below zoom 15 only USGS's quick cached imagery shows (it's as
    // sharp there), map.ts lets slow NAIP pictures wait without holding up the rest of the map, and electron/main.ts keeps
    // NAIP pictures on disk for 30 days. The address stays exactly the phone app's, so pictures USGS's web cache already
    // holds for anyone come back in milliseconds (new addresses got HTTP 504 on all 47 pictures in CI).
    id: "naip", label: "Aerial, USGS NAIP (US only, free)", maxzoom: 19, minzoom: 15, attribution: "USGS, USDA: NAIP orthoimagery",
    tiles: "https://imagery.nationalmap.gov/arcgis/rest/services/USGSNAIPPlus/ImageServer/exportImage?bbox={bbox-epsg-3857}&bboxSR=3857&imageSR=3857&size=512,512&format=jpgpng&transparent=false&f=image",
  },
  {
    // Cached worldwide imagery, sharp to zoom 19 and quick to load, for viewing online only: Esri's terms ask for an ArcGIS
    // account and forbid saving or bulk-downloading its tiles, so nothing in the planner caches it for offline use.
    id: "esri", label: "Aerial, Esri World Imagery (worldwide, online only)", maxzoom: 19, attribution: "Esri, Maxar, Earthstar Geographics",
    tiles: "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}",
  },
  {
    // Cached tiles stop at zoom 16; deeper than that they're stretched.
    id: "usgsImagery", label: "USGS Imagery (fast, lower detail)", maxzoom: 16, attribution: "USGS The National Map",
    tiles: "https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/{z}/{y}/{x}",
  },
  {
    id: "usgsTopo", label: "USGS Topo", maxzoom: 16, attribution: "USGS The National Map",
    tiles: "https://basemap.nationalmap.gov/arcgis/rest/services/USGSTopo/MapServer/tile/{z}/{y}/{x}",
  },
  {
    // Google's satellite map with the pilot's own Google Maps Platform key (ui/googleKey.ts): sharp to zoom 22 where Google
    // has it, quick, worldwide. Session and key are added to the address at run time. Never saved for offline use (Google's terms).
    id: "google", label: "Satellite, Google (your own key)", maxzoom: 22, keyed: true, attribution: "Google",
    tiles: "https://tile.googleapis.com/v1/2dtiles/{z}/{x}/{y}",
  },
  {
    id: "osm", label: "OpenStreetMap", maxzoom: 19, attribution: "© OpenStreetMap contributors",
    tiles: "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
  },
];

export const DEFAULT_BASEMAP = BASEMAPS[0].id;

/** USGS's quick cached imagery drawn under NAIP, so a NAIP tile the server fails (it answers some with HTTP 502) shows a
 *  blurrier picture instead of a hole. MapLibre GL JS doesn't retry failed tiles by itself. */
export const NAIP_UNDERLAY = "under-naip";

export const GEORGETOWN: LatLon = { lat: 38.906, lon: -120.838 };

export const empty = (): FeatureCollection => ({ type: "FeatureCollection", features: [] });

export function style(): StyleSpecification {
  const sources: StyleSpecification["sources"] = {};
  const layers: StyleSpecification["layers"] = [{ id: "bg", type: "background", paint: { "background-color": "#1b2026" } }];
  for (const b of BASEMAPS) {
    if (b.keyed) continue;
    sources[b.id] = { type: "raster", tiles: [b.tiles], tileSize: b.tileSize ?? 256, minzoom: b.minzoom ?? 0, maxzoom: b.maxzoom, attribution: b.attribution };
    if (b.id === "naip") layers.push({ id: NAIP_UNDERLAY, type: "raster", source: "usgsImagery", layout: { visibility: DEFAULT_BASEMAP === "naip" ? "visible" : "none" } });
    layers.push({ id: `base-${b.id}`, type: "raster", source: b.id, ...(b.minzoom ? { minzoom: b.minzoom } : {}), layout: { visibility: b.id === DEFAULT_BASEMAP ? "visible" : "none" } });
  }
  for (const id of ["airspace", "obstacles", "conflicts", "zones", "groundmodel", "plan", "route", "spots", "drawing", "edit", "sim", "focus"]) sources[id] = { type: "geojson", data: empty() };

  layers.push(
    {
      id: "airspace-fill", type: "fill", source: "airspace",
      paint: {
        "fill-color": ["case", ["==", ["get", "kind"], "security"], "#e53935", ["==", ["get", "ceiling"], 0], "#ff5722", "#ff9800"],
        "fill-opacity": ["case", ["==", ["get", "kind"], "security"], 0.3, 0.16],
      },
    },
    {
      id: "airspace-line", type: "line", source: "airspace",
      paint: { "line-color": ["case", ["==", ["get", "kind"], "security"], "#ff5252", "#ffb74d"], "line-width": 0.8, "line-opacity": 0.7 },
    },
    {
      id: "obstacle-fill", type: "fill", source: "obstacles", filter: ["==", ["geometry-type"], "Polygon"],
      paint: { "fill-color": ["case", ["get", "hit"], "#ff1744", "#ff8a65"], "fill-opacity": ["case", ["get", "hit"], 0.45, 0.25] },
    },
    {
      id: "obstacle-line", type: "line", source: "obstacles", filter: ["==", ["geometry-type"], "LineString"],
      layout: { "line-cap": "round" },
      paint: {
        "line-color": ["case", ["get", "hit"], "#ff1744", "#ffab40"],
        "line-width": ["case", ["get", "hit"], 3.5, 2],
        "line-dasharray": [2, 1.5],
      },
    },
    {
      id: "obstacle-point", type: "circle", source: "obstacles", filter: ["==", ["geometry-type"], "Point"],
      paint: {
        "circle-radius": ["case", ["get", "hit"], 7, 5],
        "circle-color": ["case", ["get", "hit"], "#ff1744", "#ff6d00"],
        "circle-stroke-color": "#ffffff",
        "circle-stroke-width": 1.5,
      },
    },
    // A loaded ground model's edge (File › Load ground model…): thin dashed blue.
    {
      id: "groundmodel-line", type: "line", source: "groundmodel",
      paint: { "line-color": "#9bc3d5", "line-width": 1.5, "line-dasharray": [4, 3], "line-opacity": 0.85 },
    },
    // The pilot's own zones (core/zones.ts). Told apart by more than colour: a no-fly zone is filled and dashed, a
    // keep-in zone is an unfilled solid double-width line, and each carries a text label (ui/map.ts).
    {
      id: "zone-fill", type: "fill", source: "zones", filter: ["==", ["get", "kind"], "noFly"],
      paint: { "fill-color": "#ff5252", "fill-opacity": ["case", ["get", "hit"], 0.28, 0.14] },
    },
    {
      id: "zone-line", type: "line", source: "zones",
      layout: { "line-join": "round" },
      paint: {
        "line-color": ["case", ["==", ["get", "kind"], "noFly"], "#ff8a80", "#ACC5BE"],
        "line-width": ["case", ["get", "hit"], 4, ["==", ["get", "kind"], "keepIn"], 3, 2],
        "line-dasharray": ["case", ["==", ["get", "kind"], "noFly"], ["literal", [2, 1.5]], ["literal", [1, 0]]],
      },
    },
    {
      id: "plan-fill", type: "fill", source: "plan", filter: ["==", ["geometry-type"], "Polygon"],
      paint: { "fill-color": "#B9C1BD", "fill-opacity": ["case", ["get", "sel"], 0.16, 0.08] },
    },
    {
      // The shape's edge is dashed and the route solid, each on a dark casing, so both read over pale roofs, snow and dark woods.
      id: "plan-casing", type: "line", source: "plan", filter: ["in", ["get", "kind"], ["literal", ["area", "orbit"]]],
      paint: { "line-color": "#0E1011", "line-width": ["case", ["get", "sel"], 5, 3.8], "line-opacity": 0.55 },
    },
    {
      id: "plan-outline", type: "line", source: "plan", filter: ["in", ["get", "kind"], ["literal", ["area", "orbit"]]],
      paint: { "line-color": "#B9C1BD", "line-width": ["case", ["get", "sel"], 2.5, 1.8], "line-dasharray": [2, 1.5] },
    },
    {
      id: "plan-standoff", type: "line", source: "plan", filter: ["==", ["get", "kind"], "standoff"],
      paint: { "line-color": "#80cbc4", "line-width": 1.5, "line-dasharray": [2, 2] },
    },
    {
      id: "plan-wall", type: "line", source: "plan", filter: ["==", ["get", "kind"], "wall"],
      layout: { "line-cap": "round" },
      paint: { "line-color": ["case", ["get", "sel"], "#ffab91", "#ff7043"], "line-width": ["case", ["get", "sel"], 8, 6] },
    },
    {
      id: "plan-patrol", type: "line", source: "plan", filter: ["==", ["get", "kind"], "patrol"],
      layout: { "line-join": "round", "line-cap": "round" },
      // Wide and under the route line, so the flown route stays visible on top with a taupe edge either side.
      paint: { "line-color": ["case", ["get", "sel"], "#DFD1C3", "#A99581"], "line-width": ["case", ["get", "sel"], 9, 7], "line-opacity": 0.8 },
    },
    {
      id: "plan-patrol-close", type: "line", source: "plan", filter: ["==", ["get", "kind"], "patrol-close"],
      paint: { "line-color": ["case", ["get", "sel"], "#DFD1C3", "#A99581"], "line-width": ["case", ["get", "sel"], 9, 7], "line-opacity": 0.8, "line-dasharray": [1.2, 1] },
    },
    {
      id: "route-casing", type: "line", source: "route", filter: ["in", ["get", "kind"], ["literal", ["leg", "takeoff"]]],
      layout: { "line-join": "round", "line-cap": "round" },
      paint: { "line-color": "#0E1011", "line-width": ["case", ["get", "sel"], 6.5, 5.5], "line-opacity": 0.75 },
    },
    {
      id: "route-takeoff", type: "line", source: "route", filter: ["==", ["get", "kind"], "takeoff"],
      paint: { "line-color": "#F4F5F5", "line-width": 2.5, "line-opacity": 0.9 },
    },
    {
      id: "route-line", type: "line", source: "route", filter: ["==", ["get", "kind"], "leg"],
      layout: { "line-join": "round", "line-cap": "round" },
      // Split by battery: each part after the first in its own colour (part labels on the map say which is which).
      paint: {
        "line-color": ["match", ["%", ["coalesce", ["get", "part"], 0], 4], 1, "#9BC3D5", 2, "#D4AE94", 3, "#A9CDB8", "#F4F5F5"],
        "line-width": ["case", ["get", "sel"], 3.5, 2.5],
      },
    },
    {
      // Start from spot (planner display only): the route before the picked start, dashed in its part's colour.
      id: "route-flown", type: "line", source: "route", filter: ["==", ["get", "kind"], "flown"],
      paint: {
        "line-color": ["match", ["%", ["coalesce", ["get", "part"], 0], 4], 1, "#9BC3D5", 2, "#D4AE94", 3, "#A9CDB8", "#F4F5F5"],
        "line-width": 2.5, "line-opacity": 0.7, "line-dasharray": [2, 2],
      },
    },
    {
      // Zoomed out, a scan's hundreds of photo spots would merge into a white block over the flight lines: they shrink and
      // fade there (the selected shape's spots less so), and grow to full size from zoom 17.
      id: "spots", type: "circle", source: "spots",
      paint: {
        "circle-radius": ["interpolate", ["linear"], ["zoom"],
          14, ["case", ["get", "sel"], 1.6, 0.9],
          17, ["case", ["get", "photo"], ["case", ["get", "sel"], 3.5, 2.5], 1.8]],
        "circle-color": ["case", ["get", "photo"], "#ffffff", "#9e9e9e"],
        "circle-opacity": ["interpolate", ["linear"], ["zoom"], 14, ["case", ["get", "sel"], 0.8, 0.35], 17, 1],
        "circle-stroke-color": "#212121",
        "circle-stroke-width": ["interpolate", ["linear"], ["zoom"], 14, 0, 17, 0.8],
      },
    },
    {
      id: "draw-fill", type: "fill", source: "drawing", filter: ["==", ["geometry-type"], "Polygon"],
      paint: { "fill-color": "#ffee58", "fill-opacity": 0.15 },
    },
    {
      id: "draw-line", type: "line", source: "drawing",
      paint: { "line-color": "#ffee58", "line-width": 2, "line-dasharray": [2, 1] },
    },
    {
      id: "conflict-ring", type: "circle", source: "conflicts",
      paint: {
        "circle-radius": 14,
        "circle-color": "rgba(0,0,0,0)",
        "circle-stroke-color": ["case", ["get", "overridden"], "#bdbdbd", "#ff1744"],
        "circle-stroke-width": 3,
      },
    },
    // Playback: the camera's ground footprint at the current moment (ui/playback.ts).
    {
      id: "sim-footprint-fill", type: "fill", source: "sim", filter: ["==", ["get", "kind"], "footprint"],
      paint: { "fill-color": "#d9c8b7", "fill-opacity": 0.18 },
    },
    {
      id: "sim-footprint-line", type: "line", source: "sim", filter: ["==", ["get", "kind"], "footprint"],
      paint: { "line-color": "#d9c8b7", "line-width": 1.5, "line-dasharray": ["case", ["get", "clipped"], ["literal", [2, 2]], ["literal", [1, 0]]] },
    },
    // Edit previews (before Apply): aim lines to a camera target, where moved points would go, and the target itself.
    {
      id: "edit-aim", type: "line", source: "edit", filter: ["==", ["get", "kind"], "aim"],
      paint: { "line-color": ["case", ["get", "clamped"], "#ffab40", "#f48fb1"], "line-width": 1.5, "line-dasharray": [3, 2] },
    },
    {
      id: "edit-ghost", type: "circle", source: "edit", filter: ["==", ["get", "kind"], "ghost"],
      paint: { "circle-radius": 9, "circle-color": "rgba(244,143,177,0.25)", "circle-stroke-color": "#f48fb1", "circle-stroke-width": 2 },
    },
    {
      id: "edit-target", type: "circle", source: "edit", filter: ["==", ["get", "kind"], "target"],
      paint: { "circle-radius": 8, "circle-color": "#ec407a", "circle-stroke-color": "#ffffff", "circle-stroke-width": 3 },
    },
  );
  // Review boundary (ui/heightsCard.ts): the circle, its centre, and red stretches of route outside it.
  sources.boundary = { type: "geojson", data: empty() };
  sources["boundary-out"] = { type: "geojson", data: empty() };
  layers.push(
    {
      id: "boundary-ring", type: "line", source: "boundary", filter: ["==", ["geometry-type"], "LineString"],
      paint: { "line-color": ["case", ["get", "out"], "#ff5252", "#b2ff59"], "line-width": 2, "line-dasharray": [3, 2], "line-opacity": 0.9 },
    },
    {
      id: "boundary-center", type: "circle", source: "boundary", filter: ["==", ["geometry-type"], "Point"],
      paint: { "circle-radius": 4, "circle-color": "rgba(0,0,0,0)", "circle-stroke-color": "#b2ff59", "circle-stroke-width": 2 },
    },
    {
      id: "boundary-out", type: "line", source: "boundary-out",
      layout: { "line-cap": "round", "line-join": "round" },
      paint: { "line-color": "#ff1744", "line-width": 5, "line-opacity": 0.9 },
    },
  );
  // The check last located from the Checks tab or the save review (ui/main.ts): the leg dashed in orange, its ends ringed.
  layers.push(
    {
      id: "focus-line", type: "line", source: "focus", filter: ["==", ["geometry-type"], "LineString"],
      layout: { "line-cap": "round" },
      paint: { "line-color": "#FFC15C", "line-width": 5, "line-dasharray": [1.4, 1.2] },
    },
    {
      id: "focus-point", type: "circle", source: "focus", filter: ["==", ["geometry-type"], "Point"],
      paint: { "circle-radius": 20, "circle-color": "rgba(255,174,73,0.12)", "circle-stroke-color": "#FFC15C", "circle-stroke-width": 2.5 },
    },
  );
  return { version: 8, sources, layers };
}

