import type { Plugin } from "vite";
import { defineConfig } from "vitest/config";

/**
 * TV packages load the app from file:// — Chromium refuses ES-module scripts there (origin
 * "null"), so the bundle is ONE classic script: IIFE output, and the injected
 * <script type="module" crossorigin> becomes a plain deferred <script>.
 */
function classicScript(): Plugin {
  return {
    name: "lumenplay-classic-script",
    enforce: "post",
    transformIndexHtml(html) {
      return html
        .replace(/<script type="module" crossorigin src=/g, "<script defer src=")
        .replace(/<link rel="stylesheet" crossorigin href=/g, '<link rel="stylesheet" href=');
    },
  };
}

export default defineConfig({
  base: "./", // relative paths: works from file:// inside the TV package
  plugins: [classicScript()],
  build: {
    target: "es2017", // webOS 5+ (Chromium 68) / Tizen 5+ (Chromium 63)
    outDir: "dist",
    emptyOutDir: true,
    assetsInlineLimit: 0,
    modulePreload: false,
    cssCodeSplit: false, // one style.css, linked from index.html
    cssTarget: "chrome61", // lowers `inset` etc. for the TV browsers (webOS 5+ Chrome 68, Tizen 5+ Chrome 63)
    rollupOptions: {
      output: { format: "iife", inlineDynamicImports: true, entryFileNames: "app.js", assetFileNames: "[name][extname]" },
    },
  },
  test: { environment: "jsdom" },
});
