import { describe, expect, it } from "vitest";
import { anyProviderIds, nextUpParams, parseItem } from "../src/api/jellyfin";
import { parseMetadata, parsePlexSeasons, parseWatchlist } from "../src/api/plex";
import type { Library } from "../src/browse";
import { demoSources } from "../src/demoHome";
import { loadHome, loadOptions, type HomeSource, type Watching } from "../src/homeLoad";
import { addRow, applyHomeRows, enabledKeys, genreKey, libraryKey, resolveRows, rowInfo } from "../src/homeRows";
import {
  collectionTitles, inLibrary, mergeCollections, mergeUpNext, mergeWatchlist, sameTitle, watchedAnywhere, WATCHLIST_SERVER, type Row,
} from "../src/library";
import type { MediaItem, ServerKind } from "../src/model";
import { get, labelOf, P, withPref } from "../src/prefs";
import type { Settings } from "../src/store";
import { menuOptions } from "../src/ui/cardMenu";

const base: Settings = { syncProgress: true };

function it_(id: string, o: Partial<MediaItem> = {}): MediaItem {
  const kind = o.kind ?? "plex";
  const serverId = o.serverId ?? (kind === "plex" ? "p" : "j");
  return { key: `${kind}:${serverId}:${id}`, kind, serverId, serverName: "S", id, type: "movie", title: id, providerIds: {}, ...o };
}
const ep = (id: string, series: string, s: number, e: number, o: Partial<MediaItem> = {}) => it_(id, { type: "episode", seriesTitle: series, season: s, episode: e, ...o });
const lib = (kind: ServerKind, id: string, title: string, type: Library["type"]): Library => ({ kind, serverId: kind === "plex" ? "p" : "j", serverName: "S", id, title, type });

