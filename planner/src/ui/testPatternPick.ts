// "Test pattern" from the mission chooser: one click on the map puts the whole pattern there. With no takeoff point yet,
// the centre is also the takeoff point (move either afterwards). Esc cancels.
import type { MapMouseEvent } from "maplibre-gl";
import type { LatLon } from "../core/types";
import { applyTestPatternSettings, testPatternItem } from "../core/testPattern";
import type { Store } from "./state";
import type { MapView } from "./map";

let cancelPending: (() => void) | null = null;

export function pickTestPattern(view: MapView, store: Store, say: (text: string, ms?: number) => void): void {
  cancelPending?.();
  const map = view.map;
  const canvas = map.getCanvas();
  const noTakeoff = !store.plan.takeoff;
  say(noTakeoff
    ? "Test pattern: click its centre. That spot is also the takeoff point (move it with Set takeoff). Esc cancels."
    : "Test pattern: click its centre. Esc cancels.", 15000);
  canvas.style.cursor = "crosshair";
  const done = () => {
    map.off("click", onClick);
    window.removeEventListener("keydown", onKey, true);
    canvas.style.cursor = "";
    cancelPending = null;
  };
  const onClick = (e: MapMouseEvent) => {
    done();
    const c: LatLon = { lat: e.lngLat.lat, lon: e.lngLat.lng };
    const item = testPatternItem(c);
    store.change((p) => {
      if (!p.takeoff) p.takeoff = { lat: c.lat, lon: c.lon };
      p.items.push(item);
      applyTestPatternSettings(p, c);
    }, "map");
    store.select(item.id);
    say("Test pattern added: 5 points, 150 ft above the ground, 1 m/s, 5 s hover at each, 100 ft review boundary. Every value can be changed.", 7000);
  };
  const onKey = (e: KeyboardEvent) => {
    if (e.key !== "Escape") return;
    done();
    say("Test pattern cancelled.", 2500);
  };
  map.on("click", onClick);
  window.addEventListener("keydown", onKey, true);
  cancelPending = done;
}
