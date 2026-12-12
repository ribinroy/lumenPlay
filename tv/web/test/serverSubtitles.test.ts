/**
 * Subtitles inside the file (MKV / MP4) on the TV web app: <video> never exposes them, so the
 * player lists the server's streams, fetches text ones and draws them, and burns in the rest.
 * Fetch fakes only — never a real server.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { parseMetadata, PlexApi } from "../src/api/plex";
import type { MediaServerApi } from "../src/api/server";
import { App } from "../src/app";
import type { MediaItem, ServerSubtitle } from "../src/model";
import { PlaybackSession } from "../src/playback";
import { needsBurn } from "../src/policies";
import { P, pickSubtitle, withPref } from "../src/prefs";
import { playerScreen } from "../src/screens/player";
import { codecLabel, loadCues, serverTrackLabel, textUrl } from "../src/serverSubtitles";
import { parseAss, parseSubtitleText } from "../src/subtitleText";

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
const id = { deviceId: "d", product: "LumenPlay", version: "1", device: "TV" } as never;
const jf = new JellyfinApi({ kind: "jellyfin", baseUrl: "http://jf:8096", token: "tok", userId: "u", serverId: "s", serverName: "J" } as never, id);
const plex = new PlexApi({ kind: "plex", baseUrl: "http://plex:32400", token: "ptok", machineId: "m", serverName: "P" } as never, id);
const jfMovie = { key: "jellyfin:s:m1", kind: "jellyfin", serverId: "s", serverName: "J", id: "m1", mediaSourceId: "src1", type: "movie", title: "T", providerIds: {} } as MediaItem;
const plexMovie = { ...jfMovie, key: "plex:m:9", kind: "plex", id: "9", mediaSourceId: undefined } as MediaItem;

const srt = "1\n00:00:01,000 --> 00:00:04,000\nHello <i>there</i>\n\n2\n00:00:05,000 --> 00:00:06,500\nSecond line\n";

describe("server subtitle URLs (Android JellyfinStreams.subtitle / PlexStreams.externalSubtitle)", () => {
  it("Jellyfin / Emby: any text stream, inside the file or next to it, as WebVTT; pictures: none", () => {
    expect(textUrl(jf, jfMovie, { id: "3", codec: "subrip" })).toBe("http://jf:8096/Videos/m1/src1/Subtitles/3/0/Stream.vtt?api_key=tok");
    expect(textUrl(jf, jfMovie, { id: "4", codec: "ass", external: true })).toBe("http://jf:8096/Videos/m1/src1/Subtitles/4/0/Stream.vtt?api_key=tok");
    expect(textUrl(jf, { ...jfMovie, mediaSourceId: undefined }, { id: "3", codec: "srt" })).toContain("/Videos/m1/m1/Subtitles/3/0/");
    expect(textUrl(jf, jfMovie, { id: "5", codec: "pgssub" })).toBeNull();
    expect(textUrl(jf, jfMovie, { id: "6", codec: "dvd_subtitle" })).toBeNull();
  });

  it("Plex: external text files by their key; subtitles inside the file and pictures: none (burned in)", () => {
    expect(textUrl(plex, plexMovie, { id: "55", codec: "srt", external: true, path: "/library/streams/55" })).toBe("http://plex:32400/library/streams/55?X-Plex-Token=ptok");
    expect(textUrl(plex, plexMovie, { id: "56", codec: "srt" })).toBeNull();
    expect(textUrl(plex, plexMovie, { id: "57", codec: "pgs", external: true, path: "/library/streams/57" })).toBeNull();
    expect(textUrl(plex, plexMovie, { id: "58", codec: "smi", external: true, path: "/library/streams/58" })).toBeNull();
    expect(textUrl(undefined, plexMovie, { id: "55", codec: "srt", external: true, path: "/library/streams/55" })).toBeNull();
  });

  it("Plex: the stream key and title come from the metadata (only server-relative paths)", () => {
    const p = parseMetadata({ ratingKey: "9", type: "movie", title: "M", Media: [{ Part: [{ key: "/p", Stream: [
      { streamType: 3, id: 55, codec: "srt", languageCode: "eng", key: "/library/streams/55", title: "SDH" },
      { streamType: 3, id: 56, codec: "srt", languageCode: "ger", key: "//evil/x" },
      { streamType: 3, id: 57, codec: "ass", languageCode: "jpn" },
    ] }] }] }, { baseUrl: "http://plex", token: "t", machineId: "m", serverName: "P" })!;
    expect(p.media!.subtitles!.map((s) => [s.id, s.external, s.path, s.title])).toEqual([
      ["55", true, "/library/streams/55", "SDH"], ["56", true, undefined, undefined], ["57", false, undefined, undefined],
    ]);
  });
});

describe("server subtitle rows and burn-in", () => {
  it("labels: language, then title / Forced / SDH / format / External", () => {
    expect(serverTrackLabel({ id: "1", codec: "subrip", language: "eng" })).toEqual({ label: "English", tag: "SRT" });
    expect(serverTrackLabel({ id: "2", codec: "pgssub", language: "ger", isForced: true })).toEqual({ label: "German", tag: "Forced · PGS" });
    expect(serverTrackLabel({ id: "3", codec: "srt", language: "eng", isHearingImpaired: true, external: true })).toEqual({ label: "English", tag: "SDH · SRT · External" });
    expect(serverTrackLabel({ id: "4", codec: "ass", title: "Signs & Songs" })).toEqual({ label: "Signs & Songs", tag: "ASS" });
    expect(serverTrackLabel({ id: "5", codec: "ass", language: "eng", title: "Commentary" }).tag).toBe("Commentary · ASS");
    expect(codecLabel("hdmv_pgs_subtitle")).toBe("PGS");
  });

  it("burned when the app can't draw it (PlaybackDecider.canRenderLocally), else by policy", () => {
    const s: ServerSubtitle = { id: "56", codec: "srt" };
    expect(needsBurn(s, "auto")).toBe(false);
    expect(needsBurn(s, "auto", false)).toBe(true); // Plex: text inside the file
    expect(needsBurn(s, "auto", true)).toBe(false);
    expect(needsBurn({ id: "1", codec: "pgssub" }, "auto", true)).toBe(true);
  });

  it("the initial pick reads the server's flags (forced / SDH / picture), not only the label", () => {
    const s = withPref(withPref({} as never, P.SUB_MODE, "always"), P.SUB_LANGUAGES, ["en"]);
    const tracks = [
      { id: "a", label: "English", lang: "eng", selected: false, isHearingImpaired: true },
      { id: "b", label: "English", lang: "eng", selected: false, isImage: true },
      { id: "c", label: "English", lang: "eng", selected: false },
    ];
    expect(pickSubtitle(tracks, "jpn", s, "en")!.id).toBe("c");
  });
});

describe("subtitle text formats", () => {
  it("ASS / SSA dialogue: Format order, commas in the text, \\N breaks, overrides and drawings dropped", () => {
    const ass = [
      "[Script Info]", "Title: x", "", "[Events]",
      "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
      "Dialogue: 0,0:00:02.50,0:00:04.00,Default,,0,0,0,,{\\an8}Hello, world\\NSecond",
      "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,First",
      "Dialogue: 0,0:00:03.00,0:00:05.00,Default,,0,0,0,,{\\p1}m 0 0 l 100 0{\\p0}",
    ].join("\r\n");
    expect(parseAss(ass)).toEqual([
      { startMs: 1000, endMs: 2000, text: "First" },
      { startMs: 2500, endMs: 4000, text: "Hello, world\nSecond" },
    ]);
    expect(parseSubtitleText(ass)).toHaveLength(2);
  });

  it("WebVTT as Jellyfin converts it (header, cue settings) and SRT", () => {
    const vtt = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000 line:90% align:center\nHi\n\n00:01:00.000 --> 00:01:02.000\nBye\n";
    expect(parseSubtitleText(vtt)).toEqual([{ startMs: 1000, endMs: 2000, text: "Hi" }, { startMs: 60000, endMs: 62000, text: "Bye" }]);
    expect(parseSubtitleText(srt)).toHaveLength(2);
  });

  it("loadCues: fetched once, errors and empty files throw", async () => {
    const urls: string[] = [];
    const ok = (body: string, status = 200) => async (u: string) => { urls.push(u); return new Response(body, { status }); };
    expect(await loadCues("http://jf/s.vtt", ok(srt))).toHaveLength(2);
    expect(urls).toEqual(["http://jf/s.vtt"]);
    await expect(loadCues("http://jf/s.vtt", ok("", 404))).rejects.toThrow("HTTP 404");
    await expect(loadCues("http://jf/s.vtt", ok("WEBVTT\n\n"))).rejects.toThrow();
  });
});

describe("PlaybackSession.reopen (switching to / from a burned-in subtitle)", () => {
  function session() {
    const loads: string[] = [];
    const log: string[] = [];
    const api = {
      kind: "jellyfin", cfg: { baseUrl: "http://srv" },
      directUrl: () => "http://srv/direct",
      hlsUrl: (_i: MediaItem, s: string, o?: { burnSubtitle?: string }) => `http://srv/hls?session=${s}&burn=${o && o.burnSubtitle}`,
      stopTranscode: async (s: string) => { log.push(`stop ${s}`); },
      playbackExtras: async () => ({ chapters: [], trickplay: null, markers: [] }),
      nextEpisode: async () => null,
      thumbSource: () => ({ baseUrl: "", tokenParam: "", token: "" }),
    } as unknown as MediaServerApi;
    const s = new PlaybackSession({
      item: jfMovie, api, engine: { load: (u, at) => loads.push(`${u} @${at}`), destroy: () => undefined },
      sync: false, directPlay: true, transcode: true, withCaps: (u) => u, position: () => 0, paused: () => false, say: () => undefined, sessionId: "S",
    });
    return { s, loads, log };
  }

  it("burns in at the current position with a new conversion, then back to the file itself", () => {
    const t = session();
    t.s.open(1000);
    expect(t.loads).toEqual(["http://srv/direct @1000"]);
    t.s.reopen(60_000, "5");
    expect(t.s.burnedSubtitle).toBe("5");
    expect(t.s.method).toBe("Transcode");
    expect(t.loads[1]).toBe("http://srv/hls?session=S&burn=5 @60000");
    t.s.reopen(90_000, "7"); // another picture subtitle: the running conversion ends, a new session id
    expect(t.log).toEqual(["stop S"]);
    expect(t.s.id).toBe("S-1");
    expect(t.loads[2]).toBe("http://srv/hls?session=S-1&burn=7 @90000");
    t.s.reopen(120_000, undefined);
    expect(t.log).toEqual(["stop S", "stop S-1"]);
    expect(t.s.burnedSubtitle).toBeUndefined();
    expect(t.s.method).toBe("DirectPlay");
    expect(t.loads[3]).toBe("http://srv/direct @120000");
  });
});

describe("the player on the TV (<video>): the file's subtitles from the server", () => {
  afterEach(() => { vi.unstubAllGlobals(); vi.restoreAllMocks(); });

  /** A player for [item] on a fake server; <video> without any text track of its own (webOS / MKV). */
  function mount(item: MediaItem, api: MediaServerApi, settings: (s: never) => never = (s) => s) {
    vi.spyOn(HTMLMediaElement.prototype, "play").mockImplementation(() => Promise.resolve());
    vi.spyOn(HTMLMediaElement.prototype, "load").mockImplementation(() => undefined);
    vi.spyOn(HTMLMediaElement.prototype, "pause").mockImplementation(() => undefined);
    const fetched: string[] = [];
    vi.stubGlobal("fetch", async (u: string) => { fetched.push(String(u)); return new Response(srt, { status: 200 }); });
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?nodemo");
    app.store.setSettings(settings(app.store.settings() as never));
    (app as unknown as { apis: () => MediaServerApi[] }).apis = () => [api];
    app.reset({ el: document.createElement("div"), action: () => false });
    app.push(playerScreen(app, item, 0));
    const video = root.querySelector("video") as HTMLVideoElement;
    Object.defineProperty(video, "textTracks", { value: [] });
    let now = 0;
    Object.defineProperty(video, "currentTime", { get: () => now, set: (v: number) => { now = v; } });
    return { app, root, video, fetched, at: (s: number) => { now = s; video.dispatchEvent(new Event("timeupdate")); } };
  }

  function fakeServer(kind: "jellyfin" | "plex", subtitles: ServerSubtitle[] | null, real: MediaServerApi) {
    const log: string[] = [];
    const api = {
      kind, cfg: { baseUrl: real.cfg.baseUrl },
      directUrl: () => `${real.cfg.baseUrl}/direct`,
      hlsUrl: (_i: MediaItem, s: string, o?: { burnSubtitle?: string }) => { log.push(`hls burn=${o && o.burnSubtitle}`); return `${real.cfg.baseUrl}/hls?session=${s}`; },
      stopTranscode: async () => undefined,
      playbackExtras: async () => ({ chapters: [], trickplay: null, markers: [] }),
      nextEpisode: async () => null,
      thumbSource: () => ({ baseUrl: "", tokenParam: "", token: "" }),
      subtitleUrl: (i: MediaItem, s: ServerSubtitle) => real.subtitleUrl!(i, s),
      item: async () => { log.push("item"); return subtitles ? { ...plexMovie, media: { subtitles, audioLanguage: "eng" } } : null; },
    } as unknown as MediaServerApi;
    return { api, log };
  }

  const subRows = (root: HTMLElement) => Array.prototype.map.call(root.querySelectorAll(".track-panel .tp-col:last-child .sheet-row"), (r: Element) => r.textContent!.trim()) as string[];

  it("Jellyfin MKV: the embedded subtitles are listed, the preferred one shows (fetched as text, drawn by the app)", async () => {
    const subs: ServerSubtitle[] = [
      { id: "2", codec: "subrip", language: "eng", isDefault: true },
      { id: "3", codec: "pgssub", language: "ger" },
    ];
    const { api } = fakeServer("jellyfin", null, jf);
    const t = mount({ ...jfMovie, media: { subtitles: subs, audioLanguage: "jpn" } }, api,
      (s) => withPref(withPref(s, P.SUB_MODE, "always"), P.SUB_LANGUAGES, ["en"]) as never);
    await wait(10);
    t.video.dispatchEvent(new Event("playing"));
    await wait(10);
    expect(t.fetched).toEqual(["http://jf:8096/Videos/m1/src1/Subtitles/2/0/Stream.vtt?api_key=tok"]);
    t.at(2);
    expect(t.root.querySelector(".sub-cues")!.textContent).toBe("Hello there");
    t.at(4.5);
    expect(t.root.querySelector(".sub-cues")!.textContent).toBe("");
    expect(t.root.querySelector(".pchip[data-slot=subs] .pc-label")!.textContent).toBe("English");
    // the sheet: Off, both streams of the file (the picture one burned in), then the online search
    t.app.dispatch("ok", false);
    for (let i = 0; i < 3; i++) t.app.dispatch("left", false);
    t.app.dispatch("ok", false);
    expect(subRows(t.root).slice(0, 3)).toEqual(["Off", "English  SRT", "German  PGS · Burned in"]);
    t.app.pop();
  });

  it("picking a picture subtitle burns it in where playback is; Off goes back to the file", async () => {
    const subs: ServerSubtitle[] = [{ id: "3", codec: "pgssub", language: "ger" }];
    const { api, log } = fakeServer("jellyfin", null, jf);
    const t = mount({ ...jfMovie, media: { subtitles: subs } }, api, (s) => withPref(s, P.SUB_MODE, "off") as never);
    await wait(10);
    t.video.dispatchEvent(new Event("playing"));
    expect(t.video.getAttribute("src")).toBe("http://jf:8096/direct");
    t.at(600);
    t.app.dispatch("ok", false);
    for (let i = 0; i < 3; i++) t.app.dispatch("left", false);
    t.app.dispatch("ok", false); // the sheet, on "Off"
    t.app.dispatch("down", false);
    t.app.dispatch("ok", false); // German (PGS)
    expect(log).toEqual(["hls burn=3"]);
    expect(t.video.getAttribute("src")).toContain("http://jf:8096/hls");
    t.app.dispatch("ok", false); // the sheet again
    t.app.dispatch("up", false);
    t.app.dispatch("ok", false); // Off
    expect(t.video.getAttribute("src")).toBe("http://jf:8096/direct");
    expect(log).toEqual(["hls burn=3"]);
    t.app.pop();
  });

  it("Plex from a listing: the stream list is fetched first; a forced subtitle inside the file is burned in", async () => {
    const subs: ServerSubtitle[] = [{ id: "56", codec: "srt", language: "eng", isForced: true }];
    const { api, log } = fakeServer("plex", subs, plex);
    const t = mount({ ...plexMovie, media: { container: "mkv" } }, api, (s) => withPref(s, P.SUB_MODE, "forced") as never);
    await wait(10);
    expect(log).toEqual(["item", "hls burn=56"]);
    t.video.dispatchEvent(new Event("playing"));
    t.app.dispatch("ok", false);
    for (let i = 0; i < 3; i++) t.app.dispatch("left", false);
    t.app.dispatch("ok", false);
    expect(subRows(t.root)[1]).toBe("English  Forced · SRT · Burned in");
    expect(t.root.querySelectorAll(".track-panel .tp-col:last-child .sheet-row")[1].querySelector(".sr-check.on")).not.toBeNull();
    t.app.pop();
  });
});
