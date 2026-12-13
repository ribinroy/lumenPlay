import { execFileSync } from "node:child_process";
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import type { Plugin } from "vite";
import { mirrorFocused } from "./src/ui/hoverCss";
import { defineConfig } from "vitest/config";

declare const process: { env: Record<string, string | undefined> };

/**
 * Two builds from one codebase:
 *  - default (webOS / Tizen packages): ONE classic IIFE script, loadable from file://.
 *  - `VITE_TARGET=browser` (the public GitHub Pages build): ES modules, so hls.js can live in its
 *    own lazily loaded chunk; a proper <title>, description and favicon; and NO built-in
 *    OpenSubtitles key, whatever the environment says (users bring their own).
 */
const BROWSER = process.env.VITE_TARGET === "browser";

// Browser build: the key must never be embedded. Drop it from the environment before anything
// (Vite's own VITE_* env loading, other config code) can read it; checked again after the build.
const leakedKeys = [process.env.OPENSUBTITLES_API_KEY, process.env.VITE_OPENSUBTITLES_API_KEY, localPropertiesKey()]
  .filter((k): k is string => !!k && k.length >= 8);
if (BROWSER) {
  delete process.env.OPENSUBTITLES_API_KEY;
  delete process.env.VITE_OPENSUBTITLES_API_KEY;
}
// Tests never see a built-in key, whatever the environment has (the release job sets the secret,
// the Docker build doesn't): tests that need one pass it in, so results don't depend on the CI job.
const TEST = !!process.env.VITEST;
const OPENSUBTITLES_KEY = BROWSER || TEST ? "" : process.env.OPENSUBTITLES_API_KEY ?? process.env.VITE_OPENSUBTITLES_API_KEY ?? "";

// The app's version is the latest release tag (vX.Y.Z), as for the Android app (app/build.gradle.kts):
// nobody bumps a file by hand. Without git history (the Docker build) it is package.json's, which
// that build sets from the tag. app.ts gets it here; the webOS / Tizen manifests from dist/version.txt
// (tv/scripts/package.mjs), so a package always says what its app says.
function tagVersion(): string | undefined {
  try {
    const tag = execFileSync("git", ["describe", "--tags", "--abbrev=0", "--match", "v[0-9]*.[0-9]*.[0-9]*"],
      { cwd: fileURLToPath(new URL(".", import.meta.url)), encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] }).trim();
    return /^v\d+\.\d+\.\d+$/.test(tag) ? tag.slice(1) : undefined;
  } catch {
    return undefined; // no git, or no tag in a shallow clone
  }
}
const VERSION: string = tagVersion() ??
  JSON.parse(readFileSync(fileURLToPath(new URL("./package.json", import.meta.url)), "utf8")).version;

/** dist/version.txt: the version this build shows, for tv/scripts/package.mjs's manifests. */
function versionFile(): Plugin {
  return {
    name: "lumenplay-version-file",
    apply: "build",
    writeBundle(opts) { if (opts.dir) writeFileSync(`${opts.dir}/version.txt`, `${VERSION}\n`); },
  };
}

function localPropertiesKey(): string | undefined {
  const f = fileURLToPath(new URL("../../local.properties", import.meta.url));
  if (!existsSync(f)) return undefined;
  const m = /^\s*OPENSUBTITLES_API_KEY\s*=\s*(.+?)\s*$/m.exec(readFileSync(f, "utf8"));
  return m ? m[1] : undefined;
}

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

/**
 * Browser build: a Content-Security-Policy. The public build shares its origin
 * (https://ribinroy.github.io) with other pages, and its web storage holds sign-in tokens, so no
 * script may run but the app's own and YouTube's IFrame Player API (trailers). Data stays open:
 * the user's own Plex / Jellyfin / Emby servers are at any address (http on the home network or
 * https), plus plex.tv, OpenSubtitles, the weather services and GitHub's release API — so
 * connect / img / media allow any origin (blob: for hls.js's MediaSource and worker). Only in
 * the browser build: the TV packages run from file:// with nothing else on their origin.
 */
export const BROWSER_CSP = [
  "default-src 'self'",
  "script-src 'self' https://www.youtube.com https://s.ytimg.com",
  "style-src 'self' 'unsafe-inline'", // element styles set from code (positions, ambient colour)
  "img-src * data: blob:",
  "media-src * data: blob:",
  "connect-src * data: blob:",
  "font-src 'self' data:",
  "frame-src https://www.youtube-nocookie.com https://www.youtube.com",
  "worker-src 'self' blob:",
  "child-src 'self' blob: https://www.youtube-nocookie.com https://www.youtube.com", // older Safari: workers + frames
  "manifest-src 'self'",
  "object-src 'none'",
  "base-uri 'self'",
  "form-action 'self'",
].join("; ");

