/** Music: the queue, merging two servers, the player's choices, the Kids switch, the servers' calls, routes. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import { KIDS_KEY, memoryKids, useKids } from "../src/kidsState";
import { JellyfinMusic } from "../src/music/jellyfin";
import { MergedList, mergeInto, sameMusic } from "../src/music/merge";
import type { Album, Track } from "../src/music/model";
import { MusicPlayer } from "../src/music/player";
import { PlexMusic } from "../src/music/plex";
import * as Q from "../src/music/queue";
import type { MusicSource } from "../src/music/source";
import { installMusic, music, musicActive, musicBlocked } from "../src/music/store";
import { formatRoute, parseRoute, tabTitle } from "../src/routes";
import { musicScreen } from "../src/screens/music";

const track = (id: string, kind: "plex" | "jellyfin" = "plex"): Track => ({ type: "track", refs: [{ kind, serverId: "s", id }], title: id, artist: "A", album: "B", durationMs: 100_000 });
const album = (title: string, kind: "plex" | "jellyfin", o: Partial<Album> = {}): Album => ({ type: "album", refs: [{ kind, serverId: "s", id: title }], title, artist: "Night Ferry", ...o });
const names = (q: Q.Queue): string => q.entries.map((e) => e.track.title).join("");
const abcd = ["a", "b", "c", "d"].map((x) => track(x));
const flush = async (): Promise<void> => { for (let i = 0; i < 20; i++) await Promise.resolve(); };

describe("the queue", () => {
  it("shuffle keeps the playing song and goes back to the album's order", () => {
    const q = Q.load(Q.EMPTY, abcd, 2);
    const s = Q.setShuffle(q, true, () => 0);
    expect([Q.current(s)!.track.title, s.at, names(s).split("").sort().join("")]).toEqual(["c", 0, "abcd"]);
    const back = Q.setShuffle(s, false);
    expect([names(back), back.at]).toEqual(["abcd", 2]);
  });
  it("repeat: off ends, all starts over, one plays again but Next still moves on", () => {
    const end = Q.load(Q.EMPTY, abcd, 3);
    expect([Q.nextAt(end, true), Q.nextAt({ ...end, repeat: "all" }, true), Q.nextAt({ ...end, repeat: "one" }, true), Q.nextAt({ ...end, at: 1, repeat: "one" }, false)]).toEqual([null, 0, 3, 2]);
  });
  it("adds after the playing song or at the end, and removes any but the playing one", () => {
    let q = Q.insert(Q.insert(Q.load(Q.EMPTY, abcd, 1), [track("x")], true), [track("y")], false);
    expect(names(q)).toBe("abxcdy");
    q = Q.remove(Q.remove(q, 0), 0);
    expect([names(q), q.at]).toEqual(["bxcdy", 0]);
  });
});

describe("two servers", () => {
  it("merges only what clearly is the same", () => {
    const a = album("Don’t  Look", "plex", { year: 2020, tracks: 9 });
    expect(sameMusic(a, album("don't look", "jellyfin", { year: 2020 }))).toBe(true);
    expect(sameMusic(a, album("Don't Look", "jellyfin", { year: 2021 }))).toBe(false);
    expect(sameMusic(a, album("Don't Look", "jellyfin", { tracks: 14 }))).toBe(false);
    expect(sameMusic(a, album("Don't Look", "jellyfin", { artist: "" }))).toBe(false);
    expect(sameMusic(a, album("Don't Look (Deluxe)", "jellyfin"))).toBe(false);
    expect(sameMusic(a, album("Don't Look", "plex"))).toBe(false); // twice on one server = two albums
    expect(mergeInto<Album>([], [a, album("Don't Look", "jellyfin")])[0].refs.length).toBe(2);
  });
  it("a long list grows at its end only, and is complete in the end", async () => {
    const lib = (kind: "plex" | "jellyfin", all: string[]) => (start: number, size: number) =>
      Promise.resolve({ items: all.slice(start, start + size).map((t) => album(t, kind)), next: start + size < all.length ? start + size : null });
    const l = new MergedList<Album>([lib("plex", ["a", "b", "x", "z"]), lib("jellyfin", ["b", "c", "d", "e", "y"])], 2);
    let before: string[] = [];
    for (let i = 0; i < 12 && !l.done; i++) { await l.more(); const now = l.items.map((x) => x.title); expect(now.slice(0, before.length)).toEqual(before); before = now; }
    expect(before.join("")).toBe("abcdexyz");
    expect(l.items[1].refs.length).toBe(2);
  });
});

/** An <audio> that does what it is told. */
class FakeAudio {
  src = ""; volume = 1; muted = false; preload = ""; currentTime = 0; duration = 100; ended = false; paused = true;
  onerror: (() => void) | null = null; onended: (() => void) | null = null; onplaying: (() => void) | null = null; ontimeupdate: (() => void) | null = null;
  play(): Promise<void> { this.paused = false; if (this.onplaying) this.onplaying(); return Promise.resolve(); }
  pause(): void { this.paused = true; }
  load(): void { /* */ }
  removeAttribute(): void { this.src = ""; }
  addEventListener(): void { /* */ }
}

