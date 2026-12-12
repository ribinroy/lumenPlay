/**
 * Favorites (Android's FavoriteWrites + the favorites book): Jellyfin / Emby FavoriteItems, the
 * Plex Watchlist standing in on Plex, the per-server "Use favorites" switch, the optimistic toggle
 * with per-server rollback, the card menu entries and the demo seed. Fetch fakes only — never a
 * real server, favorite or Watchlist.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import { App } from "../src/app";
import { demoFavorites } from "../src/demo";
import { plexRatingKey } from "../src/favorites";
import { favoriteServers, favoritesActive, favoritesBook, isFavorite, loadFavorites, resetFavorites, toggleFavorite } from "../src/favoritesStore";
import type { MediaItem } from "../src/model";
import { favoritesOn, Store, withFavorites } from "../src/store";
import { menuOptions } from "../src/ui/cardMenu";
import { formatRoute, parseRoute } from "../src/routes";

const id = { deviceId: "dev-1", product: "LumenPlay", version: "1", deviceName: "TV" };
const plexCfg = { kind: "plex" as const, baseUrl: "http://plex", token: "srv-tok", accountToken: "acct-tok", machineId: "m1", serverName: "Home Server", userName: "u" };
const jfCfg = { kind: "jellyfin" as const, baseUrl: "http://jf", token: "jf-tok", userId: "u1", serverId: "s1", serverName: "Media Room", userName: "u" };

const plexMovie: MediaItem = {
  key: "plex:m1:101", kind: "plex", serverId: "m1", serverName: "Home Server", id: "101", type: "movie", title: "The Glass Orchard", year: 2024,
  providerIds: { imdb: "tt9000101" }, plexGuid: "plex://movie/5d7768abc",
};
const jfMovie: MediaItem = {
  key: "jellyfin:s1:a", kind: "jellyfin", serverId: "s1", serverName: "Media Room", id: "a", type: "movie", title: "The Glass Orchard", year: 2024,
  providerIds: { imdb: "tt9000101" },
};
const card: MediaItem = { ...plexMovie, versions: [plexMovie, jfMovie], alsoOn: ["jellyfin"] };

interface Call { method: string; url: string; headers: Record<string, string> }

/** fetch → [calls]; [fail] = URL prefixes answered 500. Item lookups 404 (the card's copies stand). */
function fakeFetch(fail: string[] = [], json: Record<string, unknown> = {}): Call[] {
  const calls: Call[] = [];
  vi.stubGlobal("fetch", (url: string, init: RequestInit = {}) => {
    calls.push({ method: init.method ?? "GET", url, headers: (init.headers ?? {}) as Record<string, string> });
    if (fail.some((f) => url.indexOf(f) === 0)) return Promise.resolve(new Response("", { status: 500 }));
    for (const k of Object.keys(json)) if (url.indexOf(k) === 0) return Promise.resolve(new Response(JSON.stringify(json[k])));
    if (url.indexOf("/FavoriteItems/") > 0 || url.indexOf("/actions/") > 0) return Promise.resolve(new Response("{}", { status: 200 }));
    return Promise.resolve(new Response("", { status: 404 }));
  });
  return calls;
}

function signedIn(): App {
  const kv = new Map<string, string>();
  const store = new Store({ getItem: (k) => kv.get(k) ?? null, setItem: (k, v) => void kv.set(k, v), removeItem: (k) => void kv.delete(k) });
  store.save(plexCfg);
  store.save(jfCfg);
  const app = new App(document.createElement("div"), "");
  (app as unknown as { store: Store }).store = store;
  return app;
}

const writes = (calls: Call[]) => calls.filter((c) => c.method !== "GET").map((c) => `${c.method} ${c.url}`);

beforeEach(() => resetFavorites());
afterEach(() => { vi.unstubAllGlobals(); vi.restoreAllMocks(); });

