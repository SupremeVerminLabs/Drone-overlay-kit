// The synthetic Windows -> Android fixture: the test pattern around a made-up centre (40.0000, -105.0000) on gently
// sloping made-up ground, built with the planner core. This test keeps the copies (test/fixtures, docs/fixtures) in step;
// run with UPDATE_FIXTURES=1 to rewrite them. docs/INTERCHANGE.md records the Android parser's output for this file.
import { describe, it, expect } from "vitest";
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { testPatternPlan } from "../src/core/testPattern";
import { buildMissionFile, parseMissionFile, serializeMission } from "../src/core/missionFile";
import { computeMission } from "../src/ui/compute";
import { toLocal } from "../src/core/geo";
import type { ElevationFn, LatLon } from "../src/core/types";

const C: LatLon = { lat: 40.0, lon: -105.0 };
/** Made-up ground: 1600 m at the centre, rising 1 m every 10 m north. */
const ground: ElevationFn = (q) => 1600 + toLocal(C, q).y / 10;

export function fixtureText(): string {
  const p = testPatternPlan(C, "Basic test pattern (synthetic)");
  p.items[0].id = "test-pattern-1";
  const c = computeMission(p, ground, []);
  const file = buildMissionFile(p, c.route, c.est, "0.3.0", "2026-12-25T00:00:00Z", c.takeoffGroundM);
  return serializeMission(file) + "\n";
}

const PATHS = ["test/fixtures/test-pattern-synthetic.dsmission", "docs/fixtures/test-pattern-synthetic.dsmission"].map((p) => resolve(__dirname, "..", p));

describe("synthetic test-pattern fixture", () => {
  const text = fixtureText();
  if (process.env.UPDATE_FIXTURES) for (const p of PATHS) writeFileSync(p, text);

  it("matches the committed copies", () => {
    for (const p of PATHS) {
      expect(existsSync(p), p).toBe(true);
      expect(readFileSync(p, "utf8")).toBe(text);
    }
  });

  it("reopens to the same five spots, terrain follow on, with its boundary", () => {
    const r = parseMissionFile(text);
    expect(r.route).toHaveLength(5);
    expect(r.plan.settings.terrainFollow).toBe(true);
    expect(r.plan.settings.reviewBoundary).toEqual({ center: C, radiusM: 30.48 });
    expect(r.route[1].altM).toBeCloseTo(45.72 + 1.2192, 2); // 12.192 m north: ground 1.22 m higher
    expect(r.route.map((w) => w.actions)).toEqual(Array(5).fill([{ type: "hover", seconds: 5 }]));
  });
});
