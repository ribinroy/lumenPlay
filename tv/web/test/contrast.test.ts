/** Music: small text stays readable on a cover's colour, whatever the cover. */
import { describe, expect, it } from "vitest";
import { BAR, behind, contrast, FAINT, GLOW, luminance, tame } from "../src/music/contrast";
import { volumeGlyph } from "../src/music/volume";

describe("a cover's colour behind text", () => {
  it("measures as WCAG does", () => {
    expect(contrast([255, 255, 255], [0, 0, 0])).toBeCloseTo(21, 5);
    expect(contrast([119, 119, 119], [255, 255, 255])).toBeCloseTo(4.48, 2);
  });
  it("grey text keeps 4.5 to 1, dim lyrics (large) 3 to 1, on every colour", () => {
    const steps = ["00", "33", "66", "99", "cc", "ff"];
    for (const r of steps) for (const g of steps) for (const b of steps) for (const at of [GLOW, BAR]) {
      const back = behind(tame(`#${r}${g}${b}`, at), at);
      expect(contrast(FAINT, back)).toBeGreaterThanOrEqual(4.5);
      const lyric = back.map((v) => v * 0.52 + 255 * 0.48) as [number, number, number];
      expect(contrast(lyric, back)).toBeGreaterThanOrEqual(3);
    }
  });
  it("leaves a dark one alone, and keeps the hue of one it darkens", () => {
    expect(tame("#402060", GLOW)).toBe("#402060");
    const [r, g, b] = [1, 3, 5].map((i) => parseInt(tame("#ff8000", GLOW).slice(i, i + 2), 16));
    expect([Math.abs(g / r - 0.5) < 0.02, b, r > 60]).toEqual([true, 0, true]);
    expect(luminance(behind(tame("#ffffff", GLOW), GLOW))).toBeGreaterThan(0.05); // no darker than needed
  });
});

it("the volume's icon: muted, low, high", () => {
  expect([volumeGlyph(1, false), volumeGlyph(0.3, false), volumeGlyph(0, false), volumeGlyph(1, true)]).toEqual(["volume", "low", "muted", "muted"]);
});
