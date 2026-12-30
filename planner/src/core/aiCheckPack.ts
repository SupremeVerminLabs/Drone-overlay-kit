// The AI check pack (File › Export AI check pack, docs/POWER_LINES.md): the mission and its power line crossings as
// files an AI assistant with web access can read, plus a ready-made prompt asking it to check the plan against the local
// terrain, imagery and real obstacles. Pure: builds the files' text; the screen zips and saves them.
import type { LatLon, Plan, RouteWaypoint } from "./types";
import { cameraSpec } from "./camera";
import type { CrossingReadout } from "./powerLines";
import { TOP_SOURCE_TEXT } from "./powerLines";

/** The prompt's fixed part. planner/docs/AI_CHECK_PROMPT.md holds the same text for reading. */
export const AI_CHECK_INSTRUCTIONS = `Use web search, maps, satellite and street-level imagery, and elevation data (for example USGS The National Map, Google Earth, OpenStreetMap, the FAA obstacle file and the power company's public maps) to check:

1. Terrain: does the ground height at the takeoff and along the route match public elevation data within a few metres? Name every spot where the route comes within 100 ft (30 m) of the ground, a ridge, a cliff or a hillside.
2. Each power line crossing: is there really a line there, and are there others near the route that the plan doesn't list? Is the top height plausible for that kind of line (voltage, tower or pole type, how many wires)? For a crossing planned under the line, is the lowest wire height plausible, and is there anything else under or beside the line (lower phone or cable wires, guy wires, trees, fences, buildings)?
3. Other obstacles near the route: towers, masts and their guy wires, wind turbines, tall trees, buildings, cranes, and anything built or grown recently.
4. Airspace and rules: controlled airspace, airports and heliports, temporary flight restrictions, parks or other places where flying is restricted. Say what the pilot should check on B4UFLY or with a LAANC provider.
5. The takeoff and landing spot: is it open, level and clear of wires and trees?

Answer with:
- A table with one row per crossing: line, does it exist, top as planned vs what you found, lowest wire as planned vs what you found, verdict (looks right / check on site / looks wrong), and why.
- A list of anything else that doesn't match the plan, each with its location (lat, lon) and what to do about it.
- What the pilot must check on site before flying, in order.

Say plainly what you couldn't check and where your information may be out of date. Don't guess a height you can't support: say you don't know.

Your answer is advice to help the pilot look. It isn't a clearance or a safety guarantee: the pilot checks the site and stays in charge of the flight.`;

export interface AiPackInput {
  plan: Plan;
  route: RouteWaypoint[];
  takeoffGroundM: number | null;
  readouts: CrossingReadout[];
  /** The line shapes to draw (from the file entries). */
  lines: Array<{ id: string; name: string; pts: LatLon[] }>;
  /** The .dsmission text and the route KML, already built. */
  missionText: string;
  kmlText: string;
  nowIso: string;
  appVersion: string;
}

const r7 = (v: number) => Math.round(v * 1e7) / 1e7;
const r1 = (v: number | null | undefined) => (v == null || !Number.isFinite(v) ? null : Math.round(v * 10) / 10);
const ftm = (m: number | null) => (m == null ? "unknown" : `${Math.round(m * 3.28084)} ft (${Math.round(m)} m)`);
const legName = (r: CrossingReadout) => (r.fromIndex < 0 ? `takeoff to spot ${r.toIndex + 1}` : `spot ${r.fromIndex + 1} to ${r.toIndex + 1}`);

