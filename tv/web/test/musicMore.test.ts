/** Music: moving songs in the queue, keeping it over a reload, two tabs, hearts, search, covers. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import { KIDS_KEY, memoryKids, useKids } from "../src/kidsState";
import { change, forgetHearts, hearted, readStarts, saw } from "../src/music/heartBook";
import { canHeart, heart, heartSources, paintHearts, isHearted, toggleHeart } from "../src/music/hearts";
import { JellyfinMusic } from "../src/music/jellyfin";
import { Keeper } from "../src/music/keeper";
import { mergeSongs } from "../src/music/merge";
import type { Track } from "../src/music/model";
import { cover, setCover } from "../src/music/parts";
import { MusicPlayer } from "../src/music/player";
import { PlexMusic } from "../src/music/plex";
import * as Q from "../src/music/queue";
import { MAX_SAVED, read, write, writePlace, type Owner } from "../src/music/saved";
import { musicFound, searchMusic } from "../src/music/search";
import type { MusicSource } from "../src/music/source";
import { installMusic, music } from "../src/music/store";
import { searchScreen } from "../src/screens/search";
import { withFavorites } from "../src/store";

const track = (id: string, kind: "plex" | "jellyfin" = "plex"): Track => ({ type: "track", refs: [{ kind, serverId: "s", id }], title: id, artist: "A", album: "B", durationMs: 100_000, art: "http://nas/x?token=SECRET", pic: { from: `${kind}:s`, path: `/thumb/${id}` } });
const names = (q: Q.Queue): string => q.entries.map((e) => e.track.title).join("");
const abcd = ["a", "b", "c", "d"].map((x) => track(x));
const flush = async (): Promise<void> => { for (let i = 0; i < 30; i++) await Promise.resolve(); };
const OWN: Owner[] = [{ kind: "plex", serverId: "s", user: "ann" }, { kind: "jellyfin", serverId: "s", user: "1" }];
let n = 1000;
const back = (q: Q.Queue, own = OWN, ms = 5000, place: string | null = null) => read(write(q, ms, "S", OWN), place, own, (t) => `art:${t.pic!.path}`, () => n++);

class FakeAudio {
  src = ""; volume = 1; muted = false; preload = ""; currentTime = 0; duration = 100; ended = false; paused = true;
  onerror: (() => void) | null = null; onended: (() => void) | null = null; onplaying: (() => void) | null = null; ontimeupdate: (() => void) | null = null;
  ready: (() => void) | null = null;
  play(): Promise<void> { this.paused = false; if (this.onplaying) this.onplaying(); return Promise.resolve(); }
  pause(): void { this.paused = true; }
  load(): void { /* */ }
  removeAttribute(): void { this.src = ""; }
  addEventListener(_: string, fn: () => void): void { this.ready = fn; }
}

describe("moving songs", () => {
  it("the playing song stays the playing one, whichever moves", () => {
    const q = Q.load(Q.EMPTY, abcd, 1);
    for (const [from, to, order, at] of [[0, 3, "bcda", 0], [3, 0, "dabc", 2], [1, 3, "acdb", 3], [2, 3, "abdc", 1], [3, 99, "abcd", 1]] as const) {
      const m = Q.move(q, from, to);
      expect([names(m), m.at, Q.current(m)!.track.title]).toEqual([order, at, "b"]);
    }
    expect(Q.move(q, 2, 2)).toBe(q);
    expect(names(Q.move(q, 3, Q.afterCurrent(q, 3)))).toBe("abdc");
    expect(names(Q.move(q, 0, Q.afterCurrent(q, 0)))).toBe("bacd");
  });
  it("the same song twice: each place moves by itself", () => {
    const q = Q.load(Q.EMPTY, [abcd[0], abcd[1], abcd[0]], 0), last = q.entries[2];
    const m = Q.move(q, 2, 1);
    expect([names(m), m.entries[1] === last, m.at]).toEqual(["aab", true, 0]);
    expect(names(Q.remove(m, 1))).toBe("ab");
  });
  it("shuffled: only the mix changes; unshuffled: the new order is the order", () => {
    const s = Q.load(Q.EMPTY, abcd, 0, true, () => 0);
    const added = Q.insert(Q.move(s, 3, 1), [track("x")], true);
    expect(added.entries[1].track.title).toBe("x");
    expect(names(Q.setShuffle(added, false))).toBe("axbcd"); // behind the song it was put behind
    const p = Q.move(Q.load(Q.EMPTY, abcd, 0), 3, 1);
    expect(names(Q.setShuffle(Q.setShuffle(p, true), false))).toBe("adbc");
  });
});

