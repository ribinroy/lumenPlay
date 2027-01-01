import { afterEach, describe, expect, it } from "vitest";
import { App } from "../src/app";
import type { MediaItem } from "../src/model";
import { homeScreen } from "../src/screens/home";
import { card, hydrateArt } from "../src/screens/cards";
import { P, withPref } from "../src/prefs";
import { settingsScreen } from "../src/screens/settings";
import { holdOk } from "../src/ui/hold";
import { noteInput } from "../src/idle";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

function demoApp(): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  return { app: new App(root, "?demo"), root };
}

const heads = (root: HTMLElement) => Array.prototype.map.call(root.querySelectorAll(".home .row-head b"), (b: HTMLElement) => b.textContent) as string[];

afterEach(() => { try { localStorage.clear(); } catch { /* none */ } });

describe("Home rows on screen (demo)", () => {
  it("shows the configured optional rows in order, the first row before the others; a collection opens", async () => {
    const { app, root } = demoApp();
    app.store.setSettings({
      syncProgress: true,
      homeRows: [
        { key: "continue_watching", enabled: true }, { key: "collections", enabled: true }, { key: "favourites", enabled: true },
        { key: "watchlist", enabled: true }, { key: "lib:jellyfin:demo-jellyfin:js", enabled: true }, { key: "genre:Comedy", enabled: true },
        { key: "up_next", enabled: false }, { key: "recently_added", enabled: false }, { key: "movies", enabled: false }, { key: "shows", enabled: false },
      ],
    });
    // (input long at rest: the rows below the screen load too — homeLazyLoad.test.ts has the window)
    noteInput(0);
    app.reset(homeScreen(app));
    await tick(45); // (Continue Watching waits for the libraries list too: which servers answered names it)
    // the first row is up before the slower ones have landed
    expect(heads(root)[0]).toBe("Continue Watching");
    expect(root.querySelector(".home .pcard.focused")).not.toBeNull();
    await tick(1200); // (one row at a time: ~600 ms of demo latency in all)
    expect(heads(root)).toEqual(["Continue Watching", "Collections", "Favorites", "Watchlist", "Series", "Comedy"]);
    // down to Collections, OK → the collection screen with its titles
    app.dispatch("down", false);
    expect(root.querySelector(".home .pcard.focused")?.getAttribute("data-row")).toBe("collections");
    holdOk.keyDown();
    app.dispatch("ok", false);
    holdOk.keyUp();
    expect(root.querySelector(".collection-screen")).not.toBeNull();
    await tick(200);
    expect(root.querySelectorAll(".collection-screen .pcard").length).toBeGreaterThan(1);
    expect(root.querySelector(".collection-screen .row-head span")?.textContent).toMatch(/titles · /);
    app.dispatch("back", false);
  });
});

describe("deferred card artwork (rows far below the focused one)", () => {
  it("keeps the URL until the row nears focus, then loads it", () => {
    const item: MediaItem = { key: "plex:s:1", kind: "plex", serverId: "s", serverName: "S", id: "1", type: "movie", title: "T", providerIds: {}, poster: "http://pms/p.jpg" };
    const lazy = card(item, "genre:Drama", false, 160, 240, -1, true);
    expect(lazy.getAttribute("data-art")).toBe("http://pms/p.jpg");
    hydrateArt(lazy);
    expect(lazy.hasAttribute("data-art")).toBe(false);
    expect(card(item, "recently_added", false, 160, 240, -1).hasAttribute("data-art")).toBe(false);
  });
});

describe("Settings → Home screen (demo)", () => {
  it("lists every library's row and the optional rows, and Add row offers genres", async () => {
    const { app, root } = demoApp();
    app.reset(settingsScreen(app, "home"));
    await tick(100);
    const titles = Array.prototype.map.call(root.querySelectorAll(".home-row .hr-title"), (t: HTMLElement) => t.textContent) as string[];
    expect(titles).toEqual(["Continue Watching", "Up Next", "Recently Added", "Movies", "Shows", "Collections", "Watchlist", "Favorites", "Trending", "My requests", "Movies", "TV Shows", "Films", "Series"]);
    const sources = Array.prototype.map.call(root.querySelectorAll(".home-row .hr-source"), (t: HTMLElement) => t.textContent) as string[];
    expect(sources[1]).toBe("Shown in Continue Watching");
    expect(sources.slice(5)).toEqual(["Collections · box sets", "Plex Watchlist", "Plex + Jellyfin favorites", "From Movie Night", "Movie Night", "Plex library", "Plex library", "Jellyfin library", "Jellyfin library"]);
    expect(root.querySelector(".add-row .hr-add-sub")?.textContent).toBe("Library · Genre");
    // Up Next options under the editor
    expect(root.textContent).toContain("Next episodes in Continue Watching");
    expect(root.textContent).toContain("Up Next look-back");
    expect(root.textContent).toContain("Include rewatches");
    expect(root.textContent).toContain("Watched on any server counts as watched");
    // Add row: the switched-off rows, then the genres
    app.dispatch("right", false);
    for (let i = 0; i < 14; i++) app.dispatch("down", false);
    expect(root.querySelector(".add-row.focused")).not.toBeNull();
    app.dispatch("ok", false);
    const opts = Array.prototype.map.call(root.querySelectorAll(".sheet-list .glass-row"), (r: HTMLElement) => (r.textContent ?? "").replace(/\s+/g, " ").trim()) as string[];
    expect(opts[0]).toContain("Collections");
    expect(opts.some((o) => o.indexOf("Mystery") === 0 && o.indexOf("Genre · movies and shows") > 0)).toBe(true);
    // pick a genre: it joins Home after the last enabled row
    const idx = opts.findIndex((o) => o.indexOf("Mystery") === 0);
    for (let i = 0; i < idx; i++) app.dispatch("down", false);
    app.dispatch("ok", false);
    const saved = (app.store.settings().homeRows ?? []).map((r) => `${r.key}=${r.enabled ? 1 : 0}`);
    expect(saved.slice(0, 6)).toEqual(["continue_watching=1", "up_next=1", "recently_added=1", "movies=1", "shows=1", "genre:Mystery=1"]);
  });

  it("Next episodes in Continue Watching off: Up Next is a row of its own again, in the list too", async () => {
    const { app, root } = demoApp();
    app.reset(settingsScreen(app, "home"));
    await tick(100);
    const second = () => root.querySelectorAll(".home-row .hr-source")[1].textContent;
    expect(second()).toBe("Shown in Continue Watching");
    app.store.setSettings(withPref(app.store.settings(), P.NEXT_IN_CONTINUE, false));
    app.reset(settingsScreen(app, "home"));
    await tick(100);
    expect(second()).toBe("Next episodes");
  });
});
