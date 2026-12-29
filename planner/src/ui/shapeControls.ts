// Shape tab controls for the Dronelink-style shape features (planner/docs/MISSION_FORMAT.md, "Additions for the
// Dronelink-style features"): corridor, panorama and inspection shapes, the extra orbit, area grid and facade settings,
// facing a point of interest, and the list of points of interest. Built with the side panel's own controls (passed in
// as a Kit), so they look and behave like the rest of the Shape tab. Logic stays in core/; this file only lays out.
import type {
  CorridorItem, FacadeItem, GridItem, InspectionItem, InspectionPoint, LatLon, OrbitItem, PanoramaItem, PathPoint, PatrolItem, Plan,
  PlanItem, WaypointsItem,
} from "../core/types";
import type { SliderOpts } from "./panel";
import type { Store } from "./state";
import type { EntryKind } from "./units";
import { btn, h, tip } from "./dom";
import { fmtDuration, fmtLength } from "./units";
import {
  CORRIDOR_MAX_PASSES, corridorLayout, INSPECTION_MAX_SHOTS, panoramaShots, panoramaStats, poiUses, removePoi,
} from "../core/shapes";
import { facadeCirclePhotos, generateItem, obliqueSpacing, obliqueTilt, ORBIT_MAX_LAPS, ORBIT_MIN_ARC_DEG, orbitShape } from "../core/generate";
import { spacingM } from "../core/camera";
import { centroid, destination, distanceM } from "../core/geo";
import { newItem } from "../core/missionFile";

/** The side panel's controls, handed to the builders below. */
export interface Kit {
  store: Store;
  slider(o: SliderOpts): HTMLElement;
  check(label: string, get: () => boolean, set: (v: boolean) => void, hint?: string): HTMLElement;
  select<T extends string>(label: string, options: [T, string][], get: () => T, set: (v: T) => void, hint?: string): HTMLElement;
  optionalNumber(
    label: string, placeholder: string, get: () => number | null | undefined, set: (v: number | null) => void, min: number, max: number,
    hint?: string, unitKind?: EntryKind, suffix?: string,
  ): HTMLElement;
  /** Height reference, height, speed and camera tilt, as every shape has them. */
  common(it: PlanItem, opts?: { agl?: boolean; gimbal?: boolean }): HTMLElement[];
  change(fn: (p: Plan) => void, key: string): void;
  /** Rebuilds the whole panel (after a change to its structure). */
  rebuild(): void;
  live<T extends PlanItem>(it: T): T;
  /** Runs fn whenever the panel refreshes its values. */
  onSync(fn: () => void): void;
  /** Starts the map tool that adds spots to an inspection. */
  addInspectionSpots(itemId: string): void;
}

/**
 * The parts of the plan that change which controls the Shape tab shows (the panel rebuilds when this changes):
 * the POI list, and per shape the switches that add or remove controls.
 */
export function shapeSignature(plan: Plan): string {
  return JSON.stringify([
    (plan.pois ?? []).map((p) => `${p.id}|${p.name}`),
    plan.items.map((it) => {
      switch (it.type) {
        case "inspection": return it.points.map((p) => `${p.shots.length}${p.poiId ?? ""}`).join(",");
        case "corridor": return `${it.passes == null}`;
        case "panorama": return it.kind;
        case "facade": return it.shape ?? "line";
        case "orbit": return `${it.poiId ?? ""}|${orbitShape(it).full}`;
        case "grid": return `${obliqueTilt(it.obliqueDeg) > 0}|${it.obliquePasses ?? ""}`;
        case "waypoints": return it.points.map((p) => p.poiId ?? "").join(",");
        default: return "";
      }
    }),
  ]);
}

const stats = () => {
  const dl = h("dl", { class: "stats" });
  const row = (k: string, hint?: string) => {
    const dd = h("dd");
    dl.append(h("dt", {}, k, hint ? tip(hint) : null), dd);
    return dd;
  };
  return { dl, row };
};

const photoCount = (it: PlanItem, plan: Plan): number => {
  const idx = plan.items.findIndex((x) => x.id === it.id);
  return generateItem(it, plan.drone, idx, undefined, plan.pois).reduce((n, w) => n + w.actions.filter((a) => a.type === "photo").length, 0);
};

