// Google Photorealistic 3D Tiles in the 3D view, with the pilot's own Google Maps Platform key (ui/googleKey.ts).
// Houses, trees and hills as Google Earth shows them. For looking only: Google's Map Tiles API is for showing maps (its policies page),
// so line of sight, tree heights and every route check keep using USGS lidar and OpenStreetMap.
// Loaded on demand (studio.ts imports it only when picked), so the renderer and Draco decoder cost nothing otherwise.
import { Group, MathUtils, Raycaster, Vector3, type Camera, type WebGLRenderer } from "three";
import { DRACOLoader } from "three/examples/jsm/loaders/DRACOLoader.js";
import { TilesRenderer } from "3d-tiles-renderer";
import { GLTFExtensionsPlugin, GoogleCloudAuthPlugin, ReorientationPlugin } from "3d-tiles-renderer/plugins";
import wrapper from "three/examples/jsm/libs/draco/gltf/draco_wasm_wrapper.js?raw";
import decoder from "three/examples/jsm/libs/draco/gltf/draco_decoder.wasm?url&inline";
import type { LatLon } from "../core/types";

/** Draco from the bundle: a file:// page can't fetch the decoder files, so they're inlined and handed over. */
function draco(): DRACOLoader {
  const d = new DRACOLoader();
  const bytes = Uint8Array.from(atob(decoder.split(",")[1]), (c) => c.charCodeAt(0)).buffer;
  (d as unknown as { _loadLibrary(url: string): Promise<unknown> })._loadLibrary = (url) => Promise.resolve(url.endsWith(".wasm") ? bytes : wrapper);
  return d.setDecoderConfig({ type: "wasm" });
}

export class Google3d {
  /** Turned half a turn: the tiles come facing x west, z north; the 3D view is x east, z south (north is -z). */
  readonly group = new Group();
  private tiles = new TilesRenderer();
  private leveled = 0;
  private lastLevel = 0;
  private cams = new Set<Camera>();

  constructor(home: LatLon, key: string, changed: () => void, failed: (why: string) => void) {
    const t = this.tiles;
    t.registerPlugin(new GoogleCloudAuthPlugin({ apiToken: key, autoRefreshToken: true }));
    t.registerPlugin(new GLTFExtensionsPlugin({ dracoLoader: draco() }));
    t.registerPlugin(new ReorientationPlugin({ lat: home.lat * MathUtils.DEG2RAD, lon: home.lon * MathUtils.DEG2RAD, height: 0 }));
    this.group.rotation.y = Math.PI;
    this.group.add(t.group);
    t.addEventListener("load-model", () => {
      this.level();
      changed();
    });
    // The view only redraws (and asks for more tiles) when something changed, so the root's arrival counts too.
    t.addEventListener("load-root-tileset", changed);
    t.addEventListener("tiles-load-end", changed);
    let told = false;
    t.addEventListener("load-error", (e) => {
      if (told) return;
      told = true;
      const msg = String((e as { error?: Error }).error?.message ?? "");
      failed(/40[03]/.test(msg)
        ? "Google turned the key down. Check that the Map Tiles API is on for it and its project has billing set up."
        : "Google 3D tiles didn't load (no internet, or Google refused). The rest of the view still works.");
    });
  }

  /**
   * Google's heights are above the ellipsoid; the 3D view's are above the ground at launch. Drop the mesh so the
   * ground under launch sits at 0, again as finer tiles arrive (the first, coarse ones can be metres off).
   */
  private level() {
    const now = performance.now();
    if (this.leveled > 30 || now - this.lastLevel < 800) return;
    this.lastLevel = now;
    this.group.updateMatrixWorld(true);
    const hit = new Raycaster(new Vector3(0, 9000, 0), new Vector3(0, -1, 0)).intersectObject(this.tiles.group, true)[0];
    if (!hit) return;
    this.leveled++;
    this.group.position.y -= hit.point.y;
    this.group.updateMatrixWorld(true);
  }

  update(cameras: Camera[], renderer: WebGLRenderer) {
    for (const c of cameras) {
      if (!this.cams.has(c)) this.tiles.setCamera(c), this.cams.add(c);
      c.updateMatrixWorld();
      this.tiles.setResolutionFromRenderer(c, renderer);
    }
    this.tiles.update();
  }

  /** Google's copyright lines for the tiles on screen, which must be shown with them. */
  credits(): string {
    return this.tiles.getAttributions().filter((a) => a.type === "string").map((a) => String(a.value)).join(" ");
  }

  dispose() {
    this.group.removeFromParent();
    this.tiles.dispose();
  }
}
