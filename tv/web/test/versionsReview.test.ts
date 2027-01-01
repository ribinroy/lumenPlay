/** Versions, the review's findings on the web: a delete says what it deletes, the right cut's chapters, two films of one name. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { App } from "../src/app";
import { filesNote } from "../src/deletePlan";
import { sameHome } from "../src/homeDiff";
import { deleteCopiesOf, resetDeletes, runDelete } from "../src/mediaDelete";
import type { MediaItem } from "../src/model";
import { expandFiles } from "../src/playableFiles";
import { findCopies, listEntry, rememberEntry, resetTitleFiles } from "../src/titleFiles";

const id = { deviceId: "d", product: "LumenPlay", version: "1", deviceName: "TV" };
const JF = { kind: "jellyfin" as const, baseUrl: "http://192.168.0.2:8096", token: "t", userId: "u", serverId: "j", serverName: "J", userName: "u" };
const PX = { kind: "plex" as const, baseUrl: "http://192.168.0.3:32400", token: "t", machineId: "p", serverName: "P", userName: "u" };
let sent: string[] = [];
function stub(routes: Record<string, unknown>): void {
  sent = [];
  vi.stubGlobal("fetch", (u: string, o?: { method?: string }) => {
    const url = new URL(u), method = o?.method ?? "GET";
    if (method !== "GET") { sent.push(`${method} ${url.pathname}`); return Promise.resolve(new Response(null, { status: 200 })); }
    const r = routes[url.pathname];
    return Promise.resolve(r === undefined ? new Response("", { status: 404 }) : new Response(JSON.stringify(r), { headers: { "Content-Type": "application/json" } }));
  });
}
function app(...servers: unknown[]): App {
  window.localStorage.setItem("lumenplay.servers.v1", JSON.stringify(servers));
  const root = document.createElement("div");
  document.body.appendChild(root);
  return new App(root, "");
}
beforeEach(() => { window.localStorage.clear(); resetTitleFiles(); resetDeletes(); });
afterEach(() => vi.unstubAllGlobals());

const media = (mid: number, h: string, size: number) => ({ id: mid, duration: 7_200_000, videoResolution: h, container: "mkv", Part: [{ id: mid * 10, key: `/library/parts/${mid}/f.mkv`, size }] });
const prefs = { MediaContainer: { Setting: [{ id: "allowMediaDeletion", value: true }] } };
const plexMovie = (...Media: unknown[]) => ({ MediaContainer: { Metadata: [{ ratingKey: "7", type: "movie", title: "Harbour Tale", year: 2021, Guid: [{ id: "imdb://tt0000099" }], Media }] } });
/** A card as an older build (or Home before the second file came) kept it: one file, its size known. */
const stale: MediaItem = { key: "plex:p:7", kind: "plex", serverId: "p", serverName: "P", id: "7", type: "movie", title: "Harbour Tale", year: 2021, providerIds: { imdb: "tt0000099" }, media: { id: "71", resolution: "4K", container: "mkv", sizeBytes: 38_000_000_000 } };

describe("delete says what it deletes", () => {
  it("a stale card: the title is read afresh, all its files are named", async () => {
    stub({ "/:/prefs": prefs, "/library/metadata/7": plexMovie(media(71, "4k", 38_000_000_000), media(72, "1080", 9_000_000_000)) });
    const copies = await deleteCopiesOf(app(PX), stale);
    expect(copies[0].reason).toBeUndefined();
    expect(filesNote(copies.map((c) => c.item))).toBe("All 2 of its files go: 4K, 1080p.");
  });
  it("its server can't be asked: no delete is offered, and none is sent", async () => {
    stub({ "/:/prefs": prefs });
    const a = app(PX);
    const copies = await deleteCopiesOf(a, stale);
    expect(copies[0].reason).toBe("unread");
    expect((await runDelete(a, copies, [stale.key])).map((r) => r.ok)).toEqual([false]);
    expect(sent).toEqual([]);
  });
  it("a show and a season are asked for too", async () => {
    stub({ "/:/prefs": prefs, "/library/metadata/8": { MediaContainer: { Metadata: [{ ratingKey: "8", type: "show", title: "Lantern Row" }] } } });
    const a = app(PX), show: MediaItem = { ...stale, key: "plex:p:8", id: "8", type: "show", title: "Lantern Row", media: undefined };
    expect((await deleteCopiesOf(a, show))[0].reason).toBeUndefined();
    expect((await deleteCopiesOf(a, { ...show, key: "plex:p:9", id: "9" }))[0].reason).toBe("unread");
  });
  it("Home takes a card whose files changed", () => {
    const row = (it: MediaItem) => [{ id: "r", title: "R", items: [it] }] as never;
    const f = (i: string) => ({ media: { id: i } });
    expect(sameHome(row(stale), row({ ...stale }))).toBe(true);
    expect(sameHome(row(stale), row({ ...stale, files: [f("71"), f("72")] as never }))).toBe(false);
  });
});

