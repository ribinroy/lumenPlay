import { describe, expect, it } from "vitest";
import { parsePersons, parseViews } from "../src/api/jellyfin";
import { parsePlexGenres, parseSearchHubs, parseSections } from "../src/api/plex";
import {
  ago, comparator, countLabel, filterGenre, gridMove, gridSpec, gridSub, LibraryPager, listStream, mergeGenres, mergeTitles,
  normalizeTitle, stableSort, type Stream,
} from "../src/browse";
import { demoBrowse, demoLibraries } from "../src/demoBrowse";
import type { MediaItem } from "../src/model";

const item = (o: Partial<MediaItem>): MediaItem => ({ key: o.id ?? "k", kind: "plex", serverId: "s", serverName: "S", id: "1", type: "movie", title: "T", providerIds: {}, ...o });

describe("sorts (core BrowseSort)", () => {
  it("drops leading articles for the title key", () => {
    expect(normalizeTitle("The Matrix")).toBe("matrix");
    expect(normalizeTitle("A Quiet Place")).toBe("quiet place");
    expect(normalizeTitle("An")).toBe("an");
  });
  it("orders each sort like the servers, ties by title, missing values last", () => {
    const a = item({ id: "a", key: "a", title: "Zeta", addedAt: 3, releaseDate: "2020-01-01", score: 7, lastPlayedAt: 10 });
    const b = item({ id: "b", key: "b", title: "The Alpha", addedAt: 5, year: 2024, score: 8.5 });
    const c = item({ id: "c", key: "c", title: "Beta", addedAt: 5, releaseDate: "2024-06-01" });
    const ids = (s: Parameters<typeof comparator>[0]) => stableSort([a, b, c], comparator(s)).map((i) => i.id).join("");
    expect(ids("added")).toBe("bca"); // 5 (Alpha < Beta), then 3
    expect(ids("title")).toBe("bca"); // alpha, beta, zeta
    expect(ids("year")).toBe("cba"); // 2024-06-01 > "2024" > 2020-01-01
    expect(ids("rating")).toBe("bac"); // 8.5, 7, none
    expect(ids("lastPlayed")).toBe("abc"); // only a was played; the rest by title
  });
});

describe("genres", () => {
  it("merges case-insensitively and sorts A–Z", () => {
    expect(mergeGenres([["Drama", "sci-fi"], ["drama", "Action", " "]])).toEqual(["Action", "Drama", "sci-fi"]);
  });
  it("filters by genre name, case-insensitive", () => {
    const l = [item({ id: "1", genres: ["Drama"] }), item({ id: "2", genres: ["Comedy"] }), item({ id: "3" })];
    expect(filterGenre(l, "drama").map((i) => i.id)).toEqual(["1"]);
    expect(filterGenre(l, null)).toHaveLength(3);
  });
});

describe("merge across servers", () => {
  it("one title per provider id, the first copy leads, versions keep every copy", () => {
    const p = item({ key: "plex:1", kind: "plex", providerIds: { imdb: "tt1" }, title: "Dune" });
    const j = item({ key: "jf:1", kind: "jellyfin", serverId: "j", providerIds: { imdb: "tt1", tmdb: "9" }, title: "Dune" });
    const out = mergeTitles([p, j]);
    expect(out).toHaveLength(1);
    expect(out[0].key).toBe("plex:1");
    expect(out[0].alsoOn).toEqual(["jellyfin"]);
    expect((out[0].versions ?? []).map((v) => v.key)).toEqual(["plex:1", "jf:1"]);
  });
  it("pairs title + year only across different servers without ids", () => {
    const a = item({ key: "a", kind: "plex", title: "Paper Moon", year: 1973 });
    const b = item({ key: "b", kind: "jellyfin", serverId: "j", title: "Paper Moon!", year: 1973 });
    const c = item({ key: "c", kind: "plex", title: "Paper Moon", year: 1973 });
    expect(mergeTitles([a, b, c]).map((t) => t.key)).toEqual(["a", "c"]);
  });
});

