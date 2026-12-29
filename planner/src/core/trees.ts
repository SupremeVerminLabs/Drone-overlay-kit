// Trees the pilot measured or set by hand (in the 3D view, "Tree heights"). Saved in the plan file's top-level `trees`
// and checked like any known obstacle (core/obstacles.ts), so a route that passes too close or too low gets a warning.
// They never change the route's heights by themselves.
import type { LatLon } from "./types";
import type { Obstacle } from "./obstacleTypes";

export interface ManualTree extends LatLon {
  id: string;
  /** Height above its own ground, metres. */
  heightM: number;
  /** Crown radius, metres. */
  crownM: number;
}

export const MAX_TREES = 2000;
export const MIN_TREE_M = 1;
/** The tallest trees on record are about 116 m. */
export const MAX_TREE_M = 130;
const MIN_CROWN_M = 0.5, MAX_CROWN_M = 20;

const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v));

/** Crown radius from height for a typical conifer (Popescu & Wynne 2004: width 2.5 m + 0.009 h²), 1 to 8 m. */
export const crownFromHeight = (h: number) => clamp((2.515 + 0.00901 * h * h) / 2, 1, 8);

let counter = 0;
export function newTreeId(): string {
  counter++;
  return `tree-${counter}-${Math.random().toString(36).slice(2, 7)}`;
}

/** A tree with its numbers kept inside the limits, or null when the height or place isn't a usable number. */
export function makeTree(p: LatLon, heightM: number, crownM?: number, id?: string): ManualTree | null {
  if (![p.lat, p.lon, heightM].every(Number.isFinite) || Math.abs(p.lat) > 90 || Math.abs(p.lon) > 180) return null;
  const h = clamp(heightM, MIN_TREE_M, MAX_TREE_M);
  const c = crownM != null && Number.isFinite(crownM) ? clamp(crownM, MIN_CROWN_M, MAX_CROWN_M) : crownFromHeight(h);
  return { id: id || newTreeId(), lat: p.lat, lon: p.lon, heightM: Math.round(h * 10) / 10, crownM: Math.round(c * 10) / 10 };
}

/** Trees from saved JSON (the file's `trees`, or the autosave). A damaged entry is dropped, never the whole file. */
export function parseTrees(v: unknown): ManualTree[] {
  if (!Array.isArray(v)) return [];
  const out: ManualTree[] = [];
  const ids = new Set<string>();
  for (const t of v.slice(0, MAX_TREES)) {
    if (!t || typeof t !== "object") continue;
    const o = t as Record<string, unknown>;
    const id = typeof o.id === "string" && o.id && !ids.has(o.id) ? o.id.slice(0, 64) : undefined;
    const tree = makeTree({ lat: Number(o.lat), lon: Number(o.lon) }, typeof o.heightM === "number" ? o.heightM : NaN,
      typeof o.crownM === "number" ? o.crownM : undefined, id);
    if (!tree) continue;
    ids.add(tree.id);
    out.push(tree);
  }
  return out;
}

export const writeTrees = (trees: ManualTree[]) => trees.map(({ id, lat, lon, heightM, crownM }) => ({ id, lat, lon, heightM, crownM }));

/** The pilot's trees as known obstacles for the route check (heights they set count as known). */
export function treeObstacles(trees: ManualTree[] | undefined): Obstacle[] {
  return (trees ?? []).map((t) => ({
    id: `you:${t.id}`, source: "you", kind: "tree", name: `Tree you measured, ${Math.round(t.heightM)} m`,
    heightM: t.heightM, heightKnown: true, geometry: { type: "point", p: { lat: t.lat, lon: t.lon } },
  }));
}
