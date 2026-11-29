import { describe, expect, it } from "vitest";
import { KRandom, khash } from "../src/demoArt";
import type { MediaItem } from "../src/model";
import { pickColor, runtime, sub, timeLeft } from "../src/screens/home";

const item = (o: Partial<MediaItem>): MediaItem => ({ key: "k", kind: "plex", serverId: "s", serverName: "S", id: "1", type: "movie", title: "T", providerIds: {}, ...o });

describe("Format (as components/Format.kt)", () => {
  it("runtime truncates to minutes, drops 0m", () => {
    expect(runtime(124 * 60_000)).toBe("2h 4m");
    expect(runtime(120 * 60_000)).toBe("2h");
    expect(runtime(52 * 60_000 + 59_000)).toBe("52m");
    expect(runtime(0)).toBeNull();
  });
  it("time left pads minutes over an hour", () => {
    expect(timeLeft(item({ durationMs: 124 * 60_000, positionMs: 57 * 60_000 }))).toBe("1h 07m left");
    expect(timeLeft(item({ durationMs: 50 * 60_000, positionMs: 16 * 60_000 }))).toBe("34m left");
    expect(timeLeft(item({ durationMs: 50 * 60_000 }))).toBeNull();
  });
  it("card second line", () => {
    expect(sub(item({ durationMs: 108 * 60_000 }), true)).toBe("Movie · 1h 48m");
    expect(sub(item({}), false)).toBe("Movie");
    expect(sub(item({ type: "episode", season: 2, episode: 4, title: "Driftwood" }), true)).toBe("S2 · E4 · Driftwood");
    expect(sub(item({ type: "show", unwatched: 13 }), false)).toBe("13 unwatched");
    expect(sub(item({ type: "show" }), false)).toBe("Series");
  });
});

describe("demo art PRNG (Kotlin XorWow port)", () => {
  it("is deterministic and in range", () => {
    const a = new KRandom(khash("glass-orchard")), b = new KRandom(khash("glass-orchard"));
    const xs = Array.from({ length: 50 }, () => a.nextFloat());
    expect(xs).toEqual(Array.from({ length: 50 }, () => b.nextFloat()));
    expect(xs.every((x) => x >= 0 && x < 1)).toBe(true);
    const r = new KRandom(7);
    for (let i = 0; i < 100; i++) { const v = r.nextIntUntil(170); expect(v >= 0 && v < 170).toBe(true); }
  });
  it("hashes like Kotlin Int arithmetic (non-negative)", () => {
    expect(khash("")).toBe(1125899907);
    expect(khash("northern-static")).toBeGreaterThanOrEqual(0);
  });
});

describe("ambient colour pick", () => {
  it("prefers the vibrant swatch over a dark dominant one", () => {
    const px: number[] = [];
    for (let i = 0; i < 900; i++) px.push(10, 12, 20, 255);  // mostly near-black
    for (let i = 0; i < 200; i++) px.push(217, 82, 122, 255); // a vibrant pink
    const c = parseInt(pickColor(px).slice(1), 16);
    expect((c >> 16) & 255).toBeGreaterThan(150); // red-dominant pink, not the black
  });
});