describe("LibraryPager (k-way merge of server-sorted pages)", () => {
  const page = (id: string, items: MediaItem[], calls: number[] = []): Stream => ({
    id, fetch: (start, size) => { calls.push(start); return Promise.resolve({ items: items.slice(start, start + size), total: items.length }); },
  });
  it("merges two sorted streams in order and de-duplicates by id", async () => {
    const p1 = [item({ key: "p:a", title: "A", providerIds: { imdb: "tt1" } }), item({ key: "p:c", title: "C" }), item({ key: "p:e", title: "E" })];
    const p2 = [item({ key: "j:a", kind: "jellyfin", serverId: "j", title: "A", providerIds: { imdb: "tt1" } }), item({ key: "j:b", kind: "jellyfin", serverId: "j", title: "B" }), item({ key: "j:d", kind: "jellyfin", serverId: "j", title: "D" })];
    const pager = new LibraryPager([page("p", p1), page("j", p2)], comparator("title"), 2);
    const first = await pager.loadMore(3);
    expect(first.map((t) => t.title)).toEqual(["A", "B", "C"]);
    expect(first[0].alsoOn).toEqual(["jellyfin"]);
    expect(pager.exhausted).toBe(false);
    const all = await pager.loadMore(10);
    expect(all.map((t) => t.title)).toEqual(["A", "B", "C", "D", "E"]);
    expect(pager.exhausted).toBe(true);
  });
  it("a page that dropped rows (collections) still advances by the rows the server sent", async () => {
    const rows = ["A", "X-Men Collection", "B", "C", "D"].map((t, i) => item({ key: `k${i}`, title: t, type: t.includes("Collection") ? "collection" : "movie" }));
    const calls: number[] = [];
    const s: Stream = { id: "p", fetch: (start, size) => {
      calls.push(start);
      const raw = rows.slice(start, start + size);
      return Promise.resolve({ items: raw.filter((i) => i.type !== "collection"), total: rows.length, scanned: raw.length });
    } };
    const pager = new LibraryPager([s], comparator("title"), 2);
    const all = await pager.loadMore(10);
    expect(all.map((t) => t.title)).toEqual(["A", "B", "C", "D"]);
    expect(calls).toEqual([0, 2, 4]);
    expect(pager.exhausted).toBe(true);
  });
  it("an item bridging two loaded titles folds the later one into the earlier", async () => {
    const p = [item({ key: "p:dune", id: "p-dune", title: "Dune", addedAt: 900, providerIds: { tmdb: "438631" } })];
    const j = [
      item({ key: "j:dune", id: "j-dune", kind: "jellyfin", serverId: "j", title: "Dune", addedAt: 800, providerIds: { imdb: "tt1160419" } }),
      item({ key: "j:heat", id: "j-heat", kind: "jellyfin", serverId: "j", title: "Heat", addedAt: 100 }),
    ];
    const q = [item({ key: "q:dune", id: "q-dune", serverId: "q", title: "Dune", addedAt: 500, providerIds: { imdb: "tt1160419", tmdb: "438631" } })];
    const pager = new LibraryPager([page("p", p), page("j", j), page("q", q)], comparator("added"), 1);
    expect((await pager.loadMore(2)).map((t) => t.id)).toEqual(["p-dune", "j-dune"]);
    const all = await pager.loadMore(10);
    expect(all.map((t) => t.id)).toEqual(["p-dune", "j-heat"]);
    expect(all[0].versions?.map((v) => v.id)).toEqual(["p-dune", "j-dune", "q-dune"]);
    pager.update("j:dune", (v) => ({ ...v, played: true }));
    expect(pager.titles.map((t) => t.id)).toEqual(["p-dune", "j-heat"]);
  });
  it("fetches a stream's next page only when its buffer runs dry", async () => {
    const calls: number[] = [];
    const items = Array.from({ length: 10 }, (_, i) => item({ key: `k${i}`, title: `T${i}` }));
    const pager = new LibraryPager([page("p", items, calls)], comparator("title"), 4);
    await pager.loadMore(4);
    expect(calls).toEqual([0]);
    await pager.loadMore(5);
    expect(calls).toEqual([0, 4, 8]);
  });
  it("a failing stream stops the round (order kept) and is dropped after 3 failures", async () => {
    const ok = listStream("ok", [item({ key: "a", title: "A" }), item({ key: "b", title: "B" })]);
    const bad: Stream = { id: "bad", fetch: () => Promise.reject(new Error("down")) };
    const pager = new LibraryPager([ok, bad], comparator("title"));
    expect(await pager.loadMore(5)).toHaveLength(0);
    await pager.loadMore(5);
    const list = await pager.loadMore(5);
    expect(list.map((t) => t.title)).toEqual(["A", "B"]);
    expect(pager.failedStreams).toEqual(["bad"]);
    expect(pager.exhausted).toBe(true);
  });
});