/** Browser build: page metadata + favicon, and a hard stop if an OpenSubtitles key slipped in. */
function browserPage(): Plugin {
  const icon = (p: string) => readFileSync(fileURLToPath(new URL(p, import.meta.url)));
  return {
    name: "lumenplay-browser-page",
    enforce: "post",
    transformIndexHtml(html) {
      return html
        // first in <head>: the policy covers every script after it (BROWSER_CSP)
        .replace(/<meta charset="utf-8">/, `<meta charset="utf-8">\n  <meta http-equiv="Content-Security-Policy" content="${BROWSER_CSP}">`)
        // phones / tablets: a real viewport (src/mobile); desktops ignore it and keep the scaled stage
        .replace(/<meta name="viewport"[^>]*>/, '<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover, interactive-widget=resizes-content">')
        .replace(/<title>[^<]*<\/title>/,
        "<title>LumenPlay — Plex, Jellyfin &amp; Emby in one player</title>\n" +
        '  <meta name="description" content="LumenPlay in your browser: connect your own Plex, Jellyfin or Emby server, browse one merged library and play it. Sign-ins stay in this browser.">\n' +
        '  <meta name="theme-color" content="#05070d">\n' +
        '  <link rel="icon" type="image/svg+xml" href="./favicon.svg">\n' +
        '  <link rel="icon" type="image/png" sizes="512x512" href="./icon.png">\n' +
        '  <link rel="apple-touch-icon" href="./icon.png">\n' +
        // site settings of a self-hosted copy (src/siteConfig.ts): tv/docker rewrites this file at
        // start-up; the default one limits nothing. A plain script: it runs before the app module.
        '  <script src="./config.js"></script>');
    },
    generateBundle(_o, bundle) {
      this.emitFile({ type: "asset", fileName: "favicon.svg", source: icon("./browser/favicon.svg") });
      this.emitFile({ type: "asset", fileName: "icon.png", source: icon("../samsung-tizen/icon.png") });
      this.emitFile({ type: "asset", fileName: "config.js", source: "window.LUMENPLAY_CONFIG = {};\n" });
      for (const f of Object.values(bundle)) {
        const text = f.type === "chunk" ? f.code : typeof f.source === "string" ? f.source : "";
        if (leakedKeys.some((k) => text.includes(k))) this.error(`OpenSubtitles API key found in ${f.fileName} — the browser build must not embed it`);
      }
    },
  };
}

/**
 * Browser build: a mouse hover only highlights (ui/pointer.ts web rules) — drawn with the
 * remote's focus look: each `.focused` rule gets a `.hover` copy (src/ui/hoverCss.ts).
 */
function hoverLooksFocused(): Plugin {
  return {
    name: "lumenplay-hover-looks-focused",
    enforce: "pre",
    transform(code, id) {
      return /\.css(\?|$)/.test(id) && !/[?&](url|raw)\b/.test(id) ? { code: mirrorFocused(code), map: null } : null;
    },
  };
}

/**
 * TV builds: browser-only modules are replaced by stubs, so the packages stay byte-for-byte as
 * before. src/hls.ts (the hls.js loader): its call is dead code there (BROWSER_BUILD), but the
 * dynamic import alone would pull Vite's preload helper in. styles/browser.css: rules only the
 * browser build uses. src/mobile/index.ts: mobile mode (phones / tablets) and styles/mobile/*.css.
 * src/router.ts: URLs and the browser's Back / Forward.
 */
function browserOnlyStubs(): Plugin {
  const stubs: Array<[string, RegExp, string]> = [
    ["./hls", /[\\/]src[\\/]engine\.ts$/, "export function hlsSession() { return null; }"],
    ["./styles/browser.css", /[\\/]src[\\/]main\.ts$/, "export {};"],
    // mobile mode (phones / tablets) + its CSS: calls are behind BROWSER_BUILD, this drops the import
    ["./mobile/index", /[\\/]src[\\/]main\.ts$/, "export function installMobile() {} export function mobileFit() { return false; }"],
    // URLs + browser Back (src/router.ts): the TV remote's Back drives the screen stack alone
    ["./router", /[\\/]src[\\/]main\.ts$/, "export function installRouter() {}"],
  ];
  const PREFIX = "\0lumenplay-stub:";
  return {
    name: "lumenplay-browser-only-stubs",
    apply: "build",
    enforce: "pre",
    resolveId(id, importer) {
      const i = stubs.findIndex(([spec, from]) => id === spec && !!importer && from.test(importer));
      return i >= 0 ? PREFIX + i : null;
    },
    load(id) { return id.startsWith(PREFIX) ? stubs[Number(id.slice(PREFIX.length))][2] : null; },
  };
}

export default defineConfig({
  base: "./", // relative paths: file:// inside the TV package, any sub-path on GitHub Pages
  plugins: BROWSER ? [browserPage(), hoverLooksFocused(), versionFile()] : [classicScript(), browserOnlyStubs(), versionFile()],
  define: {
    __LP_BROWSER__: JSON.stringify(BROWSER),
    __LP_VERSION__: JSON.stringify(VERSION),
    __LP_TEST__: JSON.stringify(TEST), // browser-only code paths that tests cover too (buildTarget.ts BROWSER_OR_TEST)
    __LP_OPENSUBTITLES_KEY__: JSON.stringify(OPENSUBTITLES_KEY),
    // the player's built-in key (opensubtitles.ts); "" in the browser build (see the guard above)
    __OPENSUBTITLES_KEY__: JSON.stringify(OPENSUBTITLES_KEY),
    "import.meta.env.VITE_OPENSUBTITLES_API_KEY": JSON.stringify(OPENSUBTITLES_KEY),
  },
  build: {
    // pinned: Vite's default target changes between majors. webOS 5+ (Chromium 68) / Tizen 5+
    // (Chromium 63); webOS 6 is Chrome 79 (no ?. / ??). test/builds.test.ts parses app.js as ES2017.
    target: "es2017",
    outDir: "dist",
    emptyOutDir: true,
    assetsInlineLimit: 0,
    modulePreload: false,
    cssCodeSplit: false, // one style.css, linked from index.html
    cssTarget: "chrome61", // lowers `inset` etc. for the TV browsers (webOS 5+ Chrome 68, Tizen 5+ Chrome 63)
    rollupOptions: {
      output: BROWSER
        ? { format: "es", entryFileNames: "app.js", chunkFileNames: "[name]-[hash].js", assetFileNames: "[name][extname]" }
        : { format: "iife", inlineDynamicImports: true, entryFileNames: "app.js", assetFileNames: "[name][extname]" },
    },
  },
  // 15 s per test: the screen tests wait on real timers and some CI runners are slow
  test: { environment: "jsdom", testTimeout: 15_000 },
});
