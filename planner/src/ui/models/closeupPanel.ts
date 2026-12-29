// Models › View › Close-up route (docs/CLOSEUP_ROUTE.md): turns the outline drawn with Measure › Area into a route round what
// stands in it, and puts it in the open mission. The sums live in core/closeup.ts.
import { btn, h } from "../dom";
import { fmtHeight, fmtShortDistance } from "../units";
import { CLOSEUP_DEFAULT_M, CLOSEUP_MAX_M, CLOSEUP_MIN_M, type Closeup } from "../../core/closeup";

let distM = CLOSEUP_DEFAULT_M;

/** What the pilot must know about a route just made. */
export function closeupLines(r: Closeup): string[] {
  const photos = r.points.filter((p) => p.actions?.length).length;
  return [
    `${photos} photos in ${r.ringsM.length} ring${r.ringsM.length === 1 ? "" : "s"}, from ${fmtHeight(r.ringsM[0])} down to ${fmtHeight(r.ringsM[r.ringsM.length - 1])} above the structure's ground.`,
    `The structure measures ${fmtHeight(r.structureHeightM)} tall in the model. If that's wrong, don't use this route: draw the outline again.`,
    ...(r.ringsLeftOut ? [`${r.ringsLeftOut} lower ring${r.ringsLeftOut === 1 ? " was" : "s were"} left out: something in the model is in the way there, or the ground is too near.`] : []),
    ...(r.uncheckedShare > 0 ? [`The model shows nothing near ${Math.max(1, Math.round(r.uncheckedShare * 100))}% of the spots, so nothing there could be checked. Look at those places yourself.`] : []),
    "Wires and thin branches don't show in models made from photos. Look for them before flying.",
  ];
}

export function closeupPanel(o: { local: boolean; outlined: () => boolean; make: (distM: number) => void }): HTMLElement {
  const box = h("div", { class: "models-measure", id: "models-closeup" }, h("h4", {}, "Close-up route"));
  if (o.local) { box.append(h("p", { class: "models-small" }, "This model has no place on the map, so a route can't be made from it.")); return box; }
  const label = h("span", {}, `Distance from the structure: ${fmtShortDistance(distM)}`);
  const dist = h("input", { type: "range", id: "models-closeup-dist", min: CLOSEUP_MIN_M, max: CLOSEUP_MAX_M, step: 1, value: distM });
  dist.addEventListener("input", () => { distM = Number(dist.value); label.textContent = `Distance from the structure: ${fmtShortDistance(distM)}`; });
  const go = btn("Make the route", () => {
    if (!o.outlined()) { window.alert("Pick Measure › Area, click round the structure (with a little ground round it), press Finish, then make the route."); return; }
    o.make(distM);
  }, "small");
  go.id = "models-closeup-make";
  box.append(h("p", { class: "models-small" }, "Measure › Area: click round one structure, with a little ground round it, and press Finish. The route circles it from above, then down its sides."),
    h("label", { class: "models-field" }, label, dist), h("div", { class: "models-row" }, go),
    h("p", { class: "models-small" }, `Never nearer than ${fmtShortDistance(CLOSEUP_MIN_M)}: the drone's GPS and the model can each be several feet off.`));
  return box;
}
