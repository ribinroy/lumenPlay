import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";

/** The rows of a windowed list are placed by src/music/shell.ts, measured from the list itself. */
describe("windowed music lists", () => {
  const css = readFileSync(join(__dirname, "../src/styles/music.css"), "utf8").replace(/\/\*[\s\S]*?\*\//g, "");
  it("hold their rows: without it, the songs lie over the cover and the title", () => {
    expect(css).toMatch(/\.mu-window > \.mu-song[^{]*\{[^}]*position: absolute/);
    expect(css).toMatch(/(^|\n)\.mu-window \{[^}]*position: relative/);
  });
});