/** A "Face a point of interest" choice; "" means none. */
function poiSelect(k: Kit, label: string, get: () => string | undefined, set: (id: string | undefined) => void, hint: string): HTMLElement {
  const pois = k.store.plan.pois ?? [];
  const opts: [string, string][] = [["", pois.length ? "None" : "None (add one with More › Point of interest)"], ...pois.map((p) => [p.id, p.name] as [string, string])];
  return k.select<string>(label, opts, () => get() ?? "", (v) => set(v || undefined), hint);
}

// ---------------------------------------------------------------------------------------------------------------- orbit

/** Laps, partial arc, spiral and facing a POI, below the orbit's older settings. */
export function orbitExtras(k: Kit, it: OrbitItem): HTMLElement[] {
  const L = () => k.live(it);
  const full = orbitShape(it).full;
  const s = stats();
  const spots = s.row("Photo spots");
  k.onSync(() => {
    try {
      spots.textContent = photoCount(L(), k.store.plan).toLocaleString("en-US");
      spots.classList.remove("bad");
    } catch (e) {
      spots.textContent = (e as Error).message;
      spots.classList.add("bad");
    }
  });
  return [
    k.slider({
      label: "Laps", min: 1, max: ORBIT_MAX_LAPS, step: 1, key: `${it.id}:laps`, get: () => L().laps ?? 1,
      set: (v) => { const x = L(); if (Math.round(v) <= 1) delete x.laps; else x.laps = Math.round(v); },
      note: (v) => (full ? `${Math.round(v)} time${Math.round(v) === 1 ? "" : "s"} round` : `${Math.round(v)} pass${Math.round(v) === 1 ? "" : "es"} along the arc, back and forth`),
    }),
    k.slider({
      label: "Part of the circle", min: ORBIT_MIN_ARC_DEG, max: 360, step: 5, key: `${it.id}:arc`, get: () => L().arcDeg ?? 360,
      set: (v) => { const x = L(); if (v >= 360) delete x.arcDeg; else x.arcDeg = Math.max(ORBIT_MIN_ARC_DEG, v); },
      suffix: "°", note: (v) => (v >= 360 ? "Full circle" : "From the start direction, the way set above"),
      hint: "Fly only part of the circle, for example the side of a cliff you can reach. The photo spacing stays the same.",
    }),
    k.optionalNumber("End radius", "same as start", () => L().endRadiusM, (v) => { const x = L(); if (v === null) delete x.endRadiusM; else x.endRadiusM = v; }, 2, 300,
      "A different end radius makes a spiral: the radius changes evenly from the start to the end.", "len"),
    k.optionalNumber("End height", "same as start", () => L().endAglM, (v) => { const x = L(); if (v === null) delete x.endAglM; else x.endAglM = v; }, 5, 120,
      "A different end height makes the drone climb or come down evenly as it goes round (a spiral up a tower, say).", "len"),
    poiSelect(k, "Face a point of interest", () => L().poiId, (id) => { const x = L(); if (id) x.poiId = id; else delete x.poiId; },
      "Points the drone and camera at the point of interest from every spot, instead of at the centre. Useful when the thing to film isn't in the middle."),
    s.dl,
  ];
}

// ---------------------------------------------------------------------------------------------------------------- grid