describe("the player and a changed order", () => {
  let made: FakeAudio[] = [], log: string[] = [], gone: string[] = [];
  const source = { kind: "plex", serverId: "s", name: "", stream: (t: Track) => Promise.resolve(gone.indexOf(t.title) >= 0 ? null : { url: t.title, converted: false }), report: (e: string, t: Track, ms: number) => { if (e !== "progress") log.push(`${e} ${t.title}@${Math.round(ms / 1000)}`); } } as unknown as MusicSource;
  const make = (): MusicPlayer => new MusicPlayer({ audio: () => { const a = new FakeAudio(); made.push(a); return a as unknown as HTMLAudioElement; }, sources: () => [source], blocked: () => false, reports: () => true, ahead: true });
  const sounding = (): string => made.filter((a) => !a.paused).map((a) => a.src).join();
  const tick = (a: FakeAudio, s: number): void => { a.currentTime = s; a.ontimeupdate!(); };
  beforeEach(() => { made = []; log = []; gone = []; });

  it("moving around the playing song leaves it alone; the song fetched ahead follows at once", async () => {
    const p = make();
    p.play(abcd, 0); await flush();
    tick(made[0], 90); await flush();
    expect(made.map((a) => a.src)).toEqual(["a", "b"]);
    p.move(1, 3); await flush(); // the fetched one goes to the end
    expect(made.map((a) => a.src)).toEqual(["a", "c"]);
    p.move(0, 1); await flush(); // the playing one itself
    expect([sounding(), made[0].currentTime, p.queue.at]).toEqual(["a", 90, 1]);
    expect(made[1].src).toBe("d");
    made[0].onended!(); await flush();
    expect([sounding(), log]).toEqual(["d", ["start a@0", "stop a@90", "start d@0"]]);
  });
  it("a kept queue comes back silent and unreported; Play goes on from its place", async () => {
    const p = make(), r = back(Q.load(Q.EMPTY, abcd, 2), OWN, 40_000)!;
    p.restore(r.queue, r.positionMs); await flush();
    expect([made.length, log.length, p.state, p.track!.title, p.positionMs]).toEqual([0, 0, "paused", "c", 40_000]);
    p.resume(); await flush();
    expect(p.positionMs).toBe(40_000); // not 0 while the file opens
    made[0].ready!();
    expect([made[0].currentTime, log]).toEqual([40, ["start c@40"]]);
  });
  it("a song that is gone is passed over, and said", async () => {
    const p = make(), said: string[] = [];
    gone = ["b"];
    p.listen((e) => { if (e === "skipped") said.push(p.skipped); });
    p.play(abcd, 1); await flush();
    expect([sounding(), said]).toEqual(["c", ["b"]]);
  });
  it("a server that is signed out takes its songs along", async () => {
    const p = make();
    p.play([track("a"), track("j", "jellyfin"), track("b")], 1); await flush();
    p.restrict((r) => r.kind === "plex"); await flush();
    expect([names(p.queue), p.track!.title, p.state, sounding()]).toEqual(["ab", "b", "paused", ""]);
  });
});

