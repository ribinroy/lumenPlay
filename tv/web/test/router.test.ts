/**
 * Browser build: URLs per screen and the browser / phone Back (src/routes.ts, src/router.ts).
 * A fake session history (traversals are async, as in browsers) makes every step checkable.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App, type Screen } from "../src/app";
import type { MediaItem } from "../src/model";
import { demoTitle } from "../src/demo";
import { installRouter, type Router } from "../src/router";
import { formatRoute, parseRoute, playRoute, titleRoute } from "../src/routes";
import { detailsScreen } from "../src/screens/details";
import { playerScreen } from "../src/screens/player";
import { settingsScreen } from "../src/screens/settings";
import { openTab } from "../src/screens/tabs";

const turn = () => new Promise((r) => setTimeout(r, 0));

/** Every FakeHistory, so [settle] can see pending traversals. */
const histories: FakeHistory[] = [];

/**
 * Wait until the router and the history are idle: no traversal pending for a few macrotask turns
 * in a row. Waiting a fixed few milliseconds instead was flaky on slow CI machines, where the
 * router's go() / popstate chain could land after the wait.
 */
async function settle(): Promise<void> {
  let idle = 0;
  for (let i = 0; i < 500 && idle < 5; i++) {
    await turn();
    idle = histories.some((h) => h.pending > 0) ? 0 : idle + 1;
  }
}

/** Session history + location of one tab, with async traversals and popstate. */
class FakeHistory {
  entries: Array<{ state: unknown; hash: string }>;
  i = 0;
  gos = 0;
  /** Traversals scheduled but not landed yet. */
  pending = 0;
  readonly location = { pathname: "/lumenplay/", search: "?demo", hash: "" };
  constructor(hash = "", state: unknown = null) {
    this.entries = [{ state, hash }];
    this.location.hash = hash;
    histories.push(this);
  }
  get state(): unknown { return this.entries[this.i].state; }
  get length(): number { return this.entries.length; }
  private hashOf(url: string): string { return url.charAt(0) === "#" ? url : ""; }
  pushState(state: unknown, _t: string, url: string): void {
    this.entries.splice(this.i + 1);
    this.entries.push({ state: JSON.parse(JSON.stringify(state)), hash: this.hashOf(url) });
    this.i++;
    this.location.hash = this.hashOf(url);
  }
  replaceState(state: unknown, _t: string, url: string): void {
    this.entries[this.i] = { state: JSON.parse(JSON.stringify(state)), hash: this.hashOf(url) };
    this.location.hash = this.hashOf(url);
  }
  go(n: number): void {
    this.gos++;
    this.later(n);
  }
  back(): void { this.later(-1); }
  forward(): void { this.later(1); }
  private later(n: number): void {
    this.pending++;
    setTimeout(() => { this.pending--; this.travel(n); }, 0);
  }
  private travel(n: number): void {
    const j = Math.max(0, Math.min(this.entries.length - 1, this.i + n));
    if (j === this.i) return;
    this.i = j;
    this.location.hash = this.entries[j].hash;
    window.dispatchEvent(new PopStateEvent("popstate", { state: this.entries[j].state }));
  }
  /** The URLs up to the current entry ("" = the bare page, i.e. Home). */
  trail(): string[] { return this.entries.slice(0, this.i + 1).map((e) => e.hash); }
}

/** A stand-in Home (the real one loads rows; routing only needs its route). */
function home(): Screen { const el = document.createElement("div"); el.className = "screen home"; return { el, action: () => false, route: "" }; }

/** A screen with a sheet that Back closes first (as details / browse / settings do). */
function sheetScreen(route: string): Screen & { openSheet(): void } {
  const el = document.createElement("div");
  let layer: HTMLElement | null = null;
  return {
    el, route,
    openSheet() { layer = document.createElement("div"); layer.className = "sheet-layer in"; el.appendChild(layer); },
    action(a) {
      if (a === "back" && layer) { layer.classList.remove("in"); layer.remove(); layer = null; return true; }
      return false;
    },
  };
}

let routers: Router[] = [];
afterEach(() => { routers.forEach((r) => r.dispose()); routers = []; histories.length = 0; document.body.innerHTML = ""; localStorage.clear(); });
beforeEach(() => { vi.stubGlobal("fetch", () => Promise.reject(new Error("offline"))); });

function setup(opts: { hash?: string; state?: unknown; demo?: boolean; loadTitle?: (r: { kind: string; id: string }) => Promise<MediaItem | null>; root?: () => Screen } = {}) {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, opts.demo === false ? "" : "?demo");
  app.reset(opts.root ? opts.root() : home());
  const h = new FakeHistory(opts.hash ?? "", opts.state ?? null);
  const loadTitle = opts.loadTitle ? (_a: App, r: { kind: string; id: string }) => opts.loadTitle!(r) : undefined;
  const router = installRouter(app, { history: h as unknown as History, location: h.location as unknown as Location, loadTitle });
  routers.push(router);
  return { app, root, h, router };
}

