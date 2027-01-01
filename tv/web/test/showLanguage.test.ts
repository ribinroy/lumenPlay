// @vitest-environment jsdom
/** The language picked per show: kept on this TV, used by the other episodes' player (fakes only). Rules: spec/cases/show-language.json. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import type { Engine, Track } from "../src/engine";
import { memoryKids, setKidsActive, setUpKids, useKids } from "../src/kidsState";
import type { MediaItem, ServerAudio } from "../src/model";
import { PlaybackSession } from "../src/playback";
import { playerAudio } from "../src/screens/playerAudio";
import { playerSubtitles } from "../src/screens/playerSubtitles";
import { pickedLanguages, rememberLanguage } from "../src/showLanguage";
import type { Settings } from "../src/store";

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
const episode = (id: string, over: Partial<MediaItem> = {}): MediaItem =>
  ({ key: `jellyfin:s:${id}`, id, kind: "jellyfin", serverId: "s", serverName: "S", type: "episode", title: id, seriesTitle: "The Show", providerIds: {}, ...over }) as unknown as MediaItem;
const AUDIO: ServerAudio[] = [{ id: "1", codec: "aac", language: "eng", isDefault: true }, { id: "2", codec: "aac", language: "jpn" }];
const SUBS = [
  { id: "3", codec: "srt", language: "eng" }, { id: "4", codec: "srt", language: "ger" },
  { id: "5", codec: "srt", language: "ger", title: "Kommentar" }, { id: "6", codec: "pgs", language: "fre" },
];

beforeEach(() => { useKids(memoryKids()); localStorage.clear(); });
afterEach(() => { useKids(null); localStorage.clear(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

/** Audio and subtitles of a player on [item]; [switches] = the pipeline lists the file's audio tracks. */
function open(item: MediaItem, switches: boolean, remembers = true) {
  const loads: string[] = [];
  let sel = 0;
  const engine = {
    name: "html5", switchesAudio: switches, setSubtitleOffset: () => undefined,
    tracks: (k: string): Track[] => (k === "audio" && switches ? AUDIO.map((_, i) => ({ id: String(i), label: "", selected: i === sel })) : []),
    selectTrack: (k: string, id: string) => { if (k === "audio") sel = Number(id); },
    load: (u: string) => { loads.push(u); }, destroy: () => undefined,
  } as unknown as Engine;
  const api = {
    directUrl: () => "file", hlsUrl: (_i: MediaItem, _s: string, o?: { audioStream?: string; burnSubtitle?: string }) => `hls a=${o?.audioStream} b=${o?.burnSubtitle}`,
    subtitleUrl: () => "http://s/sub.srt", stopTranscode: async () => undefined,
  } as never;
  const prefs = { syncProgress: false, prefs: {} } as unknown as Settings;
  const session = new PlaybackSession({ item, api, engine, sync: false, directPlay: true, transcode: true, withCaps: (u) => u, stream: { directStream: true }, position: () => 0, paused: () => false, say: () => undefined });
  const common = { item, api, engine, prefs, session, realPos: () => 0, paintChips: () => undefined };
  const audio = playerAudio({ ...common, notice: () => undefined, remembers });
  const app = { demo: false } as unknown as App;
  const subs = playerSubtitles({ ...common, app, cues: { set: () => undefined, paint: () => undefined } as never, notice: { show: () => undefined } as never, gotAudio: () => undefined, gone: () => false });
  audio.prepare();
  session.setBurnSubtitle(subs.burnTarget());
  session.open(0);
  subs.applyPrefs(audio.apply());
  const on = (l: Track[]) => l.filter((t) => t.selected).map((t) => t.id);
  return { audio, subs, loads, heard: () => on(audio.tracks()), shown: () => on(subs.textTracks()) };
}
const withTracks = (id: string, subs = SUBS, over: Partial<MediaItem> = {}) => episode(id, { media: { audioStreams: AUDIO, subtitles: subs, videoCodec: "H.264" } as never, ...over });

