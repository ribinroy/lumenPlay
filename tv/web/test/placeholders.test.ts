/** No picture, or one that fails to load: the fitting placeholder, never an empty box or the picture before. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
vi.mock("../src/buildTarget", () => ({ BROWSER_BUILD: true, BROWSER_OR_TEST: true, DEMO_BUILD: false }));
import { App } from "../src/app";
import { channelLogo } from "../src/live/text";
import { channelInitials, channelItem, type LiveChannel } from "../src/live/guide";
import type { MediaItem } from "../src/model";
import { installMediaSession } from "../src/music/keys";
import { cover, noCoverSrc } from "../src/music/parts";
import { installMusic, music } from "../src/music/store";
import { card, cellArt, hydrateArt } from "../src/screens/cards";
import { upNextCard } from "../src/screens/playerSkip";
import { episodeCard } from "../src/screens/playerShelf";
import { backArt, h } from "../src/ui/dom";

interface Pic { onload: (() => void) | null; onerror: (() => void) | null; src: string }
let made: Pic[] = [];
beforeEach(() => {
  made = [];
  vi.stubGlobal("Image", function () {
    const i = document.createElement("img") as unknown as Pic & { decode: unknown };
    Object.defineProperty(i, "src", { value: "", writable: true });
    i.decode = undefined;
    made.push(i);
    return i;
  });
});
afterEach(() => vi.unstubAllGlobals());

const film = (o: Partial<MediaItem> = {}): MediaItem => ({ key: "plex:s:1", kind: "plex", serverId: "s", serverName: "S", id: "1", type: "movie", title: "Film", providerIds: {}, ...o } as MediaItem);
const channel = (o: Partial<LiveChannel> = {}): LiveChannel => ({ key: "jellyfin:s:c", kind: "jellyfin", serverId: "s", serverName: "S", id: "c", name: "Harbour One", number: "5", now: null, ...o } as LiveChannel);
const none = (e: HTMLElement): boolean => e.classList.contains("pc-fallback");

describe("cards", () => {
  const all: Array<[string, (src?: string) => HTMLElement]> = [
    ["a film", (src) => card(film({ poster: src }), "r", false, 100, 150, -1)],
    ["a far film", (src) => { const c = card(film({ poster: src }), "r", false, 100, 150, -1, true); hydrateArt(c); return c; }],
    ["an episode of the player's shelf", (src) => { const c = episodeCard(film({ type: "episode", still: src }), false), at = c.getAttribute("data-art"); if (at) cellArt(c, at); return c; }],
    ["an extra, a trailer, a missing episode", (src) => { const c = h("div", { class: "pcard" }, h("div", { class: "pc-art" })); cellArt(c, src); return c; }],
  ];
  for (const [name, make] of all) it(`${name}: the gradient without a picture and for one that fails, not for one that loads`, () => {
    expect(none(make())).toBe(true);
    const bad = make("http://x/bad"), good = make("http://x/good");
    expect([none(bad), none(good)]).toEqual([false, false]);
    made[0].onerror!(); made[1].onload!();
    expect([none(bad), bad.classList.contains("pc-loading"), none(good)]).toEqual([true, false, false]);
  });

  it("a channel: its initials, whatever is on", () => {
    expect([channelInitials("5  Harbour One"), channelInitials("harbour one two"), channelInitials("Arte")]).toEqual(["HO", "HO", "A"]);
    const on = { id: "p", channelId: "c", title: "Evening News", startMs: 0, endMs: 10 };
    const text = (e: HTMLElement): string | undefined => e.querySelector(".pc-initials")?.textContent ?? undefined;
    expect(text(card(channelItem(channel({ now: on }), 5), "r", true, 200, 100, -1))).toBe("HO");
    const c = card(channelItem(channel({ now: on, logo: "http://x/logo" }), 5), "r", true, 200, 100, -1);
    expect(text(c)).toBeUndefined();
    made[0].onerror!();
    expect(text(c)).toBe("HO");
  });
  it("a channel's logo in the guide: initials, and the broken image goes", () => {
    const l = channelLogo(channel({ logo: "http://x/logo" }));
    l.querySelector("img")!.onerror!(new Event("error") as never);
    expect([l.textContent, l.querySelector("img"), l.classList.contains("has"), channelLogo(channel()).textContent]).toEqual(["HO", null, false, "HO"]);
  });
});

describe("small pictures (Up Next, requests, Identify)", () => {
  it("only a picture that loaded is set over the stylesheet's gradient", () => {
    const b = h("div");
    backArt(b, undefined);
    backArt(b, "http://x/1");
    expect(b.style.backgroundImage).toBe("");
    made[0].onload!();
    expect(b.style.backgroundImage).toContain("http://x/1");
  });
  it("the next title never shows the one before, nor one overtaken", () => {
    const c = upNextCard(), img = c.el.querySelector(".un-img") as HTMLElement;
    c.show(film({ still: "http://x/1" })); made[0].onload!();
    c.show(film({ still: "http://x/2" }));
    expect(img.style.backgroundImage).toBe("");
    c.show(film());
    made[1].onload!();
    expect(img.style.backgroundImage).toBe("");
  });
});

describe("the system's media controls", () => {
  it("the cover; the note without one, and once it failed", () => {
    vi.stubGlobal("MediaMetadata", class { constructor(o: object) { Object.assign(this, o); } });
    vi.stubGlobal("Path2D", class {});
    const ctx = { createLinearGradient: () => ({ addColorStop() {} }), fillRect() {}, translate() {}, scale() {}, stroke() {} };
    vi.spyOn(HTMLCanvasElement.prototype, "getContext").mockReturnValue(ctx as never);
    vi.spyOn(HTMLCanvasElement.prototype, "toDataURL").mockReturnValue("data:image/png;base64,note");
    const ms = { metadata: null as { artwork: Array<{ src: string }> } | null, playbackState: "", setActionHandler() {} };
    Object.defineProperty(navigator, "mediaSession", { value: ms, configurable: true });
    const root = document.createElement("div");
    const app = new App(root);
    installMusic(app, { stopForPlayback: vi.fn(), unblock: vi.fn() }, () => undefined);
    installMediaSession(app);
    const p = music(app).player;
    const song = (id: string, art?: string) => ({ type: "track" as const, refs: [{ kind: "plex" as const, serverId: "s", id }], title: id, artist: "A", album: "B", durationMs: 1000, art });
    const src = (): string => ms.metadata!.artwork[0].src;
    p.play([song("a", "http://x/a")], 0);
    expect(src()).toBe("http://x/a");
    cover("", "http://x/a", 120);
    made[made.length - 1].onerror!();
    expect([src(), noCoverSrc()]).toEqual(["data:image/png;base64,note", "data:image/png;base64,note"]);
    p.play([song("b")], 0);
    expect(src()).toBe("data:image/png;base64,note");
    vi.restoreAllMocks();
    delete (navigator as { mediaSession?: unknown }).mediaSession;
  });
});