describe("the kept queue", () => {
  it("comes back as it was, with no address or sign-in in what is written", () => {
    let q = Q.load({ ...Q.EMPTY, repeat: "all" }, abcd.concat(track("j", "jellyfin")), 1, true, () => 0);
    q = Q.move(q, 4, 1);
    const text = write(q, 12_345, "S", OWN), r = back(q)!;
    expect(text).not.toMatch(/SECRET|http/);
    expect([names(r.queue), r.queue.at, r.queue.shuffle, r.queue.repeat, r.positionMs]).toEqual([names(q), q.at, true, "all", 5000]);
    expect(names(Q.setShuffle(r.queue, false))).toBe("abcdj");
    expect(r.queue.entries[0].track.art).toMatch(/^art:\/thumb/);
    expect(back(q, OWN, 5000, writePlace("S", 2, 9000))).toMatchObject({ positionMs: 9000, queue: { at: 2 } });
    expect(back(q, OWN, 5000, writePlace("other", 2, 9000))).toMatchObject({ positionMs: 5000, queue: { at: 0 } }); // another queue's place
  });
  it("is for its user only; a missing server's songs are left out", () => {
    const q = Q.load(Q.EMPTY, [abcd[0], track("j", "jellyfin"), abcd[1]], 1);
    expect(back(q, [{ ...OWN[0], user: "bob" }])).toBe(null);
    const r = back(q, [OWN[0]])!;
    expect([names(r.queue), r.queue.at, r.positionMs, r.dropped]).toEqual(["ab", 1, 0, true]);
  });
  it("stays small, and junk is no queue", () => {
    const long = Q.load(Q.EMPTY, Array.from({ length: 2000 }, (_, i) => track(`t${i}`)), 900);
    const r = back(long)!;
    expect([r.queue.entries.length, r.queue.entries[r.queue.at].track.title]).toEqual([MAX_SAVED, "t900"]);
    for (const x of ["{", "[]", "{\"v\":1}", "{\"v\":9,\"songs\":[]}", "{\"v\":1,\"servers\":[null],\"songs\":[[[[0,\"a\"]],\"a\"],5,null]}"]) expect(read(x, "}", OWN, () => undefined, () => 1)).toBe(null);
  });
});

describe("tabs", () => {
  let store: Record<string, string> = {}, full = false, now = 1_000_000;
  const memory = { getItem: (k: string) => store[k] ?? null, setItem: (k: string, v: string) => { if (full) throw new Error("full"); store[k] = v; }, removeItem: (k: string) => { delete store[k]; } };
  const source = { kind: "plex", serverId: "s", name: "", stream: (t: Track) => Promise.resolve({ url: t.title, converted: false }) } as unknown as MusicSource;
  const tab = () => {
    const player = new MusicPlayer({ audio: () => new FakeAudio() as unknown as HTMLAudioElement, sources: () => [source], blocked: () => false, reports: () => true, ahead: false });
    return { player, keeper: new Keeper({ player, memory, owners: () => OWN, art: () => undefined, now: () => now }) };
  };
  const kept = (): string => { const r = read(memory.getItem("lumenplay.music.queue.v1"), memory.getItem("lumenplay.music.place.v1"), OWN, () => undefined, () => n++); return r ? `${names(r.queue)}@${r.queue.at}` : "-"; };
  beforeEach(() => { store = {}; full = false; });

  it("one plays at a time and owns what is kept", async () => {
    const a = tab(), b = tab();
    a.player.play(abcd, 0); await flush();
    expect(kept()).toBe("abcd@0");
    expect(b.keeper.restore(() => true)).toBe(true);
    b.player.move(3, 0);
    expect(kept()).toBe("abcd@0"); // a plays: b's changes are b's own
    b.player.resume(); b.keeper.heard("lumenplay.music.tab.v1"); a.keeper.heard("lumenplay.music.tab.v1"); await flush();
    expect([a.player.on, b.player.on, kept()]).toEqual([false, true, "dabc@1"]);
    a.keeper.leaving();
    expect(kept()).toBe("dabc@1");
  });
  it("clearing forgets it, putting it away doesn't; full storage never throws and leaves no old queue", async () => {
    const a = tab();
    a.player.play(abcd, 2); await flush();
    a.keeper.suspend();
    expect([a.player.track, kept()]).toEqual([null, "abcd@2"]);
    a.keeper.restore(() => true);
    a.player.jump(3); await flush();
    expect(kept()).toBe("abcd@3");
    full = true;
    a.player.move(0, 1);
    expect(kept()).toBe("-");
    full = false;
    a.player.move(0, 1);
    expect(kept()).toBe("abcd@3");
    a.player.stop();
    expect(kept()).toBe("-");
  });
});

