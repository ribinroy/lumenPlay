/**
 * The Movies / Shows filters as the servers are asked for them and as the grid shows them (the
 * rules: spec/cases/library-filters.json; Android LibraryFiltersHttpTest). fetch is stubbed.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import type { Library } from "../src/browse";
import { chipSheet } from "../src/ui/chipSheet";
import { filterSections, noFilters, pickFilter, type LibraryFilters } from "../src/libraryFilters";

const id = { product: "LumenPlay", version: "0", deviceName: "t", deviceId: "d" };
const plex = () => new PlexApi({ kind: "plex", baseUrl: "http://plex", token: "t", machineId: "m", serverName: "P", userName: "u" }, id);
const jf = (kind: "jellyfin" | "emby" = "jellyfin") => new JellyfinApi({ kind, baseUrl: "http://jf", token: "t", userId: "u", serverId: "s", serverName: "J", userName: "u" }, id);
const lib = (type: "movies" | "shows"): Library => ({ kind: "jellyfin", serverId: "s", serverName: "J", id: "lib", title: "L", type });

function stub(answer: (u: URL) => unknown): URL[] {
  const calls: URL[] = [];
  vi.stubGlobal("fetch", (url: string) => { const u = new URL(url); calls.push(u); return Promise.resolve(new Response(JSON.stringify(answer(u)), { status: 200 })); });
  return calls;
}
afterEach(() => vi.unstubAllGlobals());
const rows = (items: unknown[], total = items.length) => ({ Items: items, TotalRecordCount: total });
const more = (filters: LibraryFilters, letter: string | null = null) => ({ filters, letter });

describe("library filters on the wire", () => {
  it("Plex: its own filters and the library's rating labels, read once", async () => {
    const calls = stub((u) => /contentRating$/.test(u.pathname)
      ? { MediaContainer: { Directory: [{ title: "PG" }, { title: "R" }, { title: "de/12" }] } }
      : { MediaContainer: { totalSize: 1, Metadata: [{ ratingKey: "1", type: "movie", title: "A", year: 2014, contentRating: "PG" }] } });
    const api = plex(), f: LibraryFilters = { watch: "unwatched", uhd: true, hdr: true, decade: 2010, maxAge: 12 };
    expect((await api.browse("1", "added", null, 0, 50, "movies", more(f))).items.map((i) => i.id)).toEqual(["1"]);
    await api.browse("1", "added", null, 50, 50, "movies", more(f));
    const q = calls[calls.length - 1].searchParams;
    expect(["unwatched", "resolution", "hdr", "decade", "contentRating"].map((k) => q.get(k))).toEqual(["1", "4k", "1", "2010", "PG,de/12"]);
    expect(calls.filter((u) => /contentRating$/.test(u.pathname)).length).toBe(1);
  });

  it("no rating of the library fits the age: nothing, not everything", async () => {
    const calls = stub(() => ({ MediaContainer: { Directory: [{ title: "R" }] }, OfficialRatings: ["R"] }));
    expect((await plex().browse("1", "added", null, 0, 50, "movies", more({ maxAge: 6 }))).total).toBe(0);
    expect((await jf().browse(lib("movies"), "added", null, 0, 50, more({ maxAge: 6 }))).total).toBe(0);
    expect(calls.length).toBe(2);
  });

  it("Jellyfin: HDR films by their files, the page still counts what was read", async () => {
    const film = (i: string, range: string) => ({ Id: i, Type: "Movie", Name: i, MediaSources: [{ Id: i, MediaStreams: [{ Type: "Video", Width: 3840, Height: 2160, VideoRangeType: range }] }] });
    stub(() => rows([film("a", "HDR10"), film("b", "SDR")], 300));
    const p = await jf().browse(lib("movies"), "added", null, 0, 60, more({ hdr: true }));
    expect(p.items.map((i) => i.id)).toEqual(["a"]);
    expect([p.scanned, p.total]).toEqual([2, 300]);
  });

  it("Jellyfin: 4K shows by their 4K episodes; Emby can't say: none", async () => {
    const calls = stub((u) => (u.searchParams.get("IncludeItemTypes") === "Episode" ? rows([{ Id: "e1", SeriesId: "s2" }])
      : rows([{ Id: "s1", Type: "Series", Name: "One" }, { Id: "s2", Type: "Series", Name: "Two" }])));
    expect((await jf().browse(lib("shows"), "added", null, 0, 60, more({ uhd: true }))).items.map((i) => i.id)).toEqual(["s2"]);
    calls.length = 0;
    expect((await jf("emby").browse(lib("shows"), "added", null, 0, 60, more({ uhd: true }))).total).toBe(0);
    expect(calls.length).toBe(0);
  });

  it("a letter: the listing starts there and pages on from it, found once", async () => {
    const names = Array.from({ length: 300 }, (_, i) => String.fromCharCode(65 + Math.floor((i * 26) / 300)) + i);
    const calls = stub((u) => { const s = Number(u.searchParams.get("StartIndex")); return rows(names.slice(s, s + Number(u.searchParams.get("Limit"))).map((n) => ({ Id: n, Type: "Movie", Name: n })), 300); });
    const api = jf(), at = names.findIndex((n) => n[0] === "M");
    const p = await api.browse(lib("movies"), "title", null, 0, 50, more({}, "M"));
    expect([p.items[0].id, p.total]).toEqual([names[at], 300 - at]);
    calls.length = 0;
    expect((await api.browse(lib("movies"), "title", null, 50, 50, more({}, "M"))).items[0].id).toBe(names[at + 50]);
    expect(calls.length).toBe(1);
  });
});

describe("the Filter sheet", () => {
  it("keeps the focus on what was pressed, offers Clear once something is on, closes on Done", () => {
    let f: LibraryFilters = { watch: "unwatched" }, closed = 0;
    const host = document.createElement("div");
    document.body.appendChild(host);
    const s = chipSheet(host, {
      title: "Filter", sections: () => filterSections(f, 2026), pick: (x) => { f = pickFilter(f, x); return false; },
      clear: { on: () => !noFilters(f), run: () => { f = {}; } }, closed: () => { closed++; },
    });
    const focused = () => host.querySelector(".focused")?.textContent;
    const foot = () => Array.from(host.querySelectorAll(".csheet-foot .fchip")).map((e) => e.textContent);
    expect([focused(), foot()]).toEqual(["Unwatched", ["Clear", "Done"]]);
    s.action("ok"); // pressed again: off
    expect([focused(), foot(), noFilters(f)]).toEqual(["Unwatched", ["Done"], true]);
    s.action("ok");
    expect(f.watch).toBe("unwatched");
    s.action("back");
    expect(closed).toBe(1);
    host.remove();
  });
});