describe("favorites API writes", () => {
  it("Jellyfin / Emby: POST adds, DELETE removes /Users/{uid}/FavoriteItems/{id}, with the token header", async () => {
    const calls = fakeFetch();
    const api = new JellyfinApi(jfCfg, id);
    await api.setFavorite("a", true);
    await api.setFavorite("a", false);
    expect(writes(calls)).toEqual(["POST http://jf/Users/u1/FavoriteItems/a", "DELETE http://jf/Users/u1/FavoriteItems/a"]);
    expect(calls[0].headers["X-Emby-Token"]).toBe("jf-tok");
    fakeFetch(["http://jf/"]);
    await expect(api.setFavorite("a", true)).rejects.toThrow();
  });

  it("Plex: PUT {discover}/actions/addToWatchlist | removeFromWatchlist?ratingKey=… with the plex.tv account token", async () => {
    const calls = fakeFetch();
    const api = new PlexApi(plexCfg, id);
    await api.setWatchlisted("5d7768abc", true);
    await api.setWatchlisted("5d7768abc", false);
    expect(writes(calls)).toEqual([
      "PUT https://discover.provider.plex.tv/actions/addToWatchlist?ratingKey=5d7768abc",
      "PUT https://discover.provider.plex.tv/actions/removeFromWatchlist?ratingKey=5d7768abc",
    ]);
    expect(calls[0].headers["X-Plex-Token"]).toBe("acct-tok");
    expect(calls[0].url).not.toContain("tok");
  });

  it("Plex favorites = the Watchlist titles this server has (by plex:// GUID), in Watchlist order", async () => {
    const calls = fakeFetch([], {
      "https://discover.provider.plex.tv/library/sections/watchlist/all": { MediaContainer: { Metadata: [
        { ratingKey: "w1", type: "show", title: "Northern Static", guid: "plex://show/bbb" },
        { ratingKey: "w2", type: "movie", title: "Not Here", guid: "plex://movie/zzz" },
        { ratingKey: "w3", type: "movie", title: "The Glass Orchard", guid: "plex://movie/aaa" },
      ] } },
      "http://plex/library/all": { MediaContainer: { Metadata: [
        { ratingKey: "101", type: "movie", title: "The Glass Orchard", guid: "plex://movie/aaa" },
        { ratingKey: "202", type: "show", title: "Northern Static", guid: "plex://show/bbb" },
      ] } },
    });
    const list = await new PlexApi(plexCfg, id).favorites();
    expect(list.map((x) => `${x.id}:${x.plexGuid}`)).toEqual(["202:plex://show/bbb", "101:plex://movie/aaa"]);
    expect(calls.every((c) => c.method === "GET")).toBe(true); // reading never writes
    const lib = calls.filter((c) => c.url.indexOf("http://plex/library/all") === 0)[0];
    expect(decodeURIComponent(lib.url)).toContain("guid=plex://show/bbb,plex://movie/zzz,plex://movie/aaa");
  });
});

describe("Use favorites switch (per server, default on)", () => {
  it("is stored only while off; signing out clears it", () => {
    const app = signedIn();
    const s = app.store.settings();
    expect(favoritesOn(s, "plex")).toBe(true);
    const off = withFavorites(s, "plex", false);
    expect(off.favoritesOff).toEqual(["plex"]);
    expect(withFavorites(off, "plex", true).favoritesOff).toBeUndefined();
    app.store.setSettings(off);
    app.store.remove("plex");
    expect(app.store.settings().favoritesOff).toBeUndefined();
  });

  it("off: that server is neither read nor written (zero requests to it)", async () => {
    const app = signedIn();
    app.store.setSettings(withFavorites(app.store.settings(), "plex", false));
    expect(favoriteServers(app)).toEqual(["jellyfin:s1"]);
    const calls = fakeFetch([], { "http://jf/Users/u1/Items": { Items: [] } });
    await loadFavorites(app, true);
    expect(await toggleFavorite(app, card, true)).toBeNull();
    expect(calls.filter((c) => c.url.indexOf("plex") >= 0)).toEqual([]);
    expect(writes(calls)).toEqual(["POST http://jf/Users/u1/FavoriteItems/a"]);
  });

  it("every server off (or hidden): favorites inactive — no nav tab, button or menu entry, nothing requested", async () => {
    const app = signedIn();
    app.store.setSettings(withFavorites(withFavorites(app.store.settings(), "plex", false), "jellyfin", false));
    expect(favoritesActive(app)).toBe(false);
    const calls = fakeFetch();
    await loadFavorites(app, true);
    expect(calls).toEqual([]);
    expect(menuOptions(jfMovie, "grid", false, false, null).map((o) => o.id)).not.toContain("fav-add");
  });
});