describe("Home row config: optional, library and genre rows (HomeRowsConfig.resolve)", () => {
  const libs = [lib("plex", "1", "Movies", "movies"), lib("jellyfin", "jm", "Films", "movies")];

  it("offers the optional rows the servers have and a row per library, all off, after the built-ins", () => {
    const r = resolveRows(undefined, { kinds: ["plex", "jellyfin"], libraries: libs });
    expect(r.map((x) => `${x.key}=${x.enabled ? 1 : 0}`)).toEqual([
      "continue_watching=1", "up_next=1", "recently_added=1", "movies=1", "shows=1",
      "collections=0", "watchlist=0", "favourites=0", "on_now=0", "lib:plex:p:1=0", "lib:jellyfin:j:jm=0",
    ]);
    // Favorites on every server (Plex: its Watchlist titles in the library); Jellyfin only: no Watchlist
    expect(resolveRows(undefined, { kinds: ["plex"] }).map((x) => x.key)).toContain("watchlist");
    expect(resolveRows(undefined, { kinds: ["plex"] }).map((x) => x.key)).toContain("favourites");
    expect(resolveRows(undefined, { kinds: [] }).map((x) => x.key)).not.toContain("favourites");
    expect(resolveRows(undefined, { kinds: ["emby"] }).map((x) => x.key)).toEqual(["continue_watching", "up_next", "recently_added", "movies", "shows", "collections", "favourites", "on_now"]);
  });

  it("keeps saved genre rows, and library rows while the libraries aren't known; drops a library that's gone", () => {
    const saved = [{ key: "genre:Comedy", enabled: true }, { key: "lib:plex:p:9", enabled: true }, { key: "collections", enabled: true }];
    const keys = enabledKeys(saved, { kinds: ["plex"] });
    expect(keys.filter((k) => saved.some((x) => x.key === k))).toEqual(["genre:Comedy", "lib:plex:p:9", "collections"]);
    expect(enabledKeys(saved, { kinds: ["plex"], libraries: libs })).not.toContain("lib:plex:p:9");
    // Watchlist saved on, Plex signed out: not offered any more
    expect(enabledKeys([{ key: "watchlist", enabled: true }], { kinds: ["jellyfin"] })).not.toContain("watchlist");
  });

  it("Add row adds a new genre row after the last enabled row; other unknown keys are ignored", () => {
    const rows = resolveRows([{ key: "shows", enabled: false }], { kinds: ["plex"] });
    const added = addRow(rows, genreKey("Sci-Fi"));
    expect(added.map((r) => r.key).indexOf("genre:Sci-Fi")).toBe(4);
    expect(added.filter((r) => r.key === "genre:Sci-Fi")[0].enabled).toBe(true);
    expect(addRow(rows, "bogus")).toBe(rows);
    expect(genreKey(" A|B=C ")).toBe("genre:ABC");
  });

  it("lists rows with Android's titles, sources and marks", () => {
    const kinds: ServerKind[] = ["plex", "jellyfin"];
    expect(rowInfo("collections", kinds)).toEqual({ title: "Collections", source: "Collections · box sets", marks: kinds, landscape: false });
    expect(rowInfo("collections", ["plex"]).source).toBe("Collections");
    expect(rowInfo("watchlist", kinds)).toMatchObject({ title: "Watchlist", source: "Plex Watchlist", marks: ["plex"] });
    expect(rowInfo("favourites", kinds)).toMatchObject({ title: "Favorites", source: "Plex + Jellyfin favorites", marks: kinds });
    expect(rowInfo("favourites", ["plex", "jellyfin", "emby"]).source).toBe("Plex + Jellyfin + Emby favorites");
    // only the servers with "Use favorites" on (Android SettingsViewModel); none on: every server
    expect(rowInfo("favourites", kinds, [], ["plex"])).toMatchObject({ source: "Jellyfin favorites", marks: ["jellyfin"] });
    expect(rowInfo("favourites", kinds, [], ["plex", "jellyfin"]).source).toBe("Plex + Jellyfin favorites");
    expect(rowInfo("genre:Drama", kinds)).toMatchObject({ title: "Drama", source: "Genre", marks: [] });
    expect(rowInfo(libraryKey(libs[1]), kinds, libs)).toMatchObject({ title: "Films", source: "Jellyfin library", marks: ["jellyfin"] });
    expect(rowInfo("lib:plex:p:7", kinds, libs)).toMatchObject({ title: "7", source: "Library" });
    expect(rowInfo("movies", ["plex"]).source).toBe("All movie libraries");
    expect(rowInfo("continue_watching", kinds).landscape).toBe(true);
  });

  it("Hide watched applies to every row but Continue Watching and Up Next", () => {
    const rows: Row[] = [
      { id: "continue_watching", title: "", items: [it_("a", { played: true })] },
      { id: "genre:Drama", title: "", items: [it_("b", { played: true }), it_("c")] },
    ];
    const s = withPref({ ...base, homeRows: [{ key: "continue_watching", enabled: true }, { key: "genre:Drama", enabled: true }] }, P.HIDE_WATCHED, true);
    const out = applyHomeRows(rows, s);
    expect(out[0].items).toHaveLength(1);
    expect(out[1].items.map((i) => i.id)).toEqual(["c"]);
  });
});

