/**
 * Long-running shows (core EpisodeShelfTest / PagedChildrenTest): listings come in pages and the
 * player's shelf reads a window around the playing episode — a 700-episode season listed at once
 * is over MAX_JSON_BYTES and left the shelf empty. fetch is stubbed (no real servers).
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import { SHELF_MAX_BEFORE, SHELF_MAX_CARDS, SHELF_SEASON_PAGE, SHELF_WINDOW_SLACK, shelfOrder } from "../src/episodeShelf";
import { CHILDREN_PAGE } from "../src/http";
import type { MediaItem } from "../src/model";

const id = { product: "LumenPlay", version: "0", deviceName: "t", deviceId: "d" };
const plex = () => new PlexApi({ kind: "plex", baseUrl: "http://plex", token: "t", machineId: "m", serverName: "P", userName: "u" }, id);
const jf = () => new JellyfinApi({ kind: "jellyfin", baseUrl: "http://jf", token: "t", userId: "u", serverId: "s", serverName: "J", userName: "u" }, id);

type Route = (q: URLSearchParams) => unknown;
function stub(routes: Record<string, Route>): URL[] {
  const calls: URL[] = [];
  vi.stubGlobal("fetch", (url: string) => {
    const u = new URL(url);
    calls.push(u);
    const r = routes[u.pathname];
    return Promise.resolve(r ? new Response(JSON.stringify(r(u.searchParams)), { status: 200 }) : new Response("", { status: 404 }));
  });
  return calls;
}
afterEach(() => vi.unstubAllGlobals());

const plexEp = (n: number, season = 1) => ({ ratingKey: `${season}-${n}`, type: "episode", title: `E${n}`, grandparentRatingKey: "7", parentRatingKey: `s${season}`, parentIndex: season, index: n });
const plexPage = (total: number, season = 1) => (q: URLSearchParams) => {
  const start = Number(q.get("X-Plex-Container-Start") ?? 0), size = Number(q.get("X-Plex-Container-Size") ?? total);
  const md = [] as unknown[];
  for (let i = start; i < Math.min(total, start + size); i++) md.push(plexEp(i + 1, season));
  return { MediaContainer: { offset: start, totalSize: total, Metadata: md } };
};
const playing = (over: Partial<MediaItem>): MediaItem => ({
  key: "plex:m:x", kind: "plex", serverId: "m", serverName: "P", id: "x", type: "episode", title: "x", providerIds: {}, seriesId: "7", ...over,
} as MediaItem);

describe("paged listings", () => {
  it("Plex children of a 450-episode season: three pages", async () => {
    const calls = stub({ "/library/metadata/s1/children": plexPage(450) });
    const got = await plex().children("s1");
    expect(got.length).toBe(450);
    expect(calls.map((u) => u.searchParams.get("X-Plex-Container-Start"))).toEqual(["0", "200", "400"]);
    expect(calls[0].searchParams.get("X-Plex-Container-Size")).toBe(String(CHILDREN_PAGE));
  });

  it("Jellyfin episodes of a long show: paged with StartIndex / Limit", async () => {
    const calls = stub({
      "/Shows/s1/Episodes": (q) => {
        const start = Number(q.get("StartIndex")), size = Number(q.get("Limit"));
        const items = [] as unknown[];
        for (let i = start; i < Math.min(450, start + size); i++) items.push({ Id: `e${i}`, Type: "Episode", Name: `E${i}`, ParentIndexNumber: 1, IndexNumber: i + 1 });
        return { Items: items, TotalRecordCount: 450 };
      },
    });
    const got = await jf().episodes({ ...playing({}), id: "s1", type: "show" });
    expect(got.length).toBe(450);
    expect(calls.map((u) => u.searchParams.get("StartIndex"))).toEqual(["0", "200", "400"]);
  });

  it("browse pages count rows the client dropped (Plex: keyless row + collection; Jellyfin: no Id)", async () => {
    stub({
      "/library/sections/1/all": () => ({ MediaContainer: { offset: 0, totalSize: 10, Metadata: [
        { ratingKey: "a", type: "movie", title: "A" }, { type: "movie", title: "no key" }, { ratingKey: "c", type: "collection", title: "C" },
      ] } }),
      "/Users/u/Items": () => ({ Items: [{ Id: "a", Type: "Movie", Name: "A" }, { Type: "Movie", Name: "no id" }], TotalRecordCount: 10 }),
    });
    const p = await plex().browse("1", "title", null, 0, 3);
    expect(p.items.map((i) => i.id)).toEqual(["a"]);
    expect(p.scanned).toBe(3);
    const j = await jf().browse({ id: "lib", type: "movies" } as Parameters<JellyfinApi["browse"]>[0], "title", null, 0, 2);
    expect(j.items.map((i) => i.id)).toEqual(["a"]);
    expect(j.scanned).toBe(2);
  });
});

describe("the player's episode shelf reads a window", () => {
  it("Plex: episode 400 of a 700-episode season is one page around it", async () => {
    const calls = stub({ "/library/metadata/s1/children": plexPage(700) });
    const ep = playing({ id: "1-400", seasonId: "s1", season: 1, episode: 400 });
    const row = shelfOrder(await plex().shelfEpisodes(ep), ep);
    expect(row.cards.length).toBe(SHELF_MAX_CARDS);
    expect(row.playing).toBe(SHELF_MAX_BEFORE);
    expect(row.cards[row.playing].id).toBe("1-400");
    expect(calls.length).toBe(1);
    expect(calls[0].searchParams.get("X-Plex-Container-Start")).toBe(String(400 - 1 - SHELF_MAX_BEFORE - SHELF_WINDOW_SLACK));
    expect(calls[0].searchParams.get("X-Plex-Container-Size")).toBe(String(SHELF_SEASON_PAGE));
  });

  it("Plex: the season ends inside the row → the next season's first episodes", async () => {
    const calls = stub({
      "/library/metadata/s1/children": plexPage(3),
      "/library/metadata/7/children": () => ({ MediaContainer: { totalSize: 3, Metadata: [
        { ratingKey: "s0", type: "season", index: 0 }, { ratingKey: "s1", type: "season", index: 1 }, { ratingKey: "s2", type: "season", index: 2 }] } }),
      "/library/metadata/s2/children": plexPage(2, 2),
    });
    const ep = playing({ id: "1-2", seasonId: "s1", season: 1, episode: 2 });
    const row = shelfOrder(await plex().shelfEpisodes(ep), ep);
    expect(row.cards.map((e) => e.id)).toEqual(["1-1", "1-2", "1-3", "2-1", "2-2"]);
    expect(calls.filter((u) => u.pathname === "/library/metadata/s2/children")[0].searchParams.get("X-Plex-Container-Start")).toBe("0");
  });

  it("Jellyfin: the season's window, then on from the playing one across the boundary", async () => {
    const e = (id: string, s: number, n: number) => ({ Id: id, Type: "Episode", Name: id, SeriesId: "s", ParentIndexNumber: s, IndexNumber: n });
    const calls = stub({
      "/Shows/s/Episodes": (q) => q.get("SeasonId") ? { Items: [e("e1", 1, 1), e("e2", 1, 2), e("e3", 1, 3)], TotalRecordCount: 3 }
        : { Items: [e("e2", 1, 2), e("e3", 1, 3), e("f1", 2, 1)], TotalRecordCount: 3 },
    });
    const ep = { ...playing({ id: "e2", seriesId: "s", seasonId: "ss1", season: 1, episode: 2 }), kind: "jellyfin" as const };
    const row = shelfOrder(await jf().shelfEpisodes(ep), ep);
    expect(row.cards.map((x) => x.id)).toEqual(["e1", "e2", "e3", "f1"]);
    expect(calls[0].searchParams.get("SeasonId")).toBe("ss1");
    expect(calls[0].searchParams.get("StartIndex")).toBe("0");
    expect(calls[0].searchParams.get("Limit")).toBe(String(SHELF_SEASON_PAGE));
    expect(calls[1].searchParams.get("StartItemId")).toBe("e2");
    expect(calls[1].searchParams.get("Limit")).toBe(String(SHELF_MAX_CARDS));
  });
});