/** One CSV field, quoted when it needs to be. */
function csvField(v: unknown): string {
  const s = v == null ? "" : String(v);
  return /[",\n\r]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
}

export function crossingsCsv(rs: CrossingReadout[]): string {
  const head = ["line", "line_id", "leg", "lat", "lon", "plan", "ground_m", "top_agl_m", "top_source", "top_msl_m",
    "lowest_wire_agl_m", "lowest_wire_source", "lowest_wire_msl_m", "drone_msl_m", "clearance_m", "meets_margin", "note"];
  const rows = rs.map((r) => [
    r.name, r.obstacleId, legName(r), r7(r.at.lat), r7(r.at.lon), r.plan, r1(r.heights.groundM), r1(r.heights.topAglM),
    TOP_SOURCE_TEXT[r.heights.topSource], r1(r.heights.topMslM), r1(r.heights.bottomAglM),
    bottomSourceWords(r), r1(r.heights.bottomMslM), r1(r.droneMslM),
    r1(r.clearanceM), r.ok ? "yes" : "no", [r.bypass ? "BYPASS: flies under on an estimated wire height" : "", r.lidarMeasured ? "LIDAR-MEASURED: flies under on lidar wire points the pilot treats as measured" : "", r.reason ?? ""].filter(Boolean).join("; "),
  ]);
  return [head, ...rows].map((row) => row.map(csvField).join(",")).join("\r\n") + "\r\n";
}

export function routeGeoJson(plan: Plan, route: RouteWaypoint[], takeoffGroundM: number | null): string {
  const tg = takeoffGroundM;
  const msl = (w: RouteWaypoint) => (tg != null ? r1(tg + w.altM) : null);
  const features: object[] = [];
  if (plan.takeoff) {
    features.push({ type: "Feature", geometry: { type: "Point", coordinates: [r7(plan.takeoff.lon), r7(plan.takeoff.lat)] }, properties: { kind: "takeoff", groundM: r1(tg) } });
  }
  route.forEach((w, i) => features.push({
    type: "Feature", geometry: { type: "Point", coordinates: [r7(w.lon), r7(w.lat)] },
    properties: {
      kind: "spot", spot: i + 1, altAboveTakeoffM: r1(w.altM), aboveGroundM: r1(w.aglM), groundM: r1(w.groundM), mslM: msl(w),
      photos: w.actions.filter((a) => a.type === "photo").length, added: w.added ?? null,
    },
  }));
  const path = [...(plan.takeoff ? [[r7(plan.takeoff.lon), r7(plan.takeoff.lat), r1(tg) ?? 0]] : []), ...route.map((w) => [r7(w.lon), r7(w.lat), msl(w) ?? r1(w.altM) ?? 0])];
  if (path.length >= 2) features.push({ type: "Feature", geometry: { type: "LineString", coordinates: path }, properties: { kind: "path", heights: tg != null ? "metres above sea level" : "metres above the takeoff (ground not loaded)" } });
  return JSON.stringify({ type: "FeatureCollection", features }, null, 1);
}

export function powerLinesGeoJson(input: Pick<AiPackInput, "readouts" | "lines">): string {
  const features: object[] = [];
  for (const l of input.lines) {
    const rs = input.readouts.filter((r) => r.obstacleId === l.id);
    const h = rs[0]?.heights;
    features.push({
      type: "Feature", geometry: { type: "LineString", coordinates: l.pts.map((p) => [r7(p.lon), r7(p.lat)]) },
      properties: { kind: "line", id: l.id, name: l.name, topAboveGroundM: r1(h?.topAglM), topSource: h ? TOP_SOURCE_TEXT[h.topSource] : null, lowestWireAboveGroundM: r1(h?.bottomAglM ?? null) },
    });
  }
  for (const r of input.readouts) {
    features.push({
      type: "Feature", geometry: { type: "Point", coordinates: [r7(r.at.lon), r7(r.at.lat)] },
      properties: { kind: "crossing", line: r.name, leg: legName(r), plan: r.plan, droneMslM: r1(r.droneMslM), topMslM: r1(r.heights.topMslM), lowestWireMslM: r1(r.heights.bottomMslM), clearanceM: r1(r.clearanceM), meetsMargin: r.ok },
    });
  }
  return JSON.stringify({ type: "FeatureCollection", features }, null, 1);
}

/** The prompt for the AI: what the files are, the mission's facts, the crossings in words, then the fixed instructions. */
export function aiPrompt(input: AiPackInput): string {
  const { plan, route, takeoffGroundM: tg, readouts } = input;
  const drone = cameraSpec(plan.drone).label;
  const t = plan.takeoff;
  const lines: string[] = [
    "# Check this drone mission against the real world",
    "",
    `You are checking a drone mission made in DroneSurvey Planner ${input.appVersion} for a ${drone}. The files with this prompt describe it:`,
    "",
    "- `mission.dsmission`: the whole plan (JSON). Each spot's `altM` is metres above the takeoff point, `aglM` above the ground under it, `groundM` the ground above sea level.",
    "- `route.geojson` and `route.kml`: the takeoff and every spot in flying order, with heights.",
    "- `powerlines.geojson`: each power line or cable the route crosses, and each crossing, with the heights the planner used.",
    "- `crossings.csv`: one row per crossing: where, the line's top and lowest wire, how the pilot chose to cross, and the planned clearance.",
    "",
    "## The mission",
    "",
    `- Name: ${plan.name || "(no name)"}`,
    t ? `- Takeoff: ${r7(t.lat)}, ${r7(t.lon)}, ground ${tg != null ? `${Math.round(tg)} m above sea level` : "height not loaded"}` : "- Takeoff: not set",
    `- Spots: ${route.length}; highest ${ftm(route.length ? Math.max(...route.map((w) => w.altM)) : null)} above the takeoff`,
    `- Planned: ${input.nowIso.slice(0, 10)}`,
    "",
    "## Power line crossings as planned",
    "",
  ];
  if (!readouts.length) lines.push("The planner found no power line crossings on this route. Check whether that's right.");
  for (const r of readouts) {
    const h = r.heights;
    const plan2 = r.plan === "over" ? "fly over" : r.plan === "under" ? "fly under" : "no plan (warning only)";
    const bottom = h.bottomAglM != null ? `${ftm(h.bottomAglM)} (${bottomSourceWords(r)})` : "not measured";
    const drone2 = r.droneMslM != null ? `drone at ${Math.round(r.droneMslM)} m above sea level` : "drone height unknown";
    const clear = r.clearanceM == null ? "clearance unknown" : r.plan === "under" ? `${ftm(r.clearanceM)} below the lowest wire` : `${ftm(r.clearanceM)} above the top`;
    lines.push(`- ${r.name} (${r.obstacleId}), ${legName(r)}, at ${r7(r.at.lat)}, ${r7(r.at.lon)}: ${plan2}. Top ${ftm(h.topAglM)} above the ground (${TOP_SOURCE_TEXT[h.topSource]}); lowest wire ${bottom}; ${drone2}, ${clear}.${r.bypass ? " BYPASS: the pilot chose to fly under on an estimated wire height; check this crossing most carefully." : ""}${r.lidarMeasured ? " LIDAR-MEASURED: the pilot treats the lidar wire points as a measured lowest wire (no bypass); lidar can miss thin lower wires, so check this crossing carefully." : ""}${r.reason ? ` Not planned: ${r.reason}` : ""}`);
  }
  lines.push("", "## What to check", "", AI_CHECK_INSTRUCTIONS, "");
  return lines.join("\n");
}

/** Every file of the pack by name. */
export function aiCheckPackFiles(input: AiPackInput): Record<string, string> {
  return {
    "PROMPT.md": aiPrompt(input),
    "mission.dsmission": input.missionText,
    "route.geojson": routeGeoJson(input.plan, input.route, input.takeoffGroundM),
    "route.kml": input.kmlText,
    "powerlines.geojson": powerLinesGeoJson(input),
    "crossings.csv": crossingsCsv(input.readouts),
  };
}

/** Where a crossing's lowest wire came from, in plain words (an estimate never reads as a measurement). */
function bottomSourceWords(r: CrossingReadout): string {
  switch (r.heights.bottomSource) {
    case "manual": return "pilot's measurement";
    case "lidar": return `lidar wire points, ${r.bottomTrust === "lidar-measured" ? "treated as measured by the pilot" : "an estimate not a measurement"}${r.lidarSurvey ? ` (${r.lidarSurvey}${r.lidarYear ? `, ${r.lidarYear}` : ""}${r.lidarPoints != null ? `, ${r.lidarPoints} points` : ""})` : ""}`;
    case "estimate": return "pilot's estimate, not measured";
    default: return "not measured";
  }
}