describe("hearts", () => {
  const theme = { stopForPlayback: vi.fn(), unblock: vi.fn() };
  const demo = (): App => { document.body.innerHTML = "<div id=r></div>"; const a = new App(document.getElementById("r")!, "?demo"); installMusic(a, theme, () => undefined); return a; };
  beforeEach(() => { useKids(memoryKids()); forgetHearts(); localStorage.clear(); vi.stubGlobal("Audio", FakeAudio); });
  afterEach(() => { useKids(null); vi.unstubAllGlobals(); });
  const ref = { kind: "plex", serverId: "s", id: "1" } as const;

  it("shows a change at once, takes it back when refused, and no older answer undoes it", async () => {
    const before = readStarts();
    const ok = change(ref, true, () => Promise.resolve());
    expect(hearted(ref)).toBe(true);
    saw(ref, false, before);
    expect([await ok, hearted(ref)]).toEqual([true, true]);
    saw(ref, false, before);
    expect(hearted(ref)).toBe(true);
    const no = change(ref, false, () => Promise.reject(new Error("x")));
    expect(hearted(ref)).toBe(false);
    expect([await no, hearted(ref)]).toEqual([false, true]);
    saw(ref, false, readStarts());
    expect(hearted(ref)).toBe(false);
  });
  it("is kept on Jellyfin alone: none on what is only on Plex, and what is on both is never written there; a refusal is said", async () => {
    const app = demo();
    const all = music(app).sources, plex = all.filter((s) => s.kind === "plex")[0], jf = all.filter((s) => s.kind === "jellyfin")[0];
    expect([plex.favorites, plex.setFavorite, plex.hearts, "setFavorite" in PlexMusic.prototype, "favorites" in PlexMusic.prototype]).toEqual([undefined, undefined, undefined, false, false]);
    expect(heartSources(app).map((s) => s.kind)).toEqual(["jellyfin"]);
    const mine = (await plex.albums("title", 0, 100)).items[0], theirs = (await jf.albums("title", 0, 100)).items[0];
    const song = (await plex.tracks("album", mine.refs[0]))[0], singer = (await plex.artists(0, 9)).items[0];
    for (const m of [mine, song, singer]) expect([canHeart(app, m), isHearted(app, m), await toggleHeart(app, m)]).toEqual([false, false, null]);
    const both = { ...mine, refs: mine.refs.concat(theirs.refs) }, spy = vi.spyOn(jf as Required<MusicSource>, "setFavorite");
    saw(theirs.refs[0], false, readStarts());
    expect(await toggleHeart(app, both)).toBe(null);
    expect([spy.mock.calls, isHearted(app, both), hearted(mine.refs[0])]).toEqual([[[theirs.refs[0], true]], true, false]);
    spy.mockRejectedValueOnce(new Error("x"));
    expect(await toggleHeart(app, both)).toBe("Couldn't update your favorites on Jellyfin. Try again.");
    expect(isHearted(app, both)).toBe(true);
    app.store.setSettings(withFavorites(app.store.settings(), "jellyfin", false));
    expect([heartSources(app).length, canHeart(app, both)]).toEqual([0, false]);
  });
  it("a heart that can't be given is no stop for the arrows", async () => {
    const app = demo(), [a, b] = await Promise.all(music(app).sources.map((s) => s.albums("title", 0, 1)));
    let x = a.items[0];
    const el = heart(app, document.createElement("div"), () => x);
    el.setAttribute("data-row", "r");
    document.body.appendChild(el);
    paintHearts(document);
    expect([el.classList.contains("off"), el.hasAttribute("data-disabled")]).toEqual([true, true]);
    x = b.items[0];
    paintHearts(document);
    expect([el.classList.contains("off"), el.hasAttribute("data-disabled")]).toEqual([false, false]);
    el.remove();
  });
  it("Search: music comes after the films without redrawing them; Kids asks no server", async () => {
    vi.useFakeTimers();
    try {
      const app = demo(), s = searchScreen(app);
      app.push(s);
      await vi.advanceTimersByTimeAsync(50);
      const input = s.el.querySelector("input")!;
      const type = (t: string): void => { input.value = t; input.dispatchEvent(new Event("input")); };
      const asked = music(app).sources.map((x) => vi.spyOn(x, "search"));
      let answer: (() => void) | null = null;
      asked[0].mockImplementation(() => new Promise((done) => { answer = () => done({ artists: [], albums: [], songs: [], playlists: [] }); }));
      type("no");
      await vi.advanceTimersByTimeAsync(600);
      const heads = (): string[] => Array.from(s.el.querySelectorAll(".srow .row-head b")).map((x) => x.textContent!);
      const films = heads(), card = s.el.querySelector(".srow");
      expect(films.length).toBeGreaterThan(0);
      expect(films).not.toContain("Albums");
      answer!();
      await vi.advanceTimersByTimeAsync(50);
      expect(heads().slice(0, films.length)).toEqual(films);
      expect(heads().slice(films.length)).toEqual(["Albums", "Songs"]);
      expect(s.el.querySelector(".srow")).toBe(card);
      asked.forEach((x) => x.mockClear());
      const kv = memoryKids(); kv.setItem(KIDS_KEY, JSON.stringify({ maxAge: 12, showUnrated: false, pin: "x", active: true })); useKids(kv);
      expect([await searchMusic(app, "night"), musicFound(app, "no"), asked[0].mock.calls.length + asked[1].mock.calls.length]).toEqual([undefined, undefined, 0]);
      s.destroy!();
    } finally { vi.useRealTimers(); }
  });
});