const movie = (): MediaItem => demoTitle("plex", "pm0")!;

describe("routes", () => {
  it("parses and formats every kind of route", () => {
    for (const r of ["", "movies", "shows", "search", "settings", "settings/home", "movie/plex/123", "show/jellyfin/abc", "episode/emby/9", "collection/plex/77", "play/jellyfin/x%2Fy"]) {
      const p = parseRoute(`#/${r}`);
      expect(p).not.toBeNull();
      expect(formatRoute(p!)).toBe(r);
    }
    expect(parseRoute("")).toEqual({ name: "home" });
    expect(parseRoute("#/movie/netflix/1")).toBeNull();
    expect(parseRoute("#/nope")).toBeNull();
    expect(parseRoute("#/play/jellyfin/x%2Fy")).toMatchObject({ kind: "jellyfin", id: "x/y" });
  });

  it("titles and the player get their own routes; Watchlist-only titles none", () => {
    const m = movie();
    expect(titleRoute(m)).toBe("movie/plex/pm0");
    expect(playRoute(m)).toBe("play/plex/pm0");
    expect(playRoute({ ...m, type: "other" })).toBeNull(); // a trailer: the URL stays on Details
    expect(titleRoute({ ...m, serverId: "plex-watchlist" })).toBeNull();
    expect(titleRoute({ ...m, type: "collection" })).toBe("collection/plex/pm0");
  });
});

