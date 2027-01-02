// The Mission tab's extra blocks: split by battery (with a summary per part), the pilot's own no-fly and keep-in zones
// (draw, rename, change kind, floor and ceiling, size, delete), and the ground model loaded from a GeoTIFF.
// The logic lives in core/split.ts, core/zones.ts and core/geotiff.ts; this file only shows it and edits the plan.
import { phoneDoneWords, phoneResumeIndex, type PhoneProgress } from "../core/phoneProgress";
import type { LatLon, Plan, PlanZone } from "../core/types";
import type { Computed } from "./compute";
import type { Store } from "./state";
import { btn, h, tip } from "./dom";
import { entryText, entryUnit, fmtClockShort, fmtEntry, fromEntry } from "./units";
import { defaultPartTimeS, partOfIndex, startIndex, MAX_PART_S, MIN_PART_S, type SplitResult, type StartPick } from "../core/split";
import { icon } from "./icons";
import { MAX_ZONE_HEIGHT_M, MAX_ZONE_RADIUS_M, MIN_ZONE_RADIUS_M, ZONE_DISCLAIMER, zoneHeightText, zoneOverrideId } from "../core/zones";

/** What main tells this panel about the loaded ground model (null when none is loaded). */
export interface GroundModelInfo {
  name: string;
  pixelM: number;
  filled: number;
  minM: number;
  maxM: number;
  crsLabel: string;
  /** Route spots (and the takeoff) the model doesn't cover: the online tiles are used there. */
  outside: number;
  total: number;
}

/** Part colours, the same as the map's route line and the profile. */
const PART_SWATCH = ["#F4F5F5", "#9BC3D5", "#D4AE94", "#A9CDB8"];

/** What the panel says when the split made one part: that it fits only when out, route and back are within the budget. */
export function oneBatteryNote(split: SplitResult, takeoff: LatLon | null): string {
  const time = fmtClockShort(split.whole.estimate.flightTimeS);
  if (split.overBudget.length || split.tooFar.length) return `The whole route takes longer than one battery and wasn't cut into parts (${time} out, route and back; one battery is ${fmtClockShort(split.budgetS)}).`;
  if (!takeoff) return `Set a takeoff point to see whether the route fits one battery: the flight out and back isn't counted yet (${time} without it).`;
  return `The whole route fits one battery (${time} out, route and back at the drone app's pace).`;
}

export class MissionExtras {
  /** Start drawing a zone on the map. */
  onDrawZone: (kind: PlanZone["kind"], shape: PlanZone["shape"]) => void = () => {};
  /** Pan and zoom to a zone. */
  onShowZone: (z: PlanZone) => void = () => {};
  /** File picker for a KML outline to add as a zone. */
  onImportZone: () => void = () => {};
  onLoadGroundModel: () => void = () => {};
  onDownloadGroundModel: () => void = () => {};
  onRemoveGroundModel: () => void = () => {};
  groundModel: () => GroundModelInfo | null = () => null;
  /** The ground model an opened plan was made with, when it isn't the one loaded now (null otherwise). */
  missingModelName: () => string | null = () => null;
  /** Start from spot changed (planner display only: main dashes the route before it on the map and profile). */
  onStartChange: () => void = () => {};
  /** Start from spot: where the pilot picked to start, or null. Not saved in the file. */
  startPick: StartPick | null = null;
  /** A progress record loaded from the phone, shown in Start from spot (display only, never saved). */
  phoneRecord: PhoneProgress | null = null;
  /** File picker for a phone progress record. */
  onLoadPhoneRecord: () => void = () => {};
  private last: Computed | null = null;
  private pending = false;

  constructor(private readonly root: HTMLElement, private readonly store: Store) {
    // A rebuild waits while the pilot is typing in one of these boxes, and happens when they leave it.
    root.addEventListener("focusout", () => setTimeout(() => { if (this.pending && !this.typing()) this.render(); }, 0));
  }

  private typing(): boolean {
    const a = document.activeElement;
    return !!a && this.root.contains(a) && a.tagName === "INPUT" && ["text", "number"].includes((a as HTMLInputElement).type);
  }

  update(c: Computed | null = this.last): void {
    this.last = c;
    if (this.typing()) { this.pending = true; return; }
    this.render();
  }

  private change(fn: (p: Plan) => void, key: string): void {
    this.store.change(fn, "panel", key);
  }

  private render(): void {
    this.pending = false;
    this.root.replaceChildren(this.splitBlock(), this.startBlock(), this.zonesBlock(), this.groundBlock());
  }

