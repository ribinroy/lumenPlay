/**
 * Theme songs (Android core ThemeSongsTest): Plex theme attributes, the Jellyfin ThemeSongs
 * reply, the show-wide continuity key, and the URLs resolved against fetch fakes (never a real
 * server).
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { jellyfinSongId, plexThemePath, resolveTheme, themeKey } from "../src/api/themeSongs";
import type { MediaItem } from "../src/model";

const id = { deviceId: "dev-1", product: "LumenPlay", version: "1", deviceName: "TV" };
const plexCfg = { kind: "plex" as const, baseUrl: "http://plex:32400", token: "tok", machineId: "m1", serverName: "Plex", userName: "u" };
const jfCfg = { kind: "jellyfin" as const, baseUrl: "http://jf:8096", token: "tok", userId: "u1", serverId: "j1", serverName: "Jellyfin", userName: "u" };

function item(kind: MediaItem["kind"], serverId: string, itemId: string, type: MediaItem["type"], seriesId?: string): MediaItem {
  return { key: `${kind}:${serverId}:${itemId}`, kind, serverId, serverName: "S", id: itemId, type, title: itemId, seriesId, providerIds: {} };
}

describe("ThemeSongs parsers", () => {
  it("Plex: own theme, then the show's, then the season's; never outside the metadata tree", () => {
    const md = (m: Record<string, unknown>) => ({ MediaContainer: { Metadata: [m] } });
    expect(plexThemePath(md({ theme: "/library/metadata/7/theme/123" }))).toBe("/library/metadata/7/theme/123");
    expect(plexThemePath(md({ grandparentTheme: "/library/metadata/5/theme/9", parentTheme: "/library/metadata/6/theme/1" }))).toBe("/library/metadata/5/theme/9");
    expect(plexThemePath(md({ parentTheme: "/library/metadata/6/theme/1" }))).toBe("/library/metadata/6/theme/1");
    expect(plexThemePath(md({ title: "x" }))).toBeNull();
    expect(plexThemePath(md({ theme: "http://evil/x.mp3" }))).toBeNull();
    expect(plexThemePath({})).toBeNull();
  });

  it("Jellyfin: the first song", () => {
    expect(jellyfinSongId({ Items: [{ Id: "abc" }, { Id: "def" }], TotalRecordCount: 2 })).toBe("abc");
    expect(jellyfinSongId({ Items: [], TotalRecordCount: 0 })).toBeNull();
    expect(jellyfinSongId({ Items: [{ Id: " " }] })).toBeNull();
  });

  it("the key follows the show", () => {
    const show = item("plex", "m1", "10", "show");
    const ep = item("plex", "m1", "12", "episode", "10");
    const season = item("plex", "m1", "11", "season", "10");
    const movie = item("plex", "m1", "20", "movie");
    expect(themeKey(ep)).toBe(themeKey(show));
    expect(themeKey(season)).toBe(themeKey(show));
    expect(themeKey(movie)).toBe("plex:m1:20");
    // an episode without its show's id keys to itself
    expect(themeKey(item("plex", "m1", "13", "episode"))).toBe("plex:m1:13");
  });
});

describe("ThemeSongs.resolve (fetch fakes)", () => {
  afterEach(() => { vi.unstubAllGlobals(); });

  function fake(replies: Array<{ status?: number; body?: unknown } | "throw">): URL[] {
    const calls: URL[] = [];
    vi.stubGlobal("fetch", (u: string) => {
      calls.push(new URL(u));
      const r = replies.shift();
      if (!r || r === "throw") return Promise.reject(new TypeError("Failed to fetch"));
      return Promise.resolve(new Response(r.body === undefined ? "" : JSON.stringify(r.body), { status: r.status ?? 200 }));
    });
    return calls;
  }

  it("Plex: the episode's metadata → the show's theme on the same server, token in the query", async () => {
    const calls = fake([{ body: { MediaContainer: { Metadata: [{ grandparentTheme: "/library/metadata/5/theme/9" }] } } }]);
    const url = await resolveTheme(plexCfg, id, item("plex", "m1", "12", "episode", "10"));
    expect(url).toBe("http://plex:32400/library/metadata/5/theme/9?X-Plex-Token=tok");
    expect(calls.map((c) => c.pathname)).toEqual(["/library/metadata/12"]);
  });

  it("Jellyfin: the show's ThemeSongs (inherited) → /Audio/{song}/stream?static=true", async () => {
    const calls = fake([{ body: { Items: [{ Id: "song1" }], TotalRecordCount: 1 } }]);
    const url = await resolveTheme(jfCfg, id, item("jellyfin", "j1", "e1", "episode", "s1"));
    expect(url).toBe("http://jf:8096/Audio/song1/stream?static=true&api_key=tok");
    expect(calls[0].pathname + calls[0].search).toBe("/Items/s1/ThemeSongs?UserId=u1&InheritFromParent=true");
  });

  it("a movie asks for its own theme", async () => {
    const calls = fake([{ body: { Items: [{ Id: "m-song" }] } }]);
    expect(await resolveTheme(jfCfg, id, item("jellyfin", "j1", "mov", "movie"))).toBe("http://jf:8096/Audio/m-song/stream?static=true&api_key=tok");
    expect(calls[0].pathname).toBe("/Items/mov/ThemeSongs");
  });

  it("no theme or a server error: null; a network failure rejects (not remembered as no theme)", async () => {
    fake([{ body: { Items: [] } }, { status: 500 }, "throw", { body: { MediaContainer: { Metadata: [{ title: "x" }] } } }]);
    const jep = item("jellyfin", "j1", "e1", "episode", "s1");
    expect(await resolveTheme(jfCfg, id, jep)).toBeNull();
    expect(await resolveTheme(jfCfg, id, jep)).toBeNull();
    await expect(resolveTheme(jfCfg, id, jep)).rejects.toThrow();
    expect(await resolveTheme(plexCfg, id, item("plex", "m1", "20", "movie"))).toBeNull();
  });

  it("another server kind's config: null, nothing fetched", async () => {
    const calls = fake([]);
    expect(await resolveTheme(plexCfg, id, item("jellyfin", "j1", "e1", "episode", "s1"))).toBeNull();
    expect(calls).toEqual([]);
  });
});