describe("the ♡ toggle (optimistic, per-server rollback)", () => {
  it("adds on every participating server that has the title; the book shows it at once", async () => {
    const app = signedIn();
    const calls = fakeFetch();
    const p = toggleFavorite(app, card, true);
    expect(await p).toBeNull();
    expect(writes(calls).sort()).toEqual([
      "POST http://jf/Users/u1/FavoriteItems/a",
      "PUT https://discover.provider.plex.tv/actions/addToWatchlist?ratingKey=5d7768abc",
    ]);
    expect(isFavorite(card)).toBe(true);
    expect(favoritesBook().titles().length).toBe(1); // one card for both copies
    // and off again: both removed
    fakeFetch();
    expect(await toggleFavorite(app, card, false)).toBeNull();
    expect(isFavorite(card)).toBe(false);
  });

  it("a server that refuses is rolled back alone, with a notice naming it", async () => {
    const app = signedIn();
    fakeFetch(["http://jf/Users/u1/FavoriteItems/"]);
    expect(await toggleFavorite(app, card, true)).toBe("Couldn't update Jellyfin. Try again.");
    expect(favoritesBook().items.map((x) => x.key)).toEqual(["plex:m1:101"]);
    const calls = fakeFetch(["https://discover.provider.plex.tv/actions/"]);
    expect(await toggleFavorite(app, { ...jfMovie, versions: undefined }, true)).toBeNull();
    // removing from the Plex card clears the title's Jellyfin entry too (book.entriesFor); Plex refuses → back
    expect(await toggleFavorite(app, { ...plexMovie, versions: undefined }, false)).toBe("Couldn't update your Plex Watchlist. Try again.");
    expect(writes(calls)).toContain("DELETE http://jf/Users/u1/FavoriteItems/a");
    expect(favoritesBook().items.map((x) => x.key)).toEqual(["plex:m1:101"]);
  });

  it("a read already in flight can't flip a toggled heart back (review B7)", async () => {
    const app = signedIn();
    fakeFetch([], { "http://jf/Users/u1/Items": { Items: [] } });
    const load = loadFavorites(app, true); // started before the toggle: answers "no favorites"
    const t = toggleFavorite(app, card, true);
    await load;
    expect(isFavorite(card)).toBe(true);
    expect(await t).toBeNull();
    expect(isFavorite(card)).toBe(true);
    // and the other way: a stale read that still lists it doesn't bring a removed heart back
    fakeFetch([], { "http://jf/Users/u1/Items": { Items: [{ Id: "a", Type: "Movie", Name: "The Glass Orchard", ProductionYear: 2024, ProviderIds: { Imdb: "tt9000101" } }] } });
    const load2 = loadFavorites(app, true);
    const t2 = toggleFavorite(app, card, false);
    await load2;
    expect(isFavorite(card)).toBe(false);
    await t2;
    // a load started after the writes ended reads the servers again (no override left)
    fakeFetch([], { "http://jf/Users/u1/Items": { Items: [] } });
    await loadFavorites(app, true);
    expect(isFavorite(card)).toBe(false);
  });

  it("a Plex copy with a legacy GUID is skipped locally (no request), the others still written", async () => {
    const app = signedIn();
    const legacy = { ...plexMovie, plexGuid: undefined };
    const calls = fakeFetch();
    expect(await toggleFavorite(app, { ...legacy, versions: [legacy, jfMovie] }, true)).toBeNull();
    expect(writes(calls)).toEqual(["POST http://jf/Users/u1/FavoriteItems/a"]);
    const calls2 = fakeFetch();
    await toggleFavorite(app, { ...legacy, versions: undefined }, true);
    expect(calls2.filter((c) => c.url.indexOf("discover") >= 0)).toEqual([]);
  });
});

describe("card menu entries", () => {
  it("Add to / Remove from favorites right after Mark as watched, before Identify…", () => {
    expect(menuOptions(jfMovie, "grid", true, false, false).map((o) => o.label)).toEqual(["Play", "Details", "Mark as watched", "Add to favorites", "Identify…", "Refresh metadata", "Unmatch"]);
    expect(menuOptions(jfMovie, "home", false, false, true).map((o) => o.id)).toContain("fav-remove");
    // episodes / collections / the episode cards on Details: never
    expect(menuOptions({ ...jfMovie, type: "episode" }, "home", false, false, false).map((o) => o.id)).not.toContain("fav-add");
    expect(menuOptions(jfMovie, "episodes", false, false, false).map((o) => o.id)).not.toContain("fav-add");
  });
});

describe("demo favorites", () => {
  it("glass-orchard on both servers, paper-lanterns on Plex, northern-static + kite-season on Jellyfin", async () => {
    const slug = (x: MediaItem) => (x.poster ?? "").replace("demo:poster/", "");
    expect(demoFavorites("plex").map(slug)).toEqual(["glass-orchard", "paper-lanterns"]);
    expect(demoFavorites("jellyfin").map(slug)).toEqual(["glass-orchard", "northern-static", "kite-season"]);
    // a valid Watchlist rating key (letters / digits), so demo Plex writes go through
    expect(demoFavorites("plex").map((x) => plexRatingKey(x.plexGuid))).toEqual(["demoglassorchard", "demopaperlanterns"]);
    const app = new App(document.createElement("div"), "?demo");
    await loadFavorites(app, true);
    expect(favoritesBook().titles().length).toBe(4); // glass-orchard merged into one card
  });
});

describe("Favorites route (browser build)", () => {
  it("#/favorites is a top-nav tab", () => {
    expect(parseRoute("#/favorites")).toEqual({ name: "favorites" });
    expect(formatRoute({ name: "favorites" })).toBe("favorites");
  });
});
