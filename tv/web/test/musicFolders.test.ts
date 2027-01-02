/** Music folders: what the servers are asked and how their answers are read, and the pages. The rules: musicSpec.test.ts. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import { memoryKids, useKids } from "../src/kidsState";
import { folderPage } from "../src/music/folder";
import { readFolder } from "../src/music/folders";
import { JellyfinMusic } from "../src/music/jellyfin";
import { PlexMusic } from "../src/music/plex";
import { installMusicBar } from "../src/music/bar";
import { installMusic, music } from "../src/music/store";
import { formatRoute, parseRoute } from "../src/routes";
import { musicScreen } from "../src/screens/music";
import { fakeClock, wait } from "./clock";

const id = { product: "LumenPlay", version: "1", deviceName: "T", deviceId: "dev" };
let urls: string[] = [];
const answer = (map: Array<[string, unknown]>): void => {
  urls = [];
  vi.stubGlobal("fetch", (u: string, o?: { method?: string }) => { urls.push(`${(o && o.method) || "GET"} ${u}`); const hit = map.filter(([p]) => u.indexOf(p) >= 0)[0]; const bad = hit && typeof hit[1] === "number"; return Promise.resolve(new Response(JSON.stringify(hit && !bad ? hit[1] : {}), { status: bad ? hit[1] as number : hit ? 200 : 404, headers: { "Content-Type": "application/json" } })); });
};
afterEach(() => { vi.unstubAllGlobals(); vi.restoreAllMocks(); useKids(null); });

describe("Jellyfin", () => {
  const source = () => new JellyfinMusic(new JellyfinApi({ kind: "jellyfin", baseUrl: "http://nas:8096", token: "SECRET", userId: "u", serverId: "j", serverName: "J", userName: "A" }, id), id);
  const at = (x: string) => ({ kind: "jellyfin" as const, serverId: "j", id: x });
  it("albums and artists are folders under their names on the disk, playlist files aren't any; only ever asks", async () => {
    answer([["/Views", { Items: [{ Id: "m", Name: "Music", CollectionType: "music" }, { Id: "f", Name: "Films", CollectionType: "movies" }] }],
      ["ParentId=m", { Items: [{ Id: "1", Type: "MusicAlbum", IsFolder: true, Name: "Hits", Path: "/m/2010" }, { Id: "2", Type: "MusicArtist", IsFolder: true, Name: "B", Path: "/m/b" }, { Id: "3", Type: "Playlist", IsFolder: true, Name: "p", Path: "/m/p.m3u" }, { Id: "4", Type: "Photo", Name: "cover" }], TotalRecordCount: 4 }]]);
    const s = source();
    expect((await s.folders.roots()).map((f) => f.title)).toEqual(["Music"]);
    const l = await readFolder(s, at("m"));
    expect([l.folders.map((f) => f.title), l.songs.length]).toEqual([["2010", "b"], 0]);
    const q = urls[1];
    expect(q).toContain("Recursive=false");
    expect(urls.every((u) => u.indexOf("GET ") === 0)).toBe(true);
    expect(urls.join()).not.toContain("SECRET");
  });
  it("an album's subfolders come back out of its songs' paths; its own path is asked once", async () => {
    answer([["ParentId=alb", { Items: [{ Id: "a", Type: "Audio", Name: "A", Path: "/m/x/CD1/2.mp3" }, { Id: "b", Type: "Audio", Name: "B", Path: "/m/x/CD1/1.mp3" }, { Id: "c", Type: "Audio", Name: "C", Path: "/m/x/3.mp3" }], TotalRecordCount: 3 }], ["/Items/alb", { Id: "alb", Type: "MusicAlbum", Path: "/m/x" }]]);
    const s = source(), l = await readFolder(s, at("alb"));
    expect([l.folders.map((f) => f.ref.id), l.songs.map((t) => t.title)]).toEqual([["alb//CD1"], ["C"]]);
    expect((await readFolder(s, l.folders[0].ref)).songs.map((t) => t.title)).toEqual(["B", "A"]);
    expect(urls.filter((u) => u.indexOf("/Items/alb") >= 0).length).toBe(1);
    const lists = (): number => urls.filter((u) => u.indexOf("ParentId=alb") >= 0).length;
    expect(lists()).toBe(1); // the subfolder came out of the album's list
    await readFolder(s, at("alb"));
    expect(lists()).toBe(2); // the album itself is always asked for
    const now = Date.now();
    vi.spyOn(Date, "now").mockReturnValue(now + 11 * 60_000);
    expect((await readFolder(s, l.folders[0].ref)).songs.length).toBe(2);
    expect(lists()).toBe(3); // an old list isn't trusted
  });
  it("large folders come in pages", async () => {
    const page = (from: number) => ({ Items: Array.from({ length: Math.min(500, 1100 - from) }, (_, i) => ({ Id: `${from + i}`, Type: "Audio", Name: "x", Path: `/m/${from + i}.mp3` })), TotalRecordCount: 1100 });
    answer([["StartIndex=1000", page(1000)], ["StartIndex=500", page(500)], ["StartIndex=0", page(0)], ["/Items/", { Type: "CollectionFolder" }]]);
    const heard: number[] = [], l = await readFolder(source(), at("m"), (n) => heard.push(n));
    expect([l.songs.length, l.songs[1099].refs[0].id, heard, l.cut]).toEqual([1100, "1099", [500, 1000], false]);
  });
  it("401 for a library: asks whether the sign-in still counts, and fails", async () => {
    answer([["ParentId=", 401], ["/Views", { Items: [] }]]);
    await expect(readFolder(source(), at("m"))).rejects.toMatchObject({ status: 401 });
    expect(urls[urls.length - 1]).toContain("/Views");
  });
});

it("Plex: the folder addresses are made here, whatever a key says", async () => {
  const s = new PlexMusic(new PlexApi({ kind: "plex", baseUrl: "http://nas:32400", token: "SECRET", machineId: "p", serverName: "P", userName: "A" }, id), id);
  const at = (x: string) => ({ kind: "plex" as const, serverId: "p", id: x });
  const song = { type: "track", ratingKey: "3", key: "/library/metadata/3", title: "One", duration: 1000, userRating: 8, Media: [{ Part: [{ key: "/library/parts/3/1/file.flac", file: "/m/Mixes/1.flac" }] }] };
  answer([["parent=12", { MediaContainer: { size: 2, totalSize: 2, Metadata: [{ key: "/library/sections/7/folder?parent=13", title: "2010" }, song] } }],
    ["/library/sections/7/folder", { MediaContainer: { size: 3, Metadata: [{ key: "/library/sections/7/folder?parent=12", title: "Mixes" }, { key: "http://evil/library/sections/7/folder?parent=1", title: "no" }, { key: "/library/sections/7/folder?parent=../x", title: "no" }] } }],
    ["/library/sections", { MediaContainer: { Directory: [{ type: "movie", key: "1", title: "Films" }, { type: "artist", key: "7", title: "Music" }] } }]]);
  expect((await s.folders.roots()).map((f) => [f.ref.id, f.title])).toEqual([["7", "Music"]]);
  expect((await readFolder(s, at("7"))).folders.map((f) => [f.ref.id, f.title])).toEqual([["7/12", "Mixes"]]);
  const l = await readFolder(s, at("7/12"));
  expect([l.folders.map((f) => f.ref.id), l.songs.map((t) => t.title)]).toEqual([["7/13"], ["One"]]);
  expect(urls.every((u) => u.indexOf("GET http://nas:32400/") === 0)).toBe(true);
});

it("routes carry the way up; junk opens Home", () => {
  for (const r of ["music/folders", "music/folder/plex/7%2F12/Mixes", "music/folder/jellyfin/a/b/a%2F%2FCD1/CD1"]) expect(formatRoute(parseRoute(`#/${r}`)!)).toBe(r);
  expect(["#/music/folder", "#/music/folder/plex", "#/music/folder/plex/1", "#/music/folder/swing/1/a", "#/music/folder/plex/1/a/2"].map(parseRoute)).toEqual([null, null, null, null, null]);
});

describe("the pages", () => {
  beforeEach(() => {
    fakeClock();
    useKids(memoryKids());
    vi.spyOn(HTMLElement.prototype, "clientWidth", "get").mockReturnValue(1000); // the lists draw nothing without a width
    vi.stubGlobal("Audio", class { src = ""; volume = 1; paused = true; duration = 1; currentTime = 0; play() { return Promise.resolve(); } pause() { /* */ } load() { /* */ } removeAttribute() { /* */ } addEventListener() { /* */ } });
    URL.createObjectURL = () => "blob:x";
  });
  afterEach(() => { vi.useRealTimers(); });
  const settle = (): Promise<unknown> => wait(60);
  it("first level, into a folder, playing from a song on, and back on the same folder", async () => {
    document.body.innerHTML = "<div id=r></div>";
    const app = new App(document.getElementById("r")!, "?demo"), p = installMusic(app, { stopForPlayback: vi.fn(), unblock: vi.fn() }, () => undefined).player;
    app.reset(musicScreen(app, false, "folders"));
    await settle();
    const tab = app.top!, rows = (s = app.top!): string[] => [].slice.call(s.el.querySelectorAll(".mu-song-names b")).map((b: HTMLElement) => b.textContent || "");
    expect(rows()).toEqual(["Home Server", "Media Room"]);
    const row = (t: string): HTMLElement => [].slice.call(app.top!.el.querySelectorAll(".mu-song")).filter((e: HTMLElement) => e.querySelector(".mu-song-names b")!.textContent === t)[0];
    const ok = async (t: string): Promise<void> => { if (!row(t)) throw new Error(t + " not in " + rows().join()); app.click(row(t)); await settle(); };
    await ok("Home Server"); await ok("Mixes"); await ok("2010");
    expect(app.top!.el.querySelector(".mu-path")!.textContent).toBe("Music/Home Server/Mixes/2010");
    expect(rows()[0]).toBe("Rainy Kitchen Tapes");
    const second = rows()[2];
    await ok(second);
    expect([p.track!.title, p.queue.at]).toEqual([second, 1]);
    app.pop(); await settle();
    expect(app.top!.el.querySelector("h1")!.textContent).toBe("Mixes");
    (app.top!.el.querySelector(".mu-path .up") as HTMLElement).click();
    expect(app.top).toBe(tab);
  });
  it("with the mini player: Down from the last row reaches it, Up goes back, Back is the folder above; a song that names nobody has one line", async () => {
    document.body.innerHTML = "<div id=r></div>";
    const app = new App(document.getElementById("r")!, "?demo"), m = installMusic(app, { stopForPlayback: vi.fn(), unblock: vi.fn() }, () => undefined);
    const bar = installMusicBar(app), source = m.sources.filter((x) => x.kind === "plex")[0], list = source.folders!.list.bind(source.folders);
    source.folders!.list = async (ref, start, size) => { const got = await list(ref, start, size); return { ...got, songs: got.songs.map((x) => ({ ...x, track: { ...x.track, artist: " " } })) }; };
    app.reset(musicScreen(app, false, "folders"));
    await settle();
    const lit = (): string => { const f = document.querySelector(".focused"); return f ? f.getAttribute("data-do") || (f.querySelector(".mu-song-names b") || f).textContent! : ""; };
    const name = (): string => app.top!.el.querySelector("h1")!.textContent || "";
    const row = (t: string): HTMLElement => [].slice.call(app.top!.el.querySelectorAll(".mu-song")).filter((e: HTMLElement) => e.querySelector(".mu-song-names b")!.textContent === t)[0];
    for (const t of ["Home Server", "Mixes", "2010"]) { app.click(row(t)); await settle(); }
    const songs = [].slice.call(app.top!.el.querySelectorAll(".mu-song")) as HTMLElement[];
    expect(songs.map((e) => e.querySelectorAll(".mu-song-names span").length).filter(Boolean)).toEqual([]);
    app.click(songs[1]); await settle(); // (the first is a folder)
    let was = "";
    for (let i = 0; i < 40 && lit() !== "open"; i++) { was = lit(); app.dispatch("down", false); }
    expect(lit()).toBe("open");
    app.dispatch("up", false);
    expect(lit()).toBe(was);
    app.dispatch("back", false); await settle();
    expect([name(), lit(), bar.el.classList.contains("on")]).toEqual(["Mixes", "2010", true]);
    app.dispatch("back", false); await settle();
    expect([name(), lit()]).toEqual(["Home Server", "Mixes"]);
  });
  it("Kids opens none", () => {
    useKids({ getItem: () => "{broken", setItem: () => undefined, removeItem: () => undefined } as never);
    document.body.innerHTML = "<div id=r></div>";
    const app = new App(document.getElementById("r")!, "?demo");
    expect(folderPage(app, [{ ref: { kind: "plex", serverId: "demo-plex", id: "music" }, title: "x" }]).el.classList.contains("mu")).toBe(false);
    expect(music(app).sources.length).toBe(0);
  });
});
