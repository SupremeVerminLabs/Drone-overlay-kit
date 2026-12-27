import { build } from "esbuild";
import { copyFileSync } from "node:fs";
import { resolve } from "node:path";
await build({
  entryPoints: ["../lab/atlas.js"],
  nodePaths: [resolve("node_modules")],
  bundle: true,
  outfile: "dist/atlas.js",
  minify: true,
});
copyFileSync("../lab/template.html", "dist/atlas.html");
copyFileSync(
  "src/flight3d/THREE-LICENSE.txt",
  "dist/third-party/THREE-LICENSE.txt",
);
