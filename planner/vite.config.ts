/// <reference types="vitest/config" />
import { defineConfig } from "vite";

// The renderer is plain TypeScript + MapLibre. base "./" so the built index.html loads from file:// inside Electron.
export default defineConfig({
  base: "./",
  build: { outDir: "dist", emptyOutDir: true, chunkSizeWarningLimit: 2000 },
  test: { globals: true, environment: "node", include: ["test/**/*.test.ts"] },
});
