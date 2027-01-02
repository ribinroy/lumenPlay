/** Songs and Shuffle all: what the servers are asked, how the queue is kept filled, and the page. The rules: musicSpec.test.ts. */
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import { KIDS_KEY, memoryKids, useKids } from "../src/kidsState";
import { SongFeed } from "../src/music/feed";
import { JellyfinMusic } from "../src/music/jellyfin";
import type { Track } from "../src/music/model";
import { MusicPlayer } from "../src/music/player";
import { PlexMusic } from "../src/music/plex";
import type { MusicSource } from "../src/music/source";
import { installMusic, music } from "../src/music/store";
import { formatRoute, parseRoute } from "../src/routes";
import { musicScreen } from "../src/screens/music";
import { fakeClock, wait } from "./clock";

const id = { product: "LumenPlay", version: "1", deviceName: "T", deviceId: "dev" };
let urls: string[] = [];
const answer = (give: (u: string) => unknown): void => {
  urls = [];
  vi.stubGlobal("fetch", (u: string, o?: { method?: string }) => { urls.push(`${(o && o.method) || "GET"} ${u}`); return Promise.resolve(new Response(JSON.stringify(give(u)), { status: 200 })); });
};
beforeEach(() => {
  fakeClock();
  URL.createObjectURL = () => "blob:x";
  vi.stubGlobal("Audio", class { volume = 1; muted = false; src = ""; currentTime = 0; duration = 100; play() { return Promise.resolve(); } pause() {} load() {} removeAttribute() {} addEventListener() {} });
  Object.defineProperty(HTMLElement.prototype, "clientWidth", { configurable: true, get: () => 1700 });
});
afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals(); vi.restoreAllMocks(); useKids(null); delete (HTMLElement.prototype as unknown as Record<string, unknown>).clientWidth; });
const settle = async (ms = 0): Promise<void> => { for (let i = 0; i < 12; i++) await wait(i ? 0 : ms); };

const jf = (): JellyfinMusic => new JellyfinMusic(new JellyfinApi({ kind: "jellyfin", baseUrl: "http://nas:8096", token: "SECRET", userId: "u", serverId: "j", serverName: "J", userName: "A" }, id), id);
it("Jellyfin: songs go by their name, not by their SortName (track number first); only ever reads", async () => {
  answer((u) => (u.indexOf("/System/") >= 0 ? { Version: "10.10.7" } : { Items: [{ Id: "1", Type: "Audio", Name: "One" }], TotalRecordCount: 6800 }));
  const l = jf().library, [s] = await l.shelves();
  const p = await l.songs(s.ref, "title", 300, 100);
  expect([p.total, p.items[0].title]).toEqual([6800, "One"]);
  for (const o of ["artist", "album", "added", "random"] as const) await l.songs(s.ref, o, 0, 50);
  expect(urls.map((u) => /SortBy=([^&]+)/.exec(u)![1].split(/%2C|,/)[0])).toEqual(["Name", "Artist", "Album", "DateCreated", "Random"]);
  expect(urls[0]).toMatch(/StartIndex=300.*Limit=100/);
  expect(await l.sorts()).toBe("raw");
  expect(urls.every((u) => u.indexOf("GET ") === 0) && urls.join().indexOf("SECRET") < 0).toBe(true);
  answer(() => ({ Version: "10.11.2" }));
  expect(await jf().library.sorts()).toBe("plain");
});
it("Plex: one list for each music library, sorted and windowed by the server", async () => {
  answer((u) => ({ MediaContainer: u.indexOf("/all") >= 0 ? { totalSize: 900, Metadata: [{ type: "track", ratingKey: "3", title: "One" }] } : { Directory: [{ type: "artist", key: "7", title: "Pop" }, { type: "movie", key: "1" }, { type: "artist", key: "8", title: "Jazz" }] } }));
  const l = new PlexMusic(new PlexApi({ kind: "plex", baseUrl: "http://nas:32400", token: "SECRET", machineId: "p", serverName: "P", userName: "A" }, id), id).library;
  const all = await l.shelves();
  expect(all.map((s) => s.title)).toEqual(["Pop", "Jazz"]);
  expect((await l.songs(all[1].ref, "random", 0, 50)).total).toBe(900);
  await l.songs(all[1].ref, "artist", 200, 100);
  expect(urls[1]).toMatch(/GET http:\/\/nas:32400\/library\/sections\/8\/all\?type=10&sort=random&/);
  expect(urls[2]).toMatch(/sort=artist\.titleSort.*Container-Start=200&X-Plex-Container-Size=100/);
});

