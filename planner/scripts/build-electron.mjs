// Bundles the Electron main and preload scripts (CommonJS, as Electron loads them).
import { build } from "esbuild";

const common = { bundle: true, platform: "node", format: "cjs", target: "node20", external: ["electron", "onnxruntime-node"], sourcemap: false };
await build({ ...common, entryPoints: ["electron/main.ts"], outfile: "dist-electron/main.cjs" });
await build({ ...common, entryPoints: ["electron/preload.ts"], outfile: "dist-electron/preload.cjs" });
await build({ ...common, entryPoints: ["electron/hintsWorker.ts"], outfile: "dist-electron/hintsWorker.cjs" });
console.log("electron bundles written to dist-electron/");