it("chapters are the item's own file's, also when the server lists another file first", async () => {
  const src = (Id: string, ms: number) => ({ Id, Name: Id, Container: "mkv", RunTimeTicks: ms * 10_000, MediaStreams: [{ Type: "Video", Index: 0, Codec: "h264", Width: 1920, Height: 1080 }] });
  const o = (Id: string, sources: unknown[], name: string) => ({ Id, Type: "Movie", Name: "Harbour Tale", RunTimeTicks: 72_000_000_000, MediaSources: sources, Chapters: [{ Name: name, StartPositionTicks: 0 }, { Name: "End", StartPositionTicks: 6_000_000_000 }] });
  const k = src("k", 8_100_000), a = src("a", 7_200_000);
  stub({ "/Users/u/Items/a": o("a", [k, a], "Own"), "/Users/u/Items/k": o("k", [k], "4K cut") });
  const api = new JellyfinApi(JF, id);
  const all = expandFiles([(await api.item("a"))!]);
  const first = async (s: string) => (await api.playbackExtras(all.filter((e) => e.mediaSourceId === s)[0])).chapters.map((c) => c.title)[0];
  expect([await first("a"), await first("k")]).toEqual(["Own", "4K cut"]);
});

it("two films of one name and year on one server aren't versions of each other", async () => {
  const m = (Id: string, min: number, ProviderIds: object) => ({ Id, Type: "Movie", Name: "Harbour Tale", ProductionYear: 2021, RunTimeTicks: min * 600_000_000, ProviderIds });
  stub({ "/Users/u/Items": { Items: [m("a", 120, {}), m("b", 90, {}), m("c", 120, { Tmdb: "5" }), m("d", 121, {})], TotalRecordCount: 4 } });
  const mine: MediaItem = { key: "jellyfin:j:a", kind: "jellyfin", serverId: "j", serverName: "J", id: "a", type: "movie", title: "Harbour Tale", year: 2021, durationMs: 7_200_000, providerIds: {} };
  expect((await findCopies(app(JF), mine)).map((x) => x.id).filter((x) => x !== "a")).toEqual(["d"]);
});

it("an episode in progress picked in the player's list goes on in the entry it was started in", () => {
  const a = app(JF);
  const ep = (id: string, resolution: string, more: object = {}): MediaItem => ({ key: `jellyfin:j:${id}`, kind: "jellyfin", serverId: "j", serverName: "J", id, type: "episode", title: "Part 2", seriesTitle: "Lantern Row", season: 1, episode: 2, providerIds: {}, media: { id, resolution }, ...more });
  const hd = ep("hd", "1080p"), uhd = ep("uhd", "4K");
  expect(listEntry(a, hd, [hd, uhd]).id).toBe("uhd"); // not started: the best one
  const going = { ...hd, positionMs: 60_000, lastPlayedAt: 5 };
  expect(listEntry(a, going, [going, uhd])).toMatchObject({ id: "hd", positionMs: 60_000 });
  rememberEntry(a, [hd, uhd], uhd); // also over a choice made for the show meanwhile
  expect(listEntry(a, going, [going, uhd])).toMatchObject({ id: "hd", positionMs: 60_000 });
  expect(listEntry(a, hd, undefined)).toBe(hd);
});