describe("the servers' calls", () => {
  const id = { product: "LumenPlay", version: "1", deviceName: "T", deviceId: "dev" };
  let calls: string[] = [];
  const answer = (map: Array<[string, unknown]>): void => {
    calls = [];
    vi.stubGlobal("fetch", (u: string, o?: RequestInit) => { calls.push(`${(o && o.method) || "GET"} ${u}`); const hit = map.filter(([p]) => u.indexOf(p) >= 0)[0]; return Promise.resolve(new Response(JSON.stringify(hit ? hit[1] : {}), { status: hit ? 200 : 404, headers: { "Content-Type": "application/json" } })); });
  };
  beforeEach(forgetHearts);
  afterEach(() => vi.unstubAllGlobals());

  it("Jellyfin: favorites and search", async () => {
    const s = new JellyfinMusic(new JellyfinApi({ kind: "jellyfin", baseUrl: "http://nas:8096", token: "SECRET", userId: "u", serverId: "j", serverName: "J", userName: "A" }, id), id);
    answer([["FavoriteItems/t", {}], ["Ids=al", { Items: [{ Id: "al", Name: "Al" }] }], ["IncludeItemTypes=MusicAlbum", { Items: [{ Id: "al", Name: "Al", ImageTags: { Primary: "tag" } }] }], ["IncludeItemTypes=Playlist", { Items: [{ Id: "p", Name: "Films", MediaType: "Video" }] }],
      ["IncludeItemTypes=Audio", { Items: [{ Id: "t", Name: "One", Album: "Al", AlbumId: "al", AlbumPrimaryImageTag: "tag", UserData: { IsFavorite: true } }], TotalRecordCount: 1 }]]);
    const hits = await s.search("o", 5); // the artists' call fails: the rest still comes
    expect([hits.albums.length, hits.artists.length, hits.songs.length, hits.playlists.length]).toEqual([1, 0, 1, 0]);
    expect(hearted(hits.songs[0].refs[0])).toBe(true);
    expect([hits.songs[0].pic!.path, s.picture(hits.songs[0].pic!.path)]).toEqual(["al|tag", hits.songs[0].art]);
    expect((await s.favorites("track", 0, 50)).items.length).toBe(1);
    await s.setFavorite({ kind: "jellyfin", serverId: "j", id: "t" }, false);
    expect(calls[calls.length - 1]).toBe("DELETE http://nas:8096/Users/u/FavoriteItems/t");
    expect(calls.join()).not.toContain("SECRET");
  });
  it("Plex: search; its ratings are neither read as hearts nor written", async () => {
    const s = new PlexMusic(new PlexApi({ kind: "plex", baseUrl: "http://nas:32400", token: "SECRET", machineId: "p", serverName: "P", userName: "A" }, id), id);
    answer([["/hubs/search", { MediaContainer: { Hub: [{ type: "movie", Metadata: [{ ratingKey: "1", type: "movie" }] }, { type: "playlist", Metadata: [{ ratingKey: "5", playlistType: "video" }] },
      { type: "track", Metadata: [{ ratingKey: "4", type: "track", title: "Five", userRating: 10 }] }] } }]]);
    const { songs, playlists } = await s.search("x", 5);
    expect([songs.length, hearted(songs[0].refs[0]), playlists.length]).toEqual([1, false, 0]);
    expect(calls.join()).not.toMatch(/SECRET|\/:\/rate|PUT /);
  });
  it("Jellyfin: a song has its album's cover only if it names that album; the name is asked once", async () => {
    const s = new JellyfinMusic(new JellyfinApi({ kind: "jellyfin", baseUrl: "http://nas:8096", token: "SECRET", userId: "u", serverId: "j", serverName: "J", userName: "A" }, id), id);
    const song = (Id: string, more: object): object => ({ Id, Type: "Audio", Name: Id, AlbumId: "alb", AlbumPrimaryImageTag: "tag", ...more });
    const songs: [string, unknown] = ["ParentId=alb", { Items: [song("on", { Album: "Harbour Lights" }), song("other", { Album: "Night Ferry" }), song("none", {}), song("own", { Album: "Night Ferry", ImageTags: { Primary: "mine" } })], TotalRecordCount: 4 }];
    const pics = async (): Promise<unknown[]> => (await s.tracks("album", { kind: "jellyfin", serverId: "j", id: "alb" })).map((t) => t.pic && t.pic.path);
    answer([songs]);
    expect(await pics()).toEqual([undefined, undefined, undefined, "own|mine"]); // the album's name isn't known: no guess
    answer([songs, ["Ids=alb", { Items: [{ Id: "alb", Name: "Harbour Lights" }] }]]);
    expect(await pics()).toEqual(["alb|tag", undefined, undefined, "own|mine"]);
    calls = [];
    await pics();
    expect(calls.length).toBe(1);
  });
  it("Plex: a song has its album's cover or its own, never the artist's or that of the unknown album", async () => {
    const s = new PlexMusic(new PlexApi({ kind: "plex", baseUrl: "http://nas:32400", token: "SECRET", machineId: "p", serverName: "P", userName: "A" }, id), id);
    const song = (ratingKey: string, parentTitle: string, more: object): object => ({ ratingKey, type: "track", title: ratingKey, parentTitle, grandparentThumb: "/artist", ...more });
    answer([["/library/metadata/alb/children", { MediaContainer: { totalSize: 4, Metadata: [song("on", "Harbour Lights", { parentThumb: "/album", thumb: "/album" }), song("bare", "Harbour Lights", { thumb: "/artist" }),
      song("loose", "[Unknown Album]", { parentThumb: "/pile", thumb: "/pile" }), song("own", "[Unknown Album]", { parentThumb: "/pile", thumb: "/mine" })] } }]]);
    expect((await s.tracks("album", { kind: "plex", serverId: "p", id: "alb" })).map((t) => t.pic && t.pic.path)).toEqual(["/album", undefined, undefined, "/mine"]);
  });
  it("one song on both servers is one result", () => {
    expect(mergeSongs([], [track("a"), track("a", "jellyfin"), track("a"), { ...track("a", "jellyfin"), durationMs: 200_000 }]).map((t) => t.refs.length)).toEqual([2, 1, 1]);
  });
});

