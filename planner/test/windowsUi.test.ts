import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { PART_COLORS } from "../src/ui/profile";

const read = (f: string) => readFileSync(new URL(`../${f}`, import.meta.url), "utf8");

describe("planner look", () => {
  it("shows a battery part in one color on the map, in the profile and in the parts list", () => {
    const [first, ...rest] = PART_COLORS;
    const onMap = `4], ${rest.map((c, i) => `${i + 1}, "${c}"`).join(", ")}, "${first}"]`;
    expect(read("src/ui/mapStyle.ts").split(onMap)).toHaveLength(3); // the route and its already flown stretch
    expect(read("src/ui/missionExtras.ts")).toContain(`PART_SWATCH = [${PART_COLORS.map((c) => `"${c}"`).join(", ")}]`);
  });

  it("every rail and header shortcut presses a control that exists", () => {
    const html = read("index.html"), all = html + read("src/main.ts");
    const targets = [...html.matchAll(/data-click="([^"]+)"/g)].map((m) => m[1]);
    expect(targets.length).toBeGreaterThan(0);
    for (const id of targets) expect(all).toMatch(new RegExp(`id="${id}"|\\.id="${id}"`));
  });

  it("keeps the 3D view button in the top bar at every window size", () => {
    expect(read("src/ui/styles.css")).not.toMatch(/#btn-flight3d[^{}]*\{[^}]*display:\s*none/);
  });
});
