// Building outlines for the 3D view, from OpenStreetMap through the Overpass API: only the area's box is sent. In the
// Windows app the Windows side asks (electron/overpass.ts), with the app's own name; in a browser, the page asks.
import { MAX_BUILDINGS_SPAN_DEG, OVERPASS_URL, overpassBuildingsQuery, parseBuildings, type Footprint } from "../core/osmObstacles";
import { bbox } from "../core/geo";
import type { LatLon } from "../core/types";

/** Outlines around these points (padded 150 m), or a plain reason they couldn't load. */
export async function loadBuildings(points: LatLon[]): Promise<{ footprints: Footprint[]; error?: string }> {
  const bb = bbox(points, 150);
  if (!bb) return { footprints: [] };
  if (bb.east - bb.west > MAX_BUILDINGS_SPAN_DEG || bb.north - bb.south > MAX_BUILDINGS_SPAN_DEG)
    return { footprints: [], error: "The plan is too big to draw every building (about 5 km across at most)." };
  try {
    if (window.planner?.osmBuildings) {
      const r = await window.planner.osmBuildings(bb);
      if (r.error || r.json === undefined) return { footprints: [], error: r.error ?? "No answer from OpenStreetMap." };
      return { footprints: parseBuildings(r.json) };
    }
    const res = await fetch(OVERPASS_URL, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: `data=${encodeURIComponent(overpassBuildingsQuery(bb))}`,
    });
    if (!res.ok) return { footprints: [], error: `OpenStreetMap answered ${res.status}.` };
    return { footprints: parseBuildings(await res.json()) };
  } catch (e) {
    return { footprints: [], error: `Building outlines couldn't be loaded (${(e as Error).message}).` };
  }
}