  /** The route index of the picked start, or null (none, or no longer on the route). */
  startAt(c: Computed | null = this.last): number | null {
    return c ? startIndex(this.startPick, c.route.length, c.parts) : null;
  }

  /** Forget the start (a new or opened file). */
  clearStart(): void {
    this.phoneRecord = null;
    if (!this.startPick) return;
    this.startPick = null;
    this.onStartChange();
  }

  /** Shows a phone progress record and starts the preview where the phone would resume. */
  usePhoneRecord(rec: PhoneProgress): void {
    this.phoneRecord = rec;
    const at = phoneResumeIndex(rec);
    this.setStart(at == null ? null : { kind: "spot", spot: at + 1 });
  }

  private setStart(pick: StartPick | null): void {
    this.startPick = pick;
    this.render();
    this.onStartChange();
  }

  // ---------------------------------------------------------------- split by battery

  private splitBlock(): HTMLElement {
    const plan = this.store.plan;
    const bs = plan.settings.batterySplit ?? null;
    const def = defaultPartTimeS(plan.drone);
    const on = h("input", { type: "checkbox", class: "switch", role: "switch", id: "chk-split", "aria-label": "Split by battery" }) as HTMLInputElement;
    on.checked = !!bs;
    on.addEventListener("change", () => this.change((p) => {
      p.settings.batterySplit = on.checked ? { flightTimeS: null, climbEachPart: true } : null;
    }, `split:${Math.random()}`));
    const block = h("section", { class: "block", id: "split-block" },
      h("h3", { class: "block-title" }, icon("split", 22), "Split by battery"),
      h("label", { class: "field switch" }, h("span", { class: "switch-label" }, "Split into one part per battery",
        tip("Cuts the route into parts that each fit one battery, keeping a 30% reserve. You land and swap the battery between parts. The drone app shows \"Part n of N\" and can start from any part's first spot; it never flies parts by itself.")), on),
    );
    if (!bs) return block;

    const mins = h("input", { type: "number", min: MIN_PART_S / 60, max: MAX_PART_S / 60, step: 1, id: "split-minutes", placeholder: String(Math.round(def / 60)), "aria-label": "Flight time per battery in minutes" }) as HTMLInputElement;
    if (bs.flightTimeS != null) mins.value = String(Math.round(bs.flightTimeS / 60));
    mins.addEventListener("change", () => {
      const t = mins.value.trim();
      const v = Number(t);
      this.change((p) => {
        if (!p.settings.batterySplit) return;
        p.settings.batterySplit = { ...p.settings.batterySplit, flightTimeS: t === "" || !Number.isFinite(v) ? null : Math.min(MAX_PART_S, Math.max(MIN_PART_S, v * 60)) };
      }, "split:min");
    });
    const climb = h("input", { type: "checkbox", class: "switch", role: "switch", id: "chk-split-climb", "aria-label": "Climb over takeoff at each part" }) as HTMLInputElement;
    climb.checked = bs.climbEachPart;
    climb.addEventListener("change", () => this.change((p) => {
      if (p.settings.batterySplit) p.settings.batterySplit = { ...p.settings.batterySplit, climbEachPart: climb.checked };
    }, `split:climb:${Math.random()}`));
    block.append(
      h("div", { class: "form" },
        h("div", { class: "field half" },
          h("label", {}, "Flight time per battery", tip(`Blank = this drone's planning time: ${Math.round(def / 60)} min (70% of its rated flight time). Lower it for old batteries, cold or wind.`)),
          h("div", { class: "box" }, mins, h("span", { class: "unit" }, "min"))),
        h("label", { class: "field switch" }, h("span", { class: "switch-label" }, "Climb over takeoff at each part",
          tip("Each part after the first starts with the same straight climb over the takeoff as the first one, then flies out at that height.")), climb),
      ),
    );

    const c = this.last;
    const parts = c?.parts ?? [];
    if (!c || !c.route.length) block.append(h("p", { class: "note" }, "Parts appear once there is a route."));
    else {
      const over = new Set([...(c.split?.overBudget ?? []), ...(c.split?.tooFar ?? [])]);
      if (parts.length) block.append(h("div", { class: "field-row" }, h("span", { class: "field-label" }, "Estimated parts"),
        h("span", { class: "value-box", id: "split-count" }, `${parts.length} · One mission file`)));
      else if (c.split) block.append(h("p", { class: "note", id: "split-one" }, oneBatteryNote(c.split, plan.takeoff)));
      // One part that's over is listed too, marked over like any other; one that fits needs no list.
      const rows = parts.length || !over.size || !c.split ? parts : [c.split.whole];
      if (!rows.length) return block;
      const list = h("ul", { class: "part-list", id: "part-list" });
      for (const p of rows) {
        list.append(h("li", { class: over.has(p.index + 1) ? "over" : "", "data-part": p.index },
          h("span", { class: "part-swatch", style: `background:${PART_SWATCH[p.index % PART_SWATCH.length]}` }),
          h("span", { class: "part-name" }, h("strong", {}, p.name), ` / ${p.from + 1}–${p.to + 1}`),
          h("span", { class: "value-box part-time" }, fmtClockShort(p.estimate.flightTimeS)),
          h("span", { class: "part-photos" }, `${p.estimate.photos} photo${p.estimate.photos === 1 ? "" : "s"}${over.has(p.index + 1) ? " · over one battery" : ""}`),
        ));
      }
      block.append(list, h("div", { class: "info-card" },
        h("b", {}, "These times are estimates."),
        h("span", {}, "Each part counts the flight out from the takeoff, its spots, and the flight back home, at the drone app's pace. The 30% reserve is kept on top."),
        h("span", {}, "Cuts fall at the end of a shape, lap or photo line where they can. Land and swap the battery between parts; the phone reviews every part before it flies.")));
    }
    return block;
  }

