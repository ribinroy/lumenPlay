/**
 * The two real builds (slow-ish: two Vite runs). Guards what the GitHub Pages release relies on:
 * the browser build never embeds an OpenSubtitles key, even with one in the environment, and the
 * TV build stays one classic script without hls.js or browser-only code.
 */
import { execFileSync } from "node:child_process";
import { mkdtempSync, readdirSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterAll, describe, expect, it } from "vitest";

const KEY = "lp-test-key-must-not-ship-7f3a9c";
const dirs: string[] = [];
afterAll(() => dirs.forEach((d) => rmSync(d, { recursive: true, force: true })));

function build(env: Record<string, string>): { files: string[]; read: (f: string) => string } {
  const out = mkdtempSync(join(tmpdir(), "lp-build-"));
  dirs.push(out);
  execFileSync(process.execPath, [join("node_modules", "vite", "bin", "vite.js"), "build", "--outDir", out, "--logLevel", "error"], {
    env: { ...process.env, VITE_TARGET: "", ...env },
    stdio: "pipe",
  });
  return { files: readdirSync(out), read: (f) => readFileSync(join(out, f), "utf8") };
}

describe("builds", () => {
  it("browser build: no OpenSubtitles key, hls.js in its own chunk, page metadata", () => {
    const b = build({ VITE_TARGET: "browser", OPENSUBTITLES_API_KEY: KEY, VITE_OPENSUBTITLES_API_KEY: KEY });
    const js = b.files.filter((f) => f.endsWith(".js"));
    for (const f of js) expect(b.read(f)).not.toContain(KEY);
    expect(js.some((f) => /^hls-.*\.js$/.test(f))).toBe(true);
    expect(b.read("app.js")).not.toContain("hlsManifestParsed"); // hls.js itself is lazy
    const html = b.read("index.html");
    expect(html).toContain('<meta name="description"');
    expect(html).toContain('href="./favicon.svg"');
    expect(html).toContain('src="./app.js"');
    expect(b.files).toContain("favicon.svg");
    expect(b.read("app.js")).toContain("pushState"); // URLs + browser Back (src/router.ts)
  }, 60_000);

  it("TV build: one classic script, no hls.js, no browser-only CSS", () => {
    const b = build({});
    expect(b.files.filter((f) => f.endsWith(".js"))).toEqual(["app.js"]);
    expect(b.read("app.js")).not.toContain("hlsManifestParsed");
    expect(b.read("index.html")).toContain('<script defer src="./app.js">');
    expect(b.read("style.css")).not.toContain("browser-note");
    expect(b.files).not.toContain("favicon.svg");
    expect(b.read("app.js")).not.toContain("pushState"); // the remote's Back alone drives the screens
    expect(b.read("app.js")).not.toContain("popstate");
  }, 60_000);
});
