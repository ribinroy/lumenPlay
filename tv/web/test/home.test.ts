import { describe, expect, it } from "vitest";
import { KRandom, khash } from "../src/demoArt";
import type { MediaItem } from "../src/model";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { pickColor } from "../src/screens/ambientColor";
import { detailsContent } from "../src/screens/heroDetails";
import { metaParts, runtime, sub, timeLeft } from "../src/screens/titleText";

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
    // the last minute still has a time left (the bar never stands alone); at / past the end: none
    expect(timeLeft(item({ durationMs: 50 * 60_000, positionMs: 50 * 60_000 - 20_000 }))).toBe("1m left");
    expect(timeLeft(item({ durationMs: 50 * 60_000, positionMs: 51 * 60_000 }))).toBeNull();
  });
  it("card second line", () => {
    expect(sub(item({ durationMs: 108 * 60_000 }), true)).toBe("Movie · 1h 48m");
    expect(sub(item({}), false)).toBe("Movie");
    expect(sub(item({ type: "episode", season: 2, episode: 4, title: "Driftwood" }), true)).toBe("S2 · E4 · Driftwood");
    expect(sub(item({ type: "show", unwatched: 13 }), false)).toBe("13 unwatched");
    expect(sub(item({ type: "show" }), false)).toBe("Series");
  });
});

describe("Home hero meta line (Android DetailsBlock)", () => {
  const long = item({ year: 2025, durationMs: 172 * 60_000, positionMs: 66 * 60_000, genres: ["Adventure", "Action"], rating: "PG-13", score: 7.4 });
  it("parts: year · runtime · genre (soft) · age rating · ★ score", () => {
    expect(metaParts(long)).toEqual([{ text: "2025" }, { text: "2h 52m" }, { text: "Adventure", soft: true }, { text: "PG-13" }, { text: "★ 7.4" }]);
    expect(metaParts({ ...long, score: 0 }).map((p) => p.text)).toEqual(["2025", "2h 52m", "Adventure", "PG-13"]);
    const ep = item({ type: "episode", season: 3, episode: 12, title: "A Long Episode Name", durationMs: 52 * 60_000, rating: "TV-MA", score: 8.26 });
    expect(metaParts(ep)).toEqual([{ text: "S3 · E12" }, { text: "A Long Episode Name", soft: true }, { text: "52m" }, { text: "TV-MA" }, { text: "★ 8.3" }]);
  });
  it("the bar shows exactly when the time left does, outside the shrinking parts", () => {
    const meta = detailsContent(long).querySelector(".hero-meta")!;
    expect(meta.querySelector(".parts")!.textContent).toBe("2025·2h 52m·Adventure·PG-13·★ 7.4");
    expect(meta.querySelector(".parts .prog, .parts .left")).toBeNull();
    expect(meta.querySelector(":scope > .prog")).not.toBeNull();
    expect(meta.querySelector(":scope > .left")!.textContent).toBe("1h 46m left");
    for (const x of [{ positionMs: 172 * 60_000 }, { played: true }, { positionMs: undefined }]) {
      const m = detailsContent({ ...long, ...x }).querySelector(".hero-meta")!;
      expect(m.querySelector(".prog")).toBeNull();
      expect(m.querySelector(".left")).toBeNull();
    }
  });
  it("styles: bar + time left never shrink; only the soft part and the parts box do", () => {
    const css = readFileSync(join(__dirname, "../src/styles.css"), "utf8");
    expect(css).toMatch(/\.hero-meta \.parts \{[^}]*flex: 0 1 auto;[^}]*min-width: 0;[^}]*overflow: hidden/);
    expect(css).toMatch(/\.hero-meta \.part \{[^}]*flex: none/);
    expect(css).toMatch(/\.hero-meta \.part\.soft \{[^}]*flex: 0 1 auto;[^}]*min-width: 0/);
    expect(css).toMatch(/\.hero-meta \.prog \{[^}]*flex: none/);
    expect(css).toMatch(/\.hero-meta \.left \{[^}]*flex: none/);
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