/** Oblique tilt and the four oblique passes, below the area grid's older settings. */
export function gridExtras(k: Kit, it: GridItem): HTMLElement[] {
  const L = () => k.live(it);
  const s = stats();
  const tilted = s.row("Tilted spacing", "Photo and line spacing for the tilted passes: the tilted photo covers more ground, so they spread out.");
  k.onSync(() => {
    const x = L();
    const t = obliqueTilt(x.obliqueDeg);
    if (t === 0) { tilted.textContent = "–"; return; }
    const sp = obliqueSpacing(spacingM(x.aglM, k.store.plan.drone, x.frontOverlapPct, x.sideOverlapPct, x.treeDensityPct ?? 0, x.canopyM ?? 0), t);
    tilted.textContent = `${fmtLength(sp.photoSpacingM)} · lines ${fmtLength(sp.lineSpacingM)}`;
  });
  return [
    k.slider({
      label: "Oblique tilt", min: 0, max: 45, step: 1, key: `${it.id}:oblique`, get: () => obliqueTilt(L().obliqueDeg),
      set: (v) => { const x = L(); if (v < 5) delete x.obliqueDeg; else x.obliqueDeg = Math.min(45, Math.max(10, Math.round(v))); },
      suffix: "°", note: (v) => (v < 5 ? "Off: camera straight down" : `Camera ${Math.round(Math.max(10, v))}° off straight down`),
      hint: "Tilts the camera forward by this much (10 to 45°). Tilted photos see the sides of buildings, rocks and trees, which helps 3D models. Values under 10 are rounded up; 0 turns it off.",
    }),
    k.select<"none" | "four">("Oblique passes", [["none", "Tilt this pass only"], ["four", "Straight down, then 4 tilted passes (N, E, S, W)"]],
      () => L().obliquePasses ?? "none", (v) => { const x = L(); if (v === "none") delete x.obliquePasses; else x.obliquePasses = v; },
      "The usual set for 3D models: one straight-down pass, then four passes with the camera tilted and facing north, east, south and west. Needs an oblique tilt. Each tilted pass is moved back so the camera looks at the area."),
    s.dl,
  ];
}

// ---------------------------------------------------------------------------------------------------------------- facade

/** Wall or tower, and the tower's radius. Goes above the facade's older settings. */
export function facadeShapeControls(k: Kit, it: FacadeItem): HTMLElement[] {
  const L = () => k.live(it);
  const out: HTMLElement[] = [
    k.select<"line" | "circle">("Facade shape", [["line", "Along a wall"], ["circle", "All the way round (tower, tank, headframe)"]],
      () => (L().shape === "circle" && L().center ? "circle" : "line"),
      (v) => {
        const x = L();
        if (v === "circle") {
          const c = x.center ?? { lat: (x.start.lat + x.end.lat) / 2, lon: (x.start.lon + x.end.lon) / 2 };
          x.shape = "circle";
          x.center = c;
          x.radiusM = x.radiusM ?? 8;
        } else {
          delete x.shape;
          delete x.center;
          delete x.radiusM;
        }
        k.rebuild();
      },
      "A round facade flies rows of photos all the way round, camera level and facing the middle."),
  ];
  if (it.shape === "circle" && it.center) {
    const s = stats();
    const per = s.row("Photos per row");
    k.onSync(() => {
      try { per.textContent = String(facadeCirclePhotos(L(), k.store.plan.drone)); } catch { per.textContent = "–"; }
    });
    out.push(
      k.slider({
        label: "Tower radius", min: 1, max: 200, step: 0.5, key: `${it.id}:tower-r`, get: () => L().radiusM ?? 8,
        set: (v) => { const x = L(); x.radiusM = v; if (x.center) { x.start = destination(x.center, 270, v); x.end = destination(x.center, 90, v); } },
        unit: "len", hint: "From the middle to the outside surface. You can also drag the handle on the map.",
      }),
      s.dl,
    );
  }
  return out;
}

// ---------------------------------------------------------------------------------------------------------------- corridor