describe("grid (BrowseScreen)", () => {
  it("columns per card size, as on Android", () => {
    expect(gridSpec(1).cols).toBe(7);
    expect(gridSpec(1, true).cols).toBe(4); // Display → Card artwork = Landscape: 190 × 107 thumbs (Android)
    expect(gridSpec(1, true).cellH).toBe(107);
    expect(gridSpec(1.2).cols).toBe(6);
    expect(gridSpec(1.2).gapX).toBeCloseTo(27.36, 2);
    expect(gridSpec(1.2).anchor).toBeCloseTo(25.12, 2);
  });
  it("moves: walls, Up to the chips, Down onto a partial last row", () => {
    expect(gridMove(0, "left", 6, 14)).toBeNull();
    expect(gridMove(5, "right", 6, 14)).toBeNull();
    expect(gridMove(2, "up", 6, 14)).toBe("chips");
    expect(gridMove(8, "up", 6, 14)).toBe(2);
    expect(gridMove(10, "down", 6, 14)).toBe(13); // row 2 has only 12, 13
    expect(gridMove(13, "down", 6, 14)).toBeNull();
    expect(gridMove(13, "right", 6, 14)).toBeNull();
  });
  it("labels: count, sort-aware second line, ago", () => {
    expect(countLabel(18, true, null, "films")).toBe("18 films");
    expect(countLabel(54, false, "Action", "films")).toBe("54+ Action films");
    expect(countLabel(1, true, null, "shows")).toBe("1 show");
    expect(countLabel(0, true, null, "films")).toBeNull();
    expect(gridSub(item({ year: 2021 }), "added")).toBe("2021");
    expect(gridSub(item({ type: "show", unwatched: 5, year: 2020 }), "added")).toBe("5 unwatched");
    expect(gridSub(item({ score: 8.14 }), "rating")).toBe("★ 8.1");
    expect(gridSub(item({ lastPlayedAt: 0 }), "lastPlayed", 3 * 86_400_000)).toBe("Played 3d ago");
    expect(ago(400 * 86_400_000)).toBe("13mo ago");
  });
  it("demo libraries browse like DemoSource (genre filter + sort)", async () => {
    const [plexMovies] = demoLibraries();
    const page = await demoBrowse(plexMovies, "year", "Drama", 0, 3);
    expect(page.items.every((i) => (i.genres ?? []).indexOf("Drama") >= 0)).toBe(true);
    expect(page.items[0].title).toBe("The Quiet Meridian");
  });
});

describe("server parsers", () => {
  it("Plex sections, genres and search hubs", () => {
    const cfg = { baseUrl: "http://p", token: "t", machineId: "m", serverName: "Home" };
    expect(parseSections({ MediaContainer: { Directory: [{ key: "1", title: "Films", type: "movie" }, { key: "2", title: "TV", type: "show" }, { key: "3", title: "Music", type: "artist" }] } }, cfg).map((l) => l.type))
      .toEqual(["movies", "shows", "other"]);
    expect(parsePlexGenres({ MediaContainer: { Directory: [{ title: "Drama", key: "12" }, { title: "Comedy", fastKey: "/library/sections/1/all?genre=34" }, { title: "Bad", key: "/x" }] } }))
      .toEqual({ Drama: "12", Comedy: "34" });
    const hits = parseSearchHubs({ MediaContainer: { Hub: [
      { type: "movie", Metadata: [{ ratingKey: "5", type: "movie", title: "Dune", year: 2021, audienceRating: 8.2, originallyAvailableAt: "2021-10-22" }] },
      { type: "actor", Directory: [{ id: "77", tag: "Zendaya", librarySectionID: 1, thumb: "https://img/z.jpg" }, { id: "x", tag: "Nope" }] },
      { type: "album", Metadata: [{ ratingKey: "9", type: "album" }] },
    ] } }, cfg);
    expect(hits.items.map((i) => [i.title, i.score, i.releaseDate])).toEqual([["Dune", 8.2, "2021-10-22"]]);
    expect(hits.people).toEqual([{ kind: "plex", serverId: "m", id: "77", name: "Zendaya", photo: "https://img/z.jpg", sectionId: "1", role: "actor" }]);
  });
  it("Jellyfin views and persons", () => {
    const cfg = { kind: "jellyfin" as const, baseUrl: "http://j", serverId: "s", serverName: "Media" };
    expect(parseViews({ Items: [{ Id: "a", Name: "Movies", CollectionType: "movies" }, { Id: "b", Name: "Shows", CollectionType: "tvshows" }, { Id: "c", Name: "Mixed" }] }, cfg).map((l) => l.type))
      .toEqual(["movies", "shows", "other"]);
    const p = parsePersons({ Items: [{ Id: "p1", Name: "Mara", ImageTags: { Primary: "tag" } }, { Id: "p2", Name: "Theo" }] }, cfg);
    expect(p[0].photo).toBe("http://j/Items/p1/Images/Primary?maxHeight=240&tag=tag&quality=90");
    expect(p[1].photo).toBeUndefined();
  });
});