describe("the next episode plays in the language picked for the show", () => {
  beforeEach(() => { vi.stubGlobal("fetch", async () => new Response("1\n00:00:01,000 --> 00:00:02,000\nHi\n")); });

  it("LG / Samsung: audio switched in the file, the same subtitle language", async () => {
    const one = open(withTracks("1"), true);
    expect(one.heard()).toEqual(["1"]);
    one.audio.select("2");
    one.subs.choose("srv:4");
    const two = open(withTracks("2"), true);
    expect(two.heard()).toEqual(["2"]);
    expect(two.shown()).toEqual(["srv:4"]);
    expect(two.loads).toEqual(["file"]);
    const other = open(withTracks("9", SUBS, { seriesTitle: "Another" }), true);
    expect(other.heard()).toEqual(["1"]);
    await wait(0);
  });

  it("a browser that can't switch: the server sends the show's language from the start", () => {
    open(withTracks("1"), false).audio.select("2");
    const two = open(withTracks("2"), false);
    expect(two.loads).toEqual(["hls a=2 b=undefined"]);
    expect(two.heard()).toEqual(["2"]);
  });

  it("subtitles off stays off; the episode's own choice goes first; a missing language is not forgotten", () => {
    open(withTracks("1"), true).subs.choose("srv:4");
    open(withTracks("2"), true).subs.choose(null);
    expect(open(withTracks("3"), true).shown()).toEqual([]);
    expect(open(withTracks("1"), true).shown()).toEqual(["srv:4"]);
    open(withTracks("2"), true).subs.choose("srv:4");
    expect(open(withTracks("4", [SUBS[0]]), true).shown()).toEqual(["srv:3"]); // no German: the normal rule
    expect(open(withTracks("5"), true).shown()).toEqual(["srv:4"]);
  });

  it("a commentary goes by the server's own name; a picture subtitle is burned in from the start", () => {
    open(withTracks("1"), true).subs.choose("srv:5");
    expect(open(withTracks("2"), true).shown()).toEqual(["srv:5"]);
    rememberLanguage(episode("1"), { subtitle: { language: "fre" } });
    expect(open(withTracks("3"), true).loads).toEqual(["hls a=1 b=6"]);
  });

  it("trailers and the demo keep nothing", () => {
    open(withTracks("1"), true, false).audio.select("2");
    open(withTracks("t", SUBS, { type: "other" }), true, false).subs.choose("srv:4");
    expect(Object.keys(localStorage).filter((k) => k.indexOf("showLanguages") >= 0)).toEqual([]);
  });
});

describe("kept on this TV", () => {
  it("one memory for a show on two servers, a movie's own, Kids apart", async () => {
    rememberLanguage(episode("1"), { audio: { language: "jpn" } });
    rememberLanguage(episode("1"), { subtitle: { off: true } });
    expect(pickedLanguages(episode("x", { kind: "plex", serverId: "p" }))).toMatchObject({ audio: { language: "jpn" }, subtitle: { off: true } });
    expect(pickedLanguages(episode("m", { type: "movie", providerIds: { imdb: "tt1" } }))).toEqual({});
    await setUpKids({ maxAge: 6, showUnrated: false }, "1234");
    setKidsActive(true);
    expect(pickedLanguages(episode("1"))).toEqual({});
  });

  it("the newest 300; unreadable storage never throws", () => {
    for (let i = 0; i < 303; i++) rememberLanguage(episode("e", { seriesTitle: `Show ${i}` }), { audio: { language: "jpn" } }, localStorage, i);
    expect(Object.keys(JSON.parse(localStorage.getItem("lumenplay.showLanguages.v1")!))).toHaveLength(300);
    expect(pickedLanguages(episode("e", { seriesTitle: "Show 0" }))).toEqual({});
    localStorage.setItem("lumenplay.showLanguages.v1", "{oops");
    expect(pickedLanguages(episode("1"))).toEqual({});
  });
});
