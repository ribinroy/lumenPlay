/**
 * Browser build: Details' icon-only Trailer button (after Play from start / Play, before ♡)
 * opens the title's YouTube trailers when its server has no local one (a local one still wins),
 * and the trailer view's shelf switches between them (src/screens/youtubeTrailer.ts). Fetch
 * fakes and the demo library only — never a real server.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
vi.mock("../src/buildTarget", () => ({ BROWSER_BUILD: true, BROWSER_OR_TEST: true, BUILT_IN_OPENSUBTITLES_KEY: "" }));
import { App } from "../src/app";
import { demoLibrary } from "../src/demo";
import type { MediaItem } from "../src/model";
import { detailsScreen } from "../src/screens/details";
import { SHELF_IDLE_MS, youtubeTrailerScreen } from "../src/screens/youtubeTrailer";
import { focusableAt } from "../src/ui/pointer";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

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

beforeEach(() => { try { window.localStorage.clear(); } catch { /* none */ } });
afterEach(() => { vi.unstubAllGlobals(); vi.useRealTimers(); document.body.innerHTML = ""; });

describe("Details: Trailer button (YouTube fallback)", () => {
  it("a YouTube-only title: icon-only Trailer right after Play, before ♡; it opens the best trailer", () => {
    const { app, root } = mount();
    app.push(detailsScreen(app, kite()));
    expect(roles(root).slice(0, 2)).toEqual(["play", "trailer"]);
    const b = root.querySelector('[data-role="trailer"]') as HTMLElement;
    expect(b.classList.contains("reveal")).toBe(true); // icon only (the label slides out on focus)
    expect(b.getAttribute("aria-label")).toBe("Trailer");
    const fav = roles(root).indexOf("favorite");
    if (fav >= 0) expect(fav).toBeGreaterThan(roles(root).indexOf("trailer"));
    press(app, b);
    const frame = root.querySelector(".yt-screen iframe") as HTMLIFrameElement;
    expect(frame).not.toBeNull();
    // demo list: promo, teaser, "Official Trailer" (LumenDemo03), final, featurette → the official one
    expect(frame.getAttribute("src")).toBe("https://www.youtube-nocookie.com/embed/LumenDemo03?autoplay=1&rel=0&modestbranding=1&playsinline=1");
    expect(frame.getAttribute("allow")).toBe("autoplay; encrypted-media; fullscreen; picture-in-picture");
    expect(frame.hasAttribute("allowfullscreen")).toBe(true);
    expect(app.top!.playsVideo).toBe(true); // no theme music over it
    app.dispatch("back", false); // Back closes it
    expect(root.querySelector(".yt-screen")).toBeNull();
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
      await tick(20);
      const b = root.querySelector('[data-role="trailer"]') as HTMLElement;
      expect(b).not.toBeNull();
      press(app, b);
      expect((root.querySelector(".yt-screen iframe") as HTMLElement).getAttribute("src")).toContain("/embed/final000001?");
    });

    it("a local trailer wins: our player, not YouTube", async () => {
      serve([{ Id: "t1", Name: "Trailer", Type: "Trailer", RunTimeTicks: 1_500_000_000 }]);
      const { app, root } = mount("");
      app.store.save(cfg);
      app.push(detailsScreen(app, movie));
      await tick(20);
      const b = root.querySelector('[data-role="trailer"]') as HTMLElement;
      expect(b).not.toBeNull();
      press(app, b);
      expect(root.querySelector(".yt-screen")).toBeNull();
      expect(app.top!.el.classList.contains("player")).toBe(true);
      app.pop();
    });
  });
});