describe("Up Next rules (HomeRowsBuilder.upNext)", () => {
  it("episodes in progress lead, then interleaved servers; watched dropped, one episode per show", () => {
    // episodes are one title only by provider id (TitleIdentity), as on Android
    const ridge21 = { providerIds: { tvdb: "2101" } }, static14 = { providerIds: { tvdb: "1404" } };
    const plex = [ep("p1", "Harbor", 1, 2), ep("p2", "Ridge", 2, 1, ridge21), ep("p3", "Moon", 1, 1, { played: true })];
    const jf = [ep("j1", "Static", 1, 4, { kind: "jellyfin", ...static14 }), ep("j2", "Harbor", 1, 3, { kind: "jellyfin" }), ep("j3", "Ridge", 2, 1, { kind: "jellyfin", ...ridge21 })];
    const inProgress = [[ep("c1", "Static", 1, 4, { positionMs: 5, ...static14 })]];
    const out = mergeUpNext([plex, jf], inProgress);
    expect(out.map((i) => i.key)).toEqual(["plex:p:c1", "plex:p:p1", "plex:p:p2"]);
    // the same episode on both servers is one card with both versions
    expect(out[0].alsoOn).toEqual(["jellyfin"]);
    expect(out[2].alsoOn).toEqual(["jellyfin"]);
  });

  it("passes the look-back and rewatching to Jellyfin's Next Up", () => {
    const now = Date.UTC(2026, 10, 29);
    const q = nextUpParams("u1", 30, "F", { maxDays: 30, rewatching: true, now });
    expect(q).toMatchObject({ UserId: "u1", Limit: 30, EnableResumable: false, EnableRewatching: true, DisableFirstEpisode: false });
    expect(q.NextUpDateCutoff).toBe("2026-10-30T00:00:00.000Z");
    // "Unlimited" (0) sends no cutoff
    expect(nextUpParams("u1", 30, "F", { maxDays: 0 }).NextUpDateCutoff).toBeUndefined();
    expect(nextUpParams("u1", 30, "F", {}).EnableRewatching).toBe(false);
  });

  it("has Android's keys, defaults and labels", () => {
    expect(P.NEXT_UP_DAYS.key).toBe("home.next_up_days");
    expect(get(base, P.NEXT_UP_DAYS)).toBe(365);
    expect(labelOf(withPref(base, P.NEXT_UP_DAYS, 0), P.NEXT_UP_DAYS)).toBe("Unlimited");
    expect(labelOf(withPref(base, P.NEXT_UP_DAYS, 100), P.NEXT_UP_DAYS)).toBe("90 days"); // snaps to the nearest choice
    expect(get(base, P.NEXT_UP_REWATCH)).toBe(false);
    expect(P.WATCHED_ANYWHERE.key).toBe("home.watched_anywhere");
    expect(get(base, P.WATCHED_ANYWHERE)).toBe(true);
    expect(loadOptions(withPref(base, P.NEXT_UP_REWATCH, true))).toEqual({ nextUp: { maxDays: 365, rewatching: true }, watchedAnywhere: true });
  });

  it("watched anywhere: a title watched in another row leaves Continue Watching / Up Next and shows as watched", () => {
    const movie = { providerIds: { imdb: "tt1" } };
    const rows: Row[] = [
      { id: "continue_watching", title: "", items: [it_("a", { ...movie, kind: "jellyfin", positionMs: 9 }), it_("b", { positionMs: 4 })] },
      { id: "recently_added", title: "", items: [it_("c", { ...movie, played: true }), it_("d")] },
      { id: "genre:Drama", title: "", items: [it_("e", { ...movie, kind: "jellyfin" })] },
    ];
    const out = watchedAnywhere(rows);
    expect(out[0].items.map((i) => i.id)).toEqual(["b"]);
    expect(out[2].items[0].played).toBe(true);
    const none: Row[] = [{ id: "recently_added", title: "", items: [it_("x")] }];
    expect(watchedAnywhere(none)).toBe(none);
  });
});

describe("Collections, Watchlist (CollectionRows)", () => {
  it("merges same-named collections across servers (never on one server), A–Z", () => {
    const col = (id: string, title: string, kind: ServerKind = "plex", sortTitle?: string) => it_(id, { type: "collection", title, kind, sortTitle });
    const out = mergeCollections([[col("1", "Sea & Shore Collection"), col("2", "Night Owls"), col("3", "Sea and Shore")], [col("9", "Sea & Shore", "jellyfin"), col("8", "Alpha", "jellyfin")]]);
    // "Sea & Shore Collection" (Plex) is the Jellyfin "Sea & Shore"; "Sea and Shore" is another name
    expect(out.map((c) => c.title)).toEqual(["Alpha", "Night Owls", "Sea & Shore", "Sea and Shore"]);
    const sea = out[2];
    expect(sea.alsoOn).toEqual(["plex"]);
    expect((sea.versions ?? []).map((v) => v.id)).toEqual(["9", "1"]);
  });

  it("matches Watchlist entries to every server's copy; an entry no server has stays bare", () => {
    const wl = (id: string, o: Partial<MediaItem>) => ({ item: it_(id, { serverId: WATCHLIST_SERVER, ...o }), guid: `plex://movie/${id}` });
    const entries = [wl("w1", { providerIds: { imdb: "tt1" } }), wl("w2", { providerIds: { tmdb: "77" } }), wl("w3", { type: "show", title: "Nowhere", year: 2026 })];
    const out = mergeWatchlist(entries, [[it_("p1", { providerIds: { imdb: "tt1" } })], [it_("j1", { kind: "jellyfin", providerIds: { imdb: "tt1", tmdb: "5" } }), it_("j2", { kind: "jellyfin", providerIds: { tmdb: "77" } })]]);
    expect(out.map((t) => t.key)).toEqual(["plex:p:p1", "jellyfin:j:j2", `plex:${WATCHLIST_SERVER}:w3`]);
    expect(out[0].alsoOn).toEqual(["jellyfin"]);
    expect(inLibrary(out[2])).toBe(false);
    expect(menuOptions(out[2], "home").map((o) => o.label)).toEqual(["Open"]);
    expect(menuOptions(it_("c", { type: "collection" }), "home").map((o) => o.label)).toEqual(["Open"]);
    expect(menuOptions(out[0], "home").map((o) => o.label)).toContain("Play");
  });

  it("orders a collection's titles by release, merged across servers", () => {
    const out = collectionTitles([
      [it_("b", { releaseDate: "2021-01-01", providerIds: { imdb: "2" } }), it_("u", { title: "Undated" })],
      [it_("a", { kind: "jellyfin", year: 2019, providerIds: { imdb: "1" } }), it_("b2", { kind: "jellyfin", releaseDate: "2021-01-01", providerIds: { imdb: "2" } })],
    ]);
    expect(out.map((i) => i.id)).toEqual(["a", "b", "u"]);
    expect(out[1].alsoOn).toEqual(["jellyfin"]);
  });

  it("pairs titles without ids by title + year on different servers only", () => {
    expect(sameTitle(it_("a", { title: "The Odyssey", year: 2026 }), it_("b", { kind: "jellyfin", title: "the odyssey!", year: 2026 }))).toBe(true);
    expect(sameTitle(it_("a", { title: "The Odyssey", year: 2026 }), it_("b", { title: "The Odyssey", year: 2026 }))).toBe(false);
    expect(sameTitle(it_("a", { providerIds: { imdb: "1" } }), it_("b", { kind: "jellyfin", type: "show", providerIds: { imdb: "1" } }))).toBe(false);
  });
});

