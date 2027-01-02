import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { readdirSync, readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import type { Plugin } from "vite";
import { mirrorFocused } from "./src/ui/hoverCss";
import { defineConfig } from "vitest/config";

declare const process: { env: Record<string, string | undefined> };

/**
 * Two builds from one codebase:
 *  - default (webOS / Tizen packages): ONE classic IIFE script, loadable from file://.
 *  - `VITE_TARGET=browser` (the public GitHub Pages build): ES modules, so hls.js can live in its
 *    own lazily loaded chunk; a proper <title>, description and favicon.
 * No build embeds a subtitle-site key: subtitle search goes through the user's own servers.
 */
const BROWSER = process.env.VITE_TARGET === "browser";

const TEST = !!process.env.VITEST;

/**
 * Builds that carry `?demo` (every src demo*.ts, buildTarget.ts DEMO_BUILD): `VITE_DEMO=1`, set by
 * the public website's workflow (pages.yml), plus the dev server and the tests. Never a package.
 */
const DEMO_ENV = process.env.VITE_DEMO === "1";

/** A demo module: any file under src whose name starts with "demo". */
export const DEMO_MODULE = /[\\/]src[\\/](?:.*[\\/])?demo[^\\/]*\.ts$/;

/**
 * Builds without the demo: `app.demo` becomes the constant false, so its branches go, and with them
 * every use of a demo module; those have no side effects to keep. By rule, not by list: a demo module
 * something still reaches fails the build, naming it.
 */
function demoOut(): Plugin {
  return {
    name: "lumenplay-demo-out",
    apply: "build",
    enforce: "pre",
    transform(code, id) {
      if (DEMO_MODULE.test(id)) return { code, map: null, moduleSideEffects: false };
      if (!/[\\/]src[\\/].*\.ts$/.test(id) || !/\bapp\.demo\b/.test(code)) return null;
      return { code: code.replace(/\b(?:this\.)?app\.demo\b/g, "false"), map: null };
    },
    generateBundle(_, bundle) {
      const left: string[] = [];
      for (const c of Object.values(bundle)) {
        if (c.type !== "chunk") continue;
        for (const [id, m] of Object.entries(c.modules)) if (DEMO_MODULE.test(id) && m.renderedLength > 0) left.push(`${id.replace(/^.*[\\/]src[\\/]/, "src/")} (${m.renderedExports.join(", ")})`);
      }
      if (left.length) this.error(`demo code in a build without the demo: ${left.join("; ")}. Reach it only inside \`if (app.demo)\` or \`if (DEMO_BUILD && …)\` (src/buildTarget.ts), not after an early return.`);
    },
  };
}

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
 * script may run but the app's own, YouTube's IFrame Player API (trailers) and Google's Cast sender (Chrome). Data stays open:
 * the user's own Plex / Jellyfin / Emby servers are at any address (http on the home network or
 * https), plus plex.tv, the weather services and GitHub's release API — so
 * connect / img / media allow any origin (blob: for hls.js's MediaSource and worker). Only in
 * the browser build: the TV packages run from file:// with nothing else on their origin.
 */
export const BROWSER_CSP = [
  "default-src 'self'",
  // + Google's Cast Web Sender (src/cast.ts: cast_sender.js and the Cast framework it loads)
  "script-src 'self' https://www.youtube.com https://s.ytimg.com https://www.gstatic.com",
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

/** Browser build: page metadata + favicon. */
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
        '  <link rel="manifest" href="./manifest.json">\n' +
        // site settings of a self-hosted copy (src/siteConfig.ts): tv/docker rewrites this file at
        // start-up; the default one limits nothing. A plain script: it runs before the app module.
        '  <script src="./config.js"></script>');
    },
    generateBundle() {
      this.emitFile({ type: "asset", fileName: "favicon.svg", source: icon("./browser/favicon.svg") });
      this.emitFile({ type: "asset", fileName: "icon.png", source: icon("../samsung-tizen/icon.png") });
      this.emitFile({ type: "asset", fileName: "config.js", source: "window.LUMENPLAY_CONFIG = {};\n" });
    },
  };
}

/**
 * Browser build: what makes the site an app that can be installed and opens without a connection: the manifest and
 * the service worker (browser/sw.js) with the list of this build's files. Its version is their content, so a build
 * with nothing new leaves the installed copies alone.
 */
function installable(): Plugin {
  const at = (p: string) => fileURLToPath(new URL(p, import.meta.url));
  return {
    name: "lumenplay-installable",
    enforce: "post",
    generateBundle: {
      order: "post",
      handler(_, bundle) {
        const manifest = readFileSync(at("./browser/manifest.json"), "utf8");
        this.emitFile({ type: "asset", fileName: "manifest.json", source: manifest });
        const hash = createHash("sha256").update(manifest);
        const files = new Set(["./", "manifest.json"]);
        for (const name of Object.keys(bundle).sort()) {
          const c = bundle[name];
          hash.update(name).update(c.type === "chunk" ? c.code : c.source);
          if (name !== "index.html" && !name.endsWith(".map")) files.add(name);
        }
        for (const f of readdirSync(at("./public/fonts")).filter((n) => n.endsWith(".ttf")).sort()) { files.add(`fonts/${f}`); hash.update(readFileSync(at(`./public/fonts/${f}`))); }
        const sw = readFileSync(at("./browser/sw.js"), "utf8");
        hash.update(sw);
        this.emitFile({
          type: "asset", fileName: "sw.js",
          source: sw.replace('"__LP_SW_VERSION__"', JSON.stringify(hash.digest("hex").slice(0, 16))).replace('["__LP_SW_FILES__"]', JSON.stringify([...files])),
        });
      },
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

/** Tests that need a process of their own (see `test` below). */
const NODE_TESTS = ["builds", "http", "httpOnly", "requests"].map((n) => `test/${n}.test.ts`);

export default defineConfig(({ command, isPreview }) => {
  const demo = DEMO_ENV || (command === "serve" && !isPreview);
  return {
    base: "./", // relative paths: file:// inside the TV package, any sub-path on GitHub Pages
    plugins: (BROWSER ? [browserPage(), hoverLooksFocused(), installable(), versionFile()] : [classicScript(), browserOnlyStubs(), versionFile()]).concat(demo ? [] : [demoOut()]),
    define: {
      __LP_BROWSER__: JSON.stringify(BROWSER),
      __LP_VERSION__: JSON.stringify(VERSION),
      __LP_DEMO__: JSON.stringify(demo),
      __LP_TEST__: JSON.stringify(TEST), // browser-only code paths that tests cover too (buildTarget.ts BROWSER_OR_TEST)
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
    test: {
      environment: "jsdom", testTimeout: 15_000,
      // vmThreads: a fresh jsdom and fresh modules per file, as with the default forks, but jsdom itself is
      // loaded once per worker instead of once per file (half the time). Its contexts have only jsdom's
      // globals, so the files that need Node's own (fetch streams, child builds) keep a process each.
      projects: [
        { extends: true, test: { name: "app", pool: "vmThreads", include: ["test/**/*.test.ts"], exclude: NODE_TESTS } },
        { extends: true, test: { name: "node", pool: "forks", include: NODE_TESTS } },
      ],
    },
  };
});