  // ---------------------------------------------------------------- start from spot (planner display only)

  private startBlock(): HTMLElement {
    const c = this.last;
    const n = c?.route.length ?? 0;
    const parts = c?.parts ?? [];
    const block = h("section", { class: "block", id: "start-block" },
      h("h3", { class: "block-title" }, icon("resume", 22), "Start from spot ",
        tip("Preview where a later flight picks up: the route before the start is dashed on the map and the height profile. It changes nothing in the file, which still holds every spot. On the phone you pick the start again (Resume or Start from spot), after its own checks.")),
    );
    if (!c || !n) { block.append(h("p", { class: "note" }, "Pick a start once there is a route.")); return block; }
    const at = this.startAt(c);
    const sel = h("select", { id: "start-pick", "aria-label": "Start from" }) as HTMLSelectElement;
    sel.append(new Option("The first spot (whole route)", "none"));
    for (const p of parts) sel.append(new Option(`${p.name} · from spot ${p.from + 1}`, `part:${p.index + 1}`));
    sel.append(new Option("A spot number…", "spot"));
    const num = h("input", { type: "number", min: 1, max: n, step: 1, id: "start-spot", "aria-label": `Spot number, 1 to ${n}` }) as HTMLInputElement;
    const spotField = h("div", { class: "field half" }, h("label", { for: "start-spot" }, `Spot (1 to ${n})`), h("div", { class: "box" }, num));
    const pick = this.startPick;
    sel.value = !pick || at == null ? "none" : pick.kind === "part" ? `part:${pick.part}` : "spot";
    spotField.hidden = sel.value !== "spot";
    if (pick?.kind === "spot" && at != null) num.value = String(pick.spot);
    sel.addEventListener("change", () => {
      const v = sel.value;
      spotField.hidden = v !== "spot";
      if (v === "none") this.setStart(null);
      else if (v === "spot") { num.value = String(at != null ? at + 1 : 1); num.focus(); num.select(); }
      else this.setStart({ kind: "part", part: Number(v.slice(5)) });
    });
    num.addEventListener("change", () => {
      const v = Math.round(Number(num.value));
      if (Number.isFinite(v) && v >= 1 && v <= n) this.setStart({ kind: "spot", spot: v });
    });
    block.append(h("div", { class: "form" }, h("div", { class: "field" }, h("label", { for: "start-pick" }, "Choose a start"), sel), spotField));
    const load = btn("Load phone record…", () => this.onLoadPhoneRecord(), "small", "A progress file saved on the phone (mission review › progress card › Save). Shows what the phone has done and starts the preview where it would resume.");
    load.id = "btn-phone-record";
    block.append(h("div", { class: "zone-head" }, load));
    const rec = this.phoneRecord;
    if (rec && rec.total === n) {
      const when = rec.updatedMs ? ` · saved ${new Date(rec.updatedMs).toLocaleString([], { month: "short", day: "numeric", hour: "numeric", minute: "2-digit" })}` : "";
      const next = phoneResumeIndex(rec);
      block.append(h("p", { class: "note", id: "phone-record" },
        `From the phone: ${phoneDoneWords(rec)}${when}. ${next == null ? (rec.done.length >= rec.total ? "Every spot is done." : "") : `The phone would resume from spot ${next + 1}.`}`));
    }
    if (at != null) {
      const partNote = parts.length ? ` / Part ${partOfIndex(parts, at) + 1}` : "";
      block.append(
        h("div", { class: "field-row" }, h("span", { class: "field-label" }, "Next spot"), h("span", { class: "value-box", id: "start-summary" }, `Spot ${at + 1}${partNote}`)),
        h("div", { class: "info-card" },
          h("b", {}, "Dashed lines mark the route before the start."),
          h("span", {}, `Spots 1–${at} stay in the file and aren't marked flown. Picking a start never adds a leg: on the phone the takeoff and first climb checks repeat, then you fly to spot ${at + 1}.`)),
      );
    }
    return block;
  }