export function corridorControls(k: Kit, it: CorridorItem): HTMLElement[] {
  const L = () => k.live(it);
  const s = stats();
  const passes = s.row("Passes");
  const lines = s.row("Pass spacing", "Distance between neighbouring passes, from the side overlap.");
  const photoSp = s.row("Photo spacing", "Distance between photos along a pass, from the front overlap.");
  const len = s.row("Line length");
  const photos = s.row("Photos");
  k.onSync(() => {
    const x = L();
    let total = 0;
    for (let i = 1; i < x.path.length; i++) total += distanceM(x.path[i - 1], x.path[i]);
    len.textContent = fmtLength(total);
    try {
      const l = corridorLayout(x, k.store.plan.drone);
      passes.textContent = String(l.passes);
      lines.textContent = fmtLength(l.lineSpacingM);
      photoSp.textContent = fmtLength(l.photoSpacingM);
      photos.textContent = photoCount(x, k.store.plan).toLocaleString("en-US");
      photos.classList.remove("bad");
    } catch (e) {
      photos.textContent = (e as Error).message;
      photos.classList.add("bad");
    }
  });
  return [
    ...k.common(it),
    k.slider({ label: "Strip width", min: 2, max: 500, step: 1, key: `${it.id}:width`, get: () => L().widthM, set: (v) => { L().widthM = v; }, unit: "len",
      hint: "How wide a strip to cover, across the line. The planner works out how many passes that takes.", disabled: () => L().passes != null }),
    k.optionalNumber("Passes", "from the width", () => L().passes, (v) => { L().passes = v === null ? null : Math.round(v); }, 1, CORRIDOR_MAX_PASSES,
      `Set the number of passes yourself (1 to ${CORRIDOR_MAX_PASSES}) instead of the width. Blank works it out from the width.`),
    k.slider({ label: "Front overlap", min: 50, max: 95, step: 1, key: `${it.id}:front`, get: () => L().frontOverlapPct, set: (v) => { L().frontOverlapPct = v; }, suffix: "%", hint: "How much each photo overlaps the next along a pass." }),
    k.slider({ label: "Side overlap", min: 30, max: 95, step: 1, key: `${it.id}:side`, get: () => L().sideOverlapPct, set: (v) => { L().sideOverlapPct = v; }, suffix: "%", hint: "How much neighbouring passes overlap." }),
    s.dl,
    h("div", { class: "row gap" },
      btn("Reverse direction", () => k.change(() => { L().path.reverse(); }, `${it.id}:rev:${Math.random()}`), "small", "Start from the other end of the line."),
    ),
    h("p", { class: "note" }, "Passes run along the line, side by side, each the other way from the last. Drag the numbered points on the map to move the line, drag a small dot between points to add one, right-click a point to delete it."),
  ];
}

/** "Make a corridor from this line": replaces a path or an open patrol with a corridor along the same line. */
export function toCorridorButton(k: Kit, it: WaypointsItem | PatrolItem): HTMLElement | null {
  const line: LatLon[] = it.type === "waypoints" ? it.points : it.path;
  if (line.length < 2) return null;
  return h("div", { class: "row gap" },
    btn("Make a corridor from this line", () => {
      if (!window.confirm(`Replace "${it.name}" with a corridor scan along the same line? (Ctrl+Z brings it back.)`)) return;
      const plan = k.store.plan;
      const path = (it.type === "waypoints" ? k.live(it).points : k.live(it).path).map((p) => ({ lat: p.lat, lon: p.lon }));
      const c = newItem("corridor", centroid(path), plan.drone) as CorridorItem;
      c.path = path;
      c.name = `${it.name} corridor`.slice(0, 80);
      c.speedMps = it.speedMps;
      k.change((p) => { const i = p.items.findIndex((x) => x.id === it.id); if (i >= 0) p.items.splice(i, 1, c); }, `corr:${Math.random()}`);
      k.store.select(c.id);
      k.rebuild();
    }, "small", "For a line imported from a KML file (File › Import) or drawn as a path: map a strip along it with parallel passes."),
  );
}

// ---------------------------------------------------------------------------------------------------------------- panorama