/** A fake server: every call answers from [data] after [delay] ms (or fails). */
function fake(kind: ServerKind, data: Partial<{ watching: Watching; recent: MediaItem[]; libs: Library[]; items: Record<string, MediaItem[]>; favs: MediaItem[]; cols: MediaItem[]; fail: boolean; delay: number }>, calls: string[] = []): HomeSource {
  const d = data.delay ?? 0;
  const ans = <T>(what: string, v: () => T): Promise<T> => { calls.push(`${kind}:${what}`); return new Promise((res, rej) => setTimeout(() => (data.fail ? rej(new Error("down")) : res(v())), d)); };
  return {
    kind, serverId: kind === "plex" ? "p" : "j",
    libraries: () => ans("libraries", () => data.libs ?? []),
    watching: (o) => ans(`watching:${o.maxDays ?? 0}:${o.rewatching ? 1 : 0}`, () => data.watching ?? { cw: [], next: [] }),
    recentlyAdded: () => ans("recently_added", () => data.recent ?? []),
    libraryItems: (l, sort) => ans(`items:${l.id}:${sort}`, () => (data.items ?? {})[l.id] ?? []),
    randomItems: () => ans("random", () => ({ items: [], total: 0 })),
    genres: () => ans("genres", () => []),
    genreItems: (l, g) => ans(`genre:${l.id}:${g}`, () => ((data.items ?? {})[l.id] ?? []).filter((i) => (i.genres ?? []).indexOf(g) >= 0)),
    collections: () => ans("collections", () => data.cols ?? []),
    collectionItems: () => ans("collectionItems", () => []),
    favourites: () => ans("favourites", () => data.favs ?? []),
    onNow: () => ans("onNow", () => []),
    watchlist: () => ans("watchlist", () => []),
    matchWatchlist: () => ans("match", () => []),
  };
}