/** A server with [n] songs, A–Z by number; random ones come by [rnd]. */
function server(kind: "plex" | "jellyfin", n: number, o: { slow?: number; down?: boolean; names?: (i: number) => string } = {}): MusicSource & { asked: string[] } {
  const asked: string[] = [], name = o.names || ((i: number) => `${kind} ${String(i).padStart(5, "0")}`);
  const t = (i: number): Track => ({ type: "track", refs: [{ kind, serverId: "s", id: `${i}` }], title: name(i), artist: "A", album: "B", durationMs: 100_000 });
  return {
    kind, serverId: "s", name: kind, asked, stream: () => Promise.resolve({ url: "x", converted: false }), available: () => Promise.resolve(true),
    library: {
      shelves: () => Promise.resolve([{ ref: { kind, serverId: "s", id: "1" }, title: "" }]), sorts: () => Promise.resolve("plain" as const),
      songs: async (_: unknown, order: string, start: number, size: number) => {
        asked.push(`${order} ${start} ${size}`);
        if (o.slow) await new Promise((r) => setTimeout(r, o.slow));
        if (o.down) throw new Error("down");
        const len = Math.max(0, Math.min(size, n - start));
        if (order !== "random") return { items: Array.from({ length: len }, (_x, i) => t(start + i)), total: n };
        const all = Array.from({ length: n }, (_x, i) => i).sort(() => Math.random() - 0.5);
        return { items: all.slice(0, size).map(t), total: n };
      },
    },
  } as unknown as MusicSource & { asked: string[] };
}
function setup(sources: MusicSource[], memory: Record<string, string> = {}): { p: MusicPlayer; f: SongFeed; memory: Record<string, string> } {
  const p = new MusicPlayer({ audio: () => new Audio(), sources: (t) => sources.filter((s) => t.refs.some((r) => r.kind === s.kind)), blocked: () => false, reports: () => false, ahead: false });
  return { p, memory, f: new SongFeed({ player: p, sources: () => sources, first: () => null, memory: { getItem: (k) => memory[k] ?? null, setItem: (k, v) => { memory[k] = v; } } }) };
}
const title = (p: MusicPlayer): string => p.track!.title;
/** Play through: every song's title, [n] of them. */
async function listen(p: MusicPlayer, n: number): Promise<string[]> { const out = [title(p)]; while (out.length < n) { p.next(); await settle(); if (p.track!.title === out[out.length - 1]) break; out.push(title(p)); } return out; }

