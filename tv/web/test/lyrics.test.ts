/** Lyrics: what the servers hand out, which line is on, and who is asked. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { App } from "../src/app";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import { demoWords } from "../src/music/demoWords";
import { JellyfinMusic } from "../src/music/jellyfin";
import { fromJellyfin, fromPlex, fromText, lineAt, untilNext, type Lyrics } from "../src/music/lyrics";
import type { Track } from "../src/music/model";
import { PlexMusic } from "../src/music/plex";
import * as store from "../src/music/store";
import { lyricsOf, words } from "../src/music/words";

const flat = (l: Lyrics | null): string => (l ? `${l.timed ? "timed" : "plain"} ${l.lines.map((x) => `${x.at}:${x.text}`).join("|")}` : "none");
const song = (id: string, more: Partial<Track> = {}, kinds: Array<"plex" | "jellyfin"> = ["jellyfin"]): Track =>
  ({ type: "track", refs: kinds.map((kind) => ({ kind, serverId: kind[0], id })), title: id, artist: "A", album: "B", durationMs: 60_000, ...more }) as Track;

describe("reading lyrics", () => {
  it("LRC: fractions, several stamps on a line, tags, offset, word stamps, blank lines", () => {
    expect(flat(fromText("\ufeff[ar:Someone]\r\n[00:01.5]one\r\n[00:03.25][00:09]again <00:03.50>and\r\n[00:05.125]\r\n[00:06]two")))
      .toBe("timed 1500:one|3250:again and|5125:|6000:two|9000:again and");
    expect(flat(fromText("[offset:+500]\n[00:00.20]a\n[00:02]b"))).toBe("timed 0:a|1500:b");
    expect(flat(fromText("[01:00:50]a"))).toBe("timed 60500:a");
  });
  it("any other text is plain; none without a word", () => {
    expect(flat(fromText("\none\n\n\ntwo [twice]\n\n"))).toBe("plain 0:one|0:|0:two [twice]");
    for (const t of ["", " \n ", "[ar:x]", "[00:01]\n[00:02]"]) expect(flat(fromText(t))).toBe("none");
    expect(fromText("x\n".repeat(5000))!.lines.length).toBe(1000);
  });
  it("Jellyfin: ticks; without Start, or all at 0, plain", () => {
    expect(flat(fromJellyfin({ Metadata: {}, Lyrics: [{ Text: "b", Start: 25_000_000 }, { Text: "a", Start: 0 }] }))).toBe("timed 0:a|2500:b");
    expect(flat(fromJellyfin({ Lyrics: [{ Text: "a" }, { Text: "b" }] }))).toBe("plain 0:a|0:b");
    expect(flat(fromJellyfin({ Lyrics: [{ Text: "a", Start: 0 }, { Text: "b", Start: 0 }] }))).toBe("plain 0:a|0:b");
    for (const o of [null, {}, { Lyrics: "x" }, { Lyrics: [null, { Text: 5 }] }]) expect(flat(fromJellyfin(o))).toBe("none");
  });
  it("Plex: the file, or its own list as JSON or XML; nonsense is none", () => {
    expect(flat(fromPlex("[00:01]a"))).toBe("timed 1000:a");
    expect(flat(fromPlex("a\nb"))).toBe("plain 0:a|0:b");
    expect(flat(fromPlex(JSON.stringify({ MediaContainer: { Lyrics: [{ Line: [{ Span: [{ text: "a ", startOffset: 1000 }, { text: "b", startOffset: 1500 }] }, { Span: [{ text: "c", startOffset: "2000" }] }] }] } })))).toBe("timed 1000:a b|2000:c");
    expect(flat(fromPlex(`<MediaContainer><Lyrics timed="1"><Line startOffset="1000"><Span text="a &amp; b"/></Line><Line><Span startOffset="2000" text="c"/></Line></Lyrics></MediaContainer>`))).toBe("timed 1000:a & b|2000:c");
    for (const t of ["{", "{}", "<html><body>no</body></html>", ""]) expect(flat(fromPlex(t))).toBe("none");
  });
  it("the demo's words are timed within the song, or plain", () => {
    const t = demoWords("paper-weather/2", 125_000)!;
    expect([t.timed, t.lines[0].at, t.lines[t.lines.length - 1].at < 120_000]).toEqual([true, 4000, true]);
    expect(demoWords("wildflower-radio/1", 90_000)!.timed).toBe(false);
    expect(demoWords("coastlines/0", 90_000)).toBe(null);
  });
});

describe("which line", () => {
  const l = fromText("[00:01]a\n[00:02]b\n[00:02]c\n[00:05]d")!;
  it("before, at, between and after", () => { expect([0, 999, 1000, 1999, 2000, 4999, 5000, 9e9].map((t) => lineAt(l, t))).toEqual([-1, -1, 0, 0, 2, 2, 3, 3]); });
  it("when the next comes", () => { expect([0, 1000, 2500, 5000].map((t) => untilNext(l, t))).toEqual([1000, 1000, 2500, null]); expect(untilNext(fromText("a")!, 0)).toBe(null); });
});

describe("asking the servers", () => {
  const id = { deviceId: "d", deviceName: "D", version: "1", product: "P" } as never;
  let calls: string[] = [];
  const answer = (map: Array<[string, string, number?]>): void => {
    calls = [];
    vi.stubGlobal("fetch", (u: string) => { calls.push(u); const hit = map.filter(([p]) => u.indexOf(p) >= 0)[0]; return Promise.resolve(new Response(hit ? hit[1] : "{}", { status: hit ? hit[2] || 200 : 404 })); });
  };
  const jf = (kind: "jellyfin" | "emby" = "jellyfin") => new JellyfinMusic(new JellyfinApi({ kind, baseUrl: "http://nas:8096", token: "SECRET", userId: "u", serverId: "j", serverName: "J", userName: "A" } as never, id), id);
  const plex = () => new PlexMusic(new PlexApi({ kind: "plex", baseUrl: "http://nas:32400", token: "SECRET", machineId: "p", serverName: "P", userName: "A" } as never, id), id);
  afterEach(() => { vi.unstubAllGlobals(); vi.restoreAllMocks(); });

  it("Jellyfin: its lyrics call; not for a song it says has none; 404 is none, an error throws; Emby is never asked", async () => {
    answer([["/Audio/1/Lyrics", JSON.stringify({ Lyrics: [{ Text: "a", Start: 10_000_000 }] })], ["/Audio/3/Lyrics", "", 500]]);
    expect(flat(await jf().lyrics(song("1")))).toBe("timed 1000:a");
    expect(await jf().lyrics(song("2"))).toBe(null);
    await expect(jf().lyrics(song("3"))).rejects.toBeTruthy();
    const before = calls.length;
    expect(await jf().lyrics(song("1", { words: false }))).toBe(null);
    expect(await jf("emby").lyrics({ ...song("1"), refs: [{ kind: "emby", serverId: "j", id: "1" }] } as Track)).toBe(null);
    expect(calls.length).toBe(before);
    expect(calls.join().indexOf("SECRET")).toBe(-1);
  });
  it("Plex: the song's lyric stream, timed first, without the token in the address", async () => {
    const stream = [{ streamType: 2, key: "/library/streams/1" }, { streamType: 4, key: "/library/streams/2", codec: "txt" }, { streamType: 4, key: "/library/streams/3", codec: "lrc", timed: "1" }];
    answer([["/library/metadata/7", JSON.stringify({ MediaContainer: { Metadata: [{ Media: [{ Part: [{ Stream: stream }] }] }] } })], ["/library/streams/3", "[00:01]a"], ["/library/streams/2", "b"]]);
    expect(flat(await plex().lyrics(song("7", {}, ["plex"])))).toBe("timed 1000:a");
    expect(calls.map((u) => u.replace(/\?.*/, ""))).toEqual(["http://nas:32400/library/metadata/7", "http://nas:32400/library/streams/3"]);
    expect(calls.join().indexOf("SECRET")).toBe(-1);
  });
  it("several servers: timed before plain; kept in memory, but not when one failed or none could be asked", async () => {
    const plain = fromText("p"), timed = fromText("[00:01]t");
    let asked = 0, up = false;
    const a = { lyrics: () => { asked++; return Promise.resolve(plain); } }, b = { lyrics: () => { asked++; return up ? Promise.resolve(timed) : Promise.reject(new Error("down")); } };
    let on: Record<string, unknown> = {};
    vi.spyOn(store, "music").mockReturnValue({ source: (r: { kind: string }) => on[r.kind] } as never);
    const app = {} as App, t = song("many", {}, ["plex", "jellyfin"]);
    expect(await lyricsOf(app, t)).toBe(null); // Kids, or both away
    on = { plex: a, jellyfin: b };
    expect(await lyricsOf(app, t)).toBe(plain);
    up = true;
    expect(await lyricsOf(app, t)).toBe(timed);
    const n = asked;
    expect([await lyricsOf(app, t), asked]).toEqual([timed, n]);
    on = {};
    expect(await lyricsOf(app, t)).toBe(null);
  });
});