describe("loading Home (HomeRepository.loadProgressively)", () => {
  const opts = { nextUp: { maxDays: 30, rewatching: true }, watchedAnywhere: false };

  it("one server connected: no row subtitle names it (ServerMarks; the other subtitles stay)", async () => {
    const plex = fake("plex", {
      watching: { cw: [it_("cw", { positionMs: 5, lastPlayedAt: 1 })], next: [ep("n", "Harbor", 1, 2)] },
      libs: [lib("plex", "1", "Movies", "movies")],
      items: { "1": [it_("m1", { addedAt: 2 })] },
      cols: [it_("c", { type: "collection", title: "Night Owls" })],
      favs: [it_("f")],
    });
    const rows = await loadHome([plex], ["continue_watching", "collections", "favourites", "lib:plex:p:1", "up_next"], opts);
    expect(rows.map((r) => `${r.id}|${r.subtitle ?? ""}`)).toEqual([
      "continue_watching|", "collections|", "favourites|", "lib:plex:p:1|", "up_next|Next episodes",
    ]);
  });

  it("builds the enabled rows in order, publishing each as soon as the rows above it are in", async () => {
    const calls: string[] = [];
    const plex = fake("plex", {
      watching: { cw: [it_("cw", { positionMs: 5, lastPlayedAt: 1 })], next: [ep("n", "Harbor", 1, 2)] },
      libs: [lib("plex", "1", "Movies", "movies")],
      items: { "1": [it_("m1", { genres: ["Drama"], addedAt: 2 }), it_("m2", { addedAt: 3 })] },
      cols: [it_("c", { type: "collection", title: "Night Owls" })],
    }, calls);
    const jf = fake("jellyfin", { favs: [it_("f", { kind: "jellyfin" })], libs: [lib("jellyfin", "jm", "Films", "movies")], items: { jm: [it_("m3", { kind: "jellyfin", genres: ["Drama"], addedAt: 9 })] }, delay: 5 }, calls);
    const steps: string[][] = [];
    const keys = ["continue_watching", "collections", "favourites", "lib:jellyfin:j:jm", "genre:Drama", "up_next", "watchlist"];
    const rows = await loadHome([plex, jf], keys, opts, (r, done) => steps.push(r.map((x) => x.id).concat(done ? ["(done)"] : [])));
    expect(rows.map((r) => `${r.id}|${r.title}|${r.subtitle ?? ""}|${r.style}`)).toEqual([
      "continue_watching|Continue Watching|Plex + Jellyfin|landscape",
      "collections|Collections|Plex|portrait",
      "favourites|Favorites|Jellyfin|portrait",
      "lib:jellyfin:j:jm|Films|Jellyfin|portrait",
      "genre:Drama|Drama|Genre|portrait",
      "up_next|Up Next|Next episodes|landscape",
    ]);
    // the genre row: every movie / show library, newest added first
    expect(rows[4].items.map((i) => i.id)).toEqual(["m3", "m1"]);
    // rows appear top-down, one step per row (the empty Watchlist never shows)
    expect(steps[0]).toEqual(["continue_watching"]);
    expect(steps[steps.length - 1]).toEqual(rows.map((r) => r.id).concat("(done)"));
    for (let i = 1; i < steps.length; i++) expect(steps[i].slice(0, steps[i - 1].length)).toEqual(steps[i - 1].filter((x) => x !== "(done)"));
    // Continue Watching + Up Next share one call per server, with the Up Next options
    expect(calls.filter((c) => c.indexOf(":watching") > 0)).toEqual(["plex:watching:30:1", "jellyfin:watching:30:1"]);
    // the library list once per server
    expect(calls.filter((c) => c.indexOf(":libraries") > 0)).toHaveLength(2);
  });

  it("a server that fails contributes nothing; nothing fetches rows that are off", async () => {
    const calls: string[] = [];
    const ok = fake("plex", { recent: [it_("r")], libs: [lib("plex", "1", "Movies", "movies")], items: { "1": [it_("m")] } }, calls);
    const down = fake("jellyfin", { fail: true }, calls);
    const rows = await loadHome([ok, down], ["recently_added", "movies"], opts);
    expect(rows.map((r) => r.id)).toEqual(["recently_added", "movies"]);
    expect(calls.some((c) => c.indexOf("watching") >= 0 || c.indexOf("favourites") >= 0)).toBe(false);
    expect(calls.filter((c) => c.indexOf("jellyfin:items") === 0)).toEqual([]); // no row calls to a server that can't list its libraries
    const none = await loadHome([down], ["continue_watching"], opts);
    expect(none).toEqual([]);
  });

  it("demo: every optional row has content, and the Up Next options change Up Next", async () => {
    const keys = ["collections", "watchlist", "favourites", "lib:plex:demo-plex:1", "genre:Mystery", "up_next"];
    const rows = await loadHome(demoSources(), keys, { nextUp: { maxDays: 365 }, watchedAnywhere: true, ahead: 6 });
    expect(rows.map((r) => r.id)).toEqual(keys);
    const sea = rows[0].items.filter((c) => c.title === "Sea & Shore")[0];
    expect(sea.alsoOn).toEqual(["plex"]); // the Plex collection and the Jellyfin box set are one card
    expect(rows[1].items.some((i) => !inLibrary(i))).toBe(true);
    const shows = (r: Row[]) => r[r.length - 1].items.map((i) => i.seriesTitle);
    const month = await loadHome(demoSources(), ["up_next"], { nextUp: { maxDays: 30 }, watchedAnywhere: false });
    expect(shows(month)).not.toContain("Night Bakery");
    expect(shows(rows).length).toBeGreaterThan(shows(month).length);
    const rewatch = await loadHome(demoSources(), ["up_next"], { nextUp: { maxDays: 365, rewatching: true }, watchedAnywhere: false });
    expect(shows(rewatch)).toContain("Glasswater Bay");
  });
});

