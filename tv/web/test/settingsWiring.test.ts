import { afterEach, describe, expect, it } from "vitest";
import type { MediaItem } from "../src/model";
import {
  cardLookOf, connectionAllows, connectionPolicy, get, P, preferHevc, resumeMode, setCardLook, spoilerArt, summaryHidden, withPref,
} from "../src/prefs";
import { rowLandscape } from "../src/screens/home";
import { card, watchedBadge, watchedKinds } from "../src/screens/cards";
import { detailsContent } from "../src/screens/heroDetails";
import { applyLook } from "../src/screens/settings";
import type { Settings } from "../src/store";

const base: Settings = { syncProgress: true };
const item = (o: Partial<MediaItem> = {}): MediaItem =>
  ({ key: "plex:s:1", kind: "plex", serverId: "s", serverName: "S", id: "1", type: "movie", title: "T", providerIds: {}, poster: "http://pms/p.jpg", ...o });
const episode = (o: Partial<MediaItem> = {}) => item({ type: "episode", seriesTitle: "Show", still: "http://pms/s.jpg", overview: "Who did it.", ...o });

afterEach(() => applyLook(base));

describe("Display settings on cards and Details", () => {
  it("Card artwork: library rows go landscape, Continue Watching / Up Next always are", () => {
    applyLook(base);
    expect(rowLandscape({ id: "movies", style: "portrait" })).toBe(false);
    expect(rowLandscape({ id: "continue_watching", style: "portrait" })).toBe(true);
    applyLook(withPref(base, P.CARD_ART, "landscape"));
    expect(rowLandscape({ id: "movies", style: "portrait" })).toBe(true);
  });

  it("Watched badges: a tick when watched, a count for a show, nothing otherwise; off hides them", () => {
    expect(watchedBadge(item({ played: true }))!.classList.contains("pc-watched")).toBe(true);
    // with marks shown: the servers it was watched on under the tick (Android WatchedBadge), alphabetical
    const both = item({ played: true, versions: [item({ played: true }), item({ key: "jellyfin:j:1", kind: "jellyfin", played: true })] });
    expect(Array.from(watchedBadge(both)!.querySelectorAll(".pc-wmark")).length).toBe(2);
    expect(watchedKinds(both)).toEqual(["jellyfin", "plex"]);
    expect(watchedBadge(item({ type: "show", unwatched: 120 }))!.textContent).toBe("99+");
    expect(watchedBadge(item())).toBeNull();
    applyLook(base);
    expect(card(item({ played: true }), "movies", false, 160, 240, -1).querySelector(".pc-watched")).not.toBeNull();
    applyLook(withPref(base, P.WATCHED_BADGES, false));
    expect(card(item({ played: true }), "movies", false, 160, 240, -1).querySelector(".pc-watched")).toBeNull();
  });

  it("Spoilers: unseen episodes' stills blur and their summaries hide", () => {
    const on = cardLookOf(withPref(withPref(base, P.BLUR_UNWATCHED, true), P.HIDE_SUMMARIES, true));
    expect(spoilerArt(episode(), true, on)).toBe(true);
    expect(spoilerArt(episode(), false, on)).toBe(false); // posters aren't spoilers
    expect(spoilerArt(episode({ played: true }), true, on)).toBe(false);
    expect(spoilerArt(episode({ positionMs: 5 }), true, on)).toBe(false);
    expect(summaryHidden(episode(), on)).toBe(true);
    expect(summaryHidden(item({ overview: "x" }), on)).toBe(false);
    expect(summaryHidden(episode(), cardLookOf(base))).toBe(false);

    setCardLook(on);
    expect(card(episode(), "up_next", true, 320, 180, -1).classList.contains("pc-spoiler")).toBe(true);
    expect(detailsContent(episode()).querySelector(".hero-text")).toBeNull();
    setCardLook(cardLookOf(base));
    expect(card(episode(), "up_next", true, 320, 180, -1).classList.contains("pc-spoiler")).toBe(false);
    expect(detailsContent(episode()).querySelector(".hero-text")!.textContent).toBe("Who did it.");
  });

  it("Lightweight mode marks <html>", () => {
    applyLook(withPref(base, P.LIGHTWEIGHT, true));
    expect(document.documentElement.classList.contains("lite")).toBe(true);
    applyLook(base);
    expect(document.documentElement.classList.contains("lite")).toBe(false);
  });
});

describe("player / server settings (accessors)", () => {
  it("Resume, HEVC, connection policy", () => {
    expect(resumeMode(base)).toBe("ask");
    expect(resumeMode(withPref(base, P.RESUME, "start"))).toBe("start");
    expect(preferHevc(withPref(base, P.PREFER_HEVC, true))).toBe(true);
    expect(preferHevc(withPref(withPref(base, P.PREFER_HEVC, true), P.TRANSCODE, false))).toBe(false);
    const local = withPref(base, P.JELLYFIN_CONNECTION, "local");
    expect(connectionPolicy(local, "emby")).toBe("local");
    expect(connectionAllows(local, "jellyfin", "http://192.168.0.5:8096")).toBe(true);
    expect(connectionAllows(local, "jellyfin", "https://jf.example.com")).toBe(false);
    expect(connectionAllows(local, "plex", "https://plex.example.com")).toBe(true);
    // Jellyfin has no relay: a stored "relay" reads as the default
    expect(get(withPref(base, P.JELLYFIN_CONNECTION, "relay"), P.JELLYFIN_CONNECTION)).toBe("remote");
  });

  it("the sync switch (every server) is Settings.syncProgress", () => {
    expect(get({ syncProgress: false }, P.REPORT_PROGRESS)).toBe(false);
    expect(withPref(base, P.REPORT_PROGRESS, false).syncProgress).toBe(false);
  });
});
