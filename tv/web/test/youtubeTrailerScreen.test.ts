/**
 * Browser build: Details' icon-only Trailer button (after Play from start / Play, before ♡)
 * opens the title's YouTube trailers when its server has no local one (a local one still wins),
 * and the trailer view (src/screens/youtubeTrailer.ts) drives YouTube's IFrame Player API from
 * our own controls. A fake `window.YT` stands in for the API (no network); fetch fakes and the
 * demo library only — never a real server.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
vi.mock("../src/buildTarget", () => ({ BROWSER_BUILD: true, BROWSER_OR_TEST: true, BUILT_IN_OPENSUBTITLES_KEY: "" }));
import { App } from "../src/app";
import { demoLibrary } from "../src/demo";
import type { MediaItem } from "../src/model";
import { detailsScreen } from "../src/screens/details";
import { FULL_AFTER_MS, SEEK_S, SHELF_IDLE_MS, youtubeTrailerScreen } from "../src/screens/youtubeTrailer";
import { focusableAt } from "../src/ui/pointer";
import { IFRAME_API_URL, loadYouTubeApi, resetYouTubeApi, YT_STATE, type YTPlayerOptions } from "../src/youtubeApi";

const flush = () => new Promise((r) => setTimeout(r, 0));

/** The fake IFrame API player: records calls, swaps its element for an iframe as the real one does. */
class FakePlayer {
  static all: FakePlayer[] = [];
  calls: Array<[string, ...unknown[]]> = [];
  iframe = document.createElement("iframe");
  t = 30; d = 120; muted = false;
  constructor(el: HTMLElement | string, readonly opts: YTPlayerOptions) {
    FakePlayer.all.push(this);
    if (typeof el !== "string" && el.parentNode) el.parentNode.replaceChild(this.iframe, el);
    queueMicrotask(() => opts.events?.onReady?.({ target: this as never }));
  }
  playVideo() { this.calls.push(["playVideo"]); }
  pauseVideo() { this.calls.push(["pauseVideo"]); }
  seekTo(s: number, a: boolean) { this.calls.push(["seekTo", s, a]); this.t = s; }
  loadVideoById(id: string) { this.calls.push(["loadVideoById", id]); }
  getCurrentTime() { return this.t; }
  getDuration() { return this.d; }
  getVideoLoadedFraction() { return 0.5; }
  getPlayerState() { return -1; }
  mute() { this.muted = true; } unMute() { this.muted = false; } isMuted() { return this.muted; }
  getIframe() { return this.iframe; }
  destroy() { this.calls.push(["destroy"]); }
  state(s: number) { this.opts.events?.onStateChange?.({ data: s, target: this as never }); }
  error(code: number) { this.opts.events?.onError?.({ data: code, target: this as never }); }
  names() { return this.calls.map((c) => c[0]); }
}
const last = () => FakePlayer.all[FakePlayer.all.length - 1];

function mount(search = "?demo"): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, search);
  app.reset({ el: document.createElement("div"), action: () => false });
  return { app, root };
}

function press(app: App, el: HTMLElement): void {
  const hit = focusableAt(el);
  hit!.focus.set(hit!.el, true);
  app.dispatch("ok", false);
}

const roles = (root: HTMLElement): string[] =>
  Array.prototype.map.call(root.querySelectorAll(".det-actions [data-role]"), (b: Element) => b.getAttribute("data-role")) as string[];

const kite = (): MediaItem => demoLibrary("jellyfin").movies.filter((m) => m.title === "Kite Season")[0];

type YTWin = Window & { YT?: unknown; onYouTubeIframeAPIReady?: () => void };
beforeEach(() => {
  try { window.localStorage.clear(); } catch { /* none */ }
  FakePlayer.all = [];
  resetYouTubeApi();
  (window as YTWin).YT = { Player: FakePlayer };
});
afterEach(() => {
  vi.unstubAllGlobals(); vi.useRealTimers(); vi.restoreAllMocks();
  document.body.innerHTML = "";
  delete (window as YTWin).YT; delete (window as YTWin).onYouTubeIframeAPIReady;
  document.head.querySelectorAll("script").forEach((s) => s.remove());
});