describe("the player", () => {
  let made: FakeAudio[] = [], log: string[] = [], blocked = false;
  const source = { kind: "plex", serverId: "s", name: "", stream: (t: Track, converted: boolean, fromMs: number) => Promise.resolve({ url: `${t.title}${converted ? `-mp3@${fromMs}` : ""}`, converted }),
    report: (e: string, t: Track) => { if (e !== "progress") log.push(`${e} ${t.title}`); } } as unknown as MusicSource;
  const make = (): MusicPlayer => new MusicPlayer({ audio: () => { const a = new FakeAudio(); made.push(a); return a as unknown as HTMLAudioElement; }, sources: () => [source], blocked: () => blocked, reports: () => true, ahead: true });
  const sounding = (): string => made.filter((a) => !a.paused).map((a) => a.src).join();
  beforeEach(() => { made = []; log = []; blocked = false; });

  it("plays on by itself, one song at a time, and tells the server each play", async () => {
    const p = make();
    p.play(abcd, 2); await flush();
    expect(sounding()).toBe("c");
    made[0].currentTime = 90; made[0].ontimeupdate!(); await flush();
    expect(made.map((a) => a.src)).toEqual(["c", "d"]); // fetched ahead, silent
    expect(sounding()).toBe("c");
    made[0].onended!(); await flush();
    expect(sounding()).toBe("d");
    made[1].onended!(); await flush();
    expect([sounding(), p.state, p.track!.title]).toEqual(["", "paused", "d"]);
    expect(log).toEqual(["start c", "stop c", "start d", "stop d"]);
  });
  it("a file the browser can't play is asked for converted; seeking that one asks again", async () => {
    const p = make();
    p.play(abcd, 0); await flush();
    made[0].onerror!(); await flush();
    expect(sounding()).toBe("a-mp3@0");
    p.seek(40_000); await flush();
    expect([sounding(), p.positionMs]).toEqual(["a-mp3@40000", 40_000]);
  });
  it("gives way, keeps its place, and plays nothing while blocked", async () => {
    const p = make();
    p.play(abcd, 0); await flush();
    made[0].currentTime = 12;
    p.yieldTo(true);
    blocked = true;
    p.resume(); p.play(abcd, 1); p.next(); await flush();
    expect([sounding(), p.track!.title, p.positionMs]).toEqual(["", "a", 12_000]);
    blocked = false;
    p.resume(); await flush();
    expect(sounding()).toBe("a");
  });
});

describe("the Kids switch", () => {
  const theme = { stopForPlayback: vi.fn(), unblock: vi.fn() };
  const kids = (active: boolean, text?: string): void => { const kv = memoryKids(); kv.setItem(KIDS_KEY, text ?? JSON.stringify({ maxAge: 12, showUnrated: false, pin: "x", active })); useKids(kv); };
  const demo = (): App => { document.body.innerHTML = "<div id=r></div>"; return new App(document.getElementById("r")!, "?demo"); };
  beforeEach(() => { useKids(memoryKids()); vi.stubGlobal("Audio", FakeAudio); URL.createObjectURL = () => "blob:x"; });
  afterEach(() => { useKids(null); vi.unstubAllGlobals(); });

  it("a switch to Kids ends the music and takes it away everywhere", async () => {
    const app = demo(), told: boolean[] = [];
    const m = installMusic(app, theme, (on) => told.push(on));
    const t = await m.sources[0].tracks("album", (await m.sources[0].albums("title", 0, 1)).items[0].refs[0]);
    m.player.play(t, 0); await flush();
    expect([musicActive(app), m.player.on]).toEqual([true, true]);
    kids(true); m.check();
    expect([musicActive(app), m.sources.length, m.player.track, told]).toEqual([false, 0, null, [true, false]]);
    m.player.play(t, 0); await flush();
    expect(m.player.track).toBe(null);
    expect(musicScreen(app).el.classList.contains("mu")).toBe(false);
  });
  it("a setup that can't be read counts as Kids", () => {
    kids(false, "{broken");
    expect(musicBlocked()).toBe(true);
    const app = demo(); music(app).check();
    expect(musicActive(app)).toBe(false);
  });
});

