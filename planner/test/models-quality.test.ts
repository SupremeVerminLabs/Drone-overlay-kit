import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import path from "node:path";
import { qualityReport, readOdmStats, statsFile } from "../src/core/models/quality";

const fixture = readFileSync(path.join(__dirname, "fixtures", "odm-stats.json"), "utf8");
const edit = (f: (j: Record<string, any>) => void) => { const j = JSON.parse(fixture); f(j); return JSON.stringify(j); };

describe("model quality check", () => {
  it("reads the numbers OpenDroneMap's report holds", () => {
    const s = readOdmStats(fixture);
    expect(s).toMatchObject({ gsdCm: 1.84, photosIn: 142, photosUsed: 141, components: 1, reprojPx: 0.8721, hasGps: true, hasGcp: false, gpsErrorM: 2.31, gcpErrorM: null, relCe90M: 0.034, densePoints: 8412377, odmTime: "40m 12s" });
  });

  it("gives a good GPS-only build a plain verdict and its limit", () => {
    const r = qualityReport(readOdmStats(fixture));
    expect(r.grade).toBe("good");
    expect(r.headline).toBe("Good. Good enough for counting things and checking roofs, fences and crops, and for approximate distances, areas and pile volumes (a few percent off).");
    expect(r.notFor).toMatch(/ground markers and checkpoints/);
    expect(r.rows.find((x) => x.id === "detail")!.value).toBe("1.8 cm (0.7 in) per pixel");
    expect(r.rows.find((x) => x.id === "photos")!.value).toBe("141 of 142 (99%)");
    expect(r.rows.some((x) => x.id === "markers")).toBe(false);
  });

  it("calls out dropped photos, split models and loose alignment", () => {
    const r = qualityReport(readOdmStats(edit((j) => { j.reconstruction_statistics.reconstructed_shots_count = 90; j.reconstruction_statistics.components = 2; j.reconstruction_statistics.reprojection_error_pixels = 2.2; })));
    expect(r.grade).toBe("poor");
    expect(r.headline).toBe("Poor. Good enough for a rough look at the site.");
    expect(r.notFor).toBe("measuring anything");
    expect(r.rows.find((x) => x.id === "photos")!.value).toMatch(/in 2 separate pieces/);
    expect(r.rows.find((x) => x.id === "alignment")!.grade).toBe("fair");
  });

  it("judges ground markers, and says they flatter the result", () => {
    const r = qualityReport(readOdmStats(edit((j) => { j.reconstruction_statistics.has_gcp = true; j.gcp_errors = { average_error: 0.031, ce90: 0.028, le90: 0.04 }; })));
    const m = r.rows.find((x) => x.id === "markers")!;
    expect(m.grade).toBe("good");
    expect(m.value).toBe("3 cm (1.2 in) average (90% within 3 cm (1.1 in) sideways, 4 cm (1.6 in) in height)");
    expect(m.note).toMatch(/Checkpoints/);
    expect(r.goodFor).toMatch(/tied to your ground markers/);
    expect(r.notFor).toBeNull();
  });

  it("shows unknown rather than guessing when numbers are missing", () => {
    const r = qualityReport(readOdmStats(JSON.stringify({ reconstruction_statistics: { components: 1, has_gps: false, has_gcp: false, reprojection_error: 0.4 } })));
    expect(r.grade).toBe("unknown");
    expect(r.rows.find((x) => x.id === "detail")!.value).toBe("unknown");
    expect(r.rows.find((x) => x.id === "alignment")!.value).toBe("unknown");
    expect(() => readOdmStats("{}")).toThrow(/doesn't look like/);
    expect(() => readOdmStats("not json")).toThrow(/isn't readable/);
  });

  it("finds the report among a revision's files", () => {
    expect(statsFile(["odm_georeferencing/odm_georeferenced_model.laz", "odm_report/stats.json", "odm_report/report.pdf"])).toBe("odm_report/stats.json");
    expect(statsFile(["odm_report/report.pdf"])).toBeNull();
  });
});