describe("parsers for the new rows", () => {
  const plexCfg = { baseUrl: "http://pms", token: "T", machineId: "m", serverName: "PMS" };

  it("Plex collections, seasons and an episode's season id", () => {
    const c = parseMetadata({ ratingKey: "55", type: "collection", title: "Night Owls", titleSort: "Night Owls", childCount: "4", thumb: "/library/collections/55/thumb" }, plexCfg);
    expect(c).toMatchObject({ key: "plex:m:55", type: "collection", title: "Night Owls", childCount: 4 });
    expect(c?.poster).toContain("/photo/:/transcode");
    const e = parseMetadata({ ratingKey: "9", type: "episode", title: "Pilot", parentRatingKey: 8, grandparentRatingKey: "7", parentIndex: 1, index: 3 }, plexCfg);
    expect(e).toMatchObject({ seasonId: "8", seriesId: "7", season: 1, episode: 3 });
    expect(parsePlexSeasons({ MediaContainer: { Metadata: [{ ratingKey: "s1", type: "season", index: 1 }, { ratingKey: "x", type: "episode", index: 2 }, { ratingKey: "s2", type: "season", index: 2 }] } }))
      .toEqual([{ id: "s1", index: 1 }, { id: "s2", index: 2 }]);
  });

  it("the plex.tv Watchlist: movies + shows only, public https art, the plex:// guid, on the Watchlist server", () => {
    const out = parseWatchlist({ MediaContainer: { Metadata: [
      { ratingKey: "a1", guid: "plex://movie/5d77", type: "movie", title: "Winter", year: 2026, thumb: "https://metadata-static.plex.tv/p.jpg", art: "/local/art", Guid: [{ id: "imdb://tt0000042" }] },
      { ratingKey: "a2", guid: "plex://episode/1", type: "episode", title: "Ep" },
      { ratingKey: "a3", guid: "local://3", type: "show", title: "Show" },
    ] } });
    expect(out).toHaveLength(2);
    expect(out[0].guid).toBe("plex://movie/5d77");
    expect(out[0].item).toMatchObject({ serverId: WATCHLIST_SERVER, poster: "https://metadata-static.plex.tv/p.jpg", backdrop: undefined, providerIds: { imdb: "tt0000042" }, year: 2026 });
    expect(inLibrary(out[0].item)).toBe(false);
    expect(out[1].guid).toBeUndefined();
    expect(out[1].item.type).toBe("show");
  });

  it("Jellyfin box sets, an episode's season id, AnyProviderIdEquals", () => {
    const cfg = { kind: "jellyfin" as const, baseUrl: "http://jf", serverId: "s", serverName: "JF" };
    expect(parseItem({ Id: "b1", Type: "BoxSet", Name: "Star Charts", ChildCount: 4, ImageTags: { Primary: "t" } }, cfg)).toMatchObject({ type: "collection", title: "Star Charts", childCount: 4 });
    expect(parseItem({ Id: "e1", Type: "Episode", Name: "E", SeasonId: "se", SeriesId: "sh" }, cfg)).toMatchObject({ seasonId: "se", seriesId: "sh" });
    expect(anyProviderIds([{ imdb: "tt1", tmdb: "2" }, { imdb: "tt1", tvdb: "3" }, {}])).toBe("Imdb.tt1,Tmdb.2,Tvdb.3");
    expect(anyProviderIds([{}])).toBe("");
  });
});
