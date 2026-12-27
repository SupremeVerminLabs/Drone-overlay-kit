// Universal Transverse Mercator, forward (lat/lon to easting/northing) and inverse, with Krüger's series to the third
// order of n (better than a millimetre inside a zone). Used to read lidar ground models delivered in UTM metres.
// NAD83 (GRS 80) and WGS 84 use ellipsoids that differ by less than a millimetre here; the datums themselves differ by
// about 1-2 m in the US, which is ignored (well under the size of a lidar ground model's pixel for this use).
import type { LatLon } from "./types";
import { deg, rad } from "./geo";

export interface Ellipsoid { a: number; f: number }
export const WGS84: Ellipsoid = { a: 6378137, f: 1 / 298.257223563 };
export const GRS80: Ellipsoid = { a: 6378137, f: 1 / 298.257222101 };

const K0 = 0.9996;
const E0 = 500000;
const N0_SOUTH = 10000000;

interface Series { A: number; alpha: number[]; beta: number[]; delta: number[]; e: number }

const cache = new Map<Ellipsoid, Series>();
function series(el: Ellipsoid): Series {
  const hit = cache.get(el);
  if (hit) return hit;
  const n = el.f / (2 - el.f);
  const n2 = n * n, n3 = n2 * n;
  const s: Series = {
    A: (el.a / (1 + n)) * (1 + n2 / 4 + (n2 * n2) / 64),
    alpha: [n / 2 - (2 * n2) / 3 + (5 * n3) / 16, (13 * n2) / 48 - (3 * n3) / 5, (61 * n3) / 240],
    beta: [n / 2 - (2 * n2) / 3 + (37 * n3) / 96, n2 / 48 + n3 / 15, (17 * n3) / 480],
    delta: [2 * n - (2 * n2) / 3 - 2 * n3, (7 * n2) / 3 - (8 * n3) / 5, (56 * n3) / 15],
    e: (2 * Math.sqrt(n)) / (1 + n),
  };
  cache.set(el, s);
  return s;
}

/** Central meridian of a UTM zone, degrees. */
export const zoneMeridian = (zone: number) => zone * 6 - 183;

/** Easting and northing (metres) of a point in the given UTM zone. */
export function toUtm(p: LatLon, zone: number, south: boolean, el: Ellipsoid = WGS84): { e: number; n: number } {
  const s = series(el);
  const phi = rad(p.lat);
  const dl = rad(p.lon - zoneMeridian(zone));
  const sinPhi = Math.sin(phi);
  const t = Math.sinh(Math.atanh(sinPhi) - s.e * Math.atanh(s.e * sinPhi));
  const xi = Math.atan2(t, Math.cos(dl));
  const eta = Math.atanh(Math.sin(dl) / Math.sqrt(1 + t * t));
  let x = eta, y = xi;
  for (let j = 1; j <= 3; j++) {
    x += s.alpha[j - 1] * Math.cos(2 * j * xi) * Math.sinh(2 * j * eta);
    y += s.alpha[j - 1] * Math.sin(2 * j * xi) * Math.cosh(2 * j * eta);
  }
  return { e: E0 + K0 * s.A * x, n: (south ? N0_SOUTH : 0) + K0 * s.A * y };
}

/** Latitude and longitude of a UTM easting and northing. */
export function fromUtm(e: number, n: number, zone: number, south: boolean, el: Ellipsoid = WGS84): LatLon {
  const s = series(el);
  const xi = (n - (south ? N0_SOUTH : 0)) / (K0 * s.A);
  const eta = (e - E0) / (K0 * s.A);
  let xi1 = xi, eta1 = eta;
  for (let j = 1; j <= 3; j++) {
    xi1 -= s.beta[j - 1] * Math.sin(2 * j * xi) * Math.cosh(2 * j * eta);
    eta1 -= s.beta[j - 1] * Math.cos(2 * j * xi) * Math.sinh(2 * j * eta);
  }
  const chi = Math.asin(Math.sin(xi1) / Math.cosh(eta1));
  let phi = chi;
  for (let j = 1; j <= 3; j++) phi += s.delta[j - 1] * Math.sin(2 * j * chi);
  const lon = zoneMeridian(zone) + deg(Math.atan2(Math.sinh(eta1), Math.cos(xi1)));
  return { lat: deg(phi), lon };
}