  // ---------------------------------------------------------------- zones

  private zonesBlock(): HTMLElement {
    const zones = this.store.plan.zones ?? [];
    const conflicts = new Map((this.last?.zoneConflicts ?? []).map((c) => [c.zoneId, c]));
    const tools = h("div", { class: "zone-tools" },
      btn("No-fly area", () => this.onDrawZone("noFly", "polygon"), "small", "Click the corners of an area the route must stay out of"),
      btn("No-fly circle", () => this.onDrawZone("noFly", "circle"), "small", "Click the centre, then the edge"),
      btn("Keep-in area", () => this.onDrawZone("keepIn", "polygon"), "small", "Click the corners of an area every spot and leg must stay inside"),
      btn("Keep-in circle", () => this.onDrawZone("keepIn", "circle"), "small", "Click the centre, then the edge"),
    );
    const imp = btn("Add an outline from a KML file…", () => this.onImportZone(), "small wide", "Each polygon in the file becomes a no-fly zone (change it to keep-in below)");
    imp.id = "btn-zone-kml";
    const list = h("ul", { class: "zone-list", id: "zone-list" });
    if (!zones.length) list.append(h("li", { class: "note" }, "No zones yet."));
    for (const z of zones) list.append(this.zoneRow(z, conflicts.get(z.id)));
    return h("section", { class: "block", id: "zones-block" },
      h("h3", {}, "Your zones ", tip("Areas you mark yourself: a no-fly zone the route must stay out of, or a keep-in zone it must stay inside. A floor or ceiling (above the ground) limits a zone to a band of heights.")),
      h("p", { class: "note" }, ZONE_DISCLAIMER),
      tools, imp, list,
    );
  }

  private zoneRow(z: PlanZone, conflict: { overridden: boolean } | undefined): HTMLElement {
    const edit = (fn: (x: PlanZone) => void, key: string) => this.change((p) => {
      const x = p.zones?.find((y) => y.id === z.id);
      if (x) fn(x);
    }, `zone:${z.id}:${key}`);
    const name = h("input", { type: "text", value: z.name, "aria-label": "Zone name", maxlength: 80 }) as HTMLInputElement;
    name.addEventListener("change", () => { const v = name.value.trim(); if (v) edit((x) => { x.name = v.slice(0, 80); }, "name"); });
    const kind = h("select", { "aria-label": "Zone kind" }, h("option", { value: "noFly" }, "No-fly"), h("option", { value: "keepIn" }, "Keep-in")) as HTMLSelectElement;
    kind.value = z.kind;
    kind.addEventListener("change", () => edit((x) => { x.kind = kind.value === "keepIn" ? "keepIn" : "noFly"; }, "kind"));

    const lenBox = (label: string, value: number | null, min: number, max: number, set: (v: number | null) => void, blank: string, allowBlank = true) => {
      const input = h("input", { type: "number", step: 1, placeholder: blank, "aria-label": label }) as HTMLInputElement;
      if (value != null) input.value = entryText("len", value);
      input.addEventListener("change", () => {
        const t = input.value.trim();
        if (t === "") { if (allowBlank) set(null); return; }
        const v = Number(t);
        if (Number.isFinite(v)) set(Math.min(max, Math.max(min, fromEntry("len", v))));
      });
      return h("label", {}, `${label} (${entryUnit("len")})`, input);
    };
    const nums = h("div", { class: "zone-nums" },
      lenBox("Floor", z.floorM, 0, MAX_ZONE_HEIGHT_M, (v) => edit((x) => { x.floorM = v; if (v != null && x.ceilingM != null && x.ceilingM <= v) x.ceilingM = null; }, "floor"), "ground"),
      lenBox("Ceiling", z.ceilingM, 1, MAX_ZONE_HEIGHT_M, (v) => edit((x) => { x.ceilingM = v != null && x.floorM != null && v <= x.floorM ? null : v; }, "ceiling"), "none"),
    );
    if (z.shape === "circle") nums.append(lenBox("Radius", z.radiusM ?? MIN_ZONE_RADIUS_M, MIN_ZONE_RADIUS_M, MAX_ZONE_RADIUS_M, (v) => { if (v != null) edit((x) => { x.radiusM = v; }, "radius"); }, "", false));

    const overrideId = zoneOverrideId(z.id);
    const status = conflict
      ? conflict.overridden ? "You accepted this zone (override). See the Checks tab." : "⚠ The route breaks this zone. See the Checks tab."
      : this.last?.route.length ? "The route keeps to this zone." : "";
    const del = btn("Delete", () => {
      if (!window.confirm(`Delete "${z.name}"? (Ctrl+Z brings it back.)`)) return;
      this.change((p) => {
        p.zones = (p.zones ?? []).filter((x) => x.id !== z.id);
        if (!p.zones.length) delete p.zones;
        p.settings.ignoredObstacles = (p.settings.ignoredObstacles ?? []).filter((id) => id !== overrideId);
      }, `zone:del:${z.id}`);
    }, "small danger");
    return h("li", { class: `zone-row${conflict && !conflict.overridden ? " hit" : ""}`, "data-zone": z.id },
      h("div", { class: "zone-head" },
        h("span", { class: `zone-badge ${z.kind === "noFly" ? "nofly" : "keepin"}` }, z.kind === "noFly" ? "No-fly" : "Keep-in"),
        name, kind),
      nums,
      h("div", { class: "field-note" }, `${z.shape === "circle" ? `Circle, ${fmtEntry("len", z.radiusM ?? 0)} radius` : `Outline, ${z.polygon?.length ?? 0} corners`}, ${zoneHeightText(z, (m) => fmtEntry("len", m))}. ${status}`),
      h("div", { class: "zone-head" }, btn("Show on map", () => this.onShowZone(z), "small"), del),
    );
  }