describe("the trailer view's shelf", () => {
  const list = [
    { id: "aaaaaaaaaa1", name: "Final Trailer" },
    { id: "aaaaaaaaaa2", name: "Tickets on sale now!" },
    { id: "aaaaaaaaaa3", name: "Teaser Trailer" },
  ];
  const src = (root: HTMLElement) => (root.querySelector(".yt-screen iframe") as HTMLElement).getAttribute("src") ?? "";
  const playingName = (root: HTMLElement) => root.querySelector(".yt-playing")?.closest(".pcard")?.querySelector(".pc-text b")?.textContent;

  it("Down opens it on the playing one; → / OK switch the video; Back closes the shelf, then the view", () => {
    const { app, root } = mount();
    app.push(youtubeTrailerScreen(app, kite(), list));
    const el = root.querySelector(".yt-screen") as HTMLElement;
    expect(root.querySelectorAll(".ytshelf .pcard")).toHaveLength(3);
    expect(src(root)).toContain("/embed/aaaaaaaaaa1?");
    expect(playingName(root)).toBe("Final Trailer");
    expect(el.classList.contains("shelf-on")).toBe(false);
    app.dispatch("down", false);
    expect(el.classList.contains("shelf-on")).toBe(true);
    expect(root.querySelector(".ytshelf .pcard.focused .pc-text b")?.textContent).toBe("Final Trailer");
    app.dispatch("right", false);
    app.dispatch("right", false);
    expect(root.querySelector(".ytshelf .pcard.focused .pc-text b")?.textContent).toBe("Teaser Trailer");
    app.dispatch("ok", false);
    expect(src(root)).toContain("/embed/aaaaaaaaaa3?");
    expect(playingName(root)).toBe("Teaser Trailer");
    expect(el.classList.contains("shelf-on")).toBe(false); // picking closes it
    app.dispatch("down", false);
    app.dispatch("back", false); // Back: the shelf first …
    expect(el.classList.contains("shelf-on")).toBe(false);
    expect(root.querySelector(".yt-screen")).not.toBeNull();
    app.dispatch("back", false); // … then the view
    expect(root.querySelector(".yt-screen")).toBeNull();
  });

  it("clicks: the hint opens it, a card plays that trailer", () => {
    const { app, root } = mount();
    app.push(youtubeTrailerScreen(app, kite(), list));
    app.click(root.querySelector(".yt-hint") as HTMLElement);
    expect(root.querySelector(".yt-screen")!.classList.contains("shelf-on")).toBe(true);
    app.click(root.querySelectorAll(".ytshelf .yt-cell")[1].querySelector(".pc-text") as HTMLElement);
    expect(src(root)).toContain("/embed/aaaaaaaaaa2?");
    expect(root.querySelector(".yt-screen")!.classList.contains("shelf-on")).toBe(false);
  });

  it("hides by itself after a while without input", () => {
    vi.useFakeTimers();
    const { app, root } = mount();
    app.push(youtubeTrailerScreen(app, kite(), list));
    app.dispatch("down", false);
    const el = root.querySelector(".yt-screen") as HTMLElement;
    vi.advanceTimersByTime(SHELF_IDLE_MS - 100);
    app.dispatch("right", false); // input: the timer starts over
    vi.advanceTimersByTime(SHELF_IDLE_MS - 100);
    expect(el.classList.contains("shelf-on")).toBe(true);
    vi.advanceTimersByTime(200);
    expect(el.classList.contains("shelf-on")).toBe(false);
  });

  it("one trailer: no shelf, no hint; Down does nothing", () => {
    const { app, root } = mount();
    app.push(youtubeTrailerScreen(app, kite(), list.slice(0, 1)));
    expect(root.querySelector(".ytshelf")).toBeNull();
    expect(root.querySelector(".yt-hint")).toBeNull();
    app.dispatch("down", false);
    expect(root.querySelector(".yt-screen")!.classList.contains("shelf-on")).toBe(false);
  });

  it("leaving stops the video (the iframe is blanked)", () => {
    const { app, root } = mount();
    app.push(youtubeTrailerScreen(app, kite(), list));
    const frame = root.querySelector(".yt-screen iframe") as HTMLElement;
    app.pageBack(); // the browser's Back / the ‹ Back pill: leaves even with the shelf open
    expect(frame.getAttribute("src")).toBe("about:blank");
    expect(root.querySelector(".yt-screen")).toBeNull();
  });
});
