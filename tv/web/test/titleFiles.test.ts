/** Every file of a title on the web (the pure rules: spec/cases/playable-files.json): what the servers answer, which file plays, Details. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import { App } from "../src/app";
import type { MediaItem } from "../src/model";
import { expandFiles } from "../src/playableFiles";
import { P, withPref } from "../src/prefs";
import { demoTitle } from "../src/router";
import { detailsScreen } from "../src/screens/details";
import { cardCopy, findCopies, nextEpisodeFile, ownFile, pickEntry, rememberEntry, resetTitleFiles } from "../src/titleFiles";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));
const id = { deviceId: "d", product: "LumenPlay", version: "1", deviceName: "TV" };
const JF = { kind: "jellyfin" as const, baseUrl: "http://192.168.0.2:8096", token: "t", userId: "u", serverId: "j", serverName: "J", userName: "u" };
const PX = { kind: "plex" as const, baseUrl: "http://192.168.0.3:32400", token: "t", machineId: "p", serverName: "P", userName: "u" };
let calls: URL[] = [];
function stub(routes: Record<string, unknown>): void {
  calls = [];
  vi.stubGlobal("fetch", (u: string) => {
    const url = new URL(u);
    calls.push(url);
    const o = routes[url.pathname];
    return Promise.resolve(o === undefined ? new Response("", { status: 404 }) : new Response(JSON.stringify(o), { headers: { "Content-Type": "application/json" } }));
  });
}
beforeEach(() => { window.localStorage.clear(); resetTitleFiles(); });
afterEach(() => vi.unstubAllGlobals());

const source = (Id: string, Name: string, h: number, ms: number) => ({ Id, Name, Container: "mkv", RunTimeTicks: ms * 10_000, MediaStreams: [{ Type: "Video", Index: 0, Codec: "h264", Width: h * 16 / 9, Height: h }] });
const movie = (Id: string, sources: unknown[], more: object = {}) => ({ Id, Type: "Movie", Name: "Harbour Tale", ProductionYear: 2021, ProviderIds: { Imdb: "tt0000099" }, RunTimeTicks: 72_000_000_000, MediaSources: sources, ...more });
const list = (...Items: unknown[]) => ({ Items, TotalRecordCount: Items.length });
const plexMovie = { MediaContainer: { Metadata: [{
  ratingKey: "7", type: "movie", title: "Harbour Tale", year: 2021, duration: 7_200_000, Guid: [{ id: "imdb://tt0000099" }],
  Chapter: [{ index: 1, startTimeOffset: 0, endTimeOffset: 600_000, tag: "One" }, { index: 2, startTimeOffset: 600_000, endTimeOffset: 7_200_000, tag: "Two" }],
  Media: [
    { id: 71, duration: 7_200_000, bitrate: 40_000, height: 2160, videoResolution: "4k", container: "mkv", Part: [{ id: 711, key: "/library/parts/711/a.mkv", size: 1000, indexes: "sd" }] },
    { id: 72, duration: 8_100_000, bitrate: 9000, height: 1080, videoResolution: "1080", container: "avi", Part: [{ id: 721, key: "/library/parts/721/cd1.avi", size: 300 }, { id: 722, key: "/library/parts/722/cd2.avi", size: 400 }] },
  ],
}] } };

describe("what the servers answer", () => {
  it("Plex: each Media is a version (its Parts are not), played and converted by its index", async () => {
    stub({ "/library/metadata/7": plexMovie });
    const api = new PlexApi(PX, id);
    const all = expandFiles([(await api.item("7"))!]);
    expect(all.map((e) => [e.fileId, e.partKey, e.mediaIndex, e.media?.sizeBytes])).toEqual([["71", "/library/parts/711/a.mkv", 0, 1000], ["72", "/library/parts/721/cd1.avi", 1, 700]]);
    const q = new URL(api.hlsUrl(all[1], "s")).searchParams;
    expect([q.get("mediaIndex"), q.get("partIndex")]).toEqual(["1", "0"]);
    expect((await api.playbackExtras(all[0])).chapters).toHaveLength(2);
    const other = await api.playbackExtras(all[1]); // 15 minutes longer: neither the chapters nor the previews are its own
    expect([other.chapters.length, other.trickplay]).toEqual([0, null]);
  });

  it("Jellyfin: another file's chapters come from its own entry", async () => {
    const sources = [source("a", "2160p", 2160, 7_200_000), source("b", "Cut", 1080, 8_100_000)];
    stub({
      "/Users/u/Items/a": movie("a", sources, { Chapters: [{ Name: "First", StartPositionTicks: 0 }, { Name: "End", StartPositionTicks: 6_000_000_000 }] }),
      "/Users/u/Items/b": movie("b", [sources[1]], { Chapters: [{ Name: "Cut", StartPositionTicks: 0 }, { Name: "End", StartPositionTicks: 6_000_000_000 }] }),
    });
    const api = new JellyfinApi(JF, id);
    const all = expandFiles([(await api.item("a"))!]);
    expect(all.map((e) => e.mediaSourceId)).toEqual(["a", "b"]);
    expect((await api.playbackExtras(all[0])).chapters.map((c) => c.title)).toEqual(["First", "End"]);
    expect((await api.playbackExtras(all[1])).chapters.map((c) => c.title)).toEqual(["Cut", "End"]);
  });
});

describe("with signed-in servers", () => {
  function app(): App {
    window.localStorage.setItem("lumenplay.servers.v1", JSON.stringify([PX, JF]));
    const root = document.createElement("div");
    document.body.appendChild(root);
    return new App(root, "");
  }
  const ep = (Id: string, show: string, n: number, h: number) => ({ Id, Type: "Episode", Name: `Part ${n}`, SeriesId: show, SeriesName: "Lantern Row", SeasonId: `${show}-1`, ParentIndexNumber: 1, IndexNumber: n, MediaSources: [source(Id, `Lantern Row S01E0${n}`, h, 60_000)] });

  it("finds a movie's other entry on the same server, and on the other one", async () => {
    stub({ "/Users/u/Items": list(movie("a", [source("a", "a", 1080, 1)]), movie("b", [source("b", "b", 720, 1)]), { ...movie("x", []), ProviderIds: { Imdb: "tt0000001" } }), "/library/all": plexMovie, "/library/sections": { MediaContainer: { Directory: [] } } });
    const a = app();
    const mine: MediaItem = { key: "jellyfin:j:a", kind: "jellyfin", serverId: "j", serverName: "J", id: "a", type: "movie", title: "Harbour Tale", year: 2021, providerIds: { imdb: "tt0000099" } };
    const got = await findCopies(a, mine);
    expect(got.filter((x) => x.kind === "jellyfin").map((x) => x.id)).toEqual(["a", "b"]);
  });

  it("the next episode follows what was picked for the show, across its copies", async () => {
    stub({
      "/Shows/s1/Episodes": list(ep("e1", "s1", 1, 1080), ep("e1b", "s1", 1, 720), ep("e2", "s1", 2, 1080)),
      "/Shows/s2/Episodes": list(ep("f1", "s2", 1, 2160), ep("f2", "s2", 2, 2160)),
      "/Users/u/Items/s1": { Id: "s1", Type: "Series", Name: "Lantern Row", ProductionYear: 2020, ProviderIds: { Imdb: "tt0000005" } },
      "/Users/u/Items": list({ Id: "s1", Type: "Series", Name: "Lantern Row", ProviderIds: { Imdb: "tt0000005" } }, { Id: "s2", Type: "Series", Name: "Lantern Row", ProviderIds: { Imdb: "tt0000005" } }),
    });
    const a = app(), api = new JellyfinApi(JF, id);
    const [e1, e1b] = await api.shelfEpisodes({ id: "e1", seriesId: "s1", seasonId: "s1-1", episode: 1, season: 1, type: "episode" } as MediaItem);
    expect((await nextEpisodeFile(a, api, e1))!.id).toBe("f2"); // nothing picked: the best, the 4K copy's
    rememberEntry(a, [e1, e1b], e1);
    expect((await nextEpisodeFile(a, api, e1))!.id).toBe("e2"); // 1080p was picked
  });

  it("Settings → Same title on both servers: that server's best file, unless the user picked one", () => {
    const a = app();
    const plex: MediaItem = { key: "plex:p:7", kind: "plex", serverId: "p", serverName: "P", id: "7", type: "movie", title: "Harbour Tale", year: 2021, providerIds: { imdb: "tt0000099" }, media: { id: "71", resolution: "4K" } };
    const jf: MediaItem = { ...plex, key: "jellyfin:j:a", kind: "jellyfin", serverId: "j", id: "a", media: { id: "a", resolution: "1080p" } };
    const both = [plex, jf];
    expect(pickEntry(a, both)).toBe(0);
    a.store.setSettings(withPref(a.store.settings(), P.PREFERRED_SOURCE, "jellyfin"));
    expect(pickEntry(a, both)).toBe(1);
    expect(cardCopy(a, { ...plex, versions: both }).key).toBe(jf.key); // Play on a card too
    rememberEntry(a, both, plex);
    expect(pickEntry(a, both)).toBe(0);
  });
});

describe("the demo's Details", () => {
  function open(item: MediaItem): { app: App; root: HTMLElement } {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset({ el: document.createElement("div"), action: () => false });
    app.push(detailsScreen(app, item));
    return { app, root };
  }
  const keys = (app: App, ...k: string[]) => k.forEach((x) => app.top!.action(x as never, false));
  const label = (r: HTMLElement) => r.querySelector(".det-label")?.textContent;

  it("a movie's files: picking one keeps the page and is what plays", async () => {
    const m = demoTitle("jellyfin", "jm0")!;
    const { app, root } = open(m);
    await tick();
    expect(label(root)).toBe("VERSION · 3 AVAILABLE");
    keys(app, "down", "right", "right", "right", "ok");
    expect(root.querySelectorAll(".vchip")[2].classList.contains("selected")).toBe(true);
    expect(ownFile(app, m).fileId).toBe("v3");
    app.pop();
  });

  it("a show: the row names the episode, cards say how many, and a choice carries over", async () => {
    const { app, root } = open(demoTitle("plex", "ps0")!);
    await tick(5);
    expect(label(root)).toBe("VERSION · S1 · E1 · 1 FILE");
    expect(root.querySelectorAll(".vchip.only")).toHaveLength(1);
    keys(app, "down", "right", "ok");
    await tick(5);
    const cards = Array.prototype.slice.call(root.querySelectorAll('[data-row="episodes"]')) as HTMLElement[];
    expect(cards.map((c) => /2 versions/.test(c.textContent!))).toEqual([false, true, false, true, false, true, false, true]);
    keys(app, "down", "right");
    expect(label(root)).toBe("VERSION · S2 · E2 · 2 AVAILABLE");
    // up past the season tabs: the row still stands for that episode; its 720p
    keys(app, "up", "up", "left", "left", "right", "ok");
    expect(label(root)).toBe("VERSION · S2 · E2 · 2 AVAILABLE");
    expect(root.querySelectorAll(".vchip")[1].classList.contains("selected")).toBe(true);
    keys(app, "down", "down", "right", "right");
    expect(label(root)).toBe("VERSION · S2 · E4 · 2 AVAILABLE");
    expect(root.querySelectorAll(".vchip")[1].classList.contains("selected")).toBe(true); // the show follows
    app.pop();
  });
});
