// Models, quality check: reads OpenDroneMap's own report numbers (odm_report/stats.json, which NodeODM puts in every
// all.zip and the planner already unpacks into results/rev-N) and turns them into a plain verdict.
//
// stats.json is OpenSfM's stats (opensfm/stats.py: processing_statistics, reconstruction_statistics, gps_errors,
// gcp_errors, 3d_errors, ...) plus what ODM's odm_report stage adds: odm_processing_statistics.average_gsd (cm per
// pixel) and point_cloud_statistics (PDAL info). report.pdf is drawn from the same numbers and isn't read. Every field
// is optional here: older ODM versions leave some out, and a missing number is shown as unknown, never guessed.
// The thresholds are rules of thumb for small DJI drones (Mini 2 / Air 2 class), not a standard: see docs/MODEL_QUALITY.md.

export type Grade = "good" | "fair" | "poor" | "unknown";

export interface OdmStats {
  /** Ground detail in cm per pixel (ODM's average_gsd). */
  gsdCm: number | null;
  photosIn: number | null;
  photosUsed: number | null;
  /** Separate pieces the photos fell into; more than 1 means part of the site didn't join up. */
  components: number | null;
  reprojPx: number | null;
  /** Average number of photos that saw each matched point. */
  trackLength: number | null;
  hasGps: boolean;
  hasGcp: boolean;
  /** Average distance between where the camera ended up and its GPS tag, metres. */
  gpsErrorM: number | null;
  /** Average error at the ground markers used for control, metres (all three axes). */
  gcpErrorM: number | null;
  gcpCe90M: number | null;
  gcpLe90M: number | null;
  /** OpenSfM's own estimate of relative accuracy at 90%: sideways and height, metres. */
  relCe90M: number | null;
  relLe90M: number | null;
  areaM2: number | null;
  densePoints: number | null;
  odmTime: string | null;
}

const num = (v: unknown): number | null => (typeof v === "number" && Number.isFinite(v) ? v : null);
const obj = (v: unknown): Record<string, unknown> => (v && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : {});

/** Reads stats.json text. Throws plain words when it isn't an OpenDroneMap report. */
export function readOdmStats(text: string): OdmStats {
  let j: Record<string, unknown>;
  try { j = obj(JSON.parse(text)); } catch { throw new Error("OpenDroneMap's report file isn't readable."); }
  const rec = obj(j.reconstruction_statistics);
  if (!Object.keys(rec).length) throw new Error("This doesn't look like OpenDroneMap's report (no reconstruction numbers).");
  const gps = obj(j.gps_errors), gcp = obj(j.gcp_errors), td = obj(j["3d_errors"]);
  const odm = obj(j.odm_processing_statistics), proc = obj(j.processing_statistics);
  const pcStat = obj(j.point_cloud_statistics);
  const statistic = obj(pcStat.stats).statistic;
  const dense = pcStat.dense === false ? null : num(Array.isArray(statistic) ? obj(statistic[0]).count : null);
  const area = num(proc.area);
  return {
    gsdCm: num(odm.average_gsd) != null && num(odm.average_gsd)! > 0 ? num(odm.average_gsd) : null,
    photosIn: num(rec.initial_shots_count), photosUsed: num(rec.reconstructed_shots_count),
    components: num(rec.components),
    // Older OpenSfM wrote only "reprojection_error" (normalised, not pixels), so it isn't used as pixels.
    reprojPx: num(rec.reprojection_error_pixels),
    trackLength: num(rec.average_track_length) != null && num(rec.average_track_length)! > 0 ? num(rec.average_track_length) : null,
    hasGps: rec.has_gps === true, hasGcp: rec.has_gcp === true,
    gpsErrorM: num(gps.average_error), gcpErrorM: num(gcp.average_error), gcpCe90M: num(gcp.ce90), gcpLe90M: num(gcp.le90),
    relCe90M: num(td.ce90), relLe90M: num(td.le90),
    areaM2: area != null && area > 0 ? area : null,
    densePoints: dense,
    odmTime: typeof odm.total_time_human === "string" ? odm.total_time_human : null,
  };
}

export interface QualityRow { id: string; label: string; value: string; grade: Grade; note: string }
export interface QualityReport { grade: Grade; headline: string; goodFor: string; notFor: string | null; rows: QualityRow[] }

export const GRADE_TEXT: Record<Grade, string> = { good: "Good", fair: "Usable with care", poor: "Poor", unknown: "Unknown" };

const cmIn = (cm: number) => `${cm.toFixed(1)} cm (${(cm / 2.54).toFixed(1)} in)`;
const mFt = (m: number) => (m < 1 ? `${(m * 100).toFixed(0)} cm (${(m / 0.0254).toFixed(1)} in)` : `${m.toFixed(1)} m (${(m / 0.3048).toFixed(0)} ft)`);
const worst = (gs: Grade[]): Grade => (gs.includes("poor") ? "poor" : gs.includes("fair") ? "fair" : gs.includes("good") ? "good" : "unknown");