describe("the IFrame API loader", () => {
  it("adds YouTube's script once, however often it is asked; resolves when the API says ready", async () => {
    delete (window as YTWin).YT;
    const a = loadYouTubeApi(), b = loadYouTubeApi();
    const scripts = document.head.querySelectorAll(`script[src="${IFRAME_API_URL}"]`);
    expect(scripts).toHaveLength(1);
    (window as YTWin).YT = { Player: FakePlayer };
    (window as YTWin).onYouTubeIframeAPIReady!();
    expect(await a).toBe((window as YTWin).YT);
    expect(await b).toBe((window as YTWin).YT);
    await loadYouTubeApi(); // loaded: nothing more is added
    expect(document.head.querySelectorAll(`script[src="${IFRAME_API_URL}"]`)).toHaveLength(1);
  });
});

describe("Details: Trailer button (YouTube fallback)", () => {
  it("a YouTube-only title: icon-only Trailer right after Play, before ♡; it opens the best trailer", async () => {
    const { app, root } = mount();
    app.push(detailsScreen(app, kite()));
    expect(roles(root).slice(0, 2)).toEqual(["play", "trailer"]);
    const b = root.querySelector('[data-role="trailer"]') as HTMLElement;
    expect(b.classList.contains("reveal")).toBe(true); // icon only (the label slides out on focus)
    expect(b.getAttribute("aria-label")).toBe("Trailer");
    const fav = roles(root).indexOf("favorite");
    if (fav >= 0) expect(fav).toBeGreaterThan(roles(root).indexOf("trailer"));
    press(app, b);
    await flush();
    // demo list: promo, teaser, "Official Trailer" (LumenDemo03), final, featurette → the official one
    const p = last();
    expect(p.opts.videoId).toBe("LumenDemo03");
    expect(p.opts.host).toBe("https://www.youtube-nocookie.com");
    expect(p.opts.playerVars).toMatchObject({ controls: 0, disablekb: 1, rel: 0, iv_load_policy: 3, playsinline: 1, fs: 0, autoplay: 1, enablejsapi: 1, origin: location.origin });
    expect(root.querySelector(".yt-video iframe")).toBe(p.iframe); // the player's own iframe, in the video box
    expect(p.iframe.getAttribute("tabindex")).toBe("-1");
    expect(app.top!.playsVideo).toBe(true); // no theme music over it
    app.dispatch("back", false); // Back closes it
    expect(root.querySelector(".yt-screen")).toBeNull();
    expect(p.names()).toContain("destroy");
    expect(root.querySelector(".details-screen")).not.toBeNull();
  });

  it("resumable: Play from start, then Trailer, then ♡", () => {
    const { app, root } = mount();
    app.push(detailsScreen(app, { ...kite(), positionMs: 600_000 }));
    expect(roles(root).slice(0, 3)).toEqual(["play", "start", "trailer"]);
  });

  it("a title with nothing: no Trailer button", () => {
    const { app, root } = mount();
    app.push(detailsScreen(app, demoLibrary("jellyfin").movies.filter((m) => m.title !== "Kite Season")[0]));
    expect(roles(root)).not.toContain("trailer");
  });

  describe("a Jellyfin server (fetch fake)", () => {
    const cfg = { kind: "jellyfin" as const, baseUrl: "http://jf:8096", token: "jtok", userId: "u1", serverId: "s1", serverName: "Media Room", userName: "u" };
    const movie: MediaItem = { key: "jellyfin:s1:m1", kind: "jellyfin", serverId: "s1", serverName: "Media Room", id: "m1", type: "movie", title: "Example Movie", providerIds: {} };
    function serve(local: unknown[]): void {
      vi.stubGlobal("fetch", (u: string) => {
        const path = new URL(u).pathname;
        const body = path === "/Users/u1/Items/m1"
          ? { Id: "m1", Name: "Example Movie", Type: "Movie", RemoteTrailers: [{ Url: "https://www.youtube.com/watch?v=promo000001", Name: "Tickets on sale now!" }, { Url: "https://youtu.be/final000001", Name: "Final Trailer" }] }
          : path === "/Users/u1/Items/m1/LocalTrailers" ? local : undefined;
        return Promise.resolve(new Response(JSON.stringify(body ?? {}), { status: body === undefined ? 404 : 200, headers: { "Content-Type": "application/json" } }));
      });
    }

    it("no local trailer → the YouTube one (Final Trailer)", async () => {
      serve([]);
      const { app, root } = mount("");
      app.store.save(cfg);
      app.push(detailsScreen(app, movie));
      expect(roles(root)).not.toContain("trailer"); // known once the details load
      await new Promise((r) => setTimeout(r, 20));
      const b = root.querySelector('[data-role="trailer"]') as HTMLElement;
      expect(b).not.toBeNull();
      press(app, b);
      await flush();
      expect(last().opts.videoId).toBe("final000001");
    });

    it("a local trailer wins: our player, not YouTube", async () => {
      serve([{ Id: "t1", Name: "Trailer", Type: "Trailer", RunTimeTicks: 1_500_000_000 }]);
      const { app, root } = mount("");
      app.store.save(cfg);
      app.push(detailsScreen(app, movie));
      await new Promise((r) => setTimeout(r, 20));
      const b = root.querySelector('[data-role="trailer"]') as HTMLElement;
      expect(b).not.toBeNull();
      press(app, b);
      expect(root.querySelector(".yt-screen")).toBeNull();
      expect(FakePlayer.all).toHaveLength(0);
      expect(app.top!.el.classList.contains("player")).toBe(true);
      app.pop();
    });
  });
});

