/**
 * Settings → Display → Card size preview (Android CardSizePreview.kt): which titles, how many fit,
 * and that it opens under the row while the row (or its picker) has focus. Demo data only.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import type { MediaItem } from "../src/model";
import { P } from "../src/prefs";
import { cardSize, MAX_CARDS, STAGE_W, stageCards, stageFit } from "../src/screens/cardSizePreview";
import { settingsScreen } from "../src/screens/settings";

const it0 = (id: string, o: Partial<MediaItem> = {}): MediaItem =>
  ({ key: `plex:s:${id}`, kind: "plex", serverId: "s", serverName: "S", id, type: "movie", title: id, providerIds: {}, ...o });

afterEach(() => { vi.useRealTimers(); });

describe("card size preview", () => {
  it("a Continue Watching thumb first, then the most decorated library cards; hide watched honoured", () => {
    const rows = [
      { id: "movies", title: "Movies", items: [it0("a"), it0("b", { played: true }), it0("c", { alsoOn: ["jellyfin"] })] },
      { id: "continue_watching", title: "CW", items: [it0("cw")] },
    ];
    const cards = stageCards(rows, false, false)!;
    expect(cards.map((c) => c.item.id)).toEqual(["cw", "c", "b", "a"]);
    expect(cards.map((c) => c.landscape)).toEqual([true, false, false, false]);
    expect(stageCards(rows, false, true)!.map((c) => c.item.id)).toEqual(["cw", "c", "a"]);
    expect(stageCards(rows, true, false)!.every((c) => c.landscape)).toBe(true);
    expect(stageCards([], false, false)).toBeNull();
    expect(stageCards(null, false, false)).toBeNull();
  });

  it("only whole cards that fit; at least two, scaled down when even two don't", () => {
    const small = stageFit([true, false, false, false, false, false], 0.82);
    expect(small.fit).toBe(1);
    expect(small.count).toBeGreaterThanOrEqual(3);
    expect(small.count).toBeLessThanOrEqual(MAX_CARDS);
    const big = stageFit([true, true, true], 1.2);
    expect(big.count).toBe(2);
    expect(big.fit).toBeLessThan(1);
    expect(big.used * big.fit).toBeCloseTo(STAGE_W - 64, 5);
    expect(cardSize(true, 1)).toEqual([405.3, 228]);
  });

  it("opens under the Card size row while it has focus, and follows the size highlighted in its picker", async () => {
    vi.useFakeTimers();
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset(settingsScreen(app, "display"));
    await vi.advanceTimersByTimeAsync(50);
    app.dispatch("right", false);
    const id = `r:${P.CARD_SIZE.key}`;
    const row = () => root.querySelector(`[data-row="${id}"]`) as HTMLElement;
    const preview = () => root.querySelector(".cs-preview") as HTMLElement;
    expect(preview().classList.contains("on")).toBe(false);
    for (let i = 0; i < 40 && !row().classList.contains("focused"); i++) app.dispatch("down", false);
    await vi.advanceTimersByTimeAsync(10);
    expect(preview().classList.contains("on")).toBe(true);
    expect(preview().textContent).toContain("L · actual size");
    expect(preview().querySelectorAll(".pcard").length).toBeGreaterThanOrEqual(2);
    app.dispatch("ok", false); // the picker
    app.dispatch("down", false); // XL highlighted
    await vi.advanceTimersByTimeAsync(10);
    expect(preview().textContent).toContain("XL");
    app.dispatch("back", false); // picker closed: the row has focus again, its own size shows
    await vi.advanceTimersByTimeAsync(300);
    expect(preview().textContent).toContain("L · actual size");
    app.dispatch("down", false);
    expect(preview().classList.contains("on")).toBe(false);
    root.remove();
  });
});