export function panoramaControls(k: Kit, it: PanoramaItem): HTMLElement[] {
  const L = () => k.live(it);
  const s = stats();
  const photos = s.row("Photos");
  const time = s.row("Time", "The drone app's pace for each turn-and-shoot step, plus the hover before each photo.");
  k.onSync(() => {
    try {
      const st = panoramaStats(L());
      photos.textContent = String(st.photos);
      time.textContent = fmtDuration(st.timeS);
      photos.classList.remove("bad");
    } catch (e) {
      photos.textContent = (e as Error).message;
      photos.classList.add("bad");
      time.textContent = "–";
    }
  });
  const out: HTMLElement[] = [
    ...k.common(it, { gimbal: false }),
    k.select<"360" | "180" | "custom">("Panorama", [["360", "360°: 3 rows of 8, plus straight down (25 photos)"], ["180", "180°: one level row of 5"], ["custom", "Custom rows"]],
      () => L().kind, (v) => { const x = L(); x.kind = v; if (v === "custom") { x.rows ??= [0, -30]; x.perRow ??= 8; } k.rebuild(); },
      "The drone stops at the spot and turns in place, taking a photo at each direction. Stitch the photos with any panorama tool."),
    k.slider({
      label: it.kind === "180" ? "Middle direction" : "First direction", min: 0, max: 359, step: 1, key: `${it.id}:heading`, get: () => L().headingDeg,
      set: (v) => { L().headingDeg = v; }, suffix: "°", note: () => "from north",
      hint: it.kind === "180" ? "The 180° panorama is centred on this direction." : "Where each row starts; the drone then turns clockwise.",
    }),
    k.slider({ label: "Hover before each photo", min: 0, max: 60, step: 1, key: `${it.id}:hover`, get: () => L().hoverS, set: (v) => { L().hoverS = v; }, suffix: "s",
      note: (v) => (v > 0 ? "Lets the drone settle" : "No hover"), hint: "A second or two lets the drone stop swaying after each turn, so photos line up for stitching." }),
  ];
  if (it.kind === "custom") {
    const input = h("input", { type: "text", class: "wide", "aria-label": "Row tilts", placeholder: "0, -30, -60" });
    const err = h("div", { class: "field-note" });
    input.addEventListener("change", () => {
      const vals = input.value.split(/[,\s]+/).filter(Boolean).map(Number);
      if (!vals.length || vals.some((v) => !Number.isFinite(v))) { err.textContent = "Type camera tilts separated by commas, e.g. 0, -30, -60."; return; }
      err.textContent = "";
      k.change(() => { L().rows = vals.slice(0, 10).map((v) => Math.min(0, Math.max(-90, v))); }, `${it.id}:rows`);
    });
    k.onSync(() => { if (document.activeElement !== input) input.value = (L().rows ?? []).join(", "); });
    out.push(
      h("div", { class: "field" }, h("label", {}, "Rows (camera tilt of each, top row first)", tip("0 is level, -90 straight down. A row at -90 is a single photo. Up to 10 rows.")), input, err),
      k.slider({ label: "Photos per row", min: 1, max: 36, step: 1, key: `${it.id}:perRow`, get: () => L().perRow ?? 8, set: (v) => { L().perRow = Math.round(v); },
        note: (v) => `Every ${Math.round(360 / Math.max(1, v))}°` }),
    );
  }
  let shots = 0;
  try { shots = panoramaShots(it).length; } catch { shots = 0; }
  out.push(s.dl, h("p", { class: "note" }, `Flown as ${shots || "several"} turns in place over the spot: no sideways moves between photos. Drag the spot on the map to move it.`));
  return out;
}

// ---------------------------------------------------------------------------------------------------------------- inspection

