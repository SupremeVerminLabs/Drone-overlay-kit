// Models, analysis exports (W16): the sidecar written next to copied analysis files, saying where each product came
// from (photogrammetry, lidar or a terrain grid: a file's extension doesn't tell), its reference and units, the scale
// it can claim, checkpoint results or an explicit "unknown", what was done, its limits and credits. Never added to a
// keepsake export.

export type Acquisition = "photogrammetry" | "lidar" | "terrain grid" | "unknown";

export interface ProductRecord { file: string; bytes: number; kind: string; acquisition: Acquisition; reference: string; heights: string; units: "metres"; noData: string }

export interface ProvenanceInput {
  project: string;
  revision: number | null;
  createdAt: string;
  scale: string;
  products: ProductRecord[];
  sources: Array<{ name: string; acquisition: Acquisition; date: string | null; credit: string }>;
  checkpoints: { status: "measured"; rmseM: number; count: number; note: string } | { status: "unknown"; note: string };
  alignment: string;
  operations: string[];
}

export const PROCESSOR_CREDIT = "Built with OpenDroneMap (NodeODM), open-source photogrammetry software (AGPL-3.0).";

export const MODEL_LIMITS = [
  "Photo models show only surfaces at least two cameras saw. Gaps under trees, in shadow, on water and on vertical faces are left as gaps.",
  "A photo-derived LAZ or GeoTIFF is still photogrammetry, not lidar.",
  "Approximate scale comes from the photos' GPS and isn't survey accuracy.",
];

export function provenanceJson(p: ProvenanceInput): string {
  return JSON.stringify({
    schema: "dronesurvey-provenance", version: 1,
    project: p.project, revision: p.revision, createdAt: p.createdAt, createdBy: "DroneSurvey Planner",
    scale: p.scale, products: p.products, sources: p.sources, checkpoints: p.checkpoints, alignment: p.alignment,
    operations: p.operations, limits: MODEL_LIMITS, credits: [PROCESSOR_CREDIT, ...new Set(p.sources.map((s) => s.credit).filter(Boolean))],
    private: "These files can show where the place is. Share them only with people you'd show the location to.",
  }, null, 2);
}

/** What a result file is, from its path in the processor's output. */
export function productKind(path: string): { kind: string; acquisition: Acquisition } | null {
  const p = path.toLowerCase();
  if (/odm_georeferenced_model\.(laz|las)$/.test(p) || /point_cloud\.ply$/.test(p)) return { kind: "point cloud", acquisition: "photogrammetry" };
  if (/odm_orthophoto\.tif$/.test(p)) return { kind: "overhead picture (orthophoto)", acquisition: "photogrammetry" };
  if (/dsm\.tif$/.test(p)) return { kind: "top-surface heights (DSM)", acquisition: "photogrammetry" };
  if (/dtm\.tif$/.test(p)) return { kind: "photo ground estimate (not bare earth under trees)", acquisition: "photogrammetry" };
  if (/odm_textured_model(_geo)?\.(obj|mtl)$/.test(p) || /odm_textured_model.*\.(png|jpg)$/.test(p)) return { kind: "textured mesh", acquisition: "photogrammetry" };
  if (/report\.pdf$/.test(p)) return { kind: "processing report", acquisition: "photogrammetry" };
  return null;
}
