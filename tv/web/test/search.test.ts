import { describe, expect, it } from "vitest";
import { demoSearchSources, javaHashMapOrder } from "../src/demoBrowse";
import type { MediaItem } from "../src/model";
import {
  addRecent, filmography, filmographyAll, groupResults, mergePeople, normalize, rank, rankOf, searchAll, serverLabel,
  type PersonRef, type SearchSource,
} from "../src/search";

const item = (o: Partial<MediaItem>): MediaItem => ({ key: o.id ?? "k", kind: "plex", serverId: "p", serverName: "S", id: "1", type: "movie", title: "T", providerIds: {}, ...o });
const ref = (o: Partial<PersonRef>): PersonRef => ({ kind: "plex", serverId: "p", id: "1", name: "N", ...o });

describe("search text (core SearchText)", () => {
  it("normalises accents, case and punctuation", () => {
    expect(normalize("Amélie (2001)!")).toBe("amelie 2001");
    expect(normalize("  WALL·E ")).toBe("wall e");
  });
  it("ranks exact < prefix < word start < contains < other", () => {
    expect(rank("Dune", "dune")).toBe(0);
    expect(rank("Dune: Part Two", "dune")).toBe(1);
    expect(rank("The Glass Orchard", "glass")).toBe(2);
    expect(rank("Small Mercies", "ma")).toBe(3);
    expect(rank("Arrival", "zz")).toBe(4);
    expect(rank("Arrival", " ")).toBe(4);
  });
  it("an episode ranks by its own title or its show's", () => {
    expect(rankOf(item({ type: "episode", title: "Pilot", seriesTitle: "Glasswater Bay" }), "glass")).toBe(1);
  });
});

describe("grouping (SearchResultsBuilder)", () => {
  it("groups by type, ranks first, interleaves servers within a rank, merges copies", () => {
    const plex = { items: [
      item({ id: "p1", key: "p1", title: "Glass Onion", providerIds: { imdb: "tt1" } }),
      item({ id: "p2", key: "p2", title: "Looking Glass" }),
      item({ id: "p3", key: "p3", type: "show", title: "Glasswater Bay" }),
    ], people: [] };
    const jf = { items: [
      item({ id: "j1", key: "j1", kind: "jellyfin", serverId: "j", title: "Glass Onion", providerIds: { imdb: "tt1" } }),
      item({ id: "j2", key: "j2", kind: "jellyfin", serverId: "j", title: "Glass" }),
      item({ id: "j3", key: "j3", kind: "jellyfin", serverId: "j", type: "episode", title: "Glass Houses", seriesTitle: "Lanternfall" }),
    ], people: [] };
    const g = groupResults("glass", [plex, jf]);
    expect(g.movies.map((m) => m.key)).toEqual(["j2", "p1", "p2"]); // exact, prefix (merged), word start
    expect(g.movies[1].alsoOn).toEqual(["jellyfin"]);
    expect(g.shows.map((m) => m.key)).toEqual(["p3"]);
    expect(g.episodes.map((m) => m.key)).toEqual(["j3"]);
  });
  it("people: one per normalised name across servers, the face is the first ref with a photo", () => {
    const people = mergePeople("mara", [
      [ref({ id: "1", name: "Mara Ellison" }), ref({ id: "2", name: "Tamara Lin" })],
      [ref({ kind: "jellyfin", serverId: "j", id: "9", name: "Mara Ellison", photo: "x.jpg" })],
    ]);
    expect(people.map((p) => p.name)).toEqual(["Mara Ellison", "Tamara Lin"]);
    expect(people[0].refs.map((r) => r.kind)).toEqual(["jellyfin", "plex"]);
    expect(people[0].key).toBe("person:mara ellison");
  });
  it("filmography: newest first, merged, movies and shows apart", () => {
    const p = { key: "person:x", name: "X", refs: [ref({})] };
    const g = filmography(p, [
      [item({ id: "a", key: "a", title: "Old", year: 2001 }), item({ id: "s", key: "s", type: "show", title: "Show", releaseDate: "2020-02-01" })],
      [item({ id: "b", key: "b", kind: "jellyfin", serverId: "j", title: "New", releaseDate: "2024-01-01" })],
    ]);
    expect(g.movies.map((m) => m.title)).toEqual(["New", "Old"]);
    expect(g.shows.map((m) => m.title)).toEqual(["Show"]);
  });
  it("labels and recents", () => {
    expect(serverLabel(["plex", "jellyfin", "plex"])).toBe("Plex + Jellyfin");
    expect(addRecent(["dune", "Arrival"], "arrival ")).toEqual(["arrival", "dune"]);
    expect(addRecent(["a", "b", "c"], "d", 3)).toEqual(["d", "a", "b"]);
  });
});

describe("running the servers", () => {
  it("a failing server never blocks the others and is counted", async () => {
    const ok: SearchSource = { search: () => Promise.resolve({ items: [item({ title: "Glass" })], people: [] }), personTitles: () => Promise.resolve([]), owns: () => false };
    const down: SearchSource = { search: () => Promise.reject(new Error("x")), personTitles: () => Promise.resolve([]), owns: () => false };
    const g = await searchAll([ok, down], " glass ");
    expect(g.query).toBe("glass");
    expect(g.movies).toHaveLength(1);
    expect(g.failed).toBe(1);
  });
  it("demo search answers like DemoSource (titles, episodes, people on both servers)", async () => {
    const g = await searchAll(demoSearchSources(), "ma");
    expect(g.movies.map((m) => m.title)).toEqual(["A Map of Small Hours", "Wolves of Marrow Hill"]);
    expect(g.episodes.slice(0, 3).map((e) => `${e.seriesTitle} S${e.season}E${e.episode}`)).toEqual(["Quiet Frequencies S1E7", "Driftwood County S2E6", "Ridgeline S2E3"]);
    expect(g.people.map((p) => p.name)).toEqual(["Mara Ellison", "Mateo Brandt"]);
    const f = await filmographyAll(demoSearchSources(), g.people[0]);
    expect(f.movies[0].title).toBe("The Quiet Meridian");
  });
  it("java.util.HashMap iteration order (String keys)", () => {
    // "Aa" and "BB" share a hash code: insertion order within the bucket
    expect(javaHashMapOrder(["BB", "Aa", "c"])).toEqual([0, 1, 2]);
    expect(javaHashMapOrder(["c", "a", "b"])).toEqual([1, 2, 0]);
  });
});