describe("Shuffle all", () => {
  it("plays every song of both servers once before any comes again, and the queue stays short", async () => {
    const a = server("plex", 90), b = server("jellyfin", 30), { p, f } = setup([a, b]);
    expect(await f.shuffleAll()).toBe("ok");
    let most = 0;
    p.listen(() => { most = Math.max(most, p.queue.entries.length); });
    const got = await listen(p, 120);
    expect(new Set(got).size).toBe(120);
    expect(most).toBeLessThan(100);
    const early = got.slice(0, 60).filter((x) => x.indexOf("jellyfin") === 0).length;
    expect(early).toBeGreaterThan(4);
    expect(early).toBeLessThan(28);
    p.next(); await settle();
    expect(p.track).toBeTruthy(); // and on, a new round
  });
  it("a song on both servers comes once", async () => {
    const { p, f } = setup([server("plex", 40, { names: (i) => `s${i}` }), server("jellyfin", 40, { names: (i) => `s${i}` })]);
    await f.shuffleAll();
    expect(new Set(await listen(p, 40)).size).toBe(40);
  });
  it("starts with the server that answers; one that is off doesn't matter", async () => {
    const { p, f } = setup([server("plex", 50, { down: true }), server("jellyfin", 50)]);
    expect(await f.shuffleAll()).toBe("ok");
    expect(title(p)).toContain("jellyfin");
    expect(await setup([server("plex", 50, { down: true })]).f.shuffleAll()).toBe("failed");
    expect(await setup([server("plex", 0)]).f.shuffleAll()).toBe("none");
  });
  it("other music started meanwhile stays", async () => {
    const { p, f } = setup([server("plex", 50, { slow: 20 })]);
    const r = f.shuffleAll();
    p.play([{ type: "track", refs: [{ kind: "plex", serverId: "s", id: "x" }], title: "mine", artist: "", album: "", durationMs: 1 }], 0);
    expect([await r, title(p)]).toEqual(["late", "mine"]);
  });
  it("after a restart nothing that played comes again", async () => {
    const s = server("plex", 60), one = setup([s]);
    await one.f.shuffleAll();
    const first = await listen(one.p, 30);
    const two = setup([s], one.memory);
    two.p.restore(one.p.queue, 0);
    await settle();
    expect(two.p.queue.entries.length).toBe(one.p.queue.entries.length); // paused: nothing is asked
    two.p.resume();
    const rest = await listen(two.p, 31);
    expect(new Set(first.concat(rest)).size).toBe(60);
  });
  it("shuffle off: on through the songs, A–Z, from the playing one; on again: random ones", async () => {
    const s = server("plex", 5000), { p, f } = setup([s]);
    await f.shuffleAll();
    const now = title(p), at = Number(now.split(" ")[1]);
    s.asked.length = 0;
    p.setShuffle(false);
    await settle(); await settle();
    expect(title(p)).toBe(now);
    expect(p.queue.entries.slice(1, 4).map((e) => Number(e.track.title.split(" ")[1]))).toEqual([at + 1, at + 2, at + 3].filter((x) => x < 5000));
    expect(s.asked.length).toBeLessThan(25);
    p.setShuffle(true);
    await settle();
    expect([p.queue.feed!.mix, title(p), p.queue.entries.length > 20]).toEqual([true, now, true]);
  });
});
describe("a song from the list", () => {
  it("goes on through the list without reading it, back too, and ends at its end", async () => {
    const s = server("plex", 300), { p, f } = setup([s]);
    const page = (await s.library!.songs({ kind: "plex", serverId: "s", id: "1" }, "title", 200, 100)).items;
    f.playList({ kind: "plex", serverId: "s", id: "1" }, "title", page.slice(20, 50), 10, 220);
    s.asked.length = 0;
    expect(title(p)).toBe("plex 00230");
    const got = await listen(p, 200);
    expect([got.length, got[69], new Set(got).size]).toEqual([70, "plex 00299", 70]);
    expect(s.asked.length).toBeLessThan(6);
    p.cycleRepeat();
    await settle();
    p.next(); await settle();
    expect(title(p)).toBe("plex 00000");
  });
});

