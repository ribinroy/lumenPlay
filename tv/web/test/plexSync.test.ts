/**
 * Plex progress + watched sync (Android's PlexWrites / PlexReporter / WatchedWrites): the
 * /:/timeline reports, the scrobble at a finished stop, the card menu's scrobble / unscrobble —
 * and Mark as watched reaching every server that has the title. Fetch fakes only.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { PlexApi } from "../src/api/plex";
import { App } from "../src/app";
import { demoLibrary, demoWatched } from "../src/demo";
import type { MediaItem } from "../src/model";
import { Store } from "../src/store";
import { setWatched } from "../src/watched";

const id = { deviceId: "dev-1", product: "LumenPlay", version: "1", deviceName: "TV" };
const cfg = { kind: "plex" as const, baseUrl: "http://plex", token: "tok", machineId: "m1", serverName: "Home Server", userName: "u" };
const movie: MediaItem = {
  key: "plex:m1:101", kind: "plex", serverId: "m1", serverName: "Home Server", id: "101", type: "movie", title: "The Glass Orchard",
  providerIds: {}, durationMs: 100_000,
};

interface Call { url: URL; headers: Record<string, string>; keepalive?: boolean }

/** fetch → [calls]; [status] per path ("/:/timeline" …), 200 otherwise; "throw" = a network / CORS failure. */
function fakeFetch(status: Record<string, number | "throw"> = {}): Call[] {
  const calls: Call[] = [];
  vi.stubGlobal("fetch", (u: string, init: RequestInit = {}) => {
    const url = new URL(u);
    calls.push({ url, headers: (init.headers ?? {}) as Record<string, string>, keepalive: init.keepalive });
    const s = status[url.pathname] ?? 200;
    if (s === "throw") return Promise.reject(new TypeError("Failed to fetch"));
    return Promise.resolve(new Response("", { status: s }));
  });
  return calls;
}

const q = (c: Call, k: string) => c.url.searchParams.get(k);

describe("Plex timeline reports (PlexReporter)", () => {
  afterEach(() => { vi.unstubAllGlobals(); vi.restoreAllMocks(); });

  it("start / progress / stop → GET /:/timeline with ratingKey, key, state, time, duration and the X-Plex headers", async () => {
    const calls = fakeFetch();
    const api = new PlexApi(cfg, id);
    await api.report("start", movie, 0, false, "S1", "DirectPlay");
    await api.report("progress", movie, 30_000, true, "S1", "DirectPlay");
    await api.report("stop", movie, 40_000, true, "S1", "DirectPlay", true);
    expect(calls.map((c) => c.url.pathname)).toEqual(["/:/timeline", "/:/timeline", "/:/timeline"]); // under 90 %: no scrobble
    expect(calls.map((c) => q(c, "state"))).toEqual(["playing", "paused", "stopped"]);
    expect(calls.map((c) => q(c, "time"))).toEqual(["0", "30000", "40000"]);
    for (const c of calls) {
      expect(q(c, "ratingKey")).toBe("101");
      expect(q(c, "key")).toBe("/library/metadata/101");
      expect(q(c, "duration")).toBe("100000");
      expect(c.headers["X-Plex-Token"]).toBe("tok");
      expect(c.headers["X-Plex-Client-Identifier"]).toBe("dev-1");
      expect(c.headers["X-Plex-Product"]).toBe("LumenPlay");
      expect(c.url.search).not.toContain("tok"); // the token stays in a header
    }
    expect(calls[2].keepalive).toBe(true); // a stop while the app closes still leaves
  });

  it("a stop past 90 % scrobbles the title, once", async () => {
    const calls = fakeFetch();
    const api = new PlexApi(cfg, id);
    await api.report("stop", movie, 90_000, false, "S1", "DirectPlay");
    await api.report("stop", movie, 99_000, false, "S1", "DirectPlay");
    expect(calls.map((c) => c.url.pathname)).toEqual(["/:/timeline", "/:/scrobble", "/:/timeline"]);
    expect(q(calls[1], "key")).toBe("101");
    expect(q(calls[1], "identifier")).toBe("com.plexapp.plugins.library");
  });

  it("no runtime: no duration sent, never a scrobble", async () => {
    const calls = fakeFetch();
    await new PlexApi(cfg, id).report("stop", { ...movie, durationMs: undefined }, 5_000_000, false, "S1", "DirectPlay");
    expect(calls.length).toBe(1);
    expect(q(calls[0], "duration")).toBeNull();
  });

  it("failures (HTTP errors, a browser blocking the call) are silent and logged, never thrown", async () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => undefined);
    fakeFetch({ "/:/timeline": "throw", "/:/scrobble": 500 });
    const api = new PlexApi(cfg, id);
    await expect(api.report("progress", movie, 1_000, false, "S1", "DirectPlay")).resolves.toBeUndefined();
    await expect(api.report("stop", movie, 95_000, false, "S1", "DirectPlay")).resolves.toBeUndefined();
    expect(warn).toHaveBeenCalledTimes(3); // two timelines + the scrobble
    // the failed scrobble may be tried again at the next finished stop
    fakeFetch();
    const calls = fakeFetch();
    await api.report("stop", movie, 95_000, false, "S1", "DirectPlay");
    expect(calls.map((c) => c.url.pathname)).toEqual(["/:/timeline", "/:/scrobble"]);
  });
});