describe("the trailer view", () => {
  const list = [
    { id: "aaaaaaaaaa1", name: "Final Trailer" },
    { id: "aaaaaaaaaa2", name: "Tickets on sale now!" },
    { id: "aaaaaaaaaa3", name: "Teaser Trailer" },
  ];
  const playingName = (root: HTMLElement) => root.querySelector(".yt-playing")?.closest(".pcard")?.querySelector(".pc-text b")?.textContent;
  async function open(items = list) {
    const m = mount();
    m.app.push(youtubeTrailerScreen(m.app, kite(), items));
    await flush();
    return { ...m, p: last(), el: m.root.querySelector(".yt-screen") as HTMLElement };
  }

  it("nothing of ours inside the video box but YouTube's player", async () => {
    const { root, p } = await open();
    const box = root.querySelector(".yt-video") as HTMLElement;
    expect(box.contains(p.iframe)).toBe(true);
    expect(box.querySelector(".yt-panel, .ytshelf, .yc-buf, .yt-head")).toBeNull();
    expect(p.iframe.style.pointerEvents).toBe(""); // its clicks / links stay YouTube's
  });

  it("controls: OK = play / pause, ↑ to the scrubber, ←/→ seek ±10 s; the row's −10 / +10", async () => {
    const { app, p } = await open();
    app.dispatch("ok", false); // focus starts on play / pause; not playing yet → play
    expect(p.names()).toEqual(["playVideo"]);
    p.state(YT_STATE.PLAYING);
    app.dispatch("ok", false);
    expect(p.names()).toEqual(["playVideo", "pauseVideo"]);
    app.dispatch("up", false); // the scrubber
    app.dispatch("right", false);
    expect(p.calls[2]).toEqual(["seekTo", 30 + SEEK_S, true]);
    app.dispatch("left", false);
    expect(p.calls[3]).toEqual(["seekTo", 30, true]);
    app.dispatch("down", false); // back on the row (play / pause)
    app.dispatch("left", false); // −10
    app.dispatch("ok", false);
    expect(p.calls[4]).toEqual(["seekTo", 30 - SEEK_S, true]);
    app.dispatch("playpause", false); // the keyboard's Space / K, anywhere
    expect(p.names()[5]).toBe("pauseVideo");
  });

  it("a click on a control", async () => {
    const { app, root, p } = await open();
    app.click(root.querySelector('.yt-panel [data-yc="ff"]') as HTMLElement);
    expect(p.calls[0]).toEqual(["seekTo", 30 + SEEK_S, true]);
  });

  it("a trailer that ends plays the next one; the last one doesn't loop", async () => {
    const { root, p } = await open();
    p.state(YT_STATE.ENDED);
    expect(p.calls).toContainEqual(["loadVideoById", "aaaaaaaaaa2"]);
    expect(playingName(root)).toBe("Tickets on sale now!");
    p.state(YT_STATE.ENDED);
    p.state(YT_STATE.ENDED);
    expect(p.calls.filter((c) => c[0] === "loadVideoById")).toHaveLength(2);
  });

  it("an error: our card in place of the player, Watch on YouTube opens it, the shelf offers the others", async () => {
    const opened: unknown[][] = [];
    vi.spyOn(window, "open").mockImplementation((...a: unknown[]) => { opened.push(a); return null; });
    const { app, root, el, p } = await open();
    p.error(150);
    expect(el.classList.contains("yt-failed")).toBe(true);
    expect(root.querySelector(".yt-fail")!.textContent).toContain("Can't play this");
    expect(root.querySelector(".yt-fail .pe-text")!.textContent).toContain("outside YouTube");
    app.click(root.querySelector('.yt-fail [data-yc="yt"]') as HTMLElement);
    expect(opened[0][0]).toBe("https://www.youtube.com/watch?v=aaaaaaaaaa1");
    expect(opened[0][1]).toBe("_blank");
    app.click(root.querySelector('.yt-fail [data-yc="shelf"]') as HTMLElement);
    expect(el.classList.contains("shelf-on")).toBe(true);
    app.dispatch("right", false);
    app.dispatch("ok", false);
    expect(p.calls).toContainEqual(["loadVideoById", "aaaaaaaaaa2"]);
    expect(el.classList.contains("yt-failed")).toBe(false);
  });

  it("the API can't load: the card, and the YouTube link still works", async () => {
    delete (window as YTWin).YT;
    const { el, root } = await open();
    const s = document.head.querySelector(`script[src="${IFRAME_API_URL}"]`) as HTMLScriptElement;
    s.onerror!(new Event("error"));
    await flush();
    expect(el.classList.contains("yt-failed")).toBe(true);
    expect(root.querySelector(".yt-fail .pe-text")!.textContent).toContain("Couldn't reach YouTube");
  });

  it("shelf: ↓ from the row opens it (the video makes room); ←/→ / OK switch; Back closes it, then the view", async () => {
    const { app, root, el, p } = await open();
    expect(root.querySelectorAll(".ytshelf .pcard")).toHaveLength(3);
    expect(playingName(root)).toBe("Final Trailer");
    expect(el.classList.contains("shelf-on")).toBe(false);
    app.dispatch("down", false);
    expect(el.classList.contains("shelf-on")).toBe(true);
    expect(root.querySelector(".ytshelf .pcard.focused .pc-text b")?.textContent).toBe("Final Trailer");
    app.dispatch("right", false);
    app.dispatch("right", false);
    app.dispatch("ok", false);
    expect(p.calls).toContainEqual(["loadVideoById", "aaaaaaaaaa3"]);
    expect(playingName(root)).toBe("Teaser Trailer");
    expect(el.classList.contains("shelf-on")).toBe(false); // picking closes it
    app.dispatch("down", false);
    app.dispatch("back", false); // Back: the shelf first …
    expect(el.classList.contains("shelf-on")).toBe(false);
    expect(root.querySelector(".yt-screen")).not.toBeNull();
    app.dispatch("back", false); // … then the view
    expect(root.querySelector(".yt-screen")).toBeNull();
  });

  it("the video box shrinks for the open shelf and never ends up under it", async () => {
    const { app, root } = await open();
    const box = root.querySelector(".yt-video") as HTMLElement;
    const shelf = root.querySelector(".ytshelf") as HTMLElement;
    const px = (e: HTMLElement, k: "top" | "height" | "width") => parseFloat(e.style[k]);
    const closedH = px(box, "height");
    app.dispatch("down", false);
    expect(px(box, "height")).toBeLessThan(closedH);
    expect(px(box, "width") / px(box, "height")).toBeCloseTo(16 / 9, 1);
    expect(px(box, "top") + px(box, "height")).toBeLessThanOrEqual(px(shelf, "top"));
  });

  it("clicks: the hint opens the shelf, a card plays that trailer", async () => {
    const { app, root, el, p } = await open();
    app.click(root.querySelector(".yt-hint") as HTMLElement);
    expect(el.classList.contains("shelf-on")).toBe(true);
    app.click(root.querySelectorAll(".ytshelf .yt-cell")[1].querySelector(".pc-text") as HTMLElement);
    expect(p.calls).toContainEqual(["loadVideoById", "aaaaaaaaaa2"]);
    expect(el.classList.contains("shelf-on")).toBe(false);
  });

  it("the shelf closes by itself after a while without input", async () => {
    const { app, el } = await open();
    vi.useFakeTimers();
    app.dispatch("down", false);
    vi.advanceTimersByTime(SHELF_IDLE_MS - 100);
    app.dispatch("right", false); // input: the timer starts over
    vi.advanceTimersByTime(SHELF_IDLE_MS - 100);
    expect(el.classList.contains("shelf-on")).toBe(true);
    vi.advanceTimersByTime(200);
    expect(el.classList.contains("shelf-on")).toBe(false);
  });

  it("playing without input: the controls fade and the video takes the width; a key brings them back", async () => {
    const { app, p, el, root } = await open();
    vi.useFakeTimers();
    const box = root.querySelector(".yt-video") as HTMLElement;
    const framed = box.style.width;
    p.state(YT_STATE.PLAYING);
    vi.advanceTimersByTime(FULL_AFTER_MS - 100);
    expect(el.classList.contains("yt-full")).toBe(false);
    vi.advanceTimersByTime(200);
    expect(el.classList.contains("yt-full")).toBe(true);
    expect(box.style.width).toBe("1920px"); // the whole canvas' width
    expect(box.style.width).not.toBe(framed);
    expect(box.querySelector(".yt-panel, .ytshelf, .yt-head")).toBeNull(); // still nothing of ours over the player
    app.dispatch("left", false); // the first key only wakes the controls: no seek
    expect(el.classList.contains("yt-full")).toBe(false);
    expect(p.names()).not.toContain("seekTo");
    expect(box.style.width).toBe(framed);
    p.state(YT_STATE.PAUSED); // paused: the controls stay
    vi.advanceTimersByTime(FULL_AFTER_MS * 2);
    expect(el.classList.contains("yt-full")).toBe(false);
  });

  it("one trailer: no shelf, no hint; ↓ does nothing", async () => {
    const { app, root, el } = await open(list.slice(0, 1));
    expect(root.querySelector(".ytshelf")).toBeNull();
    expect(root.querySelector(".yt-hint")).toBeNull();
    app.dispatch("down", false);
    expect(el.classList.contains("shelf-on")).toBe(false);
  });

  it("leaving (the browser's Back / the ‹ Back pill) destroys the player, even with the shelf open", async () => {
    const { app, root, p } = await open();
    app.dispatch("down", false);
    app.pageBack();
    expect(p.names()).toContain("destroy");
    expect(root.querySelector(".yt-screen")).toBeNull();
  });
});