describe("the page", () => {
  const open = async (songs?: NonNullable<MusicSource["library"]>["songs"]) => {
    document.body.innerHTML = '<div id="r"></div>';
    useKids(memoryKids());
    const app = new App(document.getElementById("r")!, "?demo"), m = installMusic(app, { stopForPlayback: vi.fn(), unblock: vi.fn() }, () => undefined);
    if (songs) for (const x of m.sources) (x.library as { songs: unknown }).songs = songs;
    app.reset(musicScreen(app, false, "songs"));
    await settle(5); await settle(5);
    return { app, p: m.player, el: app.top!.el, rows: (): HTMLElement[] => [].slice.call(app.top!.el.querySelectorAll(".mu-all-songs > .mu-song")) };
  };
  const lit = (): string => { const f = document.querySelector(".focused"); return f ? (f.querySelector(".mu-song-names b") || f.querySelector("b") || f).textContent! : ""; };
  const many = (asked: string[], slow = 0): NonNullable<MusicSource["library"]>["songs"] => async (_, order, start, size) => {
    asked.push(`${order} ${start}`);
    if (slow) await new Promise((r) => setTimeout(r, slow));
    return { total: 20_000, items: Array.from({ length: Math.min(size, 20_000 - start) }, (_x, i): Track => ({ type: "track", refs: [{ kind: "plex", serverId: "demo-plex", id: `${start + i}` }], title: `Song ${start + i}`, artist: (start + i) % 2 ? "" : "Someone", album: "B", durationMs: 1000 })) };
  };
  it("20,000 songs: a few rows and pages; no empty line without an artist; OK plays on from there in the shown order", async () => {
    const asked: string[] = [], { app, p, el, rows } = await open(many(asked));
    expect(el.querySelector(".mu-songs-head h2")!.textContent).toBe("20,000 songs");
    expect(rows().length).toBeLessThan(60);
    expect(rows().slice(0, 2).map((r) => r.querySelectorAll(".mu-song-names > span").length)).toEqual([1, 0]);
    app.click(rows()[3]);
    await settle();
    expect([p.track!.title, p.queue.shuffle, p.queue.entries[p.queue.at + 1].track.title]).toEqual(["Song 3", false, "Song 4"]);
    expect(asked.length).toBeLessThan(8);
  });
  it("the album, the heart and the time stand in one column, whether a song has a heart, could have one, or can't", async () => {
    const mixed: NonNullable<MusicSource["library"]>["songs"] = async () => ({ total: 2, items: ["plex", "jellyfin"].map((kind): Track => ({ type: "track", refs: [{ kind: kind as "plex", serverId: `demo-${kind}`, id: kind }], title: kind, artist: "", album: "B", durationMs: 1000 })) });
    const { rows } = await open(mixed);
    const css = document.createElement("style"), hearts = rows().map((r) => r.querySelector(".mu-heart") as HTMLElement);
    css.textContent = ["music.css", "mobile/music.css"].map((f) => readFileSync(join(__dirname, "../src/styles", f), "utf8")).join("\n");
    document.head.appendChild(css);
    const look = (): string[] => hearts.map((e) => { const c = getComputedStyle(e); return `${c.display} ${c.visibility} ${c.width}`; });
    try {
      expect(hearts.map((e) => e.classList.contains("off"))).toEqual([true, false]);
      expect(look()).toEqual(["flex hidden 48px", "flex visible 48px"]);
      document.documentElement.className = "m"; // a tablet: the album is there, and only given hearts show
      expect(look()).toEqual(["flex hidden 30px", "flex hidden 30px"]);
      hearts[1].setAttribute("data-heart", "1");
      expect(look()[1]).toBe("flex visible 30px");
    } finally { css.remove(); document.documentElement.className = ""; }
  });
  it("rows that are still to come hold their place, and keep the focus when they arrive", async () => {
    const { app, el, rows } = await open(many([], 30));
    await settle(60);
    const box = el.querySelector(".mu-scroll") as HTMLElement;
    box.scrollTop = 500_000;
    box.dispatchEvent(new Event("scroll"));
    const ghost = rows().filter((r) => r.classList.contains("mu-blank"))[5];
    expect(ghost).toBeTruthy();
    app.click(ghost); // nothing to play yet
    const at = ghost.textContent;
    await settle(120);
    expect(rows().filter((r) => r.classList.contains("mu-blank")).length).toBe(0);
    expect(lit()).toBe(`Song ${Number(at!.replace(",", "")) - 1}`);
  });
  it("no answer: says so and offers to try again", async () => {
    let down = true;
    const give = many([]), { app, el } = await open((...a) => (down ? Promise.reject(new Error("off")) : give(...a)));
    expect(el.querySelector(".mu-empty")!.textContent).toContain("didn't answer");
    down = false;
    app.click(el.querySelector('[data-row="again"]') as HTMLElement);
    await settle(5);
    expect(el.querySelector(".mu-songs-head h2")!.textContent).toBe("20,000 songs");
  });
  it("Shuffle all is one press left of the first chip, on every view", async () => {
    const { app, p, el } = await open();
    app.reset(musicScreen(app));
    await settle(5);
    app.top!.action("left", false);
    expect(lit()).toBe("Shuffle all");
    app.top!.action("ok", false);
    await settle(1600);
    expect([p.queue.shuffle, p.queue.feed!.mix, p.queue.entries.length]).toEqual([true, true, 30]);
    void el;
  });
  it("Kids: no songs", async () => {
    const kv = memoryKids();
    kv.setItem(KIDS_KEY, JSON.stringify({ maxAge: 12, showUnrated: false, pin: "x", active: true }));
    useKids(kv);
    const app = new App(document.body.appendChild(document.createElement("div")), "?demo"), m = music(app);
    expect([m.sources.length, await m.feed.shuffleAll()]).toEqual([0, "none"]);
  });
  it("has its own address", () => expect(formatRoute(parseRoute("#/music/songs")!)).toBe("music/songs"));
});
