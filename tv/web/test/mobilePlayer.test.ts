import { describe, expect, it } from "vitest";
import { mobileCueCss, previewLeft, scrubFraction, scrubTime } from "../src/mobile/player";

describe("mobile player: scrubber by touch", () => {
  it("finger x → fraction of the track, clamped to its ends", () => {
    expect(scrubFraction(100, 100, 600)).toBe(0);
    expect(scrubFraction(400, 100, 600)).toBe(0.5);
    expect(scrubFraction(700, 100, 600)).toBe(1);
    expect(scrubFraction(20, 100, 600)).toBe(0); // past the left end
    expect(scrubFraction(900, 100, 600)).toBe(1); // past the right end
    expect(scrubFraction(300, 100, 0)).toBe(0); // not laid out
  });

  it("finger x → time: never past the last second, 0 without a duration", () => {
    expect(scrubTime(400, 100, 600, 6_000_000)).toBe(3_000_000);
    expect(scrubTime(800, 100, 600, 6_000_000)).toBe(5_999_000);
    expect(scrubTime(400, 100, 600, 0)).toBe(0);
  });

  it("the preview centres over the finger and stays on screen", () => {
    // 300 px box, 168 px picture inside, 844 px wide screen, 8 px margin
    expect(previewLeft(0.5, 82, 680, 300, 168, 844, 8)).toBe(82 + 340 - 150);
    expect(previewLeft(0, 82, 680, 300, 168, 844, 8)).toBe(8 + 84 - 150); // pinned at the left
    expect(previewLeft(1, 82, 680, 300, 168, 844, 8)).toBe(844 - 8 - 84 - 150); // and the right
    expect(previewLeft(0.5, 0, 100, 300, 168, 100, 8)).toBe(50 - 150); // screen narrower than it: centred
  });
});

describe("mobile player: subtitle size", () => {
  it("scopes the cue rules to html.m and scales the TV px size with the picture", () => {
    const css = ".player .video::cue{font-family:Manrope,sans-serif;font-size:49.0px;color:#fff}";
    expect(mobileCueCss(css)).toBe("html.m .player .video::cue{font-family:Manrope,sans-serif;font-size:max(14px,min(4.26vh,2.4vw));color:#fff}");
  });

  it("keeps the size setting (large = 1.2×) and handles two rules", () => {
    const out = mobileCueCss(".a::cue{font-size:58.8px}.b .cue-line{font-size:58.8px}");
    expect(out).toBe("html.m .a::cue{font-size:max(16.8px,min(5.11vh,2.88vw))}html.m .b .cue-line{font-size:max(16.8px,min(5.11vh,2.88vw))}");
  });
});
