// Small spherical-earth helpers. Accurate to well under a metre over a mission's few kilometres.
import type { LatLon } from "./types";

export const EARTH_R = 6371008.8;
export const rad = (d: number) => (d * Math.PI) / 180;
export const deg = (r: number) => (r * 180) / Math.PI;

/** Great-circle distance in metres. */
export function distanceM(a: LatLon, b: LatLon): number {
  const dLat = rad(b.lat - a.lat);
  const dLon = rad(b.lon - a.lon);
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(rad(a.lat)) * Math.cos(rad(b.lat)) * Math.sin(dLon / 2) ** 2;
  return 2 * EARTH_R * Math.asin(Math.min(1, Math.sqrt(h)));
}

/** Initial compass bearing from a to b, 0..360. */
export function bearingDeg(a: LatLon, b: LatLon): number {
  const y = Math.sin(rad(b.lon - a.lon)) * Math.cos(rad(b.lat));
  const x = Math.cos(rad(a.lat)) * Math.sin(rad(b.lat)) - Math.sin(rad(a.lat)) * Math.cos(rad(b.lat)) * Math.cos(rad(b.lon - a.lon));
  return normDeg(deg(Math.atan2(y, x)));
}

/** The point reached going distanceM from p on bearing bearingDeg. */
export function destination(p: LatLon, bearing: number, dist: number): LatLon {
  const d = dist / EARTH_R;
  const b = rad(bearing);
  const lat1 = rad(p.lat);
  const lon1 = rad(p.lon);
  const lat2 = Math.asin(Math.sin(lat1) * Math.cos(d) + Math.cos(lat1) * Math.sin(d) * Math.cos(b));
  const lon2 = lon1 + Math.atan2(Math.sin(b) * Math.sin(d) * Math.cos(lat1), Math.cos(d) - Math.sin(lat1) * Math.sin(lat2));
  return { lat: deg(lat2), lon: normLon(deg(lon2)) };
}

export function normDeg(d: number): number {
  const r = d % 360;
  return r < 0 ? r + 360 : r;
}

function normLon(l: number): number {
  return ((((l + 180) % 360) + 360) % 360) - 180;
}

/** Point on the straight line from a to b, t in 0..1. */
export function lerp(a: LatLon, b: LatLon, t: number): LatLon {
  return { lat: a.lat + (b.lat - a.lat) * t, lon: a.lon + (b.lon - a.lon) * t };
}

/** Local flat east/north metres around an origin (equirectangular; fine for a few km). */
export interface XY { x: number; y: number }

export function toLocal(origin: LatLon, p: LatLon): XY {
  return {
    x: rad(p.lon - origin.lon) * EARTH_R * Math.cos(rad(origin.lat)),
    y: rad(p.lat - origin.lat) * EARTH_R,
  };
}

export function fromLocal(origin: LatLon, q: XY): LatLon {
  return {
    lat: origin.lat + deg(q.y / EARTH_R),
    lon: origin.lon + deg(q.x / (EARTH_R * Math.cos(rad(origin.lat)))),
  };
}

/** Rotate a local point by angle degrees clockwise (compass sense). */
export function rotateCw(q: XY, angle: number): XY {
  const a = rad(angle);
  return { x: q.x * Math.cos(a) + q.y * Math.sin(a), y: -q.x * Math.sin(a) + q.y * Math.cos(a) };
}

export function centroid(points: LatLon[]): LatLon {
  if (points.length === 0) return { lat: 0, lon: 0 };
  const s = points.reduce((acc, p) => ({ lat: acc.lat + p.lat, lon: acc.lon + p.lon }), { lat: 0, lon: 0 });
  return { lat: s.lat / points.length, lon: s.lon / points.length };
}

/** Area of a polygon in square metres (ring need not be closed). */
export function areaM2(ring: LatLon[]): number {
  if (ring.length < 3) return 0;
  const o = centroid(ring);
  const pts = ring.map((p) => toLocal(o, p));
  let s = 0;
  for (let i = 0; i < pts.length; i++) {
    const a = pts[i];
    const b = pts[(i + 1) % pts.length];
    s += a.x * b.y - b.x * a.y;
  }
  return Math.abs(s) / 2;
}

/** Ray-casting point-in-polygon on lat/lon (ring need not be closed). */
export function pointInPolygon(p: LatLon, ring: LatLon[]): boolean {
  let inside = false;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const a = ring[i];
    const b = ring[j];
    if (a.lat > p.lat !== b.lat > p.lat && p.lon < ((b.lon - a.lon) * (p.lat - a.lat)) / (b.lat - a.lat) + a.lon) inside = !inside;
  }
  return inside;
}

/** Length of a path in metres. */
export function pathLengthM(points: LatLon[]): number {
  let s = 0;
  for (let i = 1; i < points.length; i++) s += distanceM(points[i - 1], points[i]);
  return s;
}

export interface BBox { west: number; south: number; east: number; north: number }

export function bbox(points: LatLon[], padM = 0): BBox | null {
  if (points.length === 0) return null;
  let w = Infinity, s = Infinity, e = -Infinity, n = -Infinity;
  for (const p of points) {
    w = Math.min(w, p.lon); e = Math.max(e, p.lon); s = Math.min(s, p.lat); n = Math.max(n, p.lat);
  }
  if (padM > 0) {
    const dLat = deg(padM / EARTH_R);
    const dLon = deg(padM / (EARTH_R * Math.cos(rad((s + n) / 2))));
    w -= dLon; e += dLon; s -= dLat; n += dLat;
  }
  return { west: w, south: s, east: e, north: n };
}