describe("following the song", () => {
  const player = { state: "playing", positionMs: 0 };
  beforeEach(() => { vi.useFakeTimers(); player.state = "playing"; player.positionMs = 0; vi.spyOn(store, "music").mockReturnValue({ player } as never); });
  afterEach(() => { vi.useRealTimers(); vi.restoreAllMocks(); document.body.textContent = ""; });
  const on = (el: HTMLElement): string => Array.prototype.map.call(el.querySelectorAll(".on"), (x: HTMLElement) => x.textContent).join();

  it("lights the line by a timer for the next one, after seeks, and not while paused; text stays text", () => {
    const acts: number[] = [], w = words({} as App, (_, at) => { acts.push(at); });
    document.body.appendChild(w.el);
    w.show(fromText("[00:01]<b>a</b>\n[00:02]b\n[00:04]c"));
    expect([on(w.el), w.el.querySelector("b"), acts]).toEqual(["", null, [1000, 2000, 4000]]);
    player.positionMs = 1020; vi.advanceTimersByTime(1020);
    expect(on(w.el)).toBe("<b>a</b>");
    player.positionMs = 4500; w.sync();
    expect([on(w.el), w.el.querySelectorAll(".sung").length]).toEqual(["c", 2]);
    player.positionMs = 2000; w.sync();
    expect([on(w.el), w.el.querySelectorAll(".sung").length]).toEqual(["b", 1]);
    player.state = "paused"; w.sync();
    expect(vi.getTimerCount()).toBe(0);
    w.show(fromText("plain"));
    expect([w.el.textContent, on(w.el), vi.getTimerCount(), w.entry() === w.el]).toEqual(["plain", "", 0, true]);
    w.show(null);
    expect([w.el.textContent, w.entry()]).toEqual(["", null]);
  });
});
