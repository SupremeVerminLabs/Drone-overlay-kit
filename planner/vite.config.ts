/// <reference types="vitest/config" />
import { defineConfig } from "vite";

// The renderer is plain TypeScript + MapLibre. base "./" so the built index.html loads from file:// inside Electron.
// The dev server's reload socket is allowed by the page's security policy only while developing, never in the app.
const devSocketInCsp = {
  name: "dev-socket-in-csp",
  apply: "serve" as const,
  transformIndexHtml: (html: string) => html.replace("https://services6.arcgis.com;", "https://services6.arcgis.com ws://localhost:*;"),
};

export default defineConfig({
  plugins: [devSocketInCsp],
  base: "./",
  build: { outDir: "dist", emptyOutDir: true, chunkSizeWarningLimit: 2000 },
  test: { globals: true, environment: "node", include: ["test/**/*.test.ts"] },
});