  // ---------------------------------------------------------------- ground model

  private groundBlock(): HTMLElement {
    const g = this.groundModel();
    const block = h("section", { class: "block", id: "ground-block" },
      h("h3", {}, "Ground model ", tip("A lidar ground model you have: a single-band GeoTIFF of ground heights (latitude/longitude or a UTM zone), or a classified lidar point cloud (LAS or LAZ in a UTM zone, like a USGS tile), whose ground points become the heights. It's used for every height where it covers, and the online tiles everywhere else. It isn't saved in the mission file; its name is.")),
    );
    if (!g) {
      const named = this.missingModelName();
      if (named) block.append(h("p", { class: "note warn", id: "ground-missing" }, `This plan was made with the ground model "${named}", which isn't loaded now, so the online tiles are used. Load it again to use it.`));
      else block.append(h("p", { class: "note" }, "Using the online ground tiles (USGS 3DEP in the US)."));
      const b = btn("Load ground model…", () => this.onLoadGroundModel(), "small");
      b.id = "btn-load-ground";
      const d = btn("Download for this area…", () => this.onDownloadGroundModel(), "small", "USGS ground heights (bare earth, 1 m where USGS has lidar) or worldwide 30 m heights, saved on this PC");
      d.id = "btn-download-ground";
      block.append(h("div", { class: "zone-head" }, b, d));
      return block;
    }
    const named = this.missingModelName();
    if (named) block.append(h("p", { class: "note warn", id: "ground-missing" }, `This plan was made with the ground model "${named}"; "${g.name}" is used now.`));
    block.append(
      h("p", { class: "note", id: "ground-info" },
        `${g.name}: ${g.crsLabel}, ${fmtEntry("len", g.pixelM)} pixels, heights ${fmtEntry("len", g.minM)} to ${fmtEntry("len", g.maxM)} above sea level, ${Math.round(g.filled * 100)}% of its area has data.`),
      h("p", { class: g.outside ? "note warn" : "note", id: "ground-cover" },
        g.total === 0 ? "Add a takeoff point and a route to see what it covers."
          : g.outside ? `${g.outside} of ${g.total} points (takeoff and spots) are outside it: the online tiles are used there. Its edge is the dashed line on the map.`
            : `It covers the takeoff and all ${g.total - 1} spots.`),
      h("div", { class: "zone-head" }, btn("Load another…", () => this.onLoadGroundModel(), "small"), btn("Download…", () => this.onDownloadGroundModel(), "small", "Ground heights for this area from USGS or Copernicus"), btn("Remove", () => this.onRemoveGroundModel(), "small danger")),
    );
    return block;
  }
}