describe("covers", () => {
  let made: Array<{ onload: () => void; onerror: () => void; src: string }> = [];
  beforeEach(() => { made = []; vi.stubGlobal("Image", function () { const i = document.createElement("img") as unknown as { onload: () => void; onerror: () => void; src: string; decode: unknown }; Object.defineProperty(i, "src", { value: "", writable: true }); i.decode = undefined; made.push(i); return i; }); });
  afterEach(() => vi.unstubAllGlobals());
  const has = (e: HTMLElement): string => ["pc-loading", "pc-fallback"].filter((c) => e.classList.contains(c)).join() + e.querySelectorAll("img").length;

  it("shimmer, then the picture; none or failed: the gradient", () => {
    const c = cover("", "http://x/1", 240);
    expect(has(c)).toBe("pc-loading0");
    made[0].onload();
    expect(has(c)).toBe("1");
    const d = cover("", "http://x/2", 240);
    made[1].onerror();
    expect([has(d), has(cover("", undefined, 240))]).toEqual(["pc-fallback0", "pc-fallback0"]);
  });
  it("a new song's cover comes over the old one; one overtaken never shows", async () => {
    const c = cover("", "http://x/3", 240);
    made[0].onload();
    c.querySelector(".mu-art")!.classList.add("in");
    setCover(c, "http://x/4", 240);
    setCover(c, "http://x/5", 240);
    expect(has(c)).toBe("1");
    made[1].onload(); made[2].onload();
    expect([has(c), c.querySelectorAll(".mu-art").length]).toEqual(["2", 2]);
    expect(cover("", "http://x/6", 240, false, true).hasAttribute("data-later")).toBe(true);
    expect(made.length).toBe(3); // a far one isn't asked for yet
  });
});