export function inspectionControls(k: Kit, it: InspectionItem): HTMLElement[] {
  const L = () => k.live(it);
  const s = k.store;
  const total = it.points.reduce((n, p) => n + p.shots.length, 0);
  const out: HTMLElement[] = [
    ...k.common(it, { agl: false, gimbal: false }),
    h("div", { class: "row gap" },
      btn("Add spots on the map", () => k.addInspectionSpots(it.id), "outline small"),
      h("span", { class: "note" }, `${it.points.length} spot${it.points.length === 1 ? "" : "s"} · ${total} photo${total === 1 ? "" : "s"}`),
    ),
  ];
  const list = h("div", { class: "row gap wrap" });
  it.points.forEach((p, i) => {
    const b = btn(`${i + 1} (${p.shots.length})`, () => s.select(it.id, i), `small${s.selection.point === i ? " primary" : ""}`, `Spot ${i + 1}: ${p.shots.length} photo${p.shots.length === 1 ? "" : "s"}`);
    list.append(b);
  });
  out.push(list);
  const idx = s.selection.point;
  const pt = idx !== null ? it.points[idx] : undefined;
  if (idx === null || !pt) {
    out.push(h("p", { class: "note" }, "Click a numbered spot (on the map or above) to set its height and its photos. Each photo has its own direction and camera tilt; the drone turns in place between them."));
    return out;
  }
  const P = (): InspectionPoint | undefined => L().points[idx];
  const box = h("div", { class: "subcard form" }, h("h4", {}, `Spot ${idx + 1}`));
  box.append(
    k.slider({ label: "Height", min: 5, max: 120, step: 1, key: `${it.id}:${idx}:agl`, get: () => P()?.aglM ?? it.aglM, set: (v) => { const q = P(); if (q) q.aglM = v; }, unit: "len",
      hint: "With terrain follow: above the ground under the spot. Otherwise: above the takeoff point." }),
    poiSelect(k, "First photo faces", () => P()?.poiId, (id) => { const q = P(); if (!q) return; if (id) q.poiId = id; else delete q.poiId; },
      "The first photo's direction and tilt are worked out to look at the point of interest. The other photos stay as set."),
  );
  pt.shots.forEach((_, j) => {
    const fromPoi = j === 0 && !!pt.poiId;
    box.append(
      h("h4", {}, `Photo ${j + 1}`, fromPoi ? h("span", { class: "aside" }, "faces the point of interest") : null),
      k.slider({ label: "Facing", min: 0, max: 359, step: 1, key: `${it.id}:${idx}:${j}:hdg`, get: () => P()?.shots[j]?.headingDeg ?? 0,
        set: (v) => { const sh = P()?.shots[j]; if (sh) sh.headingDeg = v; }, suffix: "°", note: () => "from north", disabled: () => fromPoi }),
      k.slider({ label: "Camera tilt", min: -90, max: 0, step: 1, key: `${it.id}:${idx}:${j}:tilt`, get: () => P()?.shots[j]?.gimbalPitchDeg ?? 0,
        set: (v) => { const sh = P()?.shots[j]; if (sh) sh.gimbalPitchDeg = v; }, suffix: "°", note: (v) => (v <= -89.5 ? "Straight down" : v >= -0.5 ? "Level" : ""), disabled: () => fromPoi }),
    );
    if (pt.shots.length > 1) {
      box.append(h("div", { class: "row gap" }, btn(`Remove photo ${j + 1}`, () => {
        k.change(() => { const q = P(); if (q && q.shots.length > 1) q.shots.splice(j, 1); }, `${it.id}:shot-del:${Math.random()}`);
        k.rebuild();
      }, "small")));
    }
  });
  box.append(h("div", { class: "row gap" },
    pt.shots.length < INSPECTION_MAX_SHOTS
      ? btn("Add a photo", () => {
        k.change(() => {
          const q = P();
          if (!q || q.shots.length >= INSPECTION_MAX_SHOTS) return;
          const last = q.shots[q.shots.length - 1];
          q.shots.push({ headingDeg: ((last?.headingDeg ?? 0) + 90) % 360, gimbalPitchDeg: last?.gimbalPitchDeg ?? it.gimbalPitchDeg });
        }, `${it.id}:shot-add:${Math.random()}`);
        k.rebuild();
      }, "small", `Another photo from this spot, turned 90° from the last (up to ${INSPECTION_MAX_SHOTS}).`)
      : h("span", { class: "note" }, `${INSPECTION_MAX_SHOTS} photos is the most per spot.`),
    it.points.length > 1
      ? btn("Delete this spot", () => {
        k.change((p) => { const x = p.items.find((y) => y.id === it.id); if (x?.type === "inspection") x.points.splice(idx, 1); }, `${it.id}:del:${Math.random()}`);
        s.select(it.id, null);
        k.rebuild();
      }, "small danger")
      : null,
  ));
  out.push(box);
  return out;
}

// ---------------------------------------------------------------------------------------------------------------- path spots

/** The single spot's "Face a point of interest" choice (inside the spot's card). */
export function spotPoiControl(k: Kit, it: WaypointsItem, idx: number): HTMLElement {
  const P = (): PathPoint | undefined => k.live(it).points[idx];
  return poiSelect(k, "Face a point of interest", () => P()?.poiId, (id) => { const p = P(); if (!p) return; if (id) p.poiId = id; else delete p.poiId; },
    "The spot's facing and camera tilt are worked out to look at the point of interest (they override the two boxes above).");
}

