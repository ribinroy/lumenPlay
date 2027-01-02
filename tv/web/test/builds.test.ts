/**
 * The two real builds (slow-ish: two Vite runs). Guards what the GitHub Pages release relies on:
 * no build embeds a subtitle-site key or talks to OpenSubtitles (subtitle search goes through the
 * user's servers), even with an old key in the environment, and the TV build stays one classic
 * script without hls.js or browser-only code.
 */
import { execFileSync } from "node:child_process";
import { existsSync, mkdtempSync, readdirSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { parse } from "acorn";
import { afterAll, describe, expect, it } from "vitest";
import { demoProblems } from "../../../scripts/check-demo.mjs";

const KEY = "lp-test-key-must-not-ship-7f3a9c";
const dirs: string[] = [];
afterAll(() => dirs.forEach((d) => rmSync(d, { recursive: true, force: true })));

function build(env: Record<string, string>): { out: string; files: string[]; read: (f: string) => string } {
  const out = mkdtempSync(join(tmpdir(), "lp-build-"));
  dirs.push(out);
  execFileSync(process.execPath, [join("node_modules", "vite", "bin", "vite.js"), "build", "--outDir", out, "--logLevel", "error"], {
    env: { ...process.env, VITE_TARGET: "", ...env },
    stdio: "pipe",
  });
  return { out, files: readdirSync(out), read: (f) => readFileSync(join(out, f), "utf8") };
}

describe("builds", () => {
  it("browser build: no OpenSubtitles key or client, hls.js in its own chunk, page metadata", () => {
    const b = build({ VITE_TARGET: "browser", OPENSUBTITLES_API_KEY: KEY, VITE_OPENSUBTITLES_API_KEY: KEY });
    const js = b.files.filter((f) => f.endsWith(".js"));
    for (const f of js) { expect(b.read(f)).not.toContain(KEY); expect(b.read(f)).not.toContain("api.opensubtitles.com"); }
    expect(js.some((f) => /^hls-.*\.js$/.test(f))).toBe(true);
    expect(b.read("app.js")).not.toContain("hlsManifestParsed"); // hls.js itself is lazy
    const html = b.read("index.html");
    expect(html).toContain('<meta name="description"');
    expect(html).toContain('<meta name="referrer" content="strict-origin-when-cross-origin">');
    // a Content-Security-Policy before any script: only the app's own, YouTube's and Google's Cast sender
    const csp = /<meta http-equiv="Content-Security-Policy" content="([^"]+)">/.exec(html);
    expect(csp).not.toBeNull();
    expect(html.indexOf("Content-Security-Policy")).toBeLessThan(html.indexOf("<script"));
    expect(csp![1]).toContain("script-src 'self' https://www.youtube.com https://s.ytimg.com https://www.gstatic.com;");
    expect(csp![1]).toContain("connect-src * data: blob:"); // the user's servers are anywhere
    expect(csp![1]).toContain("object-src 'none'");
    expect(html).not.toMatch(/<script(?![^>]*\bsrc=)[^>]*>/); // no inline script for the policy to block
    expect(html).toContain('href="./favicon.svg"');
    expect(html).toContain('src="./app.js"');
    expect(b.files).toContain("favicon.svg");
    // it can be installed: the manifest, and a service worker that knows this build's files (browser/sw.js)
    expect(html).toContain('<link rel="manifest" href="./manifest.json">');
    for (const i of JSON.parse(b.read("manifest.json")).icons) expect(b.files).toContain(i.src.slice(2));
    const kept: string[] = JSON.parse(/^const FILES = (.*);$/m.exec(b.read("sw.js"))![1]);
    for (const f of kept.slice(1)) expect(existsSync(join(b.out, f)), f).toBe(true);
    for (const f of [...js.filter((n) => n !== "sw.js"), "style.css", "fonts/manrope_bold.ttf"]) expect(kept).toContain(f);
    expect(b.read("sw.js")).not.toContain("__LP_");
    expect(b.read("app.js")).toContain("pushState"); // URLs + browser Back (src/router.ts)
    expect(b.read("style.css")).toContain(".eg-grid"); // the player's episode grid (playerEpisodeGrid.ts)
    // Details' YouTube trailer view (screens/youtubeTrailer.ts, styles/youtube-trailer.css)
    const all = js.map((f) => b.read(f)).join("\n");
    expect(all).toContain("youtube.com/iframe_api"); // the IFrame Player API, loaded lazily
    expect(all).toContain("youtube-nocookie.com");
    expect(all).toContain("RemoteTrailers");
    expect(b.read("style.css")).toContain(".ytshelf");
    // Google Cast (src/cast.ts): Google's sender script, loaded only in a Chrome that has it
    expect(all).toContain("www.gstatic.com/cv/js/sender/v1/cast_sender.js");
    expect(all).toContain("__onGCastApiAvailable");
    expect(b.read("style.css")).toContain(".cast-mini");
  }, 60_000);

  it("TV build: one classic script, no hls.js, no browser-only CSS, no OpenSubtitles key", () => {
    const b = build({ VITEST: "", OPENSUBTITLES_API_KEY: KEY }); // as released: no test-only paths (BROWSER_OR_TEST)
    expect(b.files.filter((f) => f.endsWith(".js"))).toEqual(["app.js"]);
    expect(b.read("app.js")).not.toContain(KEY);
    expect(b.read("app.js")).not.toContain("api.opensubtitles.com");
    expect(b.read("app.js")).not.toContain("hlsManifestParsed");
    expect(b.read("index.html")).toContain('<script defer src="./app.js">');
    expect(b.read("index.html")).toContain('<meta name="referrer" content="strict-origin-when-cross-origin">');
    expect(b.read("index.html")).not.toContain("Content-Security-Policy"); // file:// packages: the app is alone on its origin
    expect(b.read("style.css")).not.toContain("blocked-note");
    expect(b.files).not.toContain("favicon.svg");
    for (const f of ["manifest.json", "sw.js"]) expect(b.files).not.toContain(f);
    expect(b.read("app.js")).not.toContain("serviceWorker");
    expect(b.read("app.js")).not.toContain("pushState"); // the remote's Back alone drives the screens
    expect(b.read("app.js")).not.toContain("popstate");
    // the remote-driven episode carousel stays: no browser episode grid, its code or its CSS
    expect(b.read("app.js")).not.toContain("eg-scroll");
    expect(b.read("style.css")).not.toContain("egrid");
    expect(b.read("style.css")).toContain(".es-track");
    // no Google Cast in a TV package: the TV is the screen (no sender script, no Cast code or CSS)
    expect(b.read("app.js")).not.toContain("cast_sender");
    expect(b.read("app.js")).not.toContain("gstatic");
    expect(b.read("app.js")).not.toContain("__onGCastApiAvailable");
    expect(b.read("app.js")).not.toContain("DEFAULT_MEDIA_RECEIVER_APP_ID");
    expect(b.read("app.js")).not.toContain("Casting to");
    expect(b.read("style.css")).not.toContain("cast-mini");
    expect(b.read("style.css")).not.toContain("mp-cast");
    // no YouTube trailers on the TVs (embeds fail in packaged apps): none of its code or CSS
    for (const s of ["youtube", "iframe_api", "RemoteTrailers", "ytimg", "yt-screen", "ytshelf", "yt-panel"]) expect(b.read("app.js").toLowerCase()).not.toContain(s.toLowerCase());
    expect(b.read("style.css")).not.toContain("ytshelf");
    // the oldest TV browsers (LG webOS 6 = Chrome 79) can't parse newer syntax: no `?.` / `??`
    // (Chrome 80), class fields, `??=`, … The build lowers to vite.config.ts build.target; a Vite
    // or esbuild upgrade must not let that drift.
    expect(() => parse(b.read("app.js"), { ecmaVersion: 2017, sourceType: "script" })).not.toThrow();
  }, 60_000);

  // `?demo`: on the website only (VITE_DEMO=1, pages.yml), by the file rule of vite.config.ts demoOut
  it("the demo is in the website's build and in no other", () => {
    for (const env of [{ VITEST: "" }, { VITE_TARGET: "browser" }] as Record<string, string>[]) {
      const b = build({ VITE_DEMO: "", ...env });
      expect(demoProblems("out", b.out)).toEqual([]);
      expect(b.read("app.js")).not.toContain("demo\\b"); // ?demo is not even looked for
      expect(b.read("app.js")).not.toContain("demo:backdrop");
      expect(b.read("app.js")).not.toContain("demo-jellyfin");
    }
    expect(demoProblems("in", build({ VITE_TARGET: "browser", VITE_DEMO: "1" }).out)).toEqual([]);
  }, 60_000);
});