describe("router: app → URL", () => {
  it("gives every screen a URL and keeps one entry per screen", async () => {
    const { app, h, router } = setup();
    await router.ready;
    expect(h.trail()).toEqual([""]);
    app.push(detailsScreen(app, movie()));
    await settle();
    expect(h.trail()).toEqual(["", "#/movie/plex/pm0"]);
    app.push(playerScreen(app, movie()));
    await settle();
    expect(h.trail()).toEqual(["", "#/movie/plex/pm0", "#/play/plex/pm0"]);
    app.pop(); // in-app Back: the history goes back one entry (no duplicate, no new entry)
    await settle();
    expect(h.trail()).toEqual(["", "#/movie/plex/pm0"]);
    expect(h.entries).toHaveLength(3); // the player is a forward entry now
    app.pop();
    await settle();
    expect(h.trail()).toEqual([""]);
  });

  it("tabs swap the top entry (Back from Shows returns Home); Settings follows its section", async () => {
    const { app, h, router } = setup();
    await router.ready;
    openTab(app, "movies");
    await settle();
    expect(h.trail()).toEqual(["", "#/movies"]);
    openTab(app, "shows");
    await settle();
    expect(h.trail()).toEqual(["", "#/shows"]);
    openTab(app, "search");
    await settle();
    expect(h.trail()).toEqual(["", "#/search"]);
    openTab(app, "home");
    await settle();
    expect(h.trail()).toEqual([""]);
    app.push(settingsScreen(app, "home"));
    await settle();
    expect(h.trail()).toEqual(["", "#/settings/home"]);
    app.dispatch("left", false); // focus on the section nav
    app.dispatch("down", false); // → Playback
    await settle();
    expect(h.trail()[1]).toMatch(/^#\/settings\/(?!home)/);
    expect(h.trail()).toHaveLength(2);
  });

  it("several pops at once are one traversal; reset() after a sign-in leaves only Home", async () => {
    const { app, h, router } = setup();
    await router.ready;
    app.push(settingsScreen(app));
    app.push(sheetScreen("ignored")); // e.g. Settings → Change server → the sign-in
    const signIn: Screen = { el: document.createElement("div"), action: () => false }; // no route of its own
    app.push(signIn);
    await settle();
    expect(h.trail()).toHaveLength(4);
    expect(h.trail()[3]).toBe(h.trail()[2]); // a screen without a route keeps the URL below
    app.reset(home()); // signed in → Home
    await settle();
    expect(h.gos).toBe(1);
    expect(h.trail()).toEqual([""]);
    expect(router.levels()).toEqual([""]);
  });
});

describe("router: browser Back / Forward → app", () => {
  it("Back pops the top screen; a double Back pops two, never skipping or looping", async () => {
    const { app, h, router } = setup();
    await router.ready;
    app.push(detailsScreen(app, movie()));
    app.push(settingsScreen(app));
    app.push(sheetScreen("search"));
    await settle();
    expect(app.depth).toBe(4);
    h.back();
    await settle();
    expect(app.depth).toBe(3);
    expect(h.trail()).toEqual(["", "#/movie/plex/pm0", "#/settings/servers"]);
    h.back();
    h.back(); // quickly, twice
    await settle();
    expect(app.depth).toBe(1);
    expect(h.trail()).toEqual([""]);
    expect(router.levels()).toEqual([""]);
  });

  it("Back closes an open sheet first (its own entry), then the screen", async () => {
    const { app, h, router } = setup();
    await router.ready;
    const s = sheetScreen("movies");
    app.push(s);
    await settle();
    s.openSheet();
    await settle();
    expect(h.trail()).toEqual(["", "#/movies", "#/movies"]);
    h.back();
    await settle();
    expect(app.depth).toBe(2); // the sheet closed, the screen stayed
    expect(s.el.querySelector(".sheet-layer")).toBeNull();
    expect(h.trail()).toEqual(["", "#/movies"]);
    h.back();
    await settle();
    expect(app.depth).toBe(1);
    expect(h.trail()).toEqual([""]);
  });

  it("a sheet on Home gets an entry too, so phone Back closes it instead of leaving", async () => {
    const s = sheetScreen("");
    const { app, h, router } = setup({ root: () => s });
    await router.ready;
    s.openSheet();
    await settle();
    expect(h.trail()).toEqual(["", ""]);
    h.back();
    await settle();
    expect(app.depth).toBe(1);
    expect(s.el.querySelector(".sheet-layer")).toBeNull();
    expect(h.trail()).toEqual([""]);
  });

  it("a sheet closed in-app drops its entry", async () => {
    const { app, h, router } = setup();
    await router.ready;
    const s = sheetScreen("shows");
    app.push(s);
    s.openSheet();
    await settle();
    expect(h.trail()).toHaveLength(3);
    app.dispatch("back", false);
    await settle();
    expect(app.depth).toBe(2);
    expect(h.trail()).toEqual(["", "#/shows"]);
  });

  it("the player: browser Back leaves it for Details even with its controls up (the Back key hides them first)", async () => {
    const { app, h, router } = setup();
    await router.ready;
    const details = detailsScreen(app, movie());
    app.push(details);
    const player = playerScreen(app, movie(), 0); // an explicit start: no resume prompt
    app.push(player);
    await settle();
    expect(h.trail()).toEqual(["", "#/movie/plex/pm0", "#/play/plex/pm0"]);
    // the Back key (remote / Escape / Backspace) with the controls up: they hide, the player stays
    app.dispatch("down", false);
    expect(player.el.classList.contains("osd-on")).toBe(true);
    app.dispatch("back", false);
    expect(player.el.classList.contains("osd-on")).toBe(false);
    expect(app.top).toBe(player);
    await settle();
    expect(h.trail()).toEqual(["", "#/movie/plex/pm0", "#/play/plex/pm0"]);
    // the browser's Back button with the controls up: the player leaves, back to Details
    app.dispatch("down", false);
    expect(player.el.classList.contains("osd-on")).toBe(true);
    h.back();
    await settle();
    expect(app.top).toBe(details);
    expect(h.trail()).toEqual(["", "#/movie/plex/pm0"]);
    // ... and with the controls hidden, the Back key leaves too
    const again = playerScreen(app, movie(), 0);
    app.push(again);
    await settle();
    if (again.el.classList.contains("osd-on")) app.dispatch("back", false); // (shown at the start: hide)
    expect(again.el.classList.contains("osd-on")).toBe(false);
    expect(app.top).toBe(again);
    app.dispatch("back", false);
    await settle();
    expect(app.top).toBe(details);
    expect(h.trail()).toEqual(["", "#/movie/plex/pm0"]);
  });

  it("the player: browser Back closes an open panel first (its own entry), then leaves; the on-screen Back leaves", async () => {
    const { app, h, router } = setup();
    await router.ready;
    const details = detailsScreen(app, movie());
    app.push(details);
    const player = playerScreen(app, movie(), 0);
    app.push(player);
    app.dispatch("down", false); // the controls, on Play
    app.dispatch("right", false); // ⏩
    app.dispatch("right", false); // Audio
    app.dispatch("ok", false); // the track panel
    await settle();
    expect(player.el.querySelector(".pp-layer.in")).not.toBeNull();
    expect(h.trail()).toEqual(["", "#/movie/plex/pm0", "#/play/plex/pm0", "#/play/plex/pm0"]);
    h.back();
    await settle();
    expect(app.top).toBe(player);
    expect(player.el.querySelector(".pp-layer.in")).toBeNull();
    expect(h.trail()).toEqual(["", "#/movie/plex/pm0", "#/play/plex/pm0"]);
    h.back();
    await settle();
    expect(app.top).toBe(details);
    // the on-screen "‹ Back" button (src/mobile/index.ts) = a page-level Back: leaves with the controls up
    const again = playerScreen(app, movie(), 0);
    app.push(again);
    app.dispatch("down", false);
    expect(again.el.classList.contains("osd-on")).toBe(true);
    app.pageBack();
    expect(app.top).toBe(details);
    await settle();
    expect(h.trail()).toEqual(["", "#/movie/plex/pm0"]);
  });

  it("Forward reopens the screen that Back closed", async () => {
    const { app, h, router } = setup();
    await router.ready;
    app.push(detailsScreen(app, movie()));
    await settle();
    h.back();
    await settle();
    expect(app.depth).toBe(1);
    h.forward();
    await settle();
    expect(app.depth).toBe(2);
    expect(app.top!.el.classList.contains("details-screen")).toBe(true);
    expect(h.trail()).toEqual(["", "#/movie/plex/pm0"]);
  });
});

describe("router: deep links and reloads", () => {
  it("a title link opens its Details over Home; in-app Back goes Home", async () => {
    const { app, h, router } = setup({ hash: "#/movie/plex/pm0" });
    await router.ready;
    await settle();
    expect(app.depth).toBe(2);
    expect(app.top!.el.classList.contains("details-screen")).toBe(true);
    expect(h.trail()).toEqual(["", "#/movie/plex/pm0"]);
    app.dispatch("back", false);
    await settle();
    expect(app.depth).toBe(1);
    expect(h.trail()).toEqual([""]);
  });

  it("reloading the player's URL reopens Details, never the player", async () => {
    const state = { lp: 1, d: 2, rs: ["", "movie/plex/pm0", "play/plex/pm0"] };
    const { app, h, router } = setup({ hash: "#/play/plex/pm0", state });
    h.entries = [{ state: { lp: 1, d: 0, rs: [""] }, hash: "" }, { state: { lp: 1, d: 1, rs: ["", "movie/plex/pm0"] }, hash: "#/movie/plex/pm0" }, { state, hash: "#/play/plex/pm0" }];
    h.i = 2;
    await router.ready;
    await settle();
    expect(app.depth).toBe(2);
    expect(app.top!.el.classList.contains("details-screen")).toBe(true);
    expect(app.top!.el.classList.contains("player")).toBe(false);
    expect(h.trail()).toEqual(["", "#/movie/plex/pm0"]); // the entries before the reload are reused
  });

  it("a reload keeps the entries it had (no rewind when they match)", async () => {
    const state = { lp: 1, d: 1, rs: ["", "movies"] };
    const { app, h, router } = setup({ hash: "#/movies", state });
    h.entries = [{ state: { lp: 1, d: 0, rs: [""] }, hash: "" }, { state, hash: "#/movies" }];
    h.i = 1;
    await router.ready;
    await settle();
    expect(app.depth).toBe(2);
    expect(h.gos).toBe(0);
    expect(h.trail()).toEqual(["", "#/movies"]);
    h.back();
    await settle();
    expect(app.depth).toBe(1);
  });

  it("a title that can't be loaded leaves Home as it is", async () => {
    const { app, h, router } = setup({ hash: "#/movie/plex/missing" });
    await router.ready;
    await settle();
    expect(app.depth).toBe(1);
    expect(h.trail()).toEqual([""]);
  });

  it("signed out: the link waits for the sign-in, then opens over Home", async () => {
    const welcome = (): Screen => ({ el: document.createElement("div"), action: () => false }); // first run: no route
    const loadTitle = vi.fn(async () => ({ ...movie(), kind: "jellyfin" as const, id: "abc", serverId: "s1", key: "jellyfin:s1:abc" }));
    const { app, h, router } = setup({ demo: false, hash: "#/movie/jellyfin/abc", root: welcome, loadTitle });
    await router.ready;
    await settle();
    expect(app.depth).toBe(1);
    expect(loadTitle).not.toHaveBeenCalled();
    expect(h.trail()).toEqual(["#/movie/jellyfin/abc"]); // a reload during the sign-in keeps the link
    app.store.save({ kind: "jellyfin", baseUrl: "https://media.example", token: "t", userId: "u", serverId: "s1", serverName: "S", userName: "U" });
    app.reset(home()); // signed in
    await settle();
    expect(loadTitle).toHaveBeenCalledTimes(1);
    expect(app.depth).toBe(2);
    expect(app.top!.el.classList.contains("details-screen")).toBe(true);
    expect(h.trail()).toEqual(["", "#/movie/jellyfin/abc"]);
  });
});