/** Face a POI from the selected spots (or every spot): sets or clears each spot's poiId, one undo step. */
export function pathPoiCard(k: Kit, it: WaypointsItem): HTMLElement | null {
  const pois = k.store.plan.pois ?? [];
  if (!pois.length) return null;
  let pick = pois[0].id;
  const sel = h("select", { "aria-label": "Point of interest" });
  for (const p of pois) sel.append(h("option", { value: p.id }, p.name));
  sel.addEventListener("change", () => { pick = sel.value; });
  const targets = () => {
    const ids = new Set(k.store.pointIds);
    return (p: PathPoint) => ids.size === 0 || (!!p.id && ids.has(p.id));
  };
  const n = k.store.pointIds.length;
  const facing = it.points.filter((p) => p.poiId).length;
  return h("details", { class: "subcard", open: facing > 0 },
    h("summary", {}, "Face a point of interest", facing ? h("span", { class: "aside" }, ` ${facing} spot${facing === 1 ? "" : "s"} facing one`) : null),
    h("p", { class: "note" }, `Keeps ${n ? `the ${n} selected spot${n === 1 ? "" : "s"}` : "every spot"} pointed at the point of interest. Unlike Aim, the facing is worked out again whenever a spot or the point moves.`),
    h("div", { class: "row gap" },
      sel,
      btn("Face it", () => { const f = targets(); k.change((p) => { const x = p.items.find((y) => y.id === it.id); if (x?.type === "waypoints") for (const q of x.points) if (f(q)) q.poiId = pick; }, `poi-face:${Math.random()}`); k.rebuild(); }, "small primary"),
      btn("Stop facing", () => { const f = targets(); k.change((p) => { const x = p.items.find((y) => y.id === it.id); if (x?.type === "waypoints") for (const q of x.points) if (f(q)) delete q.poiId; }, `poi-unface:${Math.random()}`); k.rebuild(); }, "small"),
    ),
  );
}

// ---------------------------------------------------------------------------------------------------------------- POI list

/** Every point of interest: name, aim height, how many things face it, delete. */
export function poisSection(k: Kit): HTMLElement {
  const s = k.store;
  const pois = s.plan.pois ?? [];
  const add = btn("Add a point of interest", () => s.setTool({ kind: "poi" }), "small outline", "Then click it on the map. Also in the drawing bar: More › Point of interest.");
  const body = h("section", { class: "block", id: "pois-block" },
    h("h3", {}, "Points of interest ", h("small", { class: "note" }, "things spots and shapes can face")),
  );
  if (!pois.length) {
    body.append(h("p", { class: "note" }, "None yet. A point of interest (an adit, a headframe, a tree) lets path spots, orbits and inspection spots keep the camera on it."), add);
    return body;
  }
  const form = h("div", { class: "form" });
  pois.forEach((poi) => {
    const id = poi.id;
    const P = () => s.plan.pois?.find((x) => x.id === id);
    const name = h("input", { type: "text", class: "wide", "aria-label": "Point of interest name" });
    name.addEventListener("change", () => { const v = name.value.trim().slice(0, 80); if (v) { k.change(() => { const q = P(); if (q) q.name = v; }, `poi-name:${id}`); k.rebuild(); } });
    const uses = h("span", { class: "note" });
    k.onSync(() => {
      if (document.activeElement !== name) name.value = P()?.name ?? "";
      const n = poiUses(s.plan, id);
      uses.textContent = n ? `${n} facing it` : "nothing faces it yet";
    });
    form.append(
      h("div", { class: "subcard form" },
        h("div", { class: "field" }, h("label", {}, "Name"), name),
        k.slider({ label: "Aim height", min: 0, max: 300, step: 1, key: `poi-h:${id}`, get: () => P()?.heightM ?? 0, set: (v) => { const q = P(); if (q) q.heightM = v; }, unit: "len",
          hint: "The camera aims this far above the ground at the point, e.g. the middle of a headframe." }),
        h("div", { class: "row gap" },
          uses,
          h("span", { class: "spacer" }),
          btn("Delete", () => {
            if (!window.confirm(`Delete the point of interest "${poi.name}"? Spots that face it keep their last facing. (Ctrl+Z brings it back.)`)) return;
            k.change((p) => removePoi(p, id), `poi-del:${Math.random()}`);
            k.rebuild();
          }, "small danger"),
        ),
      ),
    );
  });
  body.append(form, add, h("p", { class: "note" }, "Drag a ◆ on the map to move it; right-click it to delete."));
  return body;
}
