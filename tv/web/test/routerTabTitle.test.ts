/**
 * Browser build: the tab title (document.title) follows the page — src/routes.ts tabTitle /
 * itemTabName, kept in step by src/router.ts after every stack change.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App, type Screen } from "../src/app";
import { demoLibrary } from "../src/demo";
import type { MediaItem } from "../src/model";
import { demoTitle } from "../src/demo";
import { installRouter, type Router } from "../src/router";
import { itemTabName, tabTitle } from "../src/routes";
import { detailsScreen } from "../src/screens/details";
import { playerScreen } from "../src/screens/player";
import { settingsScreen } from "../src/screens/settings";
import { openTab } from "../src/screens/tabs";

const turn = () => new Promise((r) => setTimeout(r, 0));
async function settle(): Promise<void> { for (let i = 0; i < 20; i++) await turn(); }

/** A minimal session history with async traversals and popstate (router.test.ts has the full one). */
class FakeHistory {
  entries: Array<{ state: unknown; hash: string }> = [{ state: null, hash: "" }];
  i = 0;
  readonly location = { pathname: "/lumenplay/", search: "?demo", hash: "" };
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
    setTimeout(() => {
      const j = Math.max(0, Math.min(this.entries.length - 1, this.i + n));
      if (j === this.i) return;
      this.i = j;
      this.location.hash = this.entries[j].hash;
      window.dispatchEvent(new PopStateEvent("popstate", { state: this.entries[j].state }));
    }, 0);
  }
  back(): void { this.go(-1); }
  forward(): void { this.go(1); }
}

function home(): Screen { const el = document.createElement("div"); el.className = "screen home"; return { el, action: () => false, route: "" }; }

let routers: Router[] = [];
afterEach(() => { routers.forEach((r) => r.dispose()); routers = []; document.body.innerHTML = ""; localStorage.clear(); });
beforeEach(() => { vi.stubGlobal("fetch", () => Promise.reject(new Error("offline"))); document.title = "LumenPlay"; });

function setup() {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?demo");
  app.reset(home());
  const h = new FakeHistory();
  const router = installRouter(app, { history: h as unknown as History, location: h.location as unknown as Location });
  routers.push(router);
  return { app, h, router };
}

const movie = (): MediaItem => demoTitle("plex", "pm0")!;

describe("tab title: scheme", () => {
  it("Home and unknown pages: the app's name; nav pages: their nav name", () => {
    expect(tabTitle("")).toBe("LumenPlay");
    expect(tabTitle("nope/x")).toBe("LumenPlay");
    expect(tabTitle("movies")).toBe("Movies — LumenPlay");
    expect(tabTitle("shows")).toBe("Shows — LumenPlay");
    expect(tabTitle("favorites")).toBe("Favorites — LumenPlay");
    expect(tabTitle("search")).toBe("Search — LumenPlay");
    expect(tabTitle("settings")).toBe("Settings — LumenPlay");
    expect(tabTitle("settings/playback")).toBe("Settings — LumenPlay");
  });

  it("a person: their name; a title / collection / player: the given name (none yet → the app's name)", () => {
    expect(tabTitle("person/jellyfin/abc/Ada%20Lane")).toBe("Ada Lane — LumenPlay");
    expect(tabTitle("movie/plex/1", "Thunderbolts*")).toBe("Thunderbolts* — LumenPlay");
    expect(tabTitle("play/plex/1", "Thunderbolts*")).toBe("Thunderbolts* — LumenPlay");
    expect(tabTitle("collection/plex/1", "Marvel")).toBe("Marvel — LumenPlay");
    expect(tabTitle("movie/plex/1")).toBe("LumenPlay");
  });

  it("an item's name: movie / show its title; episode 'Show · S1 E2'; season 'Show · Season 1'", () => {
    const m = movie();
    expect(itemTabName({ ...m, title: "Thunderbolts*" })).toBe("Thunderbolts*");
    expect(itemTabName({ ...m, type: "show", title: "Severance" })).toBe("Severance");
    expect(itemTabName({ ...m, type: "episode", title: "Half Loop", seriesTitle: "Severance", season: 1, episode: 2 })).toBe("Severance · S1 E2");
    expect(itemTabName({ ...m, type: "episode", title: "Pilot", seriesTitle: "Severance" })).toBe("Severance · Pilot");
    expect(itemTabName({ ...m, type: "season", title: "Season 1", seriesTitle: "Severance" })).toBe("Severance · Season 1");
  });
});

describe("tab title: follows the screen stack", () => {
  it("Details → the title's name; player → what plays; Back restores each", async () => {
    const { app, router } = setup();
    await router.ready;
    expect(document.title).toBe("LumenPlay");
    const m = movie();
    app.push(detailsScreen(app, m));
    await settle();
    expect(document.title).toBe(`${m.title} — LumenPlay`);
    const lib = demoLibrary("plex");
    const ep = lib.episodes[Object.keys(lib.episodes)[0]][0];
    app.push(playerScreen(app, ep));
    await settle();
    expect(document.title).toBe(`${ep.seriesTitle} · S${ep.season} E${ep.episode} — LumenPlay`);
    app.pop();
    await settle();
    expect(document.title).toBe(`${m.title} — LumenPlay`);
    app.dispatch("back", false);
    await settle();
    expect(document.title).toBe("LumenPlay");
  });

  it("browser Back restores the page below", async () => {
    const { app, h, router } = setup();
    await router.ready;
    openTab(app, "shows");
    await settle();
    expect(document.title).toBe("Shows — LumenPlay");
    app.push(detailsScreen(app, movie()));
    await settle();
    expect(document.title).toBe(`${movie().title} — LumenPlay`);
    h.back();
    await settle();
    expect(document.title).toBe("Shows — LumenPlay");
    h.back();
    await settle();
    expect(document.title).toBe("LumenPlay");
  });

  it("tabs and Settings show their nav name; a screen without a route keeps the one below", async () => {
    const { app, router } = setup();
    await router.ready;
    openTab(app, "favorites");
    await settle();
    expect(document.title).toBe("Favorites — LumenPlay");
    openTab(app, "search");
    await settle();
    expect(document.title).toBe("Search — LumenPlay");
    openTab(app, "home");
    await settle();
    expect(document.title).toBe("LumenPlay");
    app.push(settingsScreen(app, "home"));
    app.push({ el: document.createElement("div"), action: () => false }); // a sign-in pane
    await settle();
    expect(document.title).toBe("Settings — LumenPlay");
  });
});