describe("Plex Mark as watched / unwatched", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("GET /:/scrobble and /:/unscrobble with key + identifier; a refusal throws (the menu says so)", async () => {
    const calls = fakeFetch();
    const api = new PlexApi(cfg, id);
    await api.setPlayed("101", true);
    await api.setPlayed("55", false);
    expect(calls.map((c) => `${c.url.pathname}?${q(c, "key")}&${q(c, "identifier")}`))
      .toEqual(["/:/scrobble?101&com.plexapp.plugins.library", "/:/unscrobble?55&com.plexapp.plugins.library"]);
    fakeFetch({ "/:/scrobble": 401 });
    await expect(api.setPlayed("101", true)).rejects.toThrow();
  });
});

describe("Mark as watched reaches every server that has the title", () => {
  afterEach(() => vi.unstubAllGlobals());

  function signedIn(): App {
    const kv = new Map<string, string>();
    const store = new Store({ getItem: (k) => kv.get(k) ?? null, setItem: (k, v) => void kv.set(k, v), removeItem: (k) => void kv.delete(k) });
    store.save({ kind: "jellyfin", baseUrl: "http://jf", token: "t", userId: "u", serverId: "s1", serverName: "Media Room", userName: "u" });
    store.save(cfg);
    const app = new App(document.createElement("div"), "");
    (app as unknown as { store: Store }).store = store;
    return app;
  }

  it("a Plex-only card: Plex scrobbles, the Jellyfin copy (found by its ids) gets PlayedItems", async () => {
    const sent: string[] = [];
    vi.stubGlobal("fetch", (url: string, init: RequestInit = {}) => {
      const json = (o: unknown) => Promise.resolve(new Response(JSON.stringify(o)));
      if (url.indexOf("http://plex/library/metadata/101") === 0) {
        return json({ MediaContainer: { Metadata: [{ ratingKey: "101", type: "movie", title: "The Glass Orchard", year: 2024, Guid: [{ id: "imdb://tt9000101" }] }] } });
      }
      if (url.indexOf("http://jf/Users/u/Items") === 0 && url.indexOf("AnyProviderIdEquals") > 0) {
        return json({ Items: [{ Id: "a", Type: "Movie", Name: "The Glass Orchard", ProductionYear: 2024, ProviderIds: { Imdb: "tt9000101" } }] });
      }
      if (url.indexOf("/:/scrobble") > 0 || url.indexOf("/PlayedItems/") > 0) { sent.push(`${init.method ?? "GET"} ${url.split("?")[0]}`); return Promise.resolve(new Response("", { status: 200 })); }
      return Promise.resolve(new Response("", { status: 404 }));
    });
    expect(await setWatched(signedIn(), { ...movie, year: 2024 }, true)).toBe(true);
    expect(sent.sort()).toEqual(["GET http://plex/:/scrobble", "POST http://jf/Users/u/PlayedItems/a"]);
  });

  it("one server refusing: the other still changes, and the menu reports the failure", async () => {
    const sent: string[] = [];
    vi.stubGlobal("fetch", (url: string, init: RequestInit = {}) => {
      if (url.indexOf("http://plex/library/metadata/101") === 0) return Promise.resolve(new Response(JSON.stringify({ MediaContainer: { Metadata: [{ ratingKey: "101", type: "movie", title: "T", Guid: [{ id: "imdb://tt9000101" }] }] } })));
      if (url.indexOf("AnyProviderIdEquals") > 0) return Promise.resolve(new Response(JSON.stringify({ Items: [{ Id: "a", Type: "Movie", Name: "T", ProviderIds: { Imdb: "tt9000101" } }] })));
      if (url.indexOf("/:/unscrobble") > 0) { sent.push("plex"); return Promise.resolve(new Response("", { status: 200 })); }
      if (url.indexOf("/PlayedItems/") > 0) { sent.push(`jf ${init.method}`); return Promise.resolve(new Response("", { status: 403 })); }
      return Promise.resolve(new Response("", { status: 404 }));
    });
    expect(await setWatched(signedIn(), movie, false)).toBe(false);
    expect(sent.sort()).toEqual(["jf DELETE", "plex"]);
  });

  it("demo: the Plex card's mark lands on the Jellyfin copy too", async () => {
    const app = new App(document.createElement("div"), "?demo");
    const card = demoLibrary("plex").movies.filter((i) => i.title === "The Glass Orchard")[0];
    const jfCopy = demoLibrary("jellyfin").movies.filter((i) => i.title === "The Glass Orchard")[0];
    expect(card && jfCopy).toBeTruthy();
    expect(await setWatched(app, { ...card, versions: undefined }, true)).toBe(true);
    expect(demoWatched(card).played).toBe(true);
    expect(demoWatched(jfCopy).played).toBe(true);
    await setWatched(app, { ...card, versions: undefined }, false);
    expect(demoWatched(jfCopy).played).toBe(false);
  });
});