describe("the servers' calls", () => {
  const id = { product: "LumenPlay", version: "1", deviceName: "T", deviceId: "dev" };
  let urls: string[] = [];
  const answer = (map: Array<[string, unknown]>): void => {
    urls = [];
    vi.stubGlobal("fetch", (u: string) => { urls.push(u); const hit = map.filter(([p]) => u.indexOf(p) >= 0)[0]; return Promise.resolve(new Response(JSON.stringify(hit ? hit[1] : {}), { status: hit ? 200 : 404, headers: { "Content-Type": "application/json" } })); });
  };
  afterEach(() => vi.unstubAllGlobals());

  it("Jellyfin: needs a music library, leaves video playlists out, tokens only where an element needs them", async () => {
    const s = new JellyfinMusic(new JellyfinApi({ kind: "jellyfin", baseUrl: "http://nas:8096", token: "SECRET", userId: "u", serverId: "j", serverName: "J", userName: "A" }, id), id);
    answer([["/Views", { Items: [{ CollectionType: "movies" }] }]]);
    expect(await s.available()).toBe(false);
    answer([["/Views", { Items: [{ CollectionType: "music" }] }], ["IncludeItemTypes=Playlist", { Items: [{ Id: "1", Name: "Songs", MediaType: "Audio" }, { Id: "2", Name: "Films", MediaType: "Video" }], TotalRecordCount: 2 }],
      ["ParentId=alb", { Items: [{ Id: "t", Type: "Audio", Name: "One", Artists: ["X", "Y"], RunTimeTicks: 30_000_0000, IndexNumber: 1, AlbumId: "alb" }], TotalRecordCount: 1 }]]);
    expect(await s.available()).toBe(true);
    expect((await s.playlists(0, 50)).items.map((p) => p.title)).toEqual(["Songs"]);
    const [t] = await s.tracks("album", { kind: "jellyfin", serverId: "j", id: "alb" });
    expect([t.artist, t.durationMs, t.index]).toEqual(["X, Y", 30_000, 1]);
    expect(urls.join()).not.toContain("SECRET");
    expect((await s.stream(t, false, 0, "s"))!.url).toBe("http://nas:8096/Audio/t/stream?static=true&ApiKey=SECRET");
    expect((await s.stream(t, true, 5000, "s"))!.url).toContain("/Audio/t/stream.mp3?audioCodec=mp3");
  });
  it("Plex: the music sections only, the file's own path, no album without a play under recently played", async () => {
    const s = new PlexMusic(new PlexApi({ kind: "plex", baseUrl: "http://nas:32400", token: "SECRET", machineId: "p", serverName: "P", userName: "A" }, id), id);
    answer([["/library/sections/7/all", { MediaContainer: { totalSize: 2, Metadata: [{ ratingKey: "9", title: "Played", parentTitle: "X", lastViewedAt: 5 }, { ratingKey: "8", title: "Never" }] } }],
      ["/children", { MediaContainer: { totalSize: 1, Metadata: [{ type: "track", ratingKey: "3", title: "One", grandparentTitle: "X", duration: 1000, Media: [{ Part: [{ key: "/library/parts/3/1/file.flac" }] }] }] } }],
      ["/library/sections", { MediaContainer: { Directory: [{ type: "movie", key: "1" }, { type: "artist", key: "7" }] } }]]);
    expect(await s.available()).toBe(true);
    expect((await s.albums("played", 0, 10)).items.map((a) => a.title)).toEqual(["Played"]);
    const [t] = await s.tracks("album", { kind: "plex", serverId: "p", id: "9" });
    expect(urls.join()).not.toContain("SECRET");
    expect((await s.stream(t, false, 0, "s"))!.url).toBe("http://nas:32400/library/parts/3/1/file.flac?X-Plex-Token=SECRET");
  });
});

it("routes go both ways; junk opens Home", () => {
  for (const r of ["music", "music/albums", "music/playing", "music/album/plex/12", "music/artist/jellyfin/a%2Fb"]) expect(formatRoute(parseRoute(`#/${r}`)!)).toBe(r);
  expect(["#/music/nope", "#/music/album/swing/1", "#/music/album/plex"].map(parseRoute)).toEqual([null, null, null]);
  expect([tabTitle("music"), tabTitle("music/album/plex/1", "Blue Room")]).toEqual(["Music — LumenPlay", "Blue Room — LumenPlay"]);
});