/** The plain verdict, from the report alone. */
export function qualityReport(s: OdmStats): QualityReport {
  const rows: QualityRow[] = [];

  // Detail: how much ground one photo pixel covers. The finest detail you can see is about twice that.
  const g = s.gsdCm;
  rows.push({ id: "detail", label: "Detail", value: g == null ? "unknown" : `${cmIn(g)} per pixel`,
    grade: g == null ? "unknown" : g <= 3 ? "good" : g <= 8 ? "fair" : "poor",
    note: g == null ? "The report has no ground detail figure (it needs photo GPS)." : `Things smaller than about ${cmIn(g * 2)} won't show clearly. Fly lower for finer detail.` });

  // Photos used: dropped photos leave holes; separate pieces mean part of the site didn't join up.
  const share = s.photosIn && s.photosUsed != null ? s.photosUsed / s.photosIn : null;
  const pieces = s.components != null && s.components > 1 ? s.components : 0;
  rows.push({ id: "photos", label: "Photos used", value: share == null ? "unknown" : `${s.photosUsed} of ${s.photosIn} (${Math.round(share * 100)}%)${pieces ? `, in ${pieces} separate pieces` : ""}`,
    grade: share == null ? "unknown" : pieces || share < 0.8 ? "poor" : share < 0.95 ? "fair" : "good",
    note: share == null ? "" : pieces ? "The photos didn't join into one model: part of the site is missing or floating. More overlap usually fixes this."
      : share < 0.95 ? "Some photos couldn't be placed, so their part of the site may have holes. Low overlap, blur, water or plain ground are the usual causes."
      : "Nearly every photo found its place." });

  // Alignment: how tightly matched points agree between photos. Pixels from OpenSfM; under 1.5 is typical of a good job.
  const r = s.reprojPx, t = s.trackLength;
  const rg: Grade = r == null ? "unknown" : r <= 1.5 ? "good" : r <= 3 ? "fair" : "poor";
  const tg: Grade = t == null ? "unknown" : t >= 3 ? "good" : t >= 2.5 ? "fair" : "poor";
  rows.push({ id: "alignment", label: "Alignment", value: [r != null ? `${r.toFixed(2)} px average mismatch` : null, t != null ? `each point seen in ${t.toFixed(1)} photos` : null].filter(Boolean).join(", ") || "unknown",
    grade: worst([rg, tg]),
    note: rg === "poor" || rg === "fair" ? "The photos agree loosely; edges may be soft or doubled. Blur and moving things (leaves, water, shadows) cause this."
      : tg === "poor" || tg === "fair" ? "Few photos see each spot, so the shape is less certain. More overlap helps."
      : r != null ? "The photos agree well with each other. This says the model is consistent, not that it is in the right place." : "" });

  // GPS fit: how far the cameras ended up from their GPS tags. Consumer GPS wanders a few metres, so this is a sanity check.
  if (s.hasGps || s.gpsErrorM != null) {
    const e = s.gpsErrorM;
    rows.push({ id: "gps", label: "Fit to photo GPS", value: e == null ? "unknown" : `${mFt(e)} average`,
      grade: e == null ? "unknown" : e <= 5 ? "good" : e <= 10 ? "fair" : "poor",
      note: e == null ? "" : e <= 5 ? "Normal for drone GPS. Positions on the map are good to a few metres, not survey grade."
        : "The cameras sit far from their GPS tags: the model may be bent or the GPS was poor. Map positions could be off by this much." });
  }

  // Ground markers: error at the markers used for control. They pulled the model into place, so this is optimistic.
  if (s.hasGcp || s.gcpErrorM != null) {
    const e = s.gcpErrorM;
    rows.push({ id: "markers", label: "Ground markers", value: e == null ? "markers given, but none were found in the photos" : `${mFt(e)} average${s.gcpCe90M != null && s.gcpLe90M != null ? ` (90% within ${mFt(s.gcpCe90M)} sideways, ${mFt(s.gcpLe90M)} in height)` : ""}`,
      grade: e == null ? "poor" : e <= 0.05 ? "good" : e <= 0.15 ? "fair" : "poor",
      note: e == null ? "Check the marker names and pixel positions in the control file." : "These markers shaped the model, so they always look better than the real accuracy. Checkpoints kept out of the build are the honest test." });
  }

  if (s.relCe90M != null && s.relLe90M != null) {
    rows.push({ id: "relative", label: "Shape accuracy (estimate)", value: `about ${mFt(s.relCe90M)} sideways, ${mFt(s.relLe90M)} in height`, grade: "unknown",
      note: "OpenDroneMap's own estimate for distances inside the model, at 90%. Not checked against anything on the ground." });
  }

  const grade = worst(rows.filter((x) => x.id !== "relative").map((x) => x.grade));
  const sized = s.hasGcp && s.gcpErrorM != null && s.gcpErrorM <= 0.15 ? "marker" : s.hasGps ? "gps" : "none";
  const uses: string[] = [];
  if (grade === "poor") uses.push("a rough look at the site");
  else {
    if (g != null) uses.push(g <= 1.5 ? "spotting cracks and small damage" : g <= 3 ? "counting things and checking roofs, fences and crops" : g <= 8 ? "site layout, stockpiles and tree canopy" : "a big-picture overview");
    uses.push(sized === "marker" ? "measurements tied to your ground markers" : sized === "gps" ? "approximate distances, areas and pile volumes (a few percent off)" : "shape only, with no real sizes (the photos had no GPS)");
  }
  const notFor = grade === "poor" ? "measuring anything"
    : sized !== "marker" ? "boundary or survey work, which needs ground markers and checkpoints"
    : g != null && g > 3 ? "spotting small damage; fly lower for that" : null;
  const headline = grade === "unknown" ? "The report has too few numbers to judge this model." : `${GRADE_TEXT[grade]}. Good enough for ${uses.join(", and for ")}.`;
  return { grade, headline, goodFor: uses.join(", and for "), notFor: grade === "unknown" ? null : notFor, rows };
}

/** Where the report sits in a revision's files, or null when the build didn't produce one (e.g. --skip-report). */
export function statsFile(files: string[]): string | null {
  return files.find((f) => /(^|\/)odm_report\/stats\.json$/i.test(f)) ?? null;
}
